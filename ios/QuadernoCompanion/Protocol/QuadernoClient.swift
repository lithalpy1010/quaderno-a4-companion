import Foundation

enum QuadernoClientError: LocalizedError {
    case invalidAddress
    case invalidResponse(String)
    case httpError(Int, String)
    case pairingMismatch(String)

    var errorDescription: String? {
        switch self {
        case .invalidAddress: return "Quaderno IP 位址無效"
        case .invalidResponse(let m): return m
        case .httpError(let code, let body): return "HTTP \(code)：\(body)"
        case .pairingMismatch(let m): return m
        }
    }
}

/// URLSessionDelegate trusting Quaderno's self-signed LAN HTTPS certificate on port 8443.
private final class TrustLanCertificateDelegate: NSObject, URLSessionDelegate {
    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
           let trust = challenge.protectionSpace.serverTrust {
            completionHandler(.useCredential, URLCredential(trust: trust))
        } else {
            completionHandler(.performDefaultHandling, nil)
        }
    }
}

/// Native Swift client for Fujitsu Quaderno A4 Gen 2 / Sony Digital Paper API.
/// Communicates directly over local Wi-Fi or iOS Personal Hotspot (HTTP :8080 pairing, HTTPS :8443 API).
final class QuadernoClient {
    let addr: String
    private let session: URLSession
    private let delegate = TrustLanCertificateDelegate()
    private var credentialsCookie: String?

    private var httpsBase: String {
        addr.contains(":") ? "https://\(addr)" : "https://\(addr):8443"
    }

    private var regBase: String {
        let hostOnly = addr.split(separator: ":").first.map(String.init) ?? addr
        return "http://\(hostOnly):8080"
    }

    init(addr: String, timeout: TimeInterval = 30) {
        self.addr = addr.trimmingCharacters(in: .whitespacesAndNewlines)
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = timeout
        config.timeoutIntervalForResource = 300
        config.httpCookieAcceptPolicy = .never
        config.httpShouldSetCookies = false
        self.session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    }

    deinit {
        session.invalidateAndCancel()
    }

    // MARK: - 2-Step PIN Pairing

    func beginPairing() async throws -> PairingSession {
        _ = try? await regRequest(method: "PUT", endpoint: "/register/cleanup", body: nil)
        let m1 = try await regRequestJson(method: "POST", endpoint: "/register/pin", body: nil)
        guard let aStr = m1["a"] as? String, let n1 = Data(base64Encoded: aStr),
              let bStr = m1["b"] as? String, let mac = Data(base64Encoded: bStr),
              let cStr = m1["c"] as? String, let yb = Data(base64Encoded: cStr) else {
            throw QuadernoClientError.invalidResponse("配對 M1 回應格式錯誤")
        }

        let ybInt = BigUInt(bigEndianData: yb)
        let n2 = try QuadernoCrypto.randomBytes(16)
        let dhPriv = try QuadernoCrypto.generateDhPrivateKey()
        let yaInt = QuadernoCrypto.dhPublicKey(dhPriv)
        var ya = Data([0x00])
        ya.append(yaInt.toFixedBigEndianData(length: 256))

        let zzInt = try QuadernoCrypto.dhSharedSecret(otherPublicKey: ybInt, privateKey: dhPriv)
        let zz = zzInt.toFixedBigEndianData(length: 256)

        var salt = Data()
        salt.append(n1); salt.append(mac); salt.append(n2)
        let derived = QuadernoCrypto.pbkdf2HmacSha256(password: zz, salt: salt, iterations: 10_000, dkLen: 48)
        let authKey = Data(derived.prefix(32))
        let keyWrapKey = Data(derived.suffix(16))

        let m2hmac = QuadernoCrypto.hmacSha256(key: authKey, chunks: [n1, mac, yb, n1, n2, mac, ya])
        let m2: [String: Any] = [
            "a": n1.base64EncodedString(),
            "b": n2.base64EncodedString(),
            "c": mac.base64EncodedString(),
            "d": ya.base64EncodedString(),
            "e": m2hmac.base64EncodedString()
        ]
        let m3 = try await regRequestJson(method: "POST", endpoint: "/register/hash", body: m2)
        guard let m3a = m3["a"] as? String, let m3n2 = Data(base64Encoded: m3a), m3n2 == n2 else {
            throw QuadernoClientError.pairingMismatch("配對失敗：裝置回傳 Nonce N2 不符")
        }
        guard let m3b = m3["b"] as? String, let eHash = Data(base64Encoded: m3b),
              let m3e = m3["e"] as? String, let m3hmac = Data(base64Encoded: m3e) else {
            throw QuadernoClientError.invalidResponse("配對 M3 回應格式錯誤")
        }
        let expectedM3 = QuadernoCrypto.hmacSha256(key: authKey, chunks: [n1, n2, mac, ya, m2hmac, n2, eHash])
        guard m3hmac == expectedM3 else {
            throw QuadernoClientError.pairingMismatch("配對失敗：M3 HMAC 驗證不符")
        }

        return PairingSession(
            addr: addr, n1: n1, n2: n2, mac: mac, yb: yb, ya: ya,
            authKey: authKey, keyWrapKey: keyWrapKey, eHash: eHash, m3hmac: m3hmac
        )
    }

