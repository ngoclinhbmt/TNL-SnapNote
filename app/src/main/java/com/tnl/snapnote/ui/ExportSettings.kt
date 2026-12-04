package com.tnl.snapnote.ui

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as GIcon
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.tnl.snapnote.sync.SyncManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.tnl.snapnote.BuildConfig
import com.tnl.snapnote.capture.CaptureTileService
import com.tnl.snapnote.data.Notebook
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.data.Prefs
import com.tnl.snapnote.pdf.PdfExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ======================= Xuất PDF =======================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(nb: Notebook, modifier: Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember {
        mutableStateOf(ExportState.preselect?.also { ExportState.preselect = null } ?: emptySet())
    }
    var cover by remember { mutableStateOf(true) }
    var stamps by remember { mutableStateOf(true) }
    var quality by remember { mutableStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var lastFile by remember { mutableStateOf<File?>(null) }

    val dims = listOf(900, 1400, 2400)
    val cardsSel = nb.topics.flatMap { nb.cardsOf(it.id) }.filter { it.id in selected }
    val opts = PdfExporter.Options(cover, stamps, dims[quality])
    val estPages = PdfExporter(nb).estimatePages(cardsSel, opts)

    Column(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Xuất PDF", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(
                        if (selected.size == nb.cards.size && nb.cards.isNotEmpty()) "Bỏ chọn" else "Chọn tất cả",
                        color = TnlColors.Brand, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                        modifier = Modifier.clickable {
                            selected = if (selected.size == nb.cards.size) emptySet() else nb.cards.map { it.id }.toSet()
                        }.padding(8.dp),
                    )
                }
                Text("Chọn thẻ cần xuất", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TnlColors.Muted)
            }
            nb.topics.forEach { t ->
                val cards = nb.cardsOf(t.id)
                item(key = t.id) {
                    Surface(shape = RoundedCornerShape(14.dp), color = Color.White, modifier = Modifier.border(1.dp, TnlColors.Line, RoundedCornerShape(14.dp))) {
                        Column {
                            val n = cards.count { it.id in selected }
                            val st = when { n == 0 -> ToggleableState.Off; n == cards.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                TriStateCheckbox(state = st, onClick = {
                                    selected = if (st == ToggleableState.On) selected - cards.map { it.id }.toSet() else selected + cards.map { it.id }
                                }, enabled = cards.isNotEmpty())
                                Text(t.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Text("$n/${cards.size} thẻ", fontSize = 12.sp, color = TnlColors.Muted, modifier = Modifier.padding(end = 12.dp))
                            }
                            cards.forEach { c ->
                                HorizontalDivider(color = Color(0xFFEEECE7))
                                Row(
                                    Modifier.fillMaxWidth().clickable {
                                        selected = if (c.id in selected) selected - c.id else selected + c.id
                                    }.padding(start = 32.dp, end = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = c.id in selected, onCheckedChange = { on -> selected = if (on) selected + c.id else selected - c.id })
                                    Text(c.title, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                    Text("${nb.pagesOf(c.id)} trang", fontSize = 12.sp, color = TnlColors.Muted)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Spacer(Modifier.height(4.dp))
                Text("Tuỳ chọn", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TnlColors.Muted)
                Surface(shape = RoundedCornerShape(14.dp), color = Color.White, modifier = Modifier.padding(top = 6.dp).border(1.dp, TnlColors.Line, RoundedCornerShape(14.dp))) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        SwitchRow("Trang bìa + mục lục", cover) { cover = it }
                        SwitchRow("Ghi ngày giờ chụp dưới ảnh", stamps) { stamps = it }
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text("Chất lượng ảnh", fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Nhẹ (Zalo)", "Vừa", "Gốc").forEachIndexed { i, s ->
                                    FilterChip(selected = quality == i, onClick = { quality = i }, label = { Text(s) })
                                }
                            }
                        }
                    }
                }
            }
        }
        Surface(color = Color.White) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text(
                    if (cardsSel.isEmpty()) "Chưa chọn thẻ nào" else "${cardsSel.size} thẻ · $estPages trang A4",
                    fontSize = 12.sp, color = TnlColors.Muted, modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Button(
                    enabled = cardsSel.isNotEmpty() && !busy,
                    onClick = {
                        busy = true; progress = 0f
                        scope.launch {
                            val f = withContext(Dispatchers.IO) {
                                runCatching {
                                    val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
                                    dir.listFiles()?.forEach { it.delete() }
                                    val name = "TNL_SnapNote_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".pdf"
                                    val out = File(dir, name)
                                    PdfExporter(nb).export(cardsSel, opts, out) { d, tot -> progress = if (tot > 0) d / tot.toFloat() else 1f }
                                    out
                                }.getOrNull()
                            }
                            busy = false
                            if (f == null) Toast.makeText(ctx, "Xuất PDF lỗi", Toast.LENGTH_LONG).show()
                            else { lastFile = f; sharePdf(ctx, f) }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
                ) { Text(if (busy) "Đang xuất…" else "Xuất PDF & chia sẻ", fontWeight = FontWeight.SemiBold) }
                lastFile?.let { f ->
                    OutlinedButton(
                        onClick = { saveToDownloads(ctx, f) },
                        modifier = Modifier.fillMaxWidth().height(44.dp), shape = RoundedCornerShape(14.dp),
                    ) { Text("Lưu ${f.name} vào Downloads") }
                }
            }
        }
    }
}

private fun sharePdf(ctx: Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, "Chia sẻ PDF"))
}

