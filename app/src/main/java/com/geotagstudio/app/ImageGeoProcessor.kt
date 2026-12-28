package com.geotagstudio.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class PhotoExifInfo(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitude: Double? = null,
    val timestampMillis: Long? = null,
    val description: String = ""
)

data class SavedGalleryPhoto(
    val uri: Uri,
    val displayName: String,
    val dateModifiedMillis: Long,
    val sizeBytes: Long
)

private fun openUriStream(context: Context, uri: Uri): InputStream? {
    return try {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            FileInputStream(File(uri.path!!))
        } else {
            context.contentResolver.openInputStream(uri)
        }
    } catch (_: Exception) {
        null
    }
}

suspend fun readPhotoExif(context: Context, uri: Uri): PhotoExifInfo =
    withContext(Dispatchers.IO) {
        val originalUri = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri.scheme == "content") {
                MediaStore.setRequireOriginal(uri)
            } else {
                uri
            }
        } catch (_: Exception) {
            uri
        }

        val stream = openUriStream(context, originalUri)
            ?: openUriStream(context, uri)
            ?: return@withContext PhotoExifInfo()

        stream.use { input ->
            try {
                val exif = ExifInterface(input)
                val latLong = exif.latLong
                val alt = exif.getAltitude(Double.NaN).takeIf { !it.isNaN() }
                val rawDate = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                val millis = rawDate?.let { parseExifDate(it) }
                val desc = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION).orEmpty()
                PhotoExifInfo(
                    latitude = latLong?.getOrNull(0),
                    longitude = latLong?.getOrNull(1),
                    altitude = alt,
                    timestampMillis = millis,
                    description = desc
                )
            } catch (_: Exception) {
                PhotoExifInfo()
            }
        }
    }

private fun parseExifDate(raw: String): Long? = try {
    SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw.trim())?.time
} catch (_: Exception) {
    null
}

