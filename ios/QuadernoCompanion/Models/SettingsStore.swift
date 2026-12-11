import Foundation
import Security

/// Persistent store using UserDefaults for preferences, Keychain for the RSA-2048 private key,
/// and iOS Security-Scoped Bookmarks for user-chosen Files / iCloud Drive folders.
final class SettingsStore {
    static let shared = SettingsStore()
    private let defaults = UserDefaults.standard
    private let keychainService = "com.quaderno.companion.ios"
    private let keychainPrivKeyAccount = "quaderno_rsa_private_key_pem"

    private init() {
        if !defaults.bool(forKey: "converter_defaults_migrated_v252") {
            defaults.set(false, forKey: "converter_auto_upload")
            defaults.set("", forKey: "converter_remote_dir")
            defaults.set(true, forKey: "pdf_compress_enabled")
            defaults.set("grayscale", forKey: "pdf_compress_mode")
            defaults.set(true, forKey: "converter_defaults_migrated_v252")
        }
    }

    var deviceAddr: String {
        get { defaults.string(forKey: "device_addr") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "device_addr") }
    }

    var deviceMac: String {
        get { defaults.string(forKey: "device_mac") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "device_mac") }
    }

    var deviceBtAddress: String {
        get { defaults.string(forKey: "device_bt_address") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "device_bt_address") }
    }

    var clientId: String {
        get { defaults.string(forKey: "client_id") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "client_id") }
    }

    var privateKeyPem: String {
        get { loadKeychainString(account: keychainPrivKeyAccount) ?? "" }
        set {
            if newValue.isEmpty {
                deleteKeychainItem(account: keychainPrivKeyAccount)
            } else {
                saveKeychainString(newValue, account: keychainPrivKeyAccount)
            }
        }
    }

    var isPaired: Bool { !clientId.isEmpty && !privateKeyPem.isEmpty }

    func clearPairing() {
        clientId = ""
        privateKeyPem = ""
    }

    // MARK: - Sync & Folders (Security-Scoped Bookmarks)

    var syncFolderBookmark: Data? {
        get { defaults.data(forKey: "sync_folder_bookmark") }
        set { defaults.set(newValue, forKey: "sync_folder_bookmark") }
    }

    var syncFolderDisplayName: String {
        get { defaults.string(forKey: "sync_folder_name") ?? "" }
        set { defaults.set(newValue, forKey: "sync_folder_name") }
    }

    var remoteSyncDir: String {
        get { defaults.string(forKey: "remote_sync_dir") ?? "Document" }
        set {
            let trimmed = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
            defaults.set(trimmed.isEmpty ? "Document" : trimmed, forKey: "remote_sync_dir")
        }
    }

    var syncDirection: String {
        get { defaults.string(forKey: "sync_direction") ?? "both" }
        set { defaults.set(newValue, forKey: "sync_direction") }
    }

    var backupBeforeOverwrite: Bool {
        get { defaults.object(forKey: "backup_before_overwrite") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "backup_before_overwrite") }
    }

    var autoExtractOnSync: Bool {
        get { defaults.object(forKey: "auto_extract_on_sync") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "auto_extract_on_sync") }
    }

    var autoSyncIntervalMin: Int {
        get { defaults.integer(forKey: "auto_sync_interval_min") } // 0 = 永不 (default), 30, 60
        set { defaults.set(newValue <= 0 ? 0 : max(30, newValue), forKey: "auto_sync_interval_min") }
    }

    // MARK: - Live Color Monitor

    var monitorIntervalMs: Int {
        get {
            let v = defaults.integer(forKey: "monitor_interval_ms")
            return [500, 1000, 2000].contains(v) ? v : 1000
        }
        set { defaults.set(min(2000, max(500, newValue)), forKey: "monitor_interval_ms") }
    }

    var monitorSaveFolderBookmark: Data? {
        get { defaults.data(forKey: "monitor_save_folder_bookmark") }
        set { defaults.set(newValue, forKey: "monitor_save_folder_bookmark") }
    }

    var monitorSaveFolderName: String {
        get { defaults.string(forKey: "monitor_save_folder_name") ?? "" }
        set { defaults.set(newValue, forKey: "monitor_save_folder_name") }
    }

    // MARK: - Converter

    var converterFontSizePt: Double {
        get {
            let v = defaults.double(forKey: "converter_font_size_pt")
            return v >= 8.0 && v <= 48.0 ? v : 13.5
        }
        set { defaults.set(min(48.0, max(8.0, newValue)), forKey: "converter_font_size_pt") }
    }

    var converterAutoUpload: Bool {
        get { defaults.bool(forKey: "converter_auto_upload") }
        set { defaults.set(newValue, forKey: "converter_auto_upload") }
    }

    var converterRemoteDir: String {
        get { defaults.string(forKey: "converter_remote_dir") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "converter_remote_dir") }
    }

    var pdfCompressEnabled: Bool {
        get { defaults.object(forKey: "pdf_compress_enabled") as? Bool ?? true }
        set { defaults.set(newValue, forKey: "pdf_compress_enabled") }
    }

    var pdfCompressMode: PdfCompressionMode {
        get { PdfCompressionMode(rawValue: defaults.string(forKey: "pdf_compress_mode") ?? "grayscale") ?? .grayscale }
        set { defaults.set(newValue.rawValue, forKey: "pdf_compress_mode") }
    }

    // MARK: - Notes & Notebook

    var notesOutputBookmark: Data? {
        get { defaults.data(forKey: "notes_output_bookmark") }
        set { defaults.set(newValue, forKey: "notes_output_bookmark") }
    }

    var notesOutputDisplayName: String {
        get { defaults.string(forKey: "notes_output_name") ?? "" }
        set { defaults.set(newValue, forKey: "notes_output_name") }
    }

    var notebookYear: Int {
        get {
            let y = defaults.integer(forKey: "notebook_year")
            let current = Calendar.current.component(.year, from: Date())
            return y >= current ? y : current
        }
        set { defaults.set(newValue, forKey: "notebook_year") }
    }

    var notebookTitle: String {
        get { defaults.string(forKey: "notebook_title") ?? "QUADERNO A4 數位筆記本" }
        set { defaults.set(newValue, forKey: "notebook_title") }
    }

    func getNotebookSections() -> [NotebookSectionConfig] {
        guard let data = defaults.data(forKey: "notebook_sections_json"),
              let decoded = try? JSONDecoder().decode([NotebookSectionConfig].self, from: data),
              !decoded.isEmpty else {
            return Self.defaultSections()
        }
        return decoded
    }

    func saveNotebookSections(_ sections: [NotebookSectionConfig]) {
        if let data = try? JSONEncoder().encode(sections) {
            defaults.set(data, forKey: "notebook_sections_json")
        }
    }

    static func defaultSections() -> [NotebookSectionConfig] {
        [
            NotebookSectionConfig(name: "專案A", template: "cornell", pages: 10),
            NotebookSectionConfig(name: "專案B", template: "grid", pages: 10),
            NotebookSectionConfig(name: "會議紀錄", template: "meeting", pages: 12),
            NotebookSectionConfig(name: "閱讀筆記", template: "cornell", pages: 10),
            NotebookSectionConfig(name: "靈感草稿", template: "dot", pages: 8),
            NotebookSectionConfig(name: "待辦清單", template: "ruled", pages: 8)
        ]
    }

    // MARK: - Cached Offline Remote Entries

    var cachedEntriesUpdatedAt: String {
        get { defaults.string(forKey: "cached_entries_updated_at") ?? "" }
        set { defaults.set(newValue, forKey: "cached_entries_updated_at") }
    }

    func saveCachedEntries(_ entries: [RemoteEntry], updatedAt: String) {
        if let data = try? JSONEncoder().encode(entries) {
            defaults.set(data, forKey: "cached_entries_json")
            defaults.set(updatedAt, forKey: "cached_entries_updated_at")
        }
    }

    func loadCachedEntries() -> [RemoteEntry] {
        guard let data = defaults.data(forKey: "cached_entries_json"),
              let list = try? JSONDecoder().decode([RemoteEntry].self, from: data) else {
            return []
        }
        return list
    }

    func cachedEntriesByteSize() -> Int64 {
        Int64(defaults.data(forKey: "cached_entries_json")?.count ?? 0)
    }

    func clearCachedEntries() {
        defaults.removeObject(forKey: "cached_entries_json")
        defaults.removeObject(forKey: "cached_entries_updated_at")
    }

    // MARK: - Security-Scoped Bookmark Helpers

    static func makeBookmark(for url: URL) -> Data? {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        return try? url.bookmarkData(options: .minimalBookmark, includingResourceValuesForKeys: nil, relativeTo: nil)
    }

    static func resolveBookmark(_ data: Data?) -> URL? {
        guard let data else { return nil }
        var stale = false
        return try? URL(resolvingBookmarkData: data, options: [], relativeTo: nil, bookmarkDataIsStale: &stale)
    }

    // MARK: - Keychain Helpers

    private func saveKeychainString(_ value: String, account: String) {
        guard let data = value.data(using: .utf8) else { return }
        deleteKeychainItem(account: account)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock
        ]
        SecItemAdd(query as CFDictionary, nil)
    }

    private func loadKeychainString(account: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    private func deleteKeychainItem(account: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keychainService,
            kSecAttrAccount as String: account
        ]
        SecItemDelete(query as CFDictionary)
    }
}

