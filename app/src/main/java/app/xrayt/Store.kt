package app.xrayt

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class Store(ctx: Context) {
    companion object {
        const val SCHEMA_VERSION = 1
    }

    private val sp = ctx.applicationContext.getSharedPreferences("xray", Context.MODE_PRIVATE)

    fun loadSubs(): List<Subscription> {
        val raw = sp.getString("subs", "[]") ?: "[]"
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).mapNotNull { idx ->
                val obj = a.optJSONObject(idx) ?: return@mapNotNull null
                Subscription.fromJson(obj)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveSubs(l: List<Subscription>) {
        sp.edit()
            .putInt("schema_version", SCHEMA_VERSION)
            .putString("subs", JSONArray(l.map { it.toJson() }).toString())
            .apply()
    }

    var autoUpdates: Boolean
        get() = sp.getBoolean("autoUpdates", true)
        set(value) = sp.edit().putBoolean("autoUpdates", value).apply()

    var mode: AppMode
        get() = runCatching { AppMode.valueOf(sp.getString("mode", AppMode.BYPASS_SELECTED.name)!!) }
            .getOrDefault(AppMode.BYPASS_SELECTED)
        set(v) = sp.edit().putString("mode", v.name).apply()
    var apps: Set<String>
        get() = sp.getStringSet("apps", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("apps", v).apply()
    var activeSub: String?
        get() = sp.getString("activeSub", null)
        set(v) = sp.edit().putString("activeSub", v).apply()
    var activeIdx: Int
        get() = sp.getInt("activeIdx", 0)
        set(v) = sp.edit().putInt("activeIdx", v).apply()
    // A missing override follows the device theme.
    var darkTheme: Boolean?
        get() = if (sp.contains("darkTheme")) sp.getBoolean("darkTheme", false) else null
        set(value) {
            if (value == null) sp.edit().remove("darkTheme").apply()
            else sp.edit().putBoolean("darkTheme", value).apply()
        }

    var geoAuto: Boolean
        get() = sp.getBoolean("geoAuto", true)
        set(v) = sp.edit().putBoolean("geoAuto", v).apply()
    var geoUpdated: Long
        get() = sp.getLong("geoUpdated", 0)
        set(v) = sp.edit().putLong("geoUpdated", v).apply()

    fun observeGeoUpdated(onChanged: (Long) -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "geoUpdated") onChanged(geoUpdated)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        return { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}
