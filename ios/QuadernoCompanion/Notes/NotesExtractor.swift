import Foundation
import PDFKit
import UIKit

struct NotesExtractionResult {
    let sourceName: String
    let annotatedPages: Int
    let highlightCount: Int
    let inkCount: Int
    let markdownContent: String
    let assets: [(fileName: String, pngData: Data)]
}

/// Extracts Quaderno handwritten Ink strokes, Highlighter marks, and Text annotations from a PDF
/// using Apple's native PDFKit, outputting structured Markdown + crisp page PNG snapshots.
enum NotesExtractor {
    static func extract(from pdfURL: URL, sourceName: String) -> NotesExtractionResult? {
        guard let doc = PDFDocument(url: pdfURL) else { return nil }
        return extract(from: doc, sourceName: sourceName)
    }

    static func extract(from pdfData: Data, sourceName: String) -> NotesExtractionResult? {
        guard let doc = PDFDocument(data: pdfData) else { return nil }
        return extract(from: doc, sourceName: sourceName)
    }

    private static func extract(from doc: PDFDocument, sourceName: String) -> NotesExtractionResult? {
        let stem = (sourceName as NSString).deletingPathExtension
        let safeStem = stem.replacingOccurrences(of: "/", with: "_")
        var annotatedPages = 0
        var highlightCount = 0
        var inkCount = 0
        var assets: [(String, Data)] = []

        var md = "# \(stem) — Quaderno 手寫筆記擷取\n\n"
        let df = DateFormatter()
        df.dateFormat = "yyyy-MM-dd HH:mm"
        md += "> 來源檔案：`\(sourceName)`  \n> 擷取時間：\(df.string(from: Date()))\n\n---\n\n"

        for pIdx in 0..<doc.pageCount {
            guard let page = doc.page(at: pIdx) else { continue }
            let annots = page.annotations.filter { annot in
                let t = annot.type ?? ""
                return t == "Ink" || t == "Highlight" || t == "Underline" || t == "Text" || t == "FreeText"
            }
            guard !annots.isEmpty else { continue }
            annotatedPages += 1

            let pageNum = pIdx + 1
            var pageHighlights: [String] = []
            var pageInks = 0

            for a in annots {
                let t = a.type ?? ""
                if t == "Highlight" || t == "Underline" {
                    highlightCount += 1
                    if let sel = page.selection(for: a.bounds), let txt = sel.string?.trimmingCharacters(in: .whitespacesAndNewlines), !txt.isEmpty {
                        pageHighlights.append(txt)
                    } else if let contents = a.contents?.trimmingCharacters(in: .whitespacesAndNewlines), !contents.isEmpty {
                        pageHighlights.append(contents)
                    }
                } else if t == "Ink" {
                    inkCount += 1
                    pageInks += 1
                } else if let contents = a.contents?.trimmingCharacters(in: .whitespacesAndNewlines), !contents.isEmpty {
                    pageHighlights.append(contents)
                }
            }

            md += "## 第 \(pageNum) 頁\n\n"
            for h in pageHighlights {
                md += "- > \(h)\n"
            }
            if pageInks > 0 {
                md += "- 偵測到手寫筆跡：\(pageInks) 筆\n"
            }

            let thumb = page.thumbnail(of: CGSize(width: 1190, height: 1684), for: .mediaBox)
            if let png = thumb.pngData() {
                let assetName = String(format: "%@_p%03d.png", safeStem, pageNum)
                assets.append((assetName, png))
                md += "\n![第 \(pageNum) 頁筆記截圖](assets/\(assetName))\n\n"
            }
        }

        guard annotatedPages > 0 else { return nil }
        return NotesExtractionResult(
            sourceName: sourceName,
            annotatedPages: annotatedPages,
            highlightCount: highlightCount,
            inkCount: inkCount,
            markdownContent: md,
            assets: assets
        )
    }

    @discardableResult
    static func saveResult(_ res: NotesExtractionResult, into folderURL: URL) throws -> String {
        let accessed = folderURL.startAccessingSecurityScopedResource()
        defer { if accessed { folderURL.stopAccessingSecurityScopedResource() } }

        let fm = FileManager.default
        let assetsDir = folderURL.appendingPathComponent("assets", isDirectory: true)
        try fm.createDirectory(at: assetsDir, withIntermediateDirectories: true)

        for (fileName, data) in res.assets {
            let dest = assetsDir.appendingPathComponent(fileName)
            try data.write(to: dest, options: .atomic)
        }

        let stem = (res.sourceName as NSString).deletingPathExtension
        let mdName = "\(stem)_notes.md"
        let mdURL = folderURL.appendingPathComponent(mdName)
        try Data(res.markdownContent.utf8).write(to: mdURL, options: .atomic)
        return mdName
    }
}
