package com.dailybriefing.app.ui.components

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

/**
 * Renders a 1080px-wide monochrome Apple News editorial poster PNG for any shared briefing item
 * (adapting automatically to the current Light/Dark reading mode) and launches the system share sheet.
 */
object ShareCardGenerator {

    private const val CARD_WIDTH = 1080
    private const val OUTER_PAD = 56f
    private const val INNER_PAD = 64f
    private const val CARD_RADIUS = 52f

    fun shareItemAsPoster(
        context: Context,
        title: String,
        text: String,
        url: String,
        editionLabel: String,
        darkTheme: Boolean,
    ): Boolean {
        val cleanTitle = title.trim()
        val cleanText = text.trim()
        val cleanUrl = url.trim()
        if (cleanTitle.isBlank() && cleanText.isBlank()) return false

        val pngFile = runCatching {
            val bitmap = renderPosterBitmap(
                title = cleanTitle.ifBlank { "每日科技与影视早晚报" },
                body = cleanText,
                url = cleanUrl,
                editionLabel = editionLabel.ifBlank { "每日简报" },
                darkTheme = darkTheme,
            )
            saveBitmapToCache(context, bitmap).also { bitmap.recycle() }
        }.getOrNull() ?: return false

        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pngFile)
        }.getOrNull() ?: return false

        val caption = buildString {
            if (cleanTitle.isNotBlank()) append("【").append(cleanTitle).append("】")
            if (cleanUrl.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(cleanUrl)
            }
        }

        return runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, cleanTitle.ifBlank { "每日科技与影视早晚报" })
                if (caption.isNotBlank()) {
                    putExtra(Intent.EXTRA_TEXT, caption)
                }
                clipData = ClipData.newUri(context.contentResolver, "DailyBriefingShareCard", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "分享资讯卡片").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    private fun renderPosterBitmap(
        title: String,
        body: String,
        url: String,
        editionLabel: String,
        darkTheme: Boolean,
    ): Bitmap {
        val outerBg = if (darkTheme) Color.parseColor("#08080A") else Color.parseColor("#E8E8ED")
        val cardBg = if (darkTheme) Color.parseColor("#141416") else Color.parseColor("#FFFFFF")
        val cardStroke = if (darkTheme) Color.parseColor("#1FFFFFFF") else Color.parseColor("#14000000")
        val subSurface = if (darkTheme) Color.parseColor("#12FFFFFF") else Color.parseColor("#F5F5F7")
        val subStroke = if (darkTheme) Color.parseColor("#1AFFFFFF") else Color.parseColor("#0E000000")
        val inkPrimary = if (darkTheme) Color.parseColor("#F5F5F7") else Color.parseColor("#1D1D1F")
        val inkBody = if (darkTheme) Color.parseColor("#D1D1D6") else Color.parseColor("#3A3A3C")
        val inkMuted = if (darkTheme) Color.parseColor("#98989D") else Color.parseColor("#6E6E73")
        val accentBg = if (darkTheme) Color.parseColor("#F5F5F7") else Color.parseColor("#1D1D1F")
        val accentFg = if (darkTheme) Color.parseColor("#0A0A0C") else Color.parseColor("#FFFFFF")
        val pillBg = if (darkTheme) Color.parseColor("#17FFFFFF") else Color.parseColor("#0F000000")
        val dividerColor = if (darkTheme) Color.parseColor("#1CFFFFFF") else Color.parseColor("#12000000")

        val contentWidth = (CARD_WIDTH - (OUTER_PAD + INNER_PAD) * 2).toInt()

        // Split optional lens/insight note from main body if present
        val (mainBody, lensLabel, lensText) = splitBodyAndLens(body)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkPrimary
            textSize = 54f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = -0.02f
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkBody
            textSize = 37f
            typeface = Typeface.DEFAULT
        }
        val lensPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkBody
            textSize = 33f
            typeface = Typeface.DEFAULT
        }

        val titleLayout = buildStaticLayout(title, titlePaint, contentWidth, 1.30f)
        val bodyLayout = if (mainBody.isNotBlank()) buildStaticLayout(mainBody, bodyPaint, contentWidth, 1.58f) else null
        val lensPadH = 38f
        val lensLayout = if (lensText.isNotBlank()) {
            buildStaticLayout(lensText, lensPaint, (contentWidth - lensPadH * 2).toInt(), 1.52f)
        } else {
            null
        }

        // Measure dynamic total height
        var cursorY = OUTER_PAD + INNER_PAD
        cursorY += 44f // header row
        cursorY += 46f // gap
        cursorY += titleLayout.height.toFloat()
        if (bodyLayout != null) {
            cursorY += 42f
            cursorY += bodyLayout.height.toFloat()
        }
        val lensBoxHeight = if (lensLayout != null) 34f + 46f + 22f + lensLayout.height.toFloat() + 34f else 0f
        if (lensLayout != null) {
            cursorY += 40f + lensBoxHeight
        }
        cursorY += 54f // space before divider
        cursorY += 2f + 44f + 86f // divider + gap + footer
        cursorY += INNER_PAD + OUTER_PAD

        val totalHeight = cursorY.toInt().coerceIn(720, 3200)
        val bitmap = Bitmap.createBitmap(CARD_WIDTH, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(outerBg)

        // Main card container
        val cardRect = RectF(OUTER_PAD, OUTER_PAD, CARD_WIDTH - OUTER_PAD, totalHeight - OUTER_PAD)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardBg
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = cardStroke
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        canvas.drawRoundRect(cardRect, CARD_RADIUS, CARD_RADIUS, fillPaint)
        canvas.drawRoundRect(cardRect, CARD_RADIUS, CARD_RADIUS, strokePaint)

        val leftX = OUTER_PAD + INNER_PAD
        val rightX = CARD_WIDTH - OUTER_PAD - INNER_PAD
        var y = OUTER_PAD + INNER_PAD

        // 1. Header row: dot + DAILY BRIEFING + editionLabel
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = inkPrimary }
        canvas.drawCircle(leftX + 10f, y + 20f, 10f, dotPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        canvas.drawText("DAILY BRIEFING", leftX + 34f, y + 30f, headerPaint)

        val editionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(editionLabel, rightX, y + 30f, editionPaint)
        y += 44f + 46f

        // 2. Title
        canvas.save()
        canvas.translate(leftX, y)
        titleLayout.draw(canvas)
        canvas.restore()
        y += titleLayout.height.toFloat()

        // 3. Body
        if (bodyLayout != null) {
            y += 42f
            canvas.save()
            canvas.translate(leftX, y)
            bodyLayout.draw(canvas)
            canvas.restore()
            y += bodyLayout.height.toFloat()
        }

        // 4. Optional Lens Box
        if (lensLayout != null) {
            y += 40f
            val boxRect = RectF(leftX, y, rightX, y + lensBoxHeight)
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = subSurface }
            val boxStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = subStroke
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            canvas.drawRoundRect(boxRect, 34f, 34f, boxPaint)
            canvas.drawRoundRect(boxRect, 34f, 34f, boxStroke)

            val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentFg
                textSize = 26f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val badgeTextW = badgeTextPaint.measureText(lensLabel)
            val badgeRect = RectF(leftX + lensPadH, y + 32f, leftX + lensPadH + badgeTextW + 34f, y + 78f)
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentBg }
            canvas.drawRoundRect(badgeRect, 14f, 14f, badgeBgPaint)
            canvas.drawText(lensLabel, badgeRect.left + 17f, badgeRect.top + 32f, badgeTextPaint)

            canvas.save()
            canvas.translate(leftX + lensPadH, y + 32f + 46f + 22f)
            lensLayout.draw(canvas)
            canvas.restore()
            y += lensBoxHeight
        }

        // 5. Divider & Footer
        y += 54f
        val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = dividerColor
            strokeWidth = 2f
        }
        canvas.drawLine(leftX, y, rightX, y, divPaint)
        y += 44f

        // Minimal monochrome Plan F emblem badge
        val emblemRect = RectF(leftX, y + 6f, leftX + 74f, y + 80f)
        val emblemBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentBg }
        canvas.drawRoundRect(emblemRect, 20f, 20f, emblemBgPaint)

        val playTri = Path().apply {
            moveTo(emblemRect.left + 28f, emblemRect.top + 22f)
            lineTo(emblemRect.left + 53f, emblemRect.centerY())
            lineTo(emblemRect.left + 28f, emblemRect.bottom - 22f)
            close()
        }
        val emblemFgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentFg }
        canvas.drawPath(playTri, emblemFgPaint)

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkPrimary
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val sourcePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 25f
        }
        val host = runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull().orEmpty()
        val sourceLine = if (host.isNotBlank()) "来源：$host · AI 精讲" else "每日科技与影视早晚报 · AI 精讲"
        canvas.drawText("每日科技与影视早晚报", leftX + 96f, y + 36f, brandPaint)
        canvas.drawText(sourceLine, leftX + 96f, y + 72f, sourcePaint)

        // Right pill badge
        val rightLabel = "早晚报精选"
        val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val pillW = pillTextPaint.measureText(rightLabel) + 44f
        val pillRect = RectF(rightX - pillW, y + 18f, rightX, y + 68f)
        val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillBg }
        canvas.drawRoundRect(pillRect, 999f, 999f, pillBgPaint)
        canvas.drawText(rightLabel, pillRect.left + 22f, pillRect.top + 33f, pillTextPaint)

        return bitmap
    }

    private fun splitBodyAndLens(raw: String): Triple<String, String, String> {
        val markers = listOf("【交互范式透镜】", "[交互范式]", "【深度洞察】", "【产品透镜】", "【行业启示】")
        for (marker in markers) {
            val idx = raw.indexOf(marker)
            if (idx >= 0) {
                val main = raw.substring(0, idx).trim()
                val lens = raw.substring(idx + marker.length).trim().trimStart('：', ':').trim()
                val label = marker.trim('【', '】', '[', ']')
                return Triple(main, label, lens)
            }
        }
        return Triple(raw, "", "")
    }

    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        lineMult: Float,
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(100))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, lineMult)
            .setIncludePad(false)
            .build()
    }

    private fun saveBitmapToCache(context: Context, bitmap: Bitmap): File {
        val dir = File(context.cacheDir, "share_cards").apply { mkdirs() }
        // Prune old share cards so cache stays tidy
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(5)
            ?.forEach { runCatching { it.delete() } }

        val outFile = File(dir, "briefing_card_${System.currentTimeMillis()}.png")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 96, fos)
        }
        return outFile
    }
}
