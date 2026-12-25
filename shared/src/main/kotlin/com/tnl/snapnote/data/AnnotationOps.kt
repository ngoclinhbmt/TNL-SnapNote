package com.tnl.snapnote.data

/** Thao tác trên lớp đánh dấu, dùng chung cho mọi nền tảng (toạ độ chuẩn hoá 0..1). */
object AnnotationOps {

    const val NUMBER_RADIUS = 0.035f

    /** Số tiếp theo cho công cụ đánh số. */
    fun nextNumber(list: List<Annotation>): Int = list.count { it.type == AnnType.NUMBER } + 1

    /** Đánh lại số 1, 2, 3… theo thứ tự đặt (sau khi xoá một số). */
    fun renumber(list: List<Annotation>): List<Annotation> {
        var n = 0
        return list.map { if (it.type == AnnType.NUMBER) it.copy(text = (++n).toString()) else it }
    }

    /** Dời cả nét đi (dx, dy), giữ trong khung ảnh. */
    fun move(a: Annotation, dx: Float, dy: Float): Annotation {
        val xs = a.pts.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = a.pts.filterIndexed { i, _ -> i % 2 == 1 }
        if (xs.isEmpty()) return a
        val cdx = dx.coerceIn(-xs.min(), 1f - xs.max())
        val cdy = dy.coerceIn(-ys.min(), 1f - ys.max())
        return a.copy(pts = a.pts.mapIndexed { i, v -> if (i % 2 == 0) v + cdx else v + cdy })
    }

    /** Đặt lại một điểm điều khiển (góc khung/oval, đầu mũi tên). index = chỉ số điểm (0 hoặc 1). */
    fun setPoint(a: Annotation, index: Int, x: Float, y: Float): Annotation {
        val p = a.pts.toMutableList()
        if (index * 2 + 1 >= p.size) return a
        p[index * 2] = x.coerceIn(0f, 1f)
        p[index * 2 + 1] = y.coerceIn(0f, 1f)
        return a.copy(pts = p)
    }

    /** Đổi màu / độ dày cho nét đang chọn. Chữ và số đổi cỡ theo độ dày. */
    fun restyle(a: Annotation, color: Int?, strokeW: Float?, strokeIndex: Int?): Annotation {
        var r = a
        if (color != null) r = r.copy(color = color)
        if (strokeW != null) r = r.copy(strokeW = strokeW)
        if (strokeIndex != null) {
            if (a.type == AnnType.TEXT) r = r.copy(textSize = 0.04f + strokeIndex * 0.008f)
            if (a.type == AnnType.NUMBER) r = r.copy(textSize = NUMBER_RADIUS * (0.75f + strokeIndex * 0.25f))
        }
        return r
    }
}
