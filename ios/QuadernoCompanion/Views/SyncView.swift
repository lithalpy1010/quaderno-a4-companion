import SwiftUI
import UniformTypeIdentifiers

struct SyncView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var showSyncFolderPicker = false
    @State private var showQuadernoFolderPicker = false
    @State private var showMonitorFolderPicker = false

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                // 1. Folder Sync Card
                AppCard {
                    Text(L10n.tf("同步資料夾：{0}", vm.syncFolderName.isEmpty ? L10n.t("尚未選擇") : vm.syncFolderName))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(AppPalette.syncBlue)

                    Button { showSyncFolderPicker = true } label: {
                        Label(L10n.t("選擇資料夾"), systemImage: "magnifyingglass")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .foregroundStyle(AppPalette.softBlue)
                            .overlay(Capsule().stroke(AppPalette.softBlue, lineWidth: 1))
                    }

                    Text(L10n.tf("Quaderno 資料夾：{0}", vm.remoteSyncDir))
                        .font(.subheadline.weight(.medium))

                    Button { showQuadernoFolderPicker = true } label: {
                        Label(L10n.t("選擇 Quaderno 資料夾"), systemImage: "magnifyingglass")
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .foregroundStyle(AppPalette.subtleHint)
                            .overlay(Capsule().stroke(Color.gray.opacity(0.35), lineWidth: 1))
                    }

                    Text(L10n.t("同步方式")).font(.subheadline.weight(.medium))
                    HStack(spacing: 8) {
                        ForEach([("both", "雙向"), ("upload", "僅上傳"), ("download", "僅下載")], id: \.0) { key, label in
                            GreenSelectableChip(label: L10n.t(label), selected: vm.syncDirection == key) {
                                vm.updateSyncDirection(key)
                            }
                        }
                    }

                    Toggle(L10n.t("覆蓋舊檔前自動備份至 .quaderno_backup"), isOn: Binding(
                        get: { vm.backupBeforeOverwrite },
                        set: { vm.updateBackupBeforeOverwrite($0) }
                    ))
                    .tint(AppPalette.switchTeal)

                    Toggle(L10n.t("下載新版 PDF 後自動擷取手寫筆記"), isOn: Binding(
                        get: { vm.autoExtractOnSync },
                        set: { vm.updateAutoExtractOnSync($0) }
                    ))
                    .tint(AppPalette.switchTeal)

                    HStack(spacing: 8) {
                        Button {
                            vm.runCloudSync(dryRun: true)
                        } label: {
                            Text(L10n.t("預覽同步計畫"))
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .foregroundStyle(.primary)
                                .overlay(Capsule().stroke(Color.gray.opacity(0.55), lineWidth: 1))
                        }
                        .disabled(vm.busy)

                        Button {
                            vm.runCloudSync(dryRun: false)
                        } label: {
                            Label(L10n.t("立即同步"), systemImage: "arrow.clockwise")
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 10)
                                .background(Color(red: 0.12, green: 0.16, blue: 0.22))
                                .foregroundStyle(.white)
                                .clipShape(Capsule())
                        }
                        .disabled(vm.busy)
                    }
                }

                // 2. Background Wi-Fi Auto Sync Schedule Card
                AppCard {
                    Toggle(L10n.t("背景 Wi-Fi 自動排程同步"), isOn: Binding(
                        get: { vm.autoSyncIntervalMin > 0 },
                        set: { on in vm.updateAutoSyncInterval(on ? (vm.autoSyncIntervalMin > 0 ? vm.autoSyncIntervalMin : 30) : 0) }
                    ))
                    .font(.subheadline.bold())
                    .tint(AppPalette.switchTeal)

                    HStack(spacing: 8) {
                        ForEach([(30, "30 分鐘"), (60, "60 分鐘"), (0, "永不")], id: \.0) { min, label in
                            GreenSelectableChip(label: L10n.t(label), selected: vm.autoSyncIntervalMin == min) {
                                vm.updateAutoSyncInterval(min)
                            }
                        }
                    }
                }

                if !vm.syncLogs.isEmpty {
                    AppCard {
                        Text(L10n.t("同步紀錄")).font(.subheadline.bold())
                        ForEach(vm.syncLogs, id: \.self) { line in
                            Text(L10n.translateDynamic(line)).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }

                // 3. Bottom Section: Quaderno Live Color Monitor Card
                AppCard {
                    Text(L10n.t("Quaderno 彩色監控"))
                        .font(.subheadline.bold())
                    Text(L10n.t("即時在 iPhone／iPad 同步觀看 Quaderno 多色筆記、螢光筆與塗鴉實況（支援螢幕常亮、雙指縮放、旋轉 90°、背景省電）。"))
                        .font(.caption)
                        .foregroundStyle(AppPalette.subtleHint)

                    Text(L10n.t("更新頻率")).font(.subheadline.weight(.medium))
                    HStack(spacing: 6) {
                        ForEach([(500, "0.5秒（最即時）"), (1000, "1.0秒（推薦）"), (2000, "2.0秒（省電）")], id: \.0) { ms, label in
                            GreenSelectableChip(label: L10n.t(label), selected: vm.monitorIntervalMs == ms) {
                                vm.updateMonitorInterval(ms)
                            }
                        }
                    }

                    Text(L10n.tf("彩色圖檔儲存資料夾：{0}", vm.monitorSaveFolderName.isEmpty ? L10n.t("尚未指定（儲存時將提示選擇）") : vm.monitorSaveFolderName))
                        .font(.caption)
                        .foregroundStyle(vm.monitorSaveFolderName.isEmpty ? AppPalette.subtleHint : AppPalette.syncBlue)

                    Button { showMonitorFolderPicker = true } label: {
                        Label(L10n.t("選擇儲存資料夾"), systemImage: "magnifyingglass")
                            .font(.subheadline.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .foregroundStyle(AppPalette.subtleHint)
                            .overlay(Capsule().stroke(Color.gray.opacity(0.35), lineWidth: 1))
                    }

                    GreenSelectableButton(
                        title: vm.isPaired ? L10n.t("開啟彩色監控") : L10n.t("請先於「連線」完成配對"),
                        selected: true,
                        disabled: !vm.isPaired || vm.busy
                    ) {
                        vm.startLiveColorMonitor()
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: sizeClass == .regular ? 680 : .infinity)
            .frame(maxWidth: .infinity)
        }
        .sheet(isPresented: $showSyncFolderPicker) {
            DocumentPickerSheet(contentTypes: [.folder], allowsMultipleSelection: false) { urls in
                if let u = urls.first { vm.setSyncFolderURL(u) }
            }
        }
        .sheet(isPresented: $showQuadernoFolderPicker) {
            QuadernoFolderPickerSheet(
                title: "選擇 Quaderno 資料夾",
                remoteEntries: vm.remoteEntries,
                selectedFolder: vm.remoteSyncDir
            ) { picked in
                vm.updateRemoteSyncDir(picked)
            }
        }
        .sheet(isPresented: $showMonitorFolderPicker) {
            DocumentPickerSheet(contentTypes: [.folder], allowsMultipleSelection: false) { urls in
                if let u = urls.first { vm.setMonitorSaveFolderURL(u) }
            }
        }
    }
}
