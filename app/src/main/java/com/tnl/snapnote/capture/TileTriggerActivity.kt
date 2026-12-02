package com.tnl.snapnote.capture

import android.app.Activity
import android.os.Bundle

/** Activity trong suốt: thanh thông báo thu lại rồi mới chụp. */
class TileTriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CaptureService.instance?.requestCapture(650)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
