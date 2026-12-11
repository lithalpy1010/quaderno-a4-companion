import SwiftUI

struct NotebookView: View {
    @ObservedObject var vm: QuadernoViewModel
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var selectedGenAction = "upload"

    private let templates: [(key: String, label: String)] = [
        ("cornell", "康乃爾"),
        ("grid", "5mm方格"),
        ("ruled", "橫線"),
        ("dot", "點陣"),
        ("meeting", "會議紀錄")
    ]

    private var years: [Int] {
        let now = Calendar.current.component(.year, from: Date())
        return [now, now + 1, now + 2]
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 12) {
                AppCard {
                    Text(L10n.t("超連結 A4 數位筆記本產生器"))
                        .font(.headline.bold())
                    Text(L10n.t("內建整年 12 個月曆、52 週計畫頁與右側章節分頁標籤，每個日期與章節皆可在 Quaderno 點擊跳頁。"))
                        .font(.caption)
                        .foregroundStyle(AppPalette.subtleHint)

                    Text(L10n.t("年份（每年自動更新）"))
                        .font(.subheadline.weight(.medium))

                    // Vertically stacked 3-year selector (green-bg/white-text selected)
                    VStack(alignment: .leading, spacing: 6) {
                        ForEach(years, id: \.self) { yr in
                            GreenSelectableChip(label: L10n.tf("{0} 年", yr), selected: vm.notebookYear == yr) {
                                vm.updateNotebookYear(yr)
                            }
                        }
                    }

                    TextField(L10n.t("筆記本標題"), text: Binding(
                        get: { vm.notebookTitle },
                        set: { vm.updateNotebookTitle($0) }
                    ))
                    .textFieldStyle(.roundedBorder)

                    HStack(spacing: 8) {
                        GreenSelectableButton(
                            title: L10n.t("產生 PDF"),
                            selected: selectedGenAction == "pdf" || !vm.isPaired,
                            disabled: vm.busy
                        ) {
                            selectedGenAction = "pdf"
                            vm.generateNotebook(uploadAfter: false)
                        }
                        GreenSelectableButton(
                            title: L10n.t("產生並上傳"),
                            systemImage: "paperplane.fill",
                            selected: selectedGenAction == "upload" && vm.isPaired,
                            disabled: !vm.isPaired || vm.busy
                        ) {
                            selectedGenAction = "upload"
                            vm.generateNotebook(uploadAfter: true)
                        }
                    }
                }

                AppCard {
                    HStack {
                        Text(L10n.tf("自訂章節（{0} 個分頁）", vm.notebookSections.count))
                            .font(.headline.bold())
                        Spacer()
                        Button {
                            var copy = vm.notebookSections
                            copy.append(NotebookSectionConfig(name: L10n.tf("章節 {0}", copy.count + 1), template: "ruled", pages: 8))
                            vm.updateNotebookSections(copy)
                        } label: {
                            Label(L10n.t("新增"), systemImage: "plus")
                                .font(.subheadline.bold())
                                .foregroundStyle(AppPalette.selectedGreen)
                        }
                    }

                    ForEach(Array(vm.notebookSections.enumerated()), id: \.element.id) { idx, sec in
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                TextField(L10n.t("章節名稱"), text: Binding(
                                    get: { sec.name },
                                    set: { newName in
                                        var copy = vm.notebookSections
                                        copy[idx].name = newName
                                        vm.updateNotebookSections(copy)
                                    }
                                ))
                                .textFieldStyle(.roundedBorder)

                                Stepper(L10n.tf("{0} 頁", sec.pages), value: Binding(
                                    get: { sec.pages },
                                    set: { newPages in
                                        var copy = vm.notebookSections
                                        copy[idx].pages = newPages
                                        vm.updateNotebookSections(copy)
                                    }
                                ), in: 1...30)
                                .fixedSize()

                                if vm.notebookSections.count > 1 {
                                    Button(role: .destructive) {
                                        var copy = vm.notebookSections
                                        copy.remove(at: idx)
                                        vm.updateNotebookSections(copy)
                                    } label: {
                                        Image(systemName: "trash")
                                    }
                                }
                            }

                            LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 6)], alignment: .leading, spacing: 6) {
                                ForEach(templates, id: \.key) { tmpl in
                                    GreenSelectableChip(label: L10n.t(tmpl.label), selected: sec.template == tmpl.key) {
                                        var copy = vm.notebookSections
                                        copy[idx].template = tmpl.key
                                        vm.updateNotebookSections(copy)
                                    }
                                }
                            }
                            if idx < vm.notebookSections.count - 1 {
                                Divider().padding(.vertical, 4)
                            }
                        }
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: sizeClass == .regular ? 680 : .infinity)
            .frame(maxWidth: .infinity)
        }
    }
}
