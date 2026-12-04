package com.tnl.snapnote.desktop.ui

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tnl.snapnote.data.Entry
import com.tnl.snapnote.data.NoteCard
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Notebook
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.desktop.AppState
import com.tnl.snapnote.desktop.Capture
import com.tnl.snapnote.desktop.DesktopPrefs
import com.tnl.snapnote.desktop.DesktopSync
import com.tnl.snapnote.desktop.EditorRequest
import com.tnl.snapnote.desktop.Hotkeys
import com.tnl.snapnote.desktop.Render
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val thumbCache = HashMap<String, ImageBitmap>()

@Composable
fun thumbnail(e: Entry, maxDim: Int): ImageBitmap? {
    val key = "${e.id}:${e.annotations.hashCode()}:$maxDim"
    val v by produceState(thumbCache[key], key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                Render.renderFile(NoteRepository.imageFile(e.imageFile), e.annotations, maxDim)?.toComposeImageBitmap()
            }?.also { thumbCache[key] = it }
        }
    }
    return v
}

@Composable
fun MainScreen() {
    val nb by NoteRepository.state.collectAsState()
    val sel = AppState.selectedCardId?.takeIf { nb.card(it) != null }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        TopBar(nb)
        Hotkeys.error?.let { Banner(it) }
        AppState.message?.let { m ->
            LaunchedEffect(m) { kotlinx.coroutines.delay(6000); if (AppState.message == m) AppState.message = null }
            Banner(m, info = true)
        }
        Row(Modifier.fillMaxSize()) {
            Sidebar(nb, sel)
            Box(Modifier.weight(1f).fillMaxHeight().background(C.Desk)) {
                if (sel == null) {
                    Text(
                        "Chọn một thẻ con bên trái.\nẢnh chụp bằng ${DesktopPrefs.hotkeyRegion.label()} sẽ được thêm vào thẻ con đang chọn.",
                        color = C.Muted, modifier = Modifier.align(Alignment.Center).padding(24.dp), fontSize = 14.sp,
                    )
                } else PagesView(nb, sel)
            }
            DetailPane(nb)
        }
    }
}

