package com.tnl.snapnote.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tnl.snapnote.capture.CaptureService
import com.tnl.snapnote.data.Entry
import com.tnl.snapnote.data.NoteCard
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Notebook
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.render.AnnotationRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ======================= Sổ tay =======================

@Composable
fun HomeScreen(
    nb: Notebook,
    session: CaptureService.Session?,
    lastCardId: String?,
    accountEmail: String?,
    modifier: Modifier,
    onOpenCard: (String) -> Unit,
    onStart: (String) -> Unit,
    onStop: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var nameDialog by remember { mutableStateOf<NameDialog?>(null) }
    var confirmDelete by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var pickCard by remember { mutableStateOf(false) }
    val sync by com.tnl.snapnote.sync.SyncManager.status.collectAsState()
    val fmt = remember { SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()) }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    Text("TNL SnapNote", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            session != null -> "Đang có phiên chụp · ${session.count} ảnh"
                            accountEmail == null -> "Chỉ lưu trên máy · đăng nhập Google trong Cài đặt để đồng bộ"
                            sync.running -> "Đang đồng bộ Google Drive…"
                            sync.error -> "$accountEmail · ${sync.message ?: "lỗi đồng bộ"}"
                            sync.lastAt > 0 -> "Đã đồng bộ Drive · $accountEmail · ${fmt.format(Date(sync.lastAt))}"
                            else -> "$accountEmail · chưa đồng bộ"
                        },
                        fontSize = 12.sp, color = if (session != null || sync.error) TnlColors.Red else TnlColors.Muted,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        placeholder = { Text("Tìm trong mô tả, tiêu đề…") },
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            }

            if (query.isNotBlank()) {
                val q = query.trim().lowercase(Locale.getDefault())
                val cardHits = nb.cards.filter { it.title.lowercase(Locale.getDefault()).contains(q) }
                val entryHits = nb.entries.filter { it.description.lowercase(Locale.getDefault()).contains(q) }
                if (cardHits.isEmpty() && entryHits.isEmpty()) item { Text("Không tìm thấy", color = TnlColors.Muted) }
                items(cardHits, key = { "c" + it.id }) { c ->
                    SearchRow("Thẻ con", "${nb.topic(c.topicId)?.name ?: ""} › ${c.title}") { onOpenCard(c.id) }
                }
                items(entryHits, key = { "e" + it.id }) { e ->
                    val c = nb.card(e.cardId)
                    SearchRow(c?.title ?: "", e.description) { onOpenCard(e.cardId) }
                }
            } else {
                if (nb.topics.isEmpty()) {
                    item {
                        Text(
                            "Chưa có chủ đề nào. Tạo thẻ chính (ví dụ \"FlyCamPath b40\"), rồi thẻ con (ví dụ \"Tab Plan\") để bắt đầu chụp.",
                            color = TnlColors.Muted, fontSize = 14.sp,
                        )
                    }
                }
                items(nb.topics, key = { it.id }) { t ->
                    val cards = nb.cardsOf(t.id)
                    val open = expanded[t.id] ?: true
                    var menu by remember { mutableStateOf(false) }
                    Surface(shape = RoundedCornerShape(16.dp), color = Color.White, modifier = Modifier.border(1.dp, TnlColors.Line, RoundedCornerShape(16.dp))) {
                        Column {
                            Row(
                                Modifier.fillMaxWidth().clickable { expanded[t.id] = !open }.padding(start = 14.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(36.dp).background(Color(t.color), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                    Text(t.name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    Text("Thẻ chính · ${cards.size} thẻ con", fontSize = 12.sp, color = TnlColors.Muted)
                                }
                                Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = TnlColors.Muted)
                                Box {
                                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Tuỳ chọn chủ đề") }
                                    DropdownMenu(menu, { menu = false }) {
                                        DropdownMenuItem(text = { Text("Đổi tên") }, onClick = {
                                            menu = false
                                            nameDialog = NameDialog("Đổi tên thẻ chính", t.name) { NoteRepository.renameTopic(t.id, it) }
                                        })
                                        DropdownMenuItem(text = { Text("Xoá", color = TnlColors.Red) }, onClick = {
                                            menu = false
                                            confirmDelete = "Xoá thẻ chính \"${t.name}\" và toàn bộ ${cards.size} thẻ con, ảnh bên trong?" to { NoteRepository.deleteTopic(t.id) }
                                        })
                                    }
                                }
                            }
                            if (open) {
                                cards.forEach { c ->
                                    HorizontalDivider(color = Color(0xFFEEECE7))
                                    CardRow(nb, c, session?.cardId == c.id, onClick = { onOpenCard(c.id) })
                                }
                                HorizontalDivider(color = Color(0xFFEEECE7))
                                TextButton(
                                    onClick = { nameDialog = NameDialog("Thêm thẻ con vào \"${t.name}\"", "") { NoteRepository.addCard(t.id, it) } },
                                    modifier = Modifier.fillMaxWidth().height(44.dp),
                                ) { Text("+ Thêm thẻ con", fontWeight = FontWeight.SemiBold) }
                            }
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { nameDialog = NameDialog("Thêm thẻ chính (chủ đề)", "") { NoteRepository.addTopic(it) } },
                        modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(14.dp),
                    ) { Text("+ Thêm thẻ chính (chủ đề)") }
                }
            }
        }

        StartStopFab(
            session = session,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            onStart = { pickCard = true },
            onStop = onStop,
        )
    }

    if (pickCard) {
        PickCardDialog(nb, lastCardId, onDismiss = { pickCard = false }, onPick = { pickCard = false; onStart(it) })
    }
    nameDialog?.let { d -> NameInputDialog(d) { nameDialog = null } }
    confirmDelete?.let { (msg, action) ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Xác nhận xoá") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { action(); confirmDelete = null }) { Text("Xoá", color = TnlColors.Red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Huỷ") } },
        )
    }
}

