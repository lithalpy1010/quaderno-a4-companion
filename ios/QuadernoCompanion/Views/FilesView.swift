import SwiftUI
import UniformTypeIdentifiers

struct FilesView: View {
    @ObservedObject var vm: QuadernoViewModel

    @State private var searchExpanded = false
    @State private var quickActionEntry: RemoteEntry? = nil
    @State private var selectedQuickAction = "open"
    @State private var showNewFolderAlert = false
    @State private var newFolderName = ""
    @State private var showRenameAlert = false
    @State private var renameText = ""
    @State private var showDeleteConfirm = false
    @State private var showPropertiesSheet = false

    @State private var transferMode: String? = nil // "copy" or "move"
    @State private var pendingConflictDest: String? = nil
    @State private var pendingConflicts: [String] = []

    @State private var showFileUploadPicker = false
    @State private var pendingUploadFiles: [URL] = []
    @State private var showUploadTargetPicker = false
    @State private var showTemplateUploadPicker = false
    @State private var showFolderUploadPicker = false
    @State private var stagedUploadFolders: [URL] = []
    @State private var showMultiFolderSheet = false

    private var inSelectionMode: Bool { vm.multiSelectMode || !vm.selectedEntryPaths.isEmpty }
    private var isSearching: Bool { !vm.fileSearchQuery.trimmingCharacters(in: .whitespaces).isEmpty }

