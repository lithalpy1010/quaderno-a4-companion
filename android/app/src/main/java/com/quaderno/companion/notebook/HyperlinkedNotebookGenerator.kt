package com.quaderno.companion.notebook

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.quaderno.companion.data.NotebookSectionConfig
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

data class GeneratedNotebook(
    val fileName: String,
    val pageCount: Int,
    val linkCount: Int,
    val pdfBytes: ByteArray
)

/**
 * Two-stage A4 hyperlinked digital notebook generator tailored for Fujitsu Quaderno A4 (13.3" e-ink):
 *  - Stage 1: Android PdfDocument + Canvas renders crisp vector grids, cards, and native CJK text.
 *  - Stage 2: PDFBox-Android injects all internal GoTo hyperlinks + PDF Outline bookmarks.
 */
object HyperlinkedNotebookGenerator {
    private const val MM = 72f / 25.4f
    private const val PAGE_W = 595 // 210mm in pt
    private const val PAGE_H = 842 // 297mm in pt

    private val C_BLACK = Color.parseColor("#111111")
    private val C_DARK = Color.parseColor("#333333")
    private val C_MID = Color.parseColor("#666666")
    private val C_LINE = Color.parseColor("#BDBDBD")
    private val C_GRID = Color.parseColor("#D4D4D4")
    private val C_FILL = Color.parseColor("#EFEFEF")
    private val C_TAB_ACTIVE = Color.parseColor("#222222")
    private val C_TAB_BG = Color.parseColor("#F5F5F5")
    private val C_WHITE = Color.WHITE

    private val MONTH_ZH = listOf("1月", "2月", "3月", "4月", "5月", "6月", "7月", "8月", "9月", "10月", "11月", "12月")
    private val MONTH_EN = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    private val WEEKDAYS_ZH = listOf("週一", "週二", "週三", "週四", "週五", "週六", "週日")

    private data class LinkSpec(val pageIndex: Int, val rect: RectF, val targetDest: String)
    private data class OutlineSpec(val title: String, val dest: String)
    private data class WeekSpan(val index: Int, val monday: LocalDate, val sunday: LocalDate)

    suspend fun generate(
        year: Int,
        title: String,
        sections: List<NotebookSectionConfig>
    ): GeneratedNotebook = withContext(Dispatchers.IO) {
        val marginL = 12f * MM
        val marginT = 12f * MM
        val marginB = 11f * MM
        val tabW = 15f * MM
        val contentR = PAGE_W - tabW - 3f * MM
        val contentW = contentR - marginL

        val weeks = buildYearWeeks(year)
        val mondayToWeek = weeks.associate { it.monday to it.index }

        val destToPageIndex = HashMap<String, Int>()
        val links = ArrayList<LinkSpec>(2600)
        val outlines = ArrayList<OutlineSpec>(32)

        val pdf = PdfDocument()
        var currentPageIndex = -1

        fun makeTextPaint(size: Float, color: Int = C_BLACK, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
                textAlign = align
            }

        fun makeStrokePaint(color: Int = C_DARK, width: Float = 0.7f) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                this.color = color
                strokeWidth = width
            }

