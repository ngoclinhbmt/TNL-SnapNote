package com.tnl.snapnote.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.tnl.snapnote.BuildConfig
import com.tnl.snapnote.capture.CaptureService
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Prefs
import com.tnl.snapnote.sync.SyncManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class GAccount(val email: String, val name: String?, val photo: String?)

/** Khi máy đang có dữ liệu của người khác (hoặc chưa đồng bộ) mà đăng nhập tài khoản mới: hỏi gộp hay để riêng. */
data class OwnerConflict(val account: GAccount, val currentOwner: String?)

/**
 * Đăng nhập bằng Google (Credential Manager) rồi xin quyền Drive (drive.file).
 * Phải tạo trong lúc khởi tạo Activity (vì đăng ký ActivityResult).
 */
class AccountController(private val activity: ComponentActivity, private val prefs: Prefs) {

    var account by mutableStateOf(prefs.accountEmail?.let { GAccount(it, prefs.accountName, prefs.accountPhoto) })
        private set
    var conflict by mutableStateOf<OwnerConflict?>(null)
    var busy by mutableStateOf(false)
        private set

    private var pending: GAccount? = null

    private val consentLauncher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        busy = false
        if (res.resultCode == Activity.RESULT_OK) {
            pending?.let { onDriveAuthorized(it) }
        } else {
            toast("Chưa cấp quyền Google Drive – chưa đăng nhập")
        }
    }

    fun signIn() {
        if (CaptureService.instance != null) { toast("Kết thúc phiên chụp trước khi đăng nhập"); return }
        busy = true
        activity.lifecycleScope.launch {
            try {
                val cm = CredentialManager.create(activity)
                val option = GetSignInWithGoogleOption.Builder(BuildConfig.WEB_CLIENT_ID).build()
                val res = cm.getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build())
                val c = res.credential
                if (c is CustomCredential && c.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val g = GoogleIdTokenCredential.createFrom(c.data)
                    val acc = GAccount(g.id, g.displayName, g.profilePictureUri?.toString())
                    pending = acc
                    authorizeDrive(acc)
                } else {
                    busy = false; toast("Không nhận được tài khoản Google")
                }
            } catch (e: GetCredentialCancellationException) {
                busy = false
            } catch (e: Exception) {
                busy = false
                toast("Đăng nhập lỗi: ${e.javaClass.simpleName} ${e.message ?: ""}".take(200))
            }
        }
    }

    private suspend fun authorizeDrive(acc: GAccount) {
        try {
            val r = Identity.getAuthorizationClient(activity).authorize(SyncManager.driveRequest(acc.email)).await()
            val pi = r.pendingIntent
            if (r.hasResolution() && pi != null) {
                consentLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            } else {
                busy = false
                onDriveAuthorized(acc)
            }
        } catch (e: Exception) {
            busy = false
            toast("Lỗi cấp quyền Drive: ${e.message ?: e.javaClass.simpleName}".take(200))
        }
    }

    private fun onDriveAuthorized(acc: GAccount) {
        val owner = NoteRepository.owner.value
        val local = NoteRepository.snapshot()
        if (owner == acc.email || local.isEmpty) {
            finish(acc, separate = false)
        } else {
            conflict = OwnerConflict(acc, owner)
        }
    }

    /** separate = true: để riêng dữ liệu hiện có, mở kho của tài khoản mới. false: gộp vào tài khoản mới. */
    fun resolveConflict(separate: Boolean) {
        val c = conflict ?: return
        conflict = null
        finish(c.account, separate)
    }

    fun cancelConflict() {
        conflict = null
        toast("Đã huỷ đăng nhập")
    }

    private fun finish(acc: GAccount, separate: Boolean) {
        if (separate) NoteRepository.switchStore(acc.email) else NoteRepository.setOwner(acc.email)
        prefs.accountEmail = acc.email
        prefs.accountName = acc.name
        prefs.accountPhoto = acc.photo
        account = acc
        toast("Đã đăng nhập ${acc.email}")
        SyncManager.request(activity, 0L, manual = true)
    }

    /** Đăng xuất: giữ nguyên dữ liệu trên máy. */
    fun signOut() {
        activity.lifecycleScope.launch {
            runCatching { CredentialManager.create(activity).clearCredentialState(ClearCredentialStateRequest()) }
        }
        prefs.clearAccount()
        account = null
        toast("Đã đăng xuất – dữ liệu vẫn giữ trên máy")
    }

    fun syncNow() {
        val acc = account ?: return
        if (SyncManager.status.value.needsSignIn) {
            pending = acc
            busy = true
            activity.lifecycleScope.launch { authorizeDrive(acc) }
            return
        }
        SyncManager.request(activity, 0L, manual = true)
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_LONG).show()
}
