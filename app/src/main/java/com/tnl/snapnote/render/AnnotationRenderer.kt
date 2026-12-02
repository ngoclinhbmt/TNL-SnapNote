package com.tnl.snapnote.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.tnl.snapnote.data.AnnType
import com.tnl.snapnote.data.Annotation
import java.io.File
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Vẽ lớp đánh dấu lên Canvas Android. Dùng chung cho trình sửa, ảnh thu nhỏ và PDF. */
object AnnotationRenderer {

    fun draw(canvas: Canvas, anns: List<Annotation>, dst: RectF) {
        for (a in anns) drawOne(canvas, a, dst)
    }

    fun drawOne(canvas: Canvas, a: Annotation, dst: RectF) {
        val base = min(dst.width(), dst.height())
        fun x(v: Float) = dst.left + v * dst.width()
        fun y(v: Float) = dst.top + v * dst.height()
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = a.color
            strokeWidth = max(1f, a.strokeW * base)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val p = a.pts
        when (a.type) {
            AnnType.RECT, AnnType.OVAL -> {
                if (p.size < 4) return
                val r = RectF(min(x(p[0]), x(p[2])), min(y(p[1]), y(p[3])), max(x(p[0]), x(p[2])), max(y(p[1]), y(p[3])))
                if (a.type == AnnType.RECT) canvas.drawRoundRect(r, stroke.strokeWidth, stroke.strokeWidth, stroke)
                else canvas.drawOval(r, stroke)
            }
            AnnType.ARROW -> {
                if (p.size < 4) return
                val x1 = x(p[0]); val y1 = y(p[1]); val x2 = x(p[2]); val y2 = y(p[3])
                canvas.drawLine(x1, y1, x2, y2, stroke)
                val ang = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
                val head = max(stroke.strokeWidth * 4f, base * 0.035f)
                val a1 = ang + Math.PI * 0.82
                val a2 = ang - Math.PI * 0.82
                val path = Path().apply {
                    moveTo(x2, y2)
                    lineTo((x2 + head * cos(a1)).toFloat(), (y2 + head * sin(a1)).toFloat())
                    moveTo(x2, y2)
                    lineTo((x2 + head * cos(a2)).toFloat(), (y2 + head * sin(a2)).toFloat())
                }
                canvas.drawPath(path, stroke)
            }
            AnnType.PEN -> {
                if (p.size < 4) return
                val path = Path().apply {
                    moveTo(x(p[0]), y(p[1]))
                    var i = 2
                    while (i + 1 < p.size) { lineTo(x(p[i]), y(p[i + 1])); i += 2 }
                }
                canvas.drawPath(path, stroke)
            }
            AnnType.TEXT -> {
                if (p.size < 2 || a.text.isBlank()) return
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = a.color
                    textSize = max(8f, a.textSize * base)
                    isFakeBoldText = true
                }
                val lines = a.text.split('\n')
                val lineH = tp.fontSpacing
                val w = lines.maxOf { tp.measureText(it) }
                val pad = tp.textSize * 0.3f
                val left = x(p[0]); val top = y(p[1])
                val box = RectF(left, top, left + w + pad * 2, top + lineH * lines.size + pad * 2)
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 235 }
                canvas.drawRoundRect(box, pad, pad, bg)
                val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; color = a.color; strokeWidth = max(1f, tp.textSize * 0.08f)
                }
                canvas.drawRoundRect(box, pad, pad, border)
                var baseline = top + pad - tp.ascent()
                for (l in lines) { canvas.drawText(l, left + pad, baseline, tp); baseline += lineH }
            }
        }
    }

    /** Ảnh đã vẽ đánh dấu, thu nhỏ để cạnh dài nhất ≤ maxDim. */
    fun renderFile(file: File, anns: List<Annotation>, maxDim: Int): Bitmap? {
        val src = ImageUtils.decodeSampled(file, maxDim) ?: return null
        val bmp = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
        val c = Canvas(bmp)
        draw(c, anns, RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()))
        return bmp
    }
}

object ImageUtils {
    fun decodeSampled(file: File, maxDim: Int): Bitmap? {
        if (!file.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val b = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val longSide = max(b.width, b.height)
        if (longSide <= maxDim) return b
        val s = maxDim.toFloat() / longSide
        val scaled = Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
        if (scaled != b) b.recycle()
        return if (scaled.isMutable) scaled else scaled.copy(Bitmap.Config.ARGB_8888, true)
    }
}
