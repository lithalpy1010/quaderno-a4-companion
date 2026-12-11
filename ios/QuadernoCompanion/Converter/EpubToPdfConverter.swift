import Foundation
import Compression
import UIKit

/// Pure-Swift EPUB -> A4 PDF converter (zero external dependencies):
/// - Unpacks EPUB ZIP entries natively using Apple's Compression (COMPRESSION_ZLIB)
/// - Preserves cover image (including SVG <image>), TOC (<dl><dt>/lists), inline illustrations,
///   and exact source filename (e.g. "13.67_(陈浩基).epub" -> "13.67_(陈浩基).pdf").
enum EpubToPdfConverter {
    private static let tokenRegex = try! NSRegularExpression(
        pattern: #"(?is)<(h[1-6]|p|blockquote|li|dt|dd)\b[^>]*>.*?</\1>|<img\b[^>]*>|<image\b[^>]*>"#
    )
    private static let scriptStyleRegex = try! NSRegularExpression(pattern: #"(?is)<(script|style)[^>]*>.*?</\1>"#)
    private static let brRegex = try! NSRegularExpression(pattern: #"(?i)<br\s*/?>"#)
    private static let tagRegex = try! NSRegularExpression(pattern: #"<[^>]+>"#)
    private static let imgSrcRegex = try! NSRegularExpression(pattern: #"(?i)(?:src|xlink:href|href)\s*=\s*["']([^"']+)["']"#)

    static func convert(
        epubData: Data,
        sourceFileName: String,
        fontSizePt: Double = 13.5,
        compressMode: PdfCompressionMode? = nil,
        onProgress: ((String) -> Void)? = nil
    ) throws -> ConvertedPdf {
        onProgress?("正在解壓縮 EPUB 電子書...")
        let entries = try MiniZipReader.extractAll(from: epubData)
        guard !entries.isEmpty else { throw NSError(domain: "Epub", code: 1, userInfo: [NSLocalizedDescriptionKey: "無效的 EPUB 檔案"]) }

        let baseStem = (sourceFileName as NSString).deletingPathExtension
        let safeStem = baseStem.isEmpty ? "ebook" : baseStem

        // 1. Locate OPF path from META-INF/container.xml
        let opfPath: String = {
            if let containerData = entries["META-INF/container.xml"],
               let xml = String(data: containerData, encoding: .utf8),
               let fullPath = firstRegexCapture(in: xml, pattern: #"full-path\s*=\s*["']([^"']+)["']"#) {
                return fullPath
            }
            return entries.keys.first { $0.lowercased().hasSuffix(".opf") } ?? ""
        }()

        let opfDir = (opfPath as NSString).deletingLastPathComponent
        let opfXml = entries[opfPath].flatMap { String(data: $0, encoding: .utf8) } ?? ""
        let rawTitle = firstRegexCapture(in: opfXml, pattern: #"<dc:title[^>]*>(.*?)</dc:title>"#)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let bookTitle = rawTitle.isEmpty ? safeStem : decodeHtmlEntities(rawTitle)

        // 2. Parse manifest id -> href and spine itemref order
        var manifest: [String: String] = [:]
        for tag in allRegexMatches(in: opfXml, pattern: #"<item\b[^>]+>"#) {
            if let id = firstRegexCapture(in: tag, pattern: #"\bid\s*=\s*["']([^"']+)["']"#),
               let href = firstRegexCapture(in: tag, pattern: #"\bhref\s*=\s*["']([^"']+)["']"#) {
                manifest[id] = resolveRelative(baseDir: opfDir, href: href)
            }
        }
        var spinePaths: [String] = []
        for tag in allRegexMatches(in: opfXml, pattern: #"<itemref\b[^>]+>"#) {
            if let idref = firstRegexCapture(in: tag, pattern: #"\bidref\s*=\s*["']([^"']+)["']"#),
               let path = manifest[idref] {
                spinePaths.append(path)
            }
        }
        if spinePaths.isEmpty {
            spinePaths = entries.keys.filter {
                let l = $0.lowercased()
                return l.hasSuffix(".xhtml") || l.hasSuffix(".html") || l.hasSuffix(".htm")
            }.sorted()
        }

        // 3. Build DocBlocks preserving cover images, TOC (<dl><dt>), headings, paragraphs, and inline images
        var blocks: [DocBlock] = []
        var imageCount = 0
        var hasCover = false

        func prepareImage(_ raw: UIImage) -> UIImage {
            if let mode = compressMode {
                return PdfCompressor.compressImage(raw, mode: mode)
            }
            return raw
        }

        let totalChapters = spinePaths.count
        for (idx, chapterPath) in spinePaths.enumerated() {
            onProgress?("正在解析 EPUB 章節（\(idx + 1)/\(totalChapters)）...")
            guard let rawData = lookupEntry(entries, path: chapterPath),
                  let html = String(data: rawData, encoding: .utf8) ?? String(data: rawData, encoding: .isoLatin1) else {
                continue
            }
            if idx > 0 { blocks.append(.pageBreak) }
            let chapterDir = (chapterPath as NSString).deletingLastPathComponent
            let bodyHtml = firstRegexCapture(in: html, pattern: #"(?is)<body[^>]*>(.*)</body>"#) ?? html
            let lowerPath = chapterPath.lowercased()
            let isCoverPage = idx == 0 && (lowerPath.contains("cover") || lowerPath.contains("titlepage") || bodyHtml.lowercased().contains("<svg"))

            // Extract embedded cover/inline images (<img src=...> and <image xlink:href=...>)
            let imgSources = allRegexCaptures(in: bodyHtml, pattern: #"(?i)(?:src|xlink:href|href)\s*=\s*["']([^"']+\.(?:jpe?g|png|webp|gif))["']"#)
            let strippedBodyText = stripHtmlTags(bodyHtml).trimmingCharacters(in: .whitespacesAndNewlines)

            if isCoverPage, let firstImg = imgSources.first,
               let imgData = lookupEntry(entries, path: resolveRelative(baseDir: chapterDir, href: firstImg)),
               let uiImg = UIImage(data: imgData) {
                blocks.append(.coverImage(prepareImage(uiImg)))
                hasCover = true
                if strippedBodyText.isEmpty { continue }
            }

            // Parse leaf HTML blocks in document order with pre-compiled non-backtracking regex
            let nsBody = bodyHtml as NSString
            let matches = tokenRegex.matches(in: bodyHtml, range: NSRange(location: 0, length: nsBody.length))
            var chapterAddedAnything = false

            for m in matches {
                let tok = nsBody.substring(with: m.range)
                let lowerPrefix = tok.prefix(16).lowercased()
                if lowerPrefix.hasPrefix("<img") || lowerPrefix.hasPrefix("<image") {
                    if imageCount < 60,
                       let src = firstCapture(in: tok, regex: imgSrcRegex),
                       let imgData = lookupEntry(entries, path: resolveRelative(baseDir: chapterDir, href: src)),
                       let uiImg = UIImage(data: imgData) {
                        let prepared = prepareImage(uiImg)
                        if !hasCover && idx == 0 && strippedBodyText.count < 30 {
                            blocks.append(.coverImage(prepared))
                            hasCover = true
                        } else {
                            blocks.append(.image(prepared))
                        }
                        imageCount += 1
                        chapterAddedAnything = true
                    }
                    continue
                }

                let text = stripHtmlTags(tok).trimmingCharacters(in: .whitespacesAndNewlines)
                guard !text.isEmpty else { continue }
                chapterAddedAnything = true

                if lowerPrefix.hasPrefix("<h1") {
                    blocks.append(.heading(level: 1, text: text))
                } else if lowerPrefix.hasPrefix("<h2") {
                    blocks.append(.heading(level: 2, text: text))
                } else if lowerPrefix.hasPrefix("<h3") || lowerPrefix.hasPrefix("<h4") {
                    blocks.append(.heading(level: 3, text: text))
                } else if lowerPrefix.hasPrefix("<dt") || lowerPrefix.hasPrefix("<dd") {
                    blocks.append(.tocItem(text))
                } else if lowerPrefix.hasPrefix("<blockquote") {
                    blocks.append(.quote(text))
                } else if lowerPrefix.hasPrefix("<li") {
                    blocks.append(.paragraph("• \(text)"))
                } else {
                    blocks.append(.paragraph(text))
                }
            }

            if !chapterAddedAnything && !strippedBodyText.isEmpty {
                for line in strippedBodyText.components(separatedBy: .newlines) {
                    let clean = line.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !clean.isEmpty { blocks.append(.paragraph(clean)) }
                }
            }
        }

        if blocks.isEmpty {
            blocks.append(.heading(level: 1, text: bookTitle))
            blocks.append(.paragraph("（未偵測到可解析的 EPUB 內文）"))
        }

        onProgress?("正在排版 A4 PDF（共 \(blocks.count) 個段落）...")
        let pdfData = A4PdfRenderer.render(title: bookTitle, blocks: blocks, bodyFontSizePt: CGFloat(fontSizePt))
        return ConvertedPdf(title: bookTitle, suggestedFileName: "\(safeStem).pdf", pdfData: pdfData)
    }

    // MARK: - Helpers

    private static func resolveRelative(baseDir: String, href: String) -> String {
        let cleanHref = (href.components(separatedBy: "#").first ?? href).removingPercentEncoding ?? href
        let combined = baseDir.isEmpty ? cleanHref : "\(baseDir)/\(cleanHref)"
        var stack: [String] = []
        for part in combined.split(separator: "/") {
            if part == "." { continue }
            if part == ".." { if !stack.isEmpty { stack.removeLast() } }
            else { stack.append(String(part)) }
        }
        return stack.joined(separator: "/")
    }

    private static func lookupEntry(_ entries: [String: Data], path: String) -> Data? {
        if let exact = entries[path] { return exact }
        let lower = path.lowercased()
        return entries.first(where: { $0.key.lowercased() == lower })?.value
    }

    private static func stripHtmlTags(_ html: String) -> String {
        let r0 = NSRange(location: 0, length: (html as NSString).length)
        let noScripts = scriptStyleRegex.stringByReplacingMatches(in: html, range: r0, withTemplate: "")
        let r1 = NSRange(location: 0, length: (noScripts as NSString).length)
        let withBreaks = brRegex.stringByReplacingMatches(in: noScripts, range: r1, withTemplate: "\n")
        let r2 = NSRange(location: 0, length: (withBreaks as NSString).length)
        let stripped = tagRegex.stringByReplacingMatches(in: withBreaks, range: r2, withTemplate: "")
        return decodeHtmlEntities(stripped)
    }

    private static func firstCapture(in text: String, regex: NSRegularExpression) -> String? {
        let ns = text as NSString
        guard let match = regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)),
              match.numberOfRanges > 1, match.range(at: 1).location != NSNotFound else { return nil }
        return ns.substring(with: match.range(at: 1))
    }

    private static func decodeHtmlEntities(_ s: String) -> String {
        s.replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&apos;", with: "'")
    }

    private static func firstRegexCapture(in text: String, pattern: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              match.numberOfRanges > 1,
              let r = Range(match.range(at: 1), in: text) else { return nil }
        return String(text[r])
    }

    private static func allRegexMatches(in text: String, pattern: String) -> [String] {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        return regex.matches(in: text, range: NSRange(text.startIndex..., in: text)).compactMap {
            Range($0.range, in: text).map { String(text[$0]) }
        }
    }

    private static func allRegexCaptures(in text: String, pattern: String) -> [String] {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        return regex.matches(in: text, range: NSRange(text.startIndex..., in: text)).compactMap { m in
            guard m.numberOfRanges > 1, let r = Range(m.range(at: 1), in: text) else { return nil }
            return String(text[r])
        }
    }
}

/// Zero-dependency ZIP archive reader using Apple's Compression framework (COMPRESSION_ZLIB).
private enum MiniZipReader {
    static func extractAll(from data: Data) throws -> [String: Data] {
        let bytes = [UInt8](data)
        let count = bytes.count
        guard count >= 22 else { return [:] }

        // Locate End of Central Directory (EOCD) signature 0x06054b50
        var eocdOffset = -1
        let minSearch = max(0, count - 65_557)
        for i in stride(from: count - 22, through: minSearch, by: -1) {
            if bytes[i] == 0x50 && bytes[i + 1] == 0x4B && bytes[i + 2] == 0x05 && bytes[i + 3] == 0x06 {
                eocdOffset = i
                break
            }
        }
        guard eocdOffset >= 0 else { return [:] }

        let totalEntries = Int(readUInt16(bytes, eocdOffset + 10))
        var cdOffset = Int(readUInt32(bytes, eocdOffset + 16))
        var out: [String: Data] = [:]

        for _ in 0..<totalEntries {
            guard cdOffset + 46 <= count,
                  bytes[cdOffset] == 0x50 && bytes[cdOffset + 1] == 0x4B && bytes[cdOffset + 2] == 0x01 && bytes[cdOffset + 3] == 0x02 else {
                break
            }
            let method = readUInt16(bytes, cdOffset + 10)
            let compSize = Int(readUInt32(bytes, cdOffset + 20))
            let uncompSize = Int(readUInt32(bytes, cdOffset + 24))
            let nameLen = Int(readUInt16(bytes, cdOffset + 28))
            let extraLen = Int(readUInt16(bytes, cdOffset + 30))
            let commentLen = Int(readUInt16(bytes, cdOffset + 32))
            let localOffset = Int(readUInt32(bytes, cdOffset + 42))

            let nameStart = cdOffset + 46
            guard nameStart + nameLen <= count else { break }
            let name = String(bytes: bytes[nameStart..<(nameStart + nameLen)], encoding: .utf8) ?? ""
            cdOffset = nameStart + nameLen + extraLen + commentLen

            if name.hasSuffix("/") || localOffset + 30 > count { continue }
            let localNameLen = Int(readUInt16(bytes, localOffset + 26))
            let localExtraLen = Int(readUInt16(bytes, localOffset + 28))
            let dataStart = localOffset + 30 + localNameLen + localExtraLen
            guard dataStart + compSize <= count else { continue }

            let slice = Data(bytes[dataStart..<(dataStart + compSize)])
            if method == 0 {
                out[name] = slice
            } else if method == 8, let inflated = inflateRawDeflate(slice, expectedSize: max(uncompSize, compSize * 4)) {
                out[name] = inflated
            }
        }
        return out
    }

    private static func inflateRawDeflate(_ compressed: Data, expectedSize: Int) -> Data? {
        let cap = max(expectedSize + 1024, 65_536)
        var dst = [UInt8](repeating: 0, count: cap)
        let decodedSize = compressed.withUnsafeBytes { srcPtr -> Int in
            guard let base = srcPtr.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return 0 }
            return compression_decode_buffer(&dst, cap, base, compressed.count, nil, COMPRESSION_ZLIB)
        }
        guard decodedSize > 0 else { return nil }
        return Data(bytes: dst, count: decodedSize)
    }

    private static func readUInt16(_ b: [UInt8], _ o: Int) -> UInt16 {
        UInt16(b[o]) | (UInt16(b[o + 1]) << 8)
    }

    private static func readUInt32(_ b: [UInt8], _ o: Int) -> UInt32 {
        UInt32(b[o]) | (UInt32(b[o + 1]) << 8) | (UInt32(b[o + 2]) << 16) | (UInt32(b[o + 3]) << 24)
    }
}
