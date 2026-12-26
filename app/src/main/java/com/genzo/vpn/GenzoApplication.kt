package com.genzo.vpn

import android.app.Application
import com.genzo.vpn.work.SourceUpdateWorker

class GenzoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SourceUpdateWorker.schedule(this)
    }
}
