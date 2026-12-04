package com.tnl.snapnote.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import javax.swing.SwingUtilities

/**
 * Phím tắt toàn hệ thống bằng Win32 RegisterHotKey: Windows giữ tổ hợp phím cho TNL SnapNote,
 * phần mềm đang mở sẽ không nhận phím đó (không bị "Save As" nhầm).
 */
object Hotkeys {
    private const val ID_REGION = 1
    private const val ID_FULL = 2
    private const val MOD_NOREPEAT = 0x4000
    private const val WM_HOTKEY = 0x0312
    private const val PM_REMOVE = 1

    var onRegion: () -> Unit = {}
    var onFull: () -> Unit = {}

    /** Thông báo lỗi khi một phần mềm khác đã giữ tổ hợp phím. */
    var error by mutableStateOf<String?>(null)
        private set

    @Volatile private var reload = true
    private var thread: Thread? = null

    fun start() {
        if (thread != null) return
        thread = Thread({ loop() }, "tnl-hotkeys").apply { isDaemon = true; start() }
    }

    fun reload() { reload = true }

    private fun loop() {
        val u = try { User32.INSTANCE } catch (e: Throwable) { error = "Phím tắt chỉ chạy trên Windows"; return }
        val msg = WinUser.MSG()
        while (true) {
            if (reload) {
                reload = false
                u.UnregisterHotKey(null, ID_REGION)
                u.UnregisterHotKey(null, ID_FULL)
                val r = DesktopPrefs.hotkeyRegion
                val f = DesktopPrefs.hotkeyFull
                val errs = ArrayList<String>()
                if (!u.RegisterHotKey(null, ID_REGION, r.mods or MOD_NOREPEAT, r.vk)) errs += r.label()
                if (!u.RegisterHotKey(null, ID_FULL, f.mods or MOD_NOREPEAT, f.vk)) errs += f.label()
                error = if (errs.isEmpty()) null
                else "Không đăng ký được ${errs.joinToString(", ")} – phần mềm khác đang dùng. Đổi phím trong Cài đặt."
            }
            while (u.PeekMessage(msg, null, 0, 0, PM_REMOVE)) {
                if (msg.message == WM_HOTKEY) {
                    when (msg.wParam.toInt()) {
                        ID_REGION -> SwingUtilities.invokeLater { onRegion() }
                        ID_FULL -> SwingUtilities.invokeLater { onFull() }
                    }
                }
            }
            Thread.sleep(25)
        }
    }
}
