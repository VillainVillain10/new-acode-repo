package com.geotagstudio.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

enum class StampStyle(val label: String) {
    CLASSIC_CLEAN("Classic Flag"),
    CLASSIC_GPS("Classic Pro"),
    DARK_CARD("Dark Card"),
    LIGHT_CARD("Light Card"),
    MINIMAL_LINE("Minimal")
}

enum class MapTileType(val label: String) {
    HYBRID("Hybrid"),
    SATELLITE("Satellite"),
    STREET("Street")
}

enum class StampPosition(val label: String) {
    BOTTOM("Bottom"),
    TOP("Top")
}

enum class ExportMode(val label: String) {
    STAMP_AND_EXIF("Stamp + EXIF"),
    EXIF_ONLY("EXIF Only"),
    PRIVACY_STRIP("Privacy Strip")
}

enum class FlagCode(val label: String) {
    IN("India"),
    US("USA"),
    GB("UK"),
    AE("UAE"),
    SG("Singapore"),
    MY("Malaysia"),
    JP("Japan"),
    NONE("None")
}

data class LocationPreset(
    val id: String,
    val name: String,
    val badgeTitle: String = "GPS Map Camera",
    val placeTitle: String = "",
    val address: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val plusCode: String = "",
    val altitude: String = "",
    val flagCode: FlagCode = FlagCode.IN,
    val noteLine1: String = "Captured by GPS Map Camera",
    val noteLine2: String = "",
    val stampStyle: StampStyle = StampStyle.CLASSIC_CLEAN,
    val mapTileType: MapTileType = MapTileType.HYBRID
)

data class GeoStampData(
    val badgeTitle: String = "GPS Map Camera",
    val placeTitle: String = "",
    val address: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val plusCode: String = "",
    val altitude: String = "",
    val timestampMillis: Long = System.currentTimeMillis(),
    val includeDayOfWeek: Boolean = true,
    val dateTimeText: String = formatClassicDate(timestampMillis, includeDayOfWeek = true),
    val noteLine1: String = "Captured by GPS Map Camera",
    val noteLine2: String = "",
    val temperature: String = "",
    val windSpeed: String = "",
    val humidity: String = "",
    val pressure: String = "",
    val compassText: String = "",
    val magneticField: String = "",
    // Visibility toggles
    val showTopBadge: Boolean = true,
    val showStampLogo: Boolean = true,
    val showCountryFlag: Boolean = true,
    val flagCode: FlagCode = FlagCode.IN,
    val showMiniMap: Boolean = true,
    val showAddress: Boolean = true,
    val showLatLong: Boolean = true,
    val showPlusCode: Boolean = false,
    val showDateTime: Boolean = true,
    val showNote: Boolean = true,
    val showTelemetry: Boolean = true,
    val showCompassMagnetic: Boolean = true,
    val writeExif: Boolean = true,
    // Layout & Format options
    val stampStyle: StampStyle = StampStyle.CLASSIC_CLEAN,
    val stampPosition: StampPosition = StampPosition.BOTTOM,
    val textScale: Float = 1.0f,
    val coordinateFormat: CoordinateFormat = CoordinateFormat.DECIMAL,
    val mapTileType: MapTileType = MapTileType.HYBRID,
    val mapZoom: Int = 16,
    val cardOpacity: Float = 0.78f,
    val exportMode: ExportMode = ExportMode.STAMP_AND_EXIF,
    // Auto-increment counter
    val counterEnabled: Boolean = false,
    val counterPrefix: String = "Site Visit #",
    val counterNumber: Int = 1
) {
    fun parsedLatitude(): Double? =
        latitude.trim().toDoubleOrNull()?.takeIf { it in -90.0..90.0 }

    fun parsedLongitude(): Double? =
        longitude.trim().toDoubleOrNull()?.takeIf { it in -180.0..180.0 }

    fun parsedAltitude(): Double? =
        altitude.trim().toDoubleOrNull()

    fun hasValidCoordinates(): Boolean =
        parsedLatitude() != null && parsedLongitude() != null

    fun effectiveNoteLine2(): String {
        val base = noteLine2.trim()
        if (!counterEnabled) return base
        val formattedCount = String.format(Locale.US, "%s%02d", counterPrefix, counterNumber.coerceAtLeast(1))
        return if (base.isEmpty()) formattedCount else "$base  •  $formattedCount"
    }

    fun applyPreset(preset: LocationPreset): GeoStampData = copy(
        badgeTitle = preset.badgeTitle,
        placeTitle = preset.placeTitle,
        address = preset.address,
        latitude = preset.latitude,
        longitude = preset.longitude,
        plusCode = preset.plusCode.ifBlank {
            val lat = preset.latitude.toDoubleOrNull()
            val lon = preset.longitude.toDoubleOrNull()
            if (lat != null && lon != null) PlusCodeUtil.encode(lat, lon) else ""
        },
        altitude = preset.altitude,
        flagCode = preset.flagCode,
        showCountryFlag = preset.flagCode != FlagCode.NONE,
        noteLine1 = preset.noteLine1,
        noteLine2 = preset.noteLine2,
        stampStyle = preset.stampStyle,
        mapTileType = preset.mapTileType
    )

    fun toPreset(name: String): LocationPreset = LocationPreset(
        id = "preset_${System.currentTimeMillis()}",
        name = name.trim().ifBlank { placeTitle.ifBlank { "Saved Location" } },
        badgeTitle = badgeTitle,
        placeTitle = placeTitle,
        address = address,
        latitude = latitude,
        longitude = longitude,
        plusCode = plusCode,
        altitude = altitude,
        flagCode = flagCode,
        noteLine1 = noteLine1,
        noteLine2 = noteLine2,
        stampStyle = stampStyle,
        mapTileType = mapTileType
    )
}

fun formatClassicDate(millis: Long, includeDayOfWeek: Boolean = true): String {
    val pattern = if (includeDayOfWeek) "EEEE, dd/MM/yyyy hh:mm a" else "dd/MM/yyyy hh:mm a"
    val datePart = SimpleDateFormat(pattern, Locale.US).format(Date(millis))
    val offsetMillis = TimeZone.getDefault().getOffset(millis)
    val sign = if (offsetMillis >= 0) "+" else "-"
    val absMinutes = abs(offsetMillis) / 60000
    val hrs = absMinutes / 60
    val mins = absMinutes % 60
    val gmtPart = String.format(Locale.US, "GMT %s%02d:%02d", sign, hrs, mins)
    return "$datePart $gmtPart"
}

fun formatExifDate(millis: Long): String {
    val sdf = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US)
    return sdf.format(Date(millis))
}

fun formatCoord(value: Double): String =
    String.format(Locale.US, "%.6f", value)

fun detectFlagFromAddress(text: String): FlagCode? {
    val lower = text.lowercase(Locale.US)
    return when {
        "india" in lower -> FlagCode.IN
        "united states" in lower || ", usa" in lower -> FlagCode.US
        "united kingdom" in lower || ", uk" in lower -> FlagCode.GB
        "united arab emirates" in lower || "dubai" in lower || "abu dhabi" in lower -> FlagCode.AE
        "singapore" in lower -> FlagCode.SG
        "malaysia" in lower -> FlagCode.MY
        "japan" in lower -> FlagCode.JP
        else -> null
    }
}
