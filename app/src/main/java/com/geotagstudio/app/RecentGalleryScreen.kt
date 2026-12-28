package com.geotagstudio.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecentGalleryScreen(
    onOpenInEditor: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val readPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    var hasReadPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, readPerm) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasReadPerm = granted
    }

    var photos by remember { mutableStateOf<List<SavedGalleryPhoto>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedForPdf by remember { mutableStateOf<Set<Uri>>(emptySet()) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var inspectPhoto by remember { mutableStateOf<SavedGalleryPhoto?>(null) }
    var showPdfDialog by remember { mutableStateOf(false) }
    var reportTitle by remember { mutableStateOf("Site Inspection Report") }
    var reportSubtitle by remember { mutableStateOf("") }
    var isCreatingPdf by remember { mutableStateOf(false) }

    fun refreshList() {
        scope.launch {
            isLoading = true
            photos = loadSavedGalleryPhotos(context)
            isLoading = false
        }
    }

    LaunchedEffect(hasReadPerm) {
        if (!hasReadPerm) {
            permLauncher.launch(readPerm)
        }
        refreshList()
    }

    if (showPdfDialog) {
        AlertDialog(
            onDismissRequest = { if (!isCreatingPdf) showPdfDialog = false },
            title = { Text("Create PDF Report (${selectedForPdf.size} photos)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = reportTitle,
                        onValueChange = { reportTitle = it },
                        label = { Text("Report Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = reportSubtitle,
                        onValueChange = { reportSubtitle = it },
                        label = { Text("Project / Inspector Note") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !isCreatingPdf && selectedForPdf.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            isCreatingPdf = true
                            val picked = photos.filter { it.uri in selectedForPdf }
                            val items = picked.map { PdfPhotoItem(it.uri, it.displayName) }
                            val pdfUri = generatePdfReport(context, items, reportTitle, reportSubtitle)
                            isCreatingPdf = false
                            showPdfDialog = false
                            multiSelectMode = false
                            selectedForPdf = emptySet()
                            if (pdfUri != null) {
                                Toast.makeText(context, "PDF saved to Documents/GeoTagStudio", Toast.LENGTH_SHORT).show()
                                sharePdfUri(context, pdfUri, reportTitle)
                            } else {
                                Toast.makeText(context, "PDF generation failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                ) {
                    Text(if (isCreatingPdf) "Generating..." else "Generate & Share")
                }
            },
            dismissButton = {
                TextButton(enabled = !isCreatingPdf, onClick = { showPdfDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    inspectPhoto?.let { photo ->
        PhotoInspectorDialog(
            photo = photo,
            onDismiss = { inspectPhoto = null },
            onEdit = {
                inspectPhoto = null
                onOpenInEditor(photo.uri)
            },
            onDelete = {
                scope.launch {
                    val deleted = deleteSavedGalleryPhoto(context, photo.uri)
                    inspectPhoto = null
                    if (deleted) {
                        Toast.makeText(context, "Photo deleted", Toast.LENGTH_SHORT).show()
                        refreshList()
                    } else {
                        Toast.makeText(context, "Delete not permitted on this file", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1120))
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Stamped Gallery",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "Pictures/GeoTagStudio  •  ${photos.size} photo(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )
            }
            if (photos.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        multiSelectMode = !multiSelectMode
                        if (!multiSelectMode) selectedForPdf = emptySet()
                    }
                ) {
                    Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(if (multiSelectMode) "Cancel" else "PDF Mode")
                }
            }
        }

        if (multiSelectMode) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF134E4A),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${selectedForPdf.size} selected",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            selectedForPdf = if (selectedForPdf.size == photos.size) emptySet()
                            else photos.map { it.uri }.toSet()
                        }) {
                            Text(if (selectedForPdf.size == photos.size) "Clear" else "Select All", color = Color(0xFF5EEAD4))
                        }
                        Button(
                            enabled = selectedForPdf.isNotEmpty(),
                            onClick = { showPdfDialog = true }
                        ) {
                            Text("Make PDF")
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when {
            isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color(0xFF14B8A6))
            }
            photos.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No stamped photos saved yet", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Capture or stamp a photo and it will appear here for quick EXIF inspection, WhatsApp sharing, and PDF reports.",
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (!hasReadPerm) {
                        Button(onClick = { permLauncher.launch(readPerm) }) {
                            Text("Grant Gallery Read Access")
                        }
                    }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(photos, key = { it.uri.toString() }) { item ->
                    val isSelected = item.uri in selectedForPdf
                    GalleryThumbTile(
                        photo = item,
                        isSelected = isSelected,
                        multiSelectMode = multiSelectMode,
                        onClick = {
                            if (multiSelectMode) {
                                selectedForPdf = if (isSelected) selectedForPdf - item.uri else selectedForPdf + item.uri
                            } else {
                                inspectPhoto = item
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryThumbTile(
    photo: SavedGalleryPhoto,
    isSelected: Boolean,
    multiSelectMode: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(photo.uri) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(photo.uri) {
        thumb = loadOrientedBitmap(context, photo.uri, maxSidePx = 360)
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF1E293B))
            .then(
                if (isSelected) Modifier.border(3.dp, Color(0xFF14B8A6), RoundedCornerShape(10.dp))
                else Modifier
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb!!.asImageBitmap(),
                contentDescription = photo.displayName,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF14B8A6))
        }

        if (multiSelectMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) Color(0xFF14B8A6) else Color(0x990F172A)),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun PhotoInspectorDialog(
    photo: SavedGalleryPhoto,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var preview by remember(photo.uri) { mutableStateOf<Bitmap?>(null) }
    var exif by remember(photo.uri) { mutableStateOf(PhotoExifInfo()) }

    LaunchedEffect(photo.uri) {
        preview = loadOrientedBitmap(context, photo.uri, maxSidePx = 1280)
        exif = readPhotoExif(context, photo.uri)
    }

    val dateStr = exif.timestampMillis?.let { formatClassicDate(it, true) }
        ?: SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date(photo.dateModifiedMillis))

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B1120))
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = photo.displayName,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.85f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                if (preview != null) {
                    Image(
                        bitmap = preview!!.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit
                    )
                } else {
                    CircularProgressIndicator(color = Color(0xFF14B8A6))
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF1E293B),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("EXIF Metadata Inspector", color = Color(0xFF5EEAD4), fontWeight = FontWeight.Bold)
                    Text("Date: $dateStr", color = Color.White, style = MaterialTheme.typography.bodySmall)
                    if (exif.latitude != null && exif.longitude != null) {
                        val lat = exif.latitude!!
                        val lon = exif.longitude!!
                        Text("Decimal: ${formatCoord(lat)}, ${formatCoord(lon)}", color = Color.White, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "DMS: ${CoordinateFormatter.formatDms(lat, true)}  ${CoordinateFormatter.formatDms(lon, false)}",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("UTM: ${CoordinateFormatter.latLonToUtm(lat, lon)}", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                        Text("Plus Code: ${PlusCodeUtil.encode(lat, lon)}", color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                        exif.altitude?.let {
                            Text(String.format(Locale.US, "Altitude: %.1f m", it), color = Color(0xFFCBD5E1), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Text("GPS EXIF: None / Privacy Stripped", color = Color(0xFFFCA5A5), style = MaterialTheme.typography.bodySmall)
                    }
                    if (exif.description.isNotBlank()) {
                        Text("Details: ${exif.description}", color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        sharePhotoWithMapLink(
                            context = context,
                            photoUri = photo.uri,
                            title = photo.displayName,
                            address = exif.description,
                            lat = exif.latitude,
                            lon = exif.longitude,
                            dateText = dateStr,
                            preferWhatsApp = true
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Send, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("WhatsApp")
                }
                OutlinedButton(
                    onClick = {
                        sharePhotoWithMapLink(
                            context = context,
                            photoUri = photo.uri,
                            title = photo.displayName,
                            address = exif.description,
                            lat = exif.latitude,
                            lon = exif.longitude,
                            dateText = dateStr,
                            preferWhatsApp = false
                        )
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Share + Link")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onEdit, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Re-Edit")
                }
                OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = Color(0xFFF87171))
                    Spacer(Modifier.size(6.dp))
                    Text("Delete", color = Color(0xFFF87171))
                }
            }
        }
    }
}