/// Safe NSFileCoordinator-backed I/O so files picked from Google Drive, iCloud Drive,
/// OneDrive, or Files are automatically materialized/downloaded before reading or writing.
enum CoordinatedFileIO {
    static func readData(from url: URL) throws -> Data {
        let accessed = url.startAccessingSecurityScopedResource()
        defer { if accessed { url.stopAccessingSecurityScopedResource() } }
        var coordErr: NSError?
        var readResult: Result<Data, Error>?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(readingItemAt: url, options: [], error: &coordErr) { coordinatedURL in
            readResult = Result { try Data(contentsOf: coordinatedURL) }
        }
        if let err = coordErr { throw err }
        if let res = readResult { return try res.get() }
        return try Data(contentsOf: url)
    }

    static func copyReplacing(from tempURL: URL, to destinationURL: URL) throws {
        let fm = FileManager.default
        try fm.createDirectory(at: destinationURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        var coordErr: NSError?
        var writeResult: Result<Void, Error>?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(writingItemAt: destinationURL, options: .forReplacing, error: &coordErr) { targetURL in
            writeResult = Result {
                if fm.fileExists(atPath: targetURL.path) {
                    try fm.removeItem(at: targetURL)
                }
                try fm.copyItem(at: tempURL, to: targetURL)
            }
        }
        try? fm.removeItem(at: tempURL)
        if let err = coordErr { throw err }
        if let res = writeResult { try res.get() }
    }
}

