package com.tnl.snapnote.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.desktop.AppState
import com.tnl.snapnote.desktop.Autostart
import com.tnl.snapnote.desktop.DataDirs
import com.tnl.snapnote.desktop.DesktopPrefs
import com.tnl.snapnote.desktop.DesktopSync
import com.tnl.snapnote.desktop.HotkeySpec
import com.tnl.snapnote.desktop.Hotkeys
import com.tnl.snapnote.desktop.PdfExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = C.Muted, modifier = Modifier.padding(bottom = 6.dp))
        Surface(shape = RoundedCornerShape(12.dp), color = Color.White, modifier = Modifier.fillMaxWidth().border(1.dp, C.Line, RoundedCornerShape(12.dp))) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
}

@Composable
private fun SwitchRow(label: String, value: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = C.Muted)
        }
        Switch(value, onChange)
    }
}

// ======================= Cài đặt =======================

@Composable
fun SettingsContent() {
    val sync = DesktopSync.status
    var autoSync by remember { mutableStateOf(DesktopPrefs.autoSync) }
    var autostart by remember { mutableStateOf(DesktopPrefs.autostart) }
    var delay by remember { mutableStateOf(DesktopPrefs.captureDelayMs.toFloat()) }
    var hkRegion by remember { mutableStateOf(DesktopPrefs.hotkeyRegion) }
    var hkFull by remember { mutableStateOf(DesktopPrefs.hotkeyFull) }
    val fmt = remember { SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()) }

    Column(
        Modifier.fillMaxSize().background(C.Bg).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Group("Tài khoản") {
            val email = AppState.accountEmail
            if (email == null) {
                Text(
                    "Chưa đăng nhập – dữ liệu chỉ lưu trên máy này. Đăng nhập Gmail để đồng bộ với Google Drive của tài khoản đó (My Drive / TNL SnapNote), dùng chung với app Android.",
                    fontSize = 13.sp, color = C.Muted,
                )
                if (AppState.signingIn) {
                    Text("Đang chờ đăng nhập trên trình duyệt… Hoàn tất ở trình duyệt rồi quay lại đây.", fontSize = 13.sp, color = C.Brand)
                    OutlinedButton(onClick = { AppState.cancelSignIn() }) { Text("Huỷ") }
                } else {
                    Button(onClick = { AppState.signIn() }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(10.dp)) {
                        Text("Đăng nhập bằng Google", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(C.Brand, CircleShape), contentAlignment = Alignment.Center) {
                        Text((DesktopPrefs.accountName ?: email).take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(DesktopPrefs.accountName ?: email, fontWeight = FontWeight.SemiBold)
                        Text(email, fontSize = 13.sp, color = C.Muted)
                    }
                }
                Text(
                    when {
                        sync.running -> sync.message ?: "Đang đồng bộ…"
                        sync.message != null -> sync.message ?: ""
                        sync.lastAt > 0 -> "Đồng bộ lần cuối: ${fmt.format(Date(sync.lastAt))}"
                        else -> "Chưa đồng bộ lần nào"
                    },
                    fontSize = 13.sp, color = if (sync.error) C.Red else C.Muted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { if (sync.needsSignIn) AppState.signIn() else DesktopSync.request(0) }, enabled = !sync.running) {
                        Text(if (sync.needsSignIn) "Đăng nhập lại" else "Đồng bộ ngay")
                    }
                    OutlinedButton(onClick = { AppState.signIn() }, enabled = !AppState.signingIn) { Text("Đổi tài khoản") }
                    OutlinedButton(onClick = { AppState.signOut() }) { Text("Đăng xuất", color = C.Red) }
                }
                SwitchRow("Tự đồng bộ", autoSync, "Khi mở app, 20 giây sau khi sửa, và mỗi 5 phút") {
                    autoSync = it; DesktopPrefs.autoSync = it; DesktopPrefs.save()
                }
                Text("Đăng xuất: dữ liệu vẫn giữ trên máy, chỉ ngừng đồng bộ.", fontSize = 12.sp, color = C.Muted)
            }
        }

        Group("Phím tắt chụp màn hình") {
            HotkeyRow("Chụp vùng", hkRegion) { hkRegion = it }
            HotkeyRow("Chụp toàn màn hình", hkFull) { hkFull = it }
            Hotkeys.error?.let { Text(it, color = C.Red, fontSize = 12.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        DesktopPrefs.hotkeyRegion = hkRegion; DesktopPrefs.hotkeyFull = hkFull; DesktopPrefs.save(); Hotkeys.reload()
                    },
                    enabled = (hkRegion != DesktopPrefs.hotkeyRegion || hkFull != DesktopPrefs.hotkeyFull) && hkRegion != hkFull,
                ) { Text("Áp dụng") }
                TextButton(onClick = { hkRegion = DesktopPrefs.DEF_REGION; hkFull = DesktopPrefs.DEF_FULL }) { Text("Về mặc định") }
            }
            Text("Windows giữ tổ hợp phím cho TNL SnapNote nên phần mềm đang mở sẽ không nhận phím này.", fontSize = 12.sp, color = C.Muted)
        }

        Group("Chụp & khởi động") {
            Text("Chờ sau khi ẩn cửa sổ app: ${delay.toInt()} ms", fontSize = 14.sp)
            Slider(delay, { delay = it }, valueRange = 150f..1000f, steps = 16, onValueChangeFinished = {
                DesktopPrefs.captureDelayMs = delay.toInt(); DesktopPrefs.save()
            })
            SwitchRow("Tự chạy khi khởi động Windows", autostart, "Chạy ẩn dưới khay hệ thống để phím tắt luôn dùng được") {
                autostart = it; DesktopPrefs.autostart = it; DesktopPrefs.save(); Autostart.apply(it)
            }
        }

        Group("Thông tin") {
            Text("TNL SnapNote cho Windows · ${DesktopPrefs.version}", fontSize = 13.sp)
            Text("Dữ liệu trên máy: ${DataDirs.base.absolutePath}", fontSize = 12.sp, color = C.Muted)
            OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(DataDirs.base) } }) { Text("Mở thư mục dữ liệu") }
        }
    }
}