suspend fun loadOrientedBitmap(
    context: Context,
    uri: Uri,
    maxSidePx: Int = 2560
): Bitmap? = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            val source = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                ImageDecoder.createSource(File(uri.path!!))
            } else {
                ImageDecoder.createSource(context.contentResolver, uri)
            }
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val rawMax = max(w, h)
                if (rawMax > maxSidePx && w > 0 && h > 0) {
                    val scale = maxSidePx.toFloat() / rawMax.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
            return@withContext decoded
        } catch (_: Exception) {
            // Fall through to BitmapFactory decoder
        }
    }

    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = openUriStream(context, uri) ?: return@withContext null
        boundsStream.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }

        val rawMax = max(bounds.outWidth, bounds.outHeight)
        if (rawMax <= 0) return@withContext null

        var sampleSize = 1
        while (rawMax / sampleSize > maxSidePx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openUriStream(context, uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return@withContext null

        val orientation = try {
            openUriStream(context, uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return@withContext decoded
        }

        val rotated = Bitmap.createBitmap(
            decoded,
            0,
            0,
            decoded.width,
            decoded.height,
            matrix,
            true
        )
        if (rotated !== decoded) decoded.recycle()
        rotated
    } catch (_: Exception) {
        null
    }
}

fun renderStampedBitmap(
    source: Bitmap,
    data: GeoStampData,
    miniMap: Bitmap?,
    logoBitmap: Bitmap?
): Bitmap {
    if (data.exportMode != ExportMode.STAMP_AND_EXIF) {
        return source.copy(Bitmap.Config.ARGB_8888, true)
    }
    return when (data.stampStyle) {
        StampStyle.CLASSIC_CLEAN -> renderClassicCleanStamp(source, data, miniMap, logoBitmap)
        StampStyle.CLASSIC_GPS -> renderClassicGpsStamp(source, data, miniMap, logoBitmap)
        StampStyle.DARK_CARD, StampStyle.LIGHT_CARD, StampStyle.MINIMAL_LINE ->
            renderModernCardStamp(source, data, miniMap, logoBitmap)
    }
}

private fun renderClassicCleanStamp(
    source: Bitmap,
    data: GeoStampData,
    miniMap: Bitmap?,
    logoBitmap: Bitmap?
): Bitmap {
    val result = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(result)
    val w = result.width.toFloat()
    val h = result.height.toFloat()
    val s = (w / 1080f).coerceIn(0.42f, 3.0f)
    val ts = data.textScale.coerceIn(0.75f, 1.35f)
    val isTop = data.stampPosition == StampPosition.TOP

    val margin = 22f * s
    val gap = 16f * s
    val cardPadX = 22f * s
    val cardPadY = 18f * s
    val radius = 12f * s
    val alphaInt = (data.cardOpacity.coerceIn(0.25f, 0.96f) * 255).roundToInt()

    val showMap = data.showMiniMap
    val mapW = if (showMap) (w * 0.245f).coerceIn(145f * s, 290f * s) else 0f
    val cardLeft = if (showMap) margin + mapW + gap else margin
    val cardRight = w - margin
    val cardWidth = cardRight - cardLeft
    val textWidth = (cardWidth - cardPadX * 2f).roundToInt().coerceAtLeast(140)

    val showFlag = data.showCountryFlag && data.flagCode != FlagCode.NONE
    val flagW = 50f * s * ts.coerceIn(0.85f, 1.2f)
    val flagH = 33f * s * ts.coerceIn(0.85f, 1.2f)
    val flagGap = 14f * s

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 44f * s * ts
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 25.5f * s * ts
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }

    val headline = data.placeTitle.ifBlank {
        if (data.hasValidCoordinates()) "Pinned Location" else "GeoTag Studio"
    }.trim()

    val titleMaxForFlag = if (showFlag) (textWidth - flagW - flagGap).coerceAtLeast(120f) else textWidth.toFloat()
    val rawTitleW = titlePaint.measureText(headline)
    if (rawTitleW > titleMaxForFlag && rawTitleW <= titleMaxForFlag * 1.28f) {
        titlePaint.textSize = titlePaint.textSize * (titleMaxForFlag / rawTitleW)
    }
    val titleLayoutWidth = if (showFlag && titlePaint.measureText(headline) <= titleMaxForFlag) {
        titleMaxForFlag.roundToInt().coerceAtLeast(100)
    } else {
        textWidth
    }
    val titleLayout = StaticLayout.Builder
        .obtain(headline, 0, headline.length, titlePaint, titleLayoutWidth)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(2f * s, 1.04f)
        .build()

    data class TextBlock(val layout: StaticLayout, val topGap: Float)
    val bodyBlocks = mutableListOf<TextBlock>()
    fun addBody(text: String, topGap: Float) {
        if (text.isBlank()) return
        val layout = StaticLayout.Builder
            .obtain(text.trim(), 0, text.trim().length, bodyPaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(3f * s, 1.08f)
            .build()
        bodyBlocks += TextBlock(layout, topGap)
    }

    if (data.showAddress && data.address.isNotBlank()) {
        addBody(data.address, 8f * s)
    }
    if (data.showLatLong) {
        val coordLine = CoordinateFormatter.formatLine(
            data.latitude,
            data.longitude,
            data.altitude,
            data.coordinateFormat
        )
        if (coordLine.isNotBlank()) addBody(coordLine, 6f * s)
    }
    if (data.showPlusCode && data.plusCode.isNotBlank()) {
        addBody("Plus Code : ${data.plusCode.trim()}", 5f * s)
    }
    if (data.showDateTime && data.dateTimeText.isNotBlank()) {
        addBody(data.dateTimeText, 6f * s)
    }
    if (data.showNote) {
        if (data.noteLine1.isNotBlank()) {
            val trimmed = data.noteLine1.trim()
            val formattedNote = if (trimmed.lowercase(Locale.US).startsWith("note")) trimmed else "Note : $trimmed"
            addBody(formattedNote, 6f * s)
        }
        val line2 = data.effectiveNoteLine2()
        if (line2.isNotBlank()) addBody(line2, 4f * s)
    }

    val totalTextHeight = titleLayout.height + bodyBlocks.sumOf { (it.topGap + it.layout.height).toDouble() }.toFloat()
    val cardHeight = max(totalTextHeight + cardPadY * 2f, if (showMap) mapW * 1.04f else 190f * s)
    val badgeH = 44f * s
    val hasBadge = data.showTopBadge && data.badgeTitle.isNotBlank()

    val cardTop: Float
    val cardBottom: Float
    if (isTop) {
        cardTop = margin + if (hasBadge) badgeH else 0f
        cardBottom = (cardTop + cardHeight).coerceAtMost(h - margin)
    } else {
        cardBottom = h - margin
        cardTop = (cardBottom - cardHeight).coerceAtLeast(margin + if (hasBadge) badgeH else 0f)
    }

    // 1. Floating top-right badge
    if (hasBadge) {
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 23f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val bIconSize = if (logoBitmap != null && data.showStampLogo) 28f * s else 0f
        val bPadX = 14f * s
        val bGap = if (bIconSize > 0f) 9f * s else 0f
        val textW = badgeTextPaint.measureText(data.badgeTitle.trim())
        val badgeW = bPadX * 2f + bIconSize + bGap + textW
        val badgeRect = RectF(cardRight - badgeW, cardTop - badgeH, cardRight, cardTop)

        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((alphaInt + 18).coerceAtMost(245), 14, 18, 26)
        }
        val badgePath = Path().apply {
            addRoundRect(
                badgeRect,
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f),
                Path.Direction.CW
            )
        }
        canvas.drawPath(badgePath, badgeBg)

        var bx = badgeRect.left + bPadX
        if (bIconSize > 0f && logoBitmap != null) {
            val iconTop = badgeRect.centerY() - bIconSize / 2f
            val iconRect = RectF(bx, iconTop, bx + bIconSize, iconTop + bIconSize)
            val iconClip = Path().apply { addRoundRect(iconRect, 5f * s, 5f * s, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(iconClip)
            canvas.drawBitmap(logoBitmap, null, iconRect, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
            bx += bIconSize + bGap
        }
        val fm = badgeTextPaint.fontMetrics
        val baseline = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(data.badgeTitle.trim(), bx, baseline, badgeTextPaint)
    }

    // 2. Left Mini-Map Box
    if (showMap) {
        val mapRect = RectF(margin, cardTop, margin + mapW, cardBottom)
        drawMiniMapIntoRect(canvas, mapRect, radius, miniMap, s)
    }

    // 3. Main Card
    val cardRect = RectF(cardLeft, cardTop, cardRight, cardBottom)
    val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(alphaInt, 14, 18, 26)
    }
    val topRightRadius = if (hasBadge) 0f else radius
    val cardPath = Path().apply {
        addRoundRect(
            cardRect,
            floatArrayOf(radius, radius, topRightRadius, topRightRadius, radius, radius, radius, radius),
            Path.Direction.CW
        )
    }
    canvas.drawPath(cardPath, cardBg)

    // 4. Headline + Inline Flag
    val textLeft = cardLeft + cardPadX
    val actualCardH = cardBottom - cardTop
    var cursorY = cardTop + ((actualCardH - totalTextHeight) / 2f).coerceAtLeast(cardPadY * 0.5f)

    canvas.save()
    canvas.translate(textLeft, cursorY)
    titleLayout.draw(canvas)
    canvas.restore()

    if (showFlag) {
        val lastLineIdx = (titleLayout.lineCount - 1).coerceAtLeast(0)
        val lineRight = textLeft + titleLayout.getLineRight(lastLineIdx)
        val lineTop = cursorY + titleLayout.getLineTop(lastLineIdx)
        val lineBottom = cursorY + titleLayout.getLineBottom(lastLineIdx)
        val lineCenterY = (lineTop + lineBottom) / 2f
        if (lineRight + flagGap + flagW <= cardRight - cardPadX + 4f * s) {
            val flagRect = RectF(
                lineRight + flagGap,
                lineCenterY - flagH / 2f,
                lineRight + flagGap + flagW,
                lineCenterY + flagH / 2f
            )
            drawCountryFlag(canvas, flagRect, data.flagCode, s)
        }
    }

    cursorY += titleLayout.height

    for (block in bodyBlocks) {
        cursorY += block.topGap
        canvas.save()
        canvas.translate(textLeft, cursorY)
        block.layout.draw(canvas)
        canvas.restore()
        cursorY += block.layout.height
    }

    return result
}

private fun renderClassicGpsStamp(
    source: Bitmap,
    data: GeoStampData,
    miniMap: Bitmap?,
    logoBitmap: Bitmap?
): Bitmap {
    val result = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(result)
    val w = result.width.toFloat()
    val h = result.height.toFloat()
    val s = (w / 1080f).coerceIn(0.42f, 3.0f)
    val ts = data.textScale.coerceIn(0.75f, 1.35f)
    val isTop = data.stampPosition == StampPosition.TOP

    val margin = 22f * s
    val gap = 16f * s
    val cardPadX = 18f * s
    val cardPadY = 14f * s
    val radius = 10f * s
    val alphaInt = (data.cardOpacity.coerceIn(0.25f, 0.96f) * 255).roundToInt()

    val showMap = data.showMiniMap
    val mapW = if (showMap) (w * 0.21f).coerceIn(130f * s, 260f * s) else 0f
    val cardLeft = if (showMap) margin + mapW + gap else margin
    val cardRight = w - margin
    val cardWidth = cardRight - cardLeft

    val hasRightCol = data.showStampLogo ||
        (data.showTelemetry && data.temperature.isNotBlank()) ||
        (data.showCompassMagnetic && (data.compassText.isNotBlank() || data.magneticField.isNotBlank()))
    val rightColW = if (hasRightCol) (195f * s).coerceAtMost(cardWidth * 0.30f) else 0f
    val textWidth = (cardWidth - cardPadX * 2f - rightColW - if (hasRightCol) 12f * s else 0f)
        .roundToInt()
        .coerceAtLeast(120)

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 38f * s * ts
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F1F5F9")
        textSize = 20f * s * ts
    }
    val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E8F0")
        textSize = 19f * s * ts
    }

    data class TextBlock(val layout: StaticLayout, val topGap: Float)
    val blocks = mutableListOf<TextBlock>()
    fun addBlock(text: String, paint: TextPaint, topGap: Float) {
        if (text.isBlank()) return
        val layout = StaticLayout.Builder
            .obtain(text.trim(), 0, text.trim().length, paint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f * s, 1.04f)
            .build()
        blocks += TextBlock(layout, if (blocks.isEmpty()) 0f else topGap)
    }

    val headline = data.placeTitle.ifBlank {
        if (data.hasValidCoordinates()) "Pinned Location" else "GeoTag Studio"
    }
    addBlock(headline, titlePaint, 0f)
    if (data.showAddress && data.address.isNotBlank()) {
        addBlock(data.address, bodyPaint, 6f * s)
    }
    if (data.showLatLong) {
        val coordLine = CoordinateFormatter.formatLine(
            data.latitude,
            data.longitude,
            data.altitude,
            data.coordinateFormat
        )
        if (coordLine.isNotBlank()) addBlock(coordLine, subPaint, 5f * s)
    }
    if (data.showPlusCode && data.plusCode.isNotBlank()) {
        addBlock("Plus Code : ${data.plusCode.trim()}", subPaint, 4f * s)
    }
    if (data.showDateTime && data.dateTimeText.isNotBlank()) {
        addBlock(data.dateTimeText, subPaint, 5f * s)
    }
    if (data.showNote) {
        if (data.noteLine1.isNotBlank()) addBlock(data.noteLine1, subPaint, 4f * s)
        val line2 = data.effectiveNoteLine2()
        if (line2.isNotBlank()) addBlock(line2, subPaint, 3f * s)
    }

    val leftTextHeight = blocks.sumOf { (it.topGap + it.layout.height).toDouble() }.toFloat()

    val bottomItems = mutableListOf<Pair<String, String>>()
    if (data.showTelemetry) {
        if (data.windSpeed.isNotBlank()) bottomItems += "wind" to data.windSpeed.trim()
        if (data.humidity.isNotBlank()) bottomItems += "humidity" to data.humidity.trim()
        if (data.pressure.isNotBlank()) bottomItems += "pressure" to data.pressure.trim()
    }
    val bottomRowHeight = if (bottomItems.isNotEmpty() || (data.showCompassMagnetic && data.magneticField.isNotBlank())) {
        44f * s
    } else {
        0f
    }

    var rightColMinH = 0f
    if (data.showStampLogo && logoBitmap != null) rightColMinH += 88f * s
    if (data.showTelemetry && data.temperature.isNotBlank()) rightColMinH += 46f * s
    if (data.showCompassMagnetic && data.compassText.isNotBlank()) rightColMinH += 44f * s
    if (data.showCompassMagnetic && data.magneticField.isNotBlank()) rightColMinH += 42f * s

    val mainBodyHeight = max(leftTextHeight + if (bottomRowHeight > 0f) bottomRowHeight + 10f * s else 0f, rightColMinH)
    val cardHeight = max(mainBodyHeight + cardPadY * 2f, if (showMap) mapW * 1.10f else 170f * s)
    val badgeH = 44f * s
    val hasBadge = data.showTopBadge && data.badgeTitle.isNotBlank()

    val cardTop: Float
    val cardBottom: Float
    if (isTop) {
        cardTop = margin + if (hasBadge) badgeH else 0f
        cardBottom = (cardTop + cardHeight).coerceAtMost(h - margin)
    } else {
        cardBottom = h - margin
        cardTop = (cardBottom - cardHeight).coerceAtLeast(margin + if (hasBadge) badgeH else 0f)
    }

    if (hasBadge) {
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 24f * s
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bIconSize = if (logoBitmap != null) 28f * s else 0f
        val bPadX = 14f * s
        val bGap = if (logoBitmap != null) 8f * s else 0f
        val textW = badgeTextPaint.measureText(data.badgeTitle.trim())
        val badgeW = bPadX * 2f + bIconSize + bGap + textW
        val badgeRect = RectF(cardRight - badgeW, cardTop - badgeH, cardRight, cardTop)

        val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((alphaInt + 18).coerceAtMost(245), 14, 18, 26)
        }
        val badgePath = Path().apply {
            addRoundRect(
                badgeRect,
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f),
                Path.Direction.CW
            )
        }
        canvas.drawPath(badgePath, badgeBg)

        var bx = badgeRect.left + bPadX
        if (logoBitmap != null) {
            val iconTop = badgeRect.centerY() - bIconSize / 2f
            val iconRect = RectF(bx, iconTop, bx + bIconSize, iconTop + bIconSize)
            val iconClip = Path().apply { addRoundRect(iconRect, 5f * s, 5f * s, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(iconClip)
            canvas.drawBitmap(logoBitmap, null, iconRect, Paint(Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
            bx += bIconSize + bGap
        }
        val fm = badgeTextPaint.fontMetrics
        val baseline = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(data.badgeTitle.trim(), bx, baseline, badgeTextPaint)
    }

    if (showMap) {
        val mapRect = RectF(margin, cardTop, margin + mapW, cardBottom)
        drawMiniMapIntoRect(canvas, mapRect, radius, miniMap, s)
    }

    val cardRect = RectF(cardLeft, cardTop, cardRight, cardBottom)
    val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(alphaInt, 14, 18, 26)
    }
    val topRightRadius = if (hasBadge) 0f else radius
    val cardPath = Path().apply {
        addRoundRect(
            cardRect,
            floatArrayOf(radius, radius, topRightRadius, topRightRadius, radius, radius, radius, radius),
            Path.Direction.CW
        )
    }
    canvas.drawPath(cardPath, cardBg)

    var cursorY = cardTop + cardPadY
    val textLeft = cardLeft + cardPadX
    for (block in blocks) {
        cursorY += block.topGap
        canvas.save()
        canvas.translate(textLeft, cursorY)
        block.layout.draw(canvas)
        canvas.restore()
        cursorY += block.layout.height
    }

    val metricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24f * s
    }
    val rightColLeft = cardRight - cardPadX - rightColW
    var rightY = cardTop + cardPadY + 4f * s

    if (data.showStampLogo && logoBitmap != null) {
        val logoSz = 78f * s
        val logoLeft = cardRight - cardPadX - logoSz - 16f * s
        val logoRect = RectF(logoLeft, rightY, logoLeft + logoSz, rightY + logoSz)
        val logoClip = Path().apply { addRoundRect(logoRect, 12f * s, 12f * s, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(logoClip)
        canvas.drawBitmap(logoBitmap, null, logoRect, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
        rightY += logoSz + 16f * s
    }

    if (data.showTelemetry && data.temperature.isNotBlank()) {
        drawSunIcon(canvas, rightColLeft + 18f * s, rightY + 14f * s, 14f * s)
        val fm = metricPaint.fontMetrics
        canvas.drawText(
            data.temperature.trim(),
            rightColLeft + 44f * s,
            rightY + 14f * s - (fm.ascent + fm.descent) / 2f,
            metricPaint
        )
        rightY += 44f * s
    }

    if (data.showCompassMagnetic && data.compassText.isNotBlank()) {
        drawCompassIcon(canvas, rightColLeft + 18f * s, rightY + 14f * s, 14f * s)
        val fm = metricPaint.fontMetrics
        canvas.drawText(
            data.compassText.trim(),
            rightColLeft + 44f * s,
            rightY + 14f * s - (fm.ascent + fm.descent) / 2f,
            metricPaint
        )
    }

    if (bottomRowHeight > 0f) {
        val rowCenterY = cardBottom - cardPadY - 14f * s
        val fm = metricPaint.fontMetrics
        val baseline = rowCenterY - (fm.ascent + fm.descent) / 2f

        val leftBarW = (if (data.showCompassMagnetic && data.magneticField.isNotBlank()) {
            rightColLeft - textLeft - 12f * s
        } else {
            cardRight - cardPadX - textLeft
        }).coerceAtLeast(100f * s)

        if (bottomItems.isNotEmpty()) {
            val slotW = leftBarW / bottomItems.size.toFloat()
            bottomItems.forEachIndexed { idx, (kind, value) ->
                val sx = textLeft + idx * slotW
                when (kind) {
                    "wind" -> drawWindIcon(canvas, sx + 14f * s, rowCenterY, 13f * s)
                    "humidity" -> drawHumidityIcon(canvas, sx + 14f * s, rowCenterY, 13f * s)
                    "pressure" -> drawPressureIcon(canvas, sx + 14f * s, rowCenterY, 13f * s)
                }
                canvas.drawText(value, sx + 36f * s, baseline, metricPaint)
            }
        }

        if (data.showCompassMagnetic && data.magneticField.isNotBlank()) {
            drawMagneticIcon(canvas, rightColLeft + 18f * s, rowCenterY, 14f * s)
            canvas.drawText(data.magneticField.trim(), rightColLeft + 44f * s, baseline, metricPaint)
        }
    }

    return result
}

private fun renderModernCardStamp(
    source: Bitmap,
    data: GeoStampData,
    miniMap: Bitmap?,
    logoBitmap: Bitmap?
): Bitmap {
    val result = source.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(result)
    val w = result.width.toFloat()
    val h = result.height.toFloat()
    val s = (w / 1080f).coerceIn(0.45f, 3.0f)
    val ts = data.textScale.coerceIn(0.75f, 1.35f)
    val isTop = data.stampPosition == StampPosition.TOP

    val outerMargin = 24f * s
    val pad = 20f * s
    val cornerRadius = 22f * s
    val mapGap = 18f * s
    val alphaInt = (data.cardOpacity.coerceIn(0.3f, 0.96f) * 255).roundToInt()

    val isLight = data.stampStyle == StampStyle.LIGHT_CARD
    val isMinimal = data.stampStyle == StampStyle.MINIMAL_LINE

    val titleColor = if (isLight) Color.parseColor("#0F172A") else Color.WHITE
    val bodyColor = if (isLight) Color.parseColor("#334155") else Color.parseColor("#E2E8F0")
    val metaColor = if (isLight) Color.parseColor("#0F766E") else Color.parseColor("#5EEAD4")

    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = titleColor
        textSize = 31f * s * ts
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val addressPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bodyColor
        textSize = 22f * s * ts
    }
    val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = metaColor
        textSize = 20f * s * ts
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val detailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bodyColor
        textSize = 20f * s * ts
    }

    val cardLeft = outerMargin
    val cardRight = w - outerMargin
    val cardWidth = cardRight - cardLeft

    val showMapBox = data.showMiniMap
    val mapSize = if (showMapBox) (190f * s).coerceAtMost(cardWidth * 0.30f) else 0f
    val logoRightReserve = if (data.showStampLogo && logoBitmap != null) 74f * s else 0f
    val textLeft = if (showMapBox) cardLeft + pad + mapSize + mapGap else cardLeft + pad
    val textWidth = (cardRight - pad - textLeft - logoRightReserve).roundToInt().coerceAtLeast(100)

    data class TextBlock(val layout: StaticLayout, val topGap: Float)
    val blocks = mutableListOf<TextBlock>()
    fun addBlock(text: String, paint: TextPaint, topGap: Float) {
        if (text.isBlank()) return
        val layout = StaticLayout.Builder
            .obtain(text.trim(), 0, text.trim().length, paint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2f * s, 1.05f)
            .build()
        blocks += TextBlock(layout, if (blocks.isEmpty()) 0f else topGap)
    }

    val headline = data.placeTitle.ifBlank {
        if (data.hasValidCoordinates()) "Pinned Location" else data.badgeTitle.ifBlank { "GeoTag Studio" }
    }
    addBlock(headline, titlePaint, 0f)
    if (data.showAddress && data.address.isNotBlank()) addBlock(data.address, addressPaint, 6f * s)
    if (data.showLatLong) {
        val coordLine = CoordinateFormatter.formatLine(
            data.latitude,
            data.longitude,
            data.altitude,
            data.coordinateFormat
        )
        if (coordLine.isNotBlank()) addBlock(coordLine, metaPaint, 7f * s)
    }
    if (data.showPlusCode && data.plusCode.isNotBlank()) {
        addBlock("Plus Code: ${data.plusCode.trim()}", detailPaint, 4f * s)
    }
    if (data.showDateTime && data.dateTimeText.isNotBlank()) {
        addBlock(data.dateTimeText, detailPaint, 5f * s)
    }
    val telemetrySummary = buildList {
        if (data.showTelemetry) {
            if (data.temperature.isNotBlank()) add(data.temperature.trim())
            if (data.windSpeed.isNotBlank()) add(data.windSpeed.trim())
            if (data.humidity.isNotBlank()) add("RH ${data.humidity.trim()}")
            if (data.pressure.isNotBlank()) add(data.pressure.trim())
        }
        if (data.showCompassMagnetic) {
            if (data.compassText.isNotBlank()) add(data.compassText.trim())
            if (data.magneticField.isNotBlank()) add(data.magneticField.trim())
        }
    }.joinToString(" • ")
    if (telemetrySummary.isNotBlank()) addBlock(telemetrySummary, detailPaint, 5f * s)

    if (data.showNote) {
        val combinedNote = listOf(data.noteLine1, data.effectiveNoteLine2())
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" • ")
        if (combinedNote.isNotEmpty()) addBlock(combinedNote, detailPaint, 5f * s)
    }

    val textHeight = blocks.sumOf { (it.topGap + it.layout.height).toDouble() }.toFloat()
    val contentHeight = max(textHeight, if (showMapBox) mapSize else 0f)
    val cardHeight = contentHeight + pad * 2f

    val cardTop: Float
    val cardBottom: Float
    if (isTop) {
        cardTop = outerMargin
        cardBottom = (cardTop + cardHeight).coerceAtMost(h - outerMargin)
    } else {
        cardBottom = h - outerMargin
        cardTop = (cardBottom - cardHeight).coerceAtLeast(outerMargin)
    }

    if (isMinimal) {
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = if (isTop) {
                LinearGradient(
                    0f, 0f, 0f, (cardBottom + 90f * s).coerceAtMost(h),
                    Color.argb(220, 10, 14, 22), Color.TRANSPARENT, Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    0f, (cardTop - 90f * s).coerceAtLeast(0f), 0f, h,
                    Color.TRANSPARENT, Color.argb(220, 10, 14, 22), Shader.TileMode.CLAMP
                )
            }
        }
        if (isTop) {
            canvas.drawRect(0f, 0f, w, (cardBottom + 90f * s).coerceAtMost(h), scrimPaint)
        } else {
            canvas.drawRect(0f, (cardTop - 90f * s).coerceAtLeast(0f), w, h, scrimPaint)
        }
    } else {
        val bgRect = RectF(cardLeft, cardTop, cardRight, cardBottom)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isLight) Color.argb(alphaInt.coerceAtLeast(200), 255, 255, 255)
            else Color.argb(alphaInt, 15, 23, 42)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * s
            color = if (isLight) Color.argb(75, 15, 23, 42) else Color.argb(70, 255, 255, 255)
        }
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint)
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, borderPaint)
    }

    if (showMapBox) {
        val mapTop = cardTop + ((cardBottom - cardTop) - mapSize) / 2f
        val mapRect = RectF(cardLeft + pad, mapTop, cardLeft + pad + mapSize, mapTop + mapSize)
        drawMiniMapIntoRect(canvas, mapRect, 14f * s, miniMap, s)
    }

    if (data.showStampLogo && logoBitmap != null) {
        val sz = 58f * s
        val logoRect = RectF(cardRight - pad - sz, cardTop + pad, cardRight - pad, cardTop + pad + sz)
        val clip = Path().apply { addRoundRect(logoRect, 10f * s, 10f * s, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(logoBitmap, null, logoRect, Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.restore()
    }

    var cursorY = cardTop + ((cardBottom - cardTop) - textHeight) / 2f
    for (block in blocks) {
        cursorY += block.topGap
        canvas.save()
        canvas.translate(textLeft, cursorY)
        block.layout.draw(canvas)
        canvas.restore()
        cursorY += block.layout.height
    }

    return result
}

private fun drawMiniMapIntoRect(
    canvas: Canvas,
    mapRect: RectF,
    radius: Float,
    miniMap: Bitmap?,
    s: Float
) {
    val clipPath = Path().apply { addRoundRect(mapRect, radius, radius, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(clipPath)
    if (miniMap != null) {
        val srcRatio = miniMap.width.toFloat() / miniMap.height.toFloat()
        val dstRatio = mapRect.width() / mapRect.height()
        val drawRect = if (srcRatio > dstRatio) {
            val scaledW = mapRect.height() * srcRatio
            val dx = (scaledW - mapRect.width()) / 2f
            RectF(mapRect.left - dx, mapRect.top, mapRect.right + dx, mapRect.bottom)
        } else {
            val scaledH = mapRect.width() / srcRatio
            val dy = (scaledH - mapRect.height()) / 2f
            RectF(mapRect.left, mapRect.top - dy, mapRect.right, mapRect.bottom + dy)
        }
        canvas.drawBitmap(miniMap, null, drawRect, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        drawOfflineMapPlaceholder(canvas, mapRect, s)
    }
    canvas.restore()
}

private fun drawCountryFlag(canvas: Canvas, rect: RectF, code: FlagCode, s: Float) {
    if (code == FlagCode.NONE) return
    val clip = Path().apply { addRoundRect(rect, 4f * s, 4f * s, Path.Direction.CW) }
    val p = Paint(Paint.ANTI_ALIAS_FLAG)

    canvas.save()
    canvas.clipPath(clip)
    val w = rect.width()
    val h = rect.height()

    when (code) {
        FlagCode.IN -> {
            p.color = Color.parseColor("#FF9933")
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + h / 3f, p)
            p.color = Color.WHITE
            canvas.drawRect(rect.left, rect.top + h / 3f, rect.right, rect.top + 2f * h / 3f, p)
            p.color = Color.parseColor("#138808")
            canvas.drawRect(rect.left, rect.top + 2f * h / 3f, rect.right, rect.bottom, p)

            val cx = rect.centerX()
            val cy = rect.centerY()
            val r = h * 0.135f
            val chakraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#000080")
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * s
            }
            canvas.drawCircle(cx, cy, r, chakraPaint)
            chakraPaint.strokeWidth = 0.9f * s
            for (i in 0 until 12) {
                val angle = i * Math.PI / 6.0
                val dx = (cos(angle) * r).toFloat()
                val dy = (sin(angle) * r).toFloat()
                canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, chakraPaint)
            }
        }
        FlagCode.US -> {
            val stripeH = h / 7f
            for (i in 0 until 7) {
                p.color = if (i % 2 == 0) Color.parseColor("#B22234") else Color.WHITE
                canvas.drawRect(rect.left, rect.top + i * stripeH, rect.right, rect.top + (i + 1) * stripeH, p)
            }
            p.color = Color.parseColor("#3C3B6E")
            canvas.drawRect(rect.left, rect.top, rect.left + w * 0.44f, rect.top + stripeH * 4f, p)
        }
        FlagCode.GB -> {
            p.color = Color.parseColor("#012169")
            canvas.drawRect(rect, p)
            val whiteDiag = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = h * 0.14f }
            val whiteCross = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = h * 0.24f }
            val redCross = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C8102E"); strokeWidth = h * 0.14f }
            canvas.drawLine(rect.left, rect.top, rect.right, rect.bottom, whiteDiag)
            canvas.drawLine(rect.right, rect.top, rect.left, rect.bottom, whiteDiag)
            canvas.drawLine(rect.centerX(), rect.top, rect.centerX(), rect.bottom, whiteCross)
            canvas.drawLine(rect.left, rect.centerY(), rect.right, rect.centerY(), whiteCross)
            canvas.drawLine(rect.centerX(), rect.top, rect.centerX(), rect.bottom, redCross)
            canvas.drawLine(rect.left, rect.centerY(), rect.right, rect.centerY(), redCross)
        }
        FlagCode.AE -> {
            p.color = Color.parseColor("#00732F")
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + h / 3f, p)
            p.color = Color.WHITE
            canvas.drawRect(rect.left, rect.top + h / 3f, rect.right, rect.top + 2f * h / 3f, p)
            p.color = Color.BLACK
            canvas.drawRect(rect.left, rect.top + 2f * h / 3f, rect.right, rect.bottom, p)
            p.color = Color.parseColor("#FF0000")
            canvas.drawRect(rect.left, rect.top, rect.left + w * 0.26f, rect.bottom, p)
        }
        FlagCode.SG -> {
            p.color = Color.parseColor("#EF3340")
            canvas.drawRect(rect.left, rect.top, rect.right, rect.centerY(), p)
            p.color = Color.WHITE
            canvas.drawRect(rect.left, rect.centerY(), rect.right, rect.bottom, p)
            p.color = Color.WHITE
            canvas.drawCircle(rect.left + w * 0.22f, rect.top + h * 0.25f, h * 0.16f, p)
            p.color = Color.parseColor("#EF3340")
            canvas.drawCircle(rect.left + w * 0.27f, rect.top + h * 0.25f, h * 0.14f, p)
        }
        FlagCode.MY -> {
            val stripeH = h / 7f
            for (i in 0 until 7) {
                p.color = if (i % 2 == 0) Color.parseColor("#CC0001") else Color.WHITE
                canvas.drawRect(rect.left, rect.top + i * stripeH, rect.right, rect.top + (i + 1) * stripeH, p)
            }
            p.color = Color.parseColor("#010066")
            canvas.drawRect(rect.left, rect.top, rect.left + w * 0.48f, rect.top + stripeH * 4f, p)
            p.color = Color.parseColor("#FFCC00")
            canvas.drawCircle(rect.left + w * 0.22f, rect.top + stripeH * 2f, h * 0.14f, p)
        }
        FlagCode.JP -> {
            p.color = Color.WHITE
            canvas.drawRect(rect, p)
            p.color = Color.parseColor("#BC002D")
            canvas.drawCircle(rect.centerX(), rect.centerY(), h * 0.28f, p)
        }
        FlagCode.NONE -> Unit
    }

    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * s
        color = Color.argb(90, 255, 255, 255)
    }
    canvas.restore()
    canvas.drawRoundRect(rect, 4f * s, 4f * s, border)
}

