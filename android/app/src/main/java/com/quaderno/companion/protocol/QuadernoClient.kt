package com.quaderno.companion.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.net.URLEncoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class RemoteEntry(
    val entryId: String,
    val entryPath: String,
    val entryName: String,
    val entryType: String, // "document" or "folder"
    val modifiedDate: String,
    val fileSize: Long = 0L
) {
    val isFolder: Boolean get() = entryType == "folder"
    val modifiedEpochMs: Long
        get() = runCatching {
            val norm = if (modifiedDate.endsWith("Z")) modifiedDate else "${modifiedDate}Z"
            Instant.parse(norm).toEpochMilli()
        }.getOrDefault(0L)
}

data class DeviceStatus(
    val batteryLevel: String,
    val batteryStatus: String,
    val storageFreeMb: Long,
    val storageTotalMb: Long,
    val firmwareVersion: String,
    val owner: String,
    val macAddress: String,
    val storageFreeBytes: Long = storageFreeMb * 1024L * 1024L,
    val storageTotalBytes: Long = storageTotalMb * 1024L * 1024L,
    val btAddress: String = ""
) {
    val storageFreePercent: Int
        get() = if (storageTotalBytes > 0L) {
            ((storageFreeBytes * 100.0) / storageTotalBytes).toInt().coerceIn(0, 100)
        } else 0

    val storageFreeGb: Double get() = storageFreeBytes / (1024.0 * 1024.0 * 1024.0)
    val storageTotalGb: Double get() = storageTotalBytes / (1024.0 * 1024.0 * 1024.0)
}

/** Holds transient Diffie-Hellman handshake state between PIN request and PIN submission. */
data class PairingSession(
    val addr: String,
    val n1: ByteArray,
    val n2: ByteArray,
    val mac: ByteArray,
    val yb: ByteArray,
    val ya: ByteArray,
    val authKey: ByteArray,
    val keyWrapKey: ByteArray,
    val eHash: ByteArray,
    val m3hmac: ByteArray
)

data class PairingCredentials(
    val clientId: String,
    val privateKeyPem: String,
    val caCertPem: String
)

/**
 * Native Kotlin client for Fujitsu Quaderno A4 Gen 2 / Sony Digital Paper API.
 * Communicates directly over local Wi-Fi (HTTP :8080 for pairing, HTTPS :8443 for API).
 */
