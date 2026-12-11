import Foundation
import PDFKit
import UIKit
import CoreImage

struct PdfCompressResult {
    let pdfData: Data
    let originalSize: Int
    let compressedSize: Int
    var wasReduced: Bool { compressedSize < originalSize }
}

/// Compresses generated PDFs into compact 150 DPI A4 Grayscale (default, e-ink optimized) or Color JPEG PDFs
/// using Apple's native PDFKit + CoreGraphics + CoreImage. Never returns a file larger than the original.
enum PdfCompressor {
    /// Compresses an individual embedded UIImage (cover or illustration) for EPUB -> PDF
    /// so text pages remain razor-sharp vectors and conversion finishes in ~2 seconds.
    static func compressImage(_ image: UIImage, mode: PdfCompressionMode) -> UIImage {
        let maxSide: CGFloat = 1200
        let origSize = image.size
        let scale = min(1.0, maxSide / max(1, max(origSize.width, origSize.height)))
        let targetSize = CGSize(width: max(1, (origSize.width * scale).rounded()),
                                height: max(1, (origSize.height * scale).rounded()))
        let fmt = UIGraphicsImageRendererFormat()
        fmt.scale = 1.0
        fmt.opaque = true
        let resized = UIGraphicsImageRenderer(size: targetSize, format: fmt).image { ctx in
            UIColor.white.setFill()
            ctx.fill(CGRect(origin: .zero, size: targetSize))
            image.draw(in: CGRect(origin: .zero, size: targetSize))
        }
        let processed: UIImage
        if mode == .grayscale, let ciInput = CIImage(image: resized) {
            let ciContext = CIContext(options: [.useSoftwareRenderer: false])
            let filter = CIFilter(name: "CIColorControls")
            filter?.setValue(ciInput, forKey: kCIInputImageKey)
            filter?.setValue(0.0, forKey: kCIInputSaturationKey)
            filter?.setValue(1.06, forKey: kCIInputContrastKey)
            if let out = filter?.outputImage, let cg = ciContext.createCGImage(out, from: out.extent) {
                processed = UIImage(cgImage: cg)
            } else {
                processed = resized
            }
        } else {
            processed = resized
        }
        let quality: CGFloat = mode == .grayscale ? 0.62 : 0.72
        if let jpeg = processed.jpegData(compressionQuality: quality), let re = UIImage(data: jpeg) {
            return re
        }
        return processed
    }

    static func compress(rawPdfData: Data, mode: PdfCompressionMode) -> PdfCompressResult {
        let origSize = rawPdfData.count
        guard origSize > 64 * 1024, let doc = PDFDocument(data: rawPdfData), doc.pageCount > 0, doc.pageCount <= 30 else {
            return PdfCompressResult(pdfData: rawPdfData, originalSize: origSize, compressedSize: origSize)
        }

        let targetDpi: CGFloat = 150.0
        let jpegQuality: CGFloat = mode == .grayscale ? 0.62 : 0.70
        let ciContext = CIContext(options: [.useSoftwareRenderer: false])
        let outDoc = PDFDocument()

        for i in 0..<doc.pageCount {
            autoreleasepool {
                guard let page = doc.page(at: i) else { return }
                let bounds = page.bounds(for: .mediaBox)
                let scale = targetDpi / 72.0
                let pixelW = min(1300, max(1, Int((bounds.width * scale).rounded())))
                let pixelH = min(1840, max(1, Int((bounds.height * scale).rounded())))

                let fmt = UIGraphicsImageRendererFormat()
                fmt.scale = 1.0
                fmt.opaque = true
                let img = UIGraphicsImageRenderer(size: CGSize(width: pixelW, height: pixelH), format: fmt).image { ctx in
                    let cg = ctx.cgContext
                    cg.setFillColor(UIColor.white.cgColor)
                    cg.fill(CGRect(x: 0, y: 0, width: pixelW, height: pixelH))
                    cg.translateBy(x: 0, y: CGFloat(pixelH))
                    cg.scaleBy(x: CGFloat(pixelW) / max(1, bounds.width), y: -CGFloat(pixelH) / max(1, bounds.height))
                    cg.translateBy(x: -bounds.minX, y: -bounds.minY)
                    page.draw(with: .mediaBox, to: cg)
                }

                let finalImg: UIImage
                if mode == .grayscale, let ciInput = CIImage(image: img) {
                    let filter = CIFilter(name: "CIColorControls")
                    filter?.setValue(ciInput, forKey: kCIInputImageKey)
                    filter?.setValue(0.0, forKey: kCIInputSaturationKey)
                    filter?.setValue(1.06, forKey: kCIInputContrastKey)
                    if let output = filter?.outputImage,
                       let cgOut = ciContext.createCGImage(output, from: output.extent) {
                        finalImg = UIImage(cgImage: cgOut)
                    } else {
                        finalImg = img
                    }
                } else {
                    finalImg = img
                }

                if let jpegData = finalImg.jpegData(compressionQuality: jpegQuality),
                   let reImg = UIImage(data: jpegData),
                   let pdfPage = makeA4PdfPage(from: reImg, pageBounds: bounds) {
                    outDoc.insert(pdfPage, at: outDoc.pageCount)
                } else {
                    outDoc.insert(page, at: outDoc.pageCount)
                }
            }
        }

        if let outData = outDoc.dataRepresentation(), outData.count < origSize {
            return PdfCompressResult(pdfData: outData, originalSize: origSize, compressedSize: outData.count)
        }
        return PdfCompressResult(pdfData: rawPdfData, originalSize: origSize, compressedSize: origSize)
    }

    private static func makeA4PdfPage(from image: UIImage, pageBounds: CGRect) -> PDFPage? {
        let renderer = UIGraphicsPDFRenderer(bounds: pageBounds)
        let data = renderer.pdfData { ctx in
            ctx.beginPage()
            image.draw(in: pageBounds)
        }
        return PDFDocument(data: data)?.page(at: 0)
    }
}
