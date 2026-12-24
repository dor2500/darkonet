package com.dorp.darkonet

import android.content.Context
import androidx.core.content.edit
import com.dorp.darkonet.check.NetworkId
import com.dorp.darkonet.check.Security
import org.json.JSONArray
import org.json.JSONObject

enum class Entry { PASSED, APPROVED, HELD, DENIED }

data class Stamp(val ssid: String?, val security: Security, val entry: Entry, val time: Long, val note: String)

/** Everything the app remembers. It stays in private preferences and is excluded from backups. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("darkonet", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit { putBoolean("enabled", value) }

    var stamps: List<Stamp>
        get() = runCatching {
            val a = JSONArray(prefs.getString("stamps", "[]"))
            List(a.length()) { i ->
                val o = a.getJSONObject(i)
                Stamp(
                    o.optString("ssid").ifEmpty { null }, Security.valueOf(o.getString("security")),
                    Entry.valueOf(o.getString("entry")), o.getLong("time"), o.optString("note"),
                )
            }
        }.getOrDefault(emptyList())
        private set(value) = prefs.edit {
            putString("stamps", JSONArray(value.map {
                JSONObject().put("ssid", it.ssid.orEmpty()).put("security", it.security.name)
                    .put("entry", it.entry.name).put("time", it.time).put("note", it.note)
            }).toString())
        }

    /** @param sameVisit replaces the last stamp, so a network that was held and then approved shows up once */
    fun add(stamp: Stamp, sameVisit: Boolean) {
        stamps = (listOf(stamp) + stamps.drop(if (sameVisit) 1 else 0)).take(MAX_STAMPS)
        // Only networks that got in teach us what this name normally looks like.
        if (stamp.ssid != null && stamp.entry <= Entry.APPROVED) {
            prefs.edit { putString("seen:${stamp.ssid}", stamp.security.name) }
        }
    }

    fun securityBefore(ssid: String?): Security? =
        ssid?.let { prefs.getString("seen:$it", null) }?.let { runCatching { Security.valueOf(it) }.getOrNull() }

    fun clearHistory() = prefs.edit {
        prefs.all.keys.filter { it == "stamps" || it.startsWith("seen:") }.forEach { remove(it) }
    }

    val trusted: Set<String> get() = prefs.getStringSet("trusted", emptySet()).orEmpty()

    /** Only password-protected networks can be trusted: anyone can copy the name of an open one. */
    fun canTrust(id: NetworkId) = id.ssid != null && id.security.isProtected
    fun isTrusted(id: NetworkId) = canTrust(id) && id.ssid in trusted
    fun setTrusted(ssid: String, on: Boolean) =
        prefs.edit { putStringSet("trusted", if (on) trusted + ssid else trusted - ssid) }

    private companion object {
        const val MAX_STAMPS = 100
    }
}
