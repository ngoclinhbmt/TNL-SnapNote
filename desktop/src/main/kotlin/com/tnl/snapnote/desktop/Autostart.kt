package com.tnl.snapnote.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

/** Tự chạy cùng Windows: ghi khoá HKCU\...\Run (chạy ẩn dưới khay với --tray). */
object Autostart {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "TNL SnapNote"

    fun apply(enabled: Boolean) {
        val exe = System.getProperty("jpackage.app-path") ?: return // chỉ khi chạy bản đã cài / portable
        runCatching {
            if (enabled) Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, "\"$exe\" --tray")
            else if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME))
                Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME)
        }
    }
}
