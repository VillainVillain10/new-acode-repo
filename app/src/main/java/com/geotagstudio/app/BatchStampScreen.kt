package com.geotagstudio.app

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private enum class BatchLocationMode(val label: String) {
    USE_MANUAL_OR_PRESET("Apply One Location"),
    USE_EACH_EXIF("Use Each Photo's EXIF")
}

@Composable
fun BatchStampScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logoBitmap = remember { BitmapFactory.decodeResource(context.resources, R.drawable.ic_stamp_logo) }
    val presets = remember { PresetsStore.loadPresets(context) }

    var selectedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var batchMode by remember { mutableStateOf(BatchLocationMode.USE_MANUAL_OR_PRESET) }
    var keepOriginalDate by remember { mutableStateOf(true) }
    var data by remember { mutableStateOf(PresetsStore.loadPreferredStampBase(context)) }
    var showMapPicker by remember { mutableStateOf(false) }

    var isRunning by remember { mutableStateOf(false) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var savedResults by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var isBuildingPdf by remember { mutableStateOf(false) }

    val multiPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 30)
    ) { uris ->
        if (uris.isNotEmpty()) {
            selectedUris = uris
            savedResults = emptyList()
        }
    }

    if (showMapPicker) {
        MapPickerDialog(
            initialLatitude = data.parsedLatitude() ?: 13.0827,
            initialLongitude = data.parsedLongitude() ?: 80.2707,
            onLocationPicked = { lat, lon, zoom ->
                showMapPicker = false
                scope.launch {
                    val geo = reverseGeocode(context, lat, lon)
                    val flag = detectFlagFromAddress("${geo?.title.orEmpty()} ${geo?.address.orEmpty()}")
                    data = data.copy(
                        latitude = formatCoord(lat),
                        longitude = formatCoord(lon),
                        plusCode = PlusCodeUtil.encode(lat, lon),
                        placeTitle = geo?.title ?: data.placeTitle,
                        address = geo?.address ?: data.address,
                        flagCode = flag ?: data.flagCode,
                        mapZoom = zoom
                    )
                }
            },
            onDismiss = { showMapPicker = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(
                text = "Batch Photo Stamping",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF1E293B),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (selectedUris.isEmpty()) "No photos selected yet" else "${selectedUris.size} photo(s) ready for batch processing",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Button(
                        enabled = !isRunning,
                        onClick = {
                            multiPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Collections, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(if (selectedUris.isEmpty()) "Select Photos (Up to 30)" else "Change Selected Photos")
                    }
                }
            }

            Text("Location Source", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BatchLocationMode.entries.forEach { m ->
                    FilterChip(
                        selected = batchMode == m,
                        onClick = { batchMode = m },
                        label = { Text(m.label) }
                    )
                }
            }

            Text("Export Mode", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ExportMode.entries.forEach { mode ->
                    FilterChip(
                        selected = data.exportMode == mode,
                        onClick = { data = data.copy(exportMode = mode) },
                        label = { Text(mode.label) }
                    )
                }
            }

            if (batchMode == BatchLocationMode.USE_MANUAL_OR_PRESET) {
                if (presets.isNotEmpty()) {
                    Text("1-Tap Saved Presets", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        presets.forEach { preset ->
                            FilterChip(
                                selected = data.placeTitle == preset.placeTitle && data.latitude == preset.latitude,
                                onClick = { data = data.applyPreset(preset) },
                                label = { Text(preset.name) }
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = { showMapPicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Map, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Pick Batch Location on Map")
                }

                OutlinedTextField(
                    value = data.placeTitle,
                    onValueChange = { data = data.copy(placeTitle = it) },
                    label = { Text("Place Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = data.address,
                    onValueChange = { data = data.copy(address = it) },
                    label = { Text("Full Address") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = data.noteLine1,
                    onValueChange = { data = data.copy(noteLine1 = it) },
                    label = { Text("Batch Note") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF1E293B),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Keep Each Photo's Original Date", color = Color.White, fontWeight = FontWeight.Medium)
                            Text("Reads EXIF capture time per image", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
                        }
                        Switch(checked = keepOriginalDate, onCheckedChange = { keepOriginalDate = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-Increment Counter (#01, #02...)", color = Color.White, fontWeight = FontWeight.Medium)
                            Text("Numbers each stamped photo sequentially", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
                        }
                        Switch(
                            checked = data.counterEnabled,
                            onCheckedChange = {
                                data = data.copy(counterEnabled = it)
                                val cfg = PresetsStore.loadCounter(context).copy(enabled = it)
                                PresetsStore.saveCounter(context, cfg)
                            }
                        )
                    }
                    if (data.counterEnabled) {
                        OutlinedTextField(
                            value = data.counterPrefix,
                            onValueChange = {
                                data = data.copy(counterPrefix = it)
                                val cfg = PresetsStore.loadCounter(context).copy(prefix = it)
                                PresetsStore.saveCounter(context, cfg)
                            },
                            label = { Text("Counter Prefix") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (isRunning && progressTotal > 0) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Processing $progressDone / $progressTotal...",
                        color = Color(0xFF5EEAD4),
                        fontWeight = FontWeight.SemiBold
                    )
                    LinearProgressIndicator(
                        progress = { progressDone.toFloat() / progressTotal.toFloat() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (savedResults.isNotEmpty() && !isRunning) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF064E3B),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF6EE7B7))
                            Text(
                                "Batch complete: ${savedResults.size} photo(s) saved!",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Button(
                            enabled = !isBuildingPdf,
                            onClick = {
                                scope.launch {
                                    isBuildingPdf = true
                                    val pdfItems = savedResults.mapIndexed { idx, uri ->
                                        PdfPhotoItem(uri, "Batch Photo #${idx + 1}")
                                    }
                                    val pdfUri = generatePdfReport(
                                        context = context,
                                        items = pdfItems,
                                        reportTitle = data.placeTitle.ifBlank { "GeoTag Batch Report" },
                                        reportSubtitle = data.noteLine1
                                    )
                                    isBuildingPdf = false
                                    if (pdfUri != null) {
                                        sharePdfUri(context, pdfUri, "GeoTag Batch Report")
                                    } else {
                                        Toast.makeText(context, "Could not generate PDF", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isBuildingPdf) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                                Spacer(Modifier.size(8.dp))
                                Text("Creating PDF Report...")
                            } else {
                                Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("Generate & Share PDF Report")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0F172A))
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Button(
                enabled = selectedUris.isNotEmpty() && !isRunning,
                onClick = {
                    scope.launch {
                        isRunning = true
                        progressDone = 0
                        progressTotal = selectedUris.size
                        val outUris = mutableListOf<Uri>()
                        var nextCount = PresetsStore.loadCounter(context).nextNumber

                        // Pre-fetch shared mini-map if in manual mode
                        val sharedLat = data.parsedLatitude()
                        val sharedLon = data.parsedLongitude()
                        val sharedMap = if (batchMode == BatchLocationMode.USE_MANUAL_OR_PRESET &&
                            data.exportMode == ExportMode.STAMP_AND_EXIF &&
                            data.showMiniMap &&
                            sharedLat != null && sharedLon != null
                        ) {
                            fetchMiniMapBitmap(context, sharedLat, sharedLon, data.mapTileType, data.mapZoom)
                        } else null

                        for (uri in selectedUris) {
                            val bmp = loadOrientedBitmap(context, uri, maxSidePx = 2200)
                            if (bmp != null) {
                                val exif = readPhotoExif(context, uri)
                                val ts = if (keepOriginalDate && exif.timestampMillis != null) {
                                    exif.timestampMillis
                                } else {
                                    System.currentTimeMillis()
                                }
                                var itemData = data.copy(
                                    timestampMillis = ts,
                                    dateTimeText = formatClassicDate(ts, data.includeDayOfWeek),
                                    counterNumber = nextCount
                                )
                                var itemMap = sharedMap

                                if (batchMode == BatchLocationMode.USE_EACH_EXIF &&
                                    exif.latitude != null && exif.longitude != null
                                ) {
                                    val geo = reverseGeocode(context, exif.latitude, exif.longitude)
                                    val flag = detectFlagFromAddress("${geo?.title.orEmpty()} ${geo?.address.orEmpty()}")
                                    itemData = itemData.copy(
                                        latitude = formatCoord(exif.latitude),
                                        longitude = formatCoord(exif.longitude),
                                        plusCode = PlusCodeUtil.encode(exif.latitude, exif.longitude),
                                        altitude = exif.altitude?.let { String.format(Locale.US, "%.1f", it) } ?: "",
                                        placeTitle = geo?.title ?: itemData.placeTitle,
                                        address = geo?.address ?: itemData.address,
                                        flagCode = flag ?: itemData.flagCode
                                    )
                                    if (itemData.exportMode == ExportMode.STAMP_AND_EXIF && itemData.showMiniMap) {
                                        itemMap = fetchMiniMapBitmap(context, exif.latitude, exif.longitude, itemData.mapTileType, itemData.mapZoom)
                                    }
                                }

                                val outputBmp = withContext(Dispatchers.Default) {
                                    renderStampedBitmap(bmp, itemData, itemMap, logoBitmap)
                                }
                                bmp.recycle()
                                val saved = saveStampedJpegWithExif(context, outputBmp, itemData, filePrefix = "GeoBatch")
                                outputBmp.recycle()
                                if (itemMap != null && itemMap !== sharedMap) itemMap.recycle()

                                if (saved != null) {
                                    outUris += saved
                                    if (itemData.counterEnabled) {
                                        nextCount++
                                    }
                                }
                            }
                            progressDone++
                        }

                        sharedMap?.recycle()
                        if (data.counterEnabled) {
                            val cfg = PresetsStore.loadCounter(context).copy(nextNumber = nextCount)
                            PresetsStore.saveCounter(context, cfg)
                            data = data.copy(counterNumber = nextCount)
                        }
                        savedResults = outUris
                        isRunning = false
                        Toast.makeText(context, "Saved ${outUris.size} batch photos!", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Icon(Icons.Rounded.Save, null, Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(if (isRunning) "Stamping Batch..." else "Run Batch Stamp (${selectedUris.size})")
            }
        }
    }
}
