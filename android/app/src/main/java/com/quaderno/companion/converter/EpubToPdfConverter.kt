package com.quaderno.companion.converter

import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipInputStream

sealed class ParsedEpubBlock {
    data class Heading(val level: Int, val text: String, val centered: Boolean = false) : ParsedEpubBlock()
    data class Paragraph(val text: String, val centered: Boolean = false) : ParsedEpubBlock()
    data class Quote(val text: String) : ParsedEpubBlock()
    data class TocItem(val text: String) : ParsedEpubBlock()
    data class ImageRef(val zipPath: String, val isCover: Boolean = false) : ParsedEpubBlock()
    data object Divider : ParsedEpubBlock()
    data object PageBreak : ParsedEpubBlock()
}

data class ParsedEpub(
    val title: String,
    val author: String,
    val suggestedFileName: String,
    val blocks: List<ParsedEpubBlock>,
    val entries: Map<String, ByteArray>
)

/**
 * Pure-Kotlin EPUB 2/3 parser converting cover art, TOC (<dl>/<dt>, <nav>, lists),
 * chapters, preserved line breaks, and ALL embedded images (<img src> & <svg><image xlink:href>)
 * into a faithful A4 PDF whose filename stem matches the original .epub file.
 */
object EpubToPdfConverter {

