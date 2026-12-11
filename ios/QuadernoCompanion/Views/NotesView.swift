import SwiftUI
import UniformTypeIdentifiers

struct NotesView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var selectedAction = "single"
    @State private var showOutputFolderPicker = false
    @State private var showPdfPicker = false

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                AppCard {
                    Text(L10n.t("手寫筆記與螢光筆自動擷取"))
                        .font(.headline.bold())
                    Text(L10n.t("自動解析 Quaderno PDF 內的螢光筆重點與手寫筆跡，輸出 Markdown 與標註頁截圖（可直接存進 iCloud / Obsidian 資料夾）。"))
                        .font(.caption)
                        .foregroundStyle(AppPalette.subtleHint)

                    Text(L10n.tf("筆記輸出資料夾：{0}", vm.notesOutputName.isEmpty ? L10n.t("尚未指定") : vm.notesOutputName))
                        .font(.caption)
                        .foregroundStyle(AppPalette.subtleHint)

                    Button { showOutputFolderPicker = true } label: {
                        Label(L10n.t("選擇筆記輸出資料夾"), systemImage: "magnifyingglass")
                            .font(.caption.weight(.medium))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 9)
                            .foregroundStyle(AppPalette.subtleHint)
                            .overlay(Capsule().stroke(Color.gray.opacity(0.35), lineWidth: 1))
                    }

                    GreenSelectableButton(
                        title: L10n.t("從單一 PDF 擷取筆記"),
                        selected: selectedAction == "single",
                        disabled: vm.busy
                    ) {
                        selectedAction = "single"
                        showPdfPicker = true
                    }

                    GreenSelectableButton(
                        title: L10n.t("批次掃描整個同步資料夾"),
                        selected: selectedAction == "batch",
                        disabled: vm.busy
                    ) {
                        selectedAction = "batch"
                        vm.extractAllFromSyncFolder()
                    }
                }

                if !vm.notesLogs.isEmpty {
                    AppCard {
                        Text(L10n.t("擷取紀錄")).font(.subheadline.bold())
                        ForEach(vm.notesLogs, id: \.self) { line in
                            Text(L10n.translateDynamic(line)).font(.caption).foregroundStyle(AppPalette.selectedGreen)
                        }
                    }
                }

                if !vm.notesPreviewMarkdown.isEmpty {
                    AppCard {
                        Text(L10n.t("Markdown 預覽")).font(.subheadline.bold())
                        Text(vm.notesPreviewMarkdown)
                            .font(.caption.monospaced())
                            .textSelection(.enabled)
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: sizeClass == .regular ? 680 : .infinity)
            .frame(maxWidth: .infinity)
        }
        .sheet(isPresented: $showOutputFolderPicker) {
            DocumentPickerSheet(contentTypes: [.folder], allowsMultipleSelection: false) { urls in
                if let u = urls.first { vm.setNotesOutputURL(u) }
            }
        }
        .sheet(isPresented: $showPdfPicker) {
            DocumentPickerSheet(contentTypes: [.pdf], allowsMultipleSelection: false) { urls in
                if let u = urls.first { vm.extractSinglePdf(url: u) }
            }
        }
    }
}
