package com.dailybriefing.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dailybriefing.app.data.model.ArchiveIndexItem
import com.dailybriefing.app.data.model.EpisodeProgress
import com.dailybriefing.app.ui.theme.BriefingTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveSheet(
    items: List<ArchiveIndexItem>,
    selectedIssueId: String?,
    activeAudioEpisodeId: String? = null,
    isAudioPlaying: Boolean = false,
    progressMap: Map<String, EpisodeProgress> = emptyMap(),
    onSelect: (ArchiveIndexItem) -> Unit,
    onPlayAudio: (ArchiveIndexItem) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val p = BriefingTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    var editionFilter by remember { mutableStateOf("all") } // "all" | "morning" | "evening"

    val filteredItems = remember(items, searchQuery, editionFilter) {
        val q = searchQuery.trim().lowercase()
        items.filter { item ->
            val matchEdition = editionFilter == "all" || item.editionKey == editionFilter
            val matchQuery = q.isEmpty() ||
                item.title.lowercase().contains(q) ||
                item.lead.lowercase().contains(q) ||
                item.date.lowercase().contains(q) ||
                item.edition.lowercase().contains(q)
            matchEdition && matchQuery
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = LiquidSheetShape,
        containerColor = p.canvas,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(38.dp)
                    .height(4.5.dp)
                    .clip(CircleShape)
                    .background(p.inkSubtle.copy(alpha = 0.4f)),
            )
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "历史归档",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.4).sp,
                            color = p.inkPrimary,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "共 ${items.size} 期早晚报 · 支持离线阅读与收听",
                            fontSize = 12.sp,
                            color = p.inkMuted,
                        )
                    }
                    LiquidGlassContainer(
                        modifier = Modifier.size(36.dp),
                        shape = CircleShape,
                        elevation = 6.dp,
                        onClick = onDismiss,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭归档",
                            tint = p.inkPrimary,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // iOS 27 Segmented Filter Control with Liquid Glass active pill
                if (items.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(p.surfaceMuted)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val filters = listOf(
                            "all" to "全部",
                            "morning" to "早报",
                            "evening" to "晚报",
                        )
                        filters.forEach { (key, label) ->
                            val active = editionFilter == key
                            if (active) {
                                LiquidGlassContainer(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp),
                                    shape = CircleShape,
                                    elevation = 4.dp,
                                    onClick = { editionFilter = key },
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = p.inkPrimary,
                                    )
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .clip(CircleShape)
                                        .clickable { editionFilter = key },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = p.inkMuted,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                when {
                    items.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "暂无归档记录，请下拉或点击右上角刷新",
                                color = p.inkMuted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    filteredItems.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "没有找到匹配的往期简报",
                                color = p.inkMuted,
                                fontSize = 14.sp,
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(top = 2.dp, bottom = 104.dp),
                        ) {
                            items(filteredItems, key = { it.id }) { item ->
                                val isSelected = item.id == selectedIssueId
                                val isMorning = item.editionKey == "morning"
                                val hasAudio = !item.audioUrl.isNullOrBlank()
                                val isPlayingThis = hasAudio && item.id == activeAudioEpisodeId && isAudioPlaying
                                val durBadge = formatDurationBadge(item.audioDurationSec)
                                val progress = progressMap[item.id]
                                val progressLabel = formatListeningBadge(progress, item.audioDurationSec)
                                val progressFraction = computeListeningFraction(progress, item.audioDurationSec)

                                Surface(
                                    onClick = { onSelect(item) },
                                    shape = RoundedCornerShape(18.dp),
                                    color = p.surface,
                                    border = BorderStroke(
                                        width = if (isSelected) 1.25.dp else 0.75.dp,
                                        color = if (isSelected) p.inkPrimary else p.hairline,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 13.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = if (isMorning) "早报" else "晚报",
                                                    color = p.inkPrimary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(p.accentSoft)
                                                        .padding(horizontal = 8.dp, vertical = 2.5.dp),
                                                )
                                                Text(
                                                    text = item.date,
                                                    style = TextStyle(
                                                        color = p.inkPrimary,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontFeatureSettings = "tnum",
                                                    ),
                                                )
                                                if (isSelected) {
                                                    Text(
                                                        text = "· 阅读中",
                                                        color = p.inkPrimary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                } else if (progress?.completed == true) {
                                                    Text(
                                                        text = "· 已听完",
                                                        color = p.inkMuted,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                    )
                                                }
                                            }

                                            if (hasAudio) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .background(if (isPlayingThis) p.accent else p.accentSoft)
                                                        .clickable { onPlayAudio(item) }
                                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = if (isPlayingThis) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                                        contentDescription = if (isPlayingThis) "暂停播客" else "播放播客",
                                                        tint = if (isPlayingThis) p.accentOn else p.inkPrimary,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                    Text(
                                                        text = durBadge ?: "播客",
                                                        style = TextStyle(
                                                            color = if (isPlayingThis) p.accentOn else p.inkPrimary,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontFeatureSettings = "tnum",
                                                        ),
                                                    )
                                                }
                                            }
                                        }

                                        if (item.lead.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text(
                                                text = item.lead,
                                                color = p.inkMuted,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }

                                        if (progressFraction != null && progressLabel != null && progress?.completed != true) {
                                            Spacer(modifier = Modifier.height(10.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(3.dp)
                                                        .clip(CircleShape)
                                                        .background(p.hairline),
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth(progressFraction)
                                                            .height(3.dp)
                                                            .clip(CircleShape)
                                                            .background(p.inkPrimary),
                                                    )
                                                }
                                                Text(
                                                    text = progressLabel,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = p.inkMuted,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Floating iOS 27 Liquid Glass Search Capsule (Thumb Zone)
            if (items.isNotEmpty()) {
                ScrollEdgeFeather(
                    top = false,
                    height = 96.dp,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
                LiquidGlassContainer(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .height(50.dp),
                    shape = CircleShape,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "搜索",
                            tint = p.inkMuted,
                            modifier = Modifier.size(18.dp),
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "搜索标题、摘要或日期",
                                    fontSize = 14.sp,
                                    color = p.inkSubtle,
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = p.inkPrimary,
                                ),
                                cursorBrush = SolidColor(p.inkPrimary),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (searchQuery.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "清空搜索",
                                tint = p.inkMuted,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { searchQuery = "" },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatListeningBadge(progress: EpisodeProgress?, expectedDurationSec: Int?): String? {
    if (progress == null) return null
    if (progress.completed) return "已听完"
    if (progress.positionMs < 3_000L) return null
    val totalMs = progress.durationMs.takeIf { it > 0L } ?: ((expectedDurationSec ?: 0) * 1000L)
    if (totalMs > progress.positionMs) {
        val remainMin = (((totalMs - progress.positionMs) + 59_999L) / 60_000L).coerceAtLeast(1L)
        return "剩 $remainMin 分钟"
    }
    return "听到 ${formatTimeMs(progress.positionMs)}"
}

private fun computeListeningFraction(progress: EpisodeProgress?, expectedDurationSec: Int?): Float? {
    if (progress == null || progress.completed || progress.positionMs < 3_000L) return null
    val totalMs = progress.durationMs.takeIf { it > 0L } ?: ((expectedDurationSec ?: 0) * 1000L)
    if (totalMs <= 0L) return null
    return (progress.positionMs.toFloat() / totalMs.toFloat()).coerceIn(0.02f, 0.98f)
}
