package com.tnl.snapnote.data

import kotlin.math.max

/**
 * Gộp 2 bản sổ tay (máy này và Drive): mỗi mục giữ bản có updatedAt mới hơn;
 * mục bị xoá (bia mộ) mới hơn bản sửa cuối thì bị bỏ.
 */
object Merge {

    fun merge(a: Notebook, b: Notebook): Notebook {
        val deleted = HashMap<String, Long>()
        for ((k, v) in a.deleted) deleted[k] = max(deleted[k] ?: 0L, v)
        for ((k, v) in b.deleted) deleted[k] = max(deleted[k] ?: 0L, v)

        fun <T> pick(la: List<T>, lb: List<T>, id: (T) -> String, upd: (T) -> Long): List<T> {
            val map = LinkedHashMap<String, T>()
            for (x in la + lb) {
                val cur = map[id(x)]
                if (cur == null || upd(x) > upd(cur)) map[id(x)] = x
            }
            return map.values.filter { (deleted[id(it)] ?: Long.MIN_VALUE) < upd(it) }
        }

        val topics = pick(a.topics, b.topics, { it.id }, { it.updatedAt })
        val topicIds = topics.map { it.id }.toHashSet()
        val cards = pick(a.cards, b.cards, { it.id }, { it.updatedAt }).filter { it.topicId in topicIds }
        val cardIds = cards.map { it.id }.toHashSet()
        val entries = pick(a.entries, b.entries, { it.id }, { it.updatedAt }).filter { it.cardId in cardIds }

        // Bỏ bia mộ cũ hơn 180 ngày cho file gọn.
        val cutoff = System.currentTimeMillis() - 180L * 24 * 3600 * 1000
        return Notebook(topics, cards, entries, deleted.filterValues { it > cutoff })
    }
}
