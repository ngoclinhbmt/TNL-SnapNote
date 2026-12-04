package com.tnl.snapnote.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.TrayState
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Pagination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing

/** Yêu cầu mở trình sửa: ảnh mới vừa chụp (entryId = null) hoặc sửa mục đã có. */
data class EditorRequest(
    val cardId: String,
    val imageFile: String,
    val width: Int,
    val height: Int,
    val entryId: String? = null,
    val fromCapture: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

data class OwnerConflict(val user: GoogleAuth.UserInfo, val refresh: String, val currentOwner: String?)

object AppState {
    var mainVisible by mutableStateOf(true)
    var selectedCardId by mutableStateOf<String?>(null)
    var selectedEntryId by mutableStateOf<String?>(null)
    var editor by mutableStateOf<EditorRequest?>(null)
    var showSettings by mutableStateOf(false)
    var showExport by mutableStateOf(false)
    var exportPreselect: Set<String> = emptySet()
    var message by mutableStateOf<String?>(null)

    // Tài khoản
    var signingIn by mutableStateOf(false)
    var conflict by mutableStateOf<OwnerConflict?>(null)
    var accountEmail by mutableStateOf(DesktopPrefs.accountEmail)

    var tray: TrayState? = null
    val ui = CoroutineScope(SupervisorJob() + Dispatchers.Swing)

    fun showMain() { mainVisible = true }

    fun notify(title: String, msg: String) {
        tray?.sendNotification(Notification(title, msg, Notification.Type.Info))
    }

    /** Thẻ con nhận ảnh chụp: thẻ đang chọn, nếu không thì thẻ dùng lần trước. */
    fun targetCardId(): String? {
        val nb = NoteRepository.snapshot()
        return (selectedCardId ?: DesktopPrefs.lastCardId)?.takeIf { nb.card(it) != null }
    }

    fun targetLabel(): String {
        val nb = NoteRepository.snapshot()
        val c = targetCardId()?.let { nb.card(it) } ?: return "Chưa chọn thẻ con"
        val t = nb.topic(c.topicId)
        return "${t?.name ?: ""} › ${c.title} · ${nb.pagesOf(c.id)}/${Pagination.MAX_PAGES} trang"
    }

    // ---------- Tài khoản ----------

    fun signIn() {
        if (signingIn) return
        signingIn = true
        ui.launch {
            try {
                val (refresh, user) = GoogleAuth.signIn()
                val owner = NoteRepository.owner.value
                if (owner == user.email || NoteRepository.snapshot().isEmpty) finishSignIn(user, refresh, separate = false)
                else conflict = OwnerConflict(user, refresh, owner)
            } catch (e: Exception) {
                message = "Đăng nhập chưa xong: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                signingIn = false
            }
        }
    }

    fun cancelSignIn() {
        GoogleAuth.cancelSignIn()
        signingIn = false
    }

    fun resolveConflict(separate: Boolean) {
        val c = conflict ?: return
        conflict = null
        finishSignIn(c.user, c.refresh, separate)
    }

    fun cancelConflict() {
        conflict = null
        GoogleAuth.forget()
        message = "Đã huỷ đăng nhập"
    }

    private fun finishSignIn(user: GoogleAuth.UserInfo, refresh: String, separate: Boolean) {
        if (separate) {
            NoteRepository.switchStore(user.email)
            selectedCardId = null; selectedEntryId = null
        } else NoteRepository.setOwner(user.email)
        DesktopPrefs.accountEmail = user.email
        DesktopPrefs.accountName = user.name
        DesktopPrefs.accountPhoto = user.picture
        DesktopPrefs.refreshToken = refresh
        DesktopPrefs.save()
        accountEmail = user.email
        message = "Đã đăng nhập ${user.email}"
        DesktopSync.request(0)
    }

    /** Đăng xuất: giữ dữ liệu trên máy. */
    fun signOut() {
        DesktopPrefs.clearAccount()
        GoogleAuth.forget()
        accountEmail = null
        message = "Đã đăng xuất – dữ liệu vẫn giữ trên máy"
    }
}
