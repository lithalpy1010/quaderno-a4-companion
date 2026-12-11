package com.quaderno.companion.converter

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import kotlin.math.min

sealed class DocBlock {
    data class Heading(val level: Int, val text: String, val centered: Boolean = false) : DocBlock()
    data class Meta(val text: String) : DocBlock()
    data class Paragraph(val text: String, val centered: Boolean = false) : DocBlock()
    data class Quote(val text: String) : DocBlock()
    data class TocItem(val text: String) : DocBlock()
    data class ImageBlock(val bitmap: Bitmap) : DocBlock()
    data class CoverImage(val bitmap: Bitmap) : DocBlock()
    data object Divider : DocBlock()
    data object PageBreak : DocBlock()
}

/**
 * Renders structured content blocks into an A4 (595x842 pt) e-ink optimized PDF
 * using Android's native PdfDocument + StaticLayout (full native Noto Sans CJK support, 0 font bloat).
 */
object A4PdfRenderer {
    const val PAGE_W = 595
    const val PAGE_H = 842
    private const val MARGIN_X = 48f
    private const val MARGIN_TOP = 46f
    private const val MARGIN_BOTTOM = 52f
    private const val CONTENT_W = (PAGE_W - MARGIN_X * 2).toInt()

    fun render(
        title: String,
        blocks: List<DocBlock>,
        bodyFontSizePt: Float = 13.5f,
        lineHeightMult: Float = 1.55f
    ): ByteArray {
        val pdf = PdfDocument()

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111111")
            textSize = bodyFontSizePt
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A2A2A")
            textSize = bodyFontSizePt * 0.94f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val tocPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2937")
            textSize = (bodyFontSizePt * 1.05f).coerceIn(11f, 28f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#555555")
            textSize = (bodyFontSizePt * 0.78f).coerceIn(9.5f, 16f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val h1Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#000000")
            textSize = (bodyFontSizePt * 1.50f).coerceAtMost(42f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val h2Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111111")
            textSize = (bodyFontSizePt * 1.25f).coerceAtMost(36f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val h3Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#222222")
            textSize = (bodyFontSizePt * 1.12f).coerceAtMost(32f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#777777")
            strokeWidth = 0.8f
        }
        val quoteBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#444444")
            strokeWidth = 2.5f
        }
        val tocBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5563")
            strokeWidth = 3.5f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#555555")
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val maxContentY = PAGE_H - MARGIN_BOTTOM
        var pageNum = 0
        var currentPage: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var cursorY = MARGIN_TOP
        var suppressFooterOnCurrentPage = false
        val shortTitle = if (title.length > 44) title.take(41) + "..." else title

        fun finishCurrentPage() {
            currentPage?.let { p ->
                if (!suppressFooterOnCurrentPage) {
                    val c = p.canvas
                    val lineY = PAGE_H - 36f
                    c.drawLine(MARGIN_X, lineY, PAGE_W - MARGIN_X, lineY, linePaint)
                    c.drawText(shortTitle, MARGIN_X, PAGE_H - 22f, footerPaint)
                    val numText = "$pageNum"
                    val numW = footerPaint.measureText(numText)
                    c.drawText(numText, PAGE_W - MARGIN_X - numW, PAGE_H - 22f, footerPaint)
                }
                pdf.finishPage(p)
            }
            currentPage = null
            canvas = null
            suppressFooterOnCurrentPage = false
        }

        fun startNewPage(isCoverPage: Boolean = false) {
            finishCurrentPage()
            pageNum++
            val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create()
            currentPage = pdf.startPage(info)
            canvas = currentPage!!.canvas
            canvas!!.drawColor(Color.WHITE)
            cursorY = MARGIN_TOP
            suppressFooterOnCurrentPage = isCoverPage
        }

        fun drawTextLayout(
            text: String,
            paint: TextPaint,
            width: Int,
            xOffset: Float,
            spacingMult: Float,
            spaceAfter: Float,
            centered: Boolean = false,
            leftBarPaint: Paint? = null,
            drawBottomRule: Boolean = false
        ) {
            if (text.isBlank()) return
            val align = if (centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
            val fullLayout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(align)
                .setLineSpacing(0f, spacingMult)
                .setIncludePad(false)
                .build()

            var lineIdx = 0
            while (lineIdx < fullLayout.lineCount) {
                val lineHeight = (fullLayout.getLineBottom(lineIdx) - fullLayout.getLineTop(lineIdx)).toFloat()
                if (cursorY + lineHeight > maxContentY && cursorY > MARGIN_TOP + 2f) {
                    startNewPage()
                }
                val startLine = lineIdx
                var chunkHeight = 0f
                while (lineIdx < fullLayout.lineCount) {
                    val lh = (fullLayout.getLineBottom(lineIdx) - fullLayout.getLineTop(lineIdx)).toFloat()
                    if (cursorY + chunkHeight + lh > maxContentY && lineIdx > startLine) break
                    chunkHeight += lh
                    lineIdx++
                }

                val c = canvas!!
                val sliceStart = fullLayout.getLineStart(startLine)
                val sliceEnd = fullLayout.getLineEnd(lineIdx - 1)
                val sliceText = text.substring(sliceStart, sliceEnd).trimEnd('\n')
                val sliceLayout = StaticLayout.Builder.obtain(sliceText, 0, sliceText.length, paint, width)
                    .setAlignment(align)
                    .setLineSpacing(0f, spacingMult)
                    .setIncludePad(false)
                    .build()

                c.save()
                c.translate(xOffset, cursorY)
                sliceLayout.draw(c)
                c.restore()

                if (leftBarPaint != null) {
                    c.drawLine(xOffset - 9f, cursorY + 1f, xOffset - 9f, cursorY + sliceLayout.height - 1f, leftBarPaint)
                }
                cursorY += sliceLayout.height
            }

            if (drawBottomRule) {
                cursorY += 4f
                canvas!!.drawLine(MARGIN_X, cursorY, PAGE_W - MARGIN_X, cursorY, linePaint)
            }
            cursorY += spaceAfter
        }

        val startsWithCover = blocks.firstOrNull() is DocBlock.CoverImage
        startNewPage(isCoverPage = startsWithCover)

        for ((idx, block) in blocks.withIndex()) {
            when (block) {
                is DocBlock.PageBreak -> {
                    if (cursorY > MARGIN_TOP + 16f || suppressFooterOnCurrentPage) {
                        startNewPage()
                    }
                }
                is DocBlock.Divider -> {
                    if (cursorY + 14f > maxContentY) startNewPage()
                    cursorY += 6f
                    canvas!!.drawLine(MARGIN_X, cursorY, PAGE_W - MARGIN_X, cursorY, linePaint)
                    cursorY += 10f
                }
                is DocBlock.CoverImage -> {
                    if (idx > 0 && (cursorY > MARGIN_TOP + 16f || suppressFooterOnCurrentPage)) {
                        startNewPage(isCoverPage = true)
                    } else {
                        suppressFooterOnCurrentPage = true
                    }
                    val bmp = block.bitmap
                    if (bmp.width > 0 && bmp.height > 0) {
                        val maxW = PAGE_W - 48f
                        val maxH = PAGE_H - 56f
                        val scale = min(maxW / bmp.width, maxH / bmp.height)
                        val drawW = bmp.width * scale
                        val drawH = bmp.height * scale
                        val left = (PAGE_W - drawW) / 2f
                        val top = (PAGE_H - drawH) / 2f
                        canvas!!.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), null)
                        cursorY = maxContentY
                    }
                }
                is DocBlock.Heading -> {
                    val (p, before, after, rule) = when (block.level) {
                        1 -> Quad(h1Paint, 6f, 10f, true)
                        2 -> Quad(h2Paint, 10f, 8f, false)
                        else -> Quad(h3Paint, 8f, 6f, false)
                    }
                    if (cursorY + p.textSize * 2.5f > maxContentY && cursorY > MARGIN_TOP + 2f) {
                        startNewPage()
                    } else if (cursorY > MARGIN_TOP + 2f) {
                        cursorY += before
                    }
                    drawTextLayout(
                        text = block.text.trim(),
                        paint = p,
                        width = CONTENT_W,
                        xOffset = MARGIN_X,
                        spacingMult = 1.3f,
                        spaceAfter = after,
                        centered = block.centered,
                        drawBottomRule = rule
                    )
                }
                is DocBlock.Meta -> {
                    drawTextLayout(block.text.trim(), metaPaint, CONTENT_W, MARGIN_X, 1.35f, 12f, drawBottomRule = true)
                }
                is DocBlock.TocItem -> {
                    drawTextLayout(
                        text = block.text.trim(),
                        paint = tocPaint,
                        width = CONTENT_W - 22,
                        xOffset = MARGIN_X + 16f,
                        spacingMult = 1.4f,
                        spaceAfter = 9f,
                        leftBarPaint = tocBarPaint
                    )
                }
                is DocBlock.Paragraph -> {
                    drawTextLayout(
                        text = block.text.trimEnd(),
                        paint = bodyPaint,
                        width = CONTENT_W,
                        xOffset = MARGIN_X,
                        spacingMult = lineHeightMult,
                        spaceAfter = 8.5f,
                        centered = block.centered
                    )
                }
                is DocBlock.Quote -> {
                    drawTextLayout(
                        text = block.text.trim(),
                        paint = quotePaint,
                        width = CONTENT_W - 18,
                        xOffset = MARGIN_X + 14f,
                        spacingMult = lineHeightMult,
                        spaceAfter = 10f,
                        leftBarPaint = quoteBarPaint
                    )
                }
                is DocBlock.ImageBlock -> {
                    val bmp = block.bitmap
                    if (bmp.width > 0 && bmp.height > 0) {
                        val maxW = CONTENT_W.toFloat()
                        val maxH = (maxContentY - MARGIN_TOP) * 0.78f
                        val scale = min(maxW / bmp.width, maxH / bmp.height).coerceAtMost(1.5f)
                        val drawW = bmp.width * scale
                        val drawH = bmp.height * scale
                        if (cursorY + drawH > maxContentY && cursorY > MARGIN_TOP + 2f) {
                            startNewPage()
                        }
                        val left = MARGIN_X + (CONTENT_W - drawW) / 2f
                        val dst = RectF(left, cursorY, left + drawW, cursorY + drawH)
                        canvas!!.drawBitmap(bmp, null, dst, null)
                        cursorY += drawH + 10f
                    }
                }
            }
        }

        finishCurrentPage()
        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray()
    }

    private data class Quad(val paint: TextPaint, val before: Float, val after: Float, val rule: Boolean)
}
