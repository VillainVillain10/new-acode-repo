package com.geotagstudio.app

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CollageScreen(
    onOpenInEditor: (Uri) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var beforeUri by remember { mutableStateOf<Uri?>(null) }
    var afterUri by remember { mutableStateOf<Uri?>(null) }
    var beforeBmp by remember { mutableStateOf<Bitmap?>(null) }
    var afterBmp by remember { mutableStateOf<Bitmap?>(null) }
    var previewCollage by remember { mutableStateOf<Bitmap?>(null) }

    var beforeLabel by remember { mutableStateOf("BEFORE") }
    var beforeSub by remember { mutableStateOf("") }
    var afterLabel by remember { mutableStateOf("AFTER") }
    var afterSub by remember { mutableStateOf("") }
    var horizontal by remember { mutableStateOf(true) }
    var isWorking by remember { mutableStateOf(false) }

    val shortFmt = remember { SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.US) }

    val pickBefore = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            beforeUri = uri
            scope.launch {
                beforeBmp = loadOrientedBitmap(context, uri, maxSidePx = 1400)
                val exif = readPhotoExif(context, uri)
                beforeSub = exif.timestampMillis?.let { shortFmt.format(Date(it)) } ?: ""
            }
        }
    }

    val pickAfter = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            afterUri = uri
            scope.launch {
                afterBmp = loadOrientedBitmap(context, uri, maxSidePx = 1400)
                val exif = readPhotoExif(context, uri)
                afterSub = exif.timestampMillis?.let { shortFmt.format(Date(it)) } ?: ""
            }
        }
    }

    LaunchedEffect(beforeBmp, afterBmp, beforeLabel, beforeSub, afterLabel, afterSub, horizontal) {
        val a = beforeBmp
        val b = afterBmp
        if (a != null && b != null) {
            previewCollage = withContext(Dispatchers.Default) {
                createComparisonCollageBitmap(a, b, beforeLabel, beforeSub, afterLabel, afterSub, horizontal)
            }
        } else {
            previewCollage = null
        }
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
                text = "Before / After Collage",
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(if (horizontal) 1.5f else 0.72f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                if (previewCollage != null) {
                    Image(
                        bitmap = previewCollage!!.asImageBitmap(),
                        contentDescription = "Before After Preview",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    Text(
                        text = "Pick Before & After photos below to preview",
                        color = Color(0xFF94A3B8)
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        pickBefore.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (beforeUri == null) "Pick Before" else "Change Before")
                }
                OutlinedButton(
                    onClick = {
                        pickAfter.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (afterUri == null) "Pick After" else "Change After")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = horizontal,
                    onClick = { horizontal = true },
                    leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(16.dp)) },
                    label = { Text("Side-by-Side") }
                )
                FilterChip(
                    selected = !horizontal,
                    onClick = { horizontal = false },
                    leadingIcon = { Icon(Icons.Rounded.SwapVert, null, Modifier.size(16.dp)) },
                    label = { Text("Top / Bottom") }
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = beforeLabel,
                    onValueChange = { beforeLabel = it },
                    label = { Text("Before Label") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = afterLabel,
                    onValueChange = { afterLabel = it },
                    label = { Text("After Label") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = beforeSub,
                    onValueChange = { beforeSub = it },
                    label = { Text("Before Date/Tag") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = afterSub,
                    onValueChange = { afterSub = it },
                    label = { Text("After Date/Tag") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(8.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0F172A))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                enabled = previewCollage != null && !isWorking,
                onClick = {
                    val bmp = previewCollage ?: return@OutlinedButton
                    scope.launch {
                        isWorking = true
                        val saved = saveStampedJpegWithExif(
                            context,
                            bmp,
                            GeoStampData(exportMode = ExportMode.STAMP_AND_EXIF, writeExif = false),
                            filePrefix = "GeoCollage"
                        )
                        isWorking = false
                        Toast.makeText(
                            context,
                            if (saved != null) "Collage saved to Pictures/GeoTagStudio!" else "Save failed",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                modifier = Modifier.weight(1f).height(50.dp)
            ) {
                Icon(Icons.Rounded.Save, null, Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("Save Raw")
            }

            Button(
                enabled = previewCollage != null && !isWorking,
                onClick = {
                    val bmp = previewCollage ?: return@Button
                    scope.launch {
                        isWorking = true
                        val tempFile = withContext(Dispatchers.IO) {
                            val f = File(context.cacheDir, "collage_${System.currentTimeMillis()}.jpg")
                            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 95, out) }
                            f
                        }
                        isWorking = false
                        onOpenInEditor(Uri.fromFile(tempFile))
                    }
                },
                modifier = Modifier.weight(1.3f).height(50.dp)
            ) {
                if (isWorking) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Add GPS Stamp")
                }
            }
        }
    }
}
