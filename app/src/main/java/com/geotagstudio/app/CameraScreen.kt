package com.geotagstudio.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Composable
fun CameraScreen(
    onPhotoCaptured: (Uri) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasLocPermission by remember { mutableStateOf(hasLocationPermission(context)) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { res ->
        hasCameraPermission = res[Manifest.permission.CAMERA] == true || hasCameraPermission
        hasLocPermission = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            res[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasLocPermission
    }

    LaunchedEffect(Unit) {
        val needed = buildList {
            if (!hasCameraPermission) add(Manifest.permission.CAMERA)
            if (!hasLocPermission) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        }
        if (needed.isNotEmpty()) permLauncher.launch(needed.toTypedArray())
    }

    if (!hasCameraPermission) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B1120))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Camera permission is needed to take photos.", color = Color.White)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { permLauncher.launch(arrayOf(Manifest.permission.CAMERA)) }) {
                        Text("Grant Permission")
                    }
                    Button(onClick = onBack) {
                        Text("Go Back")
                    }
                }
            }
        }
        return
    }

    var lensFacing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var flashMode by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var isCapturing by remember { mutableStateOf(false) }
    var directSave by remember { mutableStateOf(PresetsStore.isCameraDirectSave(context)) }
    var showOverlay by remember { mutableStateOf(true) }
    var showPresetsBar by remember { mutableStateOf(false) }
    var savedCount by remember { mutableIntStateOf(0) }
    var liveStamp by remember { mutableStateOf(PresetsStore.loadPreferredStampBase(context)) }
    var liveMiniMap by remember { mutableStateOf<Bitmap?>(null) }
    val presets = remember { PresetsStore.loadPresets(context) }
    val logoBitmap = remember {
        BitmapFactory.decodeResource(context.resources, R.drawable.ic_stamp_logo)
    }

    // Keep live clock ticking every 15s inside viewfinder
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            liveStamp = liveStamp.copy(
                timestampMillis = now,
                dateTimeText = formatClassicDate(now, liveStamp.includeDayOfWeek)
            )
            delay(15_000L)
        }
    }

    // Fetch live GPS + address + weather + compass + mini-map
    suspend fun refreshLiveGeo() {
        val loc = fetchCurrentLocation(context)
        val sensor = readDeviceCompassAndMagnetic(context)
        if (sensor != null) {
            liveStamp = liveStamp.copy(
                compassText = sensor.compassText.ifBlank { liveStamp.compassText },
                magneticField = sensor.magneticField.ifBlank { liveStamp.magneticField }
            )
        }
        if (loc != null) {
            val lat = loc.latitude
            val lon = loc.longitude
            val plus = PlusCodeUtil.encode(lat, lon)
            liveStamp = liveStamp.copy(
                latitude = formatCoord(lat),
                longitude = formatCoord(lon),
                plusCode = plus,
                altitude = if (loc.hasAltitude()) String.format(Locale.US, "%.1f", loc.altitude) else liveStamp.altitude
            )
            val geo = reverseGeocode(context, lat, lon)
            val weather = fetchWeatherTelemetry(lat, lon)
            val flag = detectFlagFromAddress("${geo?.title.orEmpty()} ${geo?.address.orEmpty()}")
            liveStamp = liveStamp.copy(
                placeTitle = geo?.title ?: liveStamp.placeTitle,
                address = geo?.address ?: liveStamp.address,
                flagCode = flag ?: liveStamp.flagCode,
                temperature = weather?.temperature?.ifBlank { liveStamp.temperature } ?: liveStamp.temperature,
                windSpeed = weather?.windSpeed?.ifBlank { liveStamp.windSpeed } ?: liveStamp.windSpeed,
                humidity = weather?.humidity?.ifBlank { liveStamp.humidity } ?: liveStamp.humidity,
                pressure = weather?.pressure?.ifBlank { liveStamp.pressure } ?: liveStamp.pressure
            )
            liveMiniMap = fetchMiniMapBitmap(context, lat, lon, liveStamp.mapTileType, liveStamp.mapZoom)
        }
    }

    LaunchedEffect(hasLocPermission) {
        if (hasLocPermission) refreshLiveGeo()
    }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setFlashMode(flashMode)
            .build()
    }

    LaunchedEffect(flashMode) {
        imageCapture.flashMode = flashMode
    }

    DisposableEffect(lensFacing) {
        val executor = ContextCompat.getMainExecutor(context)
        val providerFuture = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null

        providerFuture.addListener({
            provider = providerFuture.get()
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val selector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()
            try {
                provider?.unbindAll()
                provider?.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
            } catch (_: Exception) {
            }
        }, executor)

        onDispose {
            provider?.unbindAll()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        // Top controls bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Direct Save pill
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (directSave) Color(0xFF14B8A6) else Color.Black.copy(alpha = 0.55f),
                        modifier = Modifier.clickable {
                            directSave = !directSave
                            PresetsStore.setCameraDirectSave(context, directSave)
                            Toast.makeText(
                                context,
                                if (directSave) "Direct Save ON: Auto-stamps & saves instantly" else "Direct Save OFF: Opens Editor after capture",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Save,
                                contentDescription = null,
                                tint = if (directSave) Color(0xFF042F2E) else Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (directSave) "Direct Save ON" else "Editor Mode",
                                color = if (directSave) Color(0xFF042F2E) else Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    IconButton(
                        onClick = { scope.launch { refreshLiveGeo() } },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Rounded.MyLocation, contentDescription = "Refresh GPS", tint = Color(0xFF5EEAD4))
                    }

                    if (presets.isNotEmpty()) {
                        IconButton(
                            onClick = { showPresetsBar = !showPresetsBar },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (showPresetsBar) Color(0xFF14B8A6) else Color.Black.copy(alpha = 0.5f))
                        ) {
                            Icon(
                                Icons.Rounded.Bookmark,
                                contentDescription = "Presets",
                                tint = if (showPresetsBar) Color(0xFF042F2E) else Color.White
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            flashMode = when (flashMode) {
                                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_ON
                                ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_AUTO
                                else -> ImageCapture.FLASH_MODE_OFF
                            }
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        val icon = when (flashMode) {
                            ImageCapture.FLASH_MODE_ON -> Icons.Rounded.FlashOn
                            ImageCapture.FLASH_MODE_AUTO -> Icons.Rounded.FlashAuto
                            else -> Icons.Rounded.FlashOff
                        }
                        Icon(icon, contentDescription = "Flash", tint = Color.White)
                    }
                }
            }

            // Quick Presets Strip inside Camera
            if (showPresetsBar && presets.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = liveStamp.placeTitle == preset.placeTitle && liveStamp.latitude == preset.latitude,
                            onClick = {
                                liveStamp = liveStamp.applyPreset(preset)
                                showPresetsBar = false
                                val lat = liveStamp.parsedLatitude()
                                val lon = liveStamp.parsedLongitude()
                                if (lat != null && lon != null) {
                                    scope.launch {
                                        liveMiniMap = fetchMiniMapBitmap(context, lat, lon, liveStamp.mapTileType, liveStamp.mapZoom)
                                    }
                                }
                            },
                            label = { Text(preset.name) }
                        )
                    }
                }
            }
        }

        // Live GPS Stamp Preview inside Viewfinder
        if (showOverlay) {
            val isTop = liveStamp.stampPosition == StampPosition.TOP
            LiveCameraStampOverlay(
                data = liveStamp,
                miniMap = liveMiniMap,
                modifier = Modifier
                    .align(if (isTop) Alignment.TopCenter else Alignment.BottomCenter)
                    .padding(
                        start = 14.dp,
                        end = 14.dp,
                        top = if (isTop) 92.dp else 0.dp,
                        bottom = if (isTop) 0.dp else 138.dp
                    )
                    .clickable {
                        val nextPos = if (isTop) StampPosition.BOTTOM else StampPosition.TOP
                        liveStamp = liveStamp.copy(stampPosition = nextPos)
                    }
            )
        }

        // Saved badge confirmation in Direct Save mode
        if (savedCount > 0) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 16.dp, top = 64.dp),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xCC064E3B)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF6EE7B7), modifier = Modifier.size(16.dp))
                    Text("Saved $savedCount", color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // Bottom shutter bar
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 24.dp, start = 24.dp, end = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier.clickable { showOverlay = !showOverlay }
            ) {
                Text(
                    text = if (showOverlay) "Live Card" else "Hidden",
                    color = if (showOverlay) Color(0xFF5EEAD4) else Color.LightGray,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(78.dp)
                    .clip(CircleShape)
                    .border(4.dp, if (directSave) Color(0xFF14B8A6) else Color.White, CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(if (isCapturing) Color.Gray else Color.White)
                    .clickable(enabled = !isCapturing) {
                        isCapturing = true
                        val outputFile = File(context.cacheDir, "capture_${System.currentTimeMillis()}.jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(outputFile).build()
                        imageCapture.takePicture(
                            options,
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                                    val capturedUri = Uri.fromFile(outputFile)
                                    if (!directSave) {
                                        isCapturing = false
                                        onPhotoCaptured(capturedUri)
                                    } else {
                                        scope.launch {
                                            val now = System.currentTimeMillis()
                                            val counter = PresetsStore.loadCounter(context)
                                            val snapData = liveStamp.copy(
                                                timestampMillis = now,
                                                dateTimeText = formatClassicDate(now, liveStamp.includeDayOfWeek),
                                                counterEnabled = counter.enabled,
                                                counterPrefix = counter.prefix,
                                                counterNumber = counter.nextNumber
                                            )
                                            val decoded = loadOrientedBitmap(context, capturedUri, maxSidePx = 2560)
                                            val lat = snapData.parsedLatitude()
                                            val lon = snapData.parsedLongitude()
                                            val mapForSave = if (snapData.showMiniMap && lat != null && lon != null) {
                                                liveMiniMap ?: fetchMiniMapBitmap(context, lat, lon, snapData.mapTileType, snapData.mapZoom)
                                            } else null
                                            val savedUri = if (decoded != null) {
                                                val stamped = withContext(Dispatchers.Default) {
                                                    renderStampedBitmap(decoded, snapData, mapForSave, logoBitmap)
                                                }
                                                decoded.recycle()
                                                val resUri = saveStampedJpegWithExif(context, stamped, snapData)
                                                stamped.recycle()
                                                resUri
                                            } else null
                                            outputFile.delete()
                                            isCapturing = false
                                            if (savedUri != null) {
                                                savedCount++
                                                val nextCounter = PresetsStore.incrementCounterIfEnabled(context)
                                                liveStamp = liveStamp.copy(counterNumber = nextCounter.nextNumber)
                                                Toast.makeText(context, "Stamped & saved to Gallery!", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "Direct save failed", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    isCapturing = false
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isCapturing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        color = Color.Black,
                        strokeWidth = 2.dp
                    )
                }
            }

            IconButton(
                onClick = {
                    lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                        CameraSelector.LENS_FACING_FRONT
                    } else {
                        CameraSelector.LENS_FACING_BACK
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.5f))
            ) {
                Icon(Icons.Rounded.FlipCameraAndroid, contentDescription = "Switch Camera", tint = Color.White)
            }
        }
    }
}

@Composable
private fun LiveCameraStampOverlay(
    data: GeoStampData,
    miniMap: Bitmap?,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xB80E121A))
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (data.showMiniMap) {
            Box(
                modifier = Modifier
                    .size(74.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                if (miniMap != null) {
                    Image(
                        bitmap = miniMap.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                } else {
                    Text("GPS", color = Color(0xFF5EEAD4), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = data.placeTitle.ifBlank { "Acquiring live GPS..." },
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (data.address.isNotBlank()) {
                Text(
                    text = data.address,
                    color = Color(0xFFE2E8F0),
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val coord = CoordinateFormatter.formatLine(data.latitude, data.longitude, data.altitude, data.coordinateFormat)
            if (coord.isNotBlank()) {
                Text(
                    text = coord,
                    color = Color(0xFF5EEAD4),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = data.dateTimeText,
                color = Color(0xFFCBD5E1),
                fontSize = 10.sp,
                maxLines = 1
            )
            val line2 = data.effectiveNoteLine2()
            if (line2.isNotBlank()) {
                Text(
                    text = line2,
                    color = Color(0xFFFDE68A),
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
        }
    }
}
