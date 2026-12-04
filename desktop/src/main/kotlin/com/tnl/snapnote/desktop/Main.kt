package com.tnl.snapnote.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.desktop.ui.AppIcon
import com.tnl.snapnote.desktop.ui.C
import com.tnl.snapnote.desktop.ui.EditorActions
import com.tnl.snapnote.desktop.ui.EditorScreen
import com.tnl.snapnote.desktop.ui.ExportContent
import com.tnl.snapnote.desktop.ui.MainScreen
import com.tnl.snapnote.desktop.ui.SettingsContent
import com.tnl.snapnote.desktop.ui.TnlTheme
import kotlinx.coroutines.delay
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileLock
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/** Chỉ cho chạy 1 bản. Mở lần 2 (bấm shortcut) thì bản đang chạy hiện cửa sổ lên. */
object SingleInstance {
    private var lock: FileLock? = null

    fun acquire(): Boolean {
        val raf = RandomAccessFile(File(DataDirs.base, "app.lock"), "rw")
        val l = runCatching { raf.channel.tryLock() }.getOrNull()
        val portFile = File(DataDirs.base, "app.port")
        if (l == null) {
            runCatching {
                Socket("127.0.0.1", portFile.readText().trim().toInt()).use { it.getOutputStream().write("show\n".toByteArray()) }
            }
            return false
        }
        lock = l
        runCatching {
            val ss = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
            portFile.writeText(ss.localPort.toString())
            Thread({
                while (true) {
                    runCatching {
                        ss.accept().use { s ->
                            val line = s.getInputStream().bufferedReader().readLine()
                            if (line == "show") SwingUtilities.invokeLater { AppState.showMain() }
                        }
                    }
                }
            }, "tnl-single").apply { isDaemon = true; start() }
        }
        return true
    }
}

fun main(args: Array<String>) {
    if (!SingleInstance.acquire()) exitProcess(0)
    NoteRepository.init(File(DataDirs.base, "data"))
    DesktopPrefs.load()
    AppState.accountEmail = DesktopPrefs.accountEmail
    Autostart.apply(DesktopPrefs.autostart)
    NoteRepository.onChanged = { DesktopSync.onLocalChange() }
    AppState.mainVisible = "--tray" !in args
    Hotkeys.onRegion = { Capture.start(region = true) }
    Hotkeys.onFull = { Capture.start(region = false) }
    Hotkeys.start()
    DesktopSync.start()

    var toldAboutTray = false

    application {
        val trayState = rememberTrayState()
        AppState.tray = trayState
        val icon = remember { BitmapPainter(AppIcon.bitmap) }

        Tray(
            icon = icon,
            state = trayState,
            tooltip = "TNL SnapNote",
            onAction = { AppState.showMain() },
            menu = {
                Item("Mở TNL SnapNote", onClick = { AppState.showMain() })
                Separator()
                Item("Chụp vùng (${DesktopPrefs.hotkeyRegion.label()})", onClick = { Capture.start(region = true) })
                Item("Chụp toàn màn hình (${DesktopPrefs.hotkeyFull.label()})", onClick = { Capture.start(region = false) })
                Item("Chụp vùng sau 3 giây", onClick = { Capture.start(region = true, extraDelayMs = 3000) })
                Separator()
                Item("Đồng bộ ngay", enabled = AppState.accountEmail != null, onClick = { DesktopSync.request(0) })
                Item("Cài đặt", onClick = { AppState.showMain(); AppState.showSettings = true })
                Separator()
                Item("Thoát", onClick = { exitApplication(); exitProcess(0) })
            },
        )

        Window(
            onCloseRequest = {
                AppState.mainVisible = false
                if (!toldAboutTray) {
                    toldAboutTray = true
                    AppState.notify("TNL SnapNote vẫn đang chạy", "Ở khay hệ thống. ${DesktopPrefs.hotkeyRegion.label()} để chụp vùng.")
                }
            },
            visible = AppState.mainVisible,
            title = "TNL SnapNote",
            icon = icon,
            state = rememberWindowState(width = 1400.dp, height = 880.dp, position = WindowPosition(Alignment.Center)),
        ) {
            LaunchedEffect(AppState.mainVisible) {
                if (AppState.mainVisible) { window.toFront(); window.requestFocus() }
            }
            TnlTheme { MainScreen() }
        }

        AppState.editor?.let { req ->
            key(req) {
                Window(
                    onCloseRequest = { EditorActions.discard(req) },
                    title = "TNL SnapNote – sửa ảnh",
                    icon = icon,
                    state = rememberWindowState(placement = WindowPlacement.Maximized),
                    onKeyEvent = { e ->
                        if (e.isCtrlPressed && e.key == Key.Z && e.type == KeyEventType.KeyDown) { EditorActions.undo?.invoke(); true } else false
                    },
                ) {
                    LaunchedEffect(Unit) {
                        window.isAlwaysOnTop = true
                        window.toFront(); window.requestFocus()
                        delay(400)
                        window.isAlwaysOnTop = false
                    }
                    TnlTheme { EditorScreen(req) }
                }
            }
        }

        if (AppState.showSettings) {
            DialogWindow(
                onCloseRequest = { AppState.showSettings = false },
                title = "Cài đặt – TNL SnapNote",
                icon = icon,
                state = rememberDialogState(width = 780.dp, height = 840.dp),
            ) { TnlTheme { SettingsContent() } }
        }

        if (AppState.showExport) {
            DialogWindow(
                onCloseRequest = { AppState.showExport = false },
                title = "Xuất PDF – TNL SnapNote",
                icon = icon,
                state = rememberDialogState(width = 660.dp, height = 800.dp),
            ) { TnlTheme { ExportContent { AppState.showExport = false } } }
        }

        AppState.conflict?.let { c ->
            DialogWindow(
                onCloseRequest = { AppState.cancelConflict() },
                title = "Dữ liệu trên máy",
                icon = icon,
                state = rememberDialogState(width = 600.dp, height = 380.dp),
            ) { TnlTheme { ConflictContent(c) } }
        }
    }
}

@Composable
private fun ConflictContent(c: OwnerConflict) {
    Column(Modifier.fillMaxSize().background(C.Bg).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Đăng nhập ${c.user.email}", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(
            if (c.currentOwner == null) "Trên máy đang có dữ liệu chưa đồng bộ với tài khoản nào."
            else "Dữ liệu trên máy đang thuộc tài khoản ${c.currentOwner}.",
            fontSize = 14.sp,
        )
        Text("• Gộp: đưa dữ liệu trên máy vào tài khoản này và đồng bộ lên Drive của nó.", fontSize = 13.sp, color = C.Muted)
        Text("• Để riêng: cất dữ liệu hiện tại (đăng nhập lại tài khoản cũ sẽ thấy lại), tải dữ liệu của ${c.user.email} về.", fontSize = 13.sp, color = C.Muted)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextButton(onClick = { AppState.cancelConflict() }) { Text("Huỷ") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { AppState.resolveConflict(separate = true) }) { Text("Để riêng") }
            Button(onClick = { AppState.resolveConflict(separate = false) }) { Text("Gộp") }
        }
    }
}
