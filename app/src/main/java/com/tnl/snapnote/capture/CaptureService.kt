package com.tnl.snapnote.capture

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import com.tnl.snapnote.R
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Pagination
import com.tnl.snapnote.data.Prefs
import com.tnl.snapnote.ui.EditorActivity
import com.tnl.snapnote.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs

/**
 * Phiên chụp: giữ MediaProjection + VirtualDisplay suốt phiên, hiện nút nổi.
 * Khi chụp: gỡ nút nổi khỏi màn hình → chờ khung hình mới → lấy ảnh → mở trình sửa.
 */
class CaptureService : Service() {

    data class Session(val cardId: String, val count: Int)

    companion object {
        const val ACTION_START = "com.tnl.snapnote.START"
        const val ACTION_STOP = "com.tnl.snapnote.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_CARD = "card"
        private const val CHANNEL = "session"
        private const val NOTIF_ID = 42

        @Volatile
        var instance: CaptureService? = null
            private set

        private val _session = MutableStateFlow<Session?>(null)
        val session: StateFlow<Session?> get() = _session

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, CaptureService::class.java).setAction(ACTION_STOP))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var bgThread: HandlerThread
    private lateinit var bg: Handler
    private lateinit var prefs: Prefs
    private lateinit var wm: WindowManager

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val lock = Any()
    private var latest: Image? = null
    private var dispW = 0
    private var dispH = 0
    private var dpi = 0

    private var bubble: BubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleShown = false
    @Volatile private var busy = false
    private var cardId: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        bgThread = HandlerThread("tnl-capture").apply { start() }
        bg = Handler(bgThread.looper)
        NoteRepository.init(filesDir)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                else intent.getParcelableExtra(EXTRA_DATA)
                cardId = intent.getStringExtra(EXTRA_CARD) ?: ""
                if (data == null || cardId.isEmpty()) { stopSelf(); return START_NOT_STICKY }
                startSession(code, data)
            }
            ACTION_STOP -> stopSession()
        }
        return START_NOT_STICKY
    }

    // ---------------- Session ----------------

    private fun startSession(code: Int, data: Intent) {
        createChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        // Một phiên cũ (nếu có) phải được giải phóng trước.
        releaseProjection()
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = try { mpm.getMediaProjection(code, data) } catch (e: Exception) { null }
        if (mp == null) {
            toast("Không lấy được quyền chụp màn hình")
            stopSession(); return
        }
        projection = mp
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSession() } }
        }, main)
        setupDisplay()
        instance = this
        _session.value = Session(cardId, countEntries())
        prefs.lastCardId = cardId
        showBubble()
        updateNotification()
    }

    private fun countEntries() = NoteRepository.state.value.entriesOf(cardId).size

    private fun stopSession() {
        if (projection != null) com.tnl.snapnote.sync.SyncManager.onAppEvent(this)
        hideBubble()
        releaseProjection()
        instance = null
        _session.value = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseProjection() {
        synchronized(lock) { latest?.close(); latest = null }
        runCatching { virtualDisplay?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        virtualDisplay = null; reader = null; projection = null
    }

    override fun onDestroy() {
        hideBubble()
        releaseProjection()
        instance = null
        _session.value = null
        bgThread.quitSafely()
        super.onDestroy()
    }

    // ---------------- Display ----------------

    @Suppress("DEPRECATION")
    private fun currentMetrics(): Triple<Int, Int, Int> {
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        return Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            val img = try { rd.acquireLatestImage() } catch (e: Exception) { null } ?: return@setOnImageAvailableListener
            synchronized(lock) {
                latest?.close()
                latest = img
            }
        }, bg)
        return r
    }

    private fun setupDisplay() {
        val (w, h, d) = currentMetrics()
        dispW = w; dispH = h; dpi = d
        val r = newReader(w, h)
        reader = r
        virtualDisplay = projection?.createVirtualDisplay(
            "TNLSnapNote", w, h, d,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, bg
        )
    }

    /** Khi xoay màn hình: đổi kích thước VirtualDisplay (không tạo lại – Android 14 không cho). */
    private fun resizeIfNeeded(): Boolean {
        val (w, h, d) = currentMetrics()
        if (w == dispW && h == dispH) return false
        val vd = virtualDisplay ?: return false
        val old = reader
        val r = newReader(w, h)
        synchronized(lock) { latest?.close(); latest = null }
        vd.resize(w, h, d)
        vd.surface = r.surface
        reader = r
        dispW = w; dispH = h; dpi = d
        bg.post { runCatching { old?.close() } }
        return true
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (projection != null) {
            resizeIfNeeded()
            bubble?.let { snapBubbleToEdge(it) }
        }
    }

    // ---------------- Capture ----------------

    /** Gọi từ nút nổi (preDelay = 0) hoặc ô Quick Settings (preDelay ~ 600 ms, chờ thanh thông báo thu lại). */
    fun requestCapture(preDelayMs: Long) {
        if (busy || projection == null) return
        val nb = NoteRepository.state.value
        if (nb.card(cardId) == null) {
            toast("Thẻ con của phiên đã bị xoá"); stopSession(); return
        }
        if (!Pagination.canAdd(nb.entriesOf(cardId))) {
            toast("Thẻ con đã đủ ${Pagination.MAX_PAGES} trang – hãy tạo thẻ con mới"); return
        }
        busy = true
        hideBubble()
        main.postDelayed({
            val resized = resizeIfNeeded()
            val hideAt = System.nanoTime()
            main.postDelayed({ grab(hideAt, 0) }, prefs.captureDelayMs.toLong() + if (resized) 300L else 0L)
        }, preDelayMs)
    }

    private fun grab(hideAt: Long, attempt: Int) {
        val ready = synchronized(lock) { latest?.let { it.timestamp >= hideAt } ?: false }
        if (!ready && attempt < 8) {
            main.postDelayed({ grab(hideAt, attempt + 1) }, 50)
            return
        }
        val bmp = synchronized(lock) { latest?.let { imageToBitmap(it) } }
        if (bmp == null) {
            busy = false; showBubble(); toast("Chưa nhận được hình – thử lại"); return
        }
        bg.post {
            val portrait = bmp.height >= bmp.width
            val cropTop = if (prefs.cropStatusBar && portrait) statusBarHeight() else 0
            val finalBmp = if (cropTop in 1 until bmp.height / 4) {
                Bitmap.createBitmap(bmp, 0, cropTop, bmp.width, bmp.height - cropTop).also { bmp.recycle() }
            } else bmp
            val name = "img_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.jpg"
            val f = NoteRepository.imageFile(name)
            FileOutputStream(f).use { finalBmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val w = finalBmp.width; val h = finalBmp.height
            finalBmp.recycle()
            main.post { openEditor(f, w, h) }
        }
    }

    private fun imageToBitmap(img: Image): Bitmap? = try {
        val plane = img.planes[0]
        val buf = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        buf.rewind()
        full.copyPixelsFromBuffer(buf)
        if (full.width == img.width) full
        else Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
    } catch (e: Exception) { null }

    @SuppressLint("InternalInsetResource", "DiscouragedApi")
    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun openEditor(f: File, w: Int, h: Int) {
        val i = Intent(this, EditorActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(EditorActivity.EXTRA_CARD, cardId)
            .putExtra(EditorActivity.EXTRA_NEW_IMAGE, f.name)
            .putExtra(EditorActivity.EXTRA_W, w)
            .putExtra(EditorActivity.EXTRA_H, h)
            .putExtra(EditorActivity.EXTRA_FROM_SESSION, true)
        startActivity(i)
    }

    /** Trình sửa gọi khi đóng. continueSession = Next / huỷ ảnh; false = Lưu & xong. */
    fun onEditorClosed(continueSession: Boolean) {
        busy = false
        if (continueSession && projection != null) {
            _session.value = Session(cardId, countEntries())
            updateNotification()
            main.postDelayed({ showBubble() }, 250)
        } else {
            stopSession()
        }
    }

    // ---------------- Bubble ----------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showBubble() {
        if (!prefs.showBubble || bubbleShown) return
        if (!Settings.canDrawOverlays(this)) return
        val size = dp(prefs.bubbleSizeDp)
        val v = bubble ?: BubbleView(this).also { bubble = it }
        v.alpha = prefs.bubbleAlpha
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val lp = bubbleParams ?: WindowManager.LayoutParams(
            size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val (w, h, _) = currentMetrics()
            x = if (prefs.bubbleX >= -size) prefs.bubbleX else w - size * 2 / 3
            y = if (prefs.bubbleY >= 0) prefs.bubbleY.coerceAtMost(h - size) else (h * 0.7f).toInt()
        }
        lp.width = size; lp.height = size
        bubbleParams = lp
        attachTouch(v, lp)
        runCatching { wm.addView(v, lp); bubbleShown = true }
    }

    private fun hideBubble() {
        val v = bubble ?: return
        if (bubbleShown) runCatching { wm.removeViewImmediate(v) }
        bubbleShown = false
    }

    private fun snapBubbleToEdge(v: View) {
        val lp = bubbleParams ?: return
        val (w, h, _) = currentMetrics()
        val size = lp.width
        lp.x = if (lp.x + size / 2 < w / 2) -size / 3 else w - size * 2 / 3
        lp.y = lp.y.coerceIn(0, h - size)
        prefs.bubbleX = lp.x; prefs.bubbleY = lp.y
        if (bubbleShown) runCatching { wm.updateViewLayout(v, lp) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTouch(v: View, lp: WindowManager.LayoutParams) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; startX = lp.x; startY = lp.y; dragging = false
                    view.alpha = 0.9f
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        lp.x = startX + dx.toInt(); lp.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(view, lp) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.alpha = prefs.bubbleAlpha
                    if (dragging) snapBubbleToEdge(view)
                    else if (e.actionMasked == MotionEvent.ACTION_UP) requestCapture(0)
                }
            }
            true
        }
    }

    // ---------------- Notification ----------------

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            val ch = NotificationChannel(CHANNEL, "Phiên chụp", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false); setSound(null, null); enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val nb = NoteRepository.state.value
        val card = nb.card(cardId)
        val topic = card?.let { nb.topic(it.topicId) }
        val text = if (card != null) "${topic?.name ?: ""} › ${card.title} · ${nb.entriesOf(cardId).size} ảnh" else "Đang chuẩn bị…"
        val openPi = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 2, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("TNL SnapNote – phiên chụp")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Kết thúc", stopPi).build())
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, buildNotification()) }
    }

    private fun toast(msg: String) = main.post { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }

    // ---------------- Bubble view ----------------

    private class BubbleView(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D92D20") }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
        private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.WHITE; strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val s = width.toFloat()
            val r = s / 2f
            ring.strokeWidth = s * 0.05f
            icon.strokeWidth = s * 0.06f
            canvas.drawCircle(r, r, r - ring.strokeWidth, fill)
            canvas.drawCircle(r, r, r - ring.strokeWidth, ring)
            val body = RectF(s * 0.28f, s * 0.36f, s * 0.72f, s * 0.68f)
            canvas.drawRoundRect(body, s * 0.05f, s * 0.05f, icon)
            canvas.drawCircle(r, s * 0.52f, s * 0.09f, icon)
            canvas.drawLine(s * 0.42f, s * 0.36f, s * 0.46f, s * 0.30f, icon)
            canvas.drawLine(s * 0.46f, s * 0.30f, s * 0.54f, s * 0.30f, icon)
            canvas.drawLine(s * 0.54f, s * 0.30f, s * 0.58f, s * 0.36f, icon)
        }
    }
}
