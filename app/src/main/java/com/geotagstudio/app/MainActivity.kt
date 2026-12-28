package com.geotagstudio.app

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Compare
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.osmdroid.config.Configuration

private enum class HomeTab(val label: String, val icon: ImageVector) {
    STUDIO("Studio", Icons.Rounded.Home),
    TOOLS("Tools", Icons.Rounded.Widgets),
    GALLERY("Gallery", Icons.Rounded.PhotoLibrary)
}

private sealed interface AppScreen {
    data object Main : AppScreen
    data object Camera : AppScreen
    data class Editor(val uri: Uri) : AppScreen
    data object Batch : AppScreen
    data object Collage : AppScreen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        Configuration.getInstance().apply {
            load(applicationContext, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            userAgentValue = OSM_USER_AGENT
        }

        setContent {
            val colors = darkColorScheme(
                primary = Color(0xFF14B8A6),
                onPrimary = Color(0xFF042F2E),
                background = Color(0xFF0B1120),
                surface = Color(0xFF0F172A),
                onBackground = Color.White,
                onSurface = Color.White
            )
            MaterialTheme(colorScheme = colors) {
                GeoTagApp()
            }
        }
    }
}

@Composable
private fun GeoTagApp() {
    var screen by remember { mutableStateOf<AppScreen>(AppScreen.Main) }
    var currentTab by remember { mutableStateOf(HomeTab.STUDIO) }
    var pendingPickerMode by remember { mutableStateOf<String?>(null) }

    val galleryPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) screen = AppScreen.Editor(uri)
    }

    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) screen = AppScreen.Editor(uri)
    }

    val mediaLocationPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        when (pendingPickerMode) {
            "gallery" -> galleryPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
            "document" -> documentPicker.launch(arrayOf("image/*"))
        }
        pendingPickerMode = null
    }

    fun launchImporter(mode: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pendingPickerMode = mode
            mediaLocationPerm.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        } else if (mode == "gallery") {
            galleryPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } else {
            documentPicker.launch(arrayOf("image/*"))
        }
    }

    when (val active = screen) {
        AppScreen.Main -> {
            Scaffold(
                containerColor = Color(0xFF0B1120),
                bottomBar = {
                    NavigationBar(containerColor = Color(0xFF0F172A)) {
                        HomeTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label) }
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    when (currentTab) {
                        HomeTab.STUDIO -> StudioHomeTab(
                            onOpenCamera = { screen = AppScreen.Camera },
                            onImportGallery = { launchImporter("gallery") },
                            onImportOriginal = { launchImporter("document") },
                            onOpenBatch = { screen = AppScreen.Batch },
                            onOpenCollage = { screen = AppScreen.Collage }
                        )
                        HomeTab.TOOLS -> ToolsHubTab(
                            onOpenBatch = { screen = AppScreen.Batch },
                            onOpenCollage = { screen = AppScreen.Collage },
                            onOpenPdfGallery = { currentTab = HomeTab.GALLERY },
                            onImportForExif = { launchImporter("document") }
                        )
                        HomeTab.GALLERY -> RecentGalleryScreen(
                            onOpenInEditor = { uri -> screen = AppScreen.Editor(uri) }
                        )
                    }
                }
            }
        }

        AppScreen.Camera -> CameraScreen(
            onPhotoCaptured = { uri -> screen = AppScreen.Editor(uri) },
            onBack = { screen = AppScreen.Main }
        )

        is AppScreen.Editor -> EditorScreen(
            sourceUri = active.uri,
            onBack = { screen = AppScreen.Main }
        )

        AppScreen.Batch -> BatchStampScreen(
            onBack = { screen = AppScreen.Main }
        )

        AppScreen.Collage -> CollageScreen(
            onOpenInEditor = { uri -> screen = AppScreen.Editor(uri) },
            onBack = { screen = AppScreen.Main }
        )
    }
}

@Composable
private fun StudioHomeTab(
    onOpenCamera: () -> Unit,
    onImportGallery: () -> Unit,
    onImportOriginal: () -> Unit,
    onOpenBatch: () -> Unit,
    onOpenCollage: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_stamp_logo),
            contentDescription = "GeoTag Studio Icon",
            modifier = Modifier
                .size(90.dp)
                .clip(RoundedCornerShape(22.dp)),
            contentScale = ContentScale.Crop
        )

        Spacer(Modifier.height(16.dp))

        Text(
            text = "GeoTag Studio Pro",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Live GPS camera, Hybrid satellite maps, saved presets, batch stamping, Before/After collages, EXIF/privacy tools, and PDF reports.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8),
            textAlign = TextAlign.Center
        )

        Spacer(Modifier.height(26.dp))

        Button(
            onClick = onOpenCamera,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF14B8A6))
        ) {
            Icon(Icons.Rounded.CameraAlt, null, Modifier.size(20.dp))
            Spacer(Modifier.size(10.dp))
            Text("Open Live GPS Camera", fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(10.dp))

        OutlinedButton(
            onClick = onImportGallery,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(20.dp))
            Spacer(Modifier.size(10.dp))
            Text("Import Photo from Gallery")
        }

        Spacer(Modifier.height(4.dp))

        TextButton(onClick = onImportOriginal) {
            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Import Original File (Keep EXIF GPS)")
        }

        Spacer(Modifier.height(18.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            QuickActionCard(
                title = "Batch Stamp",
                subtitle = "Up to 30 photos",
                icon = Icons.Rounded.Collections,
                onClick = onOpenBatch,
                modifier = Modifier.weight(1f)
            )
            QuickActionCard(
                title = "Before / After",
                subtitle = "Split collage",
                icon = Icons.Rounded.Compare,
                onClick = onOpenCollage,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1E293B),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = Color(0xFF5EEAD4), modifier = Modifier.size(24.dp))
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ToolsHubTab(
    onOpenBatch: () -> Unit,
    onOpenCollage: () -> Unit,
    onOpenPdfGallery: () -> Unit,
    onImportForExif: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Pro Workflow Tools",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = "All tools work 100% free & offline-friendly with zero watermarks or ads.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF94A3B8)
        )

        ToolRowCard(
            title = "Batch Photo Stamping",
            description = "Stamp up to 30 photos at once using each photo's EXIF or one saved Location Preset, with optional auto-increment numbering (#01, #02...).",
            icon = Icons.Rounded.Collections,
            onClick = onOpenBatch
        )
        ToolRowCard(
            title = "Before / After Comparison Collage",
            description = "Combine two photos side-by-side or top-to-bottom with auto EXIF timestamps, custom badges, and optional GPS stamp.",
            icon = Icons.Rounded.Compare,
            onClick = onOpenCollage
        )
        ToolRowCard(
            title = "Multi-Photo PDF Report Generator",
            description = "Select stamped photos from your Recent Gallery to build a clean multi-page A4 PDF report with GPS, Plus Code, UTM, and Google Maps links.",
            icon = Icons.Rounded.PictureAsPdf,
            onClick = onOpenPdfGallery
        )
        ToolRowCard(
            title = "EXIF-Only & Privacy Stripper",
            description = "Pick any photo to inject invisible GPS/date EXIF tags for Google Photos, or strip all hidden location & camera metadata completely.",
            icon = Icons.Rounded.FolderOpen,
            onClick = onImportForExif
        )
    }
}

@Composable
private fun ToolRowCard(
    title: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1E293B),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF134E4A),
                modifier = Modifier.size(46.dp)
            ) {
                Icon(icon, contentDescription = null, tint = Color(0xFF5EEAD4), modifier = Modifier.padding(11.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(description, color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
