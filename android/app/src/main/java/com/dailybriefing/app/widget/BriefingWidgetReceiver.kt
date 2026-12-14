package com.dailybriefing.app.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.dailybriefing.app.worker.BriefingSyncWorker

class BriefingWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BriefingWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        BriefingSyncWorker.cancelPeriodicSync(context)
        BriefingSyncWorker.scheduleNextEditionWindows(context)
        BriefingSyncWorker.enqueueImmediateSync(context)
    }
}