@Composable
private fun HotkeyRow(label: String, spec: HotkeySpec, onChange: (HotkeySpec) -> Unit) {
    var keyMenu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, modifier = Modifier.width(150.dp))
        listOf("Ctrl" to HotkeySpec.MOD_CONTROL, "Alt" to HotkeySpec.MOD_ALT, "Shift" to HotkeySpec.MOD_SHIFT, "Win" to HotkeySpec.MOD_WIN).forEach { (n, m) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(spec.mods and m != 0, { on ->
                    val nm = if (on) spec.mods or m else spec.mods and m.inv()
                    if (nm != 0) onChange(spec.copy(mods = nm))
                })
                Text(n, fontSize = 13.sp)
            }
        }
        Text(" + ", fontSize = 14.sp)
        Box {
            OutlinedButton(onClick = { keyMenu = true }) { Text(spec.key) }
            DropdownMenu(keyMenu, { keyMenu = false }) {
                HotkeySpec.KEYS.forEach { k -> DropdownMenuItem(text = { Text(k) }, onClick = { keyMenu = false; onChange(spec.copy(key = k)) }) }
            }
        }
    }
}

// ======================= Xuất PDF =======================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportContent(onClose: () -> Unit) {
    val nb by NoteRepository.state.collectAsState()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(AppState.exportPreselect) }
    var cover by remember { mutableStateOf(true) }
    var stamps by remember { mutableStateOf(true) }
    var quality by remember { mutableStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var result by remember { mutableStateOf<String?>(null) }
    val dims = listOf(900, 1400, 2400)
    val cardsSel = nb.topics.flatMap { nb.cardsOf(it.id) }.filter { it.id in selected }
    val opts = PdfExport.Options(cover, stamps, dims[quality])
    val est = PdfExport(nb).estimatePages(cardsSel, opts)

    Column(Modifier.fillMaxSize().background(C.Bg)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Chọn thẻ cần xuất", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    selected = if (selected.size == nb.cards.size) emptySet() else nb.cards.map { it.id }.toSet()
                }) { Text(if (selected.size == nb.cards.size && nb.cards.isNotEmpty()) "Bỏ chọn" else "Chọn tất cả") }
            }
            nb.topics.forEach { t ->
                val cards = nb.cardsOf(t.id)
                Surface(shape = RoundedCornerShape(12.dp), color = Color.White, modifier = Modifier.fillMaxWidth().border(1.dp, C.Line, RoundedCornerShape(12.dp))) {
                    Column {
                        val n = cards.count { it.id in selected }
                        val st = when { n == 0 -> ToggleableState.Off; n == cards.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TriStateCheckbox(st, {
                                selected = if (st == ToggleableState.On) selected - cards.map { it.id }.toSet() else selected + cards.map { it.id }
                            }, enabled = cards.isNotEmpty())
                            Text(t.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text("$n/${cards.size} thẻ", fontSize = 12.sp, color = C.Muted, modifier = Modifier.padding(end = 12.dp))
                        }
                        cards.forEach { c ->
                            HorizontalDivider(color = C.Sep)
                            Row(
                                Modifier.fillMaxWidth().clickable { selected = if (c.id in selected) selected - c.id else selected + c.id }.padding(start = 28.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(c.id in selected, { on -> selected = if (on) selected + c.id else selected - c.id })
                                Text(c.title, modifier = Modifier.weight(1f))
                                Text("${nb.pagesOf(c.id)} trang", fontSize = 12.sp, color = C.Muted)
                            }
                        }
                    }
                }
            }
            Text("Tuỳ chọn", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            Surface(shape = RoundedCornerShape(12.dp), color = Color.White, modifier = Modifier.fillMaxWidth().border(1.dp, C.Line, RoundedCornerShape(12.dp))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwitchRow("Trang bìa + mục lục", cover) { cover = it }
                    SwitchRow("Ghi ngày giờ chụp dưới ảnh", stamps) { stamps = it }
                    Text("Chất lượng ảnh", fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Nhẹ (Zalo)", "Vừa", "Gốc").forEachIndexed { i, s -> FilterChip(quality == i, { quality = i }, label = { Text(s) }) }
                    }
                }
            }
        }
        Surface(color = Color.White) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                result?.let { Text(it, fontSize = 12.sp, color = C.Brand) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (cardsSel.isEmpty()) "Chưa chọn thẻ nào" else "${cardsSel.size} thẻ · $est trang A4", fontSize = 13.sp, color = C.Muted, modifier = Modifier.weight(1f))
                    TextButton(onClick = onClose) { Text("Đóng") }
                    Button(enabled = cardsSel.isNotEmpty() && !busy, onClick = {
                        val dir = File(System.getProperty("user.home"), "Documents/TNL SnapNote").apply { mkdirs() }
                        val name = "TNL_SnapNote_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".pdf"
                        val chooser = JFileChooser(dir).apply {
                            dialogTitle = "Lưu PDF"
                            fileFilter = FileNameExtensionFilter("PDF", "pdf")
                            selectedFile = File(dir, name)
                        }
                        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return@Button
                        var out = chooser.selectedFile
                        if (!out.name.lowercase().endsWith(".pdf")) out = File(out.parentFile, out.name + ".pdf")
                        busy = true; progress = 0f; result = null
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching {
                                    PdfExport(nb).export(cardsSel, opts, out) { d, tot -> progress = if (tot > 0) d / tot.toFloat() else 1f }
                                }.isSuccess
                            }
                            busy = false
                            if (ok) {
                                result = "Đã lưu: ${out.absolutePath}"
                                runCatching { Desktop.getDesktop().open(out) }
                            } else result = "Xuất PDF lỗi"
                        }
                    }) { Text(if (busy) "Đang xuất…" else "Xuất PDF", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Suppress("unused")
private val keepHeight = Modifier.height(1.dp)