        fun makeFillPaint(color: Int = C_FILL) =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                this.color = color
            }

        fun addLink(rect: RectF, target: String) {
            links.add(LinkSpec(currentPageIndex, RectF(rect), target))
        }

        fun drawRightTabs(c: Canvas, activeDest: String) {
            val tabs = buildList {
                add("首頁" to "home")
                add("月曆" to "month_1")
                add("週計" to "week_1")
                sections.forEachIndexed { idx, s -> add(s.name.take(4) to "sec_${idx}_index") }
            }
            val usableH = PAGE_H - marginT - marginB
            val gap = 2f * MM
            val tabH = minOf(28f * MM, (usableH - gap * (tabs.size - 1)) / tabs.size)
            val x = PAGE_W - tabW

            tabs.forEachIndexed { i, (label, dest) ->
                val top = marginT + i * (tabH + gap)
                val rect = RectF(x, top, x + tabW - 1.5f * MM, top + tabH)
                val isActive = activeDest == dest ||
                    (dest == "month_1" && activeDest.startsWith("month_")) ||
                    (dest == "week_1" && activeDest.startsWith("week_")) ||
                    (dest.endsWith("_index") && activeDest.startsWith(dest.removeSuffix("index")))

                c.drawRoundRect(rect, 2.5f * MM, 2.5f * MM, makeFillPaint(if (isActive) C_TAB_ACTIVE else C_TAB_BG))
                c.drawRoundRect(rect, 2.5f * MM, 2.5f * MM, makeStrokePaint(if (isActive) C_DARK else C_LINE, 0.8f))

                val tp = makeTextPaint(9.5f, if (isActive) C_WHITE else C_BLACK, bold = isActive, align = Paint.Align.CENTER)
                val chars = label.toList()
                val step = 4.2f * MM
                val totalH = chars.size * step
                val startY = top + (tabH - totalH) / 2f + 3.2f * MM
                val cx = rect.centerX()
                chars.forEachIndexed { ci, ch ->
                    c.drawText(ch.toString(), cx, startY + ci * step, tp)
                }
                addLink(RectF(x, top, PAGE_W.toFloat(), top + tabH), dest)
            }
        }

        fun drawMonthStrip(c: Canvas, activeMonth: Int?): Float {
            val barH = 8.5f * MM
            val cellW = contentW / 12f
            for (m in 1..12) {
                val left = marginL + (m - 1) * cellW
                val rect = RectF(left, marginT, left + cellW, marginT + barH)
                val active = m == activeMonth
                c.drawRect(rect, makeFillPaint(if (active) C_TAB_ACTIVE else C_FILL))
                c.drawRect(rect, makeStrokePaint(C_LINE, 0.5f))
                val tp = makeTextPaint(9f, if (active) C_WHITE else C_BLACK, bold = active, align = Paint.Align.CENTER)
                c.drawText(MONTH_ZH[m - 1], rect.centerX(), rect.centerY() + 3f, tp)
                addLink(rect, "month_$m")
            }
            return marginT + barH
        }

        fun drawDotGrid(c: Canvas, rect: RectF, spacing: Float = 5f * MM) {
            val dotPaint = makeFillPaint(C_LINE)
            var y = rect.top + spacing
            while (y <= rect.bottom - 1f) {
                var x = rect.left + spacing
                while (x <= rect.right - 1f) {
                    c.drawCircle(x, y, 0.65f, dotPaint)
                    x += spacing
                }
                y += spacing
            }
        }

        fun drawSquareGrid(c: Canvas, rect: RectF, spacing: Float = 5f * MM) {
            val p = makeStrokePaint(C_GRID, 0.35f)
            var x = rect.left + spacing
            while (x < rect.right) {
                c.drawLine(x, rect.top, x, rect.bottom, p)
                x += spacing
            }
            var y = rect.top + spacing
            while (y < rect.bottom) {
                c.drawLine(rect.left, y, rect.right, y, p)
                y += spacing
            }
        }

        fun drawRuledLines(c: Canvas, rect: RectF, spacing: Float = 8f * MM) {
            val p = makeStrokePaint(C_GRID, 0.45f)
            var y = rect.top + spacing
            while (y <= rect.bottom - 1f) {
                c.drawLine(rect.left, y, rect.right, y, p)
                y += spacing
            }
        }

        fun withNewPage(dest: String, outlineTitle: String? = null, block: (Canvas) -> Unit) {
            currentPageIndex++
            destToPageIndex[dest] = currentPageIndex
            if (outlineTitle != null) outlines.add(OutlineSpec(outlineTitle, dest))
            val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, currentPageIndex + 1).create()
            val page = pdf.startPage(info)
            val c = page.canvas
            c.drawColor(C_WHITE)
            block(c)
            pdf.finishPage(page)
        }

        // -------------------- 1. Home Dashboard --------------------
        withNewPage("home", "首頁儀表板 (Home)") { c ->
            drawRightTabs(c, "home")
            var y = marginT + 10f * MM
            c.drawText("$year  $title", marginL, y, makeTextPaint(22f, C_BLACK, bold = true))
            y += 6.5f * MM
            c.drawText("專為 Fujitsu Quaderno A4 設計｜點擊月份、週次或右側分頁即可跨頁跳轉", marginL, y, makeTextPaint(9.5f, C_MID))
            y += 4f * MM
            c.drawLine(marginL, y, contentR, y, makeStrokePaint(C_BLACK, 1.4f))

            y += 9f * MM
            c.drawText("月曆快速跳轉", marginL, y, makeTextPaint(12f, C_BLACK, bold = true))
            y += 3.5f * MM

            val cols = 4
            val gapX = 4f * MM
            val gapY = 4f * MM
            val cardW = (contentW - gapX * (cols - 1)) / cols
            val cardH = 20f * MM
            for (m in 1..12) {
                val r = (m - 1) / cols
                val col = (m - 1) % cols
                val left = marginL + col * (cardW + gapX)
                val top = y + r * (cardH + gapY)
                val rect = RectF(left, top, left + cardW, top + cardH)
                c.drawRoundRect(rect, 2.5f * MM, 2.5f * MM, makeFillPaint(C_FILL))
                c.drawRoundRect(rect, 2.5f * MM, 2.5f * MM, makeStrokePaint(C_DARK, 0.7f))
                c.drawText(MONTH_ZH[m - 1], left + 4f * MM, top + 8f * MM, makeTextPaint(13.5f, C_BLACK, bold = true))
                c.drawText(MONTH_EN[m - 1], rect.right - 4f * MM, top + 7.5f * MM, makeTextPaint(8.5f, C_MID, align = Paint.Align.RIGHT))
                c.drawText("點擊進入月曆與週計畫 →", left + 4f * MM, rect.bottom - 4f * MM, makeTextPaint(8f, C_MID))
                addLink(rect, "month_$m")
            }
            y += 3 * cardH + 2 * gapY + 10f * MM

            c.drawText("主題筆記分頁", marginL, y, makeTextPaint(12f, C_BLACK, bold = true))
            y += 3.5f * MM
            val secW = (contentW - 5f * MM) / 2f
            val secH = 14f * MM
            val tmplNames = mapOf("cornell" to "康乃爾筆記", "grid" to "5mm 方格", "ruled" to "橫線筆記", "dot" to "點陣草稿", "meeting" to "會議紀錄")
            sections.forEachIndexed { idx, sec ->
                val r = idx / 2
                val col = idx % 2
                val left = marginL + col * (secW + 5f * MM)
                val top = y + r * (secH + 3.5f * MM)
                val rect = RectF(left, top, left + secW, top + secH)
                c.drawRoundRect(rect, 2f * MM, 2f * MM, makeFillPaint(C_WHITE))
                c.drawRoundRect(rect, 2f * MM, 2f * MM, makeStrokePaint(C_DARK, 0.8f))
                c.drawText("${idx + 1}. ${sec.name}", left + 4f * MM, top + 6.5f * MM, makeTextPaint(11f, C_BLACK, bold = true))
                val tl = tmplNames[sec.template] ?: sec.template
                c.drawText("模板：$tl ｜ 共 ${sec.pages} 頁", left + 4f * MM, rect.bottom - 3f * MM, makeTextPaint(8.5f, C_MID))
                addLink(rect, "sec_${idx}_index")
            }
            val secRows = (sections.size + 1) / 2
            y += secRows * secH + maxOf(0, secRows - 1) * 3.5f * MM + 10f * MM

            if (PAGE_H - marginB - y > 26f * MM) {
                c.drawText("$year 年度核心目標 / 備忘", marginL, y, makeTextPaint(12f, C_BLACK, bold = true))
                val box = RectF(marginL, y + 3.5f * MM, contentR, PAGE_H - marginB)
                c.drawRect(box, makeStrokePaint(C_DARK, 0.7f))
                drawRuledLines(c, RectF(box.left + 4f * MM, box.top, box.right - 4f * MM, box.bottom - 2f * MM), 8.5f * MM)
            }
        }

        // -------------------- 2. 12 Monthly Calendar Pages --------------------
        for (month in 1..12) {
            withNewPage("month_$month", "$year 年 ${MONTH_ZH[month - 1]}") { c ->
                drawRightTabs(c, "month_$month")
                val barBottom = drawMonthStrip(c, activeMonth = month)
                val titleY = barBottom + 9.5f * MM
                c.drawText("$year 年 ${MONTH_ZH[month - 1]}", marginL, titleY, makeTextPaint(17.5f, C_BLACK, bold = true))
                c.drawText(MONTH_EN[month - 1], marginL + 44f * MM, titleY, makeTextPaint(11f, C_MID))

                if (month > 1) {
                    c.drawText("◀ 上個月", contentR - 22f * MM, titleY, makeTextPaint(9.5f, C_DARK, align = Paint.Align.RIGHT))
                    addLink(RectF(contentR - 44f * MM, titleY - 6f * MM, contentR - 21f * MM, titleY + 2f * MM), "month_${month - 1}")
                }
                if (month < 12) {
                    c.drawText("下個月 ▶", contentR, titleY, makeTextPaint(9.5f, C_DARK, align = Paint.Align.RIGHT))
                    addLink(RectF(contentR - 20f * MM, titleY - 6f * MM, contentR, titleY + 2f * MM), "month_${month + 1}")
                }

                val monthWeeks = buildMonthWeeks(year, month)
                val gridTop = titleY + 4.5f * MM
                val memoH = 46f * MM
                val gridBottom = PAGE_H - marginB - memoH - 7f * MM
                val headerH = 7.5f * MM
                val wkColW = 11f * MM
                val dayColW = (contentW - wkColW) / 7f
                val rowH = (gridBottom - gridTop - headerH) / monthWeeks.size

                // Calendar Header
                val hdrRect = RectF(marginL, gridTop, contentR, gridTop + headerH)
                c.drawRect(hdrRect, makeFillPaint(C_FILL))
                c.drawRect(hdrRect, makeStrokePaint(C_DARK, 0.6f))
                val htp = makeTextPaint(9f, C_BLACK, bold = true, align = Paint.Align.CENTER)
                c.drawText("週次", marginL + wkColW / 2f, gridTop + 5.2f * MM, htp)
                WEEKDAYS_ZH.forEachIndexed { dIdx, wd ->
                    c.drawText(wd, marginL + wkColW + dIdx * dayColW + dayColW / 2f, gridTop + 5.2f * MM, htp)
                }

                monthWeeks.forEachIndexed { rIdx, rowDates ->
                    val top = gridTop + headerH + rIdx * rowH
                    val wkRect = RectF(marginL, top, marginL + wkColW, top + rowH)
                    c.drawRect(wkRect, makeFillPaint(C_FILL))
                    c.drawRect(wkRect, makeStrokePaint(C_LINE, 0.5f))
                    val wNum = mondayToWeek[rowDates[0]]
                    if (wNum != null) {
                        c.drawText("W${"%02d".format(wNum)}", wkRect.centerX(), wkRect.centerY() - 1f, makeTextPaint(9f, C_BLACK, bold = true, align = Paint.Align.CENTER))
                        c.drawText("週計畫", wkRect.centerX(), wkRect.centerY() + 10f, makeTextPaint(7f, C_MID, align = Paint.Align.CENTER))
                        addLink(wkRect, "week_$wNum")
                    }

                    rowDates.forEachIndexed { dIdx, dt ->
                        val dx = marginL + wkColW + dIdx * dayColW
                        val cell = RectF(dx, top, dx + dayColW, top + rowH)
                        c.drawRect(cell, makeStrokePaint(C_LINE, 0.5f))
                        val inMonth = dt.monthValue == month
                        c.drawText(
                            dt.dayOfMonth.toString(),
                            dx + 2f * MM,
                            top + 5f * MM,
                            makeTextPaint(9.5f, if (inMonth) C_BLACK else C_LINE, bold = inMonth)
                        )
                    }
                }

                val memoTop = PAGE_H - marginB - memoH
                c.drawText("本月重點與備忘（點擊左側 W01~W53 可跳轉至週計畫）", marginL, memoTop - 2f * MM, makeTextPaint(9.5f, C_BLACK, bold = true))
                val memoBox = RectF(marginL, memoTop, contentR, PAGE_H - marginB)
                c.drawRect(memoBox, makeStrokePaint(C_DARK, 0.6f))
                drawRuledLines(c, RectF(memoBox.left + 3f * MM, memoBox.top, memoBox.right - 3f * MM, memoBox.bottom - 2f * MM), 7.5f * MM)
            }
        }

        // -------------------- 3. Weekly Planner Pages --------------------
        val mdFmt = DateTimeFormatter.ofPattern("MM/dd")
        val ymdFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd")
        weeks.forEach { wk ->
            val thu = wk.monday.plusDays(3)
            val parentMonth = if (thu.year == year) thu.monthValue else if (wk.index == 1) 1 else 12
            val outline = if (wk.index == 1) "週計畫 ($year W01–W${"%02d".format(weeks.size)})" else null

            withNewPage("week_${wk.index}", outline) { c ->
                drawRightTabs(c, "week_${wk.index}")
                val barBottom = drawMonthStrip(c, activeMonth = parentMonth)
                val titleY = barBottom + 9f * MM
                c.drawText(
                    "第 ${"%02d".format(wk.index)} 週  ${wk.monday.format(ymdFmt)} – ${wk.sunday.format(mdFmt)}",
                    marginL,
                    titleY,
                    makeTextPaint(14.5f, C_BLACK, bold = true)
                )

                val backX = contentR - 64f * MM
                c.drawText("▲ 回${parentMonth}月曆", backX, titleY, makeTextPaint(9f, C_DARK))
                addLink(RectF(backX - 1f * MM, titleY - 6f * MM, backX + 21f * MM, titleY + 2f * MM), "month_$parentMonth")

                if (wk.index > 1) {
                    val px = contentR - 40f * MM
                    c.drawText("◀ 上一週", px, titleY, makeTextPaint(9f, C_DARK))
                    addLink(RectF(px - 1f * MM, titleY - 6f * MM, px + 19f * MM, titleY + 2f * MM), "week_${wk.index - 1}")
                }
                if (wk.index < weeks.size) {
                    val nx = contentR - 18f * MM
                    c.drawText("下一週 ▶", nx, titleY, makeTextPaint(9f, C_DARK))
                    addLink(RectF(nx - 1f * MM, titleY - 6f * MM, contentR + 1f * MM, titleY + 2f * MM), "week_${wk.index + 1}")
                }

                val bodyTop = titleY + 4.5f * MM
                val bodyH = PAGE_H - marginB - bodyTop
                val leftW = contentW * 0.64f
                val gap = 4f * MM
                val rightX = marginL + leftW + gap
                val rightW = contentW - leftW - gap

                val dayH = bodyH / 7f
                val hdrW = 22f * MM
                for (d in 0 until 7) {
                    val dt = wk.monday.plusDays(d.toLong())
                    val top = bodyTop + d * dayH
                    val box = RectF(marginL, top, marginL + leftW, top + dayH)
                    c.drawRect(box, makeStrokePaint(C_DARK, 0.6f))
                    val lblBox = RectF(marginL, top, marginL + hdrW, top + dayH)
                    c.drawRect(lblBox, makeFillPaint(C_FILL))
                    c.drawRect(lblBox, makeStrokePaint(C_DARK, 0.6f))
                    c.drawText(WEEKDAYS_ZH[d], lblBox.centerX(), top + 9f * MM, makeTextPaint(10f, C_BLACK, bold = true, align = Paint.Align.CENTER))
                    c.drawText(dt.format(mdFmt), lblBox.centerX(), top + 15f * MM, makeTextPaint(9.5f, C_BLACK, align = Paint.Align.CENTER))

                    val ruleP = makeStrokePaint(C_GRID, 0.35f)
                    for (rl in 1..4) {
                        val ly = top + rl * (dayH / 5f)
                        c.drawLine(marginL + hdrW + 2f * MM, ly, marginL + leftW - 2f * MM, ly, ruleP)
                    }
                }

                // Right column: Top Tasks + Dot Review
                val prioH = bodyH * 0.34f
                val prioHdr = RectF(rightX, bodyTop, rightX + rightW, bodyTop + 7.5f * MM)
                c.drawRect(prioHdr, makeFillPaint(C_FILL))
                c.drawRect(prioHdr, makeStrokePaint(C_DARK, 0.6f))
                c.drawText("本週核心待辦 (Top Tasks)", rightX + 3f * MM, bodyTop + 5.2f * MM, makeTextPaint(9.5f, C_BLACK, bold = true))
                val prioBox = RectF(rightX, prioHdr.bottom, rightX + rightW, bodyTop + prioH)
                c.drawRect(prioBox, makeStrokePaint(C_DARK, 0.6f))

                var cy = prioHdr.bottom + 6f * MM
                while (cy < prioBox.bottom - 3f * MM) {
                    c.drawRect(rightX + 3f * MM, cy - 2.8f * MM, rightX + 6.2f * MM, cy + 0.4f * MM, makeStrokePaint(C_MID, 0.5f))
                    c.drawLine(rightX + 8f * MM, cy + 0.4f * MM, rightX + rightW - 3f * MM, cy + 0.4f * MM, makeStrokePaint(C_GRID, 0.35f))
                    cy += 8f * MM
                }

                val noteTop = prioBox.bottom + 4f * MM
                val noteHdr = RectF(rightX, noteTop, rightX + rightW, noteTop + 7.5f * MM)
                c.drawRect(noteHdr, makeFillPaint(C_FILL))
                c.drawRect(noteHdr, makeStrokePaint(C_DARK, 0.6f))
                c.drawText("本週筆記與回顧", rightX + 3f * MM, noteTop + 5.2f * MM, makeTextPaint(9.5f, C_BLACK, bold = true))
                val noteBox = RectF(rightX, noteHdr.bottom, rightX + rightW, PAGE_H - marginB)
                c.drawRect(noteBox, makeStrokePaint(C_DARK, 0.6f))
                drawDotGrid(c, RectF(noteBox.left + 2f * MM, noteBox.top + 1f * MM, noteBox.right - 2f * MM, noteBox.bottom - 2f * MM))
            }
        }

        // -------------------- 4. Custom Topic Sections --------------------
        sections.forEachIndexed { sIdx, sec ->
            val idxDest = "sec_${sIdx}_index"
            val pages = sec.pages.coerceIn(1, 30)
            withNewPage(idxDest, "分頁 ${sIdx + 1}：${sec.name}") { c ->
                drawRightTabs(c, idxDest)
                val titleY = marginT + 8f * MM
                c.drawText("${sec.name} — 目錄索引", marginL, titleY, makeTextPaint(17.5f, C_BLACK, bold = true))
                c.drawText("共 $pages 頁｜點擊頁碼直接跳轉", contentR, titleY, makeTextPaint(9.5f, C_MID, align = Paint.Align.RIGHT))
                c.drawLine(marginL, titleY + 4f * MM, contentR, titleY + 4f * MM, makeStrokePaint(C_BLACK, 1.2f))

                val rowH = 10.5f * MM
                val startY = titleY + 8f * MM
                val perCol = ((PAGE_H - marginB - startY) / rowH).toInt().coerceAtLeast(1)
                val twoCols = pages > perCol
                val colW = if (twoCols) (contentW - 5f * MM) / 2f else contentW
                val btnW = 18f * MM

                for (p in 1..pages) {
                    val col = if (twoCols && p > perCol) 1 else 0
                    val row = if (col == 0) p - 1 else p - 1 - perCol
                    if (row >= perCol) break
                    val rx = marginL + col * (colW + 5f * MM)
                    val ry = startY + row * rowH
                    val btn = RectF(rx, ry + 1.2f * MM, rx + btnW, ry + rowH - 1.2f * MM)
                    c.drawRoundRect(btn, 1.5f * MM, 1.5f * MM, makeFillPaint(C_FILL))
                    c.drawRoundRect(btn, 1.5f * MM, 1.5f * MM, makeStrokePaint(C_DARK, 0.5f))
                    c.drawText("P.${"%02d".format(p)}", btn.centerX(), btn.centerY() + 3.2f, makeTextPaint(9.5f, C_BLACK, bold = true, align = Paint.Align.CENTER))
                    addLink(RectF(rx, ry, rx + btnW + 4f * MM, ry + rowH), "sec_${sIdx}_p$p")

                    c.drawLine(rx + btnW + 3f * MM, ry + rowH - 2f * MM, rx + colW, ry + rowH - 2f * MM, makeStrokePaint(C_LINE, 0.5f))
                    c.drawText("日期：____/____", rx + colW - 1f * MM, ry + rowH - 3.5f * MM, makeTextPaint(8f, C_LINE, align = Paint.Align.RIGHT))
                }
            }

            for (p in 1..pages) {
                val pDest = "sec_${sIdx}_p$p"
                withNewPage(pDest) { c ->
                    drawRightTabs(c, pDest)
                    val hdrY = marginT + 6f * MM
                    c.drawText("${sec.name}  |  P.${"%02d".format(p)} / ${"%02d".format(pages)}", marginL, hdrY, makeTextPaint(13f, C_BLACK, bold = true))

                    val ix = contentR - 58f * MM
                    c.drawText("▲ 回目錄", ix, hdrY, makeTextPaint(9f, C_DARK))
                    addLink(RectF(ix - 1f * MM, hdrY - 6f * MM, ix + 16f * MM, hdrY + 2f * MM), idxDest)

                    if (p > 1) {
                        val px = contentR - 39f * MM
                        c.drawText("◀ 上一頁", px, hdrY, makeTextPaint(9f, C_DARK))
                        addLink(RectF(px - 1f * MM, hdrY - 6f * MM, px + 18f * MM, hdrY + 2f * MM), "sec_${sIdx}_p${p - 1}")
                    }
                    if (p < pages) {
                        val nx = contentR - 18f * MM
                        c.drawText("下一頁 ▶", nx, hdrY, makeTextPaint(9f, C_DARK))
                        addLink(RectF(nx - 1f * MM, hdrY - 6f * MM, contentR + 1f * MM, hdrY + 2f * MM), "sec_${sIdx}_p${p + 1}")
                    }

                    val stripY = hdrY + 7.5f * MM
                    c.drawLine(marginL, stripY, contentR, stripY, makeStrokePaint(C_LINE, 0.5f))
                    c.drawText("主題：", marginL, stripY - 2f * MM, makeTextPaint(8.5f, C_MID))
                    c.drawText("日期：        /        /", contentR - 10f * MM, stripY - 2f * MM, makeTextPaint(8.5f, C_MID, align = Paint.Align.RIGHT))

                    val body = RectF(marginL, stripY + 2.5f * MM, contentR, PAGE_H - marginB)
                    drawTemplateBody(c, sec.template, body, ::makeStrokePaint, ::makeFillPaint, ::makeTextPaint, ::drawRuledLines, ::drawSquareGrid, ::drawDotGrid)
                }
            }
        }

        // Write Stage 1 vector PDF bytes
        val stage1Out = ByteArrayOutputStream()
        pdf.writeTo(stage1Out)
        pdf.close()

        // -------------------- Stage 2: Inject GoTo Hyperlinks + Outline via PDFBox --------------------
        val finalOut = ByteArrayOutputStream()
        PDDocument.load(stage1Out.toByteArray()).use { pdDoc ->
            val invisibleBorder = PDBorderStyleDictionary().apply { width = 0f }
            var addedLinks = 0
            for (spec in links) {
                val targetIdx = destToPageIndex[spec.targetDest] ?: continue
                if (spec.pageIndex !in 0 until pdDoc.numberOfPages || targetIdx !in 0 until pdDoc.numberOfPages) continue
                val srcPage = pdDoc.getPage(spec.pageIndex)
                val targetPage = pdDoc.getPage(targetIdx)

                val dest = PDPageXYZDestination().apply {
                    page = targetPage
                    top = PAGE_H
                }
                val action = PDActionGoTo().apply { destination = dest }
                val linkAnnot = PDAnnotationLink().apply {
                    this.action = action
                    borderStyle = invisibleBorder
                    // Convert Canvas top-left RectF to PDF bottom-left PDRectangle
                    val pdfBottom = PAGE_H - spec.rect.bottom
                    val pdfHeight = spec.rect.bottom - spec.rect.top
                    rectangle = PDRectangle(spec.rect.left, pdfBottom, spec.rect.width(), pdfHeight)
                }
                srcPage.annotations.add(linkAnnot)
                addedLinks++
            }

            // Add PDF Outline / Table of Contents
            val outline = PDDocumentOutline()
            for (itemSpec in outlines) {
                val targetIdx = destToPageIndex[itemSpec.dest] ?: continue
                val dest = PDPageXYZDestination().apply {
                    page = pdDoc.getPage(targetIdx)
                    top = PAGE_H
                }
                val item = PDOutlineItem().apply {
                    this.title = itemSpec.title
                    destination = dest
                }
                outline.addLast(item)
            }
            pdDoc.documentCatalog.documentOutline = outline
            pdDoc.save(finalOut)

            GeneratedNotebook(
                fileName = "Quaderno_A4_${year}_Hyperlinked_Notebook.pdf",
                pageCount = pdDoc.numberOfPages,
                linkCount = addedLinks,
                pdfBytes = finalOut.toByteArray()
            )
        }
    }

    private fun drawTemplateBody(
        c: Canvas,
        template: String,
        body: RectF,
        stroke: (Int, Float) -> Paint,
        fill: (Int) -> Paint,
        text: (Float, Int, Boolean, Paint.Align) -> Paint,
        drawRuled: (Canvas, RectF, Float) -> Unit,
        drawGrid: (Canvas, RectF, Float) -> Unit,
        drawDot: (Canvas, RectF, Float) -> Unit
    ) {
        when (template.lowercase()) {
            "cornell" -> {
                val sumH = body.height() * 0.19f
                val cueW = body.width() * 0.28f
                val sumTop = body.bottom - sumH
                val cueRight = body.left + cueW
                c.drawRect(body, stroke(C_DARK, 0.8f))
                c.drawLine(body.left, sumTop, body.right, sumTop, stroke(C_DARK, 0.8f))
                c.drawLine(cueRight, body.top, cueRight, sumTop, stroke(C_DARK, 0.8f))

                val lblP = text(8.5f, C_MID, true, Paint.Align.LEFT)
                c.drawText("關鍵字 / 問題 (Cues)", body.left + 2.5f * MM, body.top + 4.5f * MM, lblP)
                c.drawText("筆記主區 (Notes)", cueRight + 2.5f * MM, body.top + 4.5f * MM, lblP)
                c.drawText("本頁總結 (Summary)", body.left + 2.5f * MM, sumTop + 4.5f * MM, lblP)

                drawRuled(c, RectF(body.left + 2f * MM, body.top + 5.5f * MM, cueRight - 2f * MM, sumTop - 1f * MM), 8f * MM)
                drawRuled(c, RectF(cueRight + 2f * MM, body.top + 5.5f * MM, body.right - 2f * MM, sumTop - 1f * MM), 8f * MM)
                drawRuled(c, RectF(body.left + 2f * MM, sumTop + 5.5f * MM, body.right - 2f * MM, body.bottom - 1f * MM), 8f * MM)
            }
            "grid" -> {
                c.drawRect(body, stroke(C_DARK, 0.6f))
                drawGrid(c, body, 5f * MM)
            }
            "dot" -> {
                c.drawRect(body, stroke(C_DARK, 0.6f))
                drawDot(c, RectF(body.left + 2f * MM, body.top + 2f * MM, body.right - 2f * MM, body.bottom - 2f * MM), 5f * MM)
            }
            "meeting" -> {
                val metaH = 24f * MM
                val meta = RectF(body.left, body.top, body.right, body.top + metaH)
                c.drawRect(meta, stroke(C_DARK, 0.7f))
                c.drawLine(meta.left, meta.top + 12f * MM, meta.right, meta.top + 12f * MM, stroke(C_DARK, 0.7f))
                val splitX = meta.left + meta.width() * 0.62f
                c.drawLine(splitX, meta.top, splitX, meta.top + 12f * MM, stroke(C_DARK, 0.7f))

                val lblP = text(8.5f, C_MID, true, Paint.Align.LEFT)
                c.drawText("會議主題：", meta.left + 2.5f * MM, meta.top + 5f * MM, lblP)
                c.drawText("日期 / 時間：", splitX + 2.5f * MM, meta.top + 5f * MM, lblP)
                c.drawText("與會人員：", meta.left + 2.5f * MM, meta.top + 17f * MM, lblP)

                val mainTop = meta.bottom + 3f * MM
                val actW = body.width() * 0.34f
                val discW = body.width() - actW - 3f * MM
                val discHdr = RectF(body.left, mainTop, body.left + discW, mainTop + 7f * MM)
                val actHdr = RectF(discHdr.right + 3f * MM, mainTop, body.right, mainTop + 7f * MM)

                c.drawRect(discHdr, fill(C_FILL))
                c.drawRect(discHdr, stroke(C_DARK, 0.6f))
                c.drawRect(actHdr, fill(C_FILL))
                c.drawRect(actHdr, stroke(C_DARK, 0.6f))

                val hp = text(9f, C_BLACK, true, Paint.Align.LEFT)
                c.drawText("議程與討論紀錄", discHdr.left + 2.5f * MM, discHdr.top + 5f * MM, hp)
                c.drawText("行動項目 (Action / 負責人)", actHdr.left + 2.5f * MM, actHdr.top + 5f * MM, hp)

                val discBox = RectF(discHdr.left, discHdr.bottom, discHdr.right, body.bottom)
                val actBox = RectF(actHdr.left, actHdr.bottom, actHdr.right, body.bottom)
                c.drawRect(discBox, stroke(C_DARK, 0.6f))
                c.drawRect(actBox, stroke(C_DARK, 0.6f))
                drawRuled(c, RectF(discBox.left + 2f * MM, discBox.top, discBox.right - 2f * MM, discBox.bottom - 2f * MM), 8f * MM)

                var cy = actBox.top + 7f * MM
                while (cy < actBox.bottom - 4f * MM) {
                    c.drawRect(actBox.left + 2.5f * MM, cy - 2.8f * MM, actBox.left + 5.7f * MM, cy + 0.4f * MM, stroke(C_MID, 0.5f))
                    c.drawLine(actBox.left + 7f * MM, cy + 0.4f * MM, actBox.right - 2.5f * MM, cy + 0.4f * MM, stroke(C_GRID, 0.35f))
                    cy += 9f * MM
                }
            }
            else -> {
                c.drawRect(body, stroke(C_DARK, 0.6f))
                drawRuled(c, RectF(body.left + 2f * MM, body.top, body.right - 2f * MM, body.bottom - 2f * MM), 8f * MM)
            }
        }
    }

    private fun buildYearWeeks(year: Int): List<WeekSpan> {
        val jan1 = LocalDate.of(year, 1, 1)
        val dec31 = LocalDate.of(year, 12, 31)
        var cur = jan1.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val out = mutableListOf<WeekSpan>()
        var idx = 1
        while (!cur.isAfter(dec31)) {
            out.add(WeekSpan(idx, cur, cur.plusDays(6)))
            cur = cur.plusDays(7)
            idx++
        }
        return out
    }

    private fun buildMonthWeeks(year: Int, month: Int): List<List<LocalDate>> {
        val first = LocalDate.of(year, month, 1)
        val last = first.withDayOfMonth(first.lengthOfMonth())
        var cur = first.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val rows = mutableListOf<List<LocalDate>>()
        while (!cur.isAfter(last)) {
            rows.add((0L..6L).map { cur.plusDays(it) })
            cur = cur.plusDays(7)
        }
        return rows
    }
}
