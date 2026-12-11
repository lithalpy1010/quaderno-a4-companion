import Foundation
import WebKit
import PDFKit
import UIKit

struct UrlNotFoundError: LocalizedError {
    let message: String
    var errorDescription: String? { message }
}

/// Verifies URL existence (syntax, DNS, HTTP 404/5xx) and renders the real visual webpage
/// into a multi-page A4 (595x842 pt) vector PDF via native WKWebView.createPDF (zero ANR!).
@MainActor
final class WebToPdfConverter: NSObject, WKNavigationDelegate {
    private static let blockedAdHosts = [
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "googletagmanager.com", "google-analytics.com", "adservice.google.",
        "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "popin.cc",
        "adnxs.com", "rubiconproject.com", "pubmatic.com", "openx.net", "adsrvr.org",
        "onead.com.tw", "dable.io", "innity.com", "avividai.com", "bridgewell.com",
        "scupio.com", "tenmax.io", "clarity.ms", "hotjar.com", "scorecardresearch.com",
        "amazon-adsystem.com", "connect.facebook.net", "analytics.tiktok.com"
    ]

    private var loadContinuation: CheckedContinuation<Bool, Never>?
    private var fatalHttpError: String?

    static func validateAndNormalizeUrl(_ raw: String) throws -> URL {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed.rangeOfCharacter(from: .whitespacesAndNewlines) == nil else {
            throw UrlNotFoundError(message: "網址格式無效或不存在，已取消轉檔")
        }
        let withScheme: String
        if trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://") {
            withScheme = trimmed
        } else {
            withScheme = "https://\(trimmed)"
        }
        guard let url = URL(string: withScheme),
              let scheme = url.scheme?.lowercased(), (scheme == "http" || scheme == "https"),
              let host = url.host, !host.isEmpty else {
            throw UrlNotFoundError(message: "網址格式無效或不存在，已取消轉檔")
        }
        let isIp = host.range(of: #"^\d{1,3}(\.\d{1,3}){3}$"#, options: .regularExpression) != nil || host.contains(":")
        let parts = host.split(separator: ".")
        let validDomain = parts.count >= 2 && (parts.last?.count ?? 0) >= 2 && !host.hasPrefix(".") && !host.hasSuffix(".")
        guard isIp || validDomain else {
            throw UrlNotFoundError(message: "網址「\(host)」不存在，已取消轉檔")
        }
        return url
    }

    /// Pre-verifies DNS & HTTP reachability before invoking WKWebView so non-existent URLs abort cleanly.
    private static func verifyUrlExists(_ url: URL) async throws {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = 8
        cfg.timeoutIntervalForResource = 8
        let sess = URLSession(configuration: cfg)
        defer { sess.invalidateAndCancel() }

        func probe(method: String) async throws -> Int {
            var req = URLRequest(url: url)
            req.httpMethod = method
            req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1", forHTTPHeaderField: "User-Agent")
            if method == "GET" { req.setValue("bytes=0-1023", forHTTPHeaderField: "Range") }
            let (_, resp) = try await sess.data(for: req)
            return (resp as? HTTPURLResponse)?.statusCode ?? 200
        }

        let code: Int
        do {
            let headCode = try await probe(method: "HEAD")
            if headCode == 405 || headCode == 501 || headCode == 400 {
                code = try await probe(method: "GET")
            } else {
                code = headCode
            }
        } catch let urlErr as URLError {
            switch urlErr.code {
            case .cannotFindHost, .dnsLookupFailed:
                throw UrlNotFoundError(message: "找不到此網址（網域 \(url.host ?? "") 不存在），已取消轉檔")
            case .cannotConnectToHost, .networkConnectionLost, .notConnectedToInternet:
                throw UrlNotFoundError(message: "無法連線至此網址，請確認網址是否存在")
            case .timedOut:
                throw UrlNotFoundError(message: "連線逾時，此網址目前無法開啟，已取消轉檔")
            default:
                return // Allow WKWebView to verify directly
            }
        } catch {
            return
        }

        if code == 404 || code == 410 || code == 451 {
            throw UrlNotFoundError(message: "此網址頁面不存在（HTTP \(code)），已取消轉檔")
        }
        if code >= 500 {
            throw UrlNotFoundError(message: "目標網站暫時無法回應（HTTP \(code)），已取消轉檔")
        }
    }

    static func convert(rawUrl: String, fontSizePt: Double = 13.5) async throws -> ConvertedPdf {
        let url = try validateAndNormalizeUrl(rawUrl)
        try await verifyUrlExists(url)

        let converter = WebToPdfConverter()
        return try await converter.renderVisualA4Pdf(url: url, fontSizePt: fontSizePt)
    }

