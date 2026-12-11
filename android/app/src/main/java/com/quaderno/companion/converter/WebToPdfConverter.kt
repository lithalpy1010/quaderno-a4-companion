package com.quaderno.companion.converter

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.http.SslError
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

class UrlNotFoundException(message: String) : Exception(message)

data class ConvertedPdf(
    val title: String,
    val suggestedFileName: String,
    val pdfBytes: ByteArray
)

/**
 * Converts a web URL into a true visual A4 PDF preserving the real webpage layout, CSS,
 * logos, images, buttons, and typography via Android WebView -> PdfDocument direct drawing.
 * Engineered to stay 100% ANR-free even on heavy ad-laden news portals (e.g. chinatimes.com).
 * Falls back gracefully to resilient OkHttp + Jsoup article extraction if WebView is unavailable.
 */
object WebToPdfConverter {
    private val AD_TRACKER_HOSTS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "adservice.google.",
        "criteo.com",
        "criteo.net",
        "taboola.com",
        "outbrain.com",
        "popin.cc",
        "adnxs.com",
        "rubiconproject.com",
        "pubmatic.com",
        "openx.net",
        "adsrvr.org",
        "onead.com.tw",
        "dable.io",
        "innity.com",
        "innity.net",
        "avividai.com",
        "bridgewell.com",
        "scupio.com",
        "tenmax.io",
        "clarity.ms",
        "hotjar.com",
        "scorecardresearch.com",
        "quantserve.com",
        "amazon-adsystem.com",
        "casalemedia.com",
        "33across.com",
        "sharethrough.com",
        "lijit.com",
        "connect.facebook.net",
        "analytics.tiktok.com"
    )

    private fun isBlockedAdOrTracker(urlStr: String): Boolean {
        val lower = urlStr.lowercase()
        if (lower.endsWith(".mp4") || lower.endsWith(".m3u8") || lower.endsWith(".webm")) return true
        val host = runCatching { android.net.Uri.parse(lower).host.orEmpty() }.getOrDefault("")
        if (host.isBlank()) return false
        return AD_TRACKER_HOSTS.any { blocked -> host == blocked || host.endsWith(".$blocked") || host.contains(blocked) }
    }

    private val memoryCookieJar = object : CookieJar {
        private val store = ConcurrentHashMap<String, List<Cookie>>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isNotEmpty()) store[url.host] = cookies
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store[url.host].orEmpty()
    }

    private val strictHttp: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .cookieJar(memoryCookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val probeHttp: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .cookieJar(memoryCookieJar)
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .build()

    private val lenientSslHttp: OkHttpClient by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslCtx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(tm), SecureRandom())
        }
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(memoryCookieJar)
            .sslSocketFactory(sslCtx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 7 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** Validates URL format & domain structure before touching the network. */
    fun validateUrlSyntax(rawUrl: String): HttpUrl {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() }) {
            throw UrlNotFoundException("網址格式無效或不存在，已取消轉檔")
        }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: throw UrlNotFoundException("網址格式無效或不存在，已取消轉檔")
        if (parsed.scheme != "http" && parsed.scheme != "https") {
            throw UrlNotFoundException("網址格式無效，僅支援 http / https 網址")
        }
        val host = parsed.host
        val isIp = host.matches(Regex("""^\d{1,3}(\.\d{1,3}){3}$""")) || host.contains(':')
        val hasValidDomain = host.contains('.') &&
            !host.startsWith('.') &&
            !host.endsWith('.') &&
            host.substringAfterLast('.').length >= 2
        if (!isIp && !hasValidDomain) {
            throw UrlNotFoundException("網址「$host」不存在，已取消轉檔")
        }
        return parsed
    }

    /**
     * Verifies DNS resolution and HTTP existence before starting PDF conversion (#1).
     * Aborts immediately with UrlNotFoundException if domain does not exist or returns 404/410/5xx.
     */
    private suspend fun verifyUrlExists(cleanUrl: String) = withContext(Dispatchers.IO) {
        val httpUrl = validateUrlSyntax(cleanUrl)

        // 1. Authoritative DNS resolution check
        try {
            InetAddress.getByName(httpUrl.host)
        } catch (_: UnknownHostException) {
            throw UrlNotFoundException("找不到此網址（網域 ${httpUrl.host} 不存在），已取消轉檔")
        }

        // 2. Quick HTTP reachability & 404 check (HEAD first, Range-GET if HEAD unsupported)
        fun probeWith(client: OkHttpClient, method: String): Int {
            val builder = Request.Builder()
                .url(httpUrl)
                .header("User-Agent", MOBILE_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            if (method == "HEAD") {
                builder.head()
            } else {
                builder.header("Range", "bytes=0-1023").get()
            }
            client.newCall(builder.build()).execute().use { resp ->
                return resp.code
            }
        }

        val code = try {
            val headCode = probeWith(probeHttp, "HEAD")
            if (headCode == 405 || headCode == 501 || headCode == 400) {
                probeWith(probeHttp, "GET")
            } else {
                headCode
            }
        } catch (ex: UnknownHostException) {
            throw UrlNotFoundException("找不到此網址（網域不存在），已取消轉檔")
        } catch (ex: ConnectException) {
            throw UrlNotFoundException("無法連線至此網址，請確認網址是否存在")
        } catch (ex: NoRouteToHostException) {
            throw UrlNotFoundException("無法連線至此網址，請確認網址是否存在")
        } catch (ex: SocketTimeoutException) {
            throw UrlNotFoundException("連線逾時，此網址目前無法開啟，已取消轉檔")
        } catch (ex: SSLException) {
            // Retry probe with lenient SSL for sites with incomplete intermediate certs
            runCatching { probeWith(lenientSslHttp, "GET") }.getOrElse {
                throw UrlNotFoundException("無法安全連線至此網址，已取消轉檔")
            }
        } catch (_: Throwable) {
            // Other transient probe errors: allow WebView to verify directly
            return@withContext
        }

        when {
            code == 404 || code == 410 || code == 451 ->
                throw UrlNotFoundException("此網址頁面不存在（HTTP $code），已取消轉檔")
            code >= 500 ->
                throw UrlNotFoundException("目標網站暫時無法回應（HTTP $code），已取消轉檔")
        }
    }

    suspend fun convert(
        url: String,
        fontSizePt: Float = 13.5f,
        activity: Activity? = null,
        context: Context? = null
    ): ConvertedPdf {
        val cleanUrl = extractFirstUrl(url)

        // #1: Always verify URL exists before attempting any conversion
        verifyUrlExists(cleanUrl)

        // Primary path: Render the EXACT live webpage visually into multi-page A4 PDF using Chromium WebView
        if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
            val visual = try {
                renderVisualWebPageToA4Pdf(cleanUrl, fontSizePt, activity)
            } catch (notFound: UrlNotFoundException) {
                throw notFound
            } catch (_: Throwable) {
                null
            }
            if (visual != null) return visual
        }

        // Fallback path: Resilient OkHttp + Jsoup article extraction
        return convertViaJsoupFallback(cleanUrl, fontSizePt, context)
    }

    /**
     * Renders the real visual webpage (CSS, images, SVGs, layout, fonts, colors) directly onto
     * A4 (595x842 pt) PdfDocument pages using a lightweight 1-page-tall Activity-attached WebView.
     *
     * Key ANR safeguards (fixes chinatimes.com and other heavy news portals):
     * 1. Never sets LAYER_TYPE_SOFTWARE on the live Window-attached WebView and never resizes it
     *    to a giant 35,000px backing layer (PdfDocument's canvas natively triggers Chromium's crisp
     *    software/vector draw path on demand).
     * 2. Blocks heavy ad/tracker/video scripts via shouldInterceptRequest.
     * 3. Scrolls 1 A4 page at a time with Main-thread delay yields between every single page.
     * 4. Offloads PdfDocument.writeTo() compression onto Dispatchers.IO.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun renderVisualWebPageToA4Pdf(
        url: String,
        fontSizePt: Float,
        activity: Activity
    ): ConvertedPdf? = withTimeoutOrNull(30_000L) {
        var pdfDoc: PdfDocument? = null
        var capturedTitle = ""
        var fatalUrlError: String? = null

        val drewPages = withContext(Dispatchers.Main) {
            val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: return@withContext false
            val density = activity.resources.displayMetrics.density.coerceAtLeast(1f)
            // Keep viewport crisp (~360-390 CSS px) yet memory-light (<= 1080px wide, 1 A4 page tall)
            val pageWpx = (390f * density).roundToInt().coerceIn(794, 1080)
            val scale = A4PdfRenderer.PAGE_W.toFloat() / pageWpx.toFloat()
            val pageHpx = (A4PdfRenderer.PAGE_H.toFloat() / scale).roundToInt()

            val webView = WebView(activity).apply {
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                isClickable = false
                isFocusable = false
                isFocusableInTouchMode = false
            }
            val container = FrameLayout(activity).apply {
                // Behind opaque Compose Surface (index 0), inside real window bounds
                isClickable = false
                isFocusable = false
            }
            val loaded = CompletableDeferred<Boolean>()
            var latestProgress = 0
            var pageTitle = ""

            try {
                webView.setBackgroundColor(Color.WHITE)
                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = true
                    blockNetworkImage = false
                    mediaPlaybackRequiresUserGesture = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    textZoom = ((fontSizePt / 13.5f) * 100f).roundToInt().coerceIn(75, 220)
                    userAgentString = MOBILE_UA
                }
                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(webView, true)
                }

                webView.webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        latestProgress = newProgress
                    }
                }

                webView.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString().orEmpty()
                        if (request?.isForMainFrame != true && isBlockedAdOrTracker(reqUrl)) {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                        return super.shouldInterceptRequest(view, request)
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        pageTitle = view?.title.orEmpty()
                        if (!loaded.isCompleted) loaded.complete(fatalUrlError == null)
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        val status = errorResponse?.statusCode ?: return
                        if (request?.isForMainFrame == true && (status == 404 || status == 410 || status >= 500)) {
                            fatalUrlError = "此網址頁面不存在（HTTP $status），已取消轉檔"
                            if (!loaded.isCompleted) loaded.complete(false)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) {
                            fatalUrlError = "找不到此網址或無法連線，已取消轉檔"
                            if (!loaded.isCompleted) loaded.complete(false)
                        }
                    }

                    @SuppressLint("WebViewClientOnReceivedSslError")
                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?
                    ) {
                        handler?.proceed()
                    }
                }

                container.addView(webView, FrameLayout.LayoutParams(pageWpx, pageHpx))
                contentRoot.addView(container, 0, FrameLayout.LayoutParams(pageWpx, pageHpx))

                webView.loadUrl(url)
                val finishedOk = withTimeoutOrNull(10_000L) { loaded.await() }
                // On heavy news sites (chinatimes.com), slow third-party scripts can delay onPageFinished;
                // if main DOM already reached >= 65% progress, stop slow subresources and capture visually!
                if (fatalUrlError != null || finishedOk == false) return@withContext false
                if (finishedOk == null && latestProgress < 65) return@withContext false

                var settleWait = 0
                while (latestProgress < 90 && settleWait < 2000) {
                    delay(200L)
                    settleWait += 200
                }
                delay(1200L)
                webView.stopLoading()

                if (pageTitle.isBlank()) {
                    pageTitle = webView.title.orEmpty()
                }
                capturedTitle = pageTitle

                // Query exact CSS scrollWidth & scrollHeight
                val jsSizeDeferred = CompletableDeferred<Pair<Int, Int>>()
                webView.evaluateJavascript(
                    "(function(){" +
                        "var w=Math.max(document.documentElement?document.documentElement.scrollWidth:0,document.body?document.body.scrollWidth:0,window.innerWidth||1);" +
                        "var h=Math.max(document.documentElement?document.documentElement.scrollHeight:0,document.body?document.body.scrollHeight:0);" +
                        "return w+','+h;" +
                        "})()"
                ) { raw ->
                    val parts = raw?.trim('"')?.split(",")
                    val cssW = parts?.getOrNull(0)?.toDoubleOrNull()?.roundToInt() ?: 0
                    val cssH = parts?.getOrNull(1)?.toDoubleOrNull()?.roundToInt() ?: 0
                    jsSizeDeferred.complete(cssW to cssH)
                }
                val (jsCssW, jsCssH) = withTimeoutOrNull(1500L) { jsSizeDeferred.await() } ?: (0 to 0)
                val jsPxHeight = if (jsCssW > 0 && jsCssH > 0) {
                    (jsCssH.toDouble() * pageWpx.toDouble() / jsCssW.toDouble()).roundToInt()
                } else {
                    0
                }
                val nativeContentPx = (webView.contentHeight * density).roundToInt()
                val rawFullH = if (jsPxHeight > 0) max(pageHpx, jsPxHeight) else max(pageHpx, nativeContentPx)
                val maxPages = 12
                val fullHpx = rawFullH.coerceIn(pageHpx, pageHpx * maxPages)
                val pageCount = ceil(fullHpx.toDouble() / pageHpx.toDouble()).toInt().coerceIn(1, maxPages)

                val pdf = PdfDocument()
                pdfDoc = pdf
                for (p in 0 until pageCount) {
                    val targetScrollY = p * pageHpx
                    if (p == 1) {
                        // Hide sticky/fixed banners on page 2+ so floating headers/ads don't repeat on every page
                        runCatching {
                            webView.evaluateJavascript(
                                "(function(){var els=document.querySelectorAll('*');for(var i=0;i<els.length;i++){var s=getComputedStyle(els[i]);if(s.position==='fixed'||s.position==='sticky'){els[i].style.setProperty('display','none','important');}}})()",
                                null
                            )
                        }
                    }
                    webView.scrollTo(0, targetScrollY)
                    // Yield Main thread on every single page so UI stays responsive and ANR never occurs
                    delay(120L)

                    val visualReady = CompletableDeferred<Boolean>()
                    runCatching {
                        webView.postVisualStateCallback(p.toLong() + 1L, object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) {
                                if (!visualReady.isCompleted) visualReady.complete(true)
                            }
                        })
                    }.onFailure { visualReady.complete(true) }
                    withTimeoutOrNull(350L) { visualReady.await() }

                    val pageInfo = PdfDocument.PageInfo.Builder(
                        A4PdfRenderer.PAGE_W,
                        A4PdfRenderer.PAGE_H,
                        p + 1
                    ).create()
                    val page = pdf.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val remainingH = (fullHpx - targetScrollY).coerceIn(1, pageHpx)
                    canvas.save()
                    canvas.scale(scale, scale)
                    canvas.clipRect(0f, 0f, pageWpx.toFloat(), remainingH.toFloat())
                    canvas.translate(0f, -targetScrollY.toFloat())
                    webView.draw(canvas)
                    canvas.restore()
                    pdf.finishPage(page)

                    // Brief Main-thread yield after drawing each page
                    delay(30L)
                }
                true
            } finally {
                runCatching {
                    webView.stopLoading()
                    contentRoot.removeView(container)
                    webView.destroy()
                }
            }
        }

        val finalPdf = pdfDoc
        if (!drewPages || finalPdf == null) {
            runCatching { finalPdf?.close() }
            fatalUrlError?.let { throw UrlNotFoundException(it) }
            return@withTimeoutOrNull null
        }

        // Offload PDF stream serialization & compression to Dispatchers.IO so Main thread never blocks
        withContext(Dispatchers.IO) {
            try {
                val out = ByteArrayOutputStream()
                finalPdf.writeTo(out)
                val title = capturedTitle.ifBlank {
                    url.removePrefix("https://").removePrefix("http://").substringBefore('/').ifBlank { "網頁" }
                }
                val datePrefix = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
                val safeTitle = sanitizeFileName(title)
                ConvertedPdf(
                    title = title,
                    suggestedFileName = "${datePrefix}_${safeTitle}.pdf",
                    pdfBytes = out.toByteArray()
                )
            } finally {
                runCatching { finalPdf.close() }
            }
        }
    }

    private suspend fun convertViaJsoupFallback(
        cleanUrl: String,
        fontSizePt: Float,
        context: Context?
    ): ConvertedPdf = withContext(Dispatchers.IO) {
        val (html, usedLenientSsl) = fetchHtmlResilient(cleanUrl, context)
        val imgClient = if (usedLenientSsl) lenientSslHttp else strictHttp

        val doc = Jsoup.parse(html, cleanUrl)
        val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty()
        val ogDesc = doc.selectFirst("meta[property=og:description], meta[name=description]")?.attr("content")?.trim().orEmpty()
        val ogImage = doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim().orEmpty()

        val title = ogTitle.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("article h1, main h1, h1")?.text()?.takeIf { it.isNotBlank() }
            ?: doc.title().ifBlank { "網頁文章" }

        doc.select("script, style, noscript, iframe, nav, footer, header, aside, form, button, svg, .sidebar, .ads, .advertisement, .cookie, .comments").remove()

        val root: Element = findMainArticleContainer(doc)
        val blocks = mutableListOf<DocBlock>()
        val nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        blocks.add(DocBlock.Heading(1, title))
        blocks.add(DocBlock.Meta("來源：$cleanUrl\n擷取時間：$nowStr"))

        var imgCount = 0
        extractElementsToBlocks(root, blocks, maxImages = 12) { imgUrl ->
            if (imgCount >= 12) return@extractElementsToBlocks null
            fetchBitmap(imgClient, imgUrl)?.also { imgCount++ }
        }

        if (blocks.size <= 2) {
            if (ogDesc.isNotBlank()) blocks.add(DocBlock.Paragraph(ogDesc))
            if (ogImage.startsWith("http")) {
                fetchBitmap(imgClient, ogImage)?.let { blocks.add(DocBlock.ImageBlock(it)) }
            }
            val fallback = doc.body()?.text().orEmpty().trim()
            if (fallback.isNotBlank() && fallback != ogDesc) {
                blocks.add(DocBlock.Paragraph(fallback))
            }
        }

        val pdfBytes = A4PdfRenderer.render(title = title, blocks = blocks, bodyFontSizePt = fontSizePt)
        val datePrefix = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val safeTitle = sanitizeFileName(title)
        ConvertedPdf(
            title = title,
            suggestedFileName = "${datePrefix}_${safeTitle}.pdf",
            pdfBytes = pdfBytes
        )
    }

    private suspend fun fetchHtmlResilient(url: String, context: Context?): Pair<String, Boolean> {
        var lastError: Throwable? = null
        var usedLenientSsl = false

        for (ua in listOf(DESKTOP_UA, MOBILE_UA)) {
            val res = runCatching { executeHtmlGet(strictHttp, url, ua) }
            if (res.isSuccess) return res.getOrThrow() to false
            val ex = res.exceptionOrNull()
            lastError = ex
            if (isSslError(ex)) {
                val sslRetry = runCatching { executeHtmlGet(lenientSslHttp, url, ua) }
                if (sslRetry.isSuccess) return sslRetry.getOrThrow() to true
                lastError = sslRetry.exceptionOrNull()
            }
        }

        if (context != null) {
            val webViewHtml = fetchHtmlViaWebView(context, url)
            if (!webViewHtml.isNullOrBlank()) return webViewHtml to usedLenientSsl
        }

        throw IllegalStateException(
            lastError?.message ?: "無法抓取網頁，部分需要登入的網站可能限制外部擷取"
        )
    }

    private fun executeHtmlGet(client: OkHttpClient, url: String, ua: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", ua)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "zh-TW,zh;q=0.9,en-US;q=0.8,en;q=0.7")
            .header("Upgrade-Insecure-Requests", "1")
            .build()
        client.newCall(req).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("無法抓取網頁 (HTTP ${resp.code})")
            return bodyStr
        }
    }

    private fun isSslError(t: Throwable?): Boolean {
        var cur = t
        while (cur != null) {
            if (cur is SSLException || cur.javaClass.name.contains("CertPath", ignoreCase = true)) return true
            cur = cur.cause
        }
        return false
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchHtmlViaWebView(context: Context, url: String): String? =
        withTimeoutOrNull(14_000L) {
            withContext(Dispatchers.Main) {
                val loaded = CompletableDeferred<Boolean>()
                val webView = WebView(context.applicationContext)
                try {
                    webView.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        loadsImagesAutomatically = false
                        userAgentString = MOBILE_UA
                    }
                    webView.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                            if (!loaded.isCompleted) loaded.complete(true)
                        }
                        @SuppressLint("WebViewClientOnReceivedSslError")
                        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                            handler?.proceed()
                        }
                    }
                    webView.loadUrl(url)
                    if (withTimeoutOrNull(10_000L) { loaded.await() } != true) return@withContext null
                    delay(1200L)
                    val htmlResult = CompletableDeferred<String?>()
                    webView.evaluateJavascript("document.documentElement.outerHTML") { raw ->
                        val decoded = runCatching {
                            if (raw == null || raw == "null") null
                            else JSONTokener(raw).nextValue()?.toString()
                        }.getOrNull()
                        htmlResult.complete(decoded)
                    }
                    withTimeoutOrNull(3_000L) { htmlResult.await() }
                } finally {
                    runCatching {
                        webView.stopLoading()
                        webView.destroy()
                    }
                }
            }
        }

    fun extractFirstUrl(raw: String): String {
        val regex = Regex("https?://\\S+")
        return regex.find(raw.trim())?.value?.trimEnd('.', ',', ')', ']', '"', '\'')
            ?: raw.trim()
    }

    private fun findMainArticleContainer(doc: org.jsoup.nodes.Document): Element {
        doc.selectFirst("article")?.let { if (it.text().length > 200) return it }
        doc.selectFirst("main")?.let { if (it.text().length > 200) return it }
        var best: Element = doc.body() ?: doc
        var bestScore = 0
        for (el in doc.select("div, section")) {
            val pTextLen = el.select("> p").sumOf { it.text().length }
            if (pTextLen > bestScore) {
                bestScore = pTextLen
                best = el
            }
        }
        return best
    }

    private fun extractElementsToBlocks(
        container: Element,
        out: MutableList<DocBlock>,
        maxImages: Int,
        imageLoader: (String) -> android.graphics.Bitmap?
    ) {
        val nodes = container.select("h1, h2, h3, h4, p, blockquote, pre, li, img")
        val seenTexts = HashSet<String>()
        var loadedImgs = 0
        for (el in nodes) {
            when (el.tagName().lowercase()) {
                "h1" -> addUnique(el.text(), seenTexts) { out.add(DocBlock.Heading(1, it)) }
                "h2" -> addUnique(el.text(), seenTexts) { out.add(DocBlock.Heading(2, it)) }
                "h3", "h4" -> addUnique(el.text(), seenTexts) { out.add(DocBlock.Heading(3, it)) }
                "blockquote", "pre" -> addUnique(el.text(), seenTexts) { out.add(DocBlock.Quote(it)) }
                "li" -> addUnique(el.text(), seenTexts) { out.add(DocBlock.Paragraph("• $it")) }
                "p" -> addUnique(el.text(), seenTexts) { out.add(DocBlock.Paragraph(it)) }
                "img" -> {
                    if (loadedImgs < maxImages) {
                        val abs = el.absUrl("src").ifBlank { el.absUrl("data-src") }
                        if (abs.startsWith("http")) {
                            imageLoader(abs)?.let { bmp ->
                                out.add(DocBlock.ImageBlock(bmp))
                                loadedImgs++
                            }
                        }
                    }
                }
            }
        }
    }

    private inline fun addUnique(raw: String, seen: MutableSet<String>, action: (String) -> Unit) {
        val txt = raw.trim()
        if (txt.length >= 2 && seen.add(txt)) action(txt)
    }

    private fun fetchBitmap(client: OkHttpClient, imgUrl: String): android.graphics.Bitmap? = runCatching {
        val req = Request.Builder().url(imgUrl).header("User-Agent", DESKTOP_UA).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.size > 6 * 1024 * 1024) return null
            val opts = BitmapFactory.Options().apply { inPreferredConfig = android.graphics.Bitmap.Config.RGB_565 }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    }.getOrNull()

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_").trim(' ', '.', '_')
        return if (cleaned.isBlank()) "document" else cleaned.take(70)
    }
}
