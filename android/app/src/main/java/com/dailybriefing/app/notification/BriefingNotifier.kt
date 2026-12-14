package com.dailybriefing.app.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dailybriefing.app.R
import com.dailybriefing.app.data.model.LatestBriefing
import com.dailybriefing.app.ui.MainActivity

object BriefingNotifier {

    const val CHANNEL_ID = "daily_briefing_updates"
    const val NOTIFICATION_ID = 1001
    const val EXTRA_ISSUE_ID = "extra_issue_id"
    const val EXTRA_AUTO_PLAY = "extra_auto_play"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "早晚报更新提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "每天早报、晚报及配套精讲播客发布时弹出提醒"
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun showNewBriefingNotification(context: Context, latest: LatestBriefing): Boolean {
        ensureChannel(context)
        if (!hasNotificationPermission(context)) {
            return false
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_ISSUE_ID, latest.id)
            putExtra(EXTRA_AUTO_PLAY, false)
        }
        val openPendingIntent = PendingIntent.getActivity(
            context,
            1001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = "每日${latest.edition}已更新 · ${latest.date}"
        val summaryLine = latest.highlights.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: latest.title.ifBlank { "点击查看本期科技与影视简报" }

        val expandedBuilder = StringBuilder()
        latest.highlights.forEachIndexed { idx, hl ->
            if (hl.isNotBlank()) {
                if (expandedBuilder.isNotEmpty()) expandedBuilder.append('\n')
                expandedBuilder.append("${idx + 1}. $hl")
            }
        }
        val hasAudio = !latest.audioUrl.isNullOrBlank()
        if (hasAudio) {
            val durLabel = latest.audioDurationSec?.takeIf { it > 0 }?.let { sec ->
                val m = sec / 60
                val s = sec % 60
                String.format("%d:%02d", m, s)
            }
            if (expandedBuilder.isNotEmpty()) expandedBuilder.append("\n\n")
            expandedBuilder.append(
                if (durLabel != null) "🎧 含 $durLabel 单人精讲播客，点击即听" else "🎧 含精讲播客音频，点击即听"
            )
        }
        val bigText = expandedBuilder.toString().ifBlank { summaryLine }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(summaryLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setContentIntent(openPendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        if (hasAudio) {
            val playIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_ISSUE_ID, latest.id)
                putExtra(EXTRA_AUTO_PLAY, true)
            }
            val playPendingIntent = PendingIntent.getActivity(
                context,
                1002,
                playIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "🎧 立即听播客", playPendingIntent)
        }

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
