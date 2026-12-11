import SwiftUI
import UIKit

struct ConnectView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var selectedAction: String = "wake"
    @State private var pinInput: String = ""
    @FocusState private var pinFieldFocused: Bool
    @State private var showSleepSheet: Bool = false
    @State private var showClearCacheAlert: Bool = false
    @State private var showBluetoothSheet: Bool = false

    private var status: DeviceStatus? { vm.deviceStatus }

    var body: some View {
        VStack(spacing: 0) {
            // Top Status Strip: Storage %, Online Indicator, Battery %
            HStack(spacing: 14) {
                Spacer()
                HStack(spacing: 4) {
                    Image(systemName: "internaldrive")
                        .font(.caption)
                    Text(status != nil ? "\(status!.storageFreePercent)%" : "--%")
                        .font(.footnote.weight(.semibold))
                }
                .foregroundStyle(.white)

                HStack(spacing: 5) {
                    Circle()
                        .fill(status != nil ? Color(red: 0.13, green: 0.77, blue: 0.37) : Color.gray)
                        .frame(width: 9, height: 9)
                    Text(status != nil ? L10n.t("已連線") : L10n.t("未連線"))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(status != nil ? Color(red: 0.53, green: 0.94, blue: 0.67) : Color(white: 0.82))
                }

                HStack(spacing: 4) {
                    Image(systemName: "battery.75")
                        .font(.caption)
                    Text(status != nil ? "\(status!.batteryLevel)%" : "--%")
                        .font(.footnote.weight(.semibold))
                }
                .foregroundStyle(.white)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(Color(red: 0.122, green: 0.125, blue: 0.141))

            ScrollView {
                VStack(spacing: 12) {
                    // Upper Card: Connection & Pairing
                    AppCard {
                        Text(L10n.t("連線與配對"))
                            .font(.headline.bold())

                        HStack(spacing: 8) {
                            TextField(L10n.t("Quaderno IP (例: 192.168.1.50)"), text: Binding(
                                get: { vm.deviceAddr },
                                set: { vm.updateDeviceAddr($0) }
                            ))
                            .keyboardType(.numbersAndPunctuation)
                            .textFieldStyle(.roundedBorder)

                            Button {
                                vm.scanForDevices()
                            } label: {
                                Label(L10n.t("掃描"), systemImage: "magnifyingglass")
                                    .font(.subheadline.weight(.semibold))
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 9)
                                    .background(Color.gray.opacity(0.2))
                                    .foregroundStyle(.primary)
                                    .clipShape(Capsule())
                            }
                            .disabled(vm.busy)
                        }

                        if !vm.discoveredDevices.isEmpty {
                            ForEach(vm.discoveredDevices) { dev in
                                Button {
                                    vm.updateDeviceAddr(dev.hostIp)
                                } label: {
                                    Text("\(dev.name) · \(L10n.t(dev.serviceType))")
                                        .font(.subheadline)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 8)
                                        .overlay(Capsule().stroke(Color.gray.opacity(0.5), lineWidth: 1))
                                }
                            }
                        }

                        HStack(spacing: 8) {
                            GreenSelectableButton(
                                title: vm.isPaired ? L10n.t("重新配對") : L10n.t("開始配對"),
                                selected: selectedAction == "pair" || !vm.isPaired,
                                disabled: vm.busy
                            ) {
                                selectedAction = "pair"
                                vm.startPairing()
                            }
                            GreenSelectableButton(
                                title: L10n.t("喚醒"),
                                systemImage: "arrow.clockwise",
                                selected: selectedAction == "wake" && vm.isPaired,
                                disabled: !vm.isPaired || vm.busy
                            ) {
                                selectedAction = "wake"
                                vm.refreshDeviceAndFiles()
                            }
                        }

                        HStack(spacing: 8) {
                            GreenSelectableButton(
                                title: L10n.t("藍牙連線"),
                                selected: selectedAction == "bt",
                                disabled: vm.busy
                            ) {
                                selectedAction = "bt"
                                showBluetoothSheet = true
                                vm.bluetoothScanner.startScan()
                            }
                            if vm.isPaired {
                                GreenSelectableButton(
                                    title: L10n.t("休眠／喚醒設定"),
                                    selected: selectedAction == "sleep",
                                    disabled: vm.busy
                                ) {
                                    selectedAction = "sleep"
                                    showSleepSheet = true
                                }
                            } else {
                                Color.clear.frame(maxWidth: .infinity, maxHeight: 1)
                            }
                        }
                    }

                    // Lower Card: Quaderno Device Info
                    AppCard {
                        Text(L10n.t("Quaderno 裝置資訊"))
                            .font(.headline.bold())

                        let freeLine = (status != nil && status!.storageTotalBytes > 0)
                            ? String(format: "%.2f GB /", status!.storageFreeGb) : "--"
                        let totalLine = (status != nil && status!.storageTotalBytes > 0)
                            ? String(format: "%.2f GB", status!.storageTotalGb) : "--"
                        let batteryText = status != nil ? "\(status!.batteryLevel)%" : "--"
                        let macText = !vm.deviceMac.isEmpty ? vm.deviceMac : (status?.macAddress.isEmpty == false ? status!.macAddress : "--")
                        let btText = !vm.deviceBtAddress.isEmpty ? vm.deviceBtAddress : (status?.btAddress.isEmpty == false ? status!.btAddress : "--")

                        HStack(alignment: .top, spacing: 10) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(L10n.t("剩餘 /"))
                                Text(L10n.t("全部空間："))
                            }
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(freeLine)
                                Text(totalLine)
                            }
                            .font(.subheadline.weight(.semibold))
                        }

                        infoRow(L10n.t("目前電池容量："), batteryText)
                        infoRow(L10n.t("MAC 位址："), macText)
                        infoRow(L10n.t("藍牙位址："), btText)

                        Divider().padding(.vertical, 4)

                        if vm.isPaired {
                            outlineActionButton(L10n.t("遠端截圖"), disabled: vm.busy) {
                                vm.captureScreenshot()
                            }
                        }

                        outlineActionButton(L10n.tf("清除暫存 ({0})", FileFormatters.formatSize(vm.cacheStats.totalBytes)), disabled: vm.busy) {
                            vm.refreshCacheStats()
                            showClearCacheAlert = true
                        }

                        if vm.isPaired {
                            outlineActionButton(L10n.t("清除憑證"), disabled: vm.busy) {
                                vm.clearPairing()
                            }
                        }
                    }

                    // Language Switcher Card (Auto / 繁體中文 / 简体中文 / English)
                    AppCard {
                        HStack(spacing: 6) {
                            Image(systemName: "globe")
                                .foregroundStyle(AppPalette.selectedGreen)
                            Text(L10n.t("語言 / Language"))
                                .font(.subheadline.bold())
                        }
                        HStack(spacing: 6) {
                            GreenSelectableChip(label: L10n.t("自動"), selected: vm.appLanguage == .system) {
                                vm.updateAppLanguage(.system)
                            }
                            GreenSelectableChip(label: "繁體中文", selected: vm.appLanguage == .zhHant) {
                                vm.updateAppLanguage(.zhHant)
                            }
                            GreenSelectableChip(label: "简体中文", selected: vm.appLanguage == .zhHans) {
                                vm.updateAppLanguage(.zhHans)
                            }
                            GreenSelectableChip(label: "English", selected: vm.appLanguage == .en) {
                                vm.updateAppLanguage(.en)
                            }
                        }
                    }
                }
                .padding(14)
                .frame(maxWidth: sizeClass == .regular ? 680 : .infinity)
                .frame(maxWidth: .infinity)
            }
        }
        // PIN Pairing Sheet (high-contrast white field + black digits; preserves session on submit)
        .sheet(isPresented: Binding(
            get: { vm.activePairingSession != nil },
            set: { if !$0 { vm.activePairingSession = nil; pinInput = "" } }
        )) {
            NavigationStack {
                VStack(spacing: 20) {
                    Text(L10n.t("請輸入 Quaderno 螢幕上顯示的 PIN 碼"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)

                    TextField(L10n.t("輸入 8 位數 PIN 碼"), text: $pinInput)
                        .keyboardType(.numberPad)
                        .font(.system(size: 26, weight: .bold, design: .monospaced))
                        .foregroundStyle(Color.black)
                        .tint(AppPalette.selectedGreen)
                        .multilineTextAlignment(.center)
                        .padding(.vertical, 14)
                        .padding(.horizontal, 16)
                        .background(Color.white)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(AppPalette.selectedGreen, lineWidth: 1.5)
                        )
                        .focused($pinFieldFocused)

                    HStack(spacing: 12) {
                        Button {
                            vm.activePairingSession = nil
                            pinInput = ""
                        } label: {
                            Text(L10n.t("取消"))
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .foregroundStyle(.primary)
                                .background(Color.white)
                                .clipShape(Capsule())
                                .overlay(Capsule().stroke(Color.gray.opacity(0.5), lineWidth: 1))
                        }

                        Button {
                            let session = vm.activePairingSession
                            let pin = pinInput
                            pinInput = ""
                            vm.submitPairingPin(pin, session: session)
                        } label: {
                            Text(L10n.t("完成配對"))
                                .font(.subheadline.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .foregroundStyle(.white)
                                .background(pinInput.trimmingCharacters(in: .whitespaces).isEmpty
                                            ? AppPalette.selectedGreen.opacity(0.45)
                                            : AppPalette.selectedGreen)
                                .clipShape(Capsule())
                        }
                        .disabled(pinInput.trimmingCharacters(in: .whitespaces).isEmpty)
                    }

                    Spacer()
                }
                .padding(20)
                .background(AppPalette.background)
                .navigationTitle(L10n.t("輸入 Quaderno 配對 PIN 碼"))
                .navigationBarTitleDisplayMode(.inline)
                .onAppear {
                    pinInput = ""
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) {
                        pinFieldFocused = true
                    }
                }
            }
            .preferredColorScheme(.light)
            .presentationDetents([.height(260), .medium])
            .interactiveDismissDisabled(false)
        }
        // Screenshot Preview Sheet (3 buttons: 開啟、下載、關閉)
        .sheet(isPresented: Binding(
            get: { vm.screenshotImage != nil },
            set: { if !$0 { vm.screenshotImage = nil } }
        )) {
            NavigationStack {
                VStack(spacing: 14) {
                    if let img = vm.screenshotImage {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                            .padding()
                    }
                    HStack(spacing: 12) {
                        Button(L10n.t("開啟")) { vm.openScreenshotExternally() }
                            .buttonStyle(.borderedProminent)
                            .tint(AppPalette.selectedGreen)
                        Button(L10n.t("下載")) { vm.saveScreenshotToPhotos() }
                            .buttonStyle(.bordered)
                        Button(L10n.t("關閉")) { vm.screenshotImage = nil }
                            .buttonStyle(.bordered)
                    }
                    .padding(.bottom, 16)
                }
                .navigationTitle(L10n.t("Quaderno 螢幕截圖"))
                .navigationBarTitleDisplayMode(.inline)
            }
        }
        // Clear Cache Confirmation
        .confirmationDialog(L10n.t("清除暫存空間"), isPresented: $showClearCacheAlert, titleVisibility: .visible) {
            Button(L10n.t("僅清暫存檔（保留離線搜尋索引）")) { vm.clearCache(includeFileIndex: false) }
            Button(L10n.t("全部清除（含離線索引）"), role: .destructive) { vm.clearCache(includeFileIndex: true) }
            Button(L10n.t("取消"), role: .cancel) {}
        }
        // Sleep Settings Sheet
        .sheet(isPresented: $showSleepSheet) {
            NavigationStack {
                VStack(alignment: .leading, spacing: 14) {
                    Text(L10n.tf("目前設定：{0}", vm.standbyTimeout.isEmpty ? L10n.t("尚未讀取") : vm.standbyTimeout))
                        .font(.subheadline.weight(.semibold))
                    Text(L10n.t("建議在 Quaderno 系統設定開啟「休眠時維持 Wi-Fi 連線」，以獲得最佳喚醒體驗。"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 8)], spacing: 8) {
                        ForEach(["10", "30", "60", "never"], id: \.self) { opt in
                            let label = opt == "never" ? L10n.t("永不休眠") : L10n.tf("{0} 分鐘", opt)
                            GreenSelectableChip(label: label, selected: vm.standbyTimeout == opt) {
                                vm.updateStandbyTimeout(opt)
                                showSleepSheet = false
                            }
                        }
                    }
                    Spacer()
                }
                .padding()
                .navigationTitle(L10n.t("休眠／喚醒設定"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button(L10n.t("關閉")) { showSleepSheet = false } }
                }
            }
            .presentationDetents([.medium])
        }
        // Bluetooth Sheet
        .sheet(isPresented: $showBluetoothSheet) {
            NavigationStack {
                VStack(spacing: 12) {
                    Text(L10n.translateDynamic(vm.bluetoothScanner.statusText))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    HStack(spacing: 8) {
                        Button(L10n.t("重新掃描")) { vm.bluetoothScanner.startScan() }
                            .buttonStyle(.borderedProminent)
                            .tint(AppPalette.selectedGreen)
                        Button(L10n.t("開啟 iOS 藍牙設定")) {
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        }
                        .buttonStyle(.bordered)
                    }
                    List(vm.bluetoothScanner.devices) { dev in
                        HStack {
                            Text(dev.isLikelyQuaderno ? "★ \(dev.name)" : dev.name)
                                .fontWeight(dev.isLikelyQuaderno ? .bold : .regular)
                            Spacer()
                            Text("\(dev.rssi) dBm")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .padding(.top, 12)
                .navigationTitle(L10n.t("藍牙連線"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(L10n.t("關閉")) {
                            vm.bluetoothScanner.stopScan()
                            showBluetoothSheet = false
                        }
                    }
                }
            }
            .presentationDetents([.medium, .large])
        }
    }

    private func infoRow(_ label: String, _ value: String) -> some View {
        HStack(spacing: 4) {
            Text(label).font(.subheadline).foregroundStyle(.secondary)
            Text(value).font(.subheadline.weight(.semibold))
            Spacer()
        }
    }

    private func outlineActionButton(_ title: String, disabled: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .foregroundStyle(.primary)
                .overlay(Capsule().stroke(Color.gray.opacity(0.55), lineWidth: 1))
        }
        .disabled(disabled)
        .opacity(disabled ? 0.5 : 1)
    }
}
