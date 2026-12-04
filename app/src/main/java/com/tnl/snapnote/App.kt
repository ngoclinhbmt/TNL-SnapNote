package com.tnl.snapnote

import android.app.Application
import com.tnl.snapnote.data.NoteRepository
import com.tnl.snapnote.sync.SyncManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        NoteRepository.init(filesDir)
        SyncManager.init(this)
        NoteRepository.onChanged = { SyncManager.onLocalChange(this) }
    }
}
