package com.tnl.snapnote.desktop

import com.tnl.snapnote.data.AnnType
import com.tnl.snapnote.data.Annotation
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Image
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Vẽ lớp đánh dấu bằng Java2D – cùng quy ước toạ độ chuẩn hoá với bản Android. */
object Render {

    fun hints(g: Graphics2D) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    }

    fun draw(g: Graphics2D, anns: List<Annotation>, dst: Rectangle2D.Float) {
        hints(g)
        for (a in anns) drawOne(g, a, dst)
    }

    private fun drawOne(g: Graphics2D, a: Annotation, dst: Rectangle2D.Float) {
        val base = min(dst.width, dst.height)
        fun x(v: Float) = dst.x + v * dst.width
        fun y(v: Float) = dst.y + v * dst.height
        val sw = max(1f, a.strokeW * base)
        g.color = Color(a.color, true)
        g.stroke = BasicStroke(sw, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val p = a.pts
        when (a.type) {
            AnnType.RECT, AnnType.OVAL -> {
                if (p.size < 4) return
                val l = min(x(p[0]), x(p[2])); val t = min(y(p[1]), y(p[3]))
                val w = kotlin.math.abs(x(p[2]) - x(p[0])); val h = kotlin.math.abs(y(p[3]) - y(p[1]))
                if (a.type == AnnType.RECT) g.draw(RoundRectangle2D.Float(l, t, w, h, sw * 2, sw * 2))
                else g.draw(Ellipse2D.Float(l, t, w, h))
            }
            AnnType.ARROW -> {
                if (p.size < 4) return
                val x1 = x(p[0]); val y1 = y(p[1]); val x2 = x(p[2]); val y2 = y(p[3])
                g.draw(Line2D.Float(x1, y1, x2, y2))
                val ang = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
                val head = max(sw * 4f, base * 0.035f)
                val a1 = ang + Math.PI * 0.82
                val a2 = ang - Math.PI * 0.82
                g.draw(Line2D.Float(x2, y2, (x2 + head * cos(a1)).toFloat(), (y2 + head * sin(a1)).toFloat()))
                g.draw(Line2D.Float(x2, y2, (x2 + head * cos(a2)).toFloat(), (y2 + head * sin(a2)).toFloat()))
            }
            AnnType.PEN -> {
                if (p.size < 4) return
                val path = Path2D.Float()
                path.moveTo(x(p[0]), y(p[1]))
                var i = 2
                while (i + 1 < p.size) { path.lineTo(x(p[i]), y(p[i + 1])); i += 2 }
                g.draw(path)
            }
            AnnType.NUMBER -> {
                if (p.size < 2) return
                val r = max(6f, a.textSize * base)
                val cx = x(p[0]); val cy = y(p[1])
                g.color = Color(a.color, true)
                g.fill(Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2))
                g.color = Color.WHITE
                g.stroke = BasicStroke(r * 0.12f)
                g.draw(Ellipse2D.Float(cx - r + r * 0.06f, cy - r + r * 0.06f, r * 2 - r * 0.12f, r * 2 - r * 0.12f))
                val c = Color(a.color, true)
                val light = c.red * 0.299 + c.green * 0.587 + c.blue * 0.114 > 186
                g.color = if (light) Color.BLACK else Color.WHITE
                g.font = Font("Arial", Font.BOLD, 12).deriveFont(r * (if (a.text.length > 1) 1.0f else 1.25f))
                val fm = g.fontMetrics
                g.drawString(a.text, cx - fm.stringWidth(a.text) / 2f, cy + (fm.ascent - fm.descent) / 2f)
            }
            AnnType.TEXT -> {
                if (p.size < 2 || a.text.isBlank()) return
                val size = max(8f, a.textSize * base)
                g.font = Font("Arial", Font.BOLD, 12).deriveFont(size)
                val fm = g.fontMetrics
                val lines = a.text.split('\n')
                val lineH = fm.height.toFloat()
                val w = lines.maxOf { fm.stringWidth(it) }.toFloat()
                val pad = size * 0.3f
                val left = x(p[0]); val top = y(p[1])
                val box = RoundRectangle2D.Float(left, top, w + pad * 2, lineH * lines.size + pad * 2, pad * 2, pad * 2)
                g.color = Color(255, 255, 255, 235)
                g.fill(box)
                g.color = Color(a.color, true)
                g.stroke = BasicStroke(max(1f, size * 0.08f))
                g.draw(box)
                var baseline = top + pad + fm.ascent
                for (l in lines) { g.drawString(l, left + pad, baseline); baseline += lineH }
            }
        }
    }

    fun toRgb(img: Image): BufferedImage {
        if (img is BufferedImage && img.type == BufferedImage.TYPE_INT_RGB) return img
        val w = img.getWidth(null); val h = img.getHeight(null)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.drawImage(img, 0, 0, null)
        g.dispose()
        return out
    }

    fun scaled(src: BufferedImage, maxDim: Int): BufferedImage {
        val long = max(src.width, src.height)
        if (long <= maxDim) return src
        val s = maxDim.toDouble() / long
        val w = (src.width * s).toInt().coerceAtLeast(1); val h = (src.height * s).toInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        hints(g)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return out
    }

    /** Ảnh + đánh dấu, cạnh dài ≤ maxDim. */
    fun renderFile(file: File, anns: List<Annotation>, maxDim: Int): BufferedImage? {
        val src = runCatching { ImageIO.read(file) }.getOrNull() ?: return null
        return compose(scaled(toRgb(src), maxDim), anns)
    }

    fun compose(base: BufferedImage, anns: List<Annotation>): BufferedImage {
        val out = BufferedImage(base.width, base.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.drawImage(base, 0, 0, null)
        draw(g, anns, Rectangle2D.Float(0f, 0f, base.width.toFloat(), base.height.toFloat()))
        g.dispose()
        return out
    }

    fun saveJpeg(img: BufferedImage, file: File, quality: Float = 0.92f) {
        val writer = ImageIO.getImageWritersByFormatName("jpg").next()
        val param = writer.defaultWriteParam.apply {
            compressionMode = ImageWriteParam.MODE_EXPLICIT
            compressionQuality = quality
        }
        val tmp = File(file.parentFile, file.name + ".part")
        ImageIO.createImageOutputStream(tmp).use { out ->
            writer.output = out
            writer.write(null, IIOImage(toRgb(img), null, null), param)
        }
        writer.dispose()
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}
