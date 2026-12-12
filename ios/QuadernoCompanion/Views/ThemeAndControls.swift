import SwiftUI
import UIKit
import UniformTypeIdentifiers

enum AppPalette {
    static let background = Color(red: 0.98, green: 0.98, blue: 0.98)
    static let cardSurface = Color(red: 0.925, green: 0.918, blue: 0.941)
    static let selectedGreen = Color(red: 0.082, green: 0.502, blue: 0.239) // #15803D
    static let subtleHint = Color(red: 0.541, green: 0.561, blue: 0.600)    // #8A8F99
    static let syncBlue = Color(red: 0.114, green: 0.306, blue: 0.847)      // #1D4ED8
    static let softBlue = Color(red: 0.376, green: 0.647, blue: 0.980)      // #60A5FA
    static let tealSelect = Color(red: 0.106, green: 0.737, blue: 0.659)    // #1BBCA8
    static let darkBar = Color(red: 0.102, green: 0.110, blue: 0.118)       // #1A1C1E
    static let switchTeal = Color(red: 0.051, green: 0.580, blue: 0.533)    // #0D9488
}

enum FileFormatters {
    static func formatSize(_ bytes: Int64) -> String {
        if bytes < 1024 { return "\(bytes) B" }
        let kb = Double(bytes) / 1024.0
        if kb < 1024 { return String(format: "%.2f KB", kb) }
        let mb = kb / 1024.0
        if mb < 1024 { return String(format: "%.2f MB", mb) }
        return String(format: "%.2f GB", mb / 1024.0)
    }

    static func formatDate(_ iso: String) -> String {
        guard !iso.isEmpty else { return "" }
        let norm = iso.hasSuffix("Z") ? iso : "\(iso)Z"
        let parser = ISO8601DateFormatter()
        parser.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        let date = parser.date(from: norm) ?? {
            parser.formatOptions = [.withInternetDateTime]
            return parser.date(from: norm)
        }()
        guard let date else { return String(iso.prefix(10)) }
        let out = DateFormatter()
        out.dateFormat = "MMM d, yyyy"
        return out.string(from: date)
    }
}

struct AppCard<Content: View>: View {
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            content()
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(AppPalette.cardSurface)
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

struct GreenSelectableButton: View {
    let title: String
    var systemImage: String? = nil
    let selected: Bool
    var disabled: Bool = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let systemImage {
                    Image(systemName: systemImage)
                }
                Text(title)
                    .fontWeight(.semibold)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 11)
            .padding(.horizontal, 12)
            .background(selected ? AppPalette.selectedGreen : Color.white.opacity(0.65))
            .foregroundStyle(selected ? Color.white : Color.primary)
            .clipShape(Capsule())
            .overlay(
                Capsule().stroke(selected ? AppPalette.selectedGreen : Color.gray.opacity(0.55), lineWidth: 1.1)
            )
        }
        .disabled(disabled)
        .opacity(disabled ? 0.5 : 1.0)
    }
}

struct GreenSelectableChip: View {
    let label: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.subheadline.weight(.semibold))
                .padding(.vertical, 7)
                .padding(.horizontal, 12)
                .background(selected ? AppPalette.selectedGreen : Color.white.opacity(0.65))
                .foregroundStyle(selected ? Color.white : Color.primary)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .stroke(selected ? AppPalette.selectedGreen : Color.gray.opacity(0.55), lineWidth: 1)
                )
        }
    }
}

/// Native iOS Share Sheet wrapper for opening/sharing converted PDFs and screenshots.
struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

/// Native iOS Files / iCloud Drive document or folder picker (supports multi-select files or folders).
struct DocumentPickerSheet: UIViewControllerRepresentable {
    let contentTypes: [UTType]
    let allowsMultipleSelection: Bool
    let onPicked: ([URL]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onPicked: onPicked) }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let isFolderPicker = contentTypes.contains(.folder)
        let vc = UIDocumentPickerViewController(forOpeningContentTypes: contentTypes, asCopy: !isFolderPicker)
        vc.allowsMultipleSelection = allowsMultipleSelection
        vc.delegate = context.coordinator
        return vc
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {}

    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        let onPicked: ([URL]) -> Void
        init(onPicked: @escaping ([URL]) -> Void) { self.onPicked = onPicked }
        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onPicked(urls)
        }
    }
}

struct QuadernoFolderPickerSheet: View {
    let title: String
    let remoteEntries: [RemoteEntry]
    @State var selectedFolder: String
    let onConfirm: (String) -> Void
    @Environment(\.dismiss) private var dismiss

    private var folders: [String] {
        var list = ["Document"]
        list.append(contentsOf: remoteEntries.filter(\.isFolder).map(\.entryPath).sorted())
        return Array(NSOrderedSet(array: list)) as? [String] ?? list
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 14) {
                TextField(L10n.t("目標資料夾路徑"), text: $selectedFolder)
                    .textFieldStyle(.roundedBorder)
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 8)], alignment: .leading, spacing: 8) {
                        ForEach(folders, id: \.self) { folder in
                            GreenSelectableChip(
                                label: folder == "Document" ? L10n.t("根目錄") : String(folder.dropFirst("Document/".count)),
                                selected: selectedFolder == folder
                            ) {
                                selectedFolder = folder
                            }
                        }
                    }
                }
                Spacer()
            }
            .padding()
            .navigationTitle(L10n.t(title))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L10n.t("取消")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(L10n.t("確定")) {
                        onConfirm(selectedFolder.trimmingCharacters(in: .whitespacesAndNewlines))
                        dismiss()
                    }
                    .disabled(selectedFolder.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}