    private var displayedEntries: [RemoteEntry] {
        if isSearching {
            return MultilingualSearch.searchEntries(
                entries: vm.remoteEntries,
                rawQuery: vm.fileSearchQuery,
                currentFolderOnly: vm.searchCurrentFolderOnly,
                currentFolder: vm.currentRemoteFolder
            )
        }
        let prefix = "\(vm.currentRemoteFolder)/"
        return vm.remoteEntries.filter { entry in
            entry.entryPath.hasPrefix(prefix) && !entry.entryPath.dropFirst(prefix.count).contains("/")
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            // 1. Dark Top Header Bar (Normal / Search / Multi-Select)
            HStack(spacing: 10) {
                if inSelectionMode {
                    Text(L10n.tf("已選取 {0} 個項目", vm.selectedEntryPaths.count))
                        .font(.headline.bold())
                        .foregroundStyle(.white)
                    Spacer()
                    Button(L10n.t("全選")) {
                        vm.toggleSelectAll(displayedEntries.map(\.entryPath))
                    }
                    .font(.subheadline.bold())
                    .foregroundStyle(Color(red: 0.30, green: 0.82, blue: 0.88))
                    Button { vm.setMultiSelectMode(false) } label: {
                        Image(systemName: "xmark").foregroundStyle(.white)
                    }
                } else if searchExpanded {
                    Button {
                        vm.fileSearchQuery = ""
                        searchExpanded = false
                    } label: {
                        Image(systemName: "chevron.left").foregroundStyle(.white)
                    }
                    HStack {
                        TextField(L10n.t("搜尋中／英／日文檔名"), text: $vm.fileSearchQuery)
                            .foregroundStyle(.white)
                            .tint(Color(red: 0.30, green: 0.82, blue: 0.88))
                        if !vm.fileSearchQuery.isEmpty {
                            Button { vm.fileSearchQuery = "" } label: {
                                Image(systemName: "xmark.circle.fill").foregroundStyle(.gray)
                            }
                        }
                    }
                    .padding(.vertical, 5)
                    .overlay(Rectangle().frame(height: 1.8).foregroundStyle(Color(red: 0.30, green: 0.82, blue: 0.88)), alignment: .bottom)

                    Button {
                        vm.searchCurrentFolderOnly.toggle()
                    } label: {
                        Image(systemName: vm.searchCurrentFolderOnly ? "folder.badge.questionmark" : "square.stack.3d.up")
                            .foregroundStyle(vm.searchCurrentFolderOnly ? Color(red: 0.30, green: 0.82, blue: 0.88) : .white)
                    }
                } else {
                    Text(vm.currentRemoteFolder.split(separator: "/").last.map(String.init) ?? "Document")
                        .font(.title3.bold())
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    Spacer()
                    Button { searchExpanded = true } label: {
                        Image(systemName: "magnifyingglass").foregroundStyle(.white)
                    }
                    Button { showNewFolderAlert = true } label: {
                        Image(systemName: "folder.badge.plus").foregroundStyle(.white)
                    }
                    .disabled(!vm.isPaired || vm.busy)
                    Button { vm.refreshDeviceAndFiles() } label: {
                        Image(systemName: "arrow.clockwise").foregroundStyle(.white)
                    }
                    .disabled(!vm.isPaired || vm.busy)
                    Menu {
                        Button(L10n.t("上傳檔案")) { showFileUploadPicker = true }
                        Button(L10n.t("上傳資料夾")) { showMultiFolderSheet = true }
                        Button(L10n.t("上傳為範本")) { showTemplateUploadPicker = true }
                    } label: {
                        Image(systemName: "ellipsis").foregroundStyle(.white)
                            .rotationEffect(.degrees(90))
                            .padding(.horizontal, 4)
                    }
                    .disabled(!vm.isPaired || vm.busy)
                }
            }
            .padding(.horizontal, 14)
            .frame(height: 52)
            .background(AppPalette.darkBar)

            // 2. Search Info Bar or Breadcrumb Bar
            if isSearching {
                HStack {
                    Text(vm.searchCurrentFolderOnly ? L10n.t("範圍：此資料夾") : L10n.t("範圍：全機"))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                    Spacer()
                    Text(L10n.tf("找到 {0} 筆", displayedEntries.count))
                        .font(.caption.bold())
                        .foregroundStyle(AppPalette.selectedGreen)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .background(Color.gray.opacity(0.15))
            } else {
                let parts = vm.currentRemoteFolder.split(separator: "/").map(String.init)
                HStack(spacing: 6) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 4) {
                            Button { vm.currentRemoteFolder = "Document" } label: {
                                Image(systemName: "house.fill")
                                    .foregroundStyle(Color(red: 0.83, green: 0.18, blue: 0.18))
                            }
                            ForEach(Array(parts.dropFirst().enumerated()), id: \.offset) { idx, seg in
                                Text("›").foregroundStyle(.secondary)
                                Button(seg) {
                                    vm.currentRemoteFolder = parts.prefix(idx + 2).joined(separator: "/")
                                }
                                .font(.subheadline.bold())
                                .foregroundStyle(.primary)
                            }
                        }
                    }
                    if vm.currentRemoteFolder != "Document" {
                        Button {
                            let parent = parts.dropLast().joined(separator: "/")
                            vm.currentRemoteFolder = parent.isEmpty ? "Document" : parent
                        } label: {
                            Image(systemName: "arrow.uturn.up")
                                .foregroundStyle(.primary)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(AppPalette.cardSurface)
                Divider()
            }

            // 3. Pending Deep-Sleep Wake Queue Banner
            if let pending = vm.pendingWakeOpenEntry {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L10n.tf("等待 Quaderno 喚醒自動開啟：{0}", pending.entryName))
                            .font(.caption.bold())
                        Text(L10n.tf("請輕按電源鍵（剩餘 {0} 秒）", vm.pendingWakeRemainingSec))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button(L10n.t("取消")) { vm.cancelPendingWakeOpen() }
                        .font(.caption.bold())
                }
                .padding(10)
                .background(Color.gray.opacity(0.2))
            }

            // 4. Entries List
            if displayedEntries.isEmpty {
                VStack(spacing: 10) {
                    Spacer()
                    Image(systemName: "folder")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text(isSearching ? L10n.t("找不到符合的檔案") : (vm.isPaired ? L10n.t("此資料夾為空，或請按右上角重新整理") : L10n.t("請先於「連線」分頁完成配對")))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(AppPalette.cardSurface)
            } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(displayedEntries) { entry in
                            let checked = vm.selectedEntryPaths.contains(entry.entryPath)
                            let childCount = entry.isFolder
                                ? vm.remoteEntries.filter { !$0.isFolder && $0.entryPath.hasPrefix("\(entry.entryPath)/") }.count
                                : 0
                            VStack(spacing: 0) {
                                HStack(spacing: 12) {
                                    if inSelectionMode {
                                        Image(systemName: checked ? "checkmark.square.fill" : "square")
                                            .font(.title3)
                                            .foregroundStyle(checked ? .black : .secondary)
                                    }
                                    // Thumbnail badge
                                    if entry.isFolder {
                                        ZStack {
                                            RoundedRectangle(cornerRadius: 6)
                                                .fill(Color(red: 0.83, green: 0.63, blue: 0.09))
                                                .frame(width: 50, height: 44)
                                            Text("\(childCount)")
                                                .font(.caption.bold())
                                                .foregroundStyle(.white)
                                        }
                                    } else {
                                        ZStack {
                                            RoundedRectangle(cornerRadius: 4)
                                                .fill(.white)
                                                .overlay(RoundedRectangle(cornerRadius: 4).stroke(Color.gray.opacity(0.4), lineWidth: 1))
                                                .frame(width: 48, height: 58)
                                            Text("PDF")
                                                .font(.caption2.bold())
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 3)
                                                .background(Color(red: 0.78, green: 0.16, blue: 0.16))
                                                .foregroundStyle(.white)
                                                .clipShape(RoundedRectangle(cornerRadius: 3))
                                        }
                                    }

                                    VStack(alignment: .leading, spacing: 5) {
                                        Text(entry.entryName)
                                            .font(.body.bold())
                                            .foregroundStyle(.primary)
                                            .lineLimit(2)
                                        HStack {
                                            Text(entry.isFolder ? L10n.tf("資料夾 · {0} 份文件", childCount) : FileFormatters.formatSize(entry.fileSize))
                                            Spacer()
                                            Text(FileFormatters.formatDate(entry.modifiedDate))
                                        }
                                        .font(.caption)
                                        .foregroundStyle(checked ? Color(red: 0.09, green: 0.24, blue: 0.22) : .secondary)
                                    }
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 12)
                                .background(checked ? AppPalette.tealSelect : AppPalette.cardSurface)
                                .contentShape(Rectangle())
                                .onTapGesture {
                                    if inSelectionMode {
                                        vm.toggleSelectEntry(entry.entryPath)
                                    } else if entry.isFolder {
                                        vm.fileSearchQuery = ""
                                        searchExpanded = false
                                        vm.currentRemoteFolder = entry.entryPath
                                    } else {
                                        selectedQuickAction = "open"
                                        quickActionEntry = entry
                                    }
                                }
                                .onLongPressGesture {
                                    vm.setMultiSelectMode(true)
                                    vm.toggleSelectEntry(entry.entryPath)
                                }
                                Divider()
                            }
                        }
                    }
                }
                .background(AppPalette.cardSurface)
            }

            // 5. Dark Bottom Action Bar (shown only when items are selected)
            if inSelectionMode {
                HStack {
                    bottomActionBtn(L10n.t("複製"), icon: "doc.on.doc") { transferMode = "copy" }
                    bottomActionBtn(L10n.t("移動"), icon: "scissors") { transferMode = "move" }
                    if vm.selectedEntryPaths.count == 1 {
                        bottomActionBtn(L10n.t("重新命名"), icon: "pencil") {
                            if let p = vm.selectedEntryPaths.first,
                               let item = vm.remoteEntries.first(where: { $0.entryPath == p }) {
                                renameText = item.entryName
                                showRenameAlert = true
                            }
                        }
                    }
                    bottomActionBtn(L10n.t("刪除"), icon: "trash") { showDeleteConfirm = true }
                    bottomActionBtn(L10n.t("屬性"), icon: "info.circle") { showPropertiesSheet = true }
                }
                .padding(.vertical, 10)
                .background(AppPalette.darkBar)
            }
        }
        // Quick Action Dialog when tapping a PDF (GreenSelectableButton)
        .sheet(item: $quickActionEntry) { entry in
            VStack(alignment: .leading, spacing: 14) {
                Text(entry.entryName).font(.headline.bold())
                Text("\(FileFormatters.formatSize(entry.fileSize)) · \(FileFormatters.formatDate(entry.modifiedDate))")
                    .font(.caption).foregroundStyle(.secondary)
                GreenSelectableButton(title: L10n.t("在 Quaderno 遠端開啟"), systemImage: "arrow.right", selected: selectedQuickAction == "open", disabled: vm.busy) {
                    selectedQuickAction = "open"
                    quickActionEntry = nil
                    vm.openRemoteDocument(entry)
                }
                GreenSelectableButton(title: L10n.t("下載並分享／檢視"), systemImage: "square.and.arrow.up", selected: selectedQuickAction == "share", disabled: vm.busy) {
                    selectedQuickAction = "share"
                    quickActionEntry = nil
                    vm.downloadAndShareEntry(entry)
                }
                HStack {
                    Spacer()
                    Button(L10n.t("關閉")) { quickActionEntry = nil }
                        .fontWeight(.semibold)
                }
            }
            .padding(20)
            .presentationDetents([.height(250)])
        }
        // Copy / Move Target Folder Picker
        .sheet(isPresented: Binding(get: { transferMode != nil }, set: { if !$0 { transferMode = nil } })) {
            if let mode = transferMode {
                QuadernoFolderPickerSheet(
                    title: L10n.tf("{0} {1} 個項目", mode == "copy" ? L10n.t("複製") : L10n.t("移動"), vm.selectedEntryPaths.count),
                    remoteEntries: vm.remoteEntries,
                    selectedFolder: vm.currentRemoteFolder
                ) { dest in
                    let conflicts = vm.findTransferConflicts(targetFolder: dest)
                    if conflicts.isEmpty {
                        vm.transferSelected(to: dest, isCopy: mode == "copy", overwriteExisting: false)
                        transferMode = nil
                    } else {
                        pendingConflicts = conflicts
                        pendingConflictDest = dest
                    }
                }
            }
        }
        // Overwrite Conflict Alert
        .confirmationDialog(
            L10n.tf("目標資料夾已存在同名檔案（{0}），要覆寫或保留雙方？", pendingConflicts.prefix(3).joined(separator: ", ")),
            isPresented: Binding(
                get: { pendingConflictDest != nil },
                set: { if !$0 { pendingConflictDest = nil; transferMode = nil } }
            ),
            titleVisibility: .visible
        ) {
            Button(L10n.t("保留雙方")) {
                if let dest = pendingConflictDest, let mode = transferMode {
                    vm.transferSelected(to: dest, isCopy: mode == "copy", overwriteExisting: false)
                }
                pendingConflictDest = nil; transferMode = nil
            }
            Button(L10n.t("覆寫"), role: .destructive) {
                if let dest = pendingConflictDest, let mode = transferMode {
                    vm.transferSelected(to: dest, isCopy: mode == "copy", overwriteExisting: true)
                }
                pendingConflictDest = nil; transferMode = nil
            }
            Button(L10n.t("取消"), role: .cancel) { pendingConflictDest = nil; transferMode = nil }
        }
        // Create Folder Alert
        .alert(L10n.t("新增資料夾"), isPresented: $showNewFolderAlert) {
            TextField(L10n.t("資料夾名稱"), text: $newFolderName)
            Button(L10n.t("取消"), role: .cancel) { newFolderName = "" }
            Button(L10n.t("建立")) {
                let n = newFolderName; newFolderName = ""
                vm.createRemoteFolder(name: n)
            }
        }
        // Rename Alert
        .alert(L10n.t("重新命名"), isPresented: $showRenameAlert) {
            TextField(L10n.t("新名稱"), text: $renameText)
            Button(L10n.t("取消"), role: .cancel) {}
            Button(L10n.t("確定")) { vm.renameSingleSelected(to: renameText) }
        }
        // Delete Confirmation
        .confirmationDialog(L10n.tf("確認刪除 {0} 個項目？", vm.selectedEntryPaths.count), isPresented: $showDeleteConfirm, titleVisibility: .visible) {
            Button(L10n.t("確認刪除"), role: .destructive) { vm.deleteSelected() }
            Button(L10n.t("取消"), role: .cancel) {}
        }
        // Properties Sheet
        .sheet(isPresented: $showPropertiesSheet) {
            let items = vm.remoteEntries.filter { vm.selectedEntryPaths.contains($0.entryPath) }
            let totalSize = items.reduce(Int64(0)) { acc, item in
                acc + (item.isFolder ? vm.remoteEntries.filter { !$0.isFolder && $0.entryPath.hasPrefix("\(item.entryPath)/") }.reduce(0) { $0 + $1.fileSize } : item.fileSize)
            }
            NavigationStack {
                VStack(alignment: .leading, spacing: 8) {
                    if items.count == 1, let item = items.first {
                        Text(L10n.tf("名稱：{0}", item.entryName)).font(.headline)
                        Text(L10n.tf("類型：{0}", item.isFolder ? L10n.t("資料夾") : L10n.t("PDF 文件")))
                        Text(L10n.tf("路徑：{0}", item.entryPath))
                        Text(L10n.tf("大小：{0}", FileFormatters.formatSize(totalSize)))
                        if !item.modifiedDate.isEmpty { Text(L10n.tf("修改日期：{0}", FileFormatters.formatDate(item.modifiedDate))) }
                    } else {
                        Text(L10n.tf("已選取：共 {0} 項", items.count)).font(.headline)
                        Text(L10n.tf("總計大小：{0}", FileFormatters.formatSize(totalSize)))
                    }
                    Spacer()
                }
                .padding()
                .navigationTitle(L10n.t("屬性資訊"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L10n.t("確定")) { showPropertiesSheet = false } } }
            }
            .presentationDetents([.height(240)])
        }
        // Multi-File Upload Picker -> Target Folder Picker
        .sheet(isPresented: $showFileUploadPicker) {
            let epubType = UTType(filenameExtension: "epub") ?? .data
            DocumentPickerSheet(contentTypes: [.pdf, epubType, .plainText, .item], allowsMultipleSelection: true) { urls in
                pendingUploadFiles = urls
                if !urls.isEmpty { showUploadTargetPicker = true }
            }
        }
        .sheet(isPresented: $showUploadTargetPicker) {
            QuadernoFolderPickerSheet(
                title: L10n.tf("上傳 {0} 個檔案", pendingUploadFiles.count),
                remoteEntries: vm.remoteEntries,
                selectedFolder: vm.currentRemoteFolder
            ) { dest in
                let files = pendingUploadFiles
                pendingUploadFiles = []
                vm.uploadFiles(files, to: dest)
            }
        }
        // Upload as Native Template
        .sheet(isPresented: $showTemplateUploadPicker) {
            DocumentPickerSheet(contentTypes: [.pdf], allowsMultipleSelection: false) { urls in
                if !urls.isEmpty { vm.uploadFiles(urls, to: "Document", asTemplate: true) }
            }
        }
        // Multi-Folder Upload Sheet (取消 / 清除 / 開始)
        .sheet(isPresented: $showMultiFolderSheet) {
            NavigationStack {
                VStack(alignment: .leading, spacing: 12) {
                    Text(L10n.tf("目標：{0}", vm.currentRemoteFolder)).font(.subheadline).foregroundStyle(.secondary)
                    Button {
                        showFolderUploadPicker = true
                    } label: {
                        Text(L10n.t("＋ 加入資料夾"))
                            .foregroundStyle(AppPalette.subtleHint)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .overlay(Capsule().stroke(Color.gray.opacity(0.4), lineWidth: 1))
                    }
                    List(stagedUploadFolders, id: \.self) { url in
                        HStack {
                            Text(url.lastPathComponent)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(AppPalette.selectedGreen)
                                .foregroundStyle(.white)
                                .clipShape(RoundedRectangle(cornerRadius: 6))
                            Spacer()
                        }
                    }
                    HStack {
                        Button(L10n.t("取消")) {
                            stagedUploadFolders = []
                            showMultiFolderSheet = false
                        }
                        Spacer()
                        Button(L10n.t("清除")) { stagedUploadFolders = [] }
                            .disabled(stagedUploadFolders.isEmpty)
                        Spacer()
                        Button(L10n.t("開始")) {
                            let dirs = stagedUploadFolders
                            stagedUploadFolders = []
                            showMultiFolderSheet = false
                            vm.uploadFolders(dirs, to: vm.currentRemoteFolder)
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(AppPalette.selectedGreen)
                        .disabled(stagedUploadFolders.isEmpty)
                    }
                }
                .padding()
                .navigationTitle(L10n.t("上傳資料夾"))
                .navigationBarTitleDisplayMode(.inline)
            }
            .sheet(isPresented: $showFolderUploadPicker) {
                DocumentPickerSheet(contentTypes: [.folder], allowsMultipleSelection: true) { urls in
                    for u in urls where !stagedUploadFolders.contains(u) {
                        stagedUploadFolders.append(u)
                    }
                }
            }
        }
    }

    private func bottomActionBtn(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon).font(.subheadline)
                Text(title).font(.caption2)
            }
            .frame(maxWidth: .infinity)
            .foregroundStyle(.white)
        }
    }
}