@Composable
private fun Banner(text: String, info: Boolean = false) {
    Surface(color = if (info) C.BrandSoft else C.RedSoft) {
        Text(
            text, fontSize = 13.sp, color = if (info) Color(0xFF0A4247) else Color(0xFFA8231A),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun TopBar(nb: Notebook) {
    val sync = DesktopSync.status
    val fmt = remember { SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()) }
    Surface(color = Color.White) {
        Row(
            Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Image(AppIcon.bitmap, null, Modifier.size(30.dp))
            Text("TNL SnapNote", fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.width(150.dp))
            Button(
                onClick = { Capture.start(region = true) },
                colors = ButtonDefaults.buttonColors(containerColor = C.Red),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(Icons.Default.Crop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text("Chụp vùng  ", fontWeight = FontWeight.SemiBold)
                Text(DesktopPrefs.hotkeyRegion.label(), fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
            }
            OutlinedButton(onClick = { Capture.start(region = false) }, shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Default.Fullscreen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text("Toàn màn hình  "); Text(DesktopPrefs.hotkeyFull.label(), fontSize = 12.sp, color = C.Muted)
            }
            OutlinedButton(onClick = { Capture.pasteClipboard() }, shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Dán ảnh")
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text("Ghi vào: ${AppState.targetLabel()}", fontSize = 12.sp, color = C.Ink, maxLines = 1)
                Text(
                    when {
                        AppState.accountEmail == null -> "Chưa đăng nhập – chỉ lưu trên máy"
                        sync.running -> sync.message ?: "Đang đồng bộ…"
                        sync.message != null -> sync.message ?: ""
                        sync.lastAt > 0 -> "Google Drive · ${AppState.accountEmail} · ${fmt.format(Date(sync.lastAt))}"
                        else -> "${AppState.accountEmail} · chưa đồng bộ"
                    },
                    fontSize = 12.sp, color = if (sync.error) C.Red else C.Muted, maxLines = 1,
                )
            }
            IconButton(onClick = { DesktopSync.request(0) }, enabled = AppState.accountEmail != null && !sync.running) {
                Icon(Icons.Default.Sync, "Đồng bộ ngay")
            }
            Button(onClick = {
                AppState.exportPreselect = setOfNotNull(AppState.selectedCardId)
                AppState.showExport = true
            }, shape = RoundedCornerShape(10.dp)) {
                Icon(Icons.Default.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Xuất PDF…")
            }
            IconButton(onClick = { AppState.showSettings = true }) { Icon(Icons.Default.Settings, "Cài đặt") }
        }
    }
    HorizontalDivider(color = C.Line)
}

private class NameReq(val title: String, val initial: String, val ok: (String) -> Unit)

@Composable
private fun Sidebar(nb: Notebook, sel: String?) {
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var nameReq by remember { mutableStateOf<NameReq?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    Surface(color = Color.White, modifier = Modifier.width(290.dp).fillMaxHeight()) {
        Column {
            Text("THẺ CHÍNH / THẺ CON", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = C.Muted, modifier = Modifier.padding(16.dp, 14.dp, 16.dp, 6.dp))
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp)) {
                items(nb.topics, key = { it.id }) { t ->
                    val open = expanded[t.id] ?: true
                    var menu by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded[t.id] = !open }.padding(start = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).background(Color(t.color), RoundedCornerShape(3.dp)))
                        Spacer(Modifier.width(8.dp))
                        Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box {
                            IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.MoreVert, "Tuỳ chọn", Modifier.size(18.dp)) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Thêm thẻ con") }, onClick = { menu = false; nameReq = NameReq("Thêm thẻ con vào \"${t.name}\"", "") { NoteRepository.addCard(t.id, it).also { c -> AppState.selectedCardId = c.id } } })
                                DropdownMenuItem(text = { Text("Đổi tên") }, onClick = { menu = false; nameReq = NameReq("Đổi tên thẻ chính", t.name) { NoteRepository.renameTopic(t.id, it) } })
                                DropdownMenuItem(text = { Text("Xoá", color = C.Red) }, onClick = {
                                    menu = false
                                    confirm = "Xoá thẻ chính \"${t.name}\" cùng toàn bộ thẻ con và ảnh bên trong?" to { NoteRepository.deleteTopic(t.id) }
                                })
                            }
                        }
                    }
                    if (open) {
                        nb.cardsOf(t.id).forEach { c -> CardItem(nb, c, c.id == sel, onRename = { nameReq = NameReq("Đổi tên thẻ con", c.title) { NoteRepository.renameCard(c.id, it) } }, onDelete = { confirm = "Xoá thẻ con \"${c.title}\" và ${nb.entriesOf(c.id).size} ảnh?" to { NoteRepository.deleteCard(c.id) } }) }
                        TextButton(onClick = { nameReq = NameReq("Thêm thẻ con vào \"${t.name}\"", "") { NoteRepository.addCard(t.id, it).also { c -> AppState.selectedCardId = c.id } } }, modifier = Modifier.padding(start = 18.dp)) {
                            Text("+ Thẻ con", fontSize = 13.sp)
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = { nameReq = NameReq("Thêm thẻ chính (chủ đề)", "") { NoteRepository.addTopic(it) } },
                modifier = Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(10.dp),
            ) { Text("+ Thẻ chính mới") }
        }
    }
    nameReq?.let { r ->
        var v by remember(r) { mutableStateOf(r.initial) }
        AlertDialog(
            onDismissRequest = { nameReq = null },
            title = { Text(r.title) },
            text = { OutlinedTextField(v, { v = it }, singleLine = true) },
            confirmButton = { TextButton(enabled = v.isNotBlank(), onClick = { r.ok(v); nameReq = null }) { Text("Lưu") } },
            dismissButton = { TextButton(onClick = { nameReq = null }) { Text("Huỷ") } },
        )
    }
    confirm?.let { (msg, action) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Xác nhận xoá") }, text = { Text(msg) },
            confirmButton = { TextButton(onClick = { action(); confirm = null }) { Text("Xoá", color = C.Red) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Huỷ") } },
        )
    }
}

