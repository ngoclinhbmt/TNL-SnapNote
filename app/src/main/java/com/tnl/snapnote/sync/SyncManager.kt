package com.tnl.snapnote.sync

import android.accounts.Account
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.tnl.snapnote.data.Merge
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.NotebookJson
import com.tnl.snapnote.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SyncStatus(
    val running: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val needsSignIn: Boolean = false,
    val lastAt: Long = 0L,
)

/**
 * Đồng bộ sổ tay với thư mục "TNL SnapNote" trên Google Drive của tài khoản đang đăng nhập.
 * Drive: TNL SnapNote/notebook.json + TNL SnapNote/images/<ảnh>.
 */
object SyncManager {
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    const val FOLDER = "TNL SnapNote"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var debounce: Job? = null
    @Volatile private var rerun = false

    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> get() = _status

    fun init(ctx: Context) {
        _status.value = _status.value.copy(lastAt = Prefs(ctx).lastSyncAt)
    }

    fun driveRequest(email: String): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE)))
            .setAccount(Account(email, "com.google"))
            .build()

    /** Có thay đổi trên máy: hẹn đồng bộ sau 20 giây (gom nhiều thay đổi một lần). */
    fun onLocalChange(ctx: Context) {
        val p = Prefs(ctx)
        if (p.accountEmail == null || !p.autoSync) return
        request(ctx, 20_000L, manual = false)
    }

    /** Mở app / kết thúc phiên chụp. */
    fun onAppEvent(ctx: Context) {
        val p = Prefs(ctx)
        if (p.accountEmail == null || !p.autoSync) return
        request(ctx, 1_000L, manual = false)
    }

    fun request(ctx: Context, delayMs: Long = 0L, manual: Boolean = true) {
        val app = ctx.applicationContext
        debounce?.cancel()
        debounce = scope.launch {
            if (delayMs > 0) delay(delayMs)
            run(app, manual)
        }
    }

    private suspend fun run(ctx: Context, manual: Boolean) {
        if (!mutex.tryLock()) { rerun = true; return }
        try {
            do {
                rerun = false
                runOnce(ctx, manual)
            } while (rerun)
        } finally {
            mutex.unlock()
        }
    }

    private fun isWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun hasNetwork(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun set(msg: String?, running: Boolean = false, error: Boolean = false, needsSignIn: Boolean = false) {
        _status.value = _status.value.copy(message = msg, running = running, error = error, needsSignIn = needsSignIn)
    }

    private suspend fun runOnce(ctx: Context, manual: Boolean) {
        val prefs = Prefs(ctx)
        val email = prefs.accountEmail ?: return
        if (NoteRepository.owner.value != email) return // chưa chọn gộp / để riêng
        if (!hasNetwork(ctx)) { set("Không có mạng – sẽ đồng bộ sau", error = manual); return }
        if (!manual && prefs.wifiOnly && !isWifi(ctx)) { set("Chờ Wi-Fi để đồng bộ"); return }

        set("Đang đồng bộ…", running = true)
        val token = try {
            val r = Identity.getAuthorizationClient(ctx).authorize(driveRequest(email)).await()
            if (r.hasResolution()) null else r.accessToken
        } catch (e: Exception) { null }
        if (token == null) {
            set("Cần đăng nhập lại để cấp quyền Drive", error = true, needsSignIn = true); return
        }

        try {
            val drive = DriveClient(token)
            val folder = drive.ensureFolder("root", FOLDER)
            val imgFolder = drive.ensureFolder(folder, "images")

            // 1. Gộp sổ tay
            val manifest = drive.findChild(folder, "notebook.json")
            val remote = manifest?.let { NotebookJson.fromJson(String(drive.download(it.id))) }
            val local = NoteRepository.snapshot()
            val merged = if (remote != null) Merge.merge(local, remote) else Merge.merge(local, local)

            // 2. Ảnh
            val remoteImgs = drive.list("'$imgFolder' in parents and trashed = false").associateBy { it.name }
            val needed = merged.entries.map { it.imageFile }.toHashSet()
            var up = 0; var down = 0
            for (name in needed) {
                val f = NoteRepository.imageFile(name)
                val r = remoteImgs[name]
                if (r == null && f.exists()) {
                    set("Đang tải ảnh lên… ${++up}", running = true)
                    drive.create(imgFolder, name, "image/jpeg", f.readBytes())
                } else if (r != null && !f.exists()) {
                    set("Đang tải ảnh về… ${++down}", running = true)
                    drive.downloadTo(r.id, f)
                }
            }
            // Ảnh của mục đã xoá: chuyển vào thùng rác Drive (chỉ ảnh cũ hơn 1 ngày, tránh xoá nhầm ảnh máy khác vừa tải lên).
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val cutoff = iso.format(Date(System.currentTimeMillis() - 24L * 3600 * 1000))
            for ((name, r) in remoteImgs) {
                if (name !in needed && r.createdTime.isNotEmpty() && r.createdTime < cutoff) runCatching { drive.trash(r.id) }
            }

            // 3. Ghi sổ tay lên Drive
            val json = NotebookJson.toJson(merged).toByteArray()
            if (manifest == null) drive.create(folder, "notebook.json", "application/json", json)
            else drive.update(manifest.id, "application/json", json)

            // 4. Ghi về máy
            NoteRepository.applyMerged(merged)
            val now = System.currentTimeMillis()
            prefs.lastSyncAt = now
            _status.value = SyncStatus(lastAt = now, message = null)
        } catch (e: DriveException) {
            if (e.code == 401) set("Phiên đăng nhập hết hạn – bấm Đồng bộ ngay", error = true, needsSignIn = true)
            else set("Lỗi Drive ${e.code}", error = true)
        } catch (e: Exception) {
            set("Lỗi đồng bộ: ${e.javaClass.simpleName}", error = true)
        }
    }
}
