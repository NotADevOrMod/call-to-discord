package com.example.calwebhook

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.text.DateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.concurrent.TimeUnit

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

fun labelFor(url: String): String {
    val m = Regex("/ical/([^/]+)/").find(url)
    if (m != null) {
        return try {
            URLDecoder.decode(m.groupValues[1], "UTF-8")
        } catch (e: Exception) {
            m.groupValues[1]
        }
    }
    return try {
        URL(url).host
    } catch (e: Exception) {
        url.take(30)
    }
}

/** level: 0 ok, 1 warning, 2 error */
class SyncResult(val text: String, val level: Int)

class Engine(private val ctx: Context) {

    private val store = ProfileStore(ctx)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val dayMap = mapOf(
        "MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY,
        "TH" to DayOfWeek.THURSDAY, "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY,
        "SU" to DayOfWeek.SUNDAY
    )

    // ---------- Public entry points ----------

    fun runSafe(p: Profile): SyncResult {
        return try {
            run(p)
        } catch (e: Exception) {
            val msg = "Failed: ${e.message}"
            store.mutate(p.id) {
                it.lastRun = System.currentTimeMillis()
                it.lastStatus = msg
            }
            SyncResult(msg, 2)
        }
    }

    fun run(p: Profile): SyncResult {
        val hook = p.hook.trim()
        if (!hook.startsWith("https://") || !hook.contains("/api/webhooks/")) {
            throw Exception("no valid webhook URL set")
        }
        val dev = ZoneId.systemDefault()
        val today = LocalDate.now(dev)
        val (a, b, label) = when (p.range) {
            0 -> Triple(today, today.plusDays(1), "Today")
            1 -> Triple(today.plusDays(1), today.plusDays(2), "Tomorrow")
            2 -> Triple(today, today.plusDays(7), "Next 7 days")
            else -> Triple(today, today.plusDays(30), "Next 30 days")
        }
        val startMs = a.atStartOfDay(dev).toInstant().toEpochMilli()
        val endMs = b.atStartOfDay(dev).toInstant().toEpochMilli()

        val warn = StringBuilder()
        val events = mutableListOf<Ev>()
        events += deviceEvents(p.devCals, startMs, endMs, dev)
        for (u in p.icsUrls.filter { it in p.icsOn }) {
            try {
                events += parseIcs(fetch(u), startMs, endMs, dev)
            } catch (e: Exception) {
                warn.append("\nCouldn't read ${labelFor(u)}: ${e.message}")
            }
        }

        val now = System.currentTimeMillis()
        val msgs = buildMessages(events, label, dev, if (p.editMode) now else null)

        val base = hook.substringBefore('?')
        val query = if (hook.contains('?')) hook.substringAfter('?') else ""
        fun msgUrl(id: String) =
            "$base/messages/$id" + (if (query.isNotEmpty()) "?$query" else "")

        val oldIds = if (p.editMode) p.msgIds.toList() else emptyList()
        val newIds = mutableListOf<String>()
        var first = true
        fun pause() {
            if (!first) Thread.sleep(700)
            first = false
        }

        for ((i, m) in msgs.withIndex()) {
            pause()
            if (i < oldIds.size) {
                val code = hookCall("PATCH", msgUrl(oldIds[i]), body(m)).first
                if (code == 404) {
                    newIds.add(create(hook, m))
                } else if (code !in 200..299) {
                    throw Exception("Discord returned $code")
                } else {
                    newIds.add(oldIds[i])
                }
            } else {
                newIds.add(create(hook, m))
            }
        }
        if (p.editMode) {
            for (j in msgs.size until oldIds.size) {
                pause()
                hookCall("DELETE", msgUrl(oldIds[j]), null)
            }
        }

        val text = (if (p.editMode && oldIds.isNotEmpty()) "Updated" else "Sent") +
            " ${events.size} event(s)." + warn
        store.mutate(p.id) {
            it.msgIds = if (p.editMode) newIds.filter { id -> id.isNotEmpty() }.toMutableList()
            else mutableListOf()
            it.lastRun = now
            it.lastStatus = text
        }
        return SyncResult(text, if (warn.isEmpty()) 0 else 1)
    }

    // ---------- Discord ----------

    private fun body(msg: String) = JSONObject()
        .put("content", msg)
        .put("allowed_mentions", JSONObject().put("parse", JSONArray()))
        .toString()

    private fun create(hook: String, msg: String): String {
        val sep = if (hook.contains("?")) "&" else "?"
        val (code, resp) = hookCall("POST", hook + sep + "wait=true", body(msg))
        if (code !in 200..299) throw Exception("Discord returned $code")
        return try {
            JSONObject(resp).optString("id", "")
        } catch (e: Exception) {
            ""
        }
    }

    private fun hookCall(method: String, url: String, json: String?): Pair<Int, String> {
        var r = rawCall(method, url, json)
        if (r.first == 429) {
            val wait = try {
                (JSONObject(r.second).optDouble("retry_after", 2.0) * 1000).toLong()
            } catch (e: Exception) {
                2000L
            }
            Thread.sleep(wait.coerceIn(500L, 10_000L))
            r = rawCall(method, url, json)
        }
        return r
    }

