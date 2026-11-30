package com.smrt.technician.data

import android.content.Context
import android.content.SharedPreferences

/** Replaces the Flask session cookie + the browser's localStorage. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("smrt_prefs", Context.MODE_PRIVATE)

    var user: User?
        get() {
            val u = sp.getString("username", null) ?: return null
            return User(u, sp.getString("role", "technician") ?: "technician", sp.getString("name", u) ?: u)
        }
        set(value) {
            sp.edit().apply {
                if (value == null) {
                    remove("username"); remove("role"); remove("name")
                } else {
                    putString("username", value.username)
                    putString("role", value.role)
                    putString("name", value.name)
                }
            }.apply()
        }

    /** ESP32 gauge chosen on the home screen, remembered on this phone. */
    var device: String
        get() = sp.getString("smrt_device", "") ?: ""
        set(value) = sp.edit().putString("smrt_device", value).apply()

    /** "relative" or "exact" (the Relative Time / Exact Time toggle). */
    var exactTime: Boolean
        get() = sp.getString("smrt_time_format", "relative") == "exact"
        set(value) = sp.edit().putString("smrt_time_format", if (value) "exact" else "relative").apply()
}
