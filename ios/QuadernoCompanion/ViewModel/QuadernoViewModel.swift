import Foundation
import SwiftUI
import UIKit
import PDFKit
import Photos
import BackgroundTasks

@MainActor
final class QuadernoViewModel: ObservableObject {
    private let settings = SettingsStore.shared
    private var liveMonitorTask: Task<Void, Never>?
    private var pendingWakeTask: Task<Void, Never>?

    // Navigation & Global Feedback
    @Published var appLanguage: AppLanguage = L10n.shared.language
    @Published var selectedTab: Int = 0
    @Published var busy: Bool = false
    @Published var busyMessage: String = ""
    @Published var toastMessage: String? = nil

    // Tab 0: Connect & Device
    @Published var deviceAddr: String = ""
    @Published var deviceMac: String = ""
    @Published var deviceBtAddress: String = ""
    @Published var isPaired: Bool = false
    @Published var discoveredDevices: [DiscoveredQuaderno] = []
    @Published var activePairingSession: PairingSession? = nil
    @Published var deviceStatus: DeviceStatus? = nil
    @Published var standbyTimeout: String = ""
    @Published var screenshotImage: UIImage? = nil
    @Published var cacheStats: CacheStats = CacheStats()

    // Tab 1: Files
    @Published var remoteEntries: [RemoteEntry] = []
    @Published var currentRemoteFolder: String = "Document"
    @Published var selectedEntryPaths: Set<String> = []
    @Published var multiSelectMode: Bool = false
    @Published var fileSearchQuery: String = ""
    @Published var searchCurrentFolderOnly: Bool = false
    @Published var pendingWakeOpenEntry: RemoteEntry? = nil
    @Published var pendingWakeRemainingSec: Int = 0
    @Published var shareSheetItem: URL? = nil

    // Tab 2: Sync & Live Color Monitor
    @Published var syncFolderName: String = ""
    @Published var remoteSyncDir: String = "Document"
    @Published var syncDirection: String = "both"
    @Published var backupBeforeOverwrite: Bool = true
    @Published var autoExtractOnSync: Bool = true
    @Published var autoSyncIntervalMin: Int = 0
    @Published var syncLogs: [String] = []

    @Published var monitorIntervalMs: Int = 1000
    @Published var monitorSaveFolderName: String = ""
    @Published var liveMonitorActive: Bool = false
    @Published var liveMonitorPausedByUser: Bool = false
    @Published var liveMonitorInForeground: Bool = true
    @Published var liveMonitorImage: UIImage? = nil
    @Published var liveMonitorStatusText: String = ""

    // Tab 3: Converter
    @Published var webUrlInput: String = ""
    @Published var converterFontSizePt: Double = 13.5
    @Published var converterAutoUpload: Bool = false
    @Published var converterRemoteDir: String = ""
    @Published var pdfCompressEnabled: Bool = true
    @Published var pdfCompressMode: PdfCompressionMode = .grayscale

    // Tab 4: Notes Extractor
    @Published var notesOutputName: String = ""
    @Published var notesPreviewMarkdown: String = ""
    @Published var notesLogs: [String] = []

    // Tab 5: Hyperlinked Notebook
    @Published var notebookYear: Int = Calendar.current.component(.year, from: Date())
    @Published var notebookTitle: String = "QUADERNO A4 數位筆記本"
    @Published var notebookSections: [NotebookSectionConfig] = []

    let bluetoothScanner = QuadernoBluetoothScanner()
    let nfcReader = QuadernoNfcReader()

    init() {
        loadFromSettings()
    }

    private func loadFromSettings() {
        deviceAddr = settings.deviceAddr
        deviceMac = settings.deviceMac
        deviceBtAddress = settings.deviceBtAddress
        isPaired = settings.isPaired
        remoteEntries = settings.loadCachedEntries()
        syncFolderName = settings.syncFolderDisplayName
        remoteSyncDir = settings.remoteSyncDir
        syncDirection = settings.syncDirection
        backupBeforeOverwrite = settings.backupBeforeOverwrite
        autoExtractOnSync = settings.autoExtractOnSync
        autoSyncIntervalMin = settings.autoSyncIntervalMin
        monitorIntervalMs = settings.monitorIntervalMs
        monitorSaveFolderName = settings.monitorSaveFolderName
        converterFontSizePt = settings.converterFontSizePt
        converterAutoUpload = settings.converterAutoUpload
        converterRemoteDir = settings.converterRemoteDir
        pdfCompressEnabled = settings.pdfCompressEnabled
        pdfCompressMode = settings.pdfCompressMode
        notesOutputName = settings.notesOutputDisplayName
        notebookYear = settings.notebookYear
        notebookTitle = settings.notebookTitle
        notebookSections = settings.getNotebookSections()
        refreshCacheStats()
    }