    private fun rawCall(method: String, url: String, json: String?): Pair<Int, String> {
        val rb = Request.Builder().url(url).header("User-Agent", "CalToDiscord/1.0")
        val reqBody = (json ?: "").toRequestBody(JSON_TYPE)
        when (method) {
            "POST" -> rb.post(reqBody)
            "PATCH" -> rb.patch(reqBody)
            "DELETE" -> rb.delete()
            else -> throw IllegalArgumentException(method)
        }
        return client.newCall(rb.build()).execute().use { r ->
            r.code to (r.body?.string() ?: "")
        }
    }

    // ---------- Message text ----------

    private fun buildMessages(
        events: List<Ev>, label: String, dev: ZoneId, updated: Long?
    ): List<String> {
        val head = "📅 **$label**" +
            (if (updated != null) " · updated <t:${updated / 1000}:R>" else "")
        if (events.isEmpty()) return listOf("$head\nNo events.")
        val multi = events.map { it.cal }.distinct().size > 1
        val fmt = DateTimeFormatter.ofPattern("EEEE d MMM")
        val lines = mutableListOf(head)
        var last: LocalDate? = null
        for (e in events.sortedBy { it.startMs }) {
            val day = Instant.ofEpochMilli(e.startMs).atZone(dev).toLocalDate()
            if (day != last) {
                lines.add("\n**${day.format(fmt)}**")
                last = day
            }
            val t = if (e.allDay) "All day" else "<t:${e.startMs / 1000}:t>"
            var line = "• $t - ${e.title}"
            if (e.location != null) line += " 📍${e.location}"
            if (multi) line += " _(${e.cal})_"
            lines.add(line.take(500))
        }
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (l in lines) {
            if (sb.length + l.length + 1 > 1900) {
                out.add(sb.toString())
                sb.clear()
            }
            sb.append(l).append('\n')
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    // ---------- Phone calendars ----------

    private fun deviceEvents(ids: Set<String>, startMs: Long, endMs: Long, dev: ZoneId): List<Ev> {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR)
            != PackageManager.PERMISSION_GRANTED
        ) return emptyList()
        val idList = ids.mapNotNull { it.toLongOrNull() }
        if (idList.isEmpty()) return emptyList()

        val names = HashMap<Long, String>()
        ctx.contentResolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME),
            null, null, null
        )?.use { cur ->
            while (cur.moveToNext()) names[cur.getLong(0)] = cur.getString(1) ?: "Calendar"
        }

        val day = 86_400_000L
        val b = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, startMs - day)
        ContentUris.appendId(b, endMs + day)
        val out = mutableListOf<Ev>()
        ctx.contentResolver.query(
            b.build(),
            arrayOf(
                Instances.TITLE, Instances.BEGIN, Instances.ALL_DAY,
                Instances.EVENT_LOCATION, Instances.CALENDAR_ID
            ),
            "${Instances.CALENDAR_ID} IN (${idList.joinToString(",")})",
            null,
            "${Instances.BEGIN} ASC"
        )?.use { cur ->
            while (cur.moveToNext()) {
                val allDay = cur.getInt(2) == 1
                var begin = cur.getLong(1)
                if (allDay) {
                    val d = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                    begin = d.atStartOfDay(dev).toInstant().toEpochMilli()
                }
                if (begin < startMs || begin >= endMs) continue
                out.add(
                    Ev(
                        cur.getString(0)?.ifBlank { null } ?: "(no title)",
                        begin, allDay,
                        cur.getString(3)?.ifBlank { null },
                        names[cur.getLong(4)] ?: "Calendar"
                    )
                )
            }
        }
        return out
    }

    // ---------- Calendar links (ICS) ----------

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "CalToDiscord/1.0")
        if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun unescape(s: String) =
        s.replace("\\n", " ").replace("\\N", " ").replace("\\,", ",")
            .replace("\\;", ";").replace("\\\\", "\\")

    private fun parseDt(p: Map<String, String>, v: String, dev: ZoneId): Pair<ZonedDateTime, Boolean> {
        if (p["VALUE"] == "DATE" || v.length == 8) {
            val d = LocalDate.parse(v.take(8), DateTimeFormatter.BASIC_ISO_DATE)
            return d.atStartOfDay(dev) to true
        }
        val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        return if (v.endsWith("Z")) {
            LocalDateTime.parse(v.dropLast(1), fmt).atZone(ZoneOffset.UTC) to false
        } else {
            val z = p["TZID"]?.let {
                try {
                    ZoneId.of(it)
                } catch (e: Exception) {
                    null
                }
            } ?: dev
            LocalDateTime.parse(v, fmt).atZone(z) to false
        }
    }

    private fun parseIcs(text: String, startMs: Long, endMs: Long, dev: ZoneId): List<Ev> {
        val lines = text.replace("\r\n", "\n").replace("\r", "\n")
            .replace(Regex("\n[ \t]"), "").split("\n")
        var calName = "Calendar"
        val evs = mutableListOf<Vev>()
        var cur: Vev? = null

        for (raw in lines) {
            if (raw == "BEGIN:VEVENT") { cur = Vev(); continue }
            if (raw == "END:VEVENT") { cur?.let { evs.add(it) }; cur = null; continue }
            val i = raw.indexOf(':')
            if (i < 0) continue
            val head = raw.substring(0, i)
            val value = raw.substring(i + 1)
            val parts = head.split(';')
            val name = parts[0].uppercase()
            val params = parts.drop(1).mapNotNull {
                val k = it.indexOf('=')
                if (k > 0) it.substring(0, k).uppercase() to it.substring(k + 1).trim('"') else null
            }.toMap()
            val e = cur
            if (e == null) {
                if (name == "X-WR-CALNAME") calName = unescape(value)
                continue
            }
            when (name) {
                "UID" -> e.uid = value
                "DTSTART" -> e.start = params to value
                "SUMMARY" -> e.summary = unescape(value)
                "LOCATION" -> e.loc = unescape(value)
                "RRULE" -> e.rrule = value
                "EXDATE" -> value.split(',').forEach { e.ex.add(params to it) }
                "RECURRENCE-ID" -> e.recId = params to value
                "STATUS" -> if (value.uppercase() == "CANCELLED") e.cancelled = true
            }
        }

        val overrides = HashSet<String>()
        for (e in evs) {
            val r = e.recId ?: continue
            try {
                overrides.add(e.uid + "|" + parseDt(r.first, r.second, dev).first.toInstant().toEpochMilli())
            } catch (ex: Exception) { }
        }

        val out = mutableListOf<Ev>()
        for (e in evs) {
            if (e.cancelled || e.start == null) continue
            try {
                out += expand(e, calName, startMs, endMs, dev, overrides)
            } catch (ex: Exception) { }
        }
        return out
    }

    private fun expand(
        e: Vev, cal: String, startMs: Long, endMs: Long, dev: ZoneId, overrides: Set<String>
    ): List<Ev> {
        val st = e.start!!
        val (s, allDay) = parseDt(st.first, st.second, dev)
        val title = e.summary?.ifBlank { null } ?: "(no title)"
        val loc = e.loc?.ifBlank { null }
        fun mk(z: ZonedDateTime) = Ev(title, z.toInstant().toEpochMilli(), allDay, loc, cal)

        val rule = e.rrule
        if (rule == null) {
            val ms = s.toInstant().toEpochMilli()
            return if (ms in startMs until endMs) listOf(mk(s)) else emptyList()
        }

        val r = rule.split(';').mapNotNull {
            val k = it.indexOf('=')
            if (k > 0) it.substring(0, k) to it.substring(k + 1) else null
        }.toMap()
        val freq = r["FREQ"]
        val interval = r["INTERVAL"]?.toIntOrNull() ?: 1
        val until = r["UNTIL"]?.let {
            try {
                parseDt(emptyMap(), it, dev).first
            } catch (ex: Exception) {
                null
            }
        }
        val byDay = r["BYDAY"]?.split(',')?.mapNotNull { dayMap[it.takeLast(2)] }?.toSet()
        val exSet = e.ex.mapNotNull {
            try {
                parseDt(it.first, it.second, dev).first.toInstant().toEpochMilli()
            } catch (ex: Exception) {
                null
            }
        }.toSet()

        val zone = s.zone
        val startDate = s.toLocalDate()
        val from = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate().minusDays(1)
        val to = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate().plusDays(1)
        val res = mutableListOf<Ev>()
        var d = if (from.isAfter(startDate)) from else startDate

        while (!d.isAfter(to)) {
            val days = ChronoUnit.DAYS.between(startDate, d)
            val ok = when (freq) {
                "DAILY" -> days % interval == 0L
                "WEEKLY" -> {
                    val wk = ChronoUnit.WEEKS.between(
                        startDate.with(DayOfWeek.MONDAY), d.with(DayOfWeek.MONDAY)
                    )
                    wk % interval == 0L && d.dayOfWeek in (byDay ?: setOf(startDate.dayOfWeek))
                }
                "MONTHLY" -> {
                    val m = ChronoUnit.MONTHS.between(startDate.withDayOfMonth(1), d.withDayOfMonth(1))
                    m % interval == 0L && d.dayOfMonth == startDate.dayOfMonth
                }
                "YEARLY" ->
                    (d.year - startDate.year) % interval == 0 &&
                        d.month == startDate.month && d.dayOfMonth == startDate.dayOfMonth
                else -> false
            }
            if (ok) {
                val occ = ZonedDateTime.of(d, s.toLocalTime(), zone)
                val ms = occ.toInstant().toEpochMilli()
                val pastUntil = until != null && occ.isAfter(until)
                if (!pastUntil && ms in startMs until endMs && ms !in exSet &&
                    (e.uid + "|" + ms) !in overrides
                ) {
                    res.add(mk(occ))
                }
            }
            d = d.plusDays(1)
        }
        return res
    }
}

fun formatTime(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))
