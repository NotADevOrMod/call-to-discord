package com.example.calwebhook

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.CalendarContract.Calendars
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var store: ProfileStore
    private var cur = ""

    private lateinit var profileRow: LinearLayout
    private lateinit var webhookIn: EditText
    private lateinit var devBox: LinearLayout
    private lateinit var icsBox: LinearLayout
    private lateinit var icsIn: EditText
    private lateinit var status: TextView
    private lateinit var grantBtn: Button
    private lateinit var timeBtn: Button
    private lateinit var autoInfo: TextView
    private lateinit var rangeG: ChipGroup
    private lateinit var autoG: ChipGroup
    private lateinit var modeG: ChipGroup

    private val BG = Color.parseColor("#1E1F22")
    private val CARD = Color.parseColor("#2B2D31")
    private val FIELD = Color.parseColor("#1E1F22")
    private val STROKE = Color.parseColor("#3F4147")
    private val TXT = Color.parseColor("#F2F3F5")
    private val SUB = Color.parseColor("#B5BAC1")
    private val ACCENT = Color.parseColor("#5865F2")
    private val OK = Color.parseColor("#3BA55D")
    private val WARN = Color.parseColor("#FAA61A")
    private val ERR = Color.parseColor("#ED4245")
    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    // ---------- Styling helpers ----------

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun lp(top: Int = 0) =
        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(top) }

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun ripple(fill: Int, radiusDp: Int, stroke: Int? = null) = RippleDrawable(
        ColorStateList.valueOf(0x33FFFFFF),
        rounded(fill, radiusDp, stroke),
        rounded(Color.WHITE, radiusDp)
    )

    private fun card(title: String, hint: String? = null): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 16)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        c.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(TXT)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, if (hint == null) dp(8) else 0)
        })
        if (hint != null) {
            c.addView(TextView(this).apply {
                text = hint
                textSize = 12.5f
                setTextColor(SUB)
                setPadding(0, dp(2), 0, dp(10))
            })
        }
        return c
    }

    private fun styleInput(e: EditText): EditText = e.apply {
        setTextColor(TXT)
        setHintTextColor(Color.parseColor("#80848E"))
        textSize = 14f
        background = rounded(FIELD, 10, STROKE)
        setPadding(dp(12), dp(11), dp(12), dp(11))
        setSingleLine(true)
    }

    private fun primaryBtn(t: String, size: Float = 15f): Button = Button(this).apply {
        text = t
        textSize = size
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        stateListAnimator = null
        background = ripple(ACCENT, 12)
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(18), dp(12), dp(18), dp(12))
    }

    private fun ghostBtn(t: String): Button = Button(this).apply {
        text = t
        textSize = 13.5f
        isAllCaps = false
        setTextColor(TXT)
        stateListAnimator = null
        background = ripple(Color.TRANSPARENT, 12, STROKE)
        minHeight = 0
        minimumHeight = 0
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun styleCheck(cb: CheckBox) {
        cb.setTextColor(TXT)
        cb.buttonTintList = ColorStateList.valueOf(ACCENT)
    }

    private fun twoLine(a: String, b: String): CharSequence {
        val sb = SpannableStringBuilder(a)
        if (b.isNotBlank()) {
            val start = sb.length
            sb.append("\n").append(b)
            sb.setSpan(ForegroundColorSpan(SUB), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(0.82f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    /** A group of single-select chips laid out in rows of [perRow]. */
    private inner class ChipGroup(
        private val labels: List<String>,
        private val perRow: Int,
        private val onPick: (Int) -> Unit
    ) {
        private val views = mutableListOf<TextView>()

        var sel: Int = 0
            set(v) {
                field = v
                style()
            }

        fun build(): LinearLayout {
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            var row = LinearLayout(this@MainActivity)
            labels.forEachIndexed { i, label ->
                if (i % perRow == 0) {
                    row = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                    }
                    col.addView(row, lp(if (i == 0) 0 else 6))
                }
                val t = TextView(this@MainActivity).apply {
                    text = label
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(11), 0, dp(11))
                    setOnClickListener {
                        sel = i
                        onPick(i)
                    }
                }
                views.add(t)
                row.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (i % perRow > 0) leftMargin = dp(6)
                })
            }
            val rem = labels.size % perRow
            if (rem != 0) {
                repeat(perRow - rem) {
                    row.addView(
                        View(this@MainActivity),
                        LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(6) }
                    )
                }
            }
            style()
            return col
        }

        private fun style() {
            views.forEachIndexed { i, t ->
                val on = i == sel
                t.background = ripple(if (on) ACCENT else FIELD, 10, if (on) ACCENT else STROKE)
                t.setTextColor(if (on) Color.WHITE else SUB)
            }
        }
    }

    // ---------- Lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProfileStore(this)
        cur = store.ensureActive()
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
            addView(root)
        })

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(ACCENT, 20)
            setPadding(dp(20), dp(22), dp(20), dp(22))
        }
        header.addView(TextView(this).apply {
            text = "Calendar \u2192 Discord"
            textSize = 24f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        })
        header.addView(TextView(this).apply {
            text = "Pick your calendars and post your schedule to a channel."
            textSize = 13.5f
            setTextColor(Color.parseColor("#E0E3FF"))
            setPadding(0, dp(4), 0, 0)
        })
        root.addView(header, lp(0))

        // Profiles
        val profCard = card("Profile", "Each profile has its own webhook, calendars and schedule")
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        profileRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hs.addView(profileRow)
        profCard.addView(hs, lp(0))
        val profBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        profBtns.addView(ghostBtn("Rename").apply {
            setOnClickListener { renameProfile() }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        profBtns.addView(ghostBtn("Delete").apply {
            setOnClickListener { deleteProfile() }
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(8) })
        profCard.addView(profBtns, lp(10))
        root.addView(profCard, lp(14))

        // Webhook
        val hookCard = card("Discord webhook", "Channel settings \u2192 Integrations \u2192 Webhooks")
        webhookIn = styleInput(EditText(this)).apply {
            hint = "https://discord.com/api/webhooks/..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        hookCard.addView(webhookIn, lp(0))
        root.addView(hookCard, lp(12))

        // Range
        val rangeCard = card("What to send")
        rangeG = ChipGroup(listOf("Today", "Tomorrow", "7 days", "30 days"), 4) { i ->
            store.mutate(cur) { it.range = i }
        }
        rangeCard.addView(rangeG.build(), lp(0))
        root.addView(rangeCard, lp(12))

        // Phone calendars
        val devCard = card("Phone calendars", "Samsung calendars and any Google account synced to this phone")
        grantBtn = primaryBtn("Allow calendar access", 14f).apply {
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1)
            }
        }
        devCard.addView(grantBtn, lp(0))
        devBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        devCard.addView(devBox, lp(0))
        root.addView(devCard, lp(12))

        // Links
        val icsCard = card("Calendar links", "Google Calendar \u2192 settings \u2192 Secret address in iCal format")
        icsIn = styleInput(EditText(this)).apply {
            hint = "Paste link"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addRow.addView(icsIn, LinearLayout.LayoutParams(0, WRAP, 1f))
        addRow.addView(primaryBtn("Add", 14f).apply {
            setOnClickListener { addIcs() }
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8) })
        icsCard.addView(addRow, lp(0))
        icsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        icsCard.addView(icsBox, lp(6))
        root.addView(icsCard, lp(12))

        // Auto-send
        val autoCard = card(
            "Auto-send",
            "Runs in the background. On Samsung, set this app's Battery to Unrestricted, " +
                "or Android may delay runs."
        )
        autoG = ChipGroup(listOf("Off", "30 min", "1 hour", "3 hours", "6 hours", "Daily"), 3) { i ->
            saveHook()
            val p = store.mutate(cur) { it.auto = i }
            timeBtn.visibility = if (i == 5) View.VISIBLE else View.GONE
            val err = if (p != null) Scheduler.schedule(applicationContext, p) else null
            Toast.makeText(
                this@MainActivity,
                if (err != null) "Couldn't schedule: $err"
                else if (i == 0) "Auto-send off" else "Auto-send on",
                Toast.LENGTH_LONG
            ).show()
        }
        autoCard.addView(autoG.build(), lp(0))
        timeBtn = primaryBtn("Daily at 08:00", 14f).apply {
            setOnClickListener {
                val p = store.get(cur) ?: return@setOnClickListener
                TimePickerDialog(this@MainActivity, { _, h, m ->
                    val np = store.mutate(cur) {
                        it.dailyHour = h
                        it.dailyMin = m
                    }
                    timeBtn.text = "Daily at %02d:%02d".format(h, m)
                    val err = if (np != null) Scheduler.schedule(applicationContext, np) else null
                    if (err != null) {
                        Toast.makeText(this@MainActivity, "Couldn't schedule: $err", Toast.LENGTH_LONG).show()
                    }
                }, p.dailyHour, p.dailyMin, true).show()
            }
        }
        autoCard.addView(timeBtn, lp(10))
        modeG = ChipGroup(listOf("Update one message", "Post new each time"), 2) { i ->
            store.mutate(cur) { it.editMode = (i == 0) }
        }
        autoCard.addView(modeG.build(), lp(10))
        autoInfo = TextView(this).apply {
            textSize = 12.5f
            setTextColor(SUB)
            setPadding(0, dp(10), 0, 0)
        }
        autoCard.addView(autoInfo, lp(0))
        root.addView(autoCard, lp(12))

        // Send now
        root.addView(primaryBtn("Send now", 17f).apply {
            minimumHeight = dp(54)
            setOnClickListener { sendNow() }
        }, lp(18))

        status = TextView(this).apply {
            textSize = 13.5f
            setTextColor(SUB)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(status, lp(0))

        loadProfile()
        Scheduler.ensure(applicationContext, store.all())
    }

    override fun onResume() {
        super.onResume()
        refreshInfo()
    }

    override fun onPause() {
        super.onPause()
        saveHook()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshDev()
    }

    // ---------- Profiles ----------

    private fun saveHook() {
        if (cur.isEmpty()) return
        val h = webhookIn.text.toString().trim()
        store.mutate(cur) { it.hook = h }
    }

    private fun loadProfile() {
        val p = store.get(cur) ?: return
        webhookIn.setText(p.hook)
        rangeG.sel = p.range
        autoG.sel = p.auto
        modeG.sel = if (p.editMode) 0 else 1
        timeBtn.text = "Daily at %02d:%02d".format(p.dailyHour, p.dailyMin)
        timeBtn.visibility = if (p.auto == 5) View.VISIBLE else View.GONE
        status.text = ""
        refreshProfiles()
        refreshInfo()
        refreshDev()
        refreshIcs()
    }

    private fun refreshInfo() {
        val p = store.get(cur) ?: return
        autoInfo.text = if (p.lastRun > 0)
            "Last run: ${formatTime(p.lastRun)}\n${p.lastStatus}"
        else
            "No runs yet."
    }

    private fun refreshProfiles() {
        profileRow.removeAllViews()
        for (p in store.all()) {
            val on = p.id == cur
            val pid = p.id
            val pname = p.name
            val t = TextView(this).apply {
                text = pname
                textSize = 13.5f
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = ripple(if (on) ACCENT else FIELD, 10, if (on) ACCENT else STROKE)
                setTextColor(if (on) Color.WHITE else SUB)
                setOnClickListener { switchTo(pid) }
            }
            profileRow.addView(t, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(6) })
        }
        val add = TextView(this).apply {
            text = "+ New"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = ripple(FIELD, 10, STROKE)
            setTextColor(ACCENT)
            setOnClickListener { newProfile() }
        }
        profileRow.addView(add, LinearLayout.LayoutParams(WRAP, WRAP))
    }

    private fun switchTo(id: String) {
        if (id == cur) return
        saveHook()
        cur = id
        store.activeId = id
        loadProfile()
    }

    private fun nameDialog(title: String, initial: String, onOk: (String) -> Unit) {
        val input = styleInput(EditText(this)).apply {
            setText(initial)
            setSelectAllOnFocus(true)
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isNotEmpty()) onOk(n)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun newProfile() {
        nameDialog("New profile", "") { n ->
            saveHook()
            val p = Profile(name = n)
            store.add(p)
            cur = p.id
            store.activeId = p.id
            loadProfile()
        }
    }

    private fun renameProfile() {
        val p = store.get(cur) ?: return
        nameDialog("Rename profile", p.name) { n ->
            store.mutate(cur) { it.name = n }
            refreshProfiles()
        }
    }

    private fun deleteProfile() {
        val p = store.get(cur) ?: return
        AlertDialog.Builder(this)
            .setTitle("Delete \"${p.name}\"?")
            .setMessage("Its settings and schedule will be removed. Messages already posted stay in Discord.")
            .setPositiveButton("Delete") { _, _ ->
                Scheduler.cancel(applicationContext, p)
                store.remove(p.id)
                var rest = store.all()
                if (rest.isEmpty()) {
                    store.add(Profile(name = "Main"))
                    rest = store.all()
                }
                cur = rest[0].id
                store.activeId = cur
                loadProfile()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------- Phone calendars ----------

    private fun hasCal() =
        checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun refreshDev() {
        devBox.removeAllViews()
        val ok = hasCal()
        grantBtn.visibility = if (ok) View.GONE else View.VISIBLE
        if (!ok) return
        val sel: Set<String> = store.get(cur)?.devCals ?: emptySet()
        contentResolver.query(
            Calendars.CONTENT_URI,
            arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME),
            null, null,
            "${Calendars.ACCOUNT_NAME}, ${Calendars.CALENDAR_DISPLAY_NAME}"
        )?.use { c ->
            while (c.moveToNext()) {
                val cid = c.getLong(0).toString()
                val name = c.getString(1) ?: "?"
                val acc = c.getString(2) ?: ""
                devBox.addView(CheckBox(this).apply {
                    text = twoLine(name, acc)
                    styleCheck(this)
                    isChecked = cid in sel
                    setOnCheckedChangeListener { _, on ->
                        store.mutate(cur) {
                            if (on) it.devCals.add(cid) else it.devCals.remove(cid)
                        }
                    }
                })
            }
        }
    }

    // ---------- Calendar links ----------

    private fun addIcs() {
        val u = icsIn.text.toString().trim().replaceFirst("webcal://", "https://")
        if (!u.startsWith("https://")) {
            Toast.makeText(this, "Link must start with https:// or webcal://", Toast.LENGTH_SHORT).show()
            return
        }
        store.mutate(cur) {
            if (u !in it.icsUrls) it.icsUrls.add(u)
            it.icsOn.add(u)
        }
        icsIn.setText("")
        refreshIcs()
    }

    private fun refreshIcs() {
        icsBox.removeAllViews()
        val p = store.get(cur) ?: return
        for (u in p.icsUrls) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(CheckBox(this).apply {
                text = labelFor(u)
                styleCheck(this)
                isChecked = u in p.icsOn
                setOnCheckedChangeListener { _, v ->
                    store.mutate(cur) {
                        if (v) it.icsOn.add(u) else it.icsOn.remove(u)
                    }
                }
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.addView(TextView(this).apply {
                text = "\u2715"
                textSize = 16f
                setTextColor(ERR)
                setPadding(dp(14), dp(8), dp(6), dp(8))
                setOnClickListener {
                    store.mutate(cur) {
                        it.icsUrls.remove(u)
                        it.icsOn.remove(u)
                    }
                    refreshIcs()
                }
            })
            icsBox.addView(row)
        }
    }

    // ---------- Send ----------

    private fun ui(msg: String, color: Int) = runOnUiThread {
        status.text = msg
        status.setTextColor(color)
        refreshInfo()
    }

    private fun sendNow() {
        saveHook()
        val p = store.get(cur) ?: return
        status.setTextColor(SUB)
        status.text = "Sending..."
        val appCtx = applicationContext
        Thread {
            val r = Engine(appCtx).runSafe(p)
            ui(r.text, if (r.level == 0) OK else if (r.level == 1) WARN else ERR)
        }.start()
    }
}