class QuadernoClient(val addr: String) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val octetMedia = "application/octet-stream".toMediaType()
    private val httpClient: OkHttpClient = buildInsecureLanClient()

    @Volatile
    private var credentialsCookie: String? = null

    private val httpsBase: String
        get() = if (addr.contains(":")) "https://$addr" else "https://$addr:8443"

    private val regBase: String
        get() = "http://${addr.substringBefore(":")}:8080"

    /** Step 1 of pairing: request Quaderno to display the 8-digit PIN on screen. */
    suspend fun beginPairing(): PairingSession = withContext(Dispatchers.IO) {
        // Reset any previous unfinished pairing session
        runCatching { regRequest("PUT", "/register/cleanup", null) }

        val m1 = JSONObject(regRequest("POST", "/register/pin", null))
        val n1 = QuadernoCrypto.b64Decode(m1.getString("a"))
        val mac = QuadernoCrypto.b64Decode(m1.getString("b"))
        val yb = QuadernoCrypto.b64Decode(m1.getString("c"))
        val ybInt = BigInteger(1, yb)

        val n2 = QuadernoCrypto.randomBytes(16)
        val dhPriv = QuadernoCrypto.generateDhPrivateKey()
        val yaInt = QuadernoCrypto.dhPublicKey(dhPriv)
        // Exact dpt-rp1-py wire format: leading 0x00 + 256-byte big-endian ya
        val ya = byteArrayOf(0x00) + QuadernoCrypto.toFixedBytes(yaInt, 256)

        val zzInt = QuadernoCrypto.dhSharedSecret(ybInt, dhPriv)
        val zz = QuadernoCrypto.toFixedBytes(zzInt, 256)

        val derived = QuadernoCrypto.pbkdf2HmacSha256(
            passwordBytes = zz,
            salt = n1 + mac + n2,
            iterations = 10000,
            dkLen = 48
        )
        val authKey = derived.copyOfRange(0, 32)
        val keyWrapKey = derived.copyOfRange(32, 48)

        val m2hmac = QuadernoCrypto.hmacSha256(authKey, n1, mac, yb, n1, n2, mac, ya)
        val m2 = JSONObject().apply {
            put("a", QuadernoCrypto.b64Encode(n1))
            put("b", QuadernoCrypto.b64Encode(n2))
            put("c", QuadernoCrypto.b64Encode(mac))
            put("d", QuadernoCrypto.b64Encode(ya))
            put("e", QuadernoCrypto.b64Encode(m2hmac))
        }

        val m3 = JSONObject(regRequest("POST", "/register/hash", m2))
        val m3n2 = QuadernoCrypto.b64Decode(m3.getString("a"))
        if (!m3n2.contentEquals(n2)) throw IOException("配對失敗：裝置回傳 Nonce N2 不符")

        val eHash = QuadernoCrypto.b64Decode(m3.getString("b"))
        val m3hmac = QuadernoCrypto.b64Decode(m3.getString("e"))
        val expectedM3 = QuadernoCrypto.hmacSha256(authKey, n1, n2, mac, ya, m2hmac, n2, eHash)
        if (!m3hmac.contentEquals(expectedM3)) throw IOException("配對失敗：M3 HMAC 驗證不符")

        PairingSession(
            addr = addr,
            n1 = n1,
            n2 = n2,
            mac = mac,
            yb = yb,
            ya = ya,
            authKey = authKey,
            keyWrapKey = keyWrapKey,
            eHash = eHash,
            m3hmac = m3hmac
        )
    }

    /** Step 2 of pairing: submit the PIN shown on Quaderno and register our RSA-2048 keypair. */
    suspend fun finishPairing(session: PairingSession, pin: String): PairingCredentials =
        withContext(Dispatchers.IO) {
            val cleanPin = pin.trim()
            val psk = QuadernoCrypto.hmacSha256(session.authKey, cleanPin.toByteArray(Charsets.UTF_8))
            val rs = QuadernoCrypto.randomBytes(16)
            val rHash = QuadernoCrypto.hmacSha256(session.authKey, rs, psk, session.yb, session.ya)
            val wrappedRs = QuadernoCrypto.wrap(rs, session.authKey, session.keyWrapKey)

            val m4hmac = QuadernoCrypto.hmacSha256(
                session.authKey,
                session.n2,
                session.eHash,
                session.m3hmac,
                session.n1,
                rHash,
                wrappedRs
            )
            val m4 = JSONObject().apply {
                put("a", QuadernoCrypto.b64Encode(session.n1))
                put("b", QuadernoCrypto.b64Encode(rHash))
                put("d", QuadernoCrypto.b64Encode(wrappedRs))
                put("e", QuadernoCrypto.b64Encode(m4hmac))
            }

            val m5 = JSONObject(regRequest("POST", "/register/ca", m4))
            val m5n2 = QuadernoCrypto.b64Decode(m5.getString("a"))
            if (!m5n2.contentEquals(session.n2)) throw IOException("PIN 驗證失敗：Nonce N2 不符")

            val wrappedEsCert = QuadernoCrypto.b64Decode(m5.getString("d"))
            val m5hmac = QuadernoCrypto.b64Decode(m5.getString("e"))
            val expectedM5 = QuadernoCrypto.hmacSha256(
                session.authKey,
                session.n1,
                rHash,
                wrappedRs,
                m4hmac,
                session.n2,
                wrappedEsCert
            )
            if (!m5hmac.contentEquals(expectedM5)) throw IOException("PIN 驗證失敗：M5 HMAC 不符（請確認 PIN 碼是否輸入正確）")

            val esCert = QuadernoCrypto.unwrap(wrappedEsCert, session.authKey, session.keyWrapKey)
            val es = esCert.copyOfRange(0, 16)
            val certPem = String(esCert.copyOfRange(16, esCert.size), Charsets.UTF_8)

            val expectedEHash = QuadernoCrypto.hmacSha256(session.authKey, es, psk, session.yb, session.ya)
            if (!expectedEHash.contentEquals(session.eHash)) {
                throw IOException("PIN 驗證失敗：eHash 不符（請重新確認 Quaderno 螢幕上的 PIN 碼）")
            }

            // Generate RSA-2048 identity keypair for future passwordless logins
            val keyPair = QuadernoCrypto.generateRsa2048KeyPair()
            val pubPem = QuadernoCrypto.encodePublicKeyPem(keyPair.public)
            val privPem = QuadernoCrypto.encodePrivateKeyPem(keyPair.private)
            val deviceId = UUID.randomUUID().toString()

            val payload = deviceId.toByteArray(Charsets.UTF_8) + pubPem.toByteArray(Charsets.UTF_8)
            val wrappedDidPub = QuadernoCrypto.wrap(payload, session.authKey, session.keyWrapKey)
            val m6hmac = QuadernoCrypto.hmacSha256(
                session.authKey,
                session.n2,
                wrappedEsCert,
                m5hmac,
                session.n1,
                wrappedDidPub
            )
            val m6 = JSONObject().apply {
                put("a", QuadernoCrypto.b64Encode(session.n1))
                put("d", QuadernoCrypto.b64Encode(wrappedDidPub))
                put("e", QuadernoCrypto.b64Encode(m6hmac))
            }

            regRequest("POST", "/register", m6)
            runCatching { regRequest("PUT", "/register/cleanup", null) }

            PairingCredentials(
                clientId = deviceId,
                privateKeyPem = privPem,
                caCertPem = certPem
            )
        }

    /** Authenticate with saved clientId & RSA private key PEM; stores session Credentials cookie. */
    suspend fun authenticate(clientId: String, privateKeyPem: String) = withContext(Dispatchers.IO) {
        val nonceJson = JSONObject(apiRequest("GET", "/auth/nonce/$clientId", null).second)
        val nonce = nonceJson.getString("nonce")
        val signed = QuadernoCrypto.signNonceSha256Rsa(nonce, privateKeyPem)
        val body = JSONObject().apply {
            put("client_id", clientId)
            put("nonce_signed", signed)
        }
        val (headers, _) = apiRequest("PUT", "/auth", body)
        val setCookie = headers.values("Set-Cookie").firstOrNull()
            ?: throw IOException("登入失敗：Quaderno 未回傳憑證 Cookie")
        val token = setCookie.substringBefore(";").substringAfter("=")
        credentialsCookie = token
    }

    suspend fun getStatus(): DeviceStatus = withContext(Dispatchers.IO) {
        val bat = JSONObject(apiRequest("GET", "/system/status/battery", null).second)
        val stor = JSONObject(apiRequest("GET", "/system/status/storage", null).second)
        val fw = JSONObject(apiRequest("GET", "/system/status/firmware_version", null).second)
            .optString("value", "未知")
        val owner = runCatching {
            JSONObject(apiRequest("GET", "/system/configs/owner", null).second).optString("value", "")
        }.getOrDefault("")
        val mac = runCatching {
            JSONObject(apiRequest("GET", "/system/status/mac_address", null).second).optString("value", "")
        }.getOrDefault("")
        val btMac = runCatching {
            JSONObject(apiRequest("GET", "/system/status/bt_mac_address", null).second).optString("value", "")
        }.getOrDefault("").ifBlank {
            runCatching {
                JSONObject(apiRequest("GET", "/system/status/bluetooth_address", null).second).optString("value", "")
            }.getOrDefault("")
        }

        val freeBytes = stor.optLong("available", 0L)
        val totalBytes = stor.optLong("capacity", 0L)
        DeviceStatus(
            batteryLevel = bat.optString("level", "?"),
            batteryStatus = bat.optString("status", ""),
            storageFreeMb = freeBytes / (1024L * 1024L),
            storageTotalMb = totalBytes / (1024L * 1024L),
            firmwareVersion = fw,
            owner = owner,
            macAddress = mac,
            storageFreeBytes = freeBytes,
            storageTotalBytes = totalBytes,
            btAddress = btMac
        )
    }

    suspend fun listEntries(remotePrefix: String = "Document"): List<RemoteEntry> =
        withContext(Dispatchers.IO) {
            val cleanPrefix = remotePrefix.trim('/').ifBlank { "Document" }
            val json = JSONObject(
                apiRequest(
                    "GET",
                    "/documents2?entry_type=all&fields=entry_id,entry_path,entry_name,entry_type,modified_date,file_size",
                    null
                ).second
            )
            val arr = json.optJSONArray("entry_list") ?: return@withContext emptyList()
            val out = ArrayList<RemoteEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val path = obj.optString("entry_path", "")
                if (path == cleanPrefix || path.startsWith("$cleanPrefix/")) {
                    out.add(
                        RemoteEntry(
                            entryId = obj.optString("entry_id", ""),
                            entryPath = path,
                            entryName = obj.optString("entry_name", path.substringAfterLast('/')),
                            entryType = obj.optString("entry_type", "document"),
                            modifiedDate = obj.optString("modified_date", ""),
                            fileSize = obj.optLong("file_size", 0L)
                        )
                    )
                }
            }
            out.sortedWith(compareBy<RemoteEntry> { !it.isFolder }.thenBy { it.entryPath.lowercase() })
        }

    suspend fun resolveObjectId(remotePath: String): String? = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(remotePath.trim('/'), "UTF-8")
        val req = Request.Builder()
            .url("$httpsBase/resolve/entry/path/$encoded")
            .apply { credentialsCookie?.let { header("Cookie", "Credentials=$it") } }
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val txt = resp.body?.string() ?: return@withContext null
            JSONObject(txt).optString("entry_id", "").takeIf { it.isNotBlank() }
        }
    }

    suspend fun ensureFolder(remoteFolder: String): String = withContext(Dispatchers.IO) {
        val clean = remoteFolder.trim('/').ifBlank { "Document" }
        val normalized = if (clean == "Document" || clean.startsWith("Document/")) clean else "Document/$clean"
        resolveObjectId(normalized)?.let { return@withContext it }

        val parts = normalized.split('/')
        var current = parts[0]
        var currentId = resolveObjectId(current) ?: throw IOException("無法解析 Quaderno 根目錄 Document")
        for (i in 1 until parts.size) {
            val next = "$current/${parts[i]}"
            val existing = resolveObjectId(next)
            if (existing != null) {
                currentId = existing
            } else {
                val payload = JSONObject().apply {
                    put("folder_name", parts[i])
                    put("parent_folder_id", currentId)
                }
                val (_, respBody) = apiRequest("POST", "/folders2", payload)
                currentId = JSONObject(respBody).optString("entry_id")
                    .ifBlank { resolveObjectId(next) ?: throw IOException("建立資料夾失敗：$next") }
            }
            current = next
        }
        currentId
    }

    suspend fun uploadPdf(
        pdfBytes: ByteArray,
        remoteDir: String,
        fileName: String
    ): String = uploadPdfBody(pdfBytes.toRequestBody(octetMedia), remoteDir, fileName)

    /** Zero-OOM streaming PDF upload directly from a local File. */
    suspend fun uploadPdfFromFile(
        file: java.io.File,
        remoteDir: String,
        fileName: String = file.name
    ): String = uploadPdfBody(file.asRequestBody(octetMedia), remoteDir, fileName)

    /**
     * Zero-OOM streaming PDF upload directly from an Android ContentResolver Uri.
     * Quaderno's embedded HTTP server strictly requires Content-Length (rejects chunked encoding with HTTP 411),
     * so we resolve exact byte length first or stream via a temporary file if the provider reports unknown length.
     */
    suspend fun uploadPdfFromUri(
        contentResolver: android.content.ContentResolver,
        uri: android.net.Uri,
        remoteDir: String,
        fileName: String,
        cacheDir: java.io.File? = null
    ): String = withContext(Dispatchers.IO) {
        val exactLength = resolveUriByteLength(contentResolver, uri)
        if (exactLength >= 0L) {
            val streamBody = object : okhttp3.RequestBody() {
                override fun contentType() = octetMedia
                override fun contentLength(): Long = exactLength
                override fun writeTo(sink: okio.BufferedSink) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            sink.write(buf, 0, read)
                        }
                    } ?: throw IOException("無法開啟檔案串流：$fileName")
                }
            }
            return@withContext uploadPdfBody(streamBody, remoteDir, fileName)
        }

        val tmpFile = java.io.File.createTempFile("q_upload_", ".pdf", cacheDir)
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                tmpFile.outputStream().buffered(64 * 1024).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IOException("無法開啟檔案串流：$fileName")
            uploadPdfFromFile(tmpFile, remoteDir, fileName)
        } finally {
            tmpFile.delete()
        }
    }

    private fun resolveUriByteLength(
        contentResolver: android.content.ContentResolver,
        uri: android.net.Uri
    ): Long {
        val afdLen = runCatching {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        if (afdLen >= 0L) return afdLen

        return runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else -1L
                } else -1L
            }
        }.getOrNull() ?: -1L
    }

    private suspend fun uploadPdfBody(
        body: okhttp3.RequestBody,
        remoteDir: String,
        fileName: String
    ): String = withContext(Dispatchers.IO) {
        val safeName = if (fileName.lowercase().endsWith(".pdf")) fileName else "$fileName.pdf"
        val cleanDir = remoteDir.trim('/').ifBlank { "Document" }
        val normalizedDir = if (cleanDir == "Document" || cleanDir.startsWith("Document/")) cleanDir else "Document/$cleanDir"
        val fullRemotePath = "$normalizedDir/$safeName"

        val existingId = resolveObjectId(fullRemotePath)
        val docId = if (existingId != null) {
            existingId
        } else {
            val parentId = ensureFolder(normalizedDir)
            val meta = JSONObject().apply {
                put("file_name", safeName)
                put("parent_folder_id", parentId)
                put("document_source", "")
            }
            val (_, resp) = apiRequest("POST", "/documents2", meta)
            JSONObject(resp).getString("document_id")
        }

        val encName = URLEncoder.encode(safeName, "UTF-8")
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", encName, body)
            .build()

        val req = Request.Builder()
            .url("$httpsBase/documents/$docId/file")
            .apply { credentialsCookie?.let { header("Cookie", "Credentials=$it") } }
            .put(multipart)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("上傳 PDF 失敗 (HTTP ${resp.code}): ${resp.body?.string()}")
            }
        }
        fullRemotePath
    }

    suspend fun uploadTemplate(pdfBytes: ByteArray, templateName: String): String =
        withContext(Dispatchers.IO) {
            val safeName = if (templateName.lowercase().endsWith(".pdf")) templateName else "$templateName.pdf"
            val info = JSONObject().apply {
                put("templateName", safeName)
                put("document_source", "")
            }
            val (_, resp) = apiRequest("POST", "/viewer/configs/note_templates", info)
            val tmplId = JSONObject(resp).getString("note_template_id")

            val encName = URLEncoder.encode(safeName, "UTF-8")
            val multipart = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", encName, pdfBytes.toRequestBody(octetMedia))
                .build()

            val req = Request.Builder()
                .url("$httpsBase/viewer/configs/note_templates/$tmplId/file")
                .apply { credentialsCookie?.let { header("Cookie", "Credentials=$it") } }
                .put(multipart)
                .build()
            httpClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("上傳筆記範本失敗 (HTTP ${r.code})")
            }
            safeName
        }

    /**
     * Zero-OOM streaming download directly into an OutputStream in 64 KB chunks.
     * Supports arbitrarily large PDFs (200 MB, 500 MB+) without exhausting Android JVM heap.
     */
    suspend fun downloadPdfToStream(
        documentId: String,
        output: java.io.OutputStream,
        onBytesCopied: (Long) -> Unit = {}
    ): Long = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$httpsBase/documents/$documentId/file")
            .apply { credentialsCookie?.let { header("Cookie", "Credentials=$it") } }
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("下載失敗 (HTTP ${resp.code})")
            val body = resp.body ?: throw IOException("下載內容為空")
            var total = 0L
            body.byteStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                    total += n
                    onBytesCopied(total)
                }
                output.flush()
            }
            total
        }
    }

    /** Zero-OOM streaming download directly into a local File. */
    suspend fun downloadPdfToFile(
        documentId: String,
        destFile: java.io.File,
        onBytesCopied: (Long) -> Unit = {}
    ): Long = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        destFile.outputStream().buffered(64 * 1024).use { out ->
            downloadPdfToStream(documentId, out, onBytesCopied)
        }
    }

    suspend fun downloadPdfById(documentId: String): ByteArray = withContext(Dispatchers.IO) {
        val baos = java.io.ByteArrayOutputStream()
        downloadPdfToStream(documentId, baos)
        baos.toByteArray()
    }

    suspend fun deleteDocumentById(documentId: String) = withContext(Dispatchers.IO) {
        apiRequest("DELETE", "/documents/$documentId", null)
    }

    suspend fun deleteFolderById(folderId: String) = withContext(Dispatchers.IO) {
        apiRequest("DELETE", "/folders/$folderId", null)
    }

    /**
     * Copy a document into targetFolderPath (auto-creating the folder if needed).
     * If newFileName is provided, the copy receives that filename.
     */
    suspend fun copyDocument(
        documentId: String,
        targetFolderPath: String,
        newFileName: String? = null
    ) = withContext(Dispatchers.IO) {
        val folderId = ensureFolder(targetFolderPath)
        val payload = JSONObject().apply {
            put("parent_folder_id", folderId)
            if (!newFileName.isNullOrBlank()) {
                put("file_name", newFileName)
            }
        }
        apiRequest("POST", "/documents/$documentId/copy", payload)
    }

    /**
     * Move and/or rename a document into targetFolderPath (auto-creating the folder if needed).
     */
    suspend fun moveDocument(
        documentId: String,
        targetFolderPath: String,
        newFileName: String? = null
    ) = withContext(Dispatchers.IO) {
        val folderId = ensureFolder(targetFolderPath)
        val payload = JSONObject().apply {
            put("parent_folder_id", folderId)
            if (!newFileName.isNullOrBlank()) {
                put("file_name", newFileName)
            }
        }
        apiRequest("PUT", "/documents/$documentId", payload)
    }

    /**
     * Rename a folder in-place (with fallback to create-new + move nested documents + delete-old
     * in case firmware rejects direct PUT /folders/{id}).
     */
    suspend fun renameFolder(
        folder: RemoteEntry,
        newFolderName: String,
        allEntries: List<RemoteEntry>
    ) = withContext(Dispatchers.IO) {
        val cleanName = newFolderName.trim().replace('/', '_').replace('\\', '_')
        require(cleanName.isNotBlank()) { "資料夾名稱不可為空" }
        val directAttempt = runCatching {
            val payload = JSONObject().apply { put("folder_name", cleanName) }
            apiRequest("PUT", "/folders/${folder.entryId}", payload)
        }
        if (directAttempt.isSuccess) return@withContext

        // Fallback: recreate under same parent, move all nested files preserving subfolders, delete old tree
        val parentPath = folder.entryPath.substringBeforeLast('/', "Document")
        val newRootPath = "$parentPath/$cleanName"
        ensureFolder(newRootPath)
        val prefix = "${folder.entryPath}/"
        val nestedDocs = allEntries.filter { !it.isFolder && it.entryPath.startsWith(prefix) }
        val nestedFolders = allEntries.filter { it.isFolder && it.entryPath.startsWith(prefix) }
        nestedFolders.forEach { sub ->
            val rel = sub.entryPath.removePrefix(prefix)
            ensureFolder("$newRootPath/$rel")
        }
        nestedDocs.forEach { doc ->
            val rel = doc.entryPath.removePrefix(prefix)
            val relDir = rel.substringBeforeLast('/', "")
            val destFolder = if (relDir.isBlank()) newRootPath else "$newRootPath/$relDir"
            moveDocument(doc.entryId, destFolder, null)
        }
        deleteEntryRecursive(folder, allEntries)
    }

    /**
     * Delete either a single document or a folder (recursively deleting nested children bottom-up).
     */
    suspend fun deleteEntryRecursive(entry: RemoteEntry, allEntries: List<RemoteEntry>) =
        withContext(Dispatchers.IO) {
            if (!entry.isFolder) {
                deleteDocumentById(entry.entryId)
                return@withContext
            }
            val prefix = "${entry.entryPath}/"
            val children = allEntries.filter { it.entryPath.startsWith(prefix) }
            // Delete documents first, then deepest subfolders before parent folder
            children.filter { !it.isFolder }.forEach { doc ->
                runCatching { deleteDocumentById(doc.entryId) }
            }
            children.filter { it.isFolder }
                .sortedByDescending { it.entryPath.count { ch -> ch == '/' } }
                .forEach { folder ->
                    runCatching { deleteFolderById(folder.entryId) }
                }
            deleteFolderById(entry.entryId)
        }

    suspend fun openDocument(documentId: String, page: Int = 1) = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("document_id", documentId)
            put("page", page)
        }
        apiRequest("PUT", "/viewer/controls/open2", body)
    }

    suspend fun getStandbyTimeout(): String = withContext(Dispatchers.IO) {
        JSONObject(apiRequest("GET", "/system/configs/timeout_to_standby", null).second)
            .optString("value", "")
    }

    suspend fun setStandbyTimeout(value: String) = withContext(Dispatchers.IO) {
        apiRequest("PUT", "/system/configs/timeout_to_standby", JSONObject().put("value", value))
    }

    suspend fun getSystemConfigs(): Map<String, String> = withContext(Dispatchers.IO) {
        val raw = JSONObject(apiRequest("GET", "/system/configs/", null).second)
        val out = LinkedHashMap<String, String>()
        val keys = raw.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = raw.opt(k)
            out[k] = when (v) {
                is JSONObject -> v.optString("value", v.toString())
                else -> v?.toString().orEmpty()
            }
        }
        out
    }

    suspend fun syncClock() = withContext(Dispatchers.IO) {
        val nowIso = DateTimeFormatter.ISO_INSTANT.format(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
        runCatching { apiRequest("PUT", "/system/configs/datetime", JSONObject().put("value", nowIso)) }
    }

    suspend fun takeScreenshot(): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$httpsBase/system/controls/screen_shot2?query=jpeg")
            .apply { credentialsCookie?.let { header("Cookie", "Credentials=$it") } }
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("螢幕截圖失敗 (HTTP ${resp.code})")
            resp.body?.bytes() ?: throw IOException("截圖內容為空")
        }
    }

    private fun regRequest(method: String, endpoint: String, body: JSONObject?): String {
        val rb = body?.toString()?.toRequestBody(jsonMedia)
            ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody(null) else null
        val req = Request.Builder()
            .url("$regBase$endpoint")
            .method(method, rb)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val txt = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("配對連線錯誤 $endpoint (HTTP ${resp.code}): $txt")
            }
            return txt
        }
    }

    private fun apiRequest(method: String, endpoint: String, body: JSONObject?): Pair<okhttp3.Headers, String> {
        val rb = body?.toString()?.toRequestBody(jsonMedia)
            ?: if (method == "POST" || method == "PUT") "{}".toRequestBody(jsonMedia) else null
        val req = Request.Builder()
            .url("$httpsBase$endpoint")
            .apply { credentialsCookie?.let { header("Cookie", "Credentials=$it") } }
            .method(method, rb)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val txt = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("API 錯誤 $endpoint (HTTP ${resp.code}): $txt")
            }
            return resp.headers to txt
        }
    }

    companion object {
        private fun buildInsecureLanClient(): OkHttpClient {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val ssl = SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
            }
            return OkHttpClient.Builder()
                .sslSocketFactory(ssl.socketFactory, trustAll)
                .hostnameVerifier { _, _ -> true }
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(300, TimeUnit.SECONDS)
                .writeTimeout(300, TimeUnit.SECONDS)
                .build()
        }
    }
}
