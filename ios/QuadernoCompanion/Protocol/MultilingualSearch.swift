import Foundation

/// Multilingual filename search supporting Traditional Chinese, Simplified Chinese (auto cross-script),
/// English (case-insensitive), and Japanese (width/kana normalized).
enum MultilingualSearch {
    /// Uses Apple's built-in ICU transliteration (`Hant-Hans`, `Fullwidth-Halfwidth`, `Katakana-Hiragana`)
    /// so Traditional Chinese queries seamlessly match Simplified Chinese filenames and vice versa!
    static func normalize(_ input: String) -> String {
        let mutable = NSMutableString(string: input)
        CFStringTransform(mutable, nil, "Fullwidth-Halfwidth" as CFString, false)
        CFStringTransform(mutable, nil, "Traditional-Simplified" as CFString, false)
        CFStringTransform(mutable, nil, "Katakana-Hiragana" as CFString, false)
        return (mutable as String).lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func searchEntries(
        entries: [RemoteEntry],
        rawQuery: String,
        currentFolderOnly: Bool,
        currentFolder: String
    ) -> [RemoteEntry] {
        let q = normalize(rawQuery)
        guard !q.isEmpty else { return entries }
        let tokens = q.split(separator: " ").map(String.init).filter { !$0.isEmpty }
        let prefix = currentFolder.hasSuffix("/") ? currentFolder : "\(currentFolder)/"

        return entries.filter { entry in
            if currentFolderOnly {
                guard entry.entryPath.hasPrefix(prefix) else { return false }
            }
            let hay = normalize(entry.entryName + " " + entry.entryPath)
            return tokens.allSatisfy { hay.contains($0) }
        }
    }
}