@Composable
private fun SearchRow(top: String, text: String, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = Color.White, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp)) {
            Text(top, fontSize = 11.sp, color = TnlColors.Muted)
            Text(text, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CardRow(nb: Notebook, c: NoteCard, active: Boolean, onClick: () -> Unit) {
    val pages = nb.pagesOf(c.id)
    val warn = pages >= Pagination.WARN_PAGES
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 60.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (active) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(8.dp).background(TnlColors.Red, RoundedCornerShape(4.dp)))
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { pages / Pagination.MAX_PAGES.toFloat() },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = if (warn) TnlColors.WarnBar else TnlColors.Brand,
                trackColor = Color(0xFFEEECE7),
                drawStopIndicator = {},
            )
            if (warn) {
                Text(
                    if (pages >= Pagination.MAX_PAGES) "Đã đầy – tạo thẻ con mới" else "Gần đầy — còn ${Pagination.MAX_PAGES - pages} trang",
                    fontSize = 11.sp, color = TnlColors.Warn, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Text(
            "$pages/${Pagination.MAX_PAGES} tr", fontSize = 12.sp,
            color = if (warn) TnlColors.Warn else TnlColors.Muted,
            fontWeight = if (warn) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
fun StartStopFab(session: CaptureService.Session?, modifier: Modifier, onStart: () -> Unit, onStop: () -> Unit) {
    if (session == null) {
        ExtendedFloatingActionButton(
            onClick = onStart, modifier = modifier,
            containerColor = TnlColors.Red, contentColor = Color.White,
            icon = { Icon(Icons.Default.CameraAlt, null) },
            text = { Text("Start", fontWeight = FontWeight.SemiBold) },
        )
    } else {
        ExtendedFloatingActionButton(
            onClick = onStop, modifier = modifier,
            containerColor = TnlColors.Ink, contentColor = Color.White,
            icon = { Icon(Icons.Default.Stop, null) },
            text = { Text("Stop", fontWeight = FontWeight.SemiBold) },
        )
    }
}

@Composable
private fun PickCardDialog(nb: Notebook, lastCardId: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val all = nb.topics.flatMap { t -> nb.cardsOf(t.id).map { t to it } }
    var sel by remember { mutableStateOf(lastCardId?.takeIf { id -> all.any { it.second.id == id } } ?: all.firstOrNull()?.second?.id) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ghi vào thẻ con nào?") },
        text = {
            if (all.isEmpty()) Text("Chưa có thẻ con. Tạo thẻ chính và thẻ con trước.")
            else LazyColumn(Modifier.height(320.dp)) {
                items(all, key = { it.second.id }) { (t, c) ->
                    val full = !Pagination.canAdd(nb.entriesOf(c.id))
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !full) { sel = c.id }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = sel == c.id, onClick = { sel = c.id }, enabled = !full)
                        Column {
                            Text(c.title, fontSize = 14.sp, color = if (full) TnlColors.Muted else TnlColors.Ink)
                            Text("${t.name} · ${nb.pagesOf(c.id)}/${Pagination.MAX_PAGES} trang" + if (full) " · đã đầy" else "", fontSize = 11.sp, color = TnlColors.Muted)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = sel != null, onClick = { sel?.let(onPick) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Huỷ") } },
    )
}

class NameDialog(val title: String, val initial: String, val onOk: (String) -> Unit)

@Composable
fun NameInputDialog(d: NameDialog, onClose: () -> Unit) {
    var v by remember(d) { mutableStateOf(d.initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(d.title) },
        text = { OutlinedTextField(value = v, onValueChange = { v = it }, singleLine = true) },
        confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { d.onOk(v); onClose() }) { Text("Lưu") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Huỷ") } },
    )
}

// ======================= Thẻ con =======================

@Composable
fun CardScreen(
    nb: Notebook,
    cardId: String,
    session: CaptureService.Session?,
    modifier: Modifier,
    onBack: () -> Unit,
    onStart: (String) -> Unit,
    onStop: () -> Unit,
    onEdit: (String) -> Unit,
    onExport: () -> Unit,
) {
    val card = nb.card(cardId) ?: return
    val topic = nb.topic(card.topicId)
    val entries = nb.entriesOf(cardId)
    val pages = Pagination.layout(entries)
    var menu by remember { mutableStateOf(false) }
    var nameDialog by remember { mutableStateOf<NameDialog?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    val fmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()) }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Surface(color = Color.White) {
                Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại") }
                    Column(Modifier.weight(1f)) {
                        Text(card.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${topic?.name ?: ""} · ${entries.size} ảnh · ${pages.size}/${Pagination.MAX_PAGES} trang", fontSize = 12.sp, color = TnlColors.Muted)
                    }
                    IconButton(onClick = onExport) { Icon(Icons.Default.PictureAsPdf, "Xuất PDF thẻ này") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Tuỳ chọn") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Đổi tên") }, onClick = {
                                menu = false; nameDialog = NameDialog("Đổi tên thẻ con", card.title) { NoteRepository.renameCard(card.id, it) }
                            })
                            DropdownMenuItem(text = { Text("Xoá thẻ con", color = TnlColors.Red) }, onClick = {
                                menu = false
                                confirm = "Xoá thẻ con \"${card.title}\" và ${entries.size} ảnh?" to { NoteRepository.deleteCard(card.id); onBack() }
                            })
                        }
                    }
                }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (entries.isEmpty()) item {
                    Text("Chưa có ảnh. Bấm Start, mở FlyCamPath rồi bấm nút đỏ để chụp.", color = TnlColors.Muted)
                }
                pages.forEachIndexed { pi, list ->
                    item(key = "p$pi") {
                        Text("Trang ${pi + 1}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TnlColors.Brand, modifier = Modifier.padding(top = 4.dp))
                    }
                    items(list, key = { it.id }) { e ->
                        val idx = entries.indexOf(e)
                        EntryRow(
                            e = e, index = idx + 1, date = fmt.format(Date(e.createdAt)),
                            canUp = idx > 0, canDown = idx < entries.lastIndex,
                            onEdit = { onEdit(e.id) },
                            onUp = { NoteRepository.moveEntry(e.id, -1) },
                            onDown = { NoteRepository.moveEntry(e.id, 1) },
                            onDelete = { confirm = "Xoá ảnh ${idx + 1}?" to { NoteRepository.deleteEntry(e.id) } },
                        )
                    }
                }
            }
        }
        StartStopFab(
            session = session,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            onStart = {
                if (Pagination.canAdd(entries)) onStart(cardId)
                else confirm = "Thẻ con đã đủ ${Pagination.MAX_PAGES} trang. Hãy tạo thẻ con mới để chụp tiếp." to {}
            },
            onStop = onStop,
        )
    }
    nameDialog?.let { d -> NameInputDialog(d) { nameDialog = null } }
    confirm?.let { (msg, action) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { action(); confirm = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Huỷ") } },
        )
    }
}

private val thumbCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@Composable
private fun EntryRow(
    e: Entry, index: Int, date: String, canUp: Boolean, canDown: Boolean,
    onEdit: () -> Unit, onUp: () -> Unit, onDown: () -> Unit, onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val key = e.id + ":" + e.annotations.hashCode()
    val thumb by produceState<Bitmap?>(thumbCache.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                AnnotationRenderer.renderFile(NoteRepository.imageFile(e.imageFile), e.annotations, 480)?.also { thumbCache.put(key, it) }
            }
        }
    }
    Surface(
        shape = RoundedCornerShape(14.dp), color = Color.White,
        modifier = Modifier.fillMaxWidth().border(1.dp, TnlColors.Line, RoundedCornerShape(14.dp)).clickable(onClick = onEdit),
    ) {
        Row(Modifier.padding(10.dp)) {
            val tw = if (e.isPortrait) 72.dp else 128.dp
            val th = if (e.isPortrait) 152.dp else 72.dp
            Box(Modifier.size(tw, th).clip(RoundedCornerShape(8.dp)).background(Color(0xFFEEECE7))) {
                thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ảnh $index", fontWeight = FontWeight.Bold, color = TnlColors.Red, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(date, fontSize = 11.sp, color = TnlColors.Muted, modifier = Modifier.weight(1f))
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.MoreVert, "Tuỳ chọn ảnh") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Sửa ảnh & mô tả") }, onClick = { menu = false; onEdit() })
                            if (canUp) DropdownMenuItem(text = { Text("Đưa lên") }, onClick = { menu = false; onUp() })
                            if (canDown) DropdownMenuItem(text = { Text("Đưa xuống") }, onClick = { menu = false; onDown() })
                            DropdownMenuItem(text = { Text("Xoá", color = TnlColors.Red) }, onClick = { menu = false; onDelete() })
                        }
                    }
                }
                Text(
                    e.description.ifBlank { "(chưa có mô tả)" }, fontSize = 13.sp,
                    color = if (e.description.isBlank()) TnlColors.Muted else TnlColors.Ink,
                    maxLines = 6, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp,
                )
            }
        }
    }
}

@Suppress("unused")
private val unusedAdd = Icons.Default.Add
