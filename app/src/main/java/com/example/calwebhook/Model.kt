package com.example.calwebhook

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Ev(
    val title: String,
    val startMs: Long,
    val allDay: Boolean,
    val location: String?,
    val cal: String
)

class Vev {
    var uid = ""
    var start: Pair<Map<String, String>, String>? = null
    var summary: String? = null
    var loc: String? = null
    var rrule: String? = null
    var recId: Pair<Map<String, String>, String>? = null
    var cancelled = false
    val ex = mutableListOf<Pair<Map<String, String>, String>>()
}

private fun strs(a: JSONArray?): MutableList<String> {
    val out = mutableListOf<String>()
    if (a != null) for (i in 0 until a.length()) out.add(a.getString(i))
    return out
}

/** auto: 0 off, 1 = 30 min, 2 = 1 h, 3 = 3 h, 4 = 6 h, 5 = daily at dailyHour:dailyMin */
class Profile(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "New profile",
    var hook: String = "",
    var range: Int = 2,
    var devCals: MutableSet<String> = mutableSetOf(),
    var icsUrls: MutableList<String> = mutableListOf(),
    var icsOn: MutableSet<String> = mutableSetOf(),
    var auto: Int = 0,
    var dailyHour: Int = 8,
    var dailyMin: Int = 0,
    var editMode: Boolean = true,
    var jobId: Int = 0,
    var msgIds: MutableList<String> = mutableListOf(),
    var lastRun: Long = 0L,
    var lastStatus: String = ""
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("name", name)
        o.put("hook", hook)
        o.put("range", range)
        o.put("devCals", JSONArray(devCals.toList()))
        o.put("icsUrls", JSONArray(icsUrls))
        o.put("icsOn", JSONArray(icsOn.toList()))
        o.put("auto", auto)
        o.put("dailyHour", dailyHour)
        o.put("dailyMin", dailyMin)
        o.put("editMode", editMode)
        o.put("jobId", jobId)
        o.put("msgIds", JSONArray(msgIds))
        o.put("lastRun", lastRun)
        o.put("lastStatus", lastStatus)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", "Profile"),
            hook = o.optString("hook", ""),
            range = o.optInt("range", 2),
            devCals = strs(o.optJSONArray("devCals")).toMutableSet(),
            icsUrls = strs(o.optJSONArray("icsUrls")),
            icsOn = strs(o.optJSONArray("icsOn")).toMutableSet(),
            auto = o.optInt("auto", 0),
            dailyHour = o.optInt("dailyHour", 8),
            dailyMin = o.optInt("dailyMin", 0),
            editMode = o.optBoolean("editMode", true),
            jobId = o.optInt("jobId", 0),
            msgIds = strs(o.optJSONArray("msgIds")),
            lastRun = o.optLong("lastRun", 0L),
            lastStatus = o.optString("lastStatus", "")
        )
    }
}

class ProfileStore(ctx: Context) {
    private val prefs =
        ctx.applicationContext.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    private val legacy = ctx.applicationContext.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    companion object {
        private val LOCK = Any()
    }

    private fun load(): MutableList<Profile> {
        val a = try {
            JSONArray(prefs.getString("list", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }
        val out = mutableListOf<Profile>()
        for (i in 0 until a.length()) out.add(Profile.fromJson(a.getJSONObject(i)))
        return out
    }

    private fun save(l: List<Profile>) {
        val a = JSONArray()
        l.forEach { a.put(it.toJson()) }
        prefs.edit().putString("list", a.toString()).apply()
    }

    fun all(): List<Profile> = synchronized(LOCK) { load() }

    fun get(id: String): Profile? = synchronized(LOCK) { load().firstOrNull { it.id == id } }

    /** Re-reads the stored profile, applies [f], saves. Safe to call from the job and the UI. */
    fun mutate(id: String, f: (Profile) -> Unit): Profile? = synchronized(LOCK) {
        val l = load()
        val p = l.firstOrNull { it.id == id }
        if (p == null) {
            null
        } else {
            f(p)
            save(l)
            p
        }
    }

    fun add(p: Profile) {
        synchronized(LOCK) {
            if (p.jobId == 0) {
                val n = prefs.getInt("jobSeq", 1)
                p.jobId = n
                prefs.edit().putInt("jobSeq", n + 1).apply()
            }
            val l = load()
            l.add(p)
            save(l)
        }
    }

    fun remove(id: String) {
        synchronized(LOCK) {
            val l = load()
            l.removeAll { it.id == id }
            save(l)
        }
    }

    var activeId: String
        get() = prefs.getString("active", "") ?: ""
        set(v) {
            prefs.edit().putString("active", v).apply()
        }

    /** Makes sure a profile exists (importing the old single-profile settings) and returns the active id. */
    fun ensureActive(): String {
        var list = all()
        if (list.isEmpty()) {
            val p = Profile(name = "Main")
            p.hook = legacy.getString("hook", "") ?: ""
            p.range = legacy.getInt("range", 2)
            legacy.getStringSet("dev_sel", emptySet())?.let { p.devCals.addAll(it) }
            try {
                val a = JSONArray(legacy.getString("ics", "[]"))
                for (i in 0 until a.length()) p.icsUrls.add(a.getString(i))
            } catch (e: Exception) {
            }
            legacy.getStringSet("ics_on", emptySet())?.let { p.icsOn.addAll(it) }
            add(p)
            list = all()
        }
        val act = activeId
        if (list.none { it.id == act }) activeId = list[0].id
        return activeId
    }
}
