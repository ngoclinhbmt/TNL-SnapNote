package com.tnl.snapnote.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.LineWeight
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.PanoramaFishEye
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tnl.snapnote.data.AnnType
import com.tnl.snapnote.data.Annotation
import com.tnl.snapnote.data.Entry
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.desktop.AppState
import com.tnl.snapnote.desktop.DesktopPrefs
import com.tnl.snapnote.desktop.EditorRequest
import com.tnl.snapnote.desktop.Render
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.min

private val palette = listOf(
    0xFFD92D20.toInt(), 0xFFFFC21A.toInt(), 0xFF1E6FE8.toInt(),
    0xFF17A34A.toInt(), 0xFF111111.toInt(), 0xFFFFFFFF.toInt(),
)
private val strokes = listOf(0.004f, 0.006f, 0.010f)

/** Đóng trình sửa. next = true: ẩn xuống khay để chụp tiếp. */
object EditorActions {
    var undo: (() -> Unit)? = null

    fun close(req: EditorRequest, saved: Boolean, next: Boolean) {
        AppState.editor = null
        if (req.fromCapture && next && saved) {
            AppState.notify("Đã lưu ảnh", "Bấm ${DesktopPrefs.hotkeyRegion.label()} để chụp tiếp")
        } else {
            AppState.selectedCardId = req.cardId
            AppState.showMain()
        }
    }

    fun discard(req: EditorRequest) {
        if (req.entryId == null) NoteRepository.imageFile(req.imageFile).delete()
        close(req, saved = false, next = false)
    }
}

