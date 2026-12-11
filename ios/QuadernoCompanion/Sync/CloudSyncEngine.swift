import Foundation

struct SyncReport {
    var uploaded: [String] = []
    var downloaded: [String] = []
    var extractedNotes: [String] = []
    var latestRemoteEntries: [RemoteEntry] = []
}

/// Synchronizes a user-chosen iOS Files / iCloud Drive folder (Security-Scoped URL)
/// with a Quaderno remote directory (bi-directional, upload-only, or download-only).
enum CloudSyncEngine {
    static func runSync(
        settings: SettingsStore,
        dryRun: Bool,
        onLog: @escaping (String) -> Void
    ) async throws -> SyncReport {
        guard !settings.deviceAddr.isEmpty, settings.isPaired else {
            throw QuadernoClientError.invalidResponse("請先於「連線」分頁設定 Quaderno IP 並完成配對")
        }
        guard let localRoot = SettingsStore.resolveBookmark(settings.syncFolderBookmark) else {
            throw QuadernoClientError.invalidResponse("請先選擇「同步資料夾」")
        }
        let accessed = localRoot.startAccessingSecurityScopedResource()
        defer { if accessed { localRoot.stopAccessingSecurityScopedResource() } }

        let remoteRoot = settings.remoteSyncDir.trimmingCharacters(in: CharacterSet(charactersIn: "/")).isEmpty
            ? "Document"
            : settings.remoteSyncDir.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let direction = settings.syncDirection
        let allowUpload = direction == "both" || direction == "upload"
        let allowDownload = direction == "both" || direction == "download"

        onLog("正在連線 Quaderno (\(settings.deviceAddr))...")
        let client = QuadernoClient(addr: settings.deviceAddr)
        try await client.authenticate(clientId: settings.clientId, privateKeyPem: settings.privateKeyPem)
        _ = try await client.ensureFolder(remoteRoot)

        let remoteEntries = try await client.listEntries(remotePrefix: remoteRoot)
        let remoteDocs = Dictionary(uniqueKeysWithValues: remoteEntries.filter { !$0.isFolder }.map { entry -> (String, RemoteEntry) in
            let rel = String(entry.entryPath.dropFirst(remoteRoot.count)).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            return (rel, entry)
        })

        // Walk local Files / iCloud Drive folder for PDF files
        let fm = FileManager.default
        let rootStdPath = localRoot.resolvingSymlinksInPath().path
        var localDocs: [String: URL] = [:]
        if let enumerator = fm.enumerator(at: localRoot, includingPropertiesForKeys: [.isRegularFileKey, .contentModificationDateKey], options: [.skipsHiddenFiles]) {
            for case let fileURL as URL in enumerator {
                if fileURL.pathExtension.lowercased() == "pdf" {
                    let fileStdPath = fileURL.resolvingSymlinksInPath().path
                    let rel = fileStdPath.replacingOccurrences(of: rootStdPath, with: "").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                    if !rel.hasPrefix(".quaderno_backup") {
                        localDocs[rel] = fileURL
                    }
                }
            }
        }

        let allKeys = Set(localDocs.keys).union(remoteDocs.keys).sorted()
        var report = SyncReport()
        let notesOutDir = SettingsStore.resolveBookmark(settings.notesOutputBookmark)

        for relPath in allKeys {
            let localURL = localDocs[relPath]
            let remoteEntry = remoteDocs[relPath]

            let localMtimeMs: Int64 = {
                guard let u = localURL,
                      let vals = try? u.resourceValues(forKeys: [.contentModificationDateKey]),
                      let d = vals.contentModificationDate else { return 0 }
                return Int64(d.timeIntervalSince1970 * 1000)
            }()
            let remoteMtimeMs = remoteEntry?.modifiedEpochMs ?? 0

            let shouldUpload: Bool = {
                guard allowUpload, localURL != nil else { return false }
                if remoteEntry == nil { return true }
                return localMtimeMs > remoteMtimeMs + 3000
            }()

            let shouldDownload: Bool = {
                guard allowDownload, remoteEntry != nil else { return false }
                if localURL == nil { return true }
                return remoteMtimeMs > localMtimeMs + 3000
            }()

            if shouldUpload, let srcURL = localURL {
                onLog(dryRun ? "[預覽上傳] \(relPath)" : "↑ 上傳：\(relPath)")
                if !dryRun {
                    let data = try CoordinatedFileIO.readData(from: srcURL)
                    let subDir = (relPath as NSString).deletingLastPathComponent
                    let destDir = subDir.isEmpty ? remoteRoot : "\(remoteRoot)/\(subDir)"
                    let fileName = (relPath as NSString).lastPathComponent
                    try await client.uploadPdf(data: data, remoteDir: destDir, fileName: fileName)
                }
                report.uploaded.append(relPath)
            } else if shouldDownload, let rem = remoteEntry {
                onLog(dryRun ? "[預覽下載] \(relPath)" : "↓ 下載：\(relPath)")
                if !dryRun {
                    let destURL = localRoot.appendingPathComponent(relPath)
                    if settings.backupBeforeOverwrite && fm.fileExists(atPath: destURL.path) {
                        let backupDir = localRoot.appendingPathComponent(".quaderno_backup", isDirectory: true)
                        try? fm.createDirectory(at: backupDir, withIntermediateDirectories: true)
                        let stamp = Int(Date().timeIntervalSince1970)
                        let backupDest = backupDir.appendingPathComponent("\(stamp)_\(destURL.lastPathComponent)")
                        try? fm.copyItem(at: destURL, to: backupDest)
                    }
                    try await client.downloadPdf(documentId: rem.entryId, to: destURL)
                    if settings.autoExtractOnSync, let extracted = NotesExtractor.extract(from: destURL, sourceName: rem.entryName) {
                        let outDir = notesOutDir ?? localRoot
                        if let mdName = try? NotesExtractor.saveResult(extracted, into: outDir) {
                            report.extractedNotes.append(mdName)
                            onLog("✎ 已自動擷取手寫筆記：\(mdName)")
                        }
                    }
                }
                report.downloaded.append(relPath)
            }
        }

        if !dryRun {
            if let fresh = try? await client.listEntries(remotePrefix: "Document") {
                report.latestRemoteEntries = fresh
            }
        }
        return report
    }
}
