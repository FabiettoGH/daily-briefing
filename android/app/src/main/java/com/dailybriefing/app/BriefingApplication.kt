package com.dailybriefing.app

import android.app.Application
import com.dailybriefing.app.worker.BriefingSyncWorker

class BriefingApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BriefingSyncWorker.schedulePeriodicSync(this)
    }
}
