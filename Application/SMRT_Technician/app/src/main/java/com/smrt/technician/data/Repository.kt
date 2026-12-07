package com.smrt.technician.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed class LoginResult {
    data class Success(val user: User) : LoginResult()
    /** Correct credentials, but the account is SMRT Staff. */
    object StaffBlocked : LoginResult()
    object Invalid : LoginResult()
}

class SaveException(message: String) : Exception(message)

/** Everything the wizard sends on "Complete" (mirrors the /technician/save payload). */
class SaveRequest(
    val id: String?,
    val type: VehicleType,
    /** JPEG bytes of a freshly taken photo, or null to keep the stored one. */
    val plateJpeg: ByteArray?,
    val odometerJpeg: ByteArray?,
    val routeType: String,
    val tyres: Map<String, Double>,
    /** ESP32 tyres only: [r1..rN, avg]; N varies and the last value is the average. */
    val tyreReadings: Map<String, List<Double>>,
)

object Repository {

    private const val COLUMNS =
        "id, vehicle_type, plate_image_key, plate_text, odometer_image_key, odometer_text, " +
            "tyres_json, route_type, added_by, added_by_username, last_edited, tyre_readings_json"

    private fun JSONObject.str(name: String): String =
        if (isNull(name)) "" else optString(name, "")

    private fun JSONObject.toVehicle() = VehicleRow(
        id = str("id"),
        vehicleType = str("vehicle_type"),
        plateImageKey = str("plate_image_key"),
        plateText = str("plate_text"),
        odometerImageKey = str("odometer_image_key"),
        odometerText = str("odometer_text"),
        tyresJson = str("tyres_json"),
        routeType = str("route_type"),
        addedBy = str("added_by"),
        addedByUsername = str("added_by_username"),
        lastEdited = str("last_edited"),
        tyreReadingsJson = str("tyre_readings_json"),
    )

    // ------------------------------------------------------------------ auth

    fun login(username: String, password: String): LoginResult {
        val rows = NeonSql.query(
            "SELECT username, password, role, name FROM users WHERE username = \$1",
            listOf(username.trim()),
        )
        val row = rows.firstOrNull() ?: return LoginResult.Invalid
        if (row.str("password") != password) return LoginResult.Invalid
        val user = User(row.str("username"), row.str("role"), row.str("name"))
        return if (user.role == "technician") LoginResult.Success(user) else LoginResult.StaffBlocked
    }

    // -------------------------------------------------------------- vehicles

    /** "Today's Vehicle Inspections": only what this technician logged today, newest first. */
    fun todaysVehicles(username: String): List<VehicleRow> {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        return NeonSql.query(
            "SELECT $COLUMNS FROM vehicles WHERE added_by_username = \$1 AND last_edited LIKE \$2 " +
                "ORDER BY last_edited DESC",
            listOf(username, "$today%"),
        ).map { it.toVehicle() }
    }

    fun getVehicle(id: String): VehicleRow? =
        NeonSql.query("SELECT $COLUMNS FROM vehicles WHERE id = \$1", listOf(id))
            .firstOrNull()?.toVehicle()

    /** Loads a vehicle for editing; technicians may only open their own. */
    fun getOwnVehicle(id: String, user: User): VehicleRow {
        val row = getVehicle(id) ?: throw SaveException("Not found")
        if (row.addedByUsername != user.username) {
            throw SaveException("You can only view inspections you added yourself.")
        }
        return row
    }

