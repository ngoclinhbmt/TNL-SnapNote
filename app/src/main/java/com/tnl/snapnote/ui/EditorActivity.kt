package com.tnl.snapnote.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tnl.snapnote.capture.CaptureService
import com.tnl.snapnote.data.AnnType
import com.tnl.snapnote.data.Annotation
import com.tnl.snapnote.data.AnnotationOps
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.render.AnnotationRenderer
import com.tnl.snapnote.render.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

class EditorActivity : ComponentActivity() {

    companion object {
        const val EXTRA_CARD = "card"
        const val EXTRA_NEW_IMAGE = "newImage"
        const val EXTRA_W = "w"
        const val EXTRA_H = "h"
        const val EXTRA_FROM_SESSION = "fromSession"
        const val EXTRA_ENTRY = "entry"
    }

    private var fromSession = false
    private var reported = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NoteRepository.init(filesDir)
        fromSession = intent.getBooleanExtra(EXTRA_FROM_SESSION, false)
        val entryId = intent.getStringExtra(EXTRA_ENTRY)
        val nb = NoteRepository.state.value
        val existing = entryId?.let { nb.entry(it) }
        val cardId = existing?.cardId ?: intent.getStringExtra(EXTRA_CARD) ?: ""
        val card = nb.card(cardId)
        val newImage = intent.getStringExtra(EXTRA_NEW_IMAGE)
        val imageName = existing?.imageFile ?: newImage
        if (card == null || imageName == null) { finishSession(true); return }
        val topic = nb.topic(card.topicId)
        val entries = nb.entriesOf(cardId)
        val index = if (existing != null) entries.indexOfFirst { it.id == existing.id } + 1 else entries.size + 1
        val w = existing?.width ?: intent.getIntExtra(EXTRA_W, 1)
        val h = existing?.height ?: intent.getIntExtra(EXTRA_H, 1)
        val createdAt = existing?.createdAt ?: System.currentTimeMillis()

        setContent {
            TnlTheme {
                EditorScreen(
                    title = "Ảnh $index · ${card.title}",
                    subtitle = topic?.name ?: "",
                    imageName = imageName,
                    imgW = w, imgH = h,
                    initialAnns = existing?.annotations ?: emptyList(),
                    initialDesc = existing?.description ?: "",
                    isNew = existing == null,
                    fromSession = fromSession,
                    pageInfo = { descLen ->
                        val fake = entries.filterNot { it.id == existing?.id } +
                            com.tnl.snapnote.data.Entry("_", cardId, "", w, h, "x".repeat(min(descLen, Pagination.LONG_DESC + 1)), 0, Double.MAX_VALUE)
                        Pagination.pageCount(fake)
                    },
                    onDiscard = {
                        if (existing == null) NoteRepository.imageFile(imageName).delete()
                        finishSession(true)
                    },
                    onSave = { desc, anns, next ->
                        if (existing == null) {
                            if (!Pagination.canAdd(entries, desc.length)) {
                                Toast.makeText(this, "Thẻ con đã đủ ${Pagination.MAX_PAGES} trang – tạo thẻ con mới", Toast.LENGTH_LONG).show()
                                return@EditorScreen
                            }
                            NoteRepository.addEntry(cardId, imageName, w, h, desc, anns, createdAt)
                        } else {
                            NoteRepository.updateEntry(existing.id, desc, anns)
                        }
                        if (fromSession && !next) {
                            startActivity(Intent(this, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra(MainActivity.EXTRA_OPEN_CARD, cardId))
                        }
                        finishSession(next)
                    },
                )
            }
        }
    }

    private fun finishSession(continueSession: Boolean) {
        if (fromSession && !reported) {
            reported = true
            CaptureService.instance?.onEditorClosed(continueSession)
        }
        finish()
    }

    override fun onDestroy() {
        if (fromSession && !reported && isFinishing) {
            reported = true
            CaptureService.instance?.onEditorClosed(true)
        }
        super.onDestroy()
    }
}

