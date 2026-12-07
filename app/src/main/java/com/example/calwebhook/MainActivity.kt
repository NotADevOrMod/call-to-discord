package com.example.calwebhook

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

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

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var webhookIn: EditText
    private lateinit var rangeSpin: Spinner
    private lateinit var devBox: LinearLayout
    private lateinit var icsBox: LinearLayout
    private lateinit var icsIn: EditText
    private lateinit var status: TextView
    private lateinit var grantBtn: Button

    private val ranges = listOf("Today", "Tomorrow", "Next 7 days", "Next 30 days")
    private val dayMap = mapOf(
        "MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY,
        "TH" to DayOfWeek.THURSDAY, "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY,
        "SU" to DayOfWeek.SUNDAY
    )

    // ---------- UI ----------

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun heading(t: String, size: Float = 16f) = TextView(this).apply {
        text = t
        textSize = size
        setPadding(0, dp(18), 0, dp(6))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("cfg", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(28))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(heading("Calendar to Discord", 24f))

        root.addView(heading("Discord webhook URL"))
        webhookIn = EditText(this).apply {
            hint = "https://discord.com/api/webhooks/..."
            setText(prefs.getString("hook", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        root.addView(webhookIn)

        root.addView(heading("Range to send"))
        rangeSpin = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                ranges
            )
            setSelection(prefs.getInt("range", 2))
        }
        root.addView(rangeSpin)

        root.addView(heading("Phone calendars (Samsung, Google accounts synced to this phone)"))
        grantBtn = Button(this).apply {
            text = "Allow calendar access"
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1)
            }
        }
        root.addView(grantBtn)
        devBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(devBox)

        root.addView(heading("Calendar links (.ics / Google secret iCal address)"))
        icsIn = EditText(this).apply {
            hint = "Paste link, then tap Add"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
        }
        root.addView(icsIn)
        root.addView(Button(this).apply {
            text = "Add link"
            setOnClickListener { addIcs() }
        })
        icsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(icsBox)

        root.addView(Button(this).apply {
            text = "Send to Discord"
            textSize = 18f
            setOnClickListener { send() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(24) })

        status = TextView(this).apply { setPadding(0, dp(12), 0, 0) }
        root.addView(status)

        refreshDev()
        refreshIcs()
    }

    override fun onPause() {
        super.onPause()
        saveBasics()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshDev()
    }

    private fun saveBasics() {
        prefs.edit()
            .putString("hook", webhookIn.text.toString().trim())
            .putInt("range", rangeSpin.selectedItemPosition)
            .apply()
    }

    private fun hasCal() =
        checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun toggle(key: String, v: String, on: Boolean) {
        val s = HashSet(prefs.getStringSet(key, emptySet())!!)
        if (on) s.add(v) else s.remove(v)
        prefs.edit().putStringSet(key, s).apply()
    }

    // ---------- Phone calendars ----------

    private fun refreshDev() {
        devBox.removeAllViews()
        val ok = hasCal()
        grantBtn.visibility = if (ok) View.GONE else View.VISIBLE
        if (!ok) return
        val sel = prefs.getStringSet("dev_sel", emptySet())!!
        contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME),
            null, null,
            "${Calendars.ACCOUNT_NAME}, ${Calendars.CALENDAR_DISPLAY_NAME}"
        )?.use { cur ->
            while (cur.moveToNext()) {
                val cid = cur.getLong(0).toString()
                val name = cur.getString(1) ?: "?"
                val acc = cur.getString(2) ?: ""
                devBox.addView(CheckBox(this).apply {
                    text = "$name\n$acc"
                    isChecked = cid in sel
                    setOnCheckedChangeListener { _, on -> toggle("dev_sel", cid, on) }
                })
            }
        }
    }

    private fun deviceEvents(startMs: Long, endMs: Long, dev: ZoneId): List<Ev> {
        if (!hasCal()) return emptyList()
        val ids = prefs.getStringSet("dev_sel", emptySet())!!.mapNotNull { it.toLongOrNull() }
        if (ids.isEmpty()) return emptyList()

        // calendar names
        val names = HashMap<Long, String>()
        contentResolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME), null, null, null
        )?.use { cur ->
            while (cur.moveToNext()) names[cur.getLong(0)] = cur.getString(1) ?: "Calendar"
        }

        val day = 86_400_000L
        val b = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, startMs - day)
        ContentUris.appendId(b, endMs + day)
        val out = mutableListOf<Ev>()
        contentResolver.query(
            b.build(),
            arrayOf(Instances.TITLE, Instances.BEGIN, Instances.ALL_DAY, Instances.EVENT_LOCATION, Instances.CALENDAR_ID),
            "${Instances.CALENDAR_ID} IN (${ids.joinToString(",")})",
            null,
            "${Instances.BEGIN} ASC"
        )?.use { cur ->
            while (cur.moveToNext()) {
                val allDay = cur.getInt(2) == 1
                var begin = cur.getLong(1)
                if (allDay) {
                    // all-day instances are stored as UTC midnight; map to local midnight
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

    private fun icsUrls(): MutableList<String> {
        val a = JSONArray(prefs.getString("ics", "[]"))
        return MutableList(a.length()) { a.getString(it) }
    }

    private fun saveIcs(l: List<String>) {
        prefs.edit().putString("ics", JSONArray(l).toString()).apply()
    }

    private fun labelFor(url: String): String {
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

    private fun addIcs() {
        var u = icsIn.text.toString().trim().replaceFirst("webcal://", "https://")
        if (!u.startsWith("https://")) {
            Toast.makeText(this, "Link must start with https:// or webcal://", Toast.LENGTH_SHORT).show()
            return
        }
        val l = icsUrls()
        if (u !in l) l.add(u)
        saveIcs(l)
        toggle("ics_on", u, true)
        icsIn.setText("")
        refreshIcs()
    }

    private fun refreshIcs() {
        icsBox.removeAllViews()
        val on = prefs.getStringSet("ics_on", emptySet())!!
        for (u in icsUrls()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(CheckBox(this).apply {
                text = labelFor(u)
                isChecked = u in on
                setOnCheckedChangeListener { _, v -> toggle("ics_on", u, v) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "Remove"
                setOnClickListener {
                    val l = icsUrls()
                    l.remove(u)
                    saveIcs(l)
                    toggle("ics_on", u, false)
                    refreshIcs()
                }
            })
            icsBox.addView(row)
        }
    }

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

        // instances that were edited individually replace the matching generated one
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

    // ---------- Message + send ----------

    private fun buildMessages(events: List<Ev>, label: String, dev: ZoneId): List<String> {
        if (events.isEmpty()) return listOf("📅 **$label**\nNo events.")
        val multi = events.map { it.cal }.distinct().size > 1
        val fmt = DateTimeFormatter.ofPattern("EEEE d MMM")
        val lines = mutableListOf("📅 **$label**")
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

    private fun post(hook: String, msg: String) {
        val c = URL(hook).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.doOutput = true
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("User-Agent", "CalToDiscord/1.0")
        val body = JSONObject()
            .put("content", msg)
            .put("allowed_mentions", JSONObject().put("parse", JSONArray()))
            .toString()
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) throw Exception("Discord returned $code")
    }

    private fun ui(msg: String) = runOnUiThread { status.text = msg }

    private fun send() {
        saveBasics()
        val hook = webhookIn.text.toString().trim()
        if (!hook.startsWith("https://") || !hook.contains("/api/webhooks/")) {
            Toast.makeText(this, "Enter a valid Discord webhook URL", Toast.LENGTH_SHORT).show()
            return
        }
        val dev = ZoneId.systemDefault()
        val today = LocalDate.now(dev)
        val pos = rangeSpin.selectedItemPosition
        val (a, b, label) = when (pos) {
            0 -> Triple(today, today.plusDays(1), "Today")
            1 -> Triple(today.plusDays(1), today.plusDays(2), "Tomorrow")
            2 -> Triple(today, today.plusDays(7), "Next 7 days")
            else -> Triple(today, today.plusDays(30), "Next 30 days")
        }
        val startMs = a.atStartOfDay(dev).toInstant().toEpochMilli()
        val endMs = b.atStartOfDay(dev).toInstant().toEpochMilli()
        val on = prefs.getStringSet("ics_on", emptySet())!!
        val urls = icsUrls().filter { it in on }

        status.text = "Sending..."
        Thread {
            try {
                val warn = StringBuilder()
                val events = mutableListOf<Ev>()
                events += deviceEvents(startMs, endMs, dev)
                for (u in urls) {
                    try {
                        events += parseIcs(fetch(u), startMs, endMs, dev)
                    } catch (e: Exception) {
                        warn.append("\nCouldn't read ${labelFor(u)}: ${e.message}")
                    }
                }
                val msgs = buildMessages(events, label, dev)
                msgs.forEachIndexed { i, m ->
                    if (i > 0) Thread.sleep(700)
                    post(hook, m)
                }
                ui("Sent ${events.size} event(s).$warn")
            } catch (e: Exception) {
                ui("Failed: ${e.message}")
            }
        }.start()
    }
}
