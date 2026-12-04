package com.tnl.snapnote.data

import android.content.Context
import android.content.SharedPreferences

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("tnl_prefs", Context.MODE_PRIVATE)

    /** Tự cắt thanh trạng thái khỏi ảnh dọc. */
    var cropStatusBar: Boolean
        get() = sp.getBoolean("cropStatusBar", true)
        set(v) = sp.edit().putBoolean("cropStatusBar", v).apply()

    /** Hiện nút nổi khi có phiên chụp. Tắt thì chỉ chụp bằng ô Quick Settings. */
    var showBubble: Boolean
        get() = sp.getBoolean("showBubble", true)
        set(v) = sp.edit().putBoolean("showBubble", v).apply()

    /** Thời gian chờ sau khi ẩn nút rồi mới chụp (ms). */
    var captureDelayMs: Int
        get() = sp.getInt("captureDelayMs", 150)
        set(v) = sp.edit().putInt("captureDelayMs", v).apply()

    /** Cỡ nút nổi (dp). */
    var bubbleSizeDp: Int
        get() = sp.getInt("bubbleSizeDp", 44)
        set(v) = sp.edit().putInt("bubbleSizeDp", v).apply()

    var bubbleAlpha: Float
        get() = sp.getFloat("bubbleAlpha", 0.55f)
        set(v) = sp.edit().putFloat("bubbleAlpha", v).apply()

    var bubbleX: Int
        get() = sp.getInt("bubbleX", -1)
        set(v) = sp.edit().putInt("bubbleX", v).apply()

    var bubbleY: Int
        get() = sp.getInt("bubbleY", -1)
        set(v) = sp.edit().putInt("bubbleY", v).apply()

    var lastCardId: String?
        get() = sp.getString("lastCardId", null)
        set(v) = sp.edit().putString("lastCardId", v).apply()

    // ---- Tài khoản Google ----
    var accountEmail: String?
        get() = sp.getString("accountEmail", null)
        set(v) = sp.edit().putString("accountEmail", v).apply()

    var accountName: String?
        get() = sp.getString("accountName", null)
        set(v) = sp.edit().putString("accountName", v).apply()

    var accountPhoto: String?
        get() = sp.getString("accountPhoto", null)
        set(v) = sp.edit().putString("accountPhoto", v).apply()

    var autoSync: Boolean
        get() = sp.getBoolean("autoSync", true)
        set(v) = sp.edit().putBoolean("autoSync", v).apply()

    var wifiOnly: Boolean
        get() = sp.getBoolean("wifiOnly", false)
        set(v) = sp.edit().putBoolean("wifiOnly", v).apply()

    var lastSyncAt: Long
        get() = sp.getLong("lastSyncAt", 0L)
        set(v) = sp.edit().putLong("lastSyncAt", v).apply()

    fun clearAccount() {
        sp.edit().remove("accountEmail").remove("accountName").remove("accountPhoto").remove("lastSyncAt").apply()
    }
}
