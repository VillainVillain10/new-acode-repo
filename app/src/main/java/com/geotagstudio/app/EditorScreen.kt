package com.geotagstudio.app

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private enum class EditorTab(val label: String) {
    STYLE("Style & Map"),
    TAGS("Tags & Text"),
    PRESETS("Presets"),
    EXPORT("Export")
}

@Composable
fun EditorScreen(
    sourceUri: Uri,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val defaultLogoBitmap = remember {
        BitmapFactory.decodeResource(context.resources, R.drawable.ic_stamp_logo)
    }

    var fullBitmap by remember(sourceUri) { mutableStateOf<Bitmap?>(null) }
    var previewBaseBitmap by remember(sourceUri) { mutableStateOf<Bitmap?>(null) }
    var renderedPreview by remember { mutableStateOf<Bitmap?>(null) }
    var miniMapBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var customLogoBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val activeLogoBitmap = customLogoBitmap ?: defaultLogoBitmap

    var data by remember(sourceUri) { mutableStateOf(PresetsStore.loadPreferredStampBase(context)) }
    var counterDailyReset by remember { mutableStateOf(PresetsStore.loadCounter(context).dailyReset) }
    var presets by remember { mutableStateOf(PresetsStore.loadPresets(context)) }
    var activeTab by remember { mutableStateOf(EditorTab.STYLE) }

    var isLoadingImage by remember(sourceUri) { mutableStateOf(true) }
    var isFetchingGeo by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isMakingPdf by remember { mutableStateOf(false) }
    var savedUri by remember { mutableStateOf<Uri?>(null) }
    var showMapPicker by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }

    val logoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = loadOrientedBitmap(context, uri, maxSidePx = 256)
                if (bmp != null) {
                    customLogoBitmap = bmp
                    Toast.makeText(context, "Custom tag icon updated", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    suspend fun populateFromCoordinates(lat: Double, lon: Double, alt: Double?) {
        isFetchingGeo = true
        val autoPlus = PlusCodeUtil.encode(lat, lon)
        data = data.copy(
            latitude = formatCoord(lat),
            longitude = formatCoord(lon),
            plusCode = autoPlus,
            altitude = alt?.let { String.format(Locale.US, "%.1f", it) } ?: data.altitude
        )
        val geo = reverseGeocode(context, lat, lon)
        val weather = fetchWeatherTelemetry(lat, lon)
        val detectedFlag = detectFlagFromAddress(
            "${geo?.title.orEmpty()} ${geo?.address.orEmpty()}"
        )
        data = data.copy(
            placeTitle = geo?.title ?: data.placeTitle,
            address = geo?.address ?: data.address,
            flagCode = detectedFlag ?: data.flagCode,
            temperature = weather?.temperature?.ifBlank { data.temperature } ?: data.temperature,
            windSpeed = weather?.windSpeed?.ifBlank { data.windSpeed } ?: data.windSpeed,
            humidity = weather?.humidity?.ifBlank { data.humidity } ?: data.humidity,
            pressure = weather?.pressure?.ifBlank { data.pressure } ?: data.pressure
        )
        isFetchingGeo = false
    }

    fun triggerLiveGps() {
        scope.launch {
            isFetchingGeo = true
            val loc = fetchCurrentLocation(context)
            val sensor = readDeviceCompassAndMagnetic(context)
            if (sensor != null) {
                data = data.copy(
                    compassText = sensor.compassText.ifBlank { data.compassText },
                    magneticField = sensor.magneticField.ifBlank { data.magneticField }
                )
            }
            if (loc != null) {
                val now = System.currentTimeMillis()
                data = data.copy(
                    timestampMillis = now,
                    dateTimeText = formatClassicDate(now, data.includeDayOfWeek)
                )
                populateFromCoordinates(
                    loc.latitude,
                    loc.longitude,
                    if (loc.hasAltitude()) loc.altitude else null
                )
            } else {
                isFetchingGeo = false
                Toast.makeText(
                    context,
                    "GPS unavailable. Fill tags manually or pick on map.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) triggerLiveGps()
    }

    LaunchedEffect(sourceUri) {
        isLoadingImage = true
        val decoded = loadOrientedBitmap(context, sourceUri, maxSidePx = 2560)
        fullBitmap = decoded
        previewBaseBitmap = decoded?.let { bmp ->
            val maxPreview = 1080f
            if (bmp.width > maxPreview) {
                val ratio = maxPreview / bmp.width
                Bitmap.createScaledBitmap(bmp, maxPreview.toInt(), (bmp.height * ratio).toInt(), true)
            } else {
                bmp
            }
        }
        val exif = readPhotoExif(context, sourceUri)
        val ts = exif.timestampMillis ?: System.currentTimeMillis()
        val initialPlus = if (exif.latitude != null && exif.longitude != null) {
            PlusCodeUtil.encode(exif.latitude, exif.longitude)
        } else {
            ""
        }
        data = data.copy(
            timestampMillis = ts,
            dateTimeText = formatClassicDate(ts, data.includeDayOfWeek),
            latitude = exif.latitude?.let { formatCoord(it) } ?: "",
            longitude = exif.longitude?.let { formatCoord(it) } ?: "",
            plusCode = initialPlus,
            altitude = exif.altitude?.let { String.format(Locale.US, "%.1f", it) } ?: ""
        )
        isLoadingImage = false

        val sensor = readDeviceCompassAndMagnetic(context)
        if (sensor != null) {
            data = data.copy(
                compassText = sensor.compassText,
                magneticField = sensor.magneticField
            )
        }

        if (exif.latitude != null && exif.longitude != null) {
            populateFromCoordinates(exif.latitude, exif.longitude, exif.altitude)
        } else if (hasLocationPermission(context)) {
            triggerLiveGps()
        }
    }

    val parsedLat = data.parsedLatitude()
    val parsedLon = data.parsedLongitude()
    LaunchedEffect(parsedLat, parsedLon, data.showMiniMap, data.mapTileType, data.mapZoom) {
        if (!data.showMiniMap || parsedLat == null || parsedLon == null) {
            miniMapBitmap = null
            return@LaunchedEffect
        }
        delay(300)
        miniMapBitmap = fetchMiniMapBitmap(
            context = context,
            latitude = parsedLat,
            longitude = parsedLon,
            tileType = data.mapTileType,
            zoom = data.mapZoom
        )
    }

    LaunchedEffect(previewBaseBitmap, data, miniMapBitmap, activeLogoBitmap) {
        val base = previewBaseBitmap ?: return@LaunchedEffect
        delay(90)
        val updated = withContext(Dispatchers.Default) {
            renderStampedBitmap(base, data, miniMapBitmap, activeLogoBitmap)
        }
        renderedPreview = updated
    }

    fun openDateTimePicker() {
        val cal = Calendar.getInstance().apply { timeInMillis = data.timestampMillis }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                cal.set(year, month, day)
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        cal.set(Calendar.HOUR_OF_DAY, hour)
                        cal.set(Calendar.MINUTE, minute)
                        cal.set(Calendar.SECOND, 0)
                        val newMillis = cal.timeInMillis
                        data = data.copy(
                            timestampMillis = newMillis,
                            dateTimeText = formatClassicDate(newMillis, data.includeDayOfWeek)
                        )
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    false
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    if (showMapPicker) {
        MapPickerDialog(
            initialLatitude = parsedLat ?: 13.0827,
            initialLongitude = parsedLon ?: 80.2707,
            onLocationPicked = { lat, lon, zoom ->
                showMapPicker = false
                data = data.copy(mapZoom = zoom)
                scope.launch { populateFromCoordinates(lat, lon, null) }
            },
            onDismiss = { showMapPicker = false }
        )
    }

    if (showSavePresetDialog) {
        AlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = { Text("Save Location Preset") },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text("Preset Name (e.g. Office Gate, Site A)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val preset = data.toPreset(newPresetName)
                        presets = PresetsStore.addPreset(context, preset)
                        newPresetName = ""
                        showSavePresetDialog = false
                        Toast.makeText(context, "Preset '${preset.name}' saved!", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("Save Preset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Bar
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
                text = "GeoTag Studio Editor",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            if (isFetchingGeo) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = 12.dp).size(20.dp),
                    strokeWidth = 2.dp,
                    color = Color(0xFF14B8A6)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Live Stamped Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(
                        previewBaseBitmap?.let { it.width.toFloat() / it.height.toFloat() }
                            ?.coerceIn(0.65f, 1.75f) ?: 0.75f
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isLoadingImage || (previewBaseBitmap != null && renderedPreview == null) ->
                        CircularProgressIndicator(color = Color(0xFF14B8A6))
                    renderedPreview != null -> Image(
                        bitmap = renderedPreview!!.asImageBitmap(),
                        contentDescription = "Stamped Preview",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                    else -> Text("Unable to decode image", color = Color.White)
                }

                if (data.exportMode != ExportMode.STAMP_AND_EXIF) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xCC0F172A)
                    ) {
                        Text(
                            text = if (data.exportMode == ExportMode.EXIF_ONLY) {
                                "EXIF-Only Mode (No Visible Stamp)"
                            } else {
                                "Privacy Strip Mode (Clean Photo, Zero EXIF)"
                            },
                            color = Color(0xFFFDE68A),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Quick Auto-Fill Tools
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (hasLocationPermission(context)) {
                            triggerLiveGps()
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    }
                ) {
                    Icon(Icons.Rounded.MyLocation, null, Modifier.size(17.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Live GPS")
                }

                OutlinedButton(onClick = { showMapPicker = true }) {
                    Icon(Icons.Rounded.Map, null, Modifier.size(17.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Pick Map")
                }

                OutlinedButton(
                    enabled = parsedLat != null && parsedLon != null,
                    onClick = {
                        scope.launch {
                            isFetchingGeo = true
                            val w = fetchWeatherTelemetry(parsedLat!!, parsedLon!!)
                            isFetchingGeo = false
                            if (w != null) {
                                data = data.copy(
                                    temperature = w.temperature.ifBlank { data.temperature },
                                    windSpeed = w.windSpeed.ifBlank { data.windSpeed },
                                    humidity = w.humidity.ifBlank { data.humidity },
                                    pressure = w.pressure.ifBlank { data.pressure }
                                )
                            }
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Cloud, null, Modifier.size(17.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Weather")
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val sensor = readDeviceCompassAndMagnetic(context)
                            if (sensor != null) {
                                data = data.copy(
                                    compassText = sensor.compassText.ifBlank { data.compassText },
                                    magneticField = sensor.magneticField.ifBlank { data.magneticField }
                                )
                            } else {
                                Toast.makeText(context, "Compass/magnetometer not found", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Icon(Icons.Rounded.Explore, null, Modifier.size(17.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Sensors")
                }

                OutlinedButton(onClick = { openDateTimePicker() }) {
                    Icon(Icons.Rounded.Schedule, null, Modifier.size(17.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Date/Time")
                }
            }

            // 4-Tab Section Switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EditorTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label, fontWeight = if (activeTab == tab) FontWeight.Bold else FontWeight.Normal) }
                    )
                }
            }

            when (activeTab) {
                EditorTab.STYLE -> {
                    Text("Stamp Template", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StampStyle.entries.forEach { style ->
                            FilterChip(
                                selected = data.stampStyle == style,
                                onClick = {
                                    data = when (style) {
                                        StampStyle.CLASSIC_CLEAN -> data.copy(
                                            stampStyle = style,
                                            showCountryFlag = true,
                                            showPlusCode = false,
                                            includeDayOfWeek = true,
                                            dateTimeText = formatClassicDate(data.timestampMillis, true)
                                        )
                                        StampStyle.CLASSIC_GPS -> data.copy(
                                            stampStyle = style,
                                            showPlusCode = true,
                                            includeDayOfWeek = false,
                                            dateTimeText = formatClassicDate(data.timestampMillis, false)
                                        )
                                        else -> data.copy(stampStyle = style)
                                    }
                                },
                                label = { Text(style.label) }
                            )
                        }
                    }

                    Text("Mini-Map Layer (Hybrid = Satellite + Roads/Labels)", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MapTileType.entries.forEach { mapType ->
                            FilterChip(
                                selected = data.mapTileType == mapType,
                                onClick = { data = data.copy(mapTileType = mapType) },
                                label = { Text(mapType.label) }
                            )
                        }
                    }

                    Text("Stamp Position & Coordinate Format", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StampPosition.entries.forEach { pos ->
                            FilterChip(
                                selected = data.stampPosition == pos,
                                onClick = { data = data.copy(stampPosition = pos) },
                                label = { Text("${pos.label} Card") }
                            )
                        }
                        CoordinateFormat.entries.forEach { fmt ->
                            FilterChip(
                                selected = data.coordinateFormat == fmt,
                                onClick = { data = data.copy(coordinateFormat = fmt) },
                                label = { Text(fmt.label) }
                            )
                        }
                    }

                    Text("Country Flag Icon", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FlagCode.entries.forEach { flag ->
                            FilterChip(
                                selected = data.flagCode == flag && (flag == FlagCode.NONE || data.showCountryFlag),
                                onClick = {
                                    data = data.copy(
                                        flagCode = flag,
                                        showCountryFlag = flag != FlagCode.NONE
                                    )
                                },
                                label = { Text(flag.label) }
                            )
                        }
                    }

                    // Sliders Card (Text Size, Map Zoom, Card Opacity)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E293B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Text Size: ${(data.textScale * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFCBD5E1)
                            )
                            Slider(
                                value = data.textScale,
                                onValueChange = { data = data.copy(textScale = it) },
                                valueRange = 0.75f..1.35f
                            )

                            Text(
                                "Mini-Map Zoom: ${data.mapZoom}x",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFCBD5E1)
                            )
                            Slider(
                                value = data.mapZoom.toFloat(),
                                onValueChange = { data = data.copy(mapZoom = it.roundToInt().coerceIn(13, 18)) },
                                valueRange = 13f..18f,
                                steps = 4
                            )

                            Text(
                                "Card Opacity: ${(data.cardOpacity * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFCBD5E1)
                            )
                            Slider(
                                value = data.cardOpacity,
                                onValueChange = { data = data.copy(cardOpacity = it) },
                                valueRange = 0.35f..0.95f
                            )
                        }
                    }
                }

                EditorTab.TAGS -> {
                    Text("Show / Hide Tag Elements", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(selected = data.showTopBadge, onClick = { data = data.copy(showTopBadge = !data.showTopBadge) }, label = { Text("Top Badge") })
                        FilterChip(selected = data.showStampLogo, onClick = { data = data.copy(showStampLogo = !data.showStampLogo) }, label = { Text("Stamp Icon") })
                        FilterChip(selected = data.showMiniMap, onClick = { data = data.copy(showMiniMap = !data.showMiniMap) }, label = { Text("Mini-Map") })
                        FilterChip(selected = data.showAddress, onClick = { data = data.copy(showAddress = !data.showAddress) }, label = { Text("Address") })
                        FilterChip(selected = data.showLatLong, onClick = { data = data.copy(showLatLong = !data.showLatLong) }, label = { Text("Coords") })
                        FilterChip(selected = data.showPlusCode, onClick = { data = data.copy(showPlusCode = !data.showPlusCode) }, label = { Text("Plus Code") })
                        FilterChip(selected = data.showDateTime, onClick = { data = data.copy(showDateTime = !data.showDateTime) }, label = { Text("Date/Time") })
                        FilterChip(
                            selected = data.includeDayOfWeek,
                            onClick = {
                                val nextDay = !data.includeDayOfWeek
                                data = data.copy(
                                    includeDayOfWeek = nextDay,
                                    dateTimeText = formatClassicDate(data.timestampMillis, nextDay)
                                )
                            },
                            label = { Text("Day Name") }
                        )
                        FilterChip(selected = data.showNote, onClick = { data = data.copy(showNote = !data.showNote) }, label = { Text("Notes") })
                        FilterChip(selected = data.showTelemetry, onClick = { data = data.copy(showTelemetry = !data.showTelemetry) }, label = { Text("Weather") })
                        FilterChip(selected = data.showCompassMagnetic, onClick = { data = data.copy(showCompassMagnetic = !data.showCompassMagnetic) }, label = { Text("Compass/µT") })
                    }

                    // Badge & Icon Card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E293B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (activeLogoBitmap != null) {
                                    Image(
                                        bitmap = activeLogoBitmap.asImageBitmap(),
                                        contentDescription = "Active Tag Icon",
                                        modifier = Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)),
                                        contentScale = ContentScale.Crop
                                    )
                                }
                                OutlinedTextField(
                                    value = data.badgeTitle,
                                    onValueChange = { data = data.copy(badgeTitle = it) },
                                    label = { Text("Badge Header Tag") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf("GPS Map Camera", "GeoTag Studio").forEach { preset ->
                                    FilterChip(
                                        selected = data.badgeTitle == preset,
                                        onClick = { data = data.copy(badgeTitle = preset) },
                                        label = { Text(preset) }
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        logoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                    }
                                ) {
                                    Icon(Icons.Rounded.Image, null, Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Change Icon")
                                }
                                if (customLogoBitmap != null) {
                                    TextButton(onClick = { customLogoBitmap = null }) {
                                        Icon(Icons.Rounded.RestartAlt, null, Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text("Reset")
                                    }
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = data.placeTitle,
                        onValueChange = { data = data.copy(placeTitle = it) },
                        label = { Text("City / Place Title") },
                        placeholder = { Text("Chennai, Tamil Nadu, India") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = data.address,
                        onValueChange = { data = data.copy(address = it) },
                        label = { Text("Full Address") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = data.latitude,
                            onValueChange = { newLat ->
                                val next = data.copy(latitude = newLat)
                                val pLat = next.parsedLatitude()
                                val pLon = next.parsedLongitude()
                                data = if (pLat != null && pLon != null) {
                                    next.copy(plusCode = PlusCodeUtil.encode(pLat, pLon))
                                } else next
                            },
                            label = { Text("Latitude") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = data.longitude,
                            onValueChange = { newLon ->
                                val next = data.copy(longitude = newLon)
                                val pLat = next.parsedLatitude()
                                val pLon = next.parsedLongitude()
                                data = if (pLat != null && pLon != null) {
                                    next.copy(plusCode = PlusCodeUtil.encode(pLat, pLon))
                                } else next
                            },
                            label = { Text("Longitude") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = data.plusCode,
                            onValueChange = { data = data.copy(plusCode = it) },
                            label = { Text("Plus Code") },
                            singleLine = true,
                            modifier = Modifier.weight(0.6f)
                        )
                        OutlinedTextField(
                            value = data.altitude,
                            onValueChange = { data = data.copy(altitude = it) },
                            label = { Text("Altitude (m)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(0.4f)
                        )
                    }

                    OutlinedTextField(
                        value = data.dateTimeText,
                        onValueChange = { data = data.copy(dateTimeText = it) },
                        label = { Text("Date & Time Stamp") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = data.noteLine1,
                            onValueChange = { data = data.copy(noteLine1 = it) },
                            label = { Text("Note Line 1") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = data.noteLine2,
                            onValueChange = { data = data.copy(noteLine2 = it) },
                            label = { Text("Note Line 2 / ID") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text("Weather & Sensor Tags (Classic Pro)", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = data.temperature, onValueChange = { data = data.copy(temperature = it) }, label = { Text("Temp") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = data.windSpeed, onValueChange = { data = data.copy(windSpeed = it) }, label = { Text("Wind") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = data.humidity, onValueChange = { data = data.copy(humidity = it) }, label = { Text("Humidity") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = data.pressure, onValueChange = { data = data.copy(pressure = it) }, label = { Text("Pressure") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(value = data.compassText, onValueChange = { data = data.copy(compassText = it) }, label = { Text("Compass") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = data.magneticField, onValueChange = { data = data.copy(magneticField = it) }, label = { Text("Magnetic") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }

                EditorTab.PRESETS -> {
                    // Saved Location Profiles
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E293B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Saved Location Profiles", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Button(onClick = {
                                    newPresetName = data.placeTitle.take(28)
                                    showSavePresetDialog = true
                                }) {
                                    Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Save Current")
                                }
                            }

                            if (presets.isEmpty()) {
                                Text(
                                    "Save your frequently used places (address, coordinates, flag, note) to apply them in 1 tap here, inside Camera, and in Batch mode.",
                                    color = Color(0xFF94A3B8),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                presets.forEach { preset ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF0F172A),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Rounded.Bookmark, null, tint = Color(0xFF5EEAD4), modifier = Modifier.size(18.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(preset.name, color = Color.White, fontWeight = FontWeight.Medium)
                                                Text(
                                                    preset.address.ifBlank { "${preset.latitude}, ${preset.longitude}" },
                                                    color = Color(0xFF94A3B8),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1
                                                )
                                            }
                                            OutlinedButton(onClick = {
                                                data = data.applyPreset(preset)
                                                Toast.makeText(context, "Applied '${preset.name}'", Toast.LENGTH_SHORT).show()
                                            }) {
                                                Text("Apply")
                                            }
                                            IconButton(onClick = {
                                                presets = PresetsStore.deletePreset(context, preset.id)
                                            }) {
                                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFFF87171))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Auto-Increment Counter Card
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E293B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Auto-Increment Counter Tag", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Appends sequential number (e.g. ${data.counterPrefix}${String.format(Locale.US, "%02d", data.counterNumber)}) on save",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF94A3B8)
                                    )
                                }
                                Switch(
                                    checked = data.counterEnabled,
                                    onCheckedChange = { enabled ->
                                        data = data.copy(counterEnabled = enabled)
                                        PresetsStore.saveCounter(
                                            context,
                                            CounterConfig(enabled, data.counterPrefix, data.counterNumber, counterDailyReset)
                                        )
                                    }
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = data.counterPrefix,
                                    onValueChange = { pfx ->
                                        data = data.copy(counterPrefix = pfx)
                                        PresetsStore.saveCounter(
                                            context,
                                            CounterConfig(data.counterEnabled, pfx, data.counterNumber, counterDailyReset)
                                        )
                                    },
                                    label = { Text("Prefix") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.3f)
                                )
                                OutlinedTextField(
                                    value = data.counterNumber.toString(),
                                    onValueChange = { raw ->
                                        val parsed = raw.filter { it.isDigit() }.toIntOrNull()?.coerceAtLeast(1) ?: 1
                                        data = data.copy(counterNumber = parsed)
                                        PresetsStore.saveCounter(
                                            context,
                                            CounterConfig(data.counterEnabled, data.counterPrefix, parsed, counterDailyReset)
                                        )
                                    },
                                    label = { Text("Next #") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(0.7f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Switch(
                                        checked = counterDailyReset,
                                        onCheckedChange = { daily ->
                                            counterDailyReset = daily
                                            PresetsStore.saveCounter(
                                                context,
                                                CounterConfig(data.counterEnabled, data.counterPrefix, data.counterNumber, daily)
                                            )
                                        }
                                    )
                                    Text("Auto-reset daily", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(onClick = {
                                    data = data.copy(counterNumber = 1)
                                    PresetsStore.saveCounter(
                                        context,
                                        CounterConfig(data.counterEnabled, data.counterPrefix, 1, counterDailyReset)
                                    )
                                }) {
                                    Icon(Icons.Rounded.RestartAlt, null, Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("Reset #01")
                                }
                            }
                        }
                    }
                }

                EditorTab.EXPORT -> {
                    Text("Export & Privacy Mode", style = MaterialTheme.typography.labelLarge, color = Color(0xFF94A3B8))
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

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF1E293B),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val modeDesc = when (data.exportMode) {
                                ExportMode.STAMP_AND_EXIF -> "Draws the visible GPS stamp card on the photo AND embeds coordinates/date in JPEG EXIF."
                                ExportMode.EXIF_ONLY -> "Keeps the photo completely clean (no visible overlay) while injecting your chosen GPS, altitude, and date into EXIF so Google Photos pins it accurately."
                                ExportMode.PRIVACY_STRIP -> "Exports a clean photo with NO visible stamp and strips all hidden GPS, device, and timestamp EXIF metadata for safe public sharing."
                            }
                            Text(modeDesc, color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)

                            if (data.exportMode == ExportMode.STAMP_AND_EXIF) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Embed Hidden EXIF Metadata", color = Color.White, fontWeight = FontWeight.Medium)
                                        Text("Writes GPS, altitude & timestamp into saved JPEG", style = MaterialTheme.typography.bodySmall, color = Color(0xFF94A3B8))
                                    }
                                    Switch(checked = data.writeExif, onCheckedChange = { data = data.copy(writeExif = it) })
                                }
                            }
                        }
                    }
                }
            }

            // Post-Save Actions Card (WhatsApp + Map Link, General Share, 1-Tap PDF)
            if (savedUri != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF064E3B),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF6EE7B7))
                            Text(
                                "Saved to Pictures/GeoTagStudio",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(onClick = {
                                sharePhotoWithMapLink(
                                    context = context,
                                    photoUri = savedUri!!,
                                    title = data.placeTitle,
                                    address = data.address,
                                    lat = parsedLat,
                                    lon = parsedLon,
                                    dateText = data.dateTimeText,
                                    preferWhatsApp = true
                                )
                            }) {
                                Icon(Icons.Rounded.Send, null, Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("WhatsApp + Map")
                            }
                            OutlinedButton(onClick = {
                                sharePhotoWithMapLink(
                                    context = context,
                                    photoUri = savedUri!!,
                                    title = data.placeTitle,
                                    address = data.address,
                                    lat = parsedLat,
                                    lon = parsedLon,
                                    dateText = data.dateTimeText,
                                    preferWhatsApp = false
                                )
                            }) {
                                Icon(Icons.Rounded.Share, null, Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text("Share")
                            }
                            OutlinedButton(
                                enabled = !isMakingPdf,
                                onClick = {
                                    scope.launch {
                                        isMakingPdf = true
                                        val pdf = generatePdfReport(
                                            context = context,
                                            items = listOf(PdfPhotoItem(savedUri!!, data.placeTitle.ifBlank { "GeoTag Photo" })),
                                            reportTitle = data.placeTitle.ifBlank { "GeoTag Photo Report" },
                                            reportSubtitle = data.noteLine1
                                        )
                                        isMakingPdf = false
                                        if (pdf != null) sharePdfUri(context, pdf, "GeoTag Report")
                                    }
                                }
                            ) {
                                Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(16.dp))
                                Spacer(Modifier.size(6.dp))
                                Text(if (isMakingPdf) "PDF..." else "PDF")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }

        // Sticky Save Bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0F172A))
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Button(
                enabled = !isSaving && fullBitmap != null,
                onClick = {
                    val bmp = fullBitmap ?: return@Button
                    scope.launch {
                        isSaving = true
                        PresetsStore.savePreferredDefaults(context, data)
                        val mapForExport = if (data.exportMode == ExportMode.STAMP_AND_EXIF &&
                            data.showMiniMap && parsedLat != null && parsedLon != null
                        ) {
                            miniMapBitmap ?: fetchMiniMapBitmap(
                                context,
                                parsedLat,
                                parsedLon,
                                data.mapTileType,
                                data.mapZoom
                            )
                        } else {
                            null
                        }
                        val outBmp = withContext(Dispatchers.Default) {
                            renderStampedBitmap(bmp, data, mapForExport, activeLogoBitmap)
                        }
                        val result = saveStampedJpegWithExif(context, outBmp, data)
                        outBmp.recycle()
                        isSaving = false
                        savedUri = result
                        if (result != null) {
                            val nextCfg = PresetsStore.incrementCounterIfEnabled(context)
                            data = data.copy(counterNumber = nextCfg.nextNumber)
                        }
                        val msg = when {
                            result == null -> "Save failed"
                            data.exportMode == ExportMode.EXIF_ONLY -> "Saved clean photo with EXIF!"
                            data.exportMode == ExportMode.PRIVACY_STRIP -> "Saved privacy-stripped photo!"
                            else -> "Photo saved with stamp & EXIF!"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.size(8.dp))
                    Text("Exporting...")
                } else {
                    Icon(Icons.Rounded.Save, null, Modifier.size(20.dp))
                    Spacer(Modifier.size(8.dp))
                    val btnLabel = when (data.exportMode) {
                        ExportMode.STAMP_AND_EXIF -> "Save Stamped Photo"
                        ExportMode.EXIF_ONLY -> "Save EXIF-Only Photo"
                        ExportMode.PRIVACY_STRIP -> "Save Stripped Clean Photo"
                    }
                    Text(btnLabel)
                }
            }
        }
    }
}