private fun drawSunIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FACC15")
        strokeWidth = r * 0.22f
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawCircle(cx, cy, r * 0.55f, p)
    for (i in 0 until 8) {
        val a = i * Math.PI / 4.0
        canvas.drawLine(
            cx + (cos(a) * r * 0.78).toFloat(),
            cy + (sin(a) * r * 0.78).toFloat(),
            cx + (cos(a) * r * 1.08).toFloat(),
            cy + (sin(a) * r * 1.08).toFloat(),
            p
        )
    }
}

private fun drawCompassIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
    canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") })
    canvas.drawCircle(cx, cy, r * 0.76f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    val northPath = Path().apply {
        moveTo(cx, cy - r * 0.6f)
        lineTo(cx - r * 0.24f, cy)
        lineTo(cx + r * 0.24f, cy)
        close()
    }
    val southPath = Path().apply {
        moveTo(cx, cy + r * 0.6f)
        lineTo(cx - r * 0.24f, cy)
        lineTo(cx + r * 0.24f, cy)
        close()
    }
    canvas.drawPath(northPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") })
    canvas.drawPath(southPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") })
}

private fun drawWindIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = r * 0.22f
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawLine(cx - r, cy - r * 0.45f, cx + r * 0.5f, cy - r * 0.45f, p)
    canvas.drawLine(cx - r * 0.8f, cy, cx + r * 0.9f, cy, p)
    canvas.drawLine(cx - r * 0.6f, cy + r * 0.45f, cx + r * 0.4f, cy + r * 0.45f, p)
}

private fun drawHumidityIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
    val drop = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#38BDF8") }
    val path = Path().apply {
        moveTo(cx, cy - r)
        cubicTo(cx + r * 0.95f, cy + r * 0.05f, cx + r * 0.8f, cy + r, cx, cy + r)
        cubicTo(cx - r * 0.8f, cy + r, cx - r * 0.95f, cy + r * 0.05f, cx, cy - r)
        close()
    }
    canvas.drawPath(path, drop)
    val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = r * 0.95f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    canvas.drawText("%", cx, cy + r * 0.5f, txt)
}