private fun saveToDownloads(ctx: Context, f: File) {
    if (Build.VERSION.SDK_INT < 29) {
        Toast.makeText(ctx, "Máy Android này hãy dùng nút Chia sẻ để lưu", Toast.LENGTH_LONG).show(); return
    }
    val ok = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, f.name)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/TNL SnapNote")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("insert")
        ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: error("open")
    }.isSuccess
    Toast.makeText(ctx, if (ok) "Đã lưu vào Downloads/TNL SnapNote" else "Không lưu được", Toast.LENGTH_LONG).show()
}

@Composable
private fun SwitchRow(label: String, value: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp)
            if (sub != null) Text(sub, fontSize = 12.sp, color = TnlColors.Muted)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

// ======================= Cài đặt =======================

@Composable
fun SettingsScreen(prefs: Prefs, account: AccountController, modifier: Modifier) {
    val ctx = LocalContext.current
    var autoSync by remember { mutableStateOf(prefs.autoSync) }
    var wifiOnly by remember { mutableStateOf(prefs.wifiOnly) }
    val sync by SyncManager.status.collectAsState()
    var crop by remember { mutableStateOf(prefs.cropStatusBar) }
    var bubble by remember { mutableStateOf(prefs.showBubble) }
    var delay by remember { mutableStateOf(prefs.captureDelayMs.toFloat()) }
    var size by remember { mutableStateOf(prefs.bubbleSizeDp.toFloat()) }
    var alpha by remember { mutableStateOf(prefs.bubbleAlpha) }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Cài đặt", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
        item {
            Group("Tài khoản") {
                val acc = account.account
                if (acc == null) {
                    Text(
                        "Chưa đăng nhập – dữ liệu chỉ lưu trên máy này. Đăng nhập Gmail để đồng bộ với Google Drive của tài khoản đó (thư mục \"TNL SnapNote\").",
                        fontSize = 13.sp, color = TnlColors.Muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                    Button(
                        onClick = { account.signIn() }, enabled = !account.busy,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text(if (account.busy) "Đang đăng nhập…" else "Đăng nhập bằng Google", fontWeight = FontWeight.SemiBold) }
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(acc)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(acc.name ?: acc.email, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(acc.email, fontSize = 13.sp, color = TnlColors.Muted)
                        }
                    }
                    val fmt = remember { SimpleDateFormat("HH:mm dd/MM/yyyy", Locale.getDefault()) }
                    Text(
                        when {
                            sync.running -> sync.message ?: "Đang đồng bộ…"
                            sync.message != null -> sync.message!!
                            sync.lastAt > 0 -> "Đồng bộ lần cuối: ${fmt.format(Date(sync.lastAt))}"
                            else -> "Chưa đồng bộ lần nào"
                        },
                        fontSize = 13.sp,
                        color = if (sync.error) TnlColors.Red else TnlColors.Muted,
                        modifier = Modifier.padding(horizontal = 14.dp),
                    )
                    Text("Drive: My Drive / TNL SnapNote", fontSize = 12.sp, color = TnlColors.Muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
                    Button(
                        onClick = { account.syncNow() }, enabled = !sync.running && !account.busy,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text(if (sync.running) "Đang đồng bộ…" else "Đồng bộ ngay", fontWeight = FontWeight.SemiBold) }
                    SwitchRow("Tự đồng bộ", autoSync, "Khi mở app, sau khi chụp/sửa (gom 20 giây)") { autoSync = it; prefs.autoSync = it }
                    SwitchRow("Chỉ tự đồng bộ khi có Wi-Fi", wifiOnly, "Bấm \"Đồng bộ ngay\" vẫn chạy bằng 4G") { wifiOnly = it; prefs.wifiOnly = it }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { account.signIn() }, enabled = !account.busy, modifier = Modifier.weight(1f)) { Text("Đổi tài khoản") }
                        OutlinedButton(onClick = { account.signOut() }, modifier = Modifier.weight(1f)) { Text("Đăng xuất", color = TnlColors.Red) }
                    }
                    Text(
                        "Đăng xuất: dữ liệu vẫn giữ trên máy, chỉ ngừng đồng bộ.",
                        fontSize = 12.sp, color = TnlColors.Muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                }
            }
        }
        item {
            Group("Chụp màn hình") {
                SwitchRow("Tự cắt thanh trạng thái", crop, "Bỏ giờ, pin, biểu tượng thông báo ở ảnh dọc") { crop = it; prefs.cropStatusBar = it }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("Chờ sau khi ẩn nút: ${delay.toInt()} ms", fontSize = 14.sp)
                    Slider(value = delay, onValueChange = { delay = it }, onValueChangeFinished = { prefs.captureDelayMs = delay.toInt() }, valueRange = 100f..600f, steps = 9)
                    Text("Tăng lên nếu ảnh vẫn dính nút nổi", fontSize = 12.sp, color = TnlColors.Muted)
                }
            }
        }
        item {
            Group("Nút nổi") {
                SwitchRow("Hiện nút nổi khi có phiên", bubble, "Tắt thì chụp bằng ô \"TNL chụp\" trong Quick Settings") { bubble = it; prefs.showBubble = it }
                Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("Cỡ nút: ${size.toInt()} dp", fontSize = 14.sp)
                    Slider(value = size, onValueChange = { size = it }, onValueChangeFinished = { prefs.bubbleSizeDp = size.toInt() }, valueRange = 32f..60f, steps = 6)
                    Text("Độ mờ: ${(alpha * 100).toInt()}%", fontSize = 14.sp)
                    Slider(value = alpha, onValueChange = { alpha = it }, onValueChangeFinished = { prefs.bubbleAlpha = alpha }, valueRange = 0.3f..1f)
                    Text("Áp dụng từ phiên chụp sau. Kéo nút để đổi chỗ – nút tự nép vào mép.", fontSize = 12.sp, color = TnlColors.Muted)
                }
                OutlinedButton(
                    onClick = { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text(if (Settings.canDrawOverlays(ctx)) "Quyền hiển thị trên app khác: đã bật" else "Cấp quyền hiển thị trên app khác") }
            }
        }
        item {
            Group("Ô Quick Settings") {
                Text(
                    "Kéo thanh thông báo xuống → sửa (bút chì) → kéo ô \"TNL chụp\" vào. Khi có phiên, bấm ô này để chụp: app chờ thanh thông báo thu lại rồi mới chụp.",
                    fontSize = 13.sp, color = TnlColors.Muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
                if (Build.VERSION.SDK_INT >= 33) {
                    OutlinedButton(
                        onClick = {
                            val sbm = ctx.getSystemService(StatusBarManager::class.java)
                            sbm.requestAddTileService(
                                ComponentName(ctx, CaptureTileService::class.java), "TNL chụp",
                                GIcon.createWithResource(ctx, com.tnl.snapnote.R.drawable.ic_tile), ctx.mainExecutor,
                            ) { }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text("Thêm ô \"TNL chụp\" vào Quick Settings") }
                }
            }
        }
        item {
            Group("Thông tin") {
                Text(
                    "TNL SnapNote ${BuildConfig.VERSION_NAME}\nGiới hạn ${Pagination.MAX_PAGES} trang A4 mỗi thẻ con · 2 ảnh/trang",
                    fontSize = 13.sp, color = TnlColors.Muted, modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

@Composable
private fun Avatar(acc: GAccount) {
    val bmp by produceState<android.graphics.Bitmap?>(null, acc.photo) {
        value = acc.photo?.let { url ->
            withContext(Dispatchers.IO) {
                runCatching { java.net.URL(url).openStream().use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull()
            }
        }
    }
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(TnlColors.Brand),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text((acc.name ?: acc.email).take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TnlColors.Muted, modifier = Modifier.padding(bottom = 6.dp))
        Surface(shape = RoundedCornerShape(14.dp), color = Color.White, modifier = Modifier.fillMaxWidth().border(1.dp, TnlColors.Line, RoundedCornerShape(14.dp))) {
            Column(Modifier.padding(vertical = 6.dp)) { content() }
        }
    }
}