@Composable
fun EditorScreen(req: EditorRequest) {
    val nb = NoteRepository.snapshot()
    val existing: Entry? = req.entryId?.let { nb.entry(it) }
    val card = nb.card(req.cardId)
    val entries = nb.entriesOf(req.cardId)
    val index = if (existing != null) entries.indexOfFirst { it.id == existing.id } + 1 else entries.size + 1

    var base by remember { mutableStateOf<BufferedImage?>(null) }
    LaunchedEffect(req.imageFile) {
        base = withContext(Dispatchers.IO) { runCatching { Render.toRgb(ImageIO.read(NoteRepository.imageFile(req.imageFile))) }.getOrNull() }
    }
    val anns = remember { mutableStateListOf<Annotation>().apply { addAll(existing?.annotations ?: emptyList()) } }
    var draft by remember { mutableStateOf<Annotation?>(null) }
    var tool by remember { mutableStateOf(AnnType.OVAL) }
    var colorIdx by remember { mutableStateOf(0) }
    var strokeIdx by remember { mutableStateOf(1) }
    var desc by remember { mutableStateOf(existing?.description ?: "") }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var textPos by remember { mutableStateOf<Offset?>(null) }
    var askDiscard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    EditorActions.undo = { if (anns.isNotEmpty()) anns.removeAt(anns.lastIndex) }

    // Ảnh ghép sẵn đánh dấu (vẽ lại khi danh sách đánh dấu đổi).
    val annList = anns.toList()
    val composite: ImageBitmap? = remember(base, annList) { base?.let { Render.compose(it, annList).toComposeImageBitmap() } }

    val imgW = base?.width ?: req.width
    val imgH = base?.height ?: req.height
    val fit: Rect = remember(boxSize, imgW, imgH) {
        val pad = 16f
        val cw = boxSize.width - pad * 2; val ch = boxSize.height - pad * 2
        if (cw <= 0 || ch <= 0 || imgW <= 0 || imgH <= 0) Rect(0f, 0f, 1f, 1f)
        else {
            val s = min(min(cw / imgW, ch / imgH), 1.5f)
            val w = imgW * s; val h = imgH * s
            val l = (boxSize.width - w) / 2f; val t = (boxSize.height - h) / 2f
            Rect(l, t, l + w, t + h)
        }
    }
    fun norm(o: Offset) = Offset(((o.x - fit.left) / fit.width).coerceIn(0f, 1f), ((o.y - fit.top) / fit.height).coerceIn(0f, 1f))
    val color = palette[colorIdx]
    val sw = strokes[strokeIdx]

    fun save(next: Boolean) {
        if (existing == null) {
            if (!Pagination.canAdd(entries, desc.length)) { error = "Thẻ con đã đủ ${Pagination.MAX_PAGES} trang – tạo thẻ con mới"; return }
            val e = NoteRepository.addEntry(req.cardId, req.imageFile, imgW, imgH, desc, anns.toList(), req.createdAt)
            AppState.selectedEntryId = e.id
        } else {
            NoteRepository.updateEntry(existing.id, desc, anns.toList())
        }
        EditorActions.close(req, saved = true, next = next)
    }

    Column(Modifier.fillMaxSize().background(C.Bg)) {
        Surface(color = Color.White) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ảnh $index · ${card?.title ?: ""}", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        "${nb.topic(card?.topicId ?: "")?.name ?: ""} · ${imgW}×${imgH}px · Ctrl+Z hoàn tác",
                        fontSize = 12.sp, color = C.Muted,
                    )
                }
                // Công cụ
                Tool(tool == AnnType.OVAL, { tool = AnnType.OVAL }) { Icon(Icons.Default.PanoramaFishEye, "Khoanh oval") }
                Tool(tool == AnnType.RECT, { tool = AnnType.RECT }) { Icon(Icons.Default.CropSquare, "Khung") }
                Tool(tool == AnnType.ARROW, { tool = AnnType.ARROW }) { Icon(Icons.Default.NorthEast, "Mũi tên") }
                Tool(tool == AnnType.TEXT, { tool = AnnType.TEXT }) { Icon(Icons.Default.TextFields, "Chữ") }
                Tool(tool == AnnType.PEN, { tool = AnnType.PEN }) { Icon(Icons.Default.Draw, "Bút") }
                Spacer(Modifier.width(8.dp))
                palette.forEachIndexed { i, c ->
                    Box(
                        Modifier.padding(3.dp).size(if (i == colorIdx) 24.dp else 20.dp).background(Color(c), CircleShape)
                            .border(if (i == colorIdx) 2.dp else 1.dp, C.Ink, CircleShape)
                            .pointerInput(i) { detectTapGestures { colorIdx = i } },
                    )
                }
                IconButton(onClick = { strokeIdx = (strokeIdx + 1) % strokes.size }) { Icon(Icons.Default.LineWeight, "Độ dày nét ${strokeIdx + 1}") }
                IconButton(onClick = { if (anns.isNotEmpty()) anns.removeAt(anns.lastIndex) }, enabled = anns.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Hoàn tác")
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().background(C.Ink).onSizeChanged { boxSize = it }) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(tool, colorIdx, strokeIdx, fit) {
                    if (tool == AnnType.TEXT) {
                        detectTapGestures(onTap = { o -> textPos = norm(o) })
                    } else {
                        detectDragGestures(
                            onDragStart = { o ->
                                val n = norm(o)
                                draft = Annotation(tool, color, sw, if (tool == AnnType.PEN) listOf(n.x, n.y) else listOf(n.x, n.y, n.x, n.y))
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val n = norm(change.position)
                                draft = draft?.let { d ->
                                    if (d.type == AnnType.PEN) d.copy(pts = d.pts + listOf(n.x, n.y))
                                    else d.copy(pts = listOf(d.pts[0], d.pts[1], n.x, n.y))
                                }
                            },
                            onDragEnd = {
                                draft?.let { d ->
                                    val ok = if (d.type == AnnType.PEN) d.pts.size >= 4
                                    else abs(d.pts[2] - d.pts[0]) > 0.005f || abs(d.pts[3] - d.pts[1]) > 0.005f
                                    if (ok) anns.add(d)
                                }
                                draft = null
                            },
                            onDragCancel = { draft = null },
                        )
                    }
                }
            ) {
                composite?.let {
                    drawImage(
                        it, srcOffset = IntOffset.Zero, srcSize = IntSize(it.width, it.height),
                        dstOffset = IntOffset(fit.left.toInt(), fit.top.toInt()),
                        dstSize = IntSize(fit.width.toInt(), fit.height.toInt()),
                    )
                }
                draft?.let { d ->
                    val c = Color(d.color)
                    val st = Stroke(width = maxOf(1f, d.strokeW * min(fit.width, fit.height)), cap = StrokeCap.Round)
                    fun px(i: Int) = fit.left + d.pts[i] * fit.width
                    fun py(i: Int) = fit.top + d.pts[i] * fit.height
                    when (d.type) {
                        AnnType.RECT, AnnType.OVAL -> {
                            val tl = Offset(minOf(px(0), px(2)), minOf(py(1), py(3)))
                            val sz = Size(abs(px(2) - px(0)), abs(py(3) - py(1)))
                            if (d.type == AnnType.RECT) drawRect(c, tl, sz, style = st) else drawOval(c, tl, sz, style = st)
                        }
                        AnnType.ARROW -> drawLine(c, Offset(px(0), py(1)), Offset(px(2), py(3)), strokeWidth = st.width, cap = StrokeCap.Round)
                        AnnType.PEN -> {
                            val path = Path().apply {
                                moveTo(px(0), py(1))
                                var i = 2
                                while (i + 1 < d.pts.size) { lineTo(px(i), py(i + 1)); i += 2 }
                            }
                            drawPath(path, c, style = st)
                        }
                        AnnType.TEXT, AnnType.NUMBER -> Unit
                    }
                }
            }
            if (base == null) Text("Đang mở ảnh…", color = Color.White, modifier = Modifier.align(Alignment.Center))
        }

        Surface(color = Color.White) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    OutlinedTextField(
                        desc, { desc = it }, label = { Text("Mô tả ảnh") },
                        modifier = Modifier.fillMaxWidth().height(110.dp),
                    )
                    Text(
                        if (desc.length > Pagination.LONG_DESC) "${desc.length} ký tự · mô tả dài – ảnh này sẽ chiếm cả trang"
                        else "${desc.length} ký tự · ≤ ${Pagination.LONG_DESC} ký tự: 2 ảnh/trang",
                        fontSize = 11.sp, color = if (desc.length > Pagination.LONG_DESC) C.Warn else C.Muted,
                    )
                    error?.let { Text(it, color = C.Red, fontSize = 12.sp) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(260.dp)) {
                    if (req.fromCapture && existing == null) {
                        Button(
                            onClick = { save(next = true) }, enabled = base != null,
                            colors = ButtonDefaults.buttonColors(containerColor = C.Red),
                            modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp),
                        ) { Text("Next — chụp tiếp", fontWeight = FontWeight.SemiBold) }
                        OutlinedButton(onClick = { save(next = false) }, enabled = base != null, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                            Text("Lưu & xong")
                        }
                    } else {
                        Button(onClick = { save(next = false) }, enabled = base != null, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(12.dp)) {
                            Text("Lưu", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    TextButton(onClick = { askDiscard = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (existing == null) "Bỏ ảnh này" else "Huỷ thay đổi", color = C.Red)
                    }
                }
            }
        }
    }

    textPos?.let { pos ->
        var t by remember(pos) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { textPos = null },
            title = { Text("Thêm chữ") },
            text = { OutlinedTextField(t, { t = it }, placeholder = { Text("Ví dụ: Sai độ cao") }) },
            confirmButton = {
                TextButton(onClick = {
                    if (t.isNotBlank()) anns.add(Annotation(AnnType.TEXT, color, sw, listOf(pos.x, pos.y), t.trim(), 0.03f + strokeIdx * 0.006f))
                    textPos = null
                }) { Text("Thêm") }
            },
            dismissButton = { TextButton(onClick = { textPos = null }) { Text("Huỷ") } },
        )
    }
    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(if (existing == null) "Bỏ ảnh này?" else "Bỏ thay đổi?") },
            text = { Text(if (existing == null) "Ảnh vừa chụp và phần đánh dấu sẽ không được lưu." else "Các chỉnh sửa chưa lưu sẽ mất.") },
            confirmButton = { TextButton(onClick = { askDiscard = false; EditorActions.discard(req) }) { Text("Bỏ", color = C.Red) } },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Tiếp tục sửa") } },
        )
    }
}

@Composable
private fun Tool(selected: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (selected) C.RedSoft else Color.Transparent,
            contentColor = if (selected) C.Red else C.Ink,
        ),
    ) { icon() }
}
