package com.tnl.snapnote.desktop

import com.tnl.snapnote.data.Entry
import com.tnl.snapnote.data.NoteCard
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Notebook
import com.tnl.snapnote.data.Pagination
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.awt.Color
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

/**
 * Xuất PDF A4 giống bản Android: ảnh dọc trái / mô tả phải, ảnh ngang trên / mô tả dưới, 2 ảnh/trang.
 * Font Arial của Windows để hiện đúng tiếng Việt.
 */
class PdfExport(private val nb: Notebook) {

    data class Options(val coverAndToc: Boolean = true, val timestamps: Boolean = true, val maxImageDim: Int = 1400)

    companion object {
        private const val M = 36f
        private const val TOC_FIRST = 26
        private const val TOC_NEXT = 44
        val BRAND = Color(0x0F, 0x5C, 0x63)
        val RED = Color(0xD9, 0x2D, 0x20)
        val INK = Color(0x1C, 0x24, 0x30)
        val MUTED = Color(0x4A, 0x55, 0x65)
        val LINE = Color(0xDA, 0xD7, 0xD0)
        val SEP = Color(0xEE, 0xEC, 0xE7)
    }

    private val dateFmt = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale.getDefault())
    private val pw = PDRectangle.A4.width
    private val ph = PDRectangle.A4.height

    private lateinit var regular: PDFont
    private lateinit var bold: PDFont

    fun tocPageCount(cards: List<NoteCard>, opts: Options): Int {
        if (!opts.coverAndToc) return 0
        val lines = cards.map { it.topicId }.distinct().size + cards.size
        return if (lines <= TOC_FIRST) 1 else 1 + ceil((lines - TOC_FIRST) / TOC_NEXT.toDouble()).toInt()
    }

    fun estimatePages(cards: List<NoteCard>, opts: Options) =
        tocPageCount(cards, opts) + cards.sumOf { Pagination.pageCount(nb.entriesOf(it.id)) }

    private fun loadFonts(doc: PDDocument) {
        val dir = File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts")
        val r = File(dir, "arial.ttf")
        val b = File(dir, "arialbd.ttf")
        regular = if (r.exists()) PDType0Font.load(doc, r) else PDType1Font(Standard14Fonts.FontName.HELVETICA)
        bold = if (b.exists()) PDType0Font.load(doc, b) else if (r.exists()) regular else PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD)
    }

    /** Bỏ ký tự font không có (emoji…) để PDFBox không lỗi. */
    private fun safe(s: String, f: PDFont): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            i += Character.charCount(cp)
            if (cp < 32) { sb.append(' '); continue }
            val ok = runCatching { f.encode(ch); true }.getOrDefault(false)
            sb.append(if (ok) ch else "?")
        }
        return sb.toString()
    }

    private fun width(f: PDFont, size: Float, s: String) = f.getStringWidth(safe(s, f)) / 1000f * size

    private fun PDPageContentStream.text(f: PDFont, size: Float, c: Color, x: Float, baselineTop: Float, s: String) {
        beginText()
        setFont(f, size)
        setNonStrokingColor(c)
        newLineAtOffset(x, ph - baselineTop)
        showText(safe(s, f))
        endText()
    }

    private fun PDPageContentStream.fillRect(c: Color, x: Float, top: Float, w: Float, h: Float) {
        setNonStrokingColor(c)
        addRect(x, ph - top - h, w, h)
        fill()
    }

    private fun PDPageContentStream.strokeRect(c: Color, lw: Float, x: Float, top: Float, w: Float, h: Float) {
        setStrokingColor(c)
        setLineWidth(lw)
        addRect(x, ph - top - h, w, h)
        stroke()
    }

    private fun PDPageContentStream.hline(c: Color, lw: Float, x1: Float, x2: Float, top: Float) {
        setStrokingColor(c)
        setLineWidth(lw)
        moveTo(x1, ph - top)
        lineTo(x2, ph - top)
        stroke()
    }

    private fun ellipsize(f: PDFont, size: Float, s: String, maxW: Float): String {
        if (width(f, size, s) <= maxW) return s
        var t = s
        while (t.isNotEmpty() && width(f, size, "$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }

    private fun wrap(f: PDFont, size: Float, text: String, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (para in text.split('\n')) {
            if (para.isBlank()) { out += ""; continue }
            var line = ""
            for (word in para.split(' ')) {
                val cand = if (line.isEmpty()) word else "$line $word"
                if (width(f, size, cand) <= maxW) { line = cand; continue }
                if (line.isNotEmpty()) out += line
                var w = word
                while (width(f, size, w) > maxW && w.length > 1) {
                    var k = w.length
                    while (k > 1 && width(f, size, w.substring(0, k)) > maxW) k--
                    out += w.substring(0, k)
                    w = w.substring(k)
                }
                line = w
            }
            out += line
        }
        return out
    }

    fun export(cards: List<NoteCard>, opts: Options, out: File, progress: (Int, Int) -> Unit) {
        PDDocument().use { doc ->
            loadFonts(doc)
            val tocPages = tocPageCount(cards, opts)
            val layouts = cards.associate { it.id to Pagination.layout(nb.entriesOf(it.id)) }
            val total = tocPages + layouts.values.sumOf { it.size }
            val startPage = HashMap<String, Int>()
            var p = tocPages + 1
            for (c in cards) { startPage[c.id] = p; p += layouts[c.id]!!.size }
            var pageNo = 0

            if (opts.coverAndToc) {
                val rows = ArrayList<Pair<String, String?>>()
                cards.groupBy { it.topicId }.forEach { (topicId, cs) ->
                    rows += (nb.topic(topicId)?.name ?: "Chủ đề") to null
                    cs.forEach { c -> rows += c.title to startPage[c.id].toString() }
                }
                var idx = 0
                for (tp in 0 until tocPages) {
                    pageNo++
                    val page = PDPage(PDRectangle.A4)
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { cs ->
                        var y = M + 10f
                        if (tp == 0) {
                            cs.text(bold, 26f, INK, M, y + 30f, "TNL SnapNote")
                            y += 52f
                            cs.text(regular, 10f, MUTED, M, y, "Xuất ngày ${dateFmt.format(Date())} · ${cards.size} thẻ · $total trang")
                            y += 16f
                            cs.fillRect(BRAND, M, y, pw - 2 * M, 2f)
                            y += 30f
                            cs.text(bold, 15f, INK, M, y, "Mục lục")
                            y += 24f
                        } else {
                            cs.text(bold, 13f, INK, M, y + 14f, "Mục lục (tiếp)")
                            y += 40f
                        }
                        val cap = if (tp == 0) TOC_FIRST else TOC_NEXT
                        var n = 0
                        while (idx < rows.size && n < cap) {
                            val (text, pg) = rows[idx]
                            if (pg == null) {
                                y += 6f
                                cs.text(bold, 12f, BRAND, M, y, ellipsize(bold, 12f, text, pw - 2 * M))
                            } else {
                                val pgW = width(regular, 11f, pg)
                                val label = ellipsize(regular, 11f, text, pw - 2 * M - 60f)
                                cs.text(regular, 11f, INK, M + 14f, y, label)
                                var dx = M + 14f + width(regular, 11f, label) + 6f
                                val dots = StringBuilder()
                                while (dx < pw - M - pgW - 8f) { dots.append('.'); dx += width(regular, 11f, ".") + 1.5f }
                                cs.text(regular, 11f, LINE, M + 14f + width(regular, 11f, label) + 6f, y, dots.toString())
                                cs.text(regular, 11f, INK, pw - M - pgW, y, pg)
                            }
                            y += 17f
                            idx++; n++
                        }
                        footer(cs, pageNo, total)
                    }
                }
            }

            var done = 0
            for (c in cards) {
                val topicName = nb.topic(c.topicId)?.name ?: ""
                val pages = layouts[c.id]!!
                val all = nb.entriesOf(c.id)
                pages.forEachIndexed { pi, list ->
                    pageNo++
                    val page = PDPage(PDRectangle.A4)
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { cs ->
                        header(cs, topicName, c.title, pi + 1, pages.size)
                        val top = M + 52f
                        val bottom = ph - M - 18f
                        if (list.size == 1 && Pagination.isFullPage(list[0])) {
                            drawEntry(doc, cs, list[0], all.indexOf(list[0]) + 1, M, top, pw - 2 * M, bottom - top, opts, true)
                        } else {
                            val gap = 18f
                            val slotH = (bottom - top - gap) / 2f
                            list.forEachIndexed { si, e ->
                                val t = top + si * (slotH + gap)
                                drawEntry(doc, cs, e, all.indexOf(e) + 1, M, t, pw - 2 * M, slotH, opts, false)
                            }
                            if (list.size == 2) cs.hline(SEP, 1f, M, pw - M, top + slotH + gap / 2f)
                        }
                        footer(cs, pageNo, total)
                    }
                    done++
                    progress(done, total - tocPages)
                }
            }
            doc.save(out)
        }
    }

    private fun header(cs: PDPageContentStream, topic: String, title: String, page: Int, pages: Int) {
        cs.text(regular, 8.5f, MUTED, M, M + 10f, ellipsize(regular, 8.5f, topic.uppercase(Locale.getDefault()), pw - 2 * M - 80f))
        cs.text(bold, 14f, INK, M, M + 30f, ellipsize(bold, 14f, title, pw - 2 * M - 80f))
        val s = "Trang $page / $pages"
        cs.text(regular, 9.5f, MUTED, pw - M - width(regular, 9.5f, s), M + 30f, s)
        cs.fillRect(BRAND, M, M + 38f, pw - 2 * M, 1.5f)
    }

    private fun footer(cs: PDPageContentStream, page: Int, total: Int) {
        cs.text(regular, 7.5f, MUTED, M, ph - M + 6f, "TNL SnapNote")
        val s = "$page / $total"
        cs.text(regular, 7.5f, MUTED, pw - M - width(regular, 7.5f, s), ph - M + 6f, s)
    }

    private fun drawEntry(
        doc: PDDocument, cs: PDPageContentStream, e: Entry, index: Int,
        sx: Float, sy: Float, sw: Float, sh: Float, opts: Options, full: Boolean,
    ) {
        val bmp = Render.renderFile(NoteRepository.imageFile(e.imageFile), e.annotations, opts.maxImageDim)
        val iw = (bmp?.width ?: e.width).coerceAtLeast(1).toFloat()
        val ih = (bmp?.height ?: e.height).coerceAtLeast(1).toFloat()
        val ix: Float; val iy: Float; var w: Float; var h: Float
        val tx: Float; val ty: Float; val tw: Float; val tb: Float
        if (ih >= iw) {
            h = sh; w = h * iw / ih
            val maxW = sw * if (full) 0.5f else 0.42f
            if (w > maxW) { w = maxW; h = w * ih / iw }
            ix = sx; iy = sy
            tx = sx + w + 16f; ty = sy; tw = sw - w - 16f; tb = sy + sh
        } else {
            val minText = if (full) 160f else 58f
            w = sw; h = w * ih / iw
            if (h > sh - minText) { h = sh - minText; w = h * iw / ih }
            ix = sx + (sw - w) / 2f; iy = sy
            tx = sx; ty = sy + h + 8f; tw = sw; tb = sy + sh
        }
        if (bmp != null) {
            val img = JPEGFactory.createFromImage(doc, bmp, 0.85f)
            cs.drawImage(img, ix, ph - iy - h, w, h)
        } else {
            cs.fillRect(SEP, ix, iy, w, h)
        }
        cs.strokeRect(LINE, 0.8f, ix, iy, w, h)

        var y = ty + 11f
        val label = "Ảnh $index"
        cs.text(bold, 11f, RED, tx, y, label)
        if (opts.timestamps) cs.text(regular, 7.5f, MUTED, tx + width(bold, 11f, label) + 8f, y, dateFmt.format(Date(e.createdAt)))
        y += 8f

        if (e.description.isNotBlank()) {
            val availH = tb - y
            var size = 10.5f
            var lines: List<String>
            while (true) {
                lines = wrap(regular, size, e.description, max(40f, tw))
                if (lines.size * size * 1.35f <= availH || size <= 7f) break
                size -= 0.5f
            }
            val lineH = size * 1.35f
            val maxLines = max(1, (availH / lineH).toInt())
            if (lines.size > maxLines) {
                lines = lines.take(maxLines).toMutableList().also {
                    it[it.lastIndex] = ellipsize(regular, size, it.last() + "…", tw)
                }
            }
            var by = y + size
            for (l in lines) { cs.text(regular, size, INK, tx, by, l); by += lineH }
        }
    }
}
