package com.quaderno.companion.notes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import com.tom_roush.pdfbox.text.PDFTextStripperByArea
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min

data class ExtractedNoteResult(
    val sourceFileName: String,
    val totalPages: Int,
    val annotatedPages: Int,
    val highlightCount: Int,
    val inkCount: Int,
    val markdownContent: String,
    val assets: Map<String, ByteArray> // relative path -> PNG bytes
)

/**
 * Extracts Quaderno handwritten Ink drawings, Highlights/Underlines, and Text comments
 * from any PDF into Obsidian/Notion-ready Markdown + full-page & cropped Ink PNG snapshots.
 */
object NotesExtractor {
    private val HIGHLIGHT_SUBTYPES = setOf("Highlight", "Underline", "Squiggly", "StrikeOut")
    private val TEXT_SUBTYPES = setOf("Text", "FreeText")

    suspend fun extractFromStream(
        pdfStream: InputStream,
        sourceFileName: String,
        renderDpi: Float = 135f
    ): ExtractedNoteResult? = withContext(Dispatchers.IO) {
        val pdfBytes = pdfStream.readBytes()
        PDDocument.load(pdfBytes).use { doc ->
            val renderer = PDFRenderer(doc)
            val totalPages = doc.numberOfPages
            val baseName = sourceFileName.removeSuffix(".pdf").removeSuffix(".PDF")
            val slug = baseName.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").ifBlank { "document" }

            val assets = LinkedHashMap<String, ByteArray>()
            val mdBody = StringBuilder()
            var annotatedCount = 0
            var totalHighlights = 0
            var totalInks = 0

            for (pageIdx in 0 until totalPages) {
                val page = doc.getPage(pageIdx)
                val annots = page.annotations ?: emptyList()
                val highlights = mutableListOf<String>()
                val comments = mutableListOf<String>()
                val inkRects = mutableListOf<RectF>()

                val pageBox = page.cropBox ?: page.mediaBox
                val pageH = pageBox.height
                val pageW = pageBox.width

                for (annot in annots) {
                    val sub = annot.subtype ?: continue
                    val content = annot.contents?.trim().orEmpty()
                    when {
                        sub.equals("Ink", ignoreCase = true) -> {
                            val r = annot.rectangle
                            if (r != null) {
                                // Convert PDF bottom-left coords to top-left bitmap coords
                                val topLeftRect = RectF(
                                    r.lowerLeftX - pageBox.lowerLeftX,
                                    pageH - (r.upperRightY - pageBox.lowerLeftY),
                                    r.upperRightX - pageBox.lowerLeftX,
                                    pageH - (r.lowerLeftY - pageBox.lowerLeftY)
                                )
                                inkRects.add(topLeftRect)
                            }
                            if (content.isNotEmpty()) comments.add(content)
                        }
                        sub in HIGHLIGHT_SUBTYPES -> {
                            val r = annot.rectangle
                            if (r != null) {
                                val extracted = extractTextInRect(page, r, pageBox)
                                if (extracted.isNotBlank()) highlights.add(extracted)
                            }
                            if (content.isNotEmpty()) comments.add("標註備註：$content")
                        }
                        sub in TEXT_SUBTYPES || annot is PDAnnotationText -> {
                            if (content.isNotEmpty()) comments.add(content)
                        }
                        annot is PDAnnotationMarkup && content.isNotEmpty() -> {
                            comments.add(content)
                        }
                    }
                }

                if (highlights.isEmpty() && comments.isEmpty() && inkRects.isEmpty()) continue

                annotatedCount++
                totalHighlights += highlights.size
                totalInks += inkRects.size
                val pageNum = pageIdx + 1

                val pageBitmap: Bitmap? = runCatching {
                    renderer.renderImageWithDPI(pageIdx, renderDpi, ImageType.RGB)
                }.getOrNull()

                var pageImgRel: String? = null
                var cropImgRel: String? = null

                if (pageBitmap != null) {
                    val pageRel = "assets/$slug/page_${"%03d".format(pageNum)}.png"
                    assets[pageRel] = bitmapToPng(pageBitmap)
                    pageImgRel = pageRel

                    if (inkRects.isNotEmpty() && pageW > 0f && pageH > 0f) {
                        val union = RectF(inkRects[0])
                        for (i in 1 until inkRects.size) union.union(inkRects[i])
                        val scaleX = pageBitmap.width / pageW
                        val scaleY = pageBitmap.height / pageH
                        val padPx = (26f * scaleX).toInt()
                        val left = max(0, (union.left * scaleX).toInt() - padPx)
                        val top = max(0, (union.top * scaleY).toInt() - padPx)
                        val right = min(pageBitmap.width, (union.right * scaleX).toInt() + padPx)
                        val bottom = min(pageBitmap.height, (union.bottom * scaleY).toInt() + padPx)
                        if (right - left > 20 && bottom - top > 20) {
                            val crop = Bitmap.createBitmap(pageBitmap, left, top, right - left, bottom - top)
                            val cropRel = "assets/$slug/page_${"%03d".format(pageNum)}_ink_crop.png"
                            assets[cropRel] = bitmapToPng(crop)
                            crop.recycle()
                            cropImgRel = cropRel
                        }
                    }
                    pageBitmap.recycle()
                }

                mdBody.append("## 第 $pageNum 頁\n\n")
                if (highlights.isNotEmpty()) {
                    mdBody.append("### 螢光筆 / 底線重點\n")
                    highlights.forEach { hl -> mdBody.append("> $hl\n\n") }
                }
                if (comments.isNotEmpty()) {
                    mdBody.append("### 文字備註\n")
                    comments.forEach { cm -> mdBody.append("- $cm\n") }
                    mdBody.append("\n")
                }
                if (inkRects.isNotEmpty()) {
                    mdBody.append("### 手寫筆跡（共 ${inkRects.size} 個筆跡區塊）\n")
                    if (cropImgRel != null) {
                        mdBody.append("![第 $pageNum 頁手寫裁切]($cropImgRel)\n\n")
                    }
                }
                if (pageImgRel != null) {
                    mdBody.append("<details>\n<summary>檢視第 $pageNum 頁完整頁面快照</summary>\n\n")
                    mdBody.append("![第 $pageNum 頁完整頁面]($pageImgRel)\n\n</details>\n\n")
                }
                mdBody.append("---\n\n")
            }

            if (annotatedCount == 0) return@withContext null

            val nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            val fullMd = buildString {
                append("---\n")
                append("source_pdf: \"$sourceFileName\"\n")
                append("extracted_at: $nowStr\n")
                append("total_pages: $totalPages\n")
                append("annotated_pages: $annotatedCount\n")
                append("highlights: $totalHighlights\n")
                append("handwriting_strokes: $totalInks\n")
                append("tags: [quaderno, pdf-notes]\n")
                append("---\n\n")
                append("# $baseName — Quaderno 筆記擷取\n\n")
                append("- **來源檔案**：`$sourceFileName`（共 $totalPages 頁，含筆記 $annotatedCount 頁）\n")
                append("- **重點標註**：$totalHighlights 處｜**手寫筆跡**：$totalInks 處\n")
                append("- **匯出時間**：$nowStr\n\n---\n\n")
                append(mdBody)
            }

            ExtractedNoteResult(
                sourceFileName = sourceFileName,
                totalPages = totalPages,
                annotatedPages = annotatedCount,
                highlightCount = totalHighlights,
                inkCount = totalInks,
                markdownContent = fullMd,
                assets = assets
            )
        }
    }

