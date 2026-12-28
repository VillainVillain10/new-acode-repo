package com.geotagstudio.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CounterConfig(
    val enabled: Boolean = false,
    val prefix: String = "Site Visit #",
    val nextNumber: Int = 1,
    val dailyReset: Boolean = false
)

object PresetsStore {
    private const val PREFS_NAME = "geotag_studio_prefs_v4"
    private const val KEY_PRESETS = "saved_presets_json"
    private const val KEY_COUNTER_ENABLED = "counter_enabled"
    private const val KEY_COUNTER_PREFIX = "counter_prefix"
    private const val KEY_COUNTER_NUM = "counter_next_num"
    private const val KEY_COUNTER_DAILY = "counter_daily_reset"
    private const val KEY_COUNTER_DATE = "counter_last_date"
    private const val KEY_DIRECT_SAVE = "camera_direct_save"
    private const val KEY_LAST_STYLE = "last_stamp_style"
    private const val KEY_LAST_MAP_TYPE = "last_map_type"
    private const val KEY_LAST_BADGE = "last_badge_title"
    private const val KEY_LAST_POS = "last_stamp_pos"
    private const val KEY_LAST_COORD_FMT = "last_coord_fmt"
    private const val KEY_LAST_NOTE1 = "last_note1"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun loadPresets(context: Context): List<LocationPreset> {
        val raw = prefs(context).getString(KEY_PRESETS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        LocationPreset(
                            id = o.optString("id", "p_$i"),
                            name = o.optString("name", "Preset ${i + 1}"),
                            badgeTitle = o.optString("badgeTitle", "GPS Map Camera"),
                            placeTitle = o.optString("placeTitle", ""),
                            address = o.optString("address", ""),
                            latitude = o.optString("latitude", ""),
                            longitude = o.optString("longitude", ""),
                            plusCode = o.optString("plusCode", ""),
                            altitude = o.optString("altitude", ""),
                            flagCode = runCatching {
                                FlagCode.valueOf(o.optString("flagCode", FlagCode.IN.name))
                            }.getOrDefault(FlagCode.IN),
                            noteLine1 = o.optString("noteLine1", ""),
                            noteLine2 = o.optString("noteLine2", ""),
                            stampStyle = runCatching {
                                StampStyle.valueOf(o.optString("stampStyle", StampStyle.CLASSIC_CLEAN.name))
                            }.getOrDefault(StampStyle.CLASSIC_CLEAN),
                            mapTileType = runCatching {
                                MapTileType.valueOf(o.optString("mapTileType", MapTileType.HYBRID.name))
                            }.getOrDefault(MapTileType.HYBRID)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePresets(context: Context, presets: List<LocationPreset>) {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("badgeTitle", p.badgeTitle)
                    put("placeTitle", p.placeTitle)
                    put("address", p.address)
                    put("latitude", p.latitude)
                    put("longitude", p.longitude)
                    put("plusCode", p.plusCode)
                    put("altitude", p.altitude)
                    put("flagCode", p.flagCode.name)
                    put("noteLine1", p.noteLine1)
                    put("noteLine2", p.noteLine2)
                    put("stampStyle", p.stampStyle.name)
                    put("mapTileType", p.mapTileType.name)
                }
            )
        }
        prefs(context).edit().putString(KEY_PRESETS, arr.toString()).apply()
    }

    fun addPreset(context: Context, preset: LocationPreset): List<LocationPreset> {
        val updated = listOf(preset) + loadPresets(context).filterNot { it.id == preset.id }
        savePresets(context, updated)
        return updated
    }

    fun deletePreset(context: Context, id: String): List<LocationPreset> {
        val updated = loadPresets(context).filterNot { it.id == id }
        savePresets(context, updated)
        return updated
    }