    func showToast(_ message: String) {
        toastMessage = message
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_200_000_000)
            if self?.toastMessage == message { self?.toastMessage = nil }
        }
    }

    // MARK: - Settings Mutators

    func updateAppLanguage(_ lang: AppLanguage) {
        L10n.shared.language = lang
        appLanguage = lang
    }

    func updateDeviceAddr(_ addr: String) {
        deviceAddr = addr
        settings.deviceAddr = addr
    }

    func updateRemoteSyncDir(_ dir: String) {
        let clean = dir.trimmingCharacters(in: .whitespacesAndNewlines)
        remoteSyncDir = clean.isEmpty ? "Document" : clean
        settings.remoteSyncDir = remoteSyncDir
    }

    func updateSyncDirection(_ dir: String) {
        syncDirection = dir
        settings.syncDirection = dir
    }

    func updateBackupBeforeOverwrite(_ on: Bool) {
        backupBeforeOverwrite = on
        settings.backupBeforeOverwrite = on
    }

    func updateAutoExtractOnSync(_ on: Bool) {
        autoExtractOnSync = on
        settings.autoExtractOnSync = on
    }

    func updateAutoSyncInterval(_ minutes: Int) {
        autoSyncIntervalMin = minutes <= 0 ? 0 : max(30, minutes)
        settings.autoSyncIntervalMin = autoSyncIntervalMin
        if autoSyncIntervalMin > 0 {
            scheduleBackgroundSync(intervalMin: autoSyncIntervalMin)
            showToast("已啟用背景 Wi-Fi 自動排程（約每 \(autoSyncIntervalMin) 分鐘由系統排程）")
        } else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: "com.quaderno.companion.autosync")
            showToast("已設為永不自動排程同步")
        }
    }

    func setSyncFolderURL(_ url: URL) {
        if let bm = SettingsStore.makeBookmark(for: url) {
            settings.syncFolderBookmark = bm
            settings.syncFolderDisplayName = url.lastPathComponent
            syncFolderName = url.lastPathComponent
            showToast("已設定同步資料夾：\(url.lastPathComponent)")
        }
    }

    func setNotesOutputURL(_ url: URL) {
        if let bm = SettingsStore.makeBookmark(for: url) {
            settings.notesOutputBookmark = bm
            settings.notesOutputDisplayName = url.lastPathComponent
            notesOutputName = url.lastPathComponent
            showToast("已設定筆記輸出資料夾：\(url.lastPathComponent)")
        }
    }

    func updateMonitorInterval(_ ms: Int) {
        let valid = ms <= 500 ? 500 : (ms >= 2000 ? 2000 : 1000)
        monitorIntervalMs = valid
        settings.monitorIntervalMs = valid
    }

    func setMonitorSaveFolderURL(_ url: URL) {
        if let bm = SettingsStore.makeBookmark(for: url) {
            settings.monitorSaveFolderBookmark = bm
            settings.monitorSaveFolderName = url.lastPathComponent
            monitorSaveFolderName = url.lastPathComponent
            showToast("已設定彩色圖檔儲存資料夾：\(url.lastPathComponent)")
        }
    }

    func updateWebUrl(_ raw: String) {
        var cleaned = raw.trimmingCharacters(in: .whitespaces)
        if cleaned.lowercased().hasPrefix("https://") {
            cleaned = String(cleaned.dropFirst(8))
        }
        webUrlInput = cleaned
    }

    func updateConverterFontSize(_ pt: Double) {
        let clamped = min(48.0, max(8.0, pt))
        converterFontSizePt = clamped
        settings.converterFontSizePt = clamped
    }

    func updateConverterAutoUpload(_ enabled: Bool) {
        converterAutoUpload = enabled
        settings.converterAutoUpload = enabled
        if !enabled {
            converterRemoteDir = ""
            settings.converterRemoteDir = ""
        }
    }

    func updateConverterRemoteDir(_ dir: String) {
        let clean = dir.trimmingCharacters(in: .whitespacesAndNewlines)
        converterRemoteDir = clean
        settings.converterRemoteDir = clean
    }

    func updatePdfCompressEnabled(_ enabled: Bool) {
        pdfCompressEnabled = enabled
        settings.pdfCompressEnabled = enabled
    }

    func updatePdfCompressMode(_ mode: PdfCompressionMode) {
        pdfCompressMode = mode
        settings.pdfCompressMode = mode
    }

    func updateNotebookYear(_ year: Int) {
        notebookYear = year
        settings.notebookYear = year
    }

    func updateNotebookTitle(_ title: String) {
        notebookTitle = title
        settings.notebookTitle = title
    }

    func updateNotebookSections(_ sections: [NotebookSectionConfig]) {
        notebookSections = sections
        settings.saveNotebookSections(sections)
    }

    // MARK: - Tab 0: Connect, Pairing, Wake, Screenshot, Cache

    func scanForDevices() {
        runTask("正在掃描 Wi-Fi 與個人熱點上的 Quaderno...") {
            let found = await QuadernoDiscovery.scan()
            self.discoveredDevices = found
            if found.count == 1, let first = found.first {
                self.updateDeviceAddr(first.hostIp)
                self.showToast("已找到並套用：\(first.name)（\(first.serviceType)）")
            } else if found.isEmpty {
                self.showToast("未自動找到裝置，請確認 Quaderno 已連線並喚醒螢幕，或手動輸入 IP")
            } else {
                self.showToast("找到 \(found.count) 台裝置，請點選要連線的 IP")
            }
        }
    }

    func startPairing() {
        runTask("正在請求 Quaderno 顯示配對 PIN 碼...") {
            let addr = self.deviceAddr.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !addr.isEmpty else { throw QuadernoClientError.invalidResponse("請先輸入 Quaderno IP 位址") }
            let client = QuadernoClient(addr: addr)
            self.activePairingSession = try await client.beginPairing()
        }
    }

    func submitPairingPin(_ pin: String, session sessionOverride: PairingSession? = nil) {
        let targetSession = sessionOverride ?? self.activePairingSession
        self.activePairingSession = nil
        runTask("正在驗證 PIN 碼並產生 RSA-2048 憑證...") {
            guard let session = targetSession else {
                throw QuadernoClientError.invalidResponse("配對工作階段已過期，請重試")
            }
            let client = QuadernoClient(addr: session.addr)
            let creds = try await client.finishPairing(session: session, pin: pin)
            self.settings.clientId = creds.clientId
            self.settings.privateKeyPem = creds.privateKeyPem
            self.isPaired = true
            self.showToast("配對成功！已儲存本機憑證，不需原廠 App")
            try await self.refreshDeviceAndFilesInternal()
        }
    }

    func clearPairing() {
        settings.clearPairing()
        isPaired = false
        deviceStatus = nil
        remoteEntries = []
        showToast("已清除配對憑證")
    }

    func refreshDeviceAndFiles() {
        runTask("正在喚醒並連線 Quaderno 取得狀態與檔案列表...") {
            try await self.refreshDeviceAndFilesInternal()
        }
    }

    private func refreshDeviceAndFilesInternal() async throws {
        do {
            let client = try await wakeAndAuthenticateClient()
            let status = try await client.getStatus()
            let entries = try await client.listEntries(remotePrefix: "Document")
            let timeout = (try? await client.getStandbyTimeout()) ?? ""
            if !status.macAddress.isEmpty {
                settings.deviceMac = status.macAddress
                deviceMac = status.macAddress
            }
            if !status.btAddress.isEmpty {
                settings.deviceBtAddress = status.btAddress
                deviceBtAddress = status.btAddress
            }
            deviceStatus = status
            if !timeout.isEmpty { standbyTimeout = timeout }
            saveAndApplyRemoteEntries(entries)
            showToast("連線成功｜電量 \(status.batteryLevel)%｜剩餘 \(String(format: "%.2f", status.storageFreeGb)) GB")
        } catch {
            deviceStatus = nil
            throw error
        }
    }

    func updateStandbyTimeout(_ value: String) {
        runTask("正在更新 Quaderno 自動休眠時間...") {
            let client = try await self.wakeAndAuthenticateClient()
            try await client.setStandbyTimeout(value)
            self.standbyTimeout = (try? await client.getStandbyTimeout()) ?? value
            self.showToast("已更新 Quaderno 自動休眠時間為：\(self.standbyTimeout)")
        }
    }

    func captureScreenshot() {
        runTask("正在擷取 Quaderno 螢幕截圖...") {
            let client = try await self.wakeAndAuthenticateClient()
            let data = try await client.takeScreenshot()
            guard let img = UIImage(data: data) else {
                throw QuadernoClientError.invalidResponse("無法解析截圖影像")
            }
            self.screenshotImage = img
        }
    }

    func saveScreenshotToPhotos() {
        guard let img = screenshotImage else { return }
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { status in
            DispatchQueue.main.async {
                if status == .authorized || status == .limited {
                    UIImageWriteToSavedPhotosAlbum(img, nil, nil, nil)
                    self.showToast("截圖已下載至 iPhone／iPad「照片」相簿")
                } else {
                    self.showToast("未授予相簿寫入權限，請於系統設定中開啟")
                }
            }
        }
    }

    func openScreenshotExternally() {
        guard let img = screenshotImage, let png = img.pngData() else { return }
        let fileURL = transientShareFile(name: "Quaderno_Screenshot.png", data: png)
        shareSheetItem = fileURL
    }

    func startNfcScan() {
        nfcReader.startScan { [weak self] msg in
            guard let self else { return }
            self.showToast(msg)
            if self.isPaired && !self.deviceAddr.isEmpty && msg.contains("成功") {
                self.refreshDeviceAndFiles()
            }
        }
    }

    func refreshCacheStats() {
        let fm = FileManager.default
        let cacheDir = fm.urls(for: .cachesDirectory, in: .userDomainMask).first!
        var tempBytes: Int64 = 0
        if let enumerator = fm.enumerator(at: cacheDir, includingPropertiesForKeys: [.fileSizeKey]) {
            for case let u as URL in enumerator {
                if let sz = try? u.resourceValues(forKeys: [.fileSizeKey]).fileSize {
                    tempBytes += Int64(sz)
                }
            }
        }
        cacheStats = CacheStats(tempFilesBytes: tempBytes, thumbsBytes: 0, indexBytes: settings.cachedEntriesByteSize())
    }

    func clearCache(includeFileIndex: Bool) {
        let before = cacheStats.totalBytes
        let fm = FileManager.default
        if let cacheDir = fm.urls(for: .cachesDirectory, in: .userDomainMask).first,
           let items = try? fm.contentsOfDirectory(at: cacheDir, includingPropertiesForKeys: nil) {
            for item in items { try? fm.removeItem(at: item) }
        }
        if includeFileIndex {
            settings.clearCachedEntries()
            remoteEntries = []
            selectedEntryPaths = []
            multiSelectMode = false
        }
        refreshCacheStats()
        let freed = max(0, before - cacheStats.totalBytes)
        showToast(includeFileIndex
                  ? "已全部清除暫存與離線清單（釋放 \(FileFormatters.formatSize(freed))）"
                  : "已清除暫存檔（釋放 \(FileFormatters.formatSize(freed))，保留離線搜尋索引）")
    }

    // MARK: - Tab 1: Files Management

    func setMultiSelectMode(_ enabled: Bool) {
        multiSelectMode = enabled
        if !enabled { selectedEntryPaths.removeAll() }
    }

    func toggleSelectEntry(_ path: String) {
        if selectedEntryPaths.contains(path) {
            selectedEntryPaths.remove(path)
            if selectedEntryPaths.isEmpty { multiSelectMode = false }
        } else {
            selectedEntryPaths.insert(path)
            multiSelectMode = true
        }
    }

    func toggleSelectAll(_ displayedPaths: [String]) {
        let set = Set(displayedPaths)
        if !set.isEmpty && set.isSubset(of: selectedEntryPaths) {
            selectedEntryPaths.subtract(set)
            if selectedEntryPaths.isEmpty { multiSelectMode = false }
        } else {
            selectedEntryPaths.formUnion(set)
            multiSelectMode = true
        }
    }

    func createRemoteFolder(name: String) {
        runTask("正在建立資料夾 \(name)...") {
            let clean = name.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: "/", with: "_")
            guard !clean.isEmpty else { throw QuadernoClientError.invalidResponse("請輸入資料夾名稱") }
            let client = try await self.wakeAndAuthenticateClient()
            _ = try await client.ensureFolder("\(self.currentRemoteFolder)/\(clean)")
            let fresh = try await client.listEntries(remotePrefix: "Document")
            self.saveAndApplyRemoteEntries(fresh)
            self.showToast("已建立資料夾：\(clean)")
        }
    }

    func findTransferConflicts(targetFolder: String) -> [String] {
        let dest = targetFolder.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let existing = Set(remoteEntries.filter { !$0.isFolder && $0.entryPath.hasPrefix("\(dest)/") }
            .map { $0.entryName.lowercased() })
        return remoteEntries.filter { selectedEntryPaths.contains($0.entryPath) && !$0.isFolder }
            .map(\.entryName)
            .filter { existing.contains($0.lowercased()) }
    }

    func transferSelected(to targetFolder: String, isCopy: Bool, overwriteExisting: Bool) {
        let label = isCopy ? "複製" : "移動"
        runTask("正在\(label)所選項目...") {
            let client = try await self.wakeAndAuthenticateClient()
            let dest = targetFolder.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let selected = self.remoteEntries.filter { self.selectedEntryPaths.contains($0.entryPath) }
            let existingLower = Set(self.remoteEntries.filter { !$0.isFolder && $0.entryPath.hasPrefix("\(dest)/") }.map { $0.entryName.lowercased() })

            for item in selected {
                if item.isFolder {
                    let subDest = "\(dest)/\(item.entryName)"
                    _ = try await client.ensureFolder(subDest)
                    let prefix = "\(item.entryPath)/"
                    for child in self.remoteEntries where !child.isFolder && child.entryPath.hasPrefix(prefix) {
                        let relDir = String(child.entryPath.dropFirst(prefix.count)).components(separatedBy: "/").dropLast().joined(separator: "/")
                        let childDest = relDir.isEmpty ? subDest : "\(subDest)/\(relDir)"
                        if isCopy {
                            try await client.copyDocument(documentId: child.entryId, targetFolder: childDest, newFileName: child.entryName)
                        } else {
                            try await client.moveDocument(documentId: child.entryId, targetFolder: childDest, newFileName: child.entryName)
                        }
                    }
                    if !isCopy {
                        try await client.deleteEntryRecursive(entry: item, allEntries: self.remoteEntries)
                    }
                } else {
                    var finalName = item.entryName
                    if existingLower.contains(finalName.lowercased()) && !overwriteExisting {
                        let stem = (finalName as NSString).deletingPathExtension
                        finalName = "\(stem)_copy.pdf"
                    }
                    if isCopy {
                        try await client.copyDocument(documentId: item.entryId, targetFolder: dest, newFileName: finalName)
                    } else {
                        try await client.moveDocument(documentId: item.entryId, targetFolder: dest, newFileName: finalName)
                    }
                }
            }
            let fresh = try await client.listEntries(remotePrefix: "Document")
            self.saveAndApplyRemoteEntries(fresh)
            self.setMultiSelectMode(false)
            self.showToast("\(label)完成（共 \(selected.count) 項）→ \(dest)")
        }
    }

    func renameSingleSelected(to newName: String) {
        runTask("正在重新命名...") {
            guard self.selectedEntryPaths.count == 1,
                  let path = self.selectedEntryPaths.first,
                  let entry = self.remoteEntries.first(where: { $0.entryPath == path }) else { return }
            let client = try await self.wakeAndAuthenticateClient()
            if entry.isFolder {
                try await client.renameFolder(folder: entry, newName: newName, allEntries: self.remoteEntries)
            } else {
                let safe = newName.lowercased().hasSuffix(".pdf") ? newName : "\(newName).pdf"
                let parent = entry.entryPath.components(separatedBy: "/").dropLast().joined(separator: "/")
                try await client.moveDocument(documentId: entry.entryId, targetFolder: parent.isEmpty ? "Document" : parent, newFileName: safe)
            }
            let fresh = try await client.listEntries(remotePrefix: "Document")
            self.saveAndApplyRemoteEntries(fresh)
            self.setMultiSelectMode(false)
            self.showToast("已重新命名為：\(newName)")
        }
    }

    func deleteSelected() {
        runTask("正在刪除所選項目...") {
            let client = try await self.wakeAndAuthenticateClient()
            let targets = self.remoteEntries.filter { self.selectedEntryPaths.contains($0.entryPath) }
            for item in targets {
                try await client.deleteEntryRecursive(entry: item, allEntries: self.remoteEntries)
            }
            let fresh = try await client.listEntries(remotePrefix: "Document")
            self.saveAndApplyRemoteEntries(fresh)
            self.setMultiSelectMode(false)
            self.showToast("已刪除 \(targets.count) 個項目")
        }
    }

    func uploadFiles(_ urls: [URL], to targetFolder: String, asTemplate: Bool = false) {
        runTask(asTemplate ? "正在上傳為 Quaderno 原生筆記範本..." : "正在上傳 \(urls.count) 個檔案至 Quaderno...") {
            let client = try await self.wakeAndAuthenticateClient()
            var count = 0
            for url in urls {
                let fileName = url.lastPathComponent
                let ext = url.pathExtension.lowercased()
                let data = try CoordinatedFileIO.readData(from: url)
                if asTemplate {
                    _ = try await client.uploadTemplate(data: data, templateName: fileName)
                    count += 1
                } else if ext == "pdf" {
                    _ = try await client.uploadPdf(data: data, remoteDir: targetFolder, fileName: fileName)
                    count += 1
                } else if ext == "epub" {
                    let fontPt = self.converterFontSizePt
                    let mode: PdfCompressionMode? = self.pdfCompressEnabled ? self.pdfCompressMode : nil
                    let conv = try await Task.detached(priority: .userInitiated) {
                        try EpubToPdfConverter.convert(epubData: data, sourceFileName: fileName, fontSizePt: fontPt, compressMode: mode)
                    }.value
                    _ = try await client.uploadPdf(data: conv.pdfData, remoteDir: targetFolder, fileName: conv.suggestedFileName)
                    count += 1
                } else if ext == "txt" || ext == "md" {
                    let txt = String(data: data, encoding: .utf8) ?? ""
                    let stem = (fileName as NSString).deletingPathExtension
                    let pdf = A4PdfRenderer.render(title: stem, blocks: [.heading(level: 1, text: stem), .paragraph(txt)], bodyFontSizePt: CGFloat(self.converterFontSizePt))
                    _ = try await client.uploadPdf(data: pdf, remoteDir: targetFolder, fileName: "\(stem).pdf")
                    count += 1
                }
            }
            let fresh = try await client.listEntries(remotePrefix: "Document")
            self.saveAndApplyRemoteEntries(fresh)
            self.showToast(asTemplate ? "已上傳為原生筆記範本" : "上傳完成（共 \(count) 份檔案）→ \(targetFolder)")
        }
    }

    func uploadFolders(_ folderURLs: [URL], to baseFolder: String) {
        runTask("正在批次上傳 \(folderURLs.count) 個資料夾...") {
            let client = try await self.wakeAndAuthenticateClient()
            var uploaded = 0
            let fm = FileManager.default
            for folder in folderURLs {
                let accessed = folder.startAccessingSecurityScopedResource()
                defer { if accessed { folder.stopAccessingSecurityScopedResource() } }
                let folderStdPath = folder.resolvingSymlinksInPath().path
                let folderBase = "\(baseFolder)/\(folder.lastPathComponent)"
                _ = try await client.ensureFolder(folderBase)
                if let enumerator = fm.enumerator(at: folder, includingPropertiesForKeys: [.isRegularFileKey], options: [.skipsHiddenFiles]) {
                    for case let fileURL as URL in enumerator {
                        guard (try? fileURL.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true else { continue }
                        let ext = fileURL.pathExtension.lowercased()
                        let parentStdPath = fileURL.deletingLastPathComponent().resolvingSymlinksInPath().path
                        let relParent = parentStdPath.replacingOccurrences(of: folderStdPath, with: "").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                        let destDir = relParent.isEmpty ? folderBase : "\(folderBase)/\(relParent)"
                        let data = try CoordinatedFileIO.readData(from: fileURL)
                        if ext == "pdf" {
                            _ = try await client.uploadPdf(data: data, remoteDir: destDir, fileName: fileURL.lastPathComponent)
                            uploaded += 1
                        } else if ext == "epub" {
                            let fontPt = self.converterFontSizePt
                            let mode: PdfCompressionMode? = self.pdfCompressEnabled ? self.pdfCompressMode : nil
                            let name = fileURL.lastPathComponent
                            let conv = try await Task.detached(priority: .userInitiated) {
                                try EpubToPdfConverter.convert(epubData: data, sourceFileName: name, fontSizePt: fontPt, compressMode: mode)
                            }.value
                            _ = try await client.uploadPdf(data: conv.pdfData, remoteDir: destDir, fileName: conv.suggestedFileName)
                            uploaded += 1
                        }
                    }
                }
            }
            let fresh = try await client.listEntries(remotePrefix: "Document")
            self.saveAndApplyRemoteEntries(fresh)
            self.showToast("已上傳 \(folderURLs.count) 個資料夾（共 \(uploaded) 份檔案）→ \(baseFolder)")
        }
    }

    func downloadAndShareEntry(_ entry: RemoteEntry) {
        runTask("正在下載 \(entry.entryName)...") {
            let client = try await self.wakeAndAuthenticateClient()
            let dest = FileManager.default.temporaryDirectory.appendingPathComponent(entry.entryName)
            try await client.downloadPdf(documentId: entry.entryId, to: dest)
            self.refreshCacheStats()
            self.shareSheetItem = dest
        }
    }

    /// Wake Quaderno from sleep (WoL + HTTPS probe) and open document; enters 90s auto-open queue if in deep sleep.
    func openRemoteDocument(_ entry: RemoteEntry, page: Int = 1) {
        pendingWakeTask?.cancel()
        pendingWakeOpenEntry = nil
        pendingWakeRemainingSec = 0

        guard !deviceAddr.isEmpty, isPaired else {
            showToast("請先設定 Quaderno IP 並完成配對")
            return
        }

        Task {
            busy = true
            busyMessage = "正在喚醒 Quaderno 並開啟：\(entry.entryName)..."
            var opened = false
            for attempt in 1...3 {
                if !deviceMac.isEmpty { QuadernoDiscovery.sendWakeBurst(macAddress: deviceMac, ipAddress: deviceAddr) }
                if await QuadernoDiscovery.probeTcpPort(host: deviceAddr, port: 8443, timeoutMs: 1800) {
                    do {
                        let client = QuadernoClient(addr: deviceAddr)
                        try await client.authenticate(clientId: settings.clientId, privateKeyPem: settings.privateKeyPem)
                        _ = try? await client.getStatus()
                        try await client.openDocument(documentId: entry.entryId, page: page)
                        opened = true
                        break
                    } catch { }
                }
                if attempt < 3 {
                    busyMessage = "Quaderno 休眠中，嘗試喚醒 (\(attempt)/3)..."
                    try? await Task.sleep(nanoseconds: 1_100_000_000)
                }
            }
            busy = false
            busyMessage = ""

            if opened {
                showToast("已在 Quaderno 螢幕開啟：\(entry.entryName)")
                return
            }

            deviceStatus = nil
            pendingWakeOpenEntry = entry
            pendingWakeRemainingSec = 90
            showToast("Quaderno 深度休眠已斷網：請輕按電源鍵，連上 Wi-Fi 後將自動開啟「\(entry.entryName)」")

            pendingWakeTask = Task { [weak self] in
                guard let self else { return }
                var remaining = 90
                while !Task.isCancelled && remaining > 0 {
                    if !self.deviceMac.isEmpty {
                        QuadernoDiscovery.sendWakeBurst(macAddress: self.deviceMac, ipAddress: self.deviceAddr)
                    }
                    if await QuadernoDiscovery.probeTcpPort(host: self.deviceAddr, port: 8443, timeoutMs: 1400) {
                        do {
                            let client = QuadernoClient(addr: self.deviceAddr)
                            try await client.authenticate(clientId: self.settings.clientId, privateKeyPem: self.settings.privateKeyPem)
                            try await client.openDocument(documentId: entry.entryId, page: page)
                            self.pendingWakeOpenEntry = nil
                            self.pendingWakeRemainingSec = 0
                            self.showToast("偵測到 Quaderno 已喚醒！已自動開啟：\(entry.entryName)")
                            return
                        } catch { }
                    }
                    try? await Task.sleep(nanoseconds: 2_000_000_000)
                    remaining = max(0, remaining - 2)
                    self.pendingWakeRemainingSec = remaining
                }
                self.pendingWakeOpenEntry = nil
                self.pendingWakeRemainingSec = 0
            }
        }
    }

    func cancelPendingWakeOpen() {
        pendingWakeTask?.cancel()
        pendingWakeOpenEntry = nil
        pendingWakeRemainingSec = 0
        showToast("已取消待喚醒自動開啟")
    }

    // MARK: - Tab 2: Cloud Sync & Live Color Monitor

    func runCloudSync(dryRun: Bool) {
        runTask(dryRun ? "正在預覽同步計畫..." : "正在同步資料夾...") {
            self.syncLogs = []
            let report = try await CloudSyncEngine.runSync(settings: self.settings, dryRun: dryRun) { line in
                Task { @MainActor in self.syncLogs.append(line) }
            }
            if !dryRun && !report.latestRemoteEntries.isEmpty {
                self.saveAndApplyRemoteEntries(report.latestRemoteEntries)
            }
            self.showToast(dryRun
                           ? "預覽完成：待上傳 \(report.uploaded.count)、待下載 \(report.downloaded.count)"
                           : "同步完成：上傳 \(report.uploaded.count)、下載 \(report.downloaded.count)、擷取筆記 \(report.extractedNotes.count)")
        }
    }

    func startLiveColorMonitor() {
        guard !deviceAddr.isEmpty, isPaired else {
            showToast("請先於「連線」分頁設定 Quaderno IP 並完成配對")
            return
        }
        liveMonitorActive = true
        liveMonitorPausedByUser = false
        liveMonitorInForeground = true
        liveMonitorStatusText = "正在連線 Quaderno..."
        syncLiveMonitorPollingState()
    }

    func stopLiveColorMonitor() {
        liveMonitorTask?.cancel()
        liveMonitorTask = nil
        liveMonitorActive = false
        liveMonitorPausedByUser = false
        liveMonitorStatusText = ""
    }

    func toggleLiveMonitorPause() {
        liveMonitorPausedByUser.toggle()
        liveMonitorStatusText = liveMonitorPausedByUser ? "已暫停抓圖" : "正在恢復實況..."
        syncLiveMonitorPollingState()
    }

    func setLiveMonitorForeground(_ inForeground: Bool) {
        guard liveMonitorInForeground != inForeground else { return }
        liveMonitorInForeground = inForeground
        if !inForeground { liveMonitorStatusText = "背景省電暫停中" }
        syncLiveMonitorPollingState()
    }

    private func syncLiveMonitorPollingState() {
        let shouldPoll = liveMonitorActive && !liveMonitorPausedByUser && liveMonitorInForeground
        if !shouldPoll {
            liveMonitorTask?.cancel()
            liveMonitorTask = nil
            return
        }
        if liveMonitorTask != nil && !liveMonitorTask!.isCancelled { return }

        let addr = deviceAddr
        let cid = settings.clientId
        let priv = settings.privateKeyPem

        liveMonitorTask = Task.detached(priority: .userInitiated) { [weak self] in
            var client: QuadernoClient? = nil
            while !Task.isCancelled {
                let start = Date()
                do {
                    if client == nil {
                        let c = QuadernoClient(addr: addr, timeout: 10)
                        try await c.authenticate(clientId: cid, privateKeyPem: priv)
                        client = c
                    }
                    let raw = try await client!.takeScreenshot()
                    if let img = UIImage(data: raw) {
                        await MainActor.run {
                            self?.liveMonitorImage = img
                            self?.liveMonitorStatusText = ""
                        }
                    }
                } catch {
                    client = nil
                    await MainActor.run {
                        self?.liveMonitorStatusText = "連線中斷，等待重新連線..."
                    }
                    try? await Task.sleep(nanoseconds: 1_800_000_000)
                    continue
                }
                let intervalMs = await MainActor.run { self?.monitorIntervalMs ?? 1000 }
                let elapsedMs = Int(Date().timeIntervalSince(start) * 1000)
                let waitMs = max(150, intervalMs - elapsedMs)
                try? await Task.sleep(nanoseconds: UInt64(waitMs) * 1_000_000)
            }
        }
    }

    func saveLiveMonitorFrame(rotationDegrees: Int, folderOverride: URL? = nil, onResult: @escaping (String) -> Void) {
        guard let img = liveMonitorImage else {
            onResult("尚未取得畫面，無法儲存")
            return
        }
        guard let targetFolder = folderOverride ?? SettingsStore.resolveBookmark(settings.monitorSaveFolderBookmark) else {
            onResult("請先選擇儲存資料夾")
            return
        }
        Task.detached(priority: .userInitiated) {
            let msg: String = {
                let accessed = targetFolder.startAccessingSecurityScopedResource()
                defer { if accessed { targetFolder.stopAccessingSecurityScopedResource() } }
                let rotated = Self.rotateImage(img, degrees: rotationDegrees)
                guard let png = rotated.pngData() else { return "圖片編碼失敗" }
                let df = DateFormatter()
                df.dateFormat = "yyyyMMdd_HHmmss"
                let fileName = "Quaderno_Color_\(df.string(from: Date())).png"
                let dest = targetFolder.appendingPathComponent(fileName)
                do {
                    try png.write(to: dest, options: .atomic)
                    return "已儲存彩色圖檔：\(targetFolder.lastPathComponent)/\(fileName)"
                } catch {
                    return "儲存失敗：\(error.localizedDescription)"
                }
            }()
            await MainActor.run { onResult(msg) }
        }
    }

    private nonisolated static func rotateImage(_ img: UIImage, degrees: Int) -> UIImage {
        let norm = ((degrees % 360) + 360) % 360
        guard norm != 0 else { return img }
        let radians = CGFloat(norm) * .pi / 180.0
        let swap = (norm == 90 || norm == 270)
        let newSize = swap ? CGSize(width: img.size.height, height: img.size.width) : img.size
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = img.scale
        return UIGraphicsImageRenderer(size: newSize, format: fmt).image { ctx in
            let cg = ctx.cgContext
            cg.translateBy(x: newSize.width / 2, y: newSize.height / 2)
            cg.rotate(by: radians)
            img.draw(in: CGRect(x: -img.size.width / 2, y: -img.size.height / 2, width: img.size.width, height: img.size.height))
        }
    }

    // MARK: - Tab 3: Web & EPUB Converter (+ PDF Compression)

    func convertWebUrl() {
        runTask("正在驗證網址並轉換為 A4 PDF...") {
            if self.converterAutoUpload && self.converterRemoteDir.isEmpty {
                throw UrlNotFoundError(message: "開啟推送到 Quaderno 時，請先指定目標資料夾")
            }
            let converted = try await WebToPdfConverter.convert(rawUrl: self.webUrlInput, fontSizePt: self.converterFontSizePt)
            let (finalBytes, compressNote) = await self.maybeCompressPdf(converted.pdfData)
            let fileURL = self.transientShareFile(name: converted.suggestedFileName, data: finalBytes)
            var msg = "網頁轉檔完成：\(converted.suggestedFileName)\(compressNote)"
            if self.converterAutoUpload && self.isPaired && !self.deviceAddr.isEmpty {
                self.busyMessage = "正在透過 Wi-Fi 推送到 Quaderno..."
                let client = try await self.wakeAndAuthenticateClient()
                let remote = try await client.uploadPdf(data: finalBytes, remoteDir: self.converterRemoteDir, fileName: converted.suggestedFileName)
                if let fresh = try? await client.listEntries(remotePrefix: "Document") {
                    self.saveAndApplyRemoteEntries(fresh)
                }
                msg = "轉檔並推送成功：\(remote)\(compressNote)"
            }
            self.shareSheetItem = fileURL
            self.showToast(msg)
        }
    }

    func convertEpub(url: URL) {
        runTask("正在讀取 EPUB 檔案...") {
            if self.converterAutoUpload && self.converterRemoteDir.isEmpty {
                throw UrlNotFoundError(message: "開啟推送到 Quaderno 時，請先指定目標資料夾")
            }
            let fontPt = self.converterFontSizePt
            let compressMode: PdfCompressionMode? = self.pdfCompressEnabled ? self.pdfCompressMode : nil
            let sourceName = url.lastPathComponent

            // Run file read + ZIP unpack + HTML parse + CoreText A4 PDF layout off the main thread
            let converted = try await Task.detached(priority: .userInitiated) {
                let rawData = try CoordinatedFileIO.readData(from: url)
                return try EpubToPdfConverter.convert(
                    epubData: rawData,
                    sourceFileName: sourceName,
                    fontSizePt: fontPt,
                    compressMode: compressMode
                ) { [weak self] step in
                    Task { @MainActor in
                        self?.busyMessage = step
                    }
                }
            }.value

            let finalBytes = converted.pdfData
            let compressNote = compressMode.map { "（插圖\($0.shortLabel)壓縮 · \(FileFormatters.formatSize(Int64(finalBytes.count)))）" }
                ?? "（\(FileFormatters.formatSize(Int64(finalBytes.count)))）"
            let fileURL = self.transientShareFile(name: converted.suggestedFileName, data: finalBytes)
            var msg = "EPUB 轉檔完成：\(converted.suggestedFileName)\(compressNote)"
            if self.converterAutoUpload && self.isPaired && !self.deviceAddr.isEmpty {
                self.busyMessage = "正在透過 Wi-Fi 推送到 Quaderno..."
                let client = try await self.wakeAndAuthenticateClient()
                let remote = try await client.uploadPdf(data: finalBytes, remoteDir: self.converterRemoteDir, fileName: converted.suggestedFileName)
                if let fresh = try? await client.listEntries(remotePrefix: "Document") {
                    self.saveAndApplyRemoteEntries(fresh)
                }
                msg = "EPUB 轉檔並推送成功：\(remote)\(compressNote)"
            }
            // Brief settle delay so iPadOS finishes dismissing UIDocumentPicker before presenting share sheet
            try? await Task.sleep(nanoseconds: 350_000_000)
            self.shareSheetItem = fileURL
            self.showToast(msg)
        }
    }

    private func maybeCompressPdf(_ rawData: Data) async -> (Data, String) {
        guard pdfCompressEnabled else { return (rawData, "") }
        let mode = pdfCompressMode
        busyMessage = "正在進行 PDF 圖片\(mode.shortLabel)壓縮..."
        let res = await Task.detached(priority: .userInitiated) {
            PdfCompressor.compress(rawPdfData: rawData, mode: mode)
        }.value
        let note = res.wasReduced
            ? "（\(mode.shortLabel)壓縮：\(FileFormatters.formatSize(Int64(res.originalSize))) → \(FileFormatters.formatSize(Int64(res.compressedSize)))）"
            : ""
        return (res.pdfData, note)
    }

    // MARK: - Tab 4: Notes Extractor

    func extractSinglePdf(url: URL) {
        runTask("正在解析 PDF 手寫筆跡與螢光筆標註...") {
            let name = url.lastPathComponent
            let res: NotesExtractionResult? = await Task.detached(priority: .userInitiated) {
                let accessed = url.startAccessingSecurityScopedResource()
                defer { if accessed { url.stopAccessingSecurityScopedResource() } }
                return NotesExtractor.extract(from: url, sourceName: name)
            }.value
            guard let res else {
                self.notesPreviewMarkdown = ""
                self.notesLogs.insert("[\(name)] 未偵測到手寫筆跡或螢光筆標註", at: 0)
                self.showToast("此 PDF 中沒有手寫筆跡或螢光筆標註")
                return
            }
            var extra = ""
            if let outDir = SettingsStore.resolveBookmark(self.settings.notesOutputBookmark) {
                let mdName = try NotesExtractor.saveResult(res, into: outDir)
                extra = "，已儲存至 \(mdName)（附 \(res.assets.count) 張 PNG）"
            } else {
                extra = "（未設定輸出資料夾，已顯示預覽）"
            }
            self.notesPreviewMarkdown = res.markdownContent
            self.notesLogs.insert("✓ \(name)（\(res.annotatedPages) 頁 · 重點 \(res.highlightCount) · 筆跡 \(res.inkCount)）\(extra)", at: 0)
            self.showToast("筆記擷取成功（\(res.annotatedPages) 頁）\(extra)")
        }
    }

    func extractAllFromSyncFolder() {
        runTask("正在批次掃描同步資料夾中的所有 PDF...") {
            guard let syncDir = SettingsStore.resolveBookmark(self.settings.syncFolderBookmark) else {
                throw QuadernoClientError.invalidResponse("請先在「同步」分頁選擇同步資料夾")
            }
            guard let outDir = SettingsStore.resolveBookmark(self.settings.notesOutputBookmark) else {
                throw QuadernoClientError.invalidResponse("請先選擇「筆記輸出資料夾」")
            }
            let accessed = syncDir.startAccessingSecurityScopedResource()
            defer { if accessed { syncDir.stopAccessingSecurityScopedResource() } }

            let fm = FileManager.default
            var pdfs: [URL] = []
            if let enumerator = fm.enumerator(at: syncDir, includingPropertiesForKeys: [.isRegularFileKey], options: [.skipsHiddenFiles]) {
                for case let u as URL in enumerator where u.pathExtension.lowercased() == "pdf" {
                    pdfs.append(u)
                }
            }
            var exported = 0
            for pdf in pdfs {
                self.busyMessage = "正在分析 \(pdf.lastPathComponent)..."
                if let res = NotesExtractor.extract(from: pdf, sourceName: pdf.lastPathComponent) {
                    let mdName = try NotesExtractor.saveResult(res, into: outDir)
                    exported += 1
                    self.notesPreviewMarkdown = res.markdownContent
                    self.notesLogs.insert("✓ \(pdf.lastPathComponent) → \(mdName)（\(res.annotatedPages) 頁）", at: 0)
                }
            }
            self.showToast("批次掃描 \(pdfs.count) 份 PDF，共匯出 \(exported) 份手寫筆記")
        }
    }

    // MARK: - Tab 5: Hyperlinked Notebook

    func generateNotebook(uploadAfter: Bool) {
        runTask("正在產生超連結 A4 數位筆記本（含月／週曆與分頁超連結）...") {
            let year = self.notebookYear
            let title = self.notebookTitle
            let sections = self.notebookSections
            let nb = await Task.detached(priority: .userInitiated) {
                HyperlinkedNotebookGenerator.generate(year: year, title: title, sections: sections)
            }.value
            if uploadAfter {
                self.busyMessage = "正在上傳筆記本至 Quaderno..."
                let client = try await self.wakeAndAuthenticateClient()
                let remote = try await client.uploadPdf(data: nb.pdfData, remoteDir: "Document/Templates", fileName: nb.fileName)
                if let fresh = try? await client.listEntries(remotePrefix: "Document") {
                    self.saveAndApplyRemoteEntries(fresh)
                }
                self.showToast("產生並上傳成功（\(nb.pageCount) 頁、\(nb.linkCount) 連結）→ \(remote)")
            } else {
                let fileURL = self.transientShareFile(name: nb.fileName, data: nb.pdfData)
                self.shareSheetItem = fileURL
                self.showToast("產生完成！共 \(nb.pageCount) 頁、\(nb.linkCount) 個超連結")
            }
        }
    }

    // MARK: - Incoming Shared URL / File Handler

    func handleIncomingURL(_ url: URL) {
        if url.isFileURL {
            let ext = url.pathExtension.lowercased()
            if ext == "epub" {
                selectedTab = 3
                convertEpub(url: url)
            } else {
                selectedTab = 1
                uploadFiles([url], to: currentRemoteFolder)
            }
        } else if let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https" {
            selectedTab = 3
            updateWebUrl(url.absoluteString)
            showToast("已帶入分享網址，請點選「轉成 A4 PDF」")
        }
    }

    // MARK: - Helpers

    private func wakeAndAuthenticateClient() async throws -> QuadernoClient {
        let addr = deviceAddr.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !addr.isEmpty else { throw QuadernoClientError.invalidResponse("請先輸入 Quaderno 的 Wi-Fi IP 位址") }
        guard isPaired else { throw QuadernoClientError.invalidResponse("尚未配對 Quaderno，請先執行 PIN 配對") }
        for attempt in 1...2 {
            if !deviceMac.isEmpty { QuadernoDiscovery.sendWakeBurst(macAddress: deviceMac, ipAddress: addr) }
            if await QuadernoDiscovery.probeTcpPort(host: addr, port: 8443, timeoutMs: 1800) { break }
            if attempt < 2 { try? await Task.sleep(nanoseconds: 800_000_000) }
        }
        do {
            let client = QuadernoClient(addr: addr)
            try await client.authenticate(clientId: settings.clientId, privateKeyPem: settings.privateKeyPem)
            return client
        } catch {
            deviceStatus = nil
            throw error
        }
    }

    private func saveAndApplyRemoteEntries(_ entries: [RemoteEntry]) {
        let df = DateFormatter()
        df.dateFormat = "yyyy-MM-dd HH:mm"
        settings.saveCachedEntries(entries, updatedAt: df.string(from: Date()))
        remoteEntries = entries
        refreshCacheStats()
    }

    private func transientShareFile(name: String, data: Data) -> URL {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("quaderno_share", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        if let old = try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
            for f in old { try? FileManager.default.removeItem(at: f) }
        }
        let out = dir.appendingPathComponent(name)
        try? data.write(to: out, options: .atomic)
        return out
    }

    private func scheduleBackgroundSync(intervalMin: Int) {
        let req = BGAppRefreshTaskRequest(identifier: "com.quaderno.companion.autosync")
        req.earliestBeginDate = Date(timeIntervalSinceNow: TimeInterval(intervalMin * 60))
        try? BGTaskScheduler.shared.submit(req)
    }

    private func runTask(_ message: String, work: @escaping () async throws -> Void) {
        Task {
            busy = true
            busyMessage = message
            await Task.yield()
            do {
                try await work()
            } catch let notFound as UrlNotFoundError {
                showToast(notFound.message)
            } catch {
                showToast("發生錯誤：\(error.localizedDescription)")
            }
            busy = false
            busyMessage = ""
        }
    }
}
