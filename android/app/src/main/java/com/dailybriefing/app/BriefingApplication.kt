package com.dailybriefing.app

import android.app.Application
import com.dailybriefing.app.notification.BriefingNotifier
import com.dailybriefing.app.worker.BriefingSyncWorker

class BriefingApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        BriefingNotifier.ensureChannel(this)
        BriefingSyncWorker.schedulePeriodicSync(this)
        BriefingSyncWorker.scheduleNextEditionWindows(this)
    }
}