@Composable
private fun CardItem(nb: Notebook, c: NoteCard, selected: Boolean, onRename: () -> Unit, onDelete: () -> Unit) {
    val pages = nb.pagesOf(c.id)
    val warn = pages >= Pagination.WARN_PAGES
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) C.BrandSoft else Color.Transparent)
            .clickable { AppState.selectedCardId = c.id; AppState.selectedEntryId = null; DesktopPrefs.lastCardId = c.id; DesktopPrefs.save() }
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(c.title, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator(
                progress = { pages / Pagination.MAX_PAGES.toFloat() },
                modifier = Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp),
                color = if (warn) C.WarnBar else C.Brand, trackColor = C.Sep, drawStopIndicator = {},
            )
        }
        Text("$pages/${Pagination.MAX_PAGES}", fontSize = 11.sp, color = if (warn) C.Warn else C.Muted, modifier = Modifier.padding(start = 8.dp))
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(30.dp)) { Icon(Icons.Default.MoreVert, "Tuỳ chọn", Modifier.size(16.dp)) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Đổi tên") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Xuất PDF thẻ này") }, onClick = { menu = false; AppState.exportPreselect = setOf(c.id); AppState.showExport = true })
                DropdownMenuItem(text = { Text("Xoá", color = C.Red) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun PagesView(nb: Notebook, cardId: String) {
    val card = nb.card(cardId) ?: return
    val entries = nb.entriesOf(cardId)
    val pages = Pagination.layout(entries)
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Text(
                "${card.title} · ${entries.size} ảnh · ${pages.size}/${Pagination.MAX_PAGES} trang A4",
                fontSize = 13.sp, color = C.Ink,
            )
        }
        if (entries.isEmpty()) item {
            Text("Chưa có ảnh. Bấm ${DesktopPrefs.hotkeyRegion.label()} ở bất kỳ phần mềm nào để chụp vào thẻ này.", color = C.Muted)
        }
        items(pages.size) { pi ->
            val list = pages[pi]
            Surface(color = Color.White, shadowElevation = 2.dp, modifier = Modifier.width(560.dp).aspectRatio(210f / 297f)) {
                Column(Modifier.padding(28.dp, 24.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(card.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("Trang ${pi + 1} / ${pages.size}", fontSize = 10.sp, color = C.Muted)
                    }
                    Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp).height(2.dp).background(C.Brand))
                    val full = list.size == 1 && Pagination.isFullPage(list[0])
                    list.forEach { e ->
                        PageSlot(e, entries.indexOf(e) + 1, Modifier.weight(if (full) 2f else 1f).fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                    }
                    if (list.size == 1 && !full) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PageSlot(e: Entry, index: Int, modifier: Modifier) {
    val selected = AppState.selectedEntryId == e.id
    val thumb = thumbnail(e, 700)
    val shape = RoundedCornerShape(4.dp)
    val m = modifier.clip(shape).border(if (selected) 2.dp else 0.dp, if (selected) C.Red else Color.Transparent, shape)
        .clickable { AppState.selectedEntryId = e.id }.padding(4.dp)
    val text: @Composable (Modifier) -> Unit = { tm ->
        Column(tm) {
            Text("Ảnh $index", color = C.Red, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(e.description, fontSize = 10.sp, lineHeight = 14.sp, overflow = TextOverflow.Ellipsis)
        }
    }
    if (e.isPortrait) {
        Row(m, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.fillMaxHeight().aspectRatio(e.width.toFloat() / e.height.coerceAtLeast(1), matchHeightConstraintsFirst = true).background(C.Sep)) {
                thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
            text(Modifier.weight(1f))
        }
    } else {
        Column(m) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            }
            text(Modifier.fillMaxWidth().height(52.dp))
        }
    }
}

@Composable
private fun DetailPane(nb: Notebook) {
    val e = AppState.selectedEntryId?.let { nb.entry(it) }
    Surface(color = Color.White, modifier = Modifier.width(370.dp).fillMaxHeight()) {
        if (e == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text("Bấm vào một ảnh trong trang A4 để xem và sửa mô tả.", color = C.Muted, fontSize = 13.sp)
            }
            return@Surface
        }
        val entries = nb.entriesOf(e.cardId)
        val idx = entries.indexOfFirst { it.id == e.id }
        var desc by remember(e.id, e.updatedAt) { mutableStateOf(e.description) }
        var moveMenu by remember { mutableStateOf(false) }
        var askDelete by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Ảnh ${idx + 1} · đang chọn", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Box(Modifier.fillMaxWidth().height(300.dp).background(C.Ink, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                thumbnail(e, 900)?.let { Image(it, null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit) }
            }
            OutlinedButton(onClick = {
                AppState.editor = EditorRequest(e.cardId, e.imageFile, e.width, e.height, entryId = e.id)
            }, modifier = Modifier.fillMaxWidth()) { Text("Sửa đánh dấu (oval, khung, mũi tên, chữ)") }
            OutlinedTextField(
                desc, { desc = it }, label = { Text("Mô tả") },
                modifier = Modifier.fillMaxWidth().height(170.dp),
            )
            Text(
                "${desc.length} ký tự" + if (desc.length > Pagination.LONG_DESC) " · ảnh này sẽ chiếm cả trang" else "",
                fontSize = 11.sp, color = if (desc.length > Pagination.LONG_DESC) C.Warn else C.Muted,
            )
            Button(onClick = { NoteRepository.updateEntry(e.id, desc, e.annotations) }, enabled = desc != e.description, modifier = Modifier.fillMaxWidth()) {
                Text("Lưu mô tả")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { NoteRepository.moveEntry(e.id, -1) }, enabled = idx > 0, modifier = Modifier.weight(1f)) { Text("Đưa lên") }
                OutlinedButton(onClick = { NoteRepository.moveEntry(e.id, 1) }, enabled = idx < entries.lastIndex, modifier = Modifier.weight(1f)) { Text("Đưa xuống") }
            }
            Box {
                OutlinedButton(onClick = { moveMenu = true }, modifier = Modifier.fillMaxWidth()) { Text("Chuyển sang thẻ khác…") }
                DropdownMenu(moveMenu, { moveMenu = false }) {
                    nb.topics.forEach { t ->
                        nb.cardsOf(t.id).filter { it.id != e.cardId }.forEach { c ->
                            val full = !Pagination.canAdd(nb.entriesOf(c.id), e.description.length)
                            DropdownMenuItem(
                                enabled = !full,
                                text = { Text("${t.name} › ${c.title}" + if (full) " (đầy)" else "") },
                                onClick = { moveMenu = false; NoteRepository.moveEntryToCard(e.id, c.id); AppState.selectedCardId = c.id },
                            )
                        }
                    }
                }
            }
            OutlinedButton(onClick = { askDelete = true }, modifier = Modifier.fillMaxWidth()) { Text("Xoá ảnh", color = C.Red) }
            Text("Chụp lúc ${SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()).format(Date(e.createdAt))} · ${e.width}×${e.height}", fontSize = 11.sp, color = C.Muted)
        }
        if (askDelete) {
            AlertDialog(
                onDismissRequest = { askDelete = false },
                title = { Text("Xoá ảnh ${idx + 1}?") },
                text = { Text("Ảnh và mô tả sẽ bị xoá ở mọi máy đã đồng bộ.") },
                confirmButton = { TextButton(onClick = { askDelete = false; AppState.selectedEntryId = null; NoteRepository.deleteEntry(e.id) }) { Text("Xoá", color = C.Red) } },
                dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Huỷ") } },
            )
        }
    }
}