    /** Pure-Kotlin EPUB extraction (testable on JVM without Android BitmapFactory). */
    fun parseEpub(
        epubStream: InputStream,
        fallbackName: String = "ebook"
    ): ParsedEpub {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(epubStream).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entries[entry.name.replace('\\', '/')] = zis.readBytes()
                }
                entry = zis.nextEntry
            }
        }

        // 1. Locate OPF package file via META-INF/container.xml
        val containerBytes = entries["META-INF/container.xml"]
            ?: entries.entries.firstOrNull { it.key.endsWith(".opf", ignoreCase = true) }?.value
            ?: throw IllegalArgumentException("無效的 EPUB 檔案（找不到 container.xml 或 OPF）")

        val opfPath = if (entries.containsKey("META-INF/container.xml")) {
            val containerDoc = Jsoup.parse(String(containerBytes, Charsets.UTF_8), "", Parser.xmlParser())
            containerDoc.selectFirst("rootfile")?.attr("full-path")?.replace('\\', '/')
                ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }
                ?: throw IllegalArgumentException("找不到 EPUB OPF 路徑")
        } else {
            entries.keys.first { it.endsWith(".opf", ignoreCase = true) }
        }

        val opfBytes = entries[opfPath] ?: throw IllegalArgumentException("無法讀取 OPF：$opfPath")
        val opfDir = opfPath.substringBeforeLast('/', "")
        val opfDoc = Jsoup.parse(String(opfBytes, Charsets.UTF_8), "", Parser.xmlParser())

        val sourceStem = fallbackName.substringBeforeLast('.').trim()
        val title = opfDoc.selectFirst("dc\\:title, title")?.text()?.takeIf { it.isNotBlank() }
            ?: sourceStem.ifBlank { "ebook" }
        val author = opfDoc.selectFirst("dc\\:creator, creator")?.text().orEmpty()

        // Build manifest id -> full zip path + locate OPF cover image id if declared
        val manifest = HashMap<String, String>()
        var opfCoverPath: String? = null
        val coverMetaId = opfDoc.selectFirst("meta[name=cover]")?.attr("content")?.trim().orEmpty()
        for (item in opfDoc.select("manifest > item")) {
            val id = item.attr("id")
            val href = decodeHref(item.attr("href").substringBefore('#'))
            val props = item.attr("properties")
            if (id.isNotBlank() && href.isNotBlank()) {
                val resolved = resolveRelativeZipPath(opfDir, href)
                manifest[id] = resolved
                if (id == coverMetaId || props.contains("cover-image", ignoreCase = true)) {
                    opfCoverPath = resolved
                }
            }
        }

        val spinePaths = opfDoc.select("spine > itemref")
            .mapNotNull { manifest[it.attr("idref")] }
            .ifEmpty {
                entries.keys.filter { it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true) }
            }

        val blocks = mutableListOf<ParsedEpubBlock>()
        var emittedChapters = 0
        var hasCoverInSpine = false

        for ((spineIdx, chapterPath) in spinePaths.withIndex()) {
            val rawHtml = entries[chapterPath] ?: continue
            val doc = Jsoup.parse(ByteArrayInputStream(rawHtml), "UTF-8", "")
            doc.select("script, style").remove()
            val chapterDir = chapterPath.substringBeforeLast('/', "")
            val isCoverPage = spineIdx == 0 && (
                chapterPath.contains("cover", ignoreCase = true) ||
                    chapterPath.contains("titlepage", ignoreCase = true) ||
                    doc.selectFirst("meta[name=calibre:cover]") != null
                )

            val chapterBlocks = mutableListOf<ParsedEpubBlock>()
            val body = doc.body() ?: continue
            val isTocPage = chapterPath.contains("toc", ignoreCase = true) ||
                doc.title().contains("Contents", ignoreCase = true) ||
                body.selectFirst(".toc, dl, nav[epub\\:type=toc]") != null

            walkNode(
                node = body,
                chapterDir = chapterDir,
                entries = entries,
                isCoverPage = isCoverPage,
                inTocContext = isTocPage,
                out = chapterBlocks
            )

            if (chapterBlocks.isEmpty()) continue
            if (isCoverPage && chapterBlocks.any { it is ParsedEpubBlock.ImageRef }) {
                hasCoverInSpine = true
            }
            if (emittedChapters > 0) {
                blocks.add(ParsedEpubBlock.PageBreak)
            }
            blocks.addAll(chapterBlocks)
            emittedChapters++
        }

        // If the EPUB declared an OPF cover image that wasn't rendered in the spine, prepend it as Cover Page
        if (!hasCoverInSpine && opfCoverPath != null && entries.containsKey(opfCoverPath)) {
            blocks.add(0, ParsedEpubBlock.PageBreak)
            blocks.add(0, ParsedEpubBlock.ImageRef(opfCoverPath, isCover = true))
        }

        // Preserve exact source EPUB main filename (#12)
        val outBase = sourceStem.ifBlank { title }
        val safeFileStem = WebToPdfConverter.sanitizeFileName(outBase)
        return ParsedEpub(
            title = title,
            author = author,
            suggestedFileName = "$safeFileStem.pdf",
            blocks = blocks,
            entries = entries
        )
    }

    suspend fun convert(
        epubStream: InputStream,
        fallbackName: String = "ebook",
        fontSizePt: Float = 13.5f
    ): ConvertedPdf = withContext(Dispatchers.IO) {
        val parsed = parseEpub(epubStream, fallbackName)
        val renderBlocks = mutableListOf<DocBlock>()

        for (b in parsed.blocks) {
            when (b) {
                is ParsedEpubBlock.Heading -> renderBlocks.add(DocBlock.Heading(b.level, b.text, b.centered))
                is ParsedEpubBlock.Paragraph -> renderBlocks.add(DocBlock.Paragraph(b.text, b.centered))
                is ParsedEpubBlock.Quote -> renderBlocks.add(DocBlock.Quote(b.text))
                is ParsedEpubBlock.TocItem -> renderBlocks.add(DocBlock.TocItem(b.text))
                is ParsedEpubBlock.Divider -> renderBlocks.add(DocBlock.Divider)
                is ParsedEpubBlock.PageBreak -> renderBlocks.add(DocBlock.PageBreak)
                is ParsedEpubBlock.ImageRef -> {
                    val imgBytes = parsed.entries[b.zipPath]
                    if (imgBytes != null && imgBytes.size < 12 * 1024 * 1024) {
                        val opts = BitmapFactory.Options().apply {
                            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
                        }
                        runCatching {
                            BitmapFactory.decodeByteArray(imgBytes, 0, imgBytes.size, opts)
                        }.getOrNull()?.let { bmp ->
                            if (b.isCover) renderBlocks.add(DocBlock.CoverImage(bmp))
                            else renderBlocks.add(DocBlock.ImageBlock(bmp))
                        }
                    }
                }
            }
        }

        val pdfBytes = A4PdfRenderer.render(
            title = parsed.title,
            blocks = renderBlocks,
            bodyFontSizePt = fontSizePt
        )
        ConvertedPdf(
            title = parsed.title,
            suggestedFileName = parsed.suggestedFileName,
            pdfBytes = pdfBytes
        )
    }

    private fun walkNode(
        node: Node,
        chapterDir: String,
        entries: Map<String, ByteArray>,
        isCoverPage: Boolean,
        inTocContext: Boolean,
        out: MutableList<ParsedEpubBlock>
    ) {
        if (node !is Element) return
        val tag = node.tagName().lowercase()
        val styleAttr = node.attr("style").lowercase()
        val classAttr = node.attr("class").lowercase()
        val isCentered = styleAttr.contains("text-align: center") ||
            styleAttr.contains("text-align:center") ||
            classAttr.contains("center") ||
            classAttr.contains("title")

        when (tag) {
            "h1" -> extractTextWithBreaks(node).takeIf { it.isNotBlank() }?.let {
                out.add(ParsedEpubBlock.Heading(1, it, centered = isCentered))
            }
            "h2" -> extractTextWithBreaks(node).takeIf { it.isNotBlank() }?.let {
                out.add(ParsedEpubBlock.Heading(2, it, centered = isCentered))
            }
            "h3", "h4", "h5", "h6" -> extractTextWithBreaks(node).takeIf { it.isNotBlank() }?.let {
                out.add(ParsedEpubBlock.Heading(3, it, centered = isCentered))
            }
            "hr" -> out.add(ParsedEpubBlock.Divider)
            "blockquote", "pre" -> extractTextWithBreaks(node).takeIf { it.isNotBlank() }?.let {
                out.add(ParsedEpubBlock.Quote(it))
            }
            "dt", "dd" -> {
                val txt = extractTextWithBreaks(node).trim()
                if (txt.isNotBlank()) {
                    if (inTocContext || classAttr.contains("toc")) {
                        out.add(ParsedEpubBlock.TocItem(txt))
                    } else {
                        out.add(ParsedEpubBlock.Paragraph(txt))
                    }
                }
            }
            "li" -> {
                val hasNestedList = node.selectFirst("ul, ol, dl") != null
                if (hasNestedList) {
                    val own = node.ownText().trim()
                    if (own.isNotBlank()) {
                        out.add(if (inTocContext) ParsedEpubBlock.TocItem(own) else ParsedEpubBlock.Paragraph("• $own"))
                    }
                    node.children().forEach { child ->
                        walkNode(child, chapterDir, entries, isCoverPage, inTocContext, out)
                    }
                } else {
                    val txt = extractTextWithBreaks(node).trim()
                    if (txt.isNotBlank()) {
                        out.add(if (inTocContext) ParsedEpubBlock.TocItem(txt) else ParsedEpubBlock.Paragraph("• $txt"))
                    }
                }
            }
            "p", "figcaption" -> {
                // Emit any embedded images inside <p> as well as text
                val imgs = node.select("img, image")
                imgs.forEach { imgEl ->
                    resolveImagePath(imgEl, chapterDir, entries)?.let { path ->
                        out.add(ParsedEpubBlock.ImageRef(path, isCover = isCoverPage))
                    }
                }
                val txt = extractTextWithBreaks(node)
                if (txt.isNotBlank()) {
                    if (inTocContext && node.selectFirst("a[href]") != null && txt.length <= 80) {
                        out.add(ParsedEpubBlock.TocItem(txt.trim()))
                    } else {
                        out.add(ParsedEpubBlock.Paragraph(txt, centered = isCentered))
                    }
                }
            }
            "tr" -> {
                val rowText = node.select("th, td").mapNotNull { cell ->
                    cell.text().trim().takeIf { it.isNotEmpty() }
                }.joinToString("  ｜  ")
                if (rowText.isNotBlank()) {
                    out.add(ParsedEpubBlock.Paragraph(rowText))
                }
            }
            "img", "image" -> {
                resolveImagePath(node, chapterDir, entries)?.let { path ->
                    out.add(ParsedEpubBlock.ImageRef(path, isCover = isCoverPage))
                }
            }
            else -> {
                // Container elements (body, div, section, dl, ul, ol, svg, nav, table, tbody...)
                val nextToc = inTocContext || tag == "nav" || tag == "dl" || classAttr.contains("toc")
                val hasBlockChildren = node.children().any { c ->
                    c.tagName().lowercase() in BLOCK_OR_MEDIA_TAGS
                }
                if (hasBlockChildren) {
                    // Emit any direct non-blank text nodes AND recurse into child elements in exact DOM order
                    for (child in node.childNodes()) {
                        when (child) {
                            is TextNode -> {
                                val t = child.wholeText.trim()
                                if (t.isNotBlank()) {
                                    out.add(
                                        if (nextToc) ParsedEpubBlock.TocItem(t)
                                        else ParsedEpubBlock.Paragraph(t, centered = isCentered)
                                    )
                                }
                            }
                            is Element -> walkNode(child, chapterDir, entries, isCoverPage, nextToc, out)
                        }
                    }
                } else {
                    // Leaf container (e.g. <div>some text</div> or <div><a href="...">Chapter</a></div>)
                    val txt = extractTextWithBreaks(node)
                    if (txt.isNotBlank()) {
                        if (nextToc && node.selectFirst("a[href]") != null && txt.length <= 80) {
                            out.add(ParsedEpubBlock.TocItem(txt.trim()))
                        } else {
                            out.add(ParsedEpubBlock.Paragraph(txt, centered = isCentered))
                        }
                    }
                }
            }
        }
    }

    private fun extractTextWithBreaks(el: Element): String {
        val sb = StringBuilder()
        fun collect(n: Node) {
            when (n) {
                is TextNode -> sb.append(n.wholeText.replace('\r', ' ').replace('\n', ' '))
                is Element -> {
                    val t = n.tagName().lowercase()
                    if (t == "br") {
                        sb.append('\n')
                    } else if (t != "script" && t != "style") {
                        n.childNodes().forEach { collect(it) }
                    }
                }
            }
        }
        collect(el)
        // Collapse repeated ASCII spaces while preserving full-width CJK indentation (　) and explicit <br> newlines
        return sb.toString()
            .lines()
            .map { line -> line.replace(Regex(" {2,}"), " ").trimEnd() }
            .joinToString("\n")
            .trim('\n', ' ')
    }

    private fun resolveImagePath(
        imgEl: Element,
        chapterDir: String,
        entries: Map<String, ByteArray>
    ): String? {
        val rawSrc = imgEl.attr("src")
            .ifBlank { imgEl.attr("xlink:href") }
            .ifBlank { imgEl.attr("href") }
            .substringBefore('#')
            .trim()
        if (rawSrc.isBlank() || rawSrc.startsWith("http", ignoreCase = true) || rawSrc.startsWith("data:", ignoreCase = true)) {
            return null
        }
        val decoded = decodeHref(rawSrc)
        val resolved = resolveRelativeZipPath(chapterDir, decoded)
        if (entries.containsKey(resolved)) return resolved
        val basename = decoded.substringAfterLast('/')
        return entries.keys.firstOrNull { it.equals(basename, ignoreCase = true) || it.endsWith("/$basename", ignoreCase = true) }
    }

    private fun decodeHref(href: String): String =
        runCatching { URLDecoder.decode(href, "UTF-8") }.getOrDefault(href)

    private fun resolveRelativeZipPath(baseDir: String, relative: String): String {
        val combined = if (baseDir.isBlank()) relative else "$baseDir/$relative"
        val parts = ArrayDeque<String>()
        for (part in combined.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/")
    }

    private val BLOCK_OR_MEDIA_TAGS = setOf(
        "div", "section", "article", "nav", "header", "footer", "aside", "main",
        "h1", "h2", "h3", "h4", "h5", "h6", "p", "blockquote", "pre", "hr",
        "ul", "ol", "li", "dl", "dt", "dd", "table", "thead", "tbody", "tr",
        "figure", "figcaption", "svg", "img", "image"
    )
}
