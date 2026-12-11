import Foundation
import PDFKit
import UIKit

struct GeneratedNotebook {
    let fileName: String
    let pageCount: Int
    let linkCount: Int
    let pdfData: Data
}

/// Generates an annual A4 (595x842 pt) Hyperlinked Digital Notebook PDF using CoreGraphics + PDFKit:
/// - Cover / Annual Index page with clickable links to all 12 Months & custom sections
/// - 12 Monthly Calendar pages + 52 Weekly Planner pages
/// - Custom Section pages with Cornell / 5mm Grid / Ruled / Dot / Meeting templates
/// - Right-edge clickable navigation tabs on every page!
enum HyperlinkedNotebookGenerator {
    private static let pageW: CGFloat = 595
    private static let pageH: CGFloat = 842
    private static let tabW: CGFloat = 30

    static func generate(year: Int, title: String, sections: [NotebookSectionConfig]) -> GeneratedNotebook {
        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "QUADERNO A4 數位筆記本" : title
        let safeSections = sections.isEmpty ? SettingsStore.defaultSections() : sections

        // Page index map (0-based):
        // 0: Cover & Year Index
        // 1..12: 12 Monthly Calendars
        // 13..64: 52 Weekly Planners
        // 65..: Custom Sections
        let monthStart = 1
        let weekStart = 13
        var sectionStarts: [Int] = []
        var cursor = weekStart + 52
        for sec in safeSections {
            sectionStarts.append(cursor)
            cursor += max(1, min(30, sec.pages))
        }
        let totalPages = cursor

        // Collect hyperlink specifications (sourcePageIndex, boundsInUIKitTopDown, destPageIndex)
        var pendingLinks: [(srcPage: Int, rectTopDown: CGRect, destPage: Int)] = []

        let renderer = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: pageW, height: pageH))
        let rawData = renderer.pdfData { ctx in
            let drawRightTabs: (Int) -> Void = { srcPage in
                let tabCount = min(8, safeSections.count + 2)
                let startY: CGFloat = 56
                let tabH: CGFloat = (pageH - 110) / CGFloat(max(1, tabCount))
                let cg = ctx.cgContext

                var tabItems: [(String, Int)] = [("目錄", 0), ("月曆", monthStart)]
                for (i, sec) in safeSections.prefix(6).enumerated() {
                    tabItems.append((String(sec.name.prefix(3)), sectionStarts[i]))
                }
                for (idx, item) in tabItems.enumerated() {
                    let r = CGRect(x: pageW - tabW, y: startY + CGFloat(idx) * tabH, width: tabW - 3, height: tabH - 4)
                    cg.saveGState()
                    cg.setFillColor(UIColor(white: 0.93, alpha: 1).cgColor)
                    cg.setStrokeColor(UIColor(white: 0.65, alpha: 1).cgColor)
                    cg.setLineWidth(0.7)
                    let path = UIBezierPath(roundedRect: r, cornerRadius: 4)
                    cg.addPath(path.cgPath)
                    cg.drawPath(using: .fillStroke)
                    cg.restoreGState()

                    let attrs: [NSAttributedString.Key: Any] = [
                        .font: UIFont.boldSystemFont(ofSize: 7.5),
                        .foregroundColor: UIColor(white: 0.15, alpha: 1)
                    ]
                    let str = item.0 as NSString
                    let sz = str.size(withAttributes: attrs)
                    str.draw(at: CGPoint(x: r.midX - sz.width / 2, y: r.midY - sz.height / 2), withAttributes: attrs)
                    pendingLinks.append((srcPage, r, item.1))
                }
            }

            // 1. Cover & Annual Index Page (Page 0)
            ctx.beginPage()
            let titleAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.boldSystemFont(ofSize: 28), .foregroundColor: UIColor.black]
            let subAttrs: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: 16), .foregroundColor: UIColor(white: 0.35, alpha: 1)]
            ("\(year) \(cleanTitle)" as NSString).draw(at: CGPoint(x: 42, y: 48), withAttributes: titleAttrs)
            ("年度超連結數位筆記本 · 點擊任一月份或章節立即跳頁" as NSString).draw(at: CGPoint(x: 42, y: 88), withAttributes: subAttrs)

            // 12 Month Grid (3 cols x 4 rows)
            let gridTop: CGFloat = 132
            let cellW: CGFloat = 156
            let cellH: CGFloat = 58
            for m in 1...12 {
                let col = (m - 1) % 3
                let row = (m - 1) / 3
                let rect = CGRect(x: 42 + CGFloat(col) * (cellW + 14), y: gridTop + CGFloat(row) * (cellH + 12), width: cellW, height: cellH)
                let cg = ctx.cgContext
                cg.saveGState()
                cg.setStrokeColor(UIColor(white: 0.3, alpha: 1).cgColor)
                cg.setLineWidth(1.0)
                cg.stroke(rect)
                cg.restoreGState()
                ("\(year) 年 \(m) 月" as NSString).draw(at: CGPoint(x: rect.minX + 16, y: rect.minY + 18), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 16), .foregroundColor: UIColor.black])
                pendingLinks.append((0, rect, monthStart + m - 1))
            }

            // Section Index Buttons
            let secTop: CGFloat = 438
            ("自訂筆記章節" as NSString).draw(at: CGPoint(x: 42, y: secTop), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 18), .foregroundColor: UIColor.black])
            for (i, sec) in safeSections.enumerated() {
                let col = i % 2
                let row = i / 2
                let rect = CGRect(x: 42 + CGFloat(col) * 252, y: secTop + 34 + CGFloat(row) * 54, width: 238, height: 42)
                let cg = ctx.cgContext
                cg.saveGState()
                cg.setFillColor(UIColor(white: 0.95, alpha: 1).cgColor)
                cg.setStrokeColor(UIColor(white: 0.35, alpha: 1).cgColor)
                cg.fill(rect)
                cg.stroke(rect)
                cg.restoreGState()
                ("\(sec.name)（\(sec.pages) 頁 · \(templateDisplayName(sec.template))）" as NSString).draw(
                    at: CGPoint(x: rect.minX + 12, y: rect.minY + 12),
                    withAttributes: [.font: UIFont.boldSystemFont(ofSize: 13), .foregroundColor: UIColor.black]
                )
                pendingLinks.append((0, rect, sectionStarts[i]))
            }
            drawRightTabs(0)

            // 2. 12 Monthly Calendar Pages
            let cal = Calendar(identifier: .gregorian)
            let dayHeaders = ["日", "一", "二", "三", "四", "五", "六"]
            for m in 1...12 {
                let pIdx = monthStart + m - 1
                ctx.beginPage()
                ("\(year) 年 \(m) 月 月計畫" as NSString).draw(at: CGPoint(x: 36, y: 34), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 22), .foregroundColor: UIColor.black])
                let left: CGFloat = 36
                let top: CGFloat = 82
                let w = pageW - tabW - 48
                let colW = w / 7.0
                let rowH: CGFloat = 114
                for d in 0..<7 {
                    (dayHeaders[d] as NSString).draw(at: CGPoint(x: left + CGFloat(d) * colW + 6, y: top - 20), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 11), .foregroundColor: UIColor(white: 0.3, alpha: 1)])
                }
                let comps = DateComponents(year: year, month: m, day: 1)
                let firstDate = cal.date(from: comps) ?? Date()
                let startWeekday = cal.component(.weekday, from: firstDate) - 1
                let daysInMonth = cal.range(of: .day, in: .month, for: firstDate)?.count ?? 30
                let cg = ctx.cgContext
                for row in 0..<6 {
                    for col in 0..<7 {
                        let cellRect = CGRect(x: left + CGFloat(col) * colW, y: top + CGFloat(row) * rowH, width: colW, height: rowH)
                        cg.setStrokeColor(UIColor(white: 0.72, alpha: 1).cgColor)
                        cg.setLineWidth(0.6)
                        cg.stroke(cellRect)
                        let dayNum = row * 7 + col - startWeekday + 1
                        if dayNum >= 1 && dayNum <= daysInMonth {
                            ("\(dayNum)" as NSString).draw(at: CGPoint(x: cellRect.minX + 5, y: cellRect.minY + 4), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 11), .foregroundColor: UIColor.black])
                            if col == 0 || dayNum == 1 {
                                let weekOfYear = min(52, max(1, cal.component(.weekOfYear, from: cal.date(from: DateComponents(year: year, month: m, day: dayNum)) ?? firstDate)))
                                pendingLinks.append((pIdx, CGRect(x: cellRect.minX, y: cellRect.minY, width: colW, height: 22), weekStart + weekOfYear - 1))
                            }
                        }
                    }
                }
                drawRightTabs(pIdx)
            }

            // 3. 52 Weekly Planner Pages
            for wIdx in 0..<52 {
                let pIdx = weekStart + wIdx
                ctx.beginPage()
                ("\(year) 第 \(wIdx + 1) 週 週計畫" as NSString).draw(at: CGPoint(x: 36, y: 32), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 20), .foregroundColor: UIColor.black])
                let left: CGFloat = 36
                let w = pageW - tabW - 48
                let rowH: CGFloat = 104
                let labels = ["Mon 週一", "Tue 週二", "Wed 週三", "Thu 週四", "Fri 週五", "Sat 週六", "Sun 週日"]
                let cg = ctx.cgContext
                for d in 0..<7 {
                    let r = CGRect(x: left, y: 74 + CGFloat(d) * rowH, width: w, height: rowH - 6)
                    cg.setStrokeColor(UIColor(white: 0.65, alpha: 1).cgColor)
                    cg.setLineWidth(0.7)
                    cg.stroke(r)
                    (labels[d] as NSString).draw(at: CGPoint(x: r.minX + 8, y: r.minY + 6), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 11), .foregroundColor: UIColor(white: 0.2, alpha: 1)])
                }
                drawRightTabs(pIdx)
            }

            // 4. Custom Section Pages
            for (sIdx, sec) in safeSections.enumerated() {
                let pages = max(1, min(30, sec.pages))
                for p in 0..<pages {
                    let pIdx = sectionStarts[sIdx] + p
                    ctx.beginPage()
                    ("\(sec.name)  ·  P.\(p + 1)/\(pages)" as NSString).draw(at: CGPoint(x: 36, y: 30), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 16), .foregroundColor: UIColor.black])
                    drawTemplatePattern(sec.template, in: ctx.cgContext, rect: CGRect(x: 36, y: 62, width: pageW - tabW - 48, height: pageH - 96))
                    drawRightTabs(pIdx)
                }
            }
        }

        // Attach real clickable PDFKit PDFAnnotation(.link) links onto the generated PDFDocument
        var addedLinks = 0
        if let doc = PDFDocument(data: rawData) {
            for link in pendingLinks {
                guard let src = doc.page(at: link.srcPage),
                      let dst = doc.page(at: link.destPage) else { continue }
                // Convert UIKit top-down rect to PDF bottom-up rect
                let pdfRect = CGRect(
                    x: link.rectTopDown.minX,
                    y: pageH - link.rectTopDown.maxY,
                    width: link.rectTopDown.width,
                    height: link.rectTopDown.height
                )
                let annot = PDFAnnotation(bounds: pdfRect, forType: .link, withProperties: nil)
                annot.destination = PDFDestination(page: dst, at: CGPoint(x: 0, y: pageH))
                src.addAnnotation(annot)
                addedLinks += 1
            }
            if let finalData = doc.dataRepresentation() {
                return GeneratedNotebook(
                    fileName: "Quaderno_\(year)_\(sanitize(cleanTitle)).pdf",
                    pageCount: totalPages,
                    linkCount: addedLinks,
                    pdfData: finalData
                )
            }
        }

        return GeneratedNotebook(
            fileName: "Quaderno_\(year)_\(sanitize(cleanTitle)).pdf",
            pageCount: totalPages,
            linkCount: 0,
            pdfData: rawData
        )
    }

    private static func drawTemplatePattern(_ template: String, in cg: CGContext, rect: CGRect) {
        cg.saveGState()
        cg.setStrokeColor(UIColor(white: 0.78, alpha: 1).cgColor)
        cg.setLineWidth(0.5)
        switch template {
        case "grid":
            let step: CGFloat = 14.17 // 5mm
            var x = rect.minX
            while x <= rect.maxX { cg.move(to: CGPoint(x: x, y: rect.minY)); cg.addLine(to: CGPoint(x: x, y: rect.maxY)); x += step }
            var y = rect.minY
            while y <= rect.maxY { cg.move(to: CGPoint(x: rect.minX, y: y)); cg.addLine(to: CGPoint(x: rect.maxX, y: y)); y += step }
            cg.strokePath()
        case "dot":
            cg.setFillColor(UIColor(white: 0.65, alpha: 1).cgColor)
            let step: CGFloat = 14.17
            var y = rect.minY + step
            while y < rect.maxY {
                var x = rect.minX + step
                while x < rect.maxX {
                    cg.fillEllipse(in: CGRect(x: x - 0.7, y: y - 0.7, width: 1.4, height: 1.4))
                    x += step
                }
                y += step
            }
        case "cornell":
            let cueX = rect.minX + rect.width * 0.28
            let sumY = rect.maxY - 120
            var y = rect.minY + 24
            while y < sumY { cg.move(to: CGPoint(x: rect.minX, y: y)); cg.addLine(to: CGPoint(x: rect.maxX, y: y)); y += 22 }
            cg.strokePath()
            cg.setStrokeColor(UIColor(white: 0.35, alpha: 1).cgColor)
            cg.setLineWidth(1.0)
            cg.stroke(rect)
            cg.move(to: CGPoint(x: cueX, y: rect.minY)); cg.addLine(to: CGPoint(x: cueX, y: sumY))
            cg.move(to: CGPoint(x: rect.minX, y: sumY)); cg.addLine(to: CGPoint(x: rect.maxX, y: sumY))
            cg.strokePath()
        case "meeting":
            cg.setStrokeColor(UIColor(white: 0.4, alpha: 1).cgColor)
            cg.stroke(CGRect(x: rect.minX, y: rect.minY, width: rect.width, height: 68))
            ("日期 / 主題 / 與會人員：" as NSString).draw(at: CGPoint(x: rect.minX + 8, y: rect.minY + 8), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 11), .foregroundColor: UIColor(white: 0.3, alpha: 1)])
            cg.setStrokeColor(UIColor(white: 0.78, alpha: 1).cgColor)
            var y = rect.minY + 92
            while y < rect.maxY - 110 { cg.move(to: CGPoint(x: rect.minX, y: y)); cg.addLine(to: CGPoint(x: rect.maxX, y: y)); y += 22 }
            cg.strokePath()
            cg.setStrokeColor(UIColor(white: 0.4, alpha: 1).cgColor)
            cg.stroke(CGRect(x: rect.minX, y: rect.maxY - 102, width: rect.width, height: 102))
            ("行動項目（Action Items）：" as NSString).draw(at: CGPoint(x: rect.minX + 8, y: rect.maxY - 94), withAttributes: [.font: UIFont.boldSystemFont(ofSize: 11), .foregroundColor: UIColor(white: 0.3, alpha: 1)])
        default: // ruled
            var y = rect.minY + 22
            while y <= rect.maxY { cg.move(to: CGPoint(x: rect.minX, y: y)); cg.addLine(to: CGPoint(x: rect.maxX, y: y)); y += 22 }
            cg.strokePath()
        }
        cg.restoreGState()
    }

    private static func templateDisplayName(_ key: String) -> String {
        switch key {
        case "cornell": return "康乃爾"
        case "grid": return "5mm方格"
        case "dot": return "點陣"
        case "meeting": return "會議紀錄"
        default: return "橫線"
        }
    }

    private static func sanitize(_ s: String) -> String {
        let invalid = CharacterSet(charactersIn: "\\/:*?\"<>| ")
        return s.components(separatedBy: invalid).joined(separator: "_")
    }
}
