import Foundation
import UIKit
import CoreText

enum DocBlock {
    case heading(level: Int, text: String, centered: Bool = false)
    case meta(String)
    case paragraph(String, centered: Bool = false)
    case quote(String)
    case tocItem(String)
    case image(UIImage)
    case coverImage(UIImage)
    case divider
    case pageBreak
}

/// Renders structured content blocks into an A4 (595x842 pt) e-ink optimized vector PDF
/// using UIGraphicsPDFRenderer and Apple's native PingFang TC / CJK typography.
enum A4PdfRenderer {
    static let pageWidth: CGFloat = 595
    static let pageHeight: CGFloat = 842
    private static let marginX: CGFloat = 48
    private static let marginTop: CGFloat = 46
    private static let marginBottom: CGFloat = 52
    private static var contentWidth: CGFloat { pageWidth - marginX * 2 }

    static func render(
        title: String,
        blocks: [DocBlock],
        bodyFontSizePt: CGFloat = 13.5
    ) -> Data {
        let bounds = CGRect(x: 0, y: 0, width: pageWidth, height: pageHeight)
        let renderer = UIGraphicsPDFRenderer(bounds: bounds)
        let maxContentY = pageHeight - marginBottom
        let shortTitle = title.count > 44 ? String(title.prefix(41)) + "..." : title

        return renderer.pdfData { ctx in
            var pageNum = 0
            var cursorY = marginTop
            var hasPage = false
            var suppressFooter = false

            func drawFooter() {
                guard hasPage && !suppressFooter else { return }
                let lineY = pageHeight - 36
                let cg = ctx.cgContext
                cg.saveGState()
                cg.setStrokeColor(UIColor(white: 0.47, alpha: 1).cgColor)
                cg.setLineWidth(0.8)
                cg.move(to: CGPoint(x: marginX, y: lineY))
                cg.addLine(to: CGPoint(x: pageWidth - marginX, y: lineY))
                cg.strokePath()
                cg.restoreGState()

                let attrs: [NSAttributedString.Key: Any] = [
                    .font: UIFont.systemFont(ofSize: 8.5),
                    .foregroundColor: UIColor(white: 0.35, alpha: 1)
                ]
                (shortTitle as NSString).draw(at: CGPoint(x: marginX, y: pageHeight - 29), withAttributes: attrs)
                let numStr = "\(pageNum)" as NSString
                let numW = numStr.size(withAttributes: attrs).width
                numStr.draw(at: CGPoint(x: pageWidth - marginX - numW, y: pageHeight - 29), withAttributes: attrs)
            }

            func startNewPage(noFooter: Bool = false) {
                if hasPage { drawFooter() }
                ctx.beginPage()
                pageNum += 1
                hasPage = true
                cursorY = marginTop
                suppressFooter = noFooter
            }

            func ensurePage() {
                if !hasPage { startNewPage() }
            }

            func drawText(
                _ text: String,
                font: UIFont,
                color: UIColor,
                xOffset: CGFloat = marginX,
                width: CGFloat = contentWidth,
                lineSpacing: CGFloat = 5.5,
                spaceAfter: CGFloat = 8.5,
                centered: Bool = false,
                leftBarColor: UIColor? = nil,
                drawBottomRule: Bool = false
            ) {
                let clean = text.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !clean.isEmpty else { return }
                ensurePage()

                let para = NSMutableParagraphStyle()
                para.lineSpacing = lineSpacing
                para.alignment = centered ? .center : .left
                para.lineBreakMode = .byWordWrapping

                let attr = NSAttributedString(string: clean, attributes: [
                    .font: font,
                    .foregroundColor: color,
                    .paragraphStyle: para
                ])

                // Paginate long paragraphs cleanly line-by-line via CoreText framesetter
                let framesetter = CTFramesetterCreateWithAttributedString(attr)
                var charIndex = 0
                let totalLen = attr.length

                while charIndex < totalLen {
                    var availH = maxContentY - cursorY
                    if availH < font.lineHeight * 1.4 {
                        startNewPage()
                        availH = maxContentY - cursorY
                    }
                    let fitRange = CTFramesetterSuggestFrameSizeWithConstraints(
                        framesetter,
                        CFRange(location: charIndex, length: totalLen - charIndex),
                        nil,
                        CGSize(width: width, height: availH),
                        nil
                    )
                    // Determine exact fitted character range using CTFrame
                    let frameRect = CGRect(x: xOffset, y: cursorY, width: width, height: min(availH, fitRange.height + 4))
                    let path = CGPath(rect: CGRect(x: 0, y: 0, width: frameRect.width, height: frameRect.height), transform: nil)
                    let frame = CTFramesetterCreateFrame(framesetter, CFRange(location: charIndex, length: 0), path, nil)
                    let visibleRange = CTFrameGetVisibleStringRange(frame)
                    if visibleRange.length <= 0 {
                        if cursorY <= marginTop + 1 { break }
                        startNewPage()
                        continue
                    }

                    let cg = ctx.cgContext
                    cg.saveGState()
                    // CoreText coordinates are bottom-up; reset textMatrix (UIKit leaves d = -1) before CTFrameDraw
                    cg.translateBy(x: frameRect.origin.x, y: frameRect.origin.y + frameRect.height)
                    cg.scaleBy(x: 1, y: -1)
                    cg.textMatrix = .identity
                    CTFrameDraw(frame, cg)
                    cg.restoreGState()

                    if let barColor = leftBarColor {
                        cg.saveGState()
                        cg.setStrokeColor(barColor.cgColor)
                        cg.setLineWidth(3.0)
                        cg.move(to: CGPoint(x: xOffset - 10, y: frameRect.minY + 2))
                        cg.addLine(to: CGPoint(x: xOffset - 10, y: frameRect.maxY - 2))
                        cg.strokePath()
                        cg.restoreGState()
                    }

                    cursorY += frameRect.height
                    charIndex += visibleRange.length
                    if charIndex < totalLen {
                        startNewPage()
                    }
                }

                if drawBottomRule {
                    let cg = ctx.cgContext
                    cg.saveGState()
                    cg.setStrokeColor(UIColor(white: 0.55, alpha: 1).cgColor)
                    cg.setLineWidth(0.7)
                    cg.move(to: CGPoint(x: marginX, y: cursorY + 3))
                    cg.addLine(to: CGPoint(x: pageWidth - marginX, y: cursorY + 3))
                    cg.strokePath()
                    cg.restoreGState()
                    cursorY += 6
                }
                cursorY += spaceAfter
            }

            let bodyFont = UIFont.systemFont(ofSize: bodyFontSizePt)
            let quoteFont = UIFont.systemFont(ofSize: bodyFontSizePt * 0.94)
            let tocFont = UIFont.systemFont(ofSize: min(28, max(11, bodyFontSizePt * 1.05)))
            let metaFont = UIFont.systemFont(ofSize: min(16, max(9.5, bodyFontSizePt * 0.78)))
            let h1Font = UIFont.boldSystemFont(ofSize: min(42, bodyFontSizePt * 1.50))
            let h2Font = UIFont.boldSystemFont(ofSize: min(36, bodyFontSizePt * 1.25))
            let h3Font = UIFont.boldSystemFont(ofSize: min(32, bodyFontSizePt * 1.12))

            for block in blocks {
                autoreleasepool {
                    switch block {
                    case .pageBreak:
                        if hasPage && cursorY > marginTop + 4 { startNewPage() }
                    case .divider:
                        ensurePage()
                        if cursorY + 14 > maxContentY { startNewPage() }
                        let cg = ctx.cgContext
                        cg.saveGState()
                        cg.setStrokeColor(UIColor(white: 0.65, alpha: 1).cgColor)
                        cg.setLineWidth(0.8)
                        cg.move(to: CGPoint(x: marginX, y: cursorY + 6))
                        cg.addLine(to: CGPoint(x: pageWidth - marginX, y: cursorY + 6))
                        cg.strokePath()
                        cg.restoreGState()
                        cursorY += 14
                    case .coverImage(let img):
                        startNewPage(noFooter: true)
                        let maxW = pageWidth - 48
                        let maxH = pageHeight - 56
                        let scale = min(maxW / max(1, img.size.width), maxH / max(1, img.size.height))
                        let drawW = img.size.width * scale
                        let drawH = img.size.height * scale
                        let rect = CGRect(x: (pageWidth - drawW) / 2, y: (pageHeight - drawH) / 2, width: drawW, height: drawH)
                        img.draw(in: rect)
                        cursorY = maxContentY
                    case .heading(let level, let text, let centered):
                        let f = level == 1 ? h1Font : (level == 2 ? h2Font : h3Font)
                        if hasPage && cursorY + f.lineHeight * 2.5 > maxContentY && cursorY > marginTop + 2 {
                            startNewPage()
                        } else if hasPage && cursorY > marginTop + 2 {
                            cursorY += (level == 1 ? 6 : 8)
                        }
                        drawText(text, font: f, color: .black, lineSpacing: 4, spaceAfter: level == 1 ? 10 : 7, centered: centered, drawBottomRule: level == 1)
                    case .meta(let text):
                        drawText(text, font: metaFont, color: UIColor(white: 0.35, alpha: 1), lineSpacing: 3.5, spaceAfter: 12, drawBottomRule: true)
                    case .tocItem(let text):
                        drawText(text, font: tocFont, color: UIColor(red: 0.12, green: 0.16, blue: 0.22, alpha: 1), xOffset: marginX + 16, width: contentWidth - 22, lineSpacing: 4.5, spaceAfter: 9, leftBarColor: UIColor(white: 0.35, alpha: 1))
                    case .paragraph(let text, let centered):
                        drawText(text, font: bodyFont, color: UIColor(white: 0.07, alpha: 1), lineSpacing: bodyFontSizePt * 0.45, spaceAfter: 8.5, centered: centered)
                    case .quote(let text):
                        drawText(text, font: quoteFont, color: UIColor(white: 0.18, alpha: 1), xOffset: marginX + 14, width: contentWidth - 18, lineSpacing: bodyFontSizePt * 0.42, spaceAfter: 10, leftBarColor: UIColor(white: 0.28, alpha: 1))
                    case .image(let img):
                        ensurePage()
                        let maxW = contentWidth
                        let maxH = (maxContentY - marginTop) * 0.78
                        let scale = min(1.5, min(maxW / max(1, img.size.width), maxH / max(1, img.size.height)))
                        let drawW = img.size.width * scale
                        let drawH = img.size.height * scale
                        if cursorY + drawH > maxContentY && cursorY > marginTop + 2 { startNewPage() }
                        let rect = CGRect(x: marginX + (contentWidth - drawW) / 2, y: cursorY, width: drawW, height: drawH)
                        img.draw(in: rect)
                        cursorY += drawH + 10
                    }
                }
            }

            if !hasPage { startNewPage() }
            drawFooter()
        }
    }
}