private fun drawPressureIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
    canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F59E0B") })
    canvas.drawCircle(cx, cy, r * 0.72f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    val needle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DC2626")
        strokeWidth = r * 0.2f
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawLine(cx, cy, cx + r * 0.45f, cy - r * 0.4f, needle)
}

private fun drawMagneticIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
    val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E8F0")
        style = Paint.Style.STROKE
        strokeWidth = r * 0.16f
    }
    canvas.drawArc(RectF(cx - r, cy - r * 0.8f, cx - r * 0.2f, cy + r * 0.8f), 110f, 140f, false, arc)
    canvas.drawArc(RectF(cx + r * 0.2f, cy - r * 0.8f, cx + r, cy + r * 0.8f), -70f, 140f, false, arc)
    val mag = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EF4444")
        style = Paint.Style.STROKE
        strokeWidth = r * 0.28f
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawArc(RectF(cx - r * 0.35f, cy - r * 0.45f, cx + r * 0.35f, cy + r * 0.45f), 0f, 180f, false, mag)
}

private fun drawOfflineMapPlaceholder(canvas: Canvas, rect: RectF, s: Float) {
    canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") })
    val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 148, 163, 184)
        strokeWidth = 1.5f * s
    }
    val step = rect.width() / 4f
    for (i in 1..3) canvas.drawLine(rect.left + i * step, rect.top, rect.left + i * step, rect.bottom, grid)
    val stepY = rect.height() / 4f
    for (i in 1..3) canvas.drawLine(rect.left, rect.top + i * stepY, rect.right, rect.top + i * stepY, grid)
    val cx = rect.centerX()
    val cy = rect.centerY()
    canvas.drawCircle(cx, cy, 18f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(65, 20, 184, 166) })
    canvas.drawCircle(cx, cy, 10f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    canvas.drawCircle(cx, cy, 6.5f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") })
}

/**
 * Builds a clean Before / After comparison collage bitmap with corner labels & divider.
 */
fun createComparisonCollageBitmap(
    beforeBmp: Bitmap,
    afterBmp: Bitmap,
    beforeLabel: String,
    beforeSub: String,
    afterLabel: String,
    afterSub: String,
    horizontal: Boolean
): Bitmap {
    val outW = if (horizontal) 1800 else 1200
    val outH = if (horizontal) 1200 else 1800
    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(Color.parseColor("#0B1120"))

    val divider = 8f
    val rectA: RectF
    val rectB: RectF
    if (horizontal) {
        val halfW = (outW - divider) / 2f
        rectA = RectF(0f, 0f, halfW, outH.toFloat())
        rectB = RectF(halfW + divider, 0f, outW.toFloat(), outH.toFloat())
    } else {
        val halfH = (outH - divider) / 2f
        rectA = RectF(0f, 0f, outW.toFloat(), halfH)
        rectB = RectF(0f, halfH + divider, outW.toFloat(), outH.toFloat())
    }

    drawCenterCrop(canvas, beforeBmp, rectA)
    drawCenterCrop(canvas, afterBmp, rectB)

    // Crisp divider line
    val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    if (horizontal) {
        canvas.drawRect(rectA.right, 0f, rectB.left, outH.toFloat(), divPaint)
    } else {
        canvas.drawRect(0f, rectA.bottom, outW.toFloat(), rectB.top, divPaint)
    }

    drawCollageBadge(canvas, rectA, beforeLabel, beforeSub, Color.parseColor("#0F172A"), Color.parseColor("#F59E0B"))
    drawCollageBadge(canvas, rectB, afterLabel, afterSub, Color.parseColor("#0F172A"), Color.parseColor("#14B8A6"))
    return out
}

private fun drawCenterCrop(canvas: Canvas, bmp: Bitmap, dst: RectF) {
    canvas.save()
    canvas.clipRect(dst)
    val srcRatio = bmp.width.toFloat() / bmp.height.toFloat()
    val dstRatio = dst.width() / dst.height()
    val drawRect = if (srcRatio > dstRatio) {
        val scaledW = dst.height() * srcRatio
        val dx = (scaledW - dst.width()) / 2f
        RectF(dst.left - dx, dst.top, dst.right + dx, dst.bottom)
    } else {
        val scaledH = dst.width() / srcRatio
        val dy = (scaledH - dst.height()) / 2f
        RectF(dst.left, dst.top - dy, dst.right, dst.bottom + dy)
    }
    canvas.drawBitmap(bmp, null, drawRect, Paint(Paint.FILTER_BITMAP_FLAG))
    canvas.restore()
}

private fun drawCollageBadge(
    canvas: Canvas,
    panel: RectF,
    title: String,
    subtitle: String,
    bgColor: Int,
    accentColor: Int
) {
    if (title.isBlank() && subtitle.isBlank()) return
    val pad = 22f
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        textSize = 36f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24f
    }
    val tw = if (title.isNotBlank()) titlePaint.measureText(title.trim()) else 0f
    val sw = if (subtitle.isNotBlank()) subPaint.measureText(subtitle.trim()) else 0f
    val boxW = max(tw, sw) + 38f
    val boxH = (if (title.isNotBlank()) 44f else 0f) + (if (subtitle.isNotBlank()) 34f else 0f) + 22f

    val rect = RectF(panel.left + pad, panel.top + pad, panel.left + pad + boxW, panel.top + pad + boxH)
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(210, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)) }
    canvas.drawRoundRect(rect, 14f, 14f, bg)

    var y = rect.top + 14f
    if (title.isNotBlank()) {
        y += 32f
        canvas.drawText(title.trim(), rect.left + 19f, y, titlePaint)
    }
    if (subtitle.isNotBlank()) {
        y += 32f
        canvas.drawText(subtitle.trim(), rect.left + 19f, y, subPaint)
    }
}

