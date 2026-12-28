package com.geotagstudio.app

import kotlin.math.floor

object PlusCodeUtil {
    private const val ALPHABET = "23456789CFGHJMPQRVWX"

    fun encode(latitude: Double, longitude: Double): String {
        val clampedLat = latitude.coerceIn(-90.0, 90.0).let {
            if (it == 90.0) 90.0 - 0.0000625 else it
        }
        var normLon = longitude
        while (normLon < -180.0) normLon += 360.0
        while (normLon >= 180.0) normLon -= 360.0

        val adjLat = clampedLat + 90.0
        val adjLon = normLon + 180.0

        var latInt = floor((adjLat + 1e-12) * 8000.0).toLong().coerceIn(0L, 180L * 8000L - 1L)
        var lonInt = floor((adjLon + 1e-12) * 8000.0).toLong().coerceIn(0L, 360L * 8000L - 1L)

        val latChars = CharArray(5)
        val lonChars = CharArray(5)
        for (i in 4 downTo 0) {
            latChars[i] = ALPHABET[(latInt % 20L).toInt()]
            lonChars[i] = ALPHABET[(lonInt % 20L).toInt()]
            latInt /= 20L
            lonInt /= 20L
        }

        val sb = StringBuilder(11)
        for (i in 0 until 5) {
            sb.append(latChars[i])
            sb.append(lonChars[i])
            if (i == 3) sb.append('+')
        }
        return sb.toString()
    }
}