private val palette = listOf(
    0xFFD92D20.toInt(), 0xFFFFC21A.toInt(), 0xFF1E6FE8.toInt(),
    0xFF17A34A.toInt(), 0xFF111111.toInt(), 0xFFFFFFFF.toInt(),
)
private val strokes = listOf(0.005f, 0.008f, 0.013f)

private enum class Tool { SELECT, OVAL, RECT, ARROW, TEXT, PEN, NUMBER }

/** Đang kéo gì khi ở công cụ Chọn. */
private sealed class DragMode {
    data object Move : DragMode()
    data class Corner(val fx: Float, val fy: Float) : DragMode()
    data class ArrowEnd(val index: Int) : DragMode()
}

private fun distToSegment(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val dx = x2 - x1; val dy = y2 - y1
    val len2 = dx * dx + dy * dy
    val t = if (len2 == 0f) 0f else (((px - x1) * dx + (py - y1) * dy) / len2).coerceIn(0f, 1f)
    val cx = x1 + t * dx; val cy = y1 + t * dy
    return kotlin.math.hypot(px - cx, py - cy)
}

@Composable
private fun EditorScreen(
    title: String,
    subtitle: String,
    imageName: String,
    imgW: Int,
    imgH: Int,
    initialAnns: List<Annotation>,
    initialDesc: String,
    isNew: Boolean,
    fromSession: Boolean,
    pageInfo: (Int) -> Int,
    onDiscard: () -> Unit,
    onSave: (String, List<Annotation>, Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val tolPx = with(density) { 16.dp.toPx() }
    val handlePx = with(density) { 9.dp.toPx() }

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(imageName) {
        bitmap = withContext(Dispatchers.IO) { ImageUtils.decodeSampled(NoteRepository.imageFile(imageName), 2048) }
    }
    val anns = remember { mutableStateListOf<Annotation>().apply { addAll(initialAnns) } }
    val history = remember { ArrayList<List<Annotation>>() }
    var historySize by remember { mutableStateOf(0) }
    var draft by remember { mutableStateOf<Annotation?>(null) }
    var tool by remember { mutableStateOf(Tool.OVAL) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var dragMode by remember { mutableStateOf<DragMode?>(null) }
    var colorIdx by remember { mutableStateOf(0) }
    var strokeIdx by remember { mutableStateOf(1) }
    var desc by remember { mutableStateOf(initialDesc) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var textPos by remember { mutableStateOf<Offset?>(null) }
    var editText by remember { mutableStateOf<Int?>(null) }
    var askDiscard by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }

    fun snapshot() { history.add(anns.toList()); historySize = history.size }
    fun commit(list: List<Annotation>) { snapshot(); anns.clear(); anns.addAll(list) }
    fun undo() {
        if (history.isEmpty()) return
        val last = history.removeAt(history.lastIndex)
        historySize = history.size
        anns.clear(); anns.addAll(last)
        selected = null
        editText = null
    }

    val changed = anns.toList() != initialAnns || desc != initialDesc
    BackHandler { if (isNew || changed) askDiscard = true else onDiscard() }

    val fit: RectF = remember(boxSize, imgW, imgH) {
        val pad = 12f
        val cw = boxSize.width - pad * 2; val ch = boxSize.height - pad * 2
        if (cw <= 0 || ch <= 0 || imgW <= 0 || imgH <= 0) RectF(0f, 0f, 1f, 1f)
        else {
            val s = min(cw / imgW, ch / imgH)
            val w = imgW * s; val h = imgH * s
            val l = (boxSize.width - w) / 2f; val t = (boxSize.height - h) / 2f
            RectF(l, t, l + w, t + h)
        }
    }
    fun norm(o: Offset) = Offset(
        ((o.x - fit.left) / fit.width()).coerceIn(0f, 1f),
        ((o.y - fit.top) / fit.height()).coerceIn(0f, 1f),
    )
    fun sx(v: Float) = fit.left + v * fit.width()
    fun sy(v: Float) = fit.top + v * fit.height()

    /** Nét trên cùng nằm dưới ngón tay. */
    fun hit(o: Offset): Int? {
        for (i in anns.indices.reversed()) {
            val a = anns[i]
            when (a.type) {
                AnnType.ARROW, AnnType.PEN -> {
                    val p = a.pts
                    var j = 0
                    while (j + 3 < p.size) {
                        if (distToSegment(o.x, o.y, sx(p[j]), sy(p[j + 1]), sx(p[j + 2]), sy(p[j + 3])) < tolPx) return i
                        j += 2
                    }
                }
                else -> {
                    val b = AnnotationRenderer.bounds(a, fit)
                    b.inset(-tolPx, -tolPx)
                    if (b.contains(o.x, o.y)) return i
                }
            }
        }
        return null
    }

    /** Các tay nắm của nét đang chọn: (vị trí màn hình, chế độ kéo). */
    fun handles(i: Int): List<Pair<Offset, DragMode>> {
        val a = anns.getOrNull(i) ?: return emptyList()
        val p = a.pts
        return when (a.type) {
            AnnType.RECT, AnnType.OVAL -> if (p.size < 4) emptyList() else {
                val l = min(p[0], p[2]); val r = maxOf(p[0], p[2]); val t = min(p[1], p[3]); val b = maxOf(p[1], p[3])
                listOf(
                    Offset(sx(l), sy(t)) to DragMode.Corner(r, b),
                    Offset(sx(r), sy(t)) to DragMode.Corner(l, b),
                    Offset(sx(l), sy(b)) to DragMode.Corner(r, t),
                    Offset(sx(r), sy(b)) to DragMode.Corner(l, t),
                )
            }
            AnnType.ARROW -> if (p.size < 4) emptyList() else listOf(
                Offset(sx(p[0]), sy(p[1])) to DragMode.ArrowEnd(0),
                Offset(sx(p[2]), sy(p[3])) to DragMode.ArrowEnd(1),
            )
            else -> emptyList()
        }
    }

    val color = palette[colorIdx]
    val sw = strokes[strokeIdx]

    fun pickColor(i: Int) {
        colorIdx = i
        selected?.let { s -> if (s in anns.indices) commit(anns.mapIndexed { k, a -> if (k == s) AnnotationOps.restyle(a, palette[i], null, null) else a }) }
    }
    fun cycleStroke() {
        strokeIdx = (strokeIdx + 1) % strokes.size
        selected?.let { s -> if (s in anns.indices) commit(anns.mapIndexed { k, a -> if (k == s) AnnotationOps.restyle(a, null, strokes[strokeIdx], strokeIdx) else a }) }
    }
    fun deleteSelected() {
        val s = selected ?: return
        if (s !in anns.indices) return
        commit(AnnotationOps.renumber(anns.filterIndexed { k, _ -> k != s }))
        selected = null
    }

    fun share() {
        if (sharing) return
        sharing = true
        val list = anns.toList()
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = AnnotationRenderer.renderFile(NoteRepository.imageFile(imageName), list, 4096) ?: error("no image")
                    val dir = java.io.File(ctx.cacheDir, "exports").apply { mkdirs() }
                    val f = java.io.File(dir, "TNL_SnapNote_${System.currentTimeMillis()}.jpg")
                    java.io.FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    bmp.recycle()
                    FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                }.getOrNull()
            }
            sharing = false
            if (uri == null) { Toast.makeText(ctx, "Không tạo được ảnh để chia sẻ", Toast.LENGTH_LONG).show(); return@launch }
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, "Chia sẻ ảnh"))
        }
    }

    Column(Modifier.fillMaxSize().background(TnlColors.Bg)) {
        // Top bar
        Surface(color = Color.White) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (isNew || changed) askDiscard = true else onDiscard() }) {
                    Icon(Icons.Default.Close, contentDescription = if (isNew) "Bỏ ảnh này" else "Đóng")
                }
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
                    Text("$subtitle · trang ${pageInfo(desc.length)} / ${Pagination.MAX_PAGES}", fontSize = 11.sp, color = TnlColors.Muted, maxLines = 1)
                }
                IconButton(onClick = { share() }, enabled = bitmap != null && !sharing) {
                    Icon(Icons.Default.Share, "Chia sẻ ảnh")
                }
            }
        }

        // Canvas
        Box(
            Modifier.weight(1f).fillMaxWidth().background(TnlColors.Ink)
                .onSizeChanged { boxSize = it }
        ) {
            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(tool, colorIdx, strokeIdx, fit) {
                        detectTapGestures(
                            onDoubleTap = if (tool == Tool.SELECT) { o ->
                                val i = hit(o)
                                if (i != null) { selected = i; if (anns[i].type == AnnType.TEXT) editText = i }
                            } else null,
                            onTap = { o ->
                                val n = norm(o)
                                when (tool) {
                                    Tool.TEXT -> textPos = n
                                    Tool.NUMBER -> commit(
                                        anns + Annotation(
                                            AnnType.NUMBER, color, sw, listOf(n.x, n.y),
                                            AnnotationOps.nextNumber(anns).toString(),
                                            AnnotationOps.NUMBER_RADIUS * (0.75f + strokeIdx * 0.25f),
                                        )
                                    )
                                    Tool.SELECT -> selected = hit(o)
                                    else -> Unit
                                }
                            },
                        )
                    }
                    .pointerInput(tool, colorIdx, strokeIdx, fit) {
                        if (tool == Tool.TEXT || tool == Tool.NUMBER) return@pointerInput
                        detectDragGestures(
                            onDragStart = { o ->
                                if (tool == Tool.SELECT) {
                                    val s = selected
                                    val h = s?.let { idx -> handles(idx).firstOrNull { (pos, _) -> (pos - o).getDistance() < tolPx * 1.4f } }
                                    if (s != null && h != null) {
                                        snapshot(); dragMode = h.second
                                    } else {
                                        val i = hit(o)
                                        selected = i
                                        if (i != null) { snapshot(); dragMode = DragMode.Move } else dragMode = null
                                    }
                                } else {
                                    val n = norm(o)
                                    val type = when (tool) {
                                        Tool.OVAL -> AnnType.OVAL; Tool.RECT -> AnnType.RECT
                                        Tool.ARROW -> AnnType.ARROW; else -> AnnType.PEN
                                    }
                                    draft = Annotation(type, color, sw, if (type == AnnType.PEN) listOf(n.x, n.y) else listOf(n.x, n.y, n.x, n.y))
                                }
                            },
                            onDrag = { change, delta ->
                                change.consume()
                                if (tool == Tool.SELECT) {
                                    val s = selected ?: return@detectDragGestures
                                    if (s !in anns.indices) return@detectDragGestures
                                    val n = norm(change.position)
                                    anns[s] = when (val m = dragMode) {
                                        DragMode.Move -> AnnotationOps.move(anns[s], delta.x / fit.width(), delta.y / fit.height())
                                        is DragMode.Corner -> anns[s].copy(pts = listOf(m.fx, m.fy, n.x, n.y))
                                        is DragMode.ArrowEnd -> AnnotationOps.setPoint(anns[s], m.index, n.x, n.y)
                                        null -> anns[s]
                                    }
                                } else {
                                    val n = norm(change.position)
                                    draft = draft?.let { d ->
                                        if (d.type == AnnType.PEN) d.copy(pts = d.pts + listOf(n.x, n.y))
                                        else d.copy(pts = listOf(d.pts[0], d.pts[1], n.x, n.y))
                                    }
                                }
                            },
                            onDragEnd = {
                                if (tool == Tool.SELECT) { dragMode = null; return@detectDragGestures }
                                draft?.let { d ->
                                    val ok = if (d.type == AnnType.PEN) d.pts.size >= 4
                                    else abs(d.pts[2] - d.pts[0]) > 0.01f || abs(d.pts[3] - d.pts[1]) > 0.01f
                                    if (ok) commit(anns + d)
                                }
                                draft = null
                            },
                            onDragCancel = { draft = null; dragMode = null },
                        )
                    }
            ) {
                val b = bitmap
                if (b != null) {
                    drawImage(
                        b.asImageBitmap(),
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(b.width, b.height),
                        dstOffset = IntOffset(fit.left.toInt(), fit.top.toInt()),
                        dstSize = IntSize(fit.width().toInt(), fit.height().toInt()),
                    )
                }
                drawIntoCanvas { c ->
                    val list = anns.toList() + listOfNotNull(draft)
                    AnnotationRenderer.draw(c.nativeCanvas, list, fit)
                }
                // Viền + tay nắm của nét đang chọn
                val s = selected
                if (tool == Tool.SELECT && s != null && s in anns.indices) {
                    val bb = AnnotationRenderer.bounds(anns[s], fit)
                    bb.inset(-handlePx, -handlePx)
                    drawRect(
                        color = Color.White,
                        topLeft = Offset(bb.left, bb.top),
                        size = Size(bb.width(), bb.height()),
                        style = Stroke(width = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))),
                    )
                    handles(s).forEach { (pos, _) ->
                        drawCircle(Color.White, radius = handlePx, center = pos)
                        drawCircle(TnlColors.Brand, radius = handlePx, center = pos, style = Stroke(width = 3f))
                    }
                }
            }
        }

        // Toolbar (cuộn ngang)
        Surface(color = Color.White) {
            Row(
                Modifier.fillMaxWidth().height(60.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolBtn(tool == Tool.SELECT, "Chọn", { tool = Tool.SELECT }) { Icon(Icons.Default.PanTool, "Chọn nét để kéo, sửa, xoá") }
                ToolBtn(tool == Tool.OVAL, "Khoanh oval", { tool = Tool.OVAL; selected = null }) { Icon(Icons.Default.PanoramaFishEye, "Khoanh oval") }
                ToolBtn(tool == Tool.RECT, "Khung", { tool = Tool.RECT; selected = null }) { Icon(Icons.Default.CropSquare, "Khung chữ nhật") }
                ToolBtn(tool == Tool.ARROW, "Mũi tên", { tool = Tool.ARROW; selected = null }) { Icon(Icons.Default.NorthEast, "Mũi tên") }
                ToolBtn(tool == Tool.TEXT, "Chữ", { tool = Tool.TEXT; selected = null }) { Icon(Icons.Default.TextFields, "Thêm chữ") }
                ToolBtn(tool == Tool.NUMBER, "Số", { tool = Tool.NUMBER; selected = null }) {
                    Text("${AnnotationOps.nextNumber(anns)}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                ToolBtn(tool == Tool.PEN, "Bút", { tool = Tool.PEN; selected = null }) { Icon(Icons.Default.Draw, "Bút vẽ tay") }
                Spacer(Modifier.width(6.dp))
                palette.forEachIndexed { i, c ->
                    Box(
                        Modifier.padding(3.dp).size(if (i == colorIdx) 26.dp else 22.dp)
                            .background(Color(c), CircleShape)
                            .border(if (i == colorIdx) 2.dp else 1.dp, TnlColors.Ink, CircleShape)
                            .clickable { pickColor(i) },
                    )
                }
                IconButton(modifier = Modifier.size(40.dp), onClick = { cycleStroke() }) {
                    Icon(Icons.Default.LineWeight, "Độ dày nét: ${strokeIdx + 1}")
                }
                IconButton(modifier = Modifier.size(40.dp), onClick = { undo() }, enabled = historySize > 0) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Hoàn tác")
                }
                if (selected != null && tool == Tool.SELECT) {
                    IconButton(modifier = Modifier.size(40.dp), onClick = { deleteSelected() }) {
                        Icon(Icons.Default.Delete, "Xoá nét đang chọn", tint = TnlColors.Red)
                    }
                }
            }
        }

        // Description
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = desc,
                onValueChange = { desc = it },
                modifier = Modifier.fillMaxWidth().height(112.dp),
                label = { Text("Mô tả ảnh") },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                shape = RoundedCornerShape(12.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                Text(
                    if (desc.length > Pagination.LONG_DESC) "Mô tả dài – ảnh này sẽ chiếm cả trang" else "Mô tả ≤ ${Pagination.LONG_DESC} ký tự: 2 ảnh/trang",
                    fontSize = 11.sp, color = if (desc.length > Pagination.LONG_DESC) TnlColors.Warn else TnlColors.Muted,
                    modifier = Modifier.weight(1f),
                )
                Text("${desc.length} ký tự", fontSize = 11.sp, color = TnlColors.Muted)
            }
        }

        // Actions
        Surface(color = Color.White) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (fromSession) {
                    OutlinedButton(
                        onClick = { onSave(desc, anns.toList(), false) },
                        modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                    ) { Text("Lưu & xong", fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = { onSave(desc, anns.toList(), true) },
                        modifier = Modifier.weight(1.5f).height(50.dp), shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TnlColors.Red),
                    ) {
                        Text("Next — chụp tiếp", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                    }
                } else {
                    OutlinedButton(
                        onClick = { if (changed) askDiscard = true else onDiscard() },
                        modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp),
                    ) { Text("Huỷ") }
                    Button(
                        onClick = { onSave(desc, anns.toList(), false) },
                        modifier = Modifier.weight(1.5f).height(50.dp), shape = RoundedCornerShape(14.dp),
                    ) { Text("Lưu", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }

    textPos?.let { pos ->
        var t by remember(pos) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { textPos = null },
            title = { Text("Thêm chữ") },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }, placeholder = { Text("Ví dụ: Sai độ cao") }) },
            confirmButton = {
                TextButton(onClick = {
                    if (t.isNotBlank()) commit(anns + Annotation(AnnType.TEXT, color, sw, listOf(pos.x, pos.y), t.trim(), 0.04f + strokeIdx * 0.008f))
                    textPos = null
                }) { Text("Thêm") }
            },
            dismissButton = { TextButton(onClick = { textPos = null }) { Text("Huỷ") } },
        )
    }

    val editIdx = editText
    val editCur = editIdx?.let { anns.getOrNull(it) }
    if (editIdx != null && editCur != null && editCur.type == AnnType.TEXT) {
        var t by remember(editIdx) { mutableStateOf(editCur.text) }
        AlertDialog(
            onDismissRequest = { editText = null },
            title = { Text("Sửa chữ") },
            text = { OutlinedTextField(value = t, onValueChange = { t = it }) },
            confirmButton = {
                TextButton(onClick = {
                    if (t.isBlank()) { commit(anns.filterIndexed { k, _ -> k != editIdx }); selected = null }
                    else commit(anns.mapIndexed { k, a -> if (k == editIdx) a.copy(text = t.trim()) else a })
                    editText = null
                }) { Text("Lưu") }
            },
            dismissButton = { TextButton(onClick = { editText = null }) { Text("Huỷ") } },
        )
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(if (isNew) "Bỏ ảnh này?" else "Bỏ thay đổi?") },
            text = { Text(if (isNew) "Ảnh vừa chụp và phần đánh dấu sẽ không được lưu." else "Các chỉnh sửa chưa lưu sẽ mất.") },
            confirmButton = { TextButton(onClick = { askDiscard = false; onDiscard() }) { Text("Bỏ", color = TnlColors.Red) } },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Tiếp tục sửa") } },
        )
    }
}

@Composable
private fun ToolBtn(selected: Boolean, label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(42.dp),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (selected) TnlColors.RedSoft else Color.Transparent,
            contentColor = if (selected) TnlColors.Red else TnlColors.Ink,
        ),
    ) { icon() }
}
