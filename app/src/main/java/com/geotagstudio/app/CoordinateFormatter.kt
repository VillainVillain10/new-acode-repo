package com.geotagstudio.app

import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class CoordinateFormat(val label: String) {
    DECIMAL("Decimal"),
    DMS("DMS"),
    UTM("UTM")
}

object CoordinateFormatter {

    fun formatLine(
        latRaw: String,
        lonRaw: String,
        altRaw: String,
        format: CoordinateFormat
    ): String {
        val lat = latRaw.trim().toDoubleOrNull()?.takeIf { it in -90.0..90.0 }
        val lon = lonRaw.trim().toDoubleOrNull()?.takeIf { it in -180.0..180.0 }
        val altSuffix = altRaw.trim().takeIf { it.isNotEmpty() }?.let { "  Alt ${it}m" }.orEmpty()

        if (lat == null || lon == null) {
            val l1 = latRaw.trim()
            val l2 = lonRaw.trim()
            if (l1.isEmpty() && l2.isEmpty()) return ""
            return "Lat $l1 Long $l2$altSuffix"
        }

        return when (format) {
            CoordinateFormat.DECIMAL -> {
                val latStr = latRaw.trim().let { if (it.endsWith("°")) it else "${it}°" }
                val lonStr = lonRaw.trim().let { if (it.endsWith("°")) it else "${it}°" }
                "Lat $latStr Long $lonStr$altSuffix"
            }
            CoordinateFormat.DMS -> {
                "${formatDms(lat, isLat = true)}  ${formatDms(lon, isLat = false)}$altSuffix"
            }
            CoordinateFormat.UTM -> {
                "UTM ${latLonToUtm(lat, lon)}$altSuffix"
            }
        }
    }

    fun formatDms(value: Double, isLat: Boolean): String {
        val hemi = if (isLat) {
            if (value >= 0.0) "N" else "S"
        } else {
            if (value >= 0.0) "E" else "W"
        }
        val av = abs(value)
        val deg = floor(av).toInt()
        val minFull = (av - deg) * 60.0
        val mins = floor(minFull).toInt()
        val secs = (minFull - mins) * 60.0
        return String.format(Locale.US, "%d°%02d'%04.1f\"%s", deg, mins, secs, hemi)
    }

    fun latLonToUtm(lat: Double, lon: Double): String {
        if (lat < -80.0 || lat > 84.0) {
            return String.format(Locale.US, "%.5f, %.5f", lat, lon)
        }
        val a = 6378137.0
        val f = 1.0 / 298.257223563
        val e2 = f * (2.0 - f)
        val ep2 = e2 / (1.0 - e2)
        val k0 = 0.9996

        var zone = floor((lon + 180.0) / 6.0).toInt() + 1
        if (lat in 56.0..<64.0 && lon in 3.0..<12.0) zone = 32
        if (lat in 72.0..<84.0) {
            when {
                lon in 0.0..<9.0 -> zone = 31
                lon in 9.0..<21.0 -> zone = 33
                lon in 21.0..<33.0 -> zone = 35
                lon in 33.0..<42.0 -> zone = 37
            }
        }

        val bands = "CDEFGHJKLMNPQRSTUVWX"
        val bandIdx = floor((lat + 80.0) / 8.0).toInt().coerceIn(0, bands.length - 1)
        val band = bands[bandIdx]

        val latRad = Math.toRadians(lat)
        val lonRad = Math.toRadians(lon)
        val lon0Rad = Math.toRadians(((zone - 1) * 6 - 180 + 3).toDouble())

        val sinLat = sin(latRad)
        val cosLat = cos(latRad)
        val tanLat = tan(latRad)

        val n = a / sqrt(1.0 - e2 * sinLat * sinLat)
        val t = tanLat * tanLat
        val c = ep2 * cosLat * cosLat
        val aTerm = cosLat * (lonRad - lon0Rad)

        val e4 = e2 * e2
        val e6 = e4 * e2
        val m = a * (
            (1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * latRad -
                (3.0 * e2 / 8.0 + 3.0 * e4 / 32.0 + 45.0 * e6 / 1024.0) * sin(2.0 * latRad) +
                (15.0 * e4 / 256.0 + 45.0 * e6 / 1024.0) * sin(4.0 * latRad) -
                (35.0 * e6 / 3072.0) * sin(6.0 * latRad)
            )

        val a2 = aTerm * aTerm
        val a3 = a2 * aTerm
        val a4 = a2 * a2
        val a5 = a4 * aTerm
        val a6 = a4 * a2

        val easting = k0 * n * (
            aTerm +
                (1.0 - t + c) * a3 / 6.0 +
                (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * ep2) * a5 / 120.0
            ) + 500000.0

        var northing = k0 * (
            m + n * tanLat * (
                a2 / 2.0 +
                    (5.0 - t + 9.0 * c + 4.0 * c * c) * a4 / 24.0 +
                    (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * ep2) * a6 / 720.0
                )
            )
        if (lat < 0.0) northing += 10000000.0

        return "$zone$band ${easting.roundToLong()}E ${northing.roundToLong()}N"
    }

    fun googleMapsUrl(lat: Double, lon: Double): String =
        String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lon)
}
