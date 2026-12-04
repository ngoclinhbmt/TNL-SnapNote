package com.tnl.snapnote.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.sync.DriveException
import com.tnl.snapnote.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

data class DSyncStatus(
    val running: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val needsSignIn: Boolean = false,
    val lastAt: Long = 0L,
)

/** Đồng bộ cho bản Windows: khi mở app, 20 giây sau thay đổi, và mỗi 5 phút. */
object DesktopSync {
    var status by mutableStateOf(DSyncStatus())
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var debounce: Job? = null
    @Volatile private var rerun = false

    fun start() {
        status = status.copy(lastAt = DesktopPrefs.lastSyncAt)
        if (DesktopPrefs.accountEmail != null && DesktopPrefs.autoSync) request(1500)
        scope.launch {
            while (isActive) {
                delay(5 * 60 * 1000L)
                if (DesktopPrefs.accountEmail != null && DesktopPrefs.autoSync) request(0, manual = false)
            }
        }
    }

    fun onLocalChange() {
        if (DesktopPrefs.accountEmail == null || !DesktopPrefs.autoSync) return
        request(20_000, manual = false)
    }

    fun request(delayMs: Long = 0, manual: Boolean = true) {
        debounce?.cancel()
        debounce = scope.launch {
            if (delayMs > 0) delay(delayMs)
            if (!mutex.tryLock()) { rerun = true; return@launch }
            try {
                do { rerun = false; runOnce(manual) } while (rerun)
            } finally { mutex.unlock() }
        }
    }

    private fun set(msg: String?, running: Boolean = false, error: Boolean = false, needsSignIn: Boolean = false) {
        status = status.copy(message = msg, running = running, error = error, needsSignIn = needsSignIn)
    }

    private suspend fun runOnce(manual: Boolean) {
        val email = DesktopPrefs.accountEmail ?: return
        if (NoteRepository.owner.value != email) return
        set("Đang đồng bộ…", running = true)
        try {
            val token = GoogleAuth.token()
            try {
                SyncEngine.run(token) { set(it, running = true) }
            } catch (e: DriveException) {
                if (e.code != 401) throw e
                GoogleAuth.forget()
                SyncEngine.run(GoogleAuth.token()) { set(it, running = true) }
            }
            val now = System.currentTimeMillis()
            DesktopPrefs.lastSyncAt = now
            DesktopPrefs.save()
            status = DSyncStatus(lastAt = now)
        } catch (e: NeedsSignInException) {
            set(e.message, error = true, needsSignIn = true)
        } catch (e: DriveException) {
            set("Lỗi Drive ${e.code}", error = true)
        } catch (e: java.io.IOException) {
            set(if (manual) "Không kết nối được Google – kiểm tra mạng" else "Mất mạng – sẽ đồng bộ sau", error = manual)
        } catch (e: Exception) {
            set("Lỗi đồng bộ: ${e.javaClass.simpleName}", error = true)
        }
    }
}
