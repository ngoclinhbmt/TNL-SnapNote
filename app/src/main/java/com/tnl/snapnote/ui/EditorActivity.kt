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
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.render.AnnotationRenderer
import com.tnl.snapnote.render.ImageUtils
import kotlinx.coroutines.Dispatchers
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
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(imageName) {
        bitmap = withContext(Dispatchers.IO) { ImageUtils.decodeSampled(NoteRepository.imageFile(imageName), 2048) }
    }
    val anns = remember { mutableStateListOf<Annotation>().apply { addAll(initialAnns) } }
    var draft by remember { mutableStateOf<Annotation?>(null) }
    var tool by remember { mutableStateOf(AnnType.OVAL) }
    var colorIdx by remember { mutableStateOf(0) }
    var strokeIdx by remember { mutableStateOf(1) }
    var desc by remember { mutableStateOf(initialDesc) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var textPos by remember { mutableStateOf<Offset?>(null) }
    var askDiscard by remember { mutableStateOf(false) }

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
    val color = palette[colorIdx]
    val sw = strokes[strokeIdx]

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
            }
        }

        // Canvas
        Box(
            Modifier.weight(1f).fillMaxWidth().background(TnlColors.Ink)
                .onSizeChanged { boxSize = it }
        ) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(tool, colorIdx, strokeIdx, fit) {
                    if (tool == AnnType.TEXT) {
                        detectTapGestures(onTap = { o -> textPos = norm(o) })
                    } else {
                        detectDragGestures(
                            onDragStart = { o ->
                                val n = norm(o)
                                draft = Annotation(tool, color, sw, listOf(n.x, n.y, n.x, n.y).let {
                                    if (tool == AnnType.PEN) listOf(n.x, n.y) else it
                                })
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
                                    else abs(d.pts[2] - d.pts[0]) > 0.01f || abs(d.pts[3] - d.pts[1]) > 0.01f
                                    if (ok) anns.add(d)
                                }
                                draft = null
                            },
                            onDragCancel = { draft = null },
                        )
                    }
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
            }
        }

        // Toolbar
        Surface(color = Color.White) {
            Row(
                Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolBtn(tool == AnnType.OVAL, "Khoanh oval", { tool = AnnType.OVAL }) { Icon(Icons.Default.PanoramaFishEye, "Khoanh oval") }
                ToolBtn(tool == AnnType.RECT, "Khung", { tool = AnnType.RECT }) { Icon(Icons.Default.CropSquare, "Khung chữ nhật") }
                ToolBtn(tool == AnnType.ARROW, "Mũi tên", { tool = AnnType.ARROW }) { Icon(Icons.Default.NorthEast, "Mũi tên") }
                ToolBtn(tool == AnnType.TEXT, "Chữ", { tool = AnnType.TEXT }) { Icon(Icons.Default.TextFields, "Thêm chữ") }
                ToolBtn(tool == AnnType.PEN, "Bút", { tool = AnnType.PEN }) { Icon(Icons.Default.Draw, "Bút vẽ tay") }
                IconButton(modifier = Modifier.size(40.dp), onClick = { colorIdx = (colorIdx + 1) % palette.size }) {
                    Box(Modifier.size(22.dp).background(Color(color), CircleShape).border(1.5.dp, TnlColors.Ink, CircleShape))
                }
                IconButton(modifier = Modifier.size(40.dp), onClick = { strokeIdx = (strokeIdx + 1) % strokes.size }) {
                    Icon(Icons.Default.LineWeight, "Độ dày nét: ${strokeIdx + 1}")
                }
                IconButton(modifier = Modifier.size(40.dp), onClick = { if (anns.isNotEmpty()) anns.removeAt(anns.lastIndex) }, enabled = anns.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Filled.Undo, "Hoàn tác")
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
                    if (t.isNotBlank()) anns.add(Annotation(AnnType.TEXT, color, sw, listOf(pos.x, pos.y), t.trim(), 0.04f + strokeIdx * 0.008f))
                    textPos = null
                }) { Text("Thêm") }
            },
            dismissButton = { TextButton(onClick = { textPos = null }) { Text("Huỷ") } },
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
        modifier = Modifier.size(40.dp),
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (selected) TnlColors.RedSoft else Color.Transparent,
            contentColor = if (selected) TnlColors.Red else TnlColors.Ink,
        ),
    ) { icon() }
}
