package com.dailybriefing.app.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.dailybriefing.app.R
import com.dailybriefing.app.audio.PodcastPlaybackService
import com.dailybriefing.app.data.local.BriefingStore
import com.dailybriefing.app.data.model.KpiItem
import com.dailybriefing.app.data.model.LatestBriefing
import com.dailybriefing.app.data.remote.BriefingApi
import com.dailybriefing.app.ui.MainActivity

class BriefingWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(SIZE_4X2, SIZE_4X3)
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appContext = context.applicationContext
        val store = BriefingStore(appContext)
        val cached = store.getCachedLatest()
        val (playingEpisodeId, rawStatus) = if (PodcastPlaybackService.isServiceAlive) {
            store.getWidgetPlaybackState()
        } else {
            null to PodcastPlaybackService.WIDGET_STATUS_IDLE
        }

        provideContent {
            WidgetContent(
                appContext = appContext,
                briefing = cached,
                playingEpisodeId = playingEpisodeId,
                playStatus = rawStatus,
            )
        }
    }

    @Composable
    private fun WidgetContent(
        appContext: Context,
        briefing: LatestBriefing?,
        playingEpisodeId: String?,
        playStatus: String,
    ) {
        val size = LocalSize.current
        val isTall = size.height >= 170.dp

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(R.drawable.widget_card_bg))
                .clickable(actionStartActivity<MainActivity>())
                .padding(horizontal = 14.dp, vertical = if (isTall) 13.dp else 10.dp),
        ) {
            HeaderRow(
                appContext = appContext,
                briefing = briefing,
                playingEpisodeId = playingEpisodeId,
                playStatus = playStatus,
            )

            Spacer(modifier = GlanceModifier.height(if (isTall) 10.dp else 7.dp))

            if (briefing == null) {
                EmptyStateContent()
            } else {
                KpiRow(kpis = briefing.kpis.take(3), isTall = isTall)
                Spacer(modifier = GlanceModifier.height(if (isTall) 9.dp else 6.dp))
                HighlightsList(
                    highlights = briefing.highlights.take(if (isTall) 3 else 2),
                    isTall = isTall,
                )
            }
        }
    }

    @Composable
    private fun HeaderRow(
        appContext: Context,
        briefing: LatestBriefing?,
        playingEpisodeId: String?,
        playStatus: String,
    ) {
        val editionLabel = when (briefing?.editionKey) {
            "evening" -> "每日晚报"
            "morning" -> "每日早报"
            else -> briefing?.edition ?: "每日简报"
        }
        val dateText = briefing?.date?.removePrefix("2026-")?.removePrefix("2025-") ?: "等待同步"

        val isSameIssue = briefing != null && playingEpisodeId == briefing.id
        val isPlaying = isSameIssue && playStatus == PodcastPlaybackService.WIDGET_STATUS_PLAYING
        val isBuffering = isSameIssue && playStatus == PodcastPlaybackService.WIDGET_STATUS_BUFFERING
        val isActive = isPlaying || isBuffering

        val playBgRes = if (isActive) R.drawable.widget_pause_pill_bg else R.drawable.widget_play_pill_bg
        val playIconRes = if (isPlaying) R.drawable.ic_pause_widget else R.drawable.ic_play_widget
        val playLabelColor = if (isActive) Color(0xFF1D1D1F) else Color(0xFFF5F5F7)
        val durSec = briefing?.audioDurationSec
        val idleLabel = if (durSec != null && durSec > 0) {
            "%02d:%02d".format(durSec / 60, durSec % 60)
        } else {
            "播客"
        }
        val playLabel = when {
            isBuffering -> "缓冲中"
            isPlaying -> "暂停"
            else -> idleLabel
        }

        val playIntent = Intent(appContext, PodcastPlaybackService::class.java).apply {
            action = PodcastPlaybackService.ACTION_WIDGET_TOGGLE_PLAY
            data = Uri.parse("dailybriefing://widget-play/${briefing?.id ?: "latest"}")
            if (briefing != null) {
                putExtra(PodcastPlaybackService.EXTRA_EPISODE_ID, briefing.id)
                putExtra(
                    PodcastPlaybackService.EXTRA_EPISODE_TITLE,
                    briefing.title.ifBlank { "每日${briefing.edition} · ${briefing.date}" },
                )
                briefing.audioUrl?.takeIf { it.isNotBlank() }?.let { rawUrl ->
                    putExtra(PodcastPlaybackService.EXTRA_AUDIO_URL, BriefingApi().resolveUrl(rawUrl))
                }
                putExtra(PodcastPlaybackService.EXTRA_DURATION_SEC, briefing.audioDurationSec ?: 0)
            }
        }

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = GlanceModifier
                    .background(ImageProvider(R.drawable.widget_pill_bg))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = editionLabel,
                    style = TextStyle(
                        color = ColorProvider(Color(0xFFF5F5F7)),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }

            Spacer(modifier = GlanceModifier.width(7.dp))

            Text(
                text = dateText,
                style = TextStyle(
                    color = ColorProvider(Color(0xCCFFFFFF)),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )

            Row(
                modifier = GlanceModifier
                    .background(ImageProvider(playBgRes))
                    .clickable(actionStartService(playIntent, isForegroundService = true))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    provider = ImageProvider(playIconRes),
                    contentDescription = playLabel,
                    modifier = GlanceModifier.size(12.dp),
                )
                Spacer(modifier = GlanceModifier.width(4.dp))
                Text(
                    text = playLabel,
                    style = TextStyle(
                        color = ColorProvider(playLabelColor),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }

            Spacer(modifier = GlanceModifier.width(6.dp))

            Row(
                modifier = GlanceModifier
                    .background(ImageProvider(R.drawable.widget_pill_bg))
                    .clickable(actionRunCallback<RefreshWidgetAction>())
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_refresh_widget),
                    contentDescription = "刷新简报",
                    modifier = GlanceModifier.size(13.dp),
                )
            }
        }
    }

    @Composable
    private fun KpiRow(kpis: List<KpiItem>, isTall: Boolean) {
        if (kpis.isEmpty()) return
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            kpis.forEachIndexed { index, kpi ->
                if (index > 0) {
                    Spacer(modifier = GlanceModifier.width(7.dp))
                }
                val valColor = when {
                    kpi.value.trim().startsWith("-") -> Color(0xFFFF6961)
                    kpi.value.trim().startsWith("+") -> Color(0xFF30D158)
                    else -> Color(0xFFFFFFFF)
                }
                Column(
                    modifier = GlanceModifier
                        .defaultWeight()
                        .background(ImageProvider(R.drawable.widget_kpi_bg))
                        .padding(horizontal = 8.dp, vertical = if (isTall) 7.dp else 5.dp),
                ) {
                    Text(
                        text = kpi.label,
                        style = TextStyle(
                            color = ColorProvider(Color(0xB8FFFFFF)),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = kpi.value,
                        style = TextStyle(
                            color = ColorProvider(valColor),
                            fontSize = if (isTall) 14.sp else 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    if (isTall) {
                        Text(
                            text = kpi.sub,
                            style = TextStyle(
                                color = ColorProvider(Color(0x99FFFFFF)),
                                fontSize = 9.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun HighlightsList(highlights: List<String>, isTall: Boolean) {
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(ImageProvider(R.drawable.widget_kpi_bg))
                .padding(horizontal = 10.dp, vertical = if (isTall) 8.dp else 6.dp),
        ) {
            highlights.forEachIndexed { idx, line ->
                if (idx > 0) {
                    Spacer(modifier = GlanceModifier.height(if (isTall) 5.dp else 3.dp))
                }
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = "%02d ".format(idx + 1),
                        style = TextStyle(
                            color = ColorProvider(Color(0x8CFFFFFF)),
                            fontSize = if (isTall) 11.sp else 10.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = line,
                        style = TextStyle(
                            color = ColorProvider(Color(0xF2FFFFFF)),
                            fontSize = if (isTall) 11.5.sp else 10.5.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        maxLines = if (isTall) 2 else 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                }
            }
        }
    }

    @Composable
    private fun EmptyStateContent() {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(R.drawable.widget_kpi_bg))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "暂无本地缓存简报",
                style = TextStyle(
                    color = ColorProvider(Color(0xFFF5F5F7)),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = "点击右上角刷新或打开 App 拉取今日早晚报",
                style = TextStyle(
                    color = ColorProvider(Color(0xB3FFFFFF)),
                    fontSize = 11.sp,
                ),
                maxLines = 2,
            )
        }
    }

    companion object {
        private val SIZE_4X2 = DpSize(250.dp, 110.dp)
        private val SIZE_4X3 = DpSize(250.dp, 180.dp)
    }
}
