package com.tnl.snapnote

import android.app.Application
import com.tnl.snapnote.data.NoteRepository

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        NoteRepository.init(this)
    }
}
