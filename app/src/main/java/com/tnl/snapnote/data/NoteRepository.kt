package com.tnl.snapnote.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/**
 * Lưu toàn bộ sổ tay dưới dạng notebook.json + thư mục images/ trong bộ nhớ riêng của app.
 * Cấu trúc thư mục này sẽ được đồng bộ lên Google Drive ở b3.
 */
object NoteRepository {
    private lateinit var root: File
    private val _state = MutableStateFlow(Notebook())
    val state: StateFlow<Notebook> get() = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()

    val imagesDir: File get() = File(root, "images").apply { mkdirs() }
    private val jsonFile: File get() = File(root, "notebook.json")

    val topicColors = listOf(
        0xFF0F5C63.toInt(), 0xFF3D4B5C.toInt(), 0xFF6B5A2E.toInt(),
        0xFF7A3E8E.toInt(), 0xFF2F6B3A.toInt(), 0xFF9C3D2E.toInt(),
    )

    fun init(ctx: Context) {
        if (::root.isInitialized) return
        root = File(ctx.filesDir, "notebook").apply { mkdirs() }
        val f = jsonFile
        if (f.exists()) {
            runCatching { _state.value = NotebookJson.fromJson(f.readText()) }
        }
    }

    fun imageFile(name: String) = File(imagesDir, name)

    private fun mutate(block: (Notebook) -> Notebook) {
        _state.update(block)
        persist()
    }

    private fun persist() {
        scope.launch {
            writeLock.withLock {
                val snapshot = _state.value
                val tmp = File(root, "notebook.json.tmp")
                tmp.writeText(NotebookJson.toJson(snapshot))
                if (!tmp.renameTo(jsonFile)) {
                    jsonFile.delete(); tmp.renameTo(jsonFile)
                }
            }
        }
    }

    private fun newId() = UUID.randomUUID().toString()

    // ---- Topics ----
    fun addTopic(name: String): Topic {
        val nb = _state.value
        val t = Topic(newId(), name.trim(), topicColors[nb.topics.size % topicColors.size], System.currentTimeMillis())
        mutate { it.copy(topics = it.topics + t) }
        return t
    }

    fun renameTopic(id: String, name: String) =
        mutate { nb -> nb.copy(topics = nb.topics.map { if (it.id == id) it.copy(name = name.trim()) else it }) }

    fun deleteTopic(id: String) {
        val nb = _state.value
        nb.cardsOf(id).forEach { deleteCard(it.id) }
        mutate { it.copy(topics = it.topics.filterNot { t -> t.id == id }) }
    }

    // ---- Cards ----
    fun addCard(topicId: String, title: String): NoteCard {
        val c = NoteCard(newId(), topicId, title.trim(), System.currentTimeMillis())
        mutate { it.copy(cards = it.cards + c) }
        return c
    }

    fun renameCard(id: String, title: String) =
        mutate { nb -> nb.copy(cards = nb.cards.map { if (it.id == id) it.copy(title = title.trim()) else it }) }

    fun deleteCard(id: String) {
        val nb = _state.value
        nb.entriesOf(id).forEach { imageFile(it.imageFile).delete() }
        mutate { it.copy(cards = it.cards.filterNot { c -> c.id == id }, entries = it.entries.filterNot { e -> e.cardId == id }) }
    }

    // ---- Entries ----
    fun addEntry(cardId: String, imageName: String, w: Int, h: Int, desc: String, anns: List<Annotation>, createdAt: Long): Entry {
        val nb = _state.value
        val maxOrder = nb.entriesOf(cardId).maxOfOrNull { it.order } ?: 0.0
        val e = Entry(newId(), cardId, imageName, w, h, desc, createdAt, maxOrder + 1.0, anns)
        mutate { it.copy(entries = it.entries + e) }
        return e
    }

    fun updateEntry(id: String, desc: String, anns: List<Annotation>) =
        mutate { nb -> nb.copy(entries = nb.entries.map { if (it.id == id) it.copy(description = desc, annotations = anns) else it }) }

    fun deleteEntry(id: String) {
        val e = _state.value.entry(id) ?: return
        imageFile(e.imageFile).delete()
        mutate { it.copy(entries = it.entries.filterNot { x -> x.id == id }) }
    }

    /** Đổi chỗ với mục liền trước (dir = -1) hoặc liền sau (dir = 1). */
    fun moveEntry(id: String, dir: Int) {
        val nb = _state.value
        val e = nb.entry(id) ?: return
        val list = nb.entriesOf(e.cardId)
        val i = list.indexOfFirst { it.id == id }
        val j = i + dir
        if (i < 0 || j !in list.indices) return
        val other = list[j]
        mutate { s ->
            s.copy(entries = s.entries.map {
                when (it.id) {
                    e.id -> it.copy(order = other.order)
                    other.id -> it.copy(order = e.order)
                    else -> it
                }
            })
        }
    }
}