    func finishPairing(session: PairingSession, pin: String) async throws -> PairingCredentials {
        let cleanPin = pin.trimmingCharacters(in: .whitespacesAndNewlines)
        let psk = QuadernoCrypto.hmacSha256(key: session.authKey, chunks: [Data(cleanPin.utf8)])
        let rs = try QuadernoCrypto.randomBytes(16)
        let rHash = QuadernoCrypto.hmacSha256(key: session.authKey, chunks: [rs, psk, session.yb, session.ya])
        let wrappedRs = try QuadernoCrypto.wrap(data: rs, authKey: session.authKey, keyWrapKey: session.keyWrapKey)

        let m4hmac = QuadernoCrypto.hmacSha256(
            key: session.authKey,
            chunks: [session.n2, session.eHash, session.m3hmac, session.n1, rHash, wrappedRs]
        )
        let m4: [String: Any] = [
            "a": session.n1.base64EncodedString(),
            "b": rHash.base64EncodedString(),
            "d": wrappedRs.base64EncodedString(),
            "e": m4hmac.base64EncodedString()
        ]
        let m5 = try await regRequestJson(method: "POST", endpoint: "/register/ca", body: m4)
        guard let m5a = m5["a"] as? String, let m5n2 = Data(base64Encoded: m5a), m5n2 == session.n2 else {
            throw QuadernoClientError.pairingMismatch("PIN 驗證失敗：Nonce N2 不符")
        }
        guard let m5d = m5["d"] as? String, let wrappedEsCert = Data(base64Encoded: m5d),
              let m5e = m5["e"] as? String, let m5hmac = Data(base64Encoded: m5e) else {
            throw QuadernoClientError.invalidResponse("PIN 驗證 M5 回應格式錯誤")
        }
        let expectedM5 = QuadernoCrypto.hmacSha256(
            key: session.authKey,
            chunks: [session.n1, rHash, wrappedRs, m4hmac, session.n2, wrappedEsCert]
        )
        guard m5hmac == expectedM5 else {
            throw QuadernoClientError.pairingMismatch("PIN 驗證失敗：請確認 Quaderno 螢幕上的 PIN 碼")
        }

        let esCert = try QuadernoCrypto.unwrap(wrapped: wrappedEsCert, authKey: session.authKey, keyWrapKey: session.keyWrapKey)
        let es = Data(esCert.prefix(16))
        let certPem = String(data: Data(esCert.dropFirst(16)), encoding: .utf8) ?? ""
        let expectedEHash = QuadernoCrypto.hmacSha256(key: session.authKey, chunks: [es, psk, session.yb, session.ya])
        guard expectedEHash == session.eHash else {
            throw QuadernoClientError.pairingMismatch("PIN 驗證失敗：eHash 不符")
        }

        let (pubPem, privPem) = try QuadernoCrypto.generateRsa2048KeyPairPem()
        let deviceId = UUID().uuidString.lowercased()
        var payload = Data(deviceId.utf8)
        payload.append(Data(pubPem.utf8))
        let wrappedDidPub = try QuadernoCrypto.wrap(data: payload, authKey: session.authKey, keyWrapKey: session.keyWrapKey)
        let m6hmac = QuadernoCrypto.hmacSha256(
            key: session.authKey,
            chunks: [session.n2, wrappedEsCert, m5hmac, session.n1, wrappedDidPub]
        )
        let m6: [String: Any] = [
            "a": session.n1.base64EncodedString(),
            "d": wrappedDidPub.base64EncodedString(),
            "e": m6hmac.base64EncodedString()
        ]
        _ = try await regRequest(method: "POST", endpoint: "/register", body: m6)
        _ = try? await regRequest(method: "PUT", endpoint: "/register/cleanup", body: nil)
        return PairingCredentials(clientId: deviceId, privateKeyPem: privPem, caCertPem: certPem)
    }

