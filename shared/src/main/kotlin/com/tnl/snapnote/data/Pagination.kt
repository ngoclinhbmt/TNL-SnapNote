package com.tnl.snapnote.data

/**
 * Dàn trang A4: mỗi trang 2 ô, mỗi ảnh (dọc hay ngang) chiếm 1 ô.
 * Ảnh có mô tả dài hơn LONG_DESC ký tự chiếm cả trang.
 */
object Pagination {
    const val MAX_PAGES = 100
    const val WARN_PAGES = 90
    const val LONG_DESC = 600

    fun isFullPage(e: Entry) = e.description.length > LONG_DESC

    fun layout(entries: List<Entry>): List<List<Entry>> {
        val pages = ArrayList<List<Entry>>()
        var cur = ArrayList<Entry>()
        for (e in entries) {
            if (isFullPage(e)) {
                if (cur.isNotEmpty()) { pages += cur; cur = ArrayList() }
                pages += listOf(e)
            } else {
                cur += e
                if (cur.size == 2) { pages += cur; cur = ArrayList() }
            }
        }
        if (cur.isNotEmpty()) pages += cur
        return pages
    }

    fun pageCount(entries: List<Entry>) = layout(entries).size

    /** Còn thêm được 1 ảnh (mô tả ngắn) mà không vượt 100 trang không. */
    fun canAdd(entries: List<Entry>, newDescLength: Int = 0): Boolean {
        val fake = Entry("_", "_", "", 1, 1, "x".repeat(newDescLength.coerceAtMost(LONG_DESC + 1)), 0, Double.MAX_VALUE)
        return pageCount(entries + fake) <= MAX_PAGES
    }
}
