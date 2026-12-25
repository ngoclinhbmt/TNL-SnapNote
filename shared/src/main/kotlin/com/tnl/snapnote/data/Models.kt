package com.tnl.snapnote.data

import org.json.JSONArray
import org.json.JSONObject

/** Thẻ chính (chủ đề) – không giới hạn số trang. */
data class Topic(
    val id: String,
    val name: String,
    val color: Int,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

/** Thẻ con (tiêu đề) – tối đa 100 trang A4. */
data class NoteCard(
    val id: String,
    val topicId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
)

/** NUMBER: vòng tròn đánh số – pts = tâm (x, y), text = số, textSize = bán kính (tỉ lệ cạnh ngắn). */
enum class AnnType { OVAL, RECT, ARROW, TEXT, PEN, NUMBER }

/**
 * Một nét đánh dấu. Toạ độ chuẩn hoá 0..1 theo kích thước ảnh, để vẽ lại được ở mọi cỡ
 * (trình sửa, ảnh thu nhỏ, PDF). strokeW và textSize là tỉ lệ theo cạnh ngắn của ảnh.
 */
data class Annotation(
    val type: AnnType,
    val color: Int,
    val strokeW: Float,
    val pts: List<Float>,
    val text: String = "",
    val textSize: Float = 0.045f,
)

/** Một mục: 1 ảnh + lớp đánh dấu + mô tả. */
data class Entry(
    val id: String,
    val cardId: String,
    val imageFile: String,
    val width: Int,
    val height: Int,
    val description: String,
    val createdAt: Long,
    val order: Double,
    val annotations: List<Annotation> = emptyList(),
    val updatedAt: Long = createdAt,
) {
    val isPortrait: Boolean get() = height >= width
}

data class Notebook(
    val topics: List<Topic> = emptyList(),
    val cards: List<NoteCard> = emptyList(),
    val entries: List<Entry> = emptyList(),
    /** Bia mộ: id đã xoá → thời điểm xoá. Dùng để đồng bộ việc xoá giữa các máy. */
    val deleted: Map<String, Long> = emptyMap(),
) {
    val isEmpty: Boolean get() = topics.isEmpty() && cards.isEmpty() && entries.isEmpty()

    fun cardsOf(topicId: String) = cards.filter { it.topicId == topicId }.sortedBy { it.createdAt }
    fun entriesOf(cardId: String) = entries.filter { it.cardId == cardId }.sortedBy { it.order }
    fun card(id: String) = cards.firstOrNull { it.id == id }
    fun topic(id: String) = topics.firstOrNull { it.id == id }
    fun entry(id: String) = entries.firstOrNull { it.id == id }
    fun pagesOf(cardId: String) = Pagination.pageCount(entriesOf(cardId))
}

object NotebookJson {
    fun toJson(nb: Notebook): String {
        val root = JSONObject()
        root.put("version", 1)
        root.put("topics", JSONArray().apply {
            nb.topics.forEach { t ->
                put(JSONObject().put("id", t.id).put("name", t.name).put("color", t.color).put("createdAt", t.createdAt).put("updatedAt", t.updatedAt))
            }
        })
        root.put("cards", JSONArray().apply {
            nb.cards.forEach { c ->
                put(JSONObject().put("id", c.id).put("topicId", c.topicId).put("title", c.title).put("createdAt", c.createdAt).put("updatedAt", c.updatedAt))
            }
        })
        root.put("entries", JSONArray().apply {
            nb.entries.forEach { e ->
                put(JSONObject()
                    .put("id", e.id).put("cardId", e.cardId).put("imageFile", e.imageFile)
                    .put("width", e.width).put("height", e.height)
                    .put("description", e.description).put("createdAt", e.createdAt)
                    .put("order", e.order)
                    .put("updatedAt", e.updatedAt)
                    .put("annotations", annsToJson(e.annotations)))
            }
        })
        root.put("deleted", JSONObject().apply { nb.deleted.forEach { (k, v) -> put(k, v) } })
        return root.toString()
    }

    fun annsToJson(list: List<Annotation>): JSONArray = JSONArray().apply {
        list.forEach { a ->
            put(JSONObject()
                .put("type", a.type.name).put("color", a.color).put("strokeW", a.strokeW.toDouble())
                .put("pts", JSONArray().apply { a.pts.forEach { put(it.toDouble()) } })
                .put("text", a.text).put("textSize", a.textSize.toDouble()))
        }
    }

    fun annsFromJson(arr: JSONArray?): List<Annotation> {
        if (arr == null) return emptyList()
        val out = ArrayList<Annotation>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val type = runCatching { AnnType.valueOf(o.getString("type")) }.getOrNull() ?: continue
            val p = o.optJSONArray("pts") ?: JSONArray()
            val pts = (0 until p.length()).map { p.getDouble(it).toFloat() }
            out += Annotation(
                type = type,
                color = o.optInt("color", 0xFFD92D20.toInt()),
                strokeW = o.optDouble("strokeW", 0.008).toFloat(),
                pts = pts,
                text = o.optString("text", ""),
                textSize = o.optDouble("textSize", 0.045).toFloat(),
            )
        }
        return out
    }

    fun fromJson(s: String): Notebook {
        val root = JSONObject(s)
        val topics = root.optJSONArray("topics") ?: JSONArray()
        val cards = root.optJSONArray("cards") ?: JSONArray()
        val entries = root.optJSONArray("entries") ?: JSONArray()
        return Notebook(
            topics = (0 until topics.length()).map { i ->
                val o = topics.getJSONObject(i)
                val ca = o.optLong("createdAt")
                Topic(o.getString("id"), o.getString("name"), o.optInt("color", 0xFF0F5C63.toInt()), ca, o.optLong("updatedAt", ca))
            },
            cards = (0 until cards.length()).map { i ->
                val o = cards.getJSONObject(i)
                val ca = o.optLong("createdAt")
                NoteCard(o.getString("id"), o.getString("topicId"), o.getString("title"), ca, o.optLong("updatedAt", ca))
            },
            entries = (0 until entries.length()).map { i ->
                val o = entries.getJSONObject(i)
                Entry(
                    id = o.getString("id"),
                    cardId = o.getString("cardId"),
                    imageFile = o.getString("imageFile"),
                    width = o.optInt("width"),
                    height = o.optInt("height"),
                    description = o.optString("description", ""),
                    createdAt = o.optLong("createdAt"),
                    order = o.optDouble("order", 0.0),
                    annotations = annsFromJson(o.optJSONArray("annotations")),
                    updatedAt = o.optLong("updatedAt", o.optLong("createdAt")),
                )
            },
            deleted = root.optJSONObject("deleted")?.let { d ->
                d.keys().asSequence().associateWith { d.optLong(it) }
            } ?: emptyMap(),
        )
    }
}
