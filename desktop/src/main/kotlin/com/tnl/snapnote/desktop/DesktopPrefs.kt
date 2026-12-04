package com.tnl.snapnote.desktop

import org.json.JSONObject
import java.io.File
import java.util.Base64

object DataDirs {
    /** %APPDATA%\TNL SnapNote */
    val base: File by lazy {
        val appData = System.getenv("APPDATA")?.let { File(it) } ?: File(System.getProperty("user.home"), ".tnl-snapnote")
        File(appData, "TNL SnapNote").apply { mkdirs() }
    }
    val settingsFile: File get() = File(base, "settings.json")
}

/** Phím tắt: tổ hợp modifier (Win32 MOD_*) + phím ("S", "F9"…). */
data class HotkeySpec(val mods: Int, val key: String) {
    companion object {
        const val MOD_ALT = 0x1
        const val MOD_CONTROL = 0x2
        const val MOD_SHIFT = 0x4
        const val MOD_WIN = 0x8
        val KEYS: List<String> = ('A'..'Z').map { it.toString() } + ('0'..'9').map { it.toString() } + (1..12).map { "F$it" }

        fun parse(s: String?, def: HotkeySpec): HotkeySpec {
            if (s.isNullOrBlank()) return def
            val parts = s.split('+')
            var m = 0
            parts.dropLast(1).forEach {
                when (it.uppercase()) {
                    "CTRL" -> m = m or MOD_CONTROL
                    "ALT" -> m = m or MOD_ALT
                    "SHIFT" -> m = m or MOD_SHIFT
                    "WIN" -> m = m or MOD_WIN
                }
            }
            val k = parts.last().uppercase()
            return if (m == 0 || k !in KEYS) def else HotkeySpec(m, k)
        }
    }

    val vk: Int
        get() = when {
            key.length == 1 -> key[0].code
            key.startsWith("F") -> 0x70 + (key.drop(1).toIntOrNull() ?: 1) - 1
            else -> 0
        }

    fun label(): String = buildList {
        if (mods and MOD_CONTROL != 0) add("Ctrl")
        if (mods and MOD_ALT != 0) add("Alt")
        if (mods and MOD_SHIFT != 0) add("Shift")
        if (mods and MOD_WIN != 0) add("Win")
        add(key)
    }.joinToString("+")

    fun store(): String = label().uppercase()
}

/** Cài đặt của bản Windows, lưu ở settings.json. Refresh token được mã hoá bằng DPAPI của Windows. */
object DesktopPrefs {
    val DEF_REGION = HotkeySpec(HotkeySpec.MOD_CONTROL or HotkeySpec.MOD_ALT or HotkeySpec.MOD_SHIFT, "S")
    val DEF_FULL = HotkeySpec(HotkeySpec.MOD_CONTROL or HotkeySpec.MOD_ALT or HotkeySpec.MOD_SHIFT, "A")

    var accountEmail: String? = null
    var accountName: String? = null
    var accountPhoto: String? = null
    private var refreshTokenEnc: String? = null
    var autoSync = true
    var lastSyncAt = 0L
    var hotkeyRegion = DEF_REGION
    var hotkeyFull = DEF_FULL
    var autostart = true
    var captureDelayMs = 300
    var lastCardId: String? = null

    fun load() {
        val f = DataDirs.settingsFile
        if (!f.exists()) { save(); return }
        runCatching {
            val o = JSONObject(f.readText())
            accountEmail = o.optString("accountEmail").ifBlank { null }
            accountName = o.optString("accountName").ifBlank { null }
            accountPhoto = o.optString("accountPhoto").ifBlank { null }
            refreshTokenEnc = o.optString("refreshToken").ifBlank { null }
            autoSync = o.optBoolean("autoSync", true)
            lastSyncAt = o.optLong("lastSyncAt", 0L)
            hotkeyRegion = HotkeySpec.parse(o.optString("hotkeyRegion"), DEF_REGION)
            hotkeyFull = HotkeySpec.parse(o.optString("hotkeyFull"), DEF_FULL)
            autostart = o.optBoolean("autostart", true)
            captureDelayMs = o.optInt("captureDelayMs", 300)
            lastCardId = o.optString("lastCardId").ifBlank { null }
        }
    }

    @Synchronized
    fun save() {
        val o = JSONObject()
            .put("accountEmail", accountEmail ?: "")
            .put("accountName", accountName ?: "")
            .put("accountPhoto", accountPhoto ?: "")
            .put("refreshToken", refreshTokenEnc ?: "")
            .put("autoSync", autoSync)
            .put("lastSyncAt", lastSyncAt)
            .put("hotkeyRegion", hotkeyRegion.store())
            .put("hotkeyFull", hotkeyFull.store())
            .put("autostart", autostart)
            .put("captureDelayMs", captureDelayMs)
            .put("lastCardId", lastCardId ?: "")
        val tmp = File(DataDirs.base, "settings.json.tmp")
        tmp.writeText(o.toString(2))
        if (!tmp.renameTo(DataDirs.settingsFile)) { DataDirs.settingsFile.delete(); tmp.renameTo(DataDirs.settingsFile) }
    }

    var refreshToken: String?
        get() = refreshTokenEnc?.let { enc ->
            runCatching {
                val raw = Base64.getDecoder().decode(enc.removePrefix("dpapi:"))
                if (enc.startsWith("dpapi:")) String(com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(raw), Charsets.UTF_8)
                else String(raw, Charsets.UTF_8)
            }.getOrNull()
        }
        set(v) {
            refreshTokenEnc = v?.let { tok ->
                val bytes = tok.toByteArray(Charsets.UTF_8)
                runCatching { "dpapi:" + Base64.getEncoder().encodeToString(com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(bytes)) }
                    .getOrElse { Base64.getEncoder().encodeToString(bytes) }
            }
        }

    fun clearAccount() {
        accountEmail = null; accountName = null; accountPhoto = null; refreshToken = null; lastSyncAt = 0L
        save()
    }

    val version: String by lazy {
        runCatching {
            val p = java.util.Properties()
            DesktopPrefs::class.java.getResourceAsStream("/tnl-version.properties")?.use { p.load(it) }
            p.getProperty("version")
        }.getOrNull() ?: "dev"
    }
}