    private func renderVisualA4Pdf(url: URL, fontSizePt: Double) async throws -> ConvertedPdf {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = false
        config.mediaTypesRequiringUserActionForPlayback = .all

        // Render at clean CSS viewport width (595 pt = exact A4 width)
        let webView = WKWebView(frame: CGRect(x: 0, y: 0, width: 595, height: 842), configuration: config)
        webView.navigationDelegate = self
        webView.isOpaque = true
        webView.backgroundColor = .white

        // Attach invisibly behind active window so WebKit loads images, fonts, and CSS faithfully
        let hostWindow = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap(\.windows)
            .first(where: \.isKeyWindow)
        webView.alpha = 0.01
        webView.isUserInteractionEnabled = false
        hostWindow?.insertSubview(webView, at: 0)
        defer {
            webView.stopLoading()
            webView.navigationDelegate = nil
            webView.removeFromSuperview()
        }

        var req = URLRequest(url: url)
        req.timeoutInterval = 15
        webView.load(req)

        let ok = await withTaskGroup(of: Bool.self) { group in
            group.addTask { @MainActor in
                await withCheckedContinuation { cont in
                    self.loadContinuation = cont
                }
            }
            group.addTask {
                try? await Task.sleep(nanoseconds: 12_000_000_000)
                return false
            }
            let first = await group.next() ?? false
            self.finishLoad(false)
            group.cancelAll()
            return first
        }

        if let fatal = fatalHttpError {
            throw UrlNotFoundError(message: fatal)
        }
        if !ok && webView.estimatedProgress < 0.65 {
            throw UrlNotFoundError(message: "無法載入此網址（網址不存在或連線失敗），已取消轉檔")
        }

        // Wait briefly for initial hero layout and apply font zoom scale
        try? await Task.sleep(nanoseconds: 800_000_000)

        let zoomPct = Int(min(220, max(75, (fontSizePt / 13.5) * 100.0)).rounded())
        if zoomPct != 100 {
            _ = try? await webView.evaluateJavaScript("document.documentElement.style.webkitTextSizeAdjust='\(zoomPct)%';")
        }

        // Force eager loading on all lazy-loaded images (data-src, data-original, loading="lazy", <source>)
        let eagerImgJs = """
        (function() {
          var attrs = ['data-src', 'data-original', 'data-lazy-src', 'data-lazyload', 'data-echo', 'data-url', 'data-image', 'data-img'];
          var imgs = document.querySelectorAll('img');
          for (var i = 0; i < imgs.length; i++) {
            var img = imgs[i];
            img.loading = 'eager';
            img.decoding = 'sync';
            img.removeAttribute('loading');
            var cur = (img.getAttribute('src') || '').trim();
            var isPlaceholder = !cur || cur.indexOf('data:image') === 0 || /blank|spacer|placeholder|loading|lazy|1x1/i.test(cur);
            if (isPlaceholder) {
              for (var a = 0; a < attrs.length; a++) {
                var v = img.getAttribute(attrs[a]);
                if (v && v.trim().length > 0 && v.indexOf('data:image') !== 0) {
                  img.setAttribute('src', v.trim());
                  break;
                }
              }
            }
            var dss = img.getAttribute('data-srcset');
            if (dss && !img.getAttribute('srcset')) { img.setAttribute('srcset', dss); }
          }
          var sources = document.querySelectorAll('picture source');
          for (var s = 0; s < sources.length; s++) {
            var ds = sources[s].getAttribute('data-srcset');
            if (ds && !sources[s].getAttribute('srcset')) { sources[s].setAttribute('srcset', ds); }
          }
        })();
        """
        _ = try? await webView.evaluateJavaScript(eagerImgJs)

        let initialHeightVal = (try? await webView.evaluateJavaScript(
            "Math.max(document.body?document.body.scrollHeight:0, document.documentElement?document.documentElement.scrollHeight:0, 842)"
        )) as? NSNumber
        let maxTotalH = CGFloat(842 * 15) // Cap at 15 A4 pages for giant infinite-scroll news portals
        var totalH = min(maxTotalH, max(842, CGFloat(initialHeightVal?.doubleValue ?? 842)))

        // Step-scroll through the captured height so JS IntersectionObserver lazy loaders trigger for lower images
        var scrollY: CGFloat = 0
        let stepY: CGFloat = 700
        while scrollY < totalH {
            scrollY = min(totalH, scrollY + stepY)
            _ = try? await webView.evaluateJavaScript("window.scrollTo(0, \(Int(scrollY)));")
            try? await Task.sleep(nanoseconds: 150_000_000)
        }
        _ = try? await webView.evaluateJavaScript(eagerImgJs)
        _ = try? await webView.evaluateJavaScript("window.scrollTo(0, 0);")

        // Poll up to 3.0s for images within the captured region to finish downloading
        for _ in 0..<15 {
            let pending = (try? await webView.evaluateJavaScript("""
                (function() {
                  var imgs = document.querySelectorAll('img');
                  var left = 0;
                  for (var i = 0; i < imgs.length; i++) {
                    var r = imgs[i].getBoundingClientRect();
                    if ((r.top + window.scrollY) <= \(Int(totalH)) && imgs[i].src && !imgs[i].complete) { left++; }
                  }
                  return left;
                })()
            """)) as? NSNumber
            if (pending?.intValue ?? 0) == 0 { break }
            try? await Task.sleep(nanoseconds: 200_000_000)
        }

        let finalHeightVal = (try? await webView.evaluateJavaScript(
            "Math.max(document.body?document.body.scrollHeight:0, document.documentElement?document.documentElement.scrollHeight:0, 842)"
        )) as? NSNumber
        totalH = min(maxTotalH, max(842, CGFloat(finalHeightVal?.doubleValue ?? Double(totalH))))

        let pdfCfg = WKPDFConfiguration()
        pdfCfg.rect = CGRect(x: 0, y: 0, width: 595, height: totalH)
        let singleTallPdfData = try await webView.pdf(configuration: pdfCfg)

        // Slice the tall vector PDF into clean A4 (595x842 pt) pages so Quaderno flips page-by-page smoothly
        let a4Data = sliceToA4Pages(tallPdfData: singleTallPdfData) ?? singleTallPdfData

        let title = (webView.title?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap { $0.isEmpty ? nil : $0 }
            ?? url.host ?? "網頁"
        let df = DateFormatter()
        df.dateFormat = "yyyyMMdd"
        let safeTitle = sanitizeFileName(title)
        return ConvertedPdf(
            title: title,
            suggestedFileName: "\(df.string(from: Date()))_\(safeTitle).pdf",
            pdfData: a4Data
        )
    }

    private func sliceToA4Pages(tallPdfData: Data) -> Data? {
        guard let doc = PDFDocument(data: tallPdfData),
              let firstPage = doc.page(at: 0) else { return nil }
        let mediaBox = firstPage.bounds(for: .mediaBox)
        let pageW: CGFloat = 595
        let pageH: CGFloat = 842
        let scale = pageW / max(1, mediaBox.width)
        let scaledTotalH = mediaBox.height * scale
        let pageCount = max(1, min(15, Int(ceil(scaledTotalH / pageH))))
        if pageCount == 1 && abs(mediaBox.width - pageW) < 4 && abs(mediaBox.height - pageH) < 4 {
            return tallPdfData
        }

        let renderer = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: pageW, height: pageH))
        return renderer.pdfData { ctx in
            for p in 0..<pageCount {
                ctx.beginPage()
                let cg = ctx.cgContext
                cg.setFillColor(UIColor.white.cgColor)
                cg.fill(CGRect(x: 0, y: 0, width: pageW, height: pageH))
                cg.saveGState()
                // Flip to PDF bottom-left coordinate space, then shift slice p into view
                cg.translateBy(x: 0, y: pageH)
                cg.scaleBy(x: scale, y: -scale)
                let offsetFromTopPdfUnits = CGFloat(p) * (pageH / scale)
                let yShift = -(mediaBox.height - (pageH / scale) - offsetFromTopPdfUnits)
                cg.translateBy(x: -mediaBox.minX, y: yShift - mediaBox.minY)
                firstPage.draw(with: .mediaBox, to: cg)
                cg.restoreGState()
            }
        }
    }

    // MARK: - WKNavigationDelegate

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction) async -> WKNavigationActionPolicy {
        if let targetUrl = navigationAction.request.url?.absoluteString.lowercased(),
           navigationAction.targetFrame?.isMainFrame == false {
            if Self.blockedAdHosts.contains(where: { targetUrl.contains($0) }) {
                return .cancel
            }
        }
        return .allow
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        if navigationResponse.isForMainFrame,
           let http = navigationResponse.response as? HTTPURLResponse,
           (http.statusCode == 404 || http.statusCode == 410 || http.statusCode >= 500) {
            fatalHttpError = "此網址頁面不存在（HTTP \(http.statusCode)），已取消轉檔"
            finishLoad(false)
            return .cancel
        }
        return .allow
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        finishLoad(fatalHttpError == nil)
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        let nsErr = error as NSError
        if nsErr.code != NSURLErrorCancelled {
            fatalHttpError = "找不到此網址或無法連線，已取消轉檔"
            finishLoad(false)
        }
    }

    private func finishLoad(_ success: Bool) {
        loadContinuation?.resume(returning: success)
        loadContinuation = nil
    }

    private func sanitizeFileName(_ raw: String) -> String {
        let invalid = CharacterSet(charactersIn: "\\/:*?\"<>|\r\n\t")
        let cleaned = raw.components(separatedBy: invalid).joined(separator: "_").trimmingCharacters(in: .whitespacesAndNewlines)
        return String((cleaned.isEmpty ? "webpage" : cleaned).prefix(60))
    }
}
