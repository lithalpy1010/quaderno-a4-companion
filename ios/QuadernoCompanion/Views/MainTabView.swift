import SwiftUI

struct MainTabView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    private let tabs: [(index: Int, title: String, icon: String)] = [
        (0, "連線", "house.fill"),
        (1, "檔案", "folder.fill"),
        (2, "同步", "arrow.triangle.2.circlepath"),
        (3, "轉檔", "paperplane.fill"),
        (4, "筆記", "pencil"),
        (5, "範本", "calendar")
    ]

    var body: some View {
        VStack(spacing: 0) {
            // Top progress bar (on Connect tab 0, busy messages always appear at bottom instead!)
            if vm.busy && vm.selectedTab != 0 {
                VStack(alignment: .leading, spacing: 4) {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .tint(AppPalette.selectedGreen)
                    if !vm.busyMessage.isEmpty {
                        Text(L10n.translateDynamic(vm.busyMessage))
                            .font(.caption)
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.bottom, 6)
                    }
                }
                .frame(maxWidth: .infinity)
                .background(AppPalette.darkBar)
            }

            // Main active tab content (adaptive max width on iPad for comfortable reading, full-bleed on Files/Monitor)
            ZStack(alignment: .bottom) {
                Group {
                    switch vm.selectedTab {
                    case 0: ConnectView(vm: vm)
                    case 1: FilesView(vm: vm)
                    case 2: SyncView(vm: vm)
                    case 3: ConvertView(vm: vm)
                    case 4: NotesView(vm: vm)
                    default: NotebookView(vm: vm)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(AppPalette.background)

                // Black-background, white-text bottom Toast/Snackbar
                if let toast = vm.toastMessage {
                    Text(L10n.translateDynamic(toast))
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                        .frame(maxWidth: sizeClass == .regular ? 540 : .infinity, alignment: .leading)
                        .background(AppPalette.darkBar)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .shadow(color: .black.opacity(0.25), radius: 8, y: 3)
                        .padding(.horizontal, 14)
                        .padding(.bottom, 12)
                        .transition(.opacity.combined(with: .move(edge: .bottom)))
                        .onTapGesture { vm.toastMessage = nil }
                }
            }

            // Connect tab (tab 0): bottom progress & message banner
            if vm.busy && vm.selectedTab == 0 {
                VStack(alignment: .leading, spacing: 4) {
                    ProgressView()
                        .progressViewStyle(.linear)
                        .tint(AppPalette.selectedGreen)
                    if !vm.busyMessage.isEmpty {
                        Text(L10n.translateDynamic(vm.busyMessage))
                            .font(.caption)
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.bottom, 6)
                    }
                }
                .frame(maxWidth: .infinity)
                .background(AppPalette.darkBar)
            }

            // Bottom 6-Tab Bar (hidden during Files multi-select so FileActionBar replaces it cleanly)
            let hideBottomTabs = vm.selectedTab == 1 && (vm.multiSelectMode || !vm.selectedEntryPaths.isEmpty)
            if !hideBottomTabs {
                VStack(spacing: 0) {
                    Divider()
                    HStack(spacing: 4) {
                        ForEach(tabs, id: \.index) { tab in
                            let selected = vm.selectedTab == tab.index
                            Button {
                                vm.selectedTab = tab.index
                            } label: {
                                VStack(spacing: 3) {
                                    Image(systemName: tab.icon)
                                        .font(.system(size: sizeClass == .regular ? 18 : 16, weight: .semibold))
                                    Text(L10n.t(tab.title))
                                        .font(.system(size: sizeClass == .regular ? 12 : 11, weight: selected ? .bold : .medium))
                                        .lineLimit(1)
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 7)
                                .background(selected ? Color(white: 0.07) : Color.clear)
                                .foregroundStyle(selected ? Color.white : Color(red: 0.22, green: 0.25, blue: 0.32))
                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                            }
                        }
                    }
                    .padding(.horizontal, sizeClass == .regular ? 24 : 6)
                    .padding(.vertical, 5)
                    .background(Color(red: 0.953, green: 0.957, blue: 0.965))
                }
            }
        }
        .animation(.easeInOut(duration: 0.2), value: vm.toastMessage)
        .sheet(isPresented: Binding(
            get: { vm.shareSheetItem != nil },
            set: { if !$0 { vm.shareSheetItem = nil } }
        )) {
            if let url = vm.shareSheetItem {
                ActivityShareSheet(items: [url])
            }
        }
        .fullScreenCover(isPresented: $vm.liveMonitorActive) {
            LiveColorMonitorView(vm: vm)
        }
    }
}
