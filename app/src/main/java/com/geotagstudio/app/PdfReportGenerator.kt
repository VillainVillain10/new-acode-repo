package com.geotagstudio.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PdfPhotoItem(
    val uri: Uri,
    val title: String
)

suspend fun generatePdfReport(
    context: Context,
    items: List<PdfPhotoItem>,
    reportTitle: String,
    reportSubtitle: String
): Uri? = withContext(Dispatchers.IO) {
    if (items.isEmpty()) return@withContext null

    val pageW = 1240
    val pageH = 1754
    val margin = 64f
    val doc = PdfDocument()
    val logoBmp = runCatching {
        BitmapFactory.decodeResource(context.resources, R.drawable.ic_stamp_logo)
    }.getOrNull()

    val generatedAt = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date())
    val perPage = 2
    val totalPages = (items.size + perPage - 1) / perPage

    val headerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0F172A") }
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 40f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 24f
    }
    val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") }
    val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    val metaTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        textSize = 26f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val metaBodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        textSize = 22f
    }
    val linkPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F766E")
        textSize = 20f
    }
    val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textSize = 20f
    }

    try {
        for (p in 0 until totalPages) {
            val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, p + 1).create()
            val page = doc.startPage(pageInfo)
            val canvas: Canvas = page.canvas
            canvas.drawColor(Color.WHITE)

            // Header bar
            val headerH = 160f
            canvas.drawRect(0f, 0f, pageW.toFloat(), headerH, headerBg)
            var textStartX = margin
            if (logoBmp != null) {
                val logoRect = RectF(margin, 32f, margin + 96f, 128f)
                canvas.drawBitmap(logoBmp, null, logoRect, Paint(Paint.FILTER_BITMAP_FLAG))
                textStartX = margin + 120f
            }
            canvas.drawText(
                reportTitle.trim().ifBlank { "GeoTag Studio Photo Report" },
                textStartX,
                78f,
                titlePaint
            )
            val subLine = listOf(
                reportSubtitle.trim(),
                "Generated $generatedAt",
                "${items.size} photo(s)"
            ).filter { it.isNotEmpty() }.joinToString("  •  ")
            canvas.drawText(subLine, textStartX, 122f, subPaint)

            // Draw 2 photo cards per page
            val slotTopBase = headerH + 40f
            val slotGap = 36f
            val availableH = pageH - headerH - 130f
            val slotH = (availableH - slotGap) / 2f

            val startIdx = p * perPage
            val endIdx = minOf(startIdx + perPage, items.size)
            for (i in startIdx until endIdx) {
                val localIdx = i - startIdx
                val top = slotTopBase + localIdx * (slotH + slotGap)
                val rect = RectF(margin, top, pageW - margin, top + slotH)
                canvas.drawRoundRect(rect, 16f, 16f, cardBg)
                canvas.drawRoundRect(rect, 16f, 16f, cardBorder)

                val item = items[i]
                val exif = readPhotoExif(context, item.uri)
                val bmp = loadOrientedBitmap(context, item.uri, maxSidePx = 1400)

                val imgRect = RectF(rect.left + 20f, rect.top + 20f, rect.left + 580f, rect.bottom - 20f)
                if (bmp != null) {
                    drawFitInside(canvas, bmp, imgRect)
                    bmp.recycle()
                }

                // Right column metadata
                val infoLeft = imgRect.right + 28f
                val infoW = (rect.right - 24f - infoLeft).toInt().coerceAtLeast(180)
                var cy = rect.top + 32f

                fun drawWrapped(text: String, paint: TextPaint, gapAfter: Float) {
                    if (text.isBlank()) return
                    val layout = StaticLayout.Builder
                        .obtain(text.trim(), 0, text.trim().length, paint, infoW)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setLineSpacing(4f, 1.08f)
                        .build()
                    canvas.save()
                    canvas.translate(infoLeft, cy)
                    layout.draw(canvas)
                    canvas.restore()
                    cy += layout.height + gapAfter
                }

                drawWrapped("#${i + 1}  ${item.title}", metaTitlePaint, 14f)

                val dateStr = exif.timestampMillis?.let { formatClassicDate(it, true) } ?: "No EXIF timestamp"
                drawWrapped("Date: $dateStr", metaBodyPaint, 10f)

                if (exif.latitude != null && exif.longitude != null) {
                    val latStr = formatCoord(exif.latitude)
                    val lonStr = formatCoord(exif.longitude)
                    val altStr = exif.altitude?.let { String.format(Locale.US, " • Alt %.1fm", it) }.orEmpty()
                    drawWrapped("GPS: $latStr, $lonStr$altStr", metaBodyPaint, 8f)
                    drawWrapped("Plus Code: ${PlusCodeUtil.encode(exif.latitude, exif.longitude)}", metaBodyPaint, 8f)
                    drawWrapped("UTM: ${CoordinateFormatter.latLonToUtm(exif.latitude, exif.longitude)}", metaBodyPaint, 10f)
                    drawWrapped(CoordinateFormatter.googleMapsUrl(exif.latitude, exif.longitude), linkPaint, 12f)
                } else {
                    drawWrapped("GPS: Not embedded in EXIF", metaBodyPaint, 10f)
                }

                if (exif.description.isNotBlank()) {
                    drawWrapped("Details: ${exif.description}", metaBodyPaint, 8f)
                }
            }

            // Footer
            canvas.drawText(
                "GeoTag Studio Report  •  Page ${p + 1} of $totalPages",
                margin,
                pageH - 36f,
                footerPaint
            )

            doc.finishPage(page)
        }

        val fileName = "GeoTag_Report_${System.currentTimeMillis()}.pdf"
        val tempPdf = File(context.cacheDir, fileName)
        FileOutputStream(tempPdf).use { out -> doc.writeTo(out) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/GeoTagStudio")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val savedUri = resolver.insert(collection, values)
            if (savedUri != null) {
                resolver.openOutputStream(savedUri)?.use { out ->
                    tempPdf.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(savedUri, values, null, null)
                tempPdf.delete()
                return@withContext savedUri
            }
        }

        val shareDir = File(context.cacheDir, "reports").apply { mkdirs() }
        val finalFile = File(shareDir, fileName)
        tempPdf.copyTo(finalFile, overwrite = true)
        tempPdf.delete()
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", finalFile)
    } catch (_: Exception) {
        null
    } finally {
        doc.close()
    }
}

private fun drawFitInside(canvas: Canvas, bmp: Bitmap, box: RectF) {
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E2E8F0") }
    canvas.drawRoundRect(box, 10f, 10f, bg)
    val srcRatio = bmp.width.toFloat() / bmp.height.toFloat()
    val boxRatio = box.width() / box.height()
    val drawW: Float
    val drawH: Float
    if (srcRatio > boxRatio) {
        drawW = box.width()
        drawH = drawW / srcRatio
    } else {
        drawH = box.height()
        drawW = drawH * srcRatio
    }
    val left = box.left + (box.width() - drawW) / 2f
    val top = box.top + (box.height() - drawH) / 2f
    canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), Paint(Paint.FILTER_BITMAP_FLAG))
}

fun sharePdfUri(context: Context, pdfUri: Uri, title: String = "GeoTag Studio Report") {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, pdfUri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share PDF Report"))
}
