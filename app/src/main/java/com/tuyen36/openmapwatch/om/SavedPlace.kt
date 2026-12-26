package com.tuyen36.openmapwatch.om

import android.content.Context
import app.organicmaps.sdk.bookmarks.data.MapObject
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Một vị trí người dùng đã lưu (đánh dấu ★). */
data class SavedPlace(
    val id: String,
    val title: String,
    val subtitle: String,
    val lat: Double,
    val lon: Double,
    val createdAt: Long,
) {
    val coordinates: String
        get() = formatCoordinates(lat, lon)

    val displayTitle: String
        get() = title.trim().ifBlank { coordinates }

    /** Dòng mô tả thêm (loại địa điểm/địa chỉ) không trùng với toạ độ. */
    val details: String
        get() = buildList {
            val extra = subtitle.trim()
            if (extra.isNotBlank() && !extra.contains(coordinates)) add(extra)
            add(coordinates)
        }.joinToString(" • ")

    fun toMapObject(): MapObject =
        MapObject.createMapObject(MapObject.POI, displayTitle, subtitle, lat, lon)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("subtitle", subtitle)
        .put("lat", lat)
        .put("lon", lon)
        .put("createdAt", createdAt)

    companion object {
        private const val COORD_EPSILON = 2e-5 // ~2 m: cùng một điểm nhấn giữ không bị lưu trùng.

        fun formatCoordinates(lat: Double, lon: Double): String =
            String.format(Locale.US, "%.5f, %.5f", lat, lon)

        fun fromMapObject(place: MapObject): SavedPlace {
            val title = place.title.orEmpty().trim()
            val subtitle = listOf(place.subtitle.orEmpty(), place.address.orEmpty())
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" • ")
            return SavedPlace(
                id = UUID.randomUUID().toString(),
                title = title,
                subtitle = subtitle,
                lat = place.lat,
                lon = place.lon,
                createdAt = System.currentTimeMillis(),
            )
        }

        fun fromJson(obj: JSONObject): SavedPlace? {
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            return SavedPlace(
                id = id,
                title = obj.optString("title"),
                subtitle = obj.optString("subtitle"),
                lat = lat,
                lon = lon,
                createdAt = obj.optLong("createdAt", 0L),
            )
        }

        fun sameLocation(a: SavedPlace, lat: Double, lon: Double): Boolean =
            abs(a.lat - lat) <= COORD_EPSILON && abs(a.lon - lon) <= COORD_EPSILON
    }
}

/** Lưu danh sách vị trí đã đánh dấu ★ vào SharedPreferences (JSON), mới nhất ở đầu danh sách. */
class SavedPlacesStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val items = mutableListOf<SavedPlace>()

    init {
        load()
    }

    fun all(): List<SavedPlace> = items.toList()

    fun findNear(lat: Double, lon: Double): SavedPlace? =
        items.firstOrNull { SavedPlace.sameLocation(it, lat, lon) }

    /** Lưu địa điểm; nếu toạ độ đã có trong danh sách thì trả về mục đã lưu (không tạo trùng). */
    fun add(place: MapObject): SavedPlace {
        findNear(place.lat, place.lon)?.let { return it }
        val saved = SavedPlace.fromMapObject(place)
        items.add(0, saved)
        persist()
        return saved
    }

    fun remove(id: String): SavedPlace? {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return null
        val removed = items.removeAt(index)
        persist()
        return removed
    }

    private fun load() {
        items.clear()
        val raw = prefs.getString(KEY_PLACES, null) ?: return
        try {
            val array = JSONArray(raw)
            val seen = mutableSetOf<String>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val saved = SavedPlace.fromJson(obj) ?: continue
                if (!seen.add(saved.id)) continue
                items.add(saved)
            }
            items.sortByDescending { it.createdAt }
        } catch (_: JSONException) {
            items.clear()
            prefs.edit().remove(KEY_PLACES).apply()
        }
    }

    private fun persist() {
        val array = JSONArray()
        for (item in items) array.put(item.toJson())
        prefs.edit().putString(KEY_PLACES, array.toString()).apply()
    }

    private companion object {
        const val PREFS_NAME = "openmapwatch_saved_places"
        const val KEY_PLACES = "places_json"
    }
}
