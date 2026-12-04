package com.tnl.snapnote.desktop

import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Pagination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.util.UUID
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Chụp màn hình chính: ẩn cửa sổ app → chụp → (chọn vùng) → mở trình sửa. */
object Capture {
    @Volatile private var busy = false

    fun start(region: Boolean, extraDelayMs: Long = 0) {
        if (busy || AppState.editor != null) {
            if (AppState.editor != null) AppState.notify("TNL SnapNote", "Đang mở trình sửa – lưu hoặc huỷ ảnh trước")
            return
        }
        val cardId = AppState.targetCardId()
        if (cardId == null) {
            AppState.showMain()
            AppState.message = "Chọn một thẻ con ở cột bên trái trước khi chụp"
            return
        }
        if (!Pagination.canAdd(NoteRepository.snapshot().entriesOf(cardId))) {
            AppState.showMain()
            AppState.message = "Thẻ con đã đủ ${Pagination.MAX_PAGES} trang – tạo thẻ con mới"
            return
        }
        busy = true
        val wasVisible = AppState.mainVisible
        AppState.mainVisible = false
        AppState.ui.launch {
            try {
                delay(DesktopPrefs.captureDelayMs.toLong() + extraDelayMs)
                val shot = withContext(Dispatchers.IO) { grabPrimary() }
                if (region) {
                    selectRegion(shot) { cropped ->
                        if (cropped == null) { busy = false; if (wasVisible) AppState.showMain() }
                        else openEditor(cardId, cropped)
                    }
                } else openEditor(cardId, shot)
            } catch (e: Exception) {
                busy = false
                AppState.showMain()
                AppState.message = "Chụp lỗi: ${e.message}"
            }
        }
    }

    /** Dán ảnh đang có trong clipboard (ví dụ ảnh chụp bằng Win+Shift+S). */
    fun pasteClipboard() {
        val cardId = AppState.targetCardId() ?: run { AppState.message = "Chọn một thẻ con trước"; return }
        val img = runCatching {
            val cb = Toolkit.getDefaultToolkit().systemClipboard
            if (cb.isDataFlavorAvailable(DataFlavor.imageFlavor)) cb.getData(DataFlavor.imageFlavor) as java.awt.Image else null
        }.getOrNull()
        if (img == null) { AppState.message = "Clipboard không có ảnh"; return }
        busy = true
        openEditor(cardId, Render.toRgb(img))
    }

    private fun grabPrimary(): BufferedImage {
        val bounds: Rectangle = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
        val robot = Robot()
        // Lấy ảnh ở độ phân giải thật của màn hình (kể cả khi Windows phóng to 125%/150%).
        val mr = robot.createMultiResolutionScreenCapture(bounds)
        val best = mr.resolutionVariants.maxByOrNull { it.getWidth(null) } ?: robot.createScreenCapture(bounds)
        return Render.toRgb(best)
    }

    private fun openEditor(cardId: String, img: BufferedImage) {
        AppState.ui.launch {
            val name = "img_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg"
            withContext(Dispatchers.IO) { Render.saveJpeg(img, NoteRepository.imageFile(name)) }
            DesktopPrefs.lastCardId = cardId
            DesktopPrefs.save()
            AppState.editor = EditorRequest(cardId, name, img.width, img.height, fromCapture = true)
            busy = false
        }
    }

    /** Màn hình đóng băng, kéo chuột chọn vùng. Esc hoặc chuột phải để huỷ. */
    private fun selectRegion(shot: BufferedImage, done: (BufferedImage?) -> Unit) {
        SwingUtilities.invokeLater {
            val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
            val frame = JFrame()
            frame.isUndecorated = true
            frame.isAlwaysOnTop = true
            frame.bounds = bounds
            var start: java.awt.Point? = null
            var cur: java.awt.Point? = null
            var finished = false
            fun finish(r: BufferedImage?) {
                if (finished) return
                finished = true
                frame.dispose()
                done(r)
            }
            val panel = object : JPanel() {
                override fun paintComponent(g0: Graphics) {
                    val g = g0 as Graphics2D
                    Render.hints(g)
                    g.drawImage(shot, 0, 0, width, height, null)
                    g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f)
                    g.color = Color.BLACK
                    val s = start; val c = cur
                    if (s != null && c != null) {
                        val r = Rectangle(min(s.x, c.x), min(s.y, c.y), abs(c.x - s.x), abs(c.y - s.y))
                        // tối 4 phía quanh vùng chọn
                        g.fillRect(0, 0, width, r.y)
                        g.fillRect(0, r.y + r.height, width, height - r.y - r.height)
                        g.fillRect(0, r.y, r.x, r.height)
                        g.fillRect(r.x + r.width, r.y, width - r.x - r.width, r.height)
                        g.composite = AlphaComposite.SrcOver
                        g.color = Color(0xD9, 0x2D, 0x20)
                        g.stroke = BasicStroke(2f)
                        g.drawRect(r.x, r.y, r.width, r.height)
                        val sx = shot.width.toDouble() / width
                        val label = "${(r.width * sx).toInt()} × ${(r.height * sx).toInt()}"
                        g.font = Font("Arial", Font.BOLD, 13)
                        g.color = Color.WHITE
                        g.drawString(label, r.x + 4, max(16, r.y - 6))
                    } else {
                        g.fillRect(0, 0, width, height)
                        g.composite = AlphaComposite.SrcOver
                    }
                    g.font = Font("Arial", Font.BOLD, 16)
                    val tip = "Kéo chuột để chọn vùng chụp · Esc hoặc chuột phải để huỷ"
                    val w = g.fontMetrics.stringWidth(tip)
                    g.color = Color(15, 24, 32, 210)
                    g.fillRoundRect((width - w) / 2 - 14, 18, w + 28, 34, 12, 12)
                    g.color = Color.WHITE
                    g.drawString(tip, (width - w) / 2, 41)
                }
            }
            panel.cursor = Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR)
            val mouse = object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    if (SwingUtilities.isRightMouseButton(e)) { finish(null); return }
                    start = e.point; cur = e.point; panel.repaint()
                }
                override fun mouseDragged(e: MouseEvent) { cur = e.point; panel.repaint() }
                override fun mouseReleased(e: MouseEvent) {
                    val s = start ?: return
                    val c = e.point
                    val sx = shot.width.toDouble() / panel.width
                    val sy = shot.height.toDouble() / panel.height
                    val x = (min(s.x, c.x) * sx).toInt().coerceIn(0, shot.width - 1)
                    val y = (min(s.y, c.y) * sy).toInt().coerceIn(0, shot.height - 1)
                    val w = (abs(c.x - s.x) * sx).toInt().coerceAtMost(shot.width - x)
                    val h = (abs(c.y - s.y) * sy).toInt().coerceAtMost(shot.height - y)
                    if (w < 8 || h < 8) { start = null; cur = null; panel.repaint(); return }
                    val sub = shot.getSubimage(x, y, w, h)
                    val copy = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
                    copy.createGraphics().apply { drawImage(sub, 0, 0, null); dispose() }
                    finish(copy)
                }
            }
            panel.addMouseListener(mouse)
            panel.addMouseMotionListener(mouse)
            frame.addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) { if (e.keyCode == KeyEvent.VK_ESCAPE) finish(null) }
            })
            frame.contentPane = panel
            frame.isVisible = true
            frame.toFront()
            frame.requestFocus()
        }
    }
}