    // MARK: - Authentication

    func authenticate(clientId: String, privateKeyPem: String) async throws {
        let (_, nonceData) = try await apiRequest(method: "GET", endpoint: "/auth/nonce/\(clientId)", body: nil)
        guard let nonceObj = try JSONSerialization.jsonObject(with: nonceData) as? [String: Any],
              let nonce = nonceObj["nonce"] as? String else {
            throw QuadernoClientError.invalidResponse("無法取得 Quaderno 認證 Nonce")
        }
        let signed = try QuadernoCrypto.signNonceSha256Rsa(nonce: nonce, privateKeyPem: privateKeyPem)
        let (resp, _) = try await apiRequest(method: "PUT", endpoint: "/auth", body: [
            "client_id": clientId,
            "nonce_signed": signed
        ])
        let setCookie = resp.value(forHTTPHeaderField: "Set-Cookie") ?? ""
        guard !setCookie.isEmpty else {
            throw QuadernoClientError.invalidResponse("登入失敗：Quaderno 未回傳憑證 Cookie")
        }
        let firstPart = setCookie.split(separator: ";").first.map(String.init) ?? ""
        if let eqIdx = firstPart.firstIndex(of: "=") {
            credentialsCookie = String(firstPart[firstPart.index(after: eqIdx)...])
        } else {
            credentialsCookie = firstPart
        }
    }

    // MARK: - Device Status & Controls

    func getStatus() async throws -> DeviceStatus {
        let bat = try await apiRequestJson(method: "GET", endpoint: "/system/status/battery")
        let stor = try await apiRequestJson(method: "GET", endpoint: "/system/status/storage")
        let fw = (try? await apiRequestJson(method: "GET", endpoint: "/system/status/firmware_version")["value"] as? String) ?? "未知"
        let owner = (try? await apiRequestJson(method: "GET", endpoint: "/system/configs/owner")["value"] as? String) ?? ""
        let mac = (try? await apiRequestJson(method: "GET", endpoint: "/system/status/mac_address")["value"] as? String) ?? ""
        var btMac = (try? await apiRequestJson(method: "GET", endpoint: "/system/status/bt_mac_address")["value"] as? String) ?? ""
        if btMac.isEmpty {
            btMac = (try? await apiRequestJson(method: "GET", endpoint: "/system/status/bluetooth_address")["value"] as? String) ?? ""
        }
        let freeBytes = Self.parseInt64(stor["available"])
        let totalBytes = Self.parseInt64(stor["capacity"])
        let levelStr: String = {
            if let s = bat["level"] as? String { return s }
            if let n = bat["level"] as? NSNumber { return n.stringValue }
            return "?"
        }()
        return DeviceStatus(
            batteryLevel: levelStr,
            batteryStatus: bat["status"] as? String ?? "",
            storageFreeBytes: freeBytes,
            storageTotalBytes: totalBytes,
            firmwareVersion: fw,
            owner: owner,
            macAddress: mac,
            btAddress: btMac
        )
    }

    private static let rfc3986Unreserved = CharacterSet(
        charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    )