suspend fun saveStampedJpegWithExif(
    context: Context,
    outputBitmap: Bitmap,
    data: GeoStampData,
    filePrefix: String = "GeoTag"
): Uri? = withContext(Dispatchers.IO) {
    val ts = System.currentTimeMillis()
    val tempFile = File(context.cacheDir, "export_$ts.jpg")
    val suffix = when (data.exportMode) {
        ExportMode.STAMP_AND_EXIF -> ""
        ExportMode.EXIF_ONLY -> "_EXIF"
        ExportMode.PRIVACY_STRIP -> "_Clean"
    }
    val fileName = "${filePrefix}_${ts}${suffix}.jpg"
    try {
        FileOutputStream(tempFile).use { out ->
            outputBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }

        // Write EXIF unless Privacy Strip is chosen or writeExif is disabled
        val shouldWriteExif = data.exportMode != ExportMode.PRIVACY_STRIP &&
            (data.exportMode == ExportMode.EXIF_ONLY || data.writeExif)

        if (shouldWriteExif) {
            val exif = ExifInterface(tempFile.absolutePath)
            val lat = data.parsedLatitude()
            val lon = data.parsedLongitude()
            if (lat != null && lon != null) {
                exif.setLatLong(lat, lon)
            }
            data.parsedAltitude()?.let { alt -> exif.setAltitude(alt) }
            val exifDate = formatExifDate(data.timestampMillis)
            exif.setAttribute(ExifInterface.TAG_DATETIME, exifDate)
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exifDate)
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, exifDate)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            val description = listOf(
                data.placeTitle,
                data.address,
                data.plusCode,
                data.noteLine1,
                data.effectiveNoteLine2()
            ).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" | ")
            if (description.isNotEmpty()) {
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description)
            }
            exif.saveAttributes()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/GeoTagStudio")
                if (data.exportMode != ExportMode.PRIVACY_STRIP) {
                    put(MediaStore.Images.Media.DATE_TAKEN, data.timestampMillis)
                }
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val savedUri = resolver.insert(collection, values) ?: return@withContext null
            resolver.openOutputStream(savedUri)?.use { out ->
                tempFile.inputStream().use { input -> input.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(savedUri, values, null, null)
            savedUri
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "GeoTagStudio"
            ).apply { mkdirs() }
            val dest = File(dir, fileName)
            tempFile.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("image/jpeg"), null)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
        }
    } catch (_: Exception) {
        null
    } finally {
        tempFile.delete()
    }
}