    fun loadCounter(context: Context): CounterConfig {
        val p = prefs(context)
        val daily = p.getBoolean(KEY_COUNTER_DAILY, false)
        val savedDate = p.getString(KEY_COUNTER_DATE, "") ?: ""
        val today = todayKey()
        var num = p.getInt(KEY_COUNTER_NUM, 1).coerceAtLeast(1)
        if (daily && savedDate.isNotEmpty() && savedDate != today) {
            num = 1
            p.edit().putInt(KEY_COUNTER_NUM, 1).putString(KEY_COUNTER_DATE, today).apply()
        }
        return CounterConfig(
            enabled = p.getBoolean(KEY_COUNTER_ENABLED, false),
            prefix = p.getString(KEY_COUNTER_PREFIX, "Site Visit #") ?: "Site Visit #",
            nextNumber = num,
            dailyReset = daily
        )
    }

    fun saveCounter(context: Context, config: CounterConfig) {
        prefs(context).edit()
            .putBoolean(KEY_COUNTER_ENABLED, config.enabled)
            .putString(KEY_COUNTER_PREFIX, config.prefix)
            .putInt(KEY_COUNTER_NUM, config.nextNumber.coerceAtLeast(1))
            .putBoolean(KEY_COUNTER_DAILY, config.dailyReset)
            .putString(KEY_COUNTER_DATE, todayKey())
            .apply()
    }

    fun incrementCounterIfEnabled(context: Context): CounterConfig {
        val current = loadCounter(context)
        if (!current.enabled) return current
        val next = current.copy(nextNumber = current.nextNumber + 1)
        saveCounter(context, next)
        return next
    }

    fun isCameraDirectSave(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DIRECT_SAVE, false)

    fun setCameraDirectSave(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DIRECT_SAVE, enabled).apply()
    }

    fun savePreferredDefaults(context: Context, data: GeoStampData) {
        prefs(context).edit()
            .putString(KEY_LAST_STYLE, data.stampStyle.name)
            .putString(KEY_LAST_MAP_TYPE, data.mapTileType.name)
            .putString(KEY_LAST_BADGE, data.badgeTitle)
            .putString(KEY_LAST_POS, data.stampPosition.name)
            .putString(KEY_LAST_COORD_FMT, data.coordinateFormat.name)
            .putString(KEY_LAST_NOTE1, data.noteLine1)
            .apply()
    }

    fun loadPreferredStampBase(context: Context): GeoStampData {
        val p = prefs(context)
        val counter = loadCounter(context)
        val style = runCatching {
            StampStyle.valueOf(p.getString(KEY_LAST_STYLE, StampStyle.CLASSIC_CLEAN.name)!!)
        }.getOrDefault(StampStyle.CLASSIC_CLEAN)
        val mapType = runCatching {
            MapTileType.valueOf(p.getString(KEY_LAST_MAP_TYPE, MapTileType.HYBRID.name)!!)
        }.getOrDefault(MapTileType.HYBRID)
        val pos = runCatching {
            StampPosition.valueOf(p.getString(KEY_LAST_POS, StampPosition.BOTTOM.name)!!)
        }.getOrDefault(StampPosition.BOTTOM)
        val coordFmt = runCatching {
            CoordinateFormat.valueOf(p.getString(KEY_LAST_COORD_FMT, CoordinateFormat.DECIMAL.name)!!)
        }.getOrDefault(CoordinateFormat.DECIMAL)
        val badge = p.getString(KEY_LAST_BADGE, "GPS Map Camera") ?: "GPS Map Camera"
        val note1 = p.getString(KEY_LAST_NOTE1, "Captured by GPS Map Camera") ?: "Captured by GPS Map Camera"
        val includeDay = style != StampStyle.CLASSIC_GPS
        val now = System.currentTimeMillis()
        return GeoStampData(
            badgeTitle = badge,
            timestampMillis = now,
            includeDayOfWeek = includeDay,
            dateTimeText = formatClassicDate(now, includeDay),
            noteLine1 = note1,
            showPlusCode = style == StampStyle.CLASSIC_GPS,
            stampStyle = style,
            stampPosition = pos,
            coordinateFormat = coordFmt,
            mapTileType = mapType,
            counterEnabled = counter.enabled,
            counterPrefix = counter.prefix,
            counterNumber = counter.nextNumber
        )
    }
}