    private static func parseInt64(_ raw: Any?) -> Int64 {
        if let n = raw as? NSNumber { return n.int64Value }
        if let s = raw as? String {
            let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines)
            if let v = Int64(trimmed) { return v }
            if let d = Double(trimmed) { return Int64(d) }
        }
        return 0
    }

    func getStandbyTimeout() async throws -> String {
        let obj = try await apiRequestJson(method: "GET", endpoint: "/system/configs/timeout_to_standby")
        return obj["value"] as? String ?? ""
    }

    func setStandbyTimeout(_ value: String) async throws {
        _ = try await apiRequest(method: "PUT", endpoint: "/system/configs/timeout_to_standby", body: ["value": value])
    }

    func takeScreenshot() async throws -> Data {
        let (_, data) = try await apiRequest(method: "GET", endpoint: "/system/controls/screen_shot2?query=jpeg", body: nil)
        guard !data.isEmpty else { throw QuadernoClientError.invalidResponse("截圖內容為空") }
        return data
    }

    func openDocument(documentId: String, page: Int = 1) async throws {
        _ = try await apiRequest(method: "PUT", endpoint: "/viewer/controls/open2", body: [
            "document_id": documentId,
            "page": max(1, page)
        ])
    }

    // MARK: - Files & Folders CRUD

    func listEntries(remotePrefix: String = "Document") async throws -> [RemoteEntry] {
        let cleanPrefix = remotePrefix.trimmingCharacters(in: CharacterSet(charactersIn: "/")).isEmpty ? "Document" : remotePrefix.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let obj = try await apiRequestJson(
            method: "GET",
            endpoint: "/documents2?entry_type=all&fields=entry_id,entry_path,entry_name,entry_type,modified_date,file_size"
        )
        guard let list = obj["entry_list"] as? [[String: Any]] else { return [] }
        var out: [RemoteEntry] = []
        for item in list {
            let path = item["entry_path"] as? String ?? ""
            if path == cleanPrefix || path.hasPrefix("\(cleanPrefix)/") {
                out.append(RemoteEntry(
                    entryId: item["entry_id"] as? String ?? "",
                    entryPath: path,
                    entryName: item["entry_name"] as? String ?? String(path.split(separator: "/").last ?? ""),
                    entryType: item["entry_type"] as? String ?? "document",
                    modifiedDate: item["modified_date"] as? String ?? "",
                    fileSize: Self.parseInt64(item["file_size"])
                ))
            }
        }
        return out.sorted { lhs, rhs in
            if lhs.isFolder != rhs.isFolder { return lhs.isFolder }
            return lhs.entryPath.localizedCaseInsensitiveCompare(rhs.entryPath) == .orderedAscending
        }
    }

    func resolveObjectId(remotePath: String) async -> String? {
        let trimmed = remotePath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        // Must percent-encode "/" as "%2F" (matching Java URLEncoder.encode / dpt-rp1-py)
        guard let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: Self.rfc3986Unreserved) else { return nil }
        guard let obj = try? await apiRequestJson(method: "GET", endpoint: "/resolve/entry/path/\(encoded)"),
              let id = obj["entry_id"] as? String, !id.isEmpty else {
            return nil
        }
        return id
    }

    @discardableResult
    func ensureFolder(_ remoteFolder: String) async throws -> String {
        let clean = remoteFolder.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let normalized: String = {
            if clean.isEmpty || clean == "Document" { return "Document" }
            return clean.hasPrefix("Document/") ? clean : "Document/\(clean)"
        }()
        if let existing = await resolveObjectId(remotePath: normalized) { return existing }
        let parts = normalized.split(separator: "/").map(String.init)
        var current = parts[0]
        guard var currentId = await resolveObjectId(remotePath: current) else {
            throw QuadernoClientError.invalidResponse("無法解析 Quaderno 根目錄 Document")
        }
        for i in 1..<parts.count {
            let next = "\(current)/\(parts[i])"
            if let existing = await resolveObjectId(remotePath: next) {
                currentId = existing
            } else {
                do {
                    let (_, data) = try await apiRequest(method: "POST", endpoint: "/folders2", body: [
                        "folder_name": parts[i],
                        "parent_folder_id": currentId
                    ])
                    let obj = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
                    if let eid = obj["entry_id"] as? String, !eid.isEmpty {
                        currentId = eid
                    } else if let resolved = await resolveObjectId(remotePath: next) {
                        currentId = resolved
                    } else {
                        throw QuadernoClientError.invalidResponse("建立資料夾失敗：\(next)")
                    }
                } catch let QuadernoClientError.httpError(code, body) where code == 400 && body.contains("40007") {
                    if let resolved = await resolveObjectId(remotePath: next) {
                        currentId = resolved
                    } else {
                        throw QuadernoClientError.httpError(code, body)
                    }
                }
            }
            current = next
        }
        return currentId
    }

    /// Uploads a PDF with exact Content-Length multipart body (Quaderno requires Content-Length; rejects chunked with HTTP 411).
    @discardableResult
    func uploadPdf(data pdfData: Data, remoteDir: String, fileName: String) async throws -> String {
        let safeName = fileName.lowercased().hasSuffix(".pdf") ? fileName : "\(fileName).pdf"
        let cleanDir = remoteDir.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let normalizedDir: String = {
            if cleanDir.isEmpty || cleanDir == "Document" { return "Document" }
            return cleanDir.hasPrefix("Document/") ? cleanDir : "Document/\(cleanDir)"
        }()
        let fullRemotePath = "\(normalizedDir)/\(safeName)"

        let docId: String
        if let existingId = await resolveObjectId(remotePath: fullRemotePath) {
            docId = existingId
        } else {
            let parentId = try await ensureFolder(normalizedDir)
            let (_, respData) = try await apiRequest(method: "POST", endpoint: "/documents2", body: [
                "file_name": safeName,
                "parent_folder_id": parentId,
                "document_source": ""
            ])
            guard let obj = try JSONSerialization.jsonObject(with: respData) as? [String: Any],
                  let newId = obj["document_id"] as? String else {
                throw QuadernoClientError.invalidResponse("建立遠端文件失敗")
            }
            docId = newId
        }

        try await putMultipartFile(endpoint: "/documents/\(docId)/file", fileName: safeName, fileData: pdfData)
        return fullRemotePath
    }

    @discardableResult
    func uploadTemplate(data pdfData: Data, templateName: String) async throws -> String {
        let safeName = templateName.lowercased().hasSuffix(".pdf") ? templateName : "\(templateName).pdf"
        let (_, respData) = try await apiRequest(method: "POST", endpoint: "/viewer/configs/note_templates", body: [
            "templateName": safeName,
            "document_source": ""
        ])
        guard let obj = try JSONSerialization.jsonObject(with: respData) as? [String: Any],
              let tmplId = obj["note_template_id"] as? String else {
            throw QuadernoClientError.invalidResponse("建立筆記範本失敗")
        }
        try await putMultipartFile(endpoint: "/viewer/configs/note_templates/\(tmplId)/file", fileName: safeName, fileData: pdfData)
        return safeName
    }

    /// Zero-OOM disk-streaming PDF download via URLSession.download(for:) with NSFileCoordinator safe replace.
    func downloadPdf(documentId: String, to destinationURL: URL) async throws {
        guard let url = URL(string: "\(httpsBase)/documents/\(documentId)/file") else {
            throw QuadernoClientError.invalidAddress
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        if let cookie = credentialsCookie { req.setValue("Credentials=\(cookie)", forHTTPHeaderField: "Cookie") }
        let (tempURL, response) = try await session.download(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let code = (response as? HTTPURLResponse)?.statusCode ?? -1
            throw QuadernoClientError.httpError(code, "下載失敗")
        }
        try CoordinatedFileIO.copyReplacing(from: tempURL, to: destinationURL)
    }

    func copyDocument(documentId: String, targetFolder: String, newFileName: String? = nil) async throws {
        let folderId = try await ensureFolder(targetFolder)
        var body: [String: Any] = ["parent_folder_id": folderId]
        if let name = newFileName, !name.isEmpty { body["file_name"] = name }
        _ = try await apiRequest(method: "POST", endpoint: "/documents/\(documentId)/copy", body: body)
    }

    func moveDocument(documentId: String, targetFolder: String, newFileName: String? = nil) async throws {
        let folderId = try await ensureFolder(targetFolder)
        var body: [String: Any] = ["parent_folder_id": folderId]
        if let name = newFileName, !name.isEmpty { body["file_name"] = name }
        _ = try await apiRequest(method: "PUT", endpoint: "/documents/\(documentId)", body: body)
    }

    func renameFolder(folder: RemoteEntry, newName: String, allEntries: [RemoteEntry]) async throws {
        let cleanName = newName.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "/", with: "_")
        guard !cleanName.isEmpty else { throw QuadernoClientError.invalidResponse("資料夾名稱不可為空") }
        let parentPath = folder.entryPath.components(separatedBy: "/").dropLast().joined(separator: "/")
        let normalizedParent = parentPath.isEmpty ? "Document" : parentPath
        let parentId = try await ensureFolder(normalizedParent)
        if (try? await apiRequest(method: "PUT", endpoint: "/folders/\(folder.entryId)", body: [
            "folder_name": cleanName,
            "parent_folder_id": parentId
        ])) != nil {
            return
        }
        // Fallback for firmwares rejecting PUT /folders/{id}
        let newPath = "\(normalizedParent)/\(cleanName)"
        _ = try await ensureFolder(newPath)
        let prefix = "\(folder.entryPath)/"
        for doc in allEntries where !doc.isFolder && doc.entryPath.hasPrefix(prefix) {
            let relDir = String(doc.entryPath.dropFirst(prefix.count)).components(separatedBy: "/").dropLast().joined(separator: "/")
            let destDir = relDir.isEmpty ? newPath : "\(newPath)/\(relDir)"
            try await moveDocument(documentId: doc.entryId, targetFolder: destDir, newFileName: doc.entryName)
        }
        try await deleteEntryRecursive(entry: folder, allEntries: allEntries)
    }

    func deleteEntryRecursive(entry: RemoteEntry, allEntries: [RemoteEntry]) async throws {
        if !entry.isFolder {
            _ = try await apiRequest(method: "DELETE", endpoint: "/documents/\(entry.entryId)", body: nil)
            return
        }
        let prefix = "\(entry.entryPath)/"
        let children = allEntries.filter { $0.entryPath.hasPrefix(prefix) }
        for doc in children where !doc.isFolder {
            _ = try? await apiRequest(method: "DELETE", endpoint: "/documents/\(doc.entryId)", body: nil)
        }
        let subfolders = children.filter(\.isFolder).sorted {
            $0.entryPath.filter { $0 == "/" }.count > $1.entryPath.filter { $0 == "/" }.count
        }
        for sub in subfolders {
            _ = try? await apiRequest(method: "DELETE", endpoint: "/folders/\(sub.entryId)", body: nil)
        }
        _ = try await apiRequest(method: "DELETE", endpoint: "/folders/\(entry.entryId)", body: nil)
    }

    // MARK: - Low-level HTTP Helpers

    private func putMultipartFile(endpoint: String, fileName: String, fileData: Data) async throws {
        guard let url = URL(string: "\(httpsBase)\(endpoint)") else { throw QuadernoClientError.invalidAddress }
        let boundary = "QuadernoBoundary-\(UUID().uuidString)"
        let encodedName = fileName.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? fileName
        var body = Data()
        body.append(Data("--\(boundary)\r\n".utf8))
        body.append(Data("Content-Disposition: form-data; name=\"file\"; filename=\"\(encodedName)\"\r\n".utf8))
        body.append(Data("Content-Type: application/octet-stream\r\n\r\n".utf8))
        body.append(fileData)
        body.append(Data("\r\n--\(boundary)--\r\n".utf8))

        var req = URLRequest(url: url)
        req.httpMethod = "PUT"
        req.setValue("multipart/form-data; boundary=\(boundary)", forHTTPHeaderField: "Content-Type")
        req.setValue("\(body.count)", forHTTPHeaderField: "Content-Length")
        if let cookie = credentialsCookie { req.setValue("Credentials=\(cookie)", forHTTPHeaderField: "Cookie") }
        req.httpBody = body

        let (respData, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let code = (response as? HTTPURLResponse)?.statusCode ?? -1
            let text = String(data: respData, encoding: .utf8) ?? ""
            throw QuadernoClientError.httpError(code, text)
        }
    }

    private func regRequestJson(method: String, endpoint: String, body: [String: Any]?) async throws -> [String: Any] {
        let data = try await regRequest(method: method, endpoint: endpoint, body: body)
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw QuadernoClientError.invalidResponse("配對回應非合法 JSON")
        }
        return obj
    }

    private func regRequest(method: String, endpoint: String, body: [String: Any]?) async throws -> Data {
        guard let url = URL(string: "\(regBase)\(endpoint)") else { throw QuadernoClientError.invalidAddress }
        var req = URLRequest(url: url)
        req.httpMethod = method
        if let body {
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
            req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            let code = (response as? HTTPURLResponse)?.statusCode ?? -1
            let text = String(data: data, encoding: .utf8) ?? ""
            throw QuadernoClientError.httpError(code, text)
        }
        return data
    }

    private func apiRequestJson(method: String, endpoint: String, body: [String: Any]? = nil) async throws -> [String: Any] {
        let (_, data) = try await apiRequest(method: method, endpoint: endpoint, body: body)
        guard let obj = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw QuadernoClientError.invalidResponse("API 回應非合法 JSON")
        }
        return obj
    }

    private func apiRequest(method: String, endpoint: String, body: [String: Any]?) async throws -> (HTTPURLResponse, Data) {
        guard let url = URL(string: "\(httpsBase)\(endpoint)") else { throw QuadernoClientError.invalidAddress }
        var req = URLRequest(url: url)
        req.httpMethod = method
        if let cookie = credentialsCookie { req.setValue("Credentials=\(cookie)", forHTTPHeaderField: "Cookie") }
        if let body {
            req.httpBody = try JSONSerialization.data(withJSONObject: body)
            req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        } else if method == "POST" || method == "PUT" {
            req.httpBody = Data("{}".utf8)
            req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        let (data, response) = try await session.data(for: req)
        guard let http = response as? HTTPURLResponse else {
            throw QuadernoClientError.invalidResponse("無效的 HTTP 回應")
        }
        guard (200..<300).contains(http.statusCode) else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw QuadernoClientError.httpError(http.statusCode, text)
        }
        return (http, data)
    }
}
