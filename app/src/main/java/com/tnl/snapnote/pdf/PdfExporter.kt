package com.tnl.snapnote.pdf

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.tnl.snapnote.data.Entry
import com.tnl.snapnote.data.NoteCard
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Notebook
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.render.AnnotationRenderer
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Xuất PDF khổ A4 (595 × 842 pt).
 * Ảnh dọc: ảnh bên trái, mô tả bên phải. Ảnh ngang: ảnh ở trên, mô tả ở dưới. 2 ảnh/trang.
 */
class PdfExporter(private val nb: Notebook) {

    data class Options(
        val coverAndToc: Boolean = true,
        val timestamps: Boolean = true,
        val maxImageDim: Int = 1400,
    )

    companion object {
        const val PW = 595
        const val PH = 842
        private const val M = 36f
        private const val TOC_FIRST = 26
        private const val TOC_NEXT = 44
        val BRAND = Color.parseColor("#0F5C63")
        val RED = Color.parseColor("#D92D20")
        val INK = Color.parseColor("#1C2430")
        val MUTED = Color.parseColor("#4A5565")
        val LINE = Color.parseColor("#DAD7D0")
    }

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault())

    /** Số trang dự kiến (để hiện trước khi xuất). */
    fun estimatePages(cards: List<NoteCard>, opts: Options): Int =
        tocPageCount(cards, opts) + cards.sumOf { Pagination.pageCount(nb.entriesOf(it.id)) }

    private fun tocLines(cards: List<NoteCard>): Int = cards.map { it.topicId }.distinct().size + cards.size

    private fun tocPageCount(cards: List<NoteCard>, opts: Options): Int {
        if (!opts.coverAndToc) return 0
        val lines = tocLines(cards)
        return if (lines <= TOC_FIRST) 1 else 1 + ceil((lines - TOC_FIRST) / TOC_NEXT.toDouble()).toInt()
    }

    fun export(cards: List<NoteCard>, opts: Options, out: File, progress: (Int, Int) -> Unit) {
        val tocPages = tocPageCount(cards, opts)
        val layouts = cards.associate { it.id to Pagination.layout(nb.entriesOf(it.id)) }
        val total = tocPages + layouts.values.sumOf { it.size }
        val startPage = HashMap<String, Int>()
        var p = tocPages + 1
        for (c in cards) { startPage[c.id] = p; p += layouts[c.id]!!.size }

        val doc = PdfDocument()
        var pageNo = 0
        try {
            // ---- Bìa + mục lục ----
            if (opts.coverAndToc) {
                val rows = ArrayList<Pair<String, String?>>() // (text, pageLabel) – pageLabel null = tiêu đề chủ đề
                cards.groupBy { it.topicId }.forEach { (topicId, cs) ->
                    rows += (nb.topic(topicId)?.name ?: "Chủ đề") to null
                    cs.forEach { c -> rows += c.title to startPage[c.id].toString() }
                }
                var idx = 0
                for (tp in 0 until tocPages) {
                    pageNo++
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(PW, PH, pageNo).create())
                    val cv = page.canvas
                    var y = M + 10f
                    if (tp == 0) {
                        val big = paint(26f, INK, bold = true)
                        cv.drawText("TNL SnapNote", M, y + 30f, big)
                        y += 52f
                        cv.drawText("Xuất ngày ${dateFmt.format(Date())} · ${cards.size} thẻ · $total trang", M, y, paint(10f, MUTED))
                        y += 16f
                        cv.drawRect(M, y, PW - M, y + 2f, Paint().apply { color = BRAND })
                        y += 30f
                        cv.drawText("Mục lục", M, y, paint(15f, INK, bold = true))
                        y += 24f
                    } else {
                        cv.drawText("Mục lục (tiếp)", M, y + 14f, paint(13f, INK, bold = true))
                        y += 40f
                    }
                    val cap = if (tp == 0) TOC_FIRST else TOC_NEXT
                    var n = 0
                    while (idx < rows.size && n < cap) {
                        val (text, pg) = rows[idx]
                        if (pg == null) {
                            y += 6f
                            cv.drawText(ellipsize(text, paint(12f, BRAND, bold = true), PW - 2 * M), M, y, paint(12f, BRAND, bold = true))
                        } else {
                            val tpnt = paint(11f, INK)
                            val pw = tpnt.measureText(pg)
                            val label = ellipsize(text, tpnt, PW - 2 * M - 60f)
                            cv.drawText(label, M + 14f, y, tpnt)
                            val lw = tpnt.measureText(label)
                            val dots = paint(11f, LINE)
                            var dx = M + 14f + lw + 6f
                            while (dx < PW - M - pw - 8f) { cv.drawText(".", dx, y, dots); dx += 4f }
                            cv.drawText(pg, PW - M - pw, y, tpnt)
                        }
                        y += 17f
                        idx++; n++
                    }
                    footer(cv, pageNo, total)
                    doc.finishPage(page)
                }
            }

            // ---- Trang nội dung ----
            var done = 0
            for (c in cards) {
                val topicName = nb.topic(c.topicId)?.name ?: ""
                val pages = layouts[c.id]!!
                val all = nb.entriesOf(c.id)
                pages.forEachIndexed { pi, list ->
                    pageNo++
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(PW, PH, pageNo).create())
                    val cv = page.canvas
                    header(cv, topicName, c.title, pi + 1, pages.size)
                    val top = M + 52f
                    val bottom = PH - M - 18f
                    if (list.size == 1 && Pagination.isFullPage(list[0])) {
                        drawEntry(cv, list[0], all.indexOf(list[0]) + 1, RectF(M, top, PW - M, bottom), opts, full = true)
                    } else {
                        val gap = 18f
                        val slotH = (bottom - top - gap) / 2f
                        list.forEachIndexed { si, e ->
                            val t = top + si * (slotH + gap)
                            drawEntry(cv, e, all.indexOf(e) + 1, RectF(M, t, PW - M, t + slotH), opts, full = false)
                        }
                        if (list.size == 2) {
                            val ly = top + slotH + gap / 2f
                            cv.drawLine(M, ly, PW - M, ly, Paint().apply { color = Color.parseColor("#EEECE7"); strokeWidth = 1f })
                        }
                    }
                    footer(cv, pageNo, total)
                    doc.finishPage(page)
                    done++
                    progress(done, total - tocPages)
                }
            }
            FileOutputStream(out).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
    }

    private fun header(cv: Canvas, topic: String, title: String, page: Int, pages: Int) {
        val small = paint(8.5f, MUTED).apply { letterSpacing = 0.06f }
        cv.drawText(ellipsize(topic.uppercase(Locale.getDefault()), small, PW - 2 * M - 80f), M, M + 10f, small)
        val t = paint(14f, INK, bold = true)
        cv.drawText(ellipsize(title, t, PW - 2 * M - 80f), M, M + 30f, t)
        val r = paint(9.5f, MUTED)
        val s = "Trang $page / $pages"
        cv.drawText(s, PW - M - r.measureText(s), M + 30f, r)
        cv.drawRect(M, M + 38f, PW - M, M + 39.5f, Paint().apply { color = BRAND })
    }

    private fun footer(cv: Canvas, page: Int, total: Int) {
        val f = paint(7.5f, MUTED)
        cv.drawText("TNL SnapNote", M, PH - M + 6f, f)
        val s = "$page / $total"
        cv.drawText(s, PW - M - f.measureText(s), PH - M + 6f, f)
    }

    private fun drawEntry(cv: Canvas, e: Entry, index: Int, slot: RectF, opts: Options, full: Boolean) {
        val bmp = AnnotationRenderer.renderFile(NoteRepository.imageFile(e.imageFile), e.annotations, opts.maxImageDim)
        val iw = (bmp?.width ?: e.width).coerceAtLeast(1).toFloat()
        val ih = (bmp?.height ?: e.height).coerceAtLeast(1).toFloat()
        val img: RectF
        val text: RectF
        if (ih >= iw) {
            // Ảnh dọc: ảnh trái – chữ phải
            var h = slot.height()
            var w = h * iw / ih
            val maxW = slot.width() * if (full) 0.5f else 0.42f
            if (w > maxW) { w = maxW; h = w * ih / iw }
            img = RectF(slot.left, slot.top, slot.left + w, slot.top + h)
            text = RectF(img.right + 16f, slot.top, slot.right, slot.bottom)
        } else {
            // Ảnh ngang: ảnh trên – chữ dưới
            val minText = if (full) 160f else 58f
            var w = slot.width()
            var h = w * ih / iw
            if (h > slot.height() - minText) { h = slot.height() - minText; w = h * iw / ih }
            val l = slot.left + (slot.width() - w) / 2f
            img = RectF(l, slot.top, l + w, slot.top + h)
            text = RectF(slot.left, img.bottom + 8f, slot.right, slot.bottom)
        }
        if (bmp != null) {
            cv.drawBitmap(bmp, null, img, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            bmp.recycle()
        } else {
            cv.drawRect(img, Paint().apply { color = Color.parseColor("#EEECE7") })
        }
        cv.drawRect(img, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = LINE; strokeWidth = 0.8f })

        // Tiêu đề ảnh + thời gian
        val tp = paint(11f, RED, bold = true)
        var y = text.top + 11f
        val label = "Ảnh $index"
        cv.drawText(label, text.left, y, tp)
        if (opts.timestamps) {
            val dp = paint(7.5f, MUTED)
            cv.drawText(dateFmt.format(Date(e.createdAt)), text.left + tp.measureText(label) + 8f, y, dp)
        }
        y += 6f

        // Mô tả – tự thu nhỏ chữ cho vừa ô
        if (e.description.isNotBlank()) {
            val width = max(40, text.width().toInt())
            val availH = text.bottom - y
            var size = 10.5f
            var layout: StaticLayout
            while (true) {
                layout = staticLayout(e.description, TextPaint(paint(size, INK)), width, Int.MAX_VALUE)
                if (layout.height <= availH || size <= 7f) break
                size -= 0.5f
            }
            if (layout.height > availH) {
                val lineH = layout.height / max(1, layout.lineCount)
                val maxLines = max(1, (availH / lineH).toInt())
                layout = staticLayout(e.description, TextPaint(paint(size, INK)), width, maxLines)
            }
            cv.save()
            cv.translate(text.left, y)
            layout.draw(cv)
            cv.restore()
        }
    }

    private fun staticLayout(s: String, p: TextPaint, width: Int, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(s, 0, s.length, p, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(1.5f, 1.15f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(if (maxLines == Int.MAX_VALUE) null else TextUtils.TruncateAt.END)
            .build()

    private fun paint(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun ellipsize(s: String, p: Paint, w: Float): String =
        TextUtils.ellipsize(s, TextPaint(p), w, TextUtils.TruncateAt.END).toString()

    @Suppress("unused")
    private fun clamp(v: Float, a: Float, b: Float) = min(max(v, a), b)
}
