package com.tnl.snapnote.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/**
 * Sổ tay đang dùng nằm ở files/notebook (notebook.json + images/ + owner.txt).
 * Kho của tài khoản khác được "để riêng" ở files/parked/<email>.
 */
object NoteRepository {
    private lateinit var base: File
    private val _state = MutableStateFlow(Notebook())
    val state: StateFlow<Notebook> get() = _state
    private val _owner = MutableStateFlow<String?>(null)
    /** Gmail mà dữ liệu trên máy thuộc về (null = chưa từng đồng bộ). */
    val owner: StateFlow<String?> get() = _owner
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Mutex()
    private val stateLock = Any()

    /** Gọi sau mỗi thay đổi do người dùng (để hẹn đồng bộ). */
    var onChanged: (() -> Unit)? = null

    private val root: File get() = File(base, "notebook").apply { mkdirs() }
    val imagesDir: File get() = File(root, "images").apply { mkdirs() }
    private val jsonFile: File get() = File(root, "notebook.json")
    private val ownerFile: File get() = File(root, "owner.txt")

    val topicColors = listOf(
        0xFF0F5C63.toInt(), 0xFF3D4B5C.toInt(), 0xFF6B5A2E.toInt(),
        0xFF7A3E8E.toInt(), 0xFF2F6B3A.toInt(), 0xFF9C3D2E.toInt(),
    )

    /** baseDir: Android = filesDir, Windows = %APPDATA%\\TNL SnapNote. */
    fun init(baseDir: File) {
        if (::base.isInitialized) return
        base = baseDir.apply { mkdirs() }
        load()
    }

    /** Chuyển thẻ con của một mục sang thẻ con khác (xếp cuối). */
    fun moveEntryToCard(id: String, cardId: String) {
        val nb = _state.value
        val maxOrder = nb.entriesOf(cardId).maxOfOrNull { it.order } ?: 0.0
        mutate { s -> s.copy(entries = s.entries.map { if (it.id == id) it.copy(cardId = cardId, order = maxOrder + 1.0, updatedAt = now()) else it }) }
    }

    private fun load() {
        val f = jsonFile
        _state.value = if (f.exists()) runCatching { NotebookJson.fromJson(f.readText()) }.getOrElse { Notebook() } else Notebook()
        _owner.value = ownerFile.takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
    }

    fun imageFile(name: String) = File(imagesDir, name)

    fun snapshot(): Notebook = _state.value

    private fun now() = System.currentTimeMillis()

    private fun mutate(block: (Notebook) -> Notebook) {
        synchronized(stateLock) { _state.value = block(_state.value) }
        persist()
        onChanged?.invoke()
    }

    private fun persist() {
        scope.launch { writeNow() }
    }

    private suspend fun writeNow() {
        writeLock.withLock {
            val snapshot = _state.value
            val tmp = File(root, "notebook.json.tmp")
            tmp.writeText(NotebookJson.toJson(snapshot))
            if (!tmp.renameTo(jsonFile)) {
                jsonFile.delete(); tmp.renameTo(jsonFile)
            }
        }
    }

    // ---- Tài khoản / kho ----

    fun setOwner(email: String?) {
        if (email == null) ownerFile.delete() else ownerFile.writeText(email)
        _owner.value = email
    }

    private fun parkKey(email: String?) = (email ?: "local").replace(Regex("[^A-Za-z0-9@._-]"), "_")

    /**
     * Để riêng dữ liệu đang có (cho chủ cũ) và mở kho của [email]
     * (lấy lại kho đã để riêng trước đó nếu có, nếu không thì kho trống).
     */
    fun switchStore(email: String) {
        runBlocking { writeLock.withLock { } }
        synchronized(stateLock) {
            val parkedDir = File(base, "parked").apply { mkdirs() }
            val cur = root
            val oldKey = parkKey(_owner.value)
            val dest = File(parkedDir, oldKey)
            if (dest.exists()) dest.deleteRecursively()
            cur.renameTo(dest)
            val mine = File(parkedDir, parkKey(email))
            val target = File(base, "notebook")
            if (mine.exists()) mine.renameTo(target) else target.mkdirs()
            load()
            setOwner(email)
        }
    }

    /** Ghi kết quả đồng bộ: gộp thêm lần nữa với dữ liệu hiện tại để không mất thay đổi vừa làm. */
    suspend fun applyMerged(merged: Notebook) {
        synchronized(stateLock) { _state.value = Merge.merge(_state.value, merged) }
        writeNow()
    }

    private fun newId() = UUID.randomUUID().toString()

    // ---- Topics ----
    fun addTopic(name: String): Topic {
        val nb = _state.value
        val t = Topic(newId(), name.trim(), topicColors[nb.topics.size % topicColors.size], now())
        mutate { it.copy(topics = it.topics + t) }
        return t
    }

    fun renameTopic(id: String, name: String) =
        mutate { nb -> nb.copy(topics = nb.topics.map { if (it.id == id) it.copy(name = name.trim(), updatedAt = now()) else it }) }

    fun deleteTopic(id: String) {
        val nb = _state.value
        nb.cardsOf(id).forEach { deleteCard(it.id) }
        mutate { it.copy(topics = it.topics.filterNot { t -> t.id == id }, deleted = it.deleted + (id to now())) }
    }

    // ---- Cards ----
    fun addCard(topicId: String, title: String): NoteCard {
        val c = NoteCard(newId(), topicId, title.trim(), now())
        mutate { it.copy(cards = it.cards + c) }
        return c
    }

    fun renameCard(id: String, title: String) =
        mutate { nb -> nb.copy(cards = nb.cards.map { if (it.id == id) it.copy(title = title.trim(), updatedAt = now()) else it }) }

    fun deleteCard(id: String) {
        val nb = _state.value
        val es = nb.entriesOf(id)
        es.forEach { imageFile(it.imageFile).delete() }
        val t = now()
        mutate {
            it.copy(
                cards = it.cards.filterNot { c -> c.id == id },
                entries = it.entries.filterNot { e -> e.cardId == id },
                deleted = it.deleted + (id to t) + es.associate { e -> e.id to t },
            )
        }
    }

    // ---- Entries ----
    fun addEntry(cardId: String, imageName: String, w: Int, h: Int, desc: String, anns: List<Annotation>, createdAt: Long): Entry {
        val nb = _state.value
        val maxOrder = nb.entriesOf(cardId).maxOfOrNull { it.order } ?: 0.0
        val e = Entry(newId(), cardId, imageName, w, h, desc, createdAt, maxOrder + 1.0, anns, now())
        mutate { it.copy(entries = it.entries + e) }
        return e
    }

    fun updateEntry(id: String, desc: String, anns: List<Annotation>) =
        mutate { nb -> nb.copy(entries = nb.entries.map { if (it.id == id) it.copy(description = desc, annotations = anns, updatedAt = now()) else it }) }

    fun deleteEntry(id: String) {
        val e = _state.value.entry(id) ?: return
        imageFile(e.imageFile).delete()
        mutate { it.copy(entries = it.entries.filterNot { x -> x.id == id }, deleted = it.deleted + (id to now())) }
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
        val t = now()
        mutate { s ->
            s.copy(entries = s.entries.map {
                when (it.id) {
                    e.id -> it.copy(order = other.order, updatedAt = t)
                    other.id -> it.copy(order = e.order, updatedAt = t)
                    else -> it
                }
            })
        }
    }
}
