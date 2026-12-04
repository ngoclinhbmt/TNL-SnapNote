package com.tnl.snapnote.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.tnl.snapnote.capture.CaptureService
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.data.Prefs
import com.tnl.snapnote.sync.SyncManager

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_OPEN_CARD = "openCard"
    }

    private val prefs: Prefs by lazy { Prefs(this) }
    private val accountCtl by lazy { AccountController(this, prefs) }
    private var pendingCardId: String? = null
    private var openCard by mutableStateOf<String?>(null)
    private var tab by mutableStateOf(0)
    private var askOverlay by mutableStateOf(false)

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val card = pendingCardId
        if (res.resultCode == Activity.RESULT_OK && res.data != null && card != null) {
            val i = Intent(this, CaptureService::class.java)
                .setAction(CaptureService.ACTION_START)
                .putExtra(CaptureService.EXTRA_CODE, res.resultCode)
                .putExtra(CaptureService.EXTRA_DATA, res.data)
                .putExtra(CaptureService.EXTRA_CARD, card)
            ContextCompat.startForegroundService(this, i)
            Toast.makeText(this, "Đã bắt đầu phiên chụp – mở FlyCamPath và bấm nút đỏ", Toast.LENGTH_LONG).show()
            moveTaskToBack(true)
        }
    }

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { launchProjection() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NoteRepository.init(filesDir)
        accountCtl.account // khởi tạo sớm để đăng ký ActivityResult trước onStart
        handleIntent(intent)
        setContent {
            TnlTheme {
                val nb by NoteRepository.state.collectAsState()
                val session by CaptureService.session.collectAsState()
                BackHandler(enabled = openCard != null || tab != 0) {
                    if (openCard != null) openCard = null else tab = 0
                }
                Scaffold(
                    containerColor = TnlColors.Bg,
                    bottomBar = {
                        if (openCard == null) {
                            NavigationBar(containerColor = Color.White) {
                                NavigationBarItem(tab == 0, { tab = 0 }, icon = { Icon(Icons.AutoMirrored.Filled.MenuBook, null) }, label = { Text("Sổ tay") })
                                NavigationBarItem(tab == 1, { tab = 1 }, icon = { Icon(Icons.Default.PictureAsPdf, null) }, label = { Text("Xuất PDF") })
                                NavigationBarItem(tab == 2, { tab = 2 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Cài đặt") })
                            }
                        }
                    },
                ) { pad ->
                    val m = Modifier.padding(pad)
                    val oc = openCard
                    when {
                        oc != null && nb.card(oc) != null -> CardScreen(
                            nb = nb, cardId = oc, session = session, modifier = m,
                            onBack = { openCard = null },
                            onStart = { startSession(it) },
                            onStop = { CaptureService.stop(this) },
                            onEdit = { entryId ->
                                startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_ENTRY, entryId))
                            },
                            onExport = { openCard = null; tab = 1; ExportState.preselect = setOf(oc) },
                        )
                        tab == 1 -> ExportScreen(nb = nb, modifier = m)
                        tab == 2 -> SettingsScreen(prefs = prefs, account = accountCtl, modifier = m)
                        else -> HomeScreen(
                            nb = nb, session = session, modifier = m,
                            lastCardId = prefs.lastCardId,
                            accountEmail = accountCtl.account?.email,
                            onOpenCard = { openCard = it },
                            onStart = { startSession(it) },
                            onStop = { CaptureService.stop(this) },
                        )
                    }
                }
                accountCtl.conflict?.let { c ->
                    AlertDialog(
                        onDismissRequest = { accountCtl.cancelConflict() },
                        title = { Text("Dữ liệu trên máy") },
                        text = {
                            Text(
                                (if (c.currentOwner == null) "Trên máy đang có dữ liệu chưa đồng bộ với tài khoản nào."
                                else "Dữ liệu trên máy đang thuộc tài khoản ${c.currentOwner}.") +
                                    "\n\nĐăng nhập ${c.account.email}:\n• Gộp: đưa dữ liệu trên máy vào tài khoản này và đồng bộ lên Drive của nó.\n• Để riêng: cất dữ liệu hiện tại trên máy (đăng nhập lại tài khoản cũ sẽ thấy lại), tải dữ liệu của ${c.account.email} về."
                            )
                        },
                        confirmButton = { TextButton(onClick = { accountCtl.resolveConflict(separate = false) }) { Text("Gộp") } },
                        dismissButton = {
                            Row {
                                TextButton(onClick = { accountCtl.cancelConflict() }) { Text("Huỷ") }
                                TextButton(onClick = { accountCtl.resolveConflict(separate = true) }) { Text("Để riêng") }
                            }
                        },
                    )
                }
                if (askOverlay) {
                    AlertDialog(
                        onDismissRequest = { askOverlay = false },
                        title = { Text("Cho phép hiển thị trên ứng dụng khác") },
                        text = { Text("Nút chụp nổi cần quyền này để hiện trên FlyCamPath. Bật TNL SnapNote trong màn hình sắp mở, rồi quay lại bấm Start.\n\nNếu không muốn dùng nút nổi: tắt \"Nút nổi\" trong Cài đặt và chụp bằng ô \"TNL chụp\" trong Quick Settings.") },
                        confirmButton = {
                            TextButton(onClick = {
                                askOverlay = false
                                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            }) { Text("Mở cài đặt") }
                        },
                        dismissButton = { TextButton(onClick = { askOverlay = false }) { Text("Để sau") } },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SyncManager.onAppEvent(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        i?.getStringExtra(EXTRA_OPEN_CARD)?.let { openCard = it; tab = 0 }
    }

    private fun startSession(cardId: String) {
        pendingCardId = cardId
        if (prefs.showBubble && !Settings.canDrawOverlays(this)) {
            askOverlay = true; return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS); return
        }
        launchProjection()
    }

    private fun launchProjection() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}

/** Chuyển lựa chọn từ màn hình thẻ con sang tab Xuất PDF. */
object ExportState {
    var preselect: Set<String>? = null
}