    fun parseTyres(json: String): Map<String, Double> {
        if (json.isBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(json)
            o.keys().asSequence().mapNotNull { k ->
                o.optDouble(k).takeIf { !it.isNaN() }?.let { k to it }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun parseReadings(json: String): Map<String, List<Double>> {
        if (json.isBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(json)
            o.keys().asSequence().mapNotNull { k ->
                val arr = o.optJSONArray(k) ?: return@mapNotNull null
                if (arr.length() < 2) return@mapNotNull null
                k to List(arr.length()) { arr.getDouble(it) }
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** Port of _clean_tyre_readings(): keep ESP32 data only if it still matches the saved average. */
    private fun cleanReadings(
        raw: Map<String, List<Double>>,
        tyres: Map<String, Double>,
        type: VehicleType,
    ): Map<String, List<Double>> {
        val valid = type.allTyres.map { it.code }.toSet()
        val out = LinkedHashMap<String, List<Double>>()
        for ((code, vals) in raw) {
            if (code !in valid || vals.size < 2) continue
            if (vals.any { it.isNaN() || it.isInfinite() }) continue
            val saved = tyres[code] ?: continue
            if (kotlin.math.abs(saved - vals.last()) > 0.006) continue
            out[code] = vals
        }
        return out
    }

    fun save(req: SaveRequest, user: User): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        var routeType = req.routeType
        if (!req.type.hasRouteType) routeType = ""
        else if (routeType != "feeder" && routeType != "trunk") routeType = "feeder"

        val existing = req.id?.let {
            getVehicle(it) ?: throw SaveException("Record not found")
        }
        if (existing != null && existing.addedByUsername != user.username) {
            throw SaveException("You can only edit inspections you added yourself.")
        }

        val vid = req.id ?: UUID.randomUUID().toString()

        // Photos: a new capture is uploaded with a fresh key; otherwise keep the stored one.
        val replaced = mutableListOf<String>()
        fun resolveKey(kind: String, jpeg: ByteArray?, oldKey: String): String {
            if (jpeg == null) return oldKey
            val key = "vehicles/$vid/$kind-${UUID.randomUUID().toString().replace("-", "")}.jpg"
            S3Client.put(key, jpeg, "image/jpeg")
            if (oldKey.isNotBlank()) replaced += oldKey
            return key
        }
        val plateKey = resolveKey("plate", req.plateJpeg, existing?.plateImageKey.orEmpty())
        val odoKey = resolveKey("odometer", req.odometerJpeg, existing?.odometerImageKey.orEmpty())

        val tyresJson = JSONObject().apply { req.tyres.forEach { (k, v) -> put(k, v) } }.toString()
        val readingsJson = JSONObject().apply {
            cleanReadings(req.tyreReadings, req.tyres, req.type).forEach { (k, v) ->
                put(k, JSONArray(v))
            }
        }.toString()

        val params = listOf(
            vid, req.type.key, plateKey,
            existing?.plateText.orEmpty(),          // staff-entered text is preserved
            odoKey,
            existing?.odometerText.orEmpty(),
            tyresJson, routeType,
            existing?.addedBy?.ifBlank { null } ?: user.name,
            existing?.addedByUsername?.ifBlank { null } ?: user.username,
            now, readingsJson,
        )
        val updates = listOf(
            "vehicle_type", "plate_image_key", "plate_text", "odometer_image_key", "odometer_text",
            "tyres_json", "route_type", "added_by", "added_by_username", "last_edited",
            "tyre_readings_json",
        ).joinToString(", ") { "$it = EXCLUDED.$it" }

        NeonSql.query(
            "INSERT INTO vehicles ($COLUMNS) VALUES (" +
                (1..12).joinToString(", ") { "\$$it" } + ") ON CONFLICT (id) DO UPDATE SET $updates",
            params,
        )
        replaced.forEach { runCatching { S3Client.delete(it) } }
        imageCache.evictAll()
        return vid
    }

    fun delete(id: String, user: User) {
        val existing = getVehicle(id) ?: throw SaveException("Not found")
        if (existing.addedByUsername != user.username) {
            throw SaveException("You can only delete inspections you added yourself.")
        }
        NeonSql.query("DELETE FROM vehicles WHERE id = \$1", listOf(id))
        listOf(existing.plateImageKey, existing.odometerImageKey)
            .forEach { runCatching { S3Client.delete(it) } }
    }

    // ---------------------------------------------------------------- photos

    private val imageCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Downloads (and caches) a stored photo by its object key. Call off the main thread. */
    fun loadImage(key: String): Bitmap? {
        if (key.isBlank()) return null
        imageCache.get(key)?.let { return it }
        val bytes = S3Client.get(key)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 1280) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        imageCache.put(key, bmp)
        return bmp
    }
}