fun sharePhotoWithMapLink(
    context: Context,
    photoUri: Uri,
    title: String,
    address: String,
    lat: Double?,
    lon: Double?,
    dateText: String,
    preferWhatsApp: Boolean = false
) {
    val caption = buildString {
        if (title.isNotBlank()) appendLine(title.trim())
        if (address.isNotBlank()) appendLine(address.trim())
        if (dateText.isNotBlank()) appendLine(dateText.trim())
        if (lat != null && lon != null) {
            append("Map: ")
            append(CoordinateFormatter.googleMapsUrl(lat, lon))
        }
    }.trim()

    val baseIntent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, photoUri)
        if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    if (preferWhatsApp) {
        val waIntent = Intent(baseIntent).apply { setPackage("com.whatsapp") }
        try {
            context.startActivity(waIntent)
            return
        } catch (_: Exception) {
            // WhatsApp not installed; fall through to standard chooser
        }
    }
    context.startActivity(Intent.createChooser(baseIntent, "Share Geo-Tagged Photo"))
}

suspend fun loadSavedGalleryPhotos(context: Context): List<SavedGalleryPhoto> =
    withContext(Dispatchers.IO) {
        val list = mutableListOf<SavedGalleryPhoto>()
        try {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE
            )
            val selection: String
            val selectionArgs: Array<String>
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
                selectionArgs = arrayOf("%GeoTagStudio%")
            } else {
                @Suppress("DEPRECATION")
                selection = "${MediaStore.Images.Media.DATA} LIKE ?"
                selectionArgs = arrayOf("%/GeoTagStudio/%")
            }

            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(collection, id)
                    list += SavedGalleryPhoto(
                        uri = contentUri,
                        displayName = cursor.getString(nameCol) ?: "Photo_$id.jpg",
                        dateModifiedMillis = cursor.getLong(dateCol) * 1000L,
                        sizeBytes = cursor.getLong(sizeCol)
                    )
                }
            }
        } catch (_: Exception) {
        }
        list
    }

suspend fun deleteSavedGalleryPhoto(context: Context, uri: Uri): Boolean =
    withContext(Dispatchers.IO) {
        try {
            context.contentResolver.delete(uri, null, null) > 0
        } catch (_: Exception) {
            false
        }
    }