    /** Write Markdown + PNG assets into a user-selected Android SAF DocumentFile tree (e.g., Obsidian Vault). */
    suspend fun saveResultToSafTree(
        context: Context,
        treeUri: Uri,
        result: ExtractedNoteResult
    ): String = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IllegalStateException("無法存取指定的筆記輸出資料夾，請重新授權")
        val mdName = "${result.sourceFileName.removeSuffix(".pdf").removeSuffix(".PDF")}_notes.md"

        writeOrReplaceFile(context, root, mdName, "text/markdown", result.markdownContent.toByteArray(Charsets.UTF_8))

        for ((relPath, pngBytes) in result.assets) {
            val parts = relPath.split('/')
            var dir = root
            for (i in 0 until parts.size - 1) {
                dir = dir.findFile(parts[i]) ?: dir.createDirectory(parts[i])
                    ?: throw IllegalStateException("無法建立資產資料夾：${parts[i]}")
            }
            writeOrReplaceFile(context, dir, parts.last(), "image/png", pngBytes)
        }
        mdName
    }

    private fun writeOrReplaceFile(
        context: Context,
        dir: DocumentFile,
        fileName: String,
        mime: String,
        bytes: ByteArray
    ) {
        dir.findFile(fileName)?.delete()
        val created = dir.createFile(mime, fileName)
            ?: throw IllegalStateException("無法建立檔案：$fileName")
        context.contentResolver.openOutputStream(created.uri)?.use { out ->
            out.write(bytes)
        }
    }

    private fun extractTextInRect(
        page: com.tom_roush.pdfbox.pdmodel.PDPage,
        rect: com.tom_roush.pdfbox.pdmodel.common.PDRectangle,
        pageBox: com.tom_roush.pdfbox.pdmodel.common.PDRectangle
    ): String = runCatching {
        val stripper = PDFTextStripperByArea()
        val awtY = pageBox.height - (rect.upperRightY - pageBox.lowerLeftY)
        val area = RectF(
            rect.lowerLeftX - pageBox.lowerLeftX - 2f,
            awtY - 2f,
            rect.upperRightX - pageBox.lowerLeftX + 2f,
            awtY + rect.height + 2f
        )
        stripper.addRegion("hl", area)
        stripper.extractRegions(page)
        stripper.getTextForRegion("hl").replace(Regex("\\s+"), " ").trim()
    }.getOrDefault("")

    private fun bitmapToPng(bmp: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 92, baos)
        return baos.toByteArray()
    }
}
