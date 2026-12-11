package com.dailybriefing.app.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.dailybriefing.app.data.repository.BriefingRepository

class RefreshWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val repo = BriefingRepository(context.applicationContext)
        repo.syncLatestForWidget()
        // Always ensure widget redraws with latest cache even if network failed
        BriefingWidget().update(context, glanceId)
    }
}
