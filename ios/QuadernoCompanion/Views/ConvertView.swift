import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct ConvertView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var fontText: String = "13.5"
    @State private var showTargetFolderPicker = false
    @State private var showEpubPicker = false

    private func ensureTargetFolderSpecified() -> Bool {
        if vm.converterAutoUpload && vm.converterRemoteDir.isEmpty {
            showTargetFolderPicker = true
            vm.showToast("開啟推送到 Quaderno 時，請先指定目標資料夾")
            return false
        }
        return true
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                // 1. Typography, Auto-Push & PDF Compression Settings
                AppCard {
                    Text(L10n.t("排版與推播設定"))
                        .font(.headline.bold())

                    HStack {
                        Text(L10n.t("內文字體大小 (pt)")).font(.subheadline)
                        Spacer()
                        HStack(spacing: 4) {
                            TextField("13.5", text: $fontText)
                                .keyboardType(.decimalPad)
                                .multilineTextAlignment(.center)
                                .frame(width: 68)
                                .textFieldStyle(.roundedBorder)
                                .onChange(of: fontText) { val in
                                    if let d = Double(val), d >= 8.0 && d <= 48.0 {
                                        vm.updateConverterFontSize(d)
                                    }
                                }
                            Text("pt").font(.subheadline).foregroundStyle(.secondary)
                        }
                    }

                    Slider(
                        value: Binding(
                            get: { min(36.0, max(10.0, vm.converterFontSizePt)) },
                            set: { raw in
                                let snapped = (raw * 2.0).rounded() / 2.0
                                vm.updateConverterFontSize(snapped)
                                fontText = String(format: "%.1f", snapped)
                            }
                        ),
                        in: 10.0...36.0,
                        step: 0.5
                    )
                    .tint(Color(red: 0.12, green: 0.16, blue: 0.22))

                    Toggle(L10n.t("轉檔完成自動透過 Wi-Fi 推送到 Quaderno"), isOn: Binding(
                        get: { vm.converterAutoUpload },
                        set: { vm.updateConverterAutoUpload($0) }
                    ))
                    .tint(AppPalette.switchTeal)

                    if !vm.converterAutoUpload {
                        Text(L10n.t("目標資料夾"))
                            .font(.subheadline)
                            .foregroundStyle(AppPalette.subtleHint)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 11)
                            .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.gray.opacity(0.35), lineWidth: 1))
                    } else {
                        let hasDir = !vm.converterRemoteDir.isEmpty
                        Button { showTargetFolderPicker = true } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "magnifyingglass")
                                    .foregroundStyle(hasDir ? AppPalette.selectedGreen : Color.red)
                                Text(hasDir ? vm.converterRemoteDir : L10n.t("指定目標資料夾"))
                                    .foregroundStyle(hasDir ? Color.primary : Color.red)
                                    .fontWeight(hasDir ? .medium : .regular)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 10)
                            .overlay(Capsule().stroke(hasDir ? AppPalette.selectedGreen : Color.red, lineWidth: 1.1))
                        }
                    }

                    Toggle(L10n.t("壓縮 PDF 圖片"), isOn: Binding(
                        get: { vm.pdfCompressEnabled },
                        set: { vm.updatePdfCompressEnabled($0) }
                    ))
                    .tint(AppPalette.switchTeal)

                    if vm.pdfCompressEnabled {
                        HStack(spacing: 8) {
                            GreenSelectableChip(label: L10n.t("灰階壓縮"), selected: vm.pdfCompressMode == .grayscale) {
                                vm.updatePdfCompressMode(.grayscale)
                            }
                            GreenSelectableChip(label: L10n.t("彩色壓縮"), selected: vm.pdfCompressMode == .color) {
                                vm.updatePdfCompressMode(.color)
                            }
                        }
                    }
                }

                // 2. Web Article -> A4 PDF
                AppCard {
                    Text(L10n.t("網頁文章 → A4 PDF")).font(.headline.bold())
                    Text(L10n.t("秘訣：在 Safari 或瀏覽器看到好文章時，可直接透過「分享 → Quaderno 助手」帶入網址！"))
                        .font(.caption)
                        .foregroundStyle(AppPalette.subtleHint)

                    HStack(spacing: 4) {
                        Text("https://")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.secondary)
                        TextField("", text: Binding(
                            get: { vm.webUrlInput },
                            set: { vm.updateWebUrl($0) }
                        ))
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        if !vm.webUrlInput.isEmpty {
                            Button { vm.updateWebUrl("") } label: {
                                Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .background(Color.white.opacity(0.6))
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(Color.gray.opacity(0.5), lineWidth: 1))

                    GreenSelectableButton(
                        title: L10n.t("轉成 A4 PDF"),
                        systemImage: "paperplane.fill",
                        selected: true,
                        disabled: vm.webUrlInput.trimmingCharacters(in: .whitespaces).isEmpty || vm.busy
                    ) {
                        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                        if ensureTargetFolderSpecified() {
                            vm.convertWebUrl()
                        }
                    }
                }

                // 3. EPUB -> A4 PDF
                AppCard {
                    Text(L10n.t("EPUB 電子書 → A4 PDF")).font(.headline.bold())
                    Text(L10n.t("自動解析章節與內嵌插圖，保留原主檔名並排版為 13.3 吋 A4 最適格式。"))
                        .font(.caption)
                        .foregroundStyle(AppPalette.subtleHint)

                    GreenSelectableButton(
                        title: L10n.t("選擇 EPUB 檔案並轉換"),
                        systemImage: "plus",
                        selected: true,
                        disabled: vm.busy
                    ) {
                        if ensureTargetFolderSpecified() {
                            showEpubPicker = true
                        }
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: sizeClass == .regular ? 680 : .infinity)
            .frame(maxWidth: .infinity)
        }
        .onAppear {
            fontText = String(format: "%.1f", vm.converterFontSizePt)
        }
        .sheet(isPresented: $showTargetFolderPicker) {
            QuadernoFolderPickerSheet(
                title: "選擇 Quaderno 目標資料夾",
                remoteEntries: vm.remoteEntries,
                selectedFolder: vm.converterRemoteDir.isEmpty ? "Document" : vm.converterRemoteDir
            ) { picked in
                vm.updateConverterRemoteDir(picked)
            }
        }
        .sheet(isPresented: $showEpubPicker) {
            let epubType = UTType(filenameExtension: "epub") ?? .data
            DocumentPickerSheet(contentTypes: [epubType, .data], allowsMultipleSelection: false) { urls in
                if let u = urls.first { vm.convertEpub(url: u) }
            }
        }
    }
}
