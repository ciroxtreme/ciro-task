package com.ciro.alarm

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.ciro.alarm.data.HabitItem
import com.ciro.alarm.data.HabitState
import com.ciro.alarm.data.HabitStore
import com.ciro.alarm.data.HabitSub
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.RewardItem
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.data.TerminalThemeMode
import com.ciro.alarm.sync.BackupManager
import com.ciro.alarm.ui.TerminalPalette
import com.ciro.alarm.ui.TerminalTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Mode habit: aplikasi kedua di dalam CiroTask (mockup 22 Des 2026).
 * Warna ikut tema task (default hitam-hijau), font ikut pilihan
 * Pengaturan. Tab: Hari Ini / Hadiah / Stats (rantai di dalamnya) /
 * Profil. Tanpa Kalender habit.
 */
class HabitActivity : AppCompatActivity() {
    private lateinit var repo: TaskRepository
    private lateinit var palette: TerminalPalette
    private lateinit var state: HabitState
    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var topTabs: LinearLayout
    private lateinit var bottomNav: LinearLayout
    private lateinit var fab: TextView

    private var page = "Hari Ini" // Hari Ini | Hadiah | Stats | Profil | FormHabit | FormHadiah
    private var hadiahEditMode = false
    private var riwayatHidden = false
    private var editingReward: RewardItem? = null
    private var editingHabitId: String? = null
    private var formType = "sekali"
    private var formRepeat = "setiap hari"
    private var formLinked = true
    private val formInputs = mutableMapOf<String, EditText>()

    private val soberClocks = mutableListOf<Pair<HabitItem, TextView>>()
    private val compactHabitIds = mutableSetOf<String>() // klik kartu sober: ringkas <-> detail
    private val tickHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            soberClocks.forEach { (h, tv) -> tv.text = soberClockText(h) }
            tickHandler.postDelayed(this, 1000)
        }
    }

    private val pages = listOf("Hari Ini", "Hadiah", "Stats", "Profil")
    private val urgeTips = listOf(
        "minum air dingin, tunggu 10 menit",
        "jalan keluar sebentar, hirup udara",
        "ingat alasanmu, baca lagi di kartu",
        "kunyah permen karet / sikat gigi",
        "chat teman, jangan sendirian sama kambuhnya"
    )
    private var urgeTipIdx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        buildShell()
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) renderAll()
        tickHandler.removeCallbacks(ticker)
        tickHandler.postDelayed(ticker, 1000)
    }

    override fun onPause() {
        tickHandler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun fmt(n: Int): String = String.format(Locale("id", "ID"), "%,d", n)
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------- shell ----------
    private fun buildShell() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        val logo = TextView(this).apply {
            text = "~/hb"; gravity = Gravity.CENTER; letterSpacing = 0.04f
            minHeight = dp(24); setPadding(dp(7), 0, dp(7), 0); tag = "logo"
        }
        val title = TextView(this).apply {
            text = " \$ ciro@habit:~_"; tag = "title"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        // Pill "task" di sebelah ikon bulan: balik ke mode task.
        val taskPill = TextView(this).apply {
            text = "task"; gravity = Gravity.CENTER; tag = "taskpill"
            minHeight = dp(28); setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), 0, 0, 0) }
            setOnClickListener { finish() }
        }
        val themeBtn = iconBtn(R.drawable.ic_moon, "Tema") {
            val modes = TerminalThemeMode.values()
            repo.setThemeMode(modes[(repo.getThemeMode().ordinal + 1) % modes.size])
            renderAll()
        }
        val bell = iconBtn(R.drawable.ic_bell, "Alarm") {
            startActivity(Intent(this, AlarmActivity::class.java).apply {
                putExtra(AlarmScheduler.EXTRA_TEST, true)
            })
        }
        val dotsBtn = iconBtn(R.drawable.ic_dots, "Profil") { page = "Profil"; renderAll() }
        header.addView(logo); header.addView(title); header.addView(taskPill)
        header.addView(themeBtn); header.addView(bell); header.addView(dotsBtn)
        root.addView(header)
        root.addView(hairline("hline_header"))

        topTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(topTabs)
        })
        root.addView(hairline("hline_tabs"))

        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        content = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        frame.addView(content)
        fab = TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply { setMargins(0, 0, dp(14), dp(14)) }
            setOnClickListener {
                when (page) {
                    "Hadiah" -> { editingReward = null; page = "FormHadiah"; formInputs.clear(); renderAll() }
                    else -> openHabitForm(null)
                }
            }
        }
        frame.addView(fab)
        root.addView(frame)

        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), dp(4), dp(8), dp(8)) }
        }
        root.addView(bottomNav)
        renderAll()
    }

    private fun hairline(tag: String): View = View(this).apply {
        this.tag = tag
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun iconBtn(iconRes: Int, desc: String, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            contentDescription = desc; isClickable = true; isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                .apply { setMargins(dp(8), 0, 0, 0) }
            addView(ImageView(this@HabitActivity).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })
            setOnClickListener { onClick() }
        }

    private fun styleIconBtn(box: FrameLayout) {
        TerminalTheme.applySharpBorder(box, palette.surface, palette.border, dp(1))
        (box.getChildAt(0) as ImageView).setColorFilter(palette.fg)
    }

    private fun renderAll() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        state = HabitStore.load(this)
        state.habits.forEach { HabitStore.syncPeriod(it) }
        syncLinkedFromTasks()
        TerminalTheme.applySystemBars(window, palette)
        root.setBackgroundColor(palette.bg)
        val header = root.getChildAt(0) as LinearLayout
        val logo = header.getChildAt(0) as TextView
        TerminalTheme.styleText(logo, palette.onAccent, 10.9f, true)
        TerminalTheme.applySharpBorder(logo, palette.accent, palette.accent, dp(1))
        (header.getChildAt(1) as TextView).apply {
            text = TerminalTheme.amberDollar(" \$ ciro@habit:~_", palette)
            TerminalTheme.styleText(this, palette.accent, 13.8f, true)
            letterSpacing = -0.01f
        }
        (header.getChildAt(2) as TextView).apply {
            TerminalTheme.styleText(this, palette.amber, 11.5f, true)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.amber, dp(1))
        }
        styleIconBtn(header.getChildAt(3) as FrameLayout)
        styleIconBtn(header.getChildAt(4) as FrameLayout)
        styleIconBtn(header.getChildAt(5) as FrameLayout)
        root.findViewWithTag<View>("hline_header")?.setBackgroundColor(palette.border)
        root.findViewWithTag<View>("hline_tabs")?.setBackgroundColor(palette.border)

        renderTabs()
        renderPage()
        renderBottomNav()
        // FAB: + habit / + hadiah; sembunyi di form & stats & profil.
        fab.visibility = if (page == "Hari Ini" || page == "Hadiah") View.VISIBLE else View.GONE
        fab.text = if (page == "Hadiah") "+ hadiah" else "+ habit"
        TerminalTheme.styleText(fab, palette.onAccent, 13f, true)
        TerminalTheme.applySharpBorder(fab, palette.accent, palette.accent, dp(1))
    }

    private fun renderTabs() {
        topTabs.removeAllViews()
        pages.forEach { p ->
            val active = p == page
            val color = if (active) palette.accent else palette.fgMuted
            val tv = TextView(this).apply {
                TerminalTheme.styleText(this, color, 11.8f, active)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                text = "> $p"
            }
            val underline = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
                setBackgroundColor(if (active) palette.accent else Color.TRANSPARENT)
            }
            topTabs.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(tv); addView(underline)
                setOnClickListener { page = p; if (p != "Hadiah") hadiahEditMode = false; renderAll() }
            })
        }
    }

    private fun renderBottomNav() {
        bottomNav.removeAllViews()
        TerminalTheme.applySharpBorder(bottomNav, palette.surface, palette.border, dp(1))
        pages.forEach { p ->
            val active = p == page
            val color = if (active) palette.accent else palette.fgMuted
            val label = if (p == "Hari Ini") "Habit" else p
            bottomNav.addView(TextView(this).apply {
                gravity = Gravity.CENTER; minHeight = dp(32)
                setPadding(dp(4), dp(5), dp(4), dp(5))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                text = "./$label"
                TerminalTheme.styleText(this, color, 11.2f, active)
                TerminalTheme.applySharpBorder(this,
                    if (active) palette.surfaceAlt else Color.TRANSPARENT,
                    if (active) palette.accent else Color.TRANSPARENT, dp(1))
                setOnClickListener { page = p; if (p != "Hadiah") hadiahEditMode = false; renderAll() }
            })
        }
    }

    private fun renderPage() {
        content.removeAllViews()
        soberClocks.clear()
        val view = when (page) {
            "Hadiah" -> hadiahPage()
            "Stats" -> statsPage()
            "Profil" -> profilPage()
            "FormHabit" -> habitFormPage()
            "FormHadiah" -> rewardFormPage()
            else -> todayPage()
        }
        content.addView(view)
    }

    // ---------- helper UI ----------
    private fun tv(text: String, size: Float = 12f, color: Int = palette.fg,
                   bold: Boolean = false): TextView = TextView(this).apply {
        this.text = text
        TerminalTheme.styleText(this, color, size, bold)
        setLineSpacing(0f, 1.15f)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(10)) }
        TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
    }

    private fun pageScroll(inner: LinearLayout): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        addView(inner.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(80))
        })
    }

    private fun sectionTitle(text: String, right: String = ""): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, dp(8)) }
            addView(tv("> ${text.uppercase(Locale("id", "ID"))}", 12.5f, palette.accent, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (right.isNotEmpty()) addView(tv(right, 10.5f, palette.fgMuted))
        }

    private fun btn(label: String, fill: Int, color: Int, border: Int,
                    onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; gravity = Gravity.CENTER
        setPadding(dp(10), dp(8), dp(10), dp(8))
        TerminalTheme.styleText(this, color, 12f, true)
        TerminalTheme.applySharpBorder(this, fill, border, dp(1))
        setOnClickListener { onClick() }
    }

    private fun chip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label; gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(6), dp(6)) }
            TerminalTheme.styleText(this, if (active) palette.accent else palette.fgMuted, 11.5f, active)
            TerminalTheme.applySharpBorder(this,
                if (active) palette.surfaceAlt else palette.surface,
                if (active) palette.accent else palette.border, dp(1))
            setOnClickListener { onClick() }
        }

    private fun progressBar(frac: Float): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
        ).apply { setMargins(0, dp(6), 0, dp(6)) }
        TerminalTheme.applySharpBorder(this, palette.bg, palette.border, dp(1))
        val f = frac.coerceIn(0f, 1f)
        if (f > 0f) addView(View(this@HabitActivity).apply {
            setBackgroundColor(palette.accent)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, f)
        })
        if (f < 1f) addView(View(this@HabitActivity).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f - f)
        })
    }

    private fun input(key: String, hint: String, initial: String = "",
                      numeric: Boolean = false): EditText = EditText(this).apply {
        this.hint = hint
        setText(formInputs[key]?.text?.toString() ?: initial)
        setHintTextColor(palette.fgMuted)
        if (numeric) inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setPadding(dp(10), dp(9), dp(10), dp(9))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(8)) }
        TerminalTheme.styleText(this, palette.fg, 13f, false)
        TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        formInputs[key] = this
    }

    private fun fieldLabel(text: String): TextView =
        tv("--${text.uppercase(Locale("id", "ID"))}", 10.5f, palette.fgMuted, true).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(4)) }
        }

    private fun saveAndRender(backupTitle: String? = "Mode Habit") {
        HabitStore.save(this, state, backupTitle)
        renderAll()
    }

    /** Setelah progress habit berubah: poin/rantai + sinkron task terhubung. */
    private fun afterProgress(h: HabitItem) {
        val wasAwarded = h.awarded
        val msg = HabitStore.evaluateTarget(state, h)
        if (!wasAwarded && h.awarded) HabitStore.logEvent(h, "target tercapai")
        if (HabitStore.reached(h)) syncLinkedToTask(h)
        saveAndRender(h.name)
        if (msg != null) toast(msg)
    }

    private fun syncLinkedToTask(h: HabitItem) {
        if (h.linkedTaskId.isEmpty()) return
        val period = HabitStore.periodStart(h)
        if (h.linkedSyncedPeriod == period) return
        val task = repo.getTasks().firstOrNull { it.id == h.linkedTaskId } ?: return
        if (task.isDone) return
        val result = task.completeOccurrence()
        HabitStore.suppressTaskPoints = true
        try { result.forEach { repo.upsertTask(it) } }
        finally { HabitStore.suppressTaskPoints = false }
        if (result.size > 1) AlarmScheduler.schedule(this, result[1])
        else AlarmScheduler.cancel(this, result[0])
        h.linkedSyncedPeriod = period
    }

    /** Task terhubung selesai di mode task -> habit ikut tercapai. */
    private fun syncLinkedFromTasks() {
        val today = HabitStore.startOfDay(System.currentTimeMillis())
        var changed = false
        for (h in state.habits) {
            if (h.linkedTaskId.isEmpty() || h.isSober() || HabitStore.reached(h)) continue
            val tasks = repo.getTasks()
            val linked = tasks.firstOrNull { it.id == h.linkedTaskId }
            val advanced = linked != null && linked.dateMillis > 0 &&
                HabitStore.startOfDay(linked.dateMillis) > today && linked.isRecurring()
            val doneCopy = tasks.any {
                it.isDone && it.title == h.name &&
                    HabitStore.startOfDay(it.completedAtMillis) == today
            }
            if (advanced || doneCopy) {
                h.progress = h.target.coerceAtLeast(1)
                HabitStore.evaluateTarget(state, h)
                h.linkedSyncedPeriod = HabitStore.periodStart(h)
                changed = true
            }
        }
        if (changed) HabitStore.save(this, state, null)
    }

    // ---------- Hari Ini ----------
    private fun todayPage(): View {
        val col = LinearLayout(this)
        val habits = state.habits
        val doneCount = habits.count {
            if (it.isSober()) it.checkinDay == HabitStore.startOfDay(System.currentTimeMillis())
            else HabitStore.reached(it)
        }
        val longest = habits.maxOfOrNull { it.streak } ?: 0
        col.addView(card().apply {
            addView(tv("$ hari ini — $doneCount/${habits.size} beres", 14f, palette.accent, true))
            addView(tv("rantai terpanjang $longest hari, jangan putus.", 11.5f, palette.fgMuted))
            val saldo = LinearLayout(this@HabitActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.amber, dp(1))
                setOnClickListener { page = "Hadiah"; renderAll() }
            }
            saldo.addView(tv("🎁 saldo", 12f, palette.fg, true))
            saldo.addView(tv(" ${fmt(state.balance)} poin", 14f, palette.amber, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            saldo.addView(tv("hadiah ›", 11.5f, palette.amber, true))
            addView(saldo)
        })
        if (habits.isEmpty()) {
            col.addView(tv("// belum ada habit. pencet + habit buat mulai.", 12f, palette.fgMuted))
        }
        habits.forEach { h -> col.addView(swipeWrap(h, if (h.isSober()) soberCard(h) else habitCard(h))) }
        return pageScroll(col)
    }

    /** Geser kartu setengah: kiri = Hapus (konfirmasi), kanan = Log. */
    private fun swipeWrap(h: HabitItem, cardView: View): View {
        val menuW = dp(96)
        (cardView.layoutParams as? LinearLayout.LayoutParams)?.setMargins(0, 0, 0, 0)
        val logBtn = tv("Log", 13f, palette.accent, true).apply {
            gravity = Gravity.CENTER
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.accent, dp(1))
            layoutParams = FrameLayout.LayoutParams(menuW, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START)
            setOnClickListener { showHabitLog(h) }
        }
        val delBtn = tv("Hapus", 13f, palette.danger, true).apply {
            gravity = Gravity.CENTER
            TerminalTheme.applySharpBorder(this, palette.surface, palette.danger, dp(1))
            layoutParams = FrameLayout.LayoutParams(menuW, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END)
            setOnClickListener { confirmDeleteHabit(h) }
        }
        var downX = 0f; var downY = 0f; var startTx = 0f; var dragging = false
        val wrap = object : FrameLayout(this) {
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.x; downY = ev.y; startTx = cardView.translationX
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - downX; val dy = ev.y - downY
                        if (!dragging && kotlin.math.abs(dx) > dp(14) &&
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                    }
                }
                return false
            }
            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> if (dragging) {
                        cardView.translationX = (startTx + ev.x - downX)
                            .coerceIn(-menuW.toFloat(), menuW.toFloat())
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val tx = cardView.translationX
                        val target = when {
                            tx < -menuW / 2f -> -menuW.toFloat()
                            tx > menuW / 2f -> menuW.toFloat()
                            else -> 0f
                        }
                        cardView.animate().translationX(target).setDuration(160).start()
                        dragging = false
                    }
                }
                return true
            }
        }
        wrap.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(10)) }
        wrap.addView(logBtn); wrap.addView(delBtn); wrap.addView(cardView)
        return wrap
    }

    private fun terminalDialog(title: String, body: String,
                               positive: String, danger: Boolean = false,
                               onPositive: () -> Unit) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        col.addView(tv(title, 14f, palette.accent, true))
        col.addView(tv(body, 12f, palette.fg).apply { setPadding(0, dp(10), 0, dp(14)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var dialog: AlertDialog
        row.addView(btn("batal", palette.surface, palette.fgMuted, palette.border) {
            dialog.dismiss(); renderAll()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        })
        row.addView(btn(positive, palette.surface,
            if (danger) palette.danger else palette.accent,
            if (danger) palette.danger else palette.accent) {
            dialog.dismiss(); onPositive()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(8), 0, 0, 0) }
            setPadding(dp(10), dp(10), dp(10), dp(10))
        })
        col.addView(row)
        dialog = AlertDialog.Builder(this).setView(col).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun confirmDeleteHabit(h: HabitItem) {
        terminalDialog("$ hapus habit?",
            "${h.name} dihapus. Kalau habit dan hadiah habis semua, poin dan riwayatnya ikut reset.",
            "hapus", danger = true) {
            state.habits.remove(h)
            HabitStore.resetPointsIfEmpty(state)
            saveAndRender(h.name); toast("${h.name} dihapus")
        }
    }

    /** Tanya teknik/penyebab: pilihan cepat + isi sendiri, boleh lewati. */
    private fun askNote(title: String, question: String, options: List<String>,
                        initial: String = "", onDone: (String) -> Unit) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        col.addView(tv(title, 14f, palette.accent, true))
        col.addView(tv(question, 12f, palette.fg).apply { setPadding(0, dp(8), 0, dp(10)) })
        val input = EditText(this).apply {
            hint = "atau tulis sendiri…"
            setText(initial)
            TerminalTheme.styleText(this, palette.fg, 12f)
            setHintTextColor(palette.fgMuted)
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        var row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { i, opt ->
            if (i % 3 == 0 && i > 0) { col.addView(row); row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), 0, 0) } } }
            row.addView(btn(opt, palette.surface, palette.fg, palette.border) {
                input.setText(opt); input.setSelection(opt.length)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (i % 3 > 0) setMargins(dp(6), 0, 0, 0) }
                setPadding(dp(6), dp(8), dp(6), dp(8))
            })
        }
        col.addView(row)
        col.addView(input.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, 0) }
        })
        lateinit var dialog: AlertDialog
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
        }
        btns.addView(btn("lewati", palette.surface, palette.fgMuted, palette.border) {
            dialog.dismiss(); onDone("")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        })
        btns.addView(btn("simpan", palette.surface, palette.accent, palette.accent) {
            dialog.dismiss(); onDone(input.text.toString().trim())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(8), 0, 0, 0) }
            setPadding(dp(10), dp(10), dp(10), dp(10))
        })
        col.addView(btns)
        dialog = AlertDialog.Builder(this).setView(col).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun showHabitLog(h: HabitItem) {
        val fmt = SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID"))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        col.addView(tv("$ tail -f log ${h.name}", 14f, palette.accent, true))
        col.addView(tv("// ketuk baris buat edit catatannya", 10.5f, palette.fgMuted)
            .apply { setPadding(0, dp(6), 0, dp(8)) })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (h.events.isEmpty()) list.addView(tv(
            "// belum ada log. checkin, gagal, kambuh ditahan, target, dan skip bakal tercatat di sini.",
            12f, palette.fg))
        lateinit var dialog: AlertDialog
        h.events.sortedByDescending { it.time }.forEach { e ->
            val label = when {
                e.label.startsWith("kambuh") -> "teknik"
                e.label.startsWith("gagal") -> "penyebab"
                else -> "catatan"
            }
            list.addView(tv("> ${fmt.format(Date(e.time))} — ${e.label}" +
                if (e.note.isNotEmpty()) "\n  $label: ${e.note}" else "\n  $label: (kosong, ketuk buat isi)",
                12f, palette.fg).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
                setOnClickListener {
                    dialog.dismiss()
                    val opts = when {
                        e.label.startsWith("kambuh") -> listOf("napas pelan", "jalan keluar",
                            "minum air", "mandi", "chat teman", "main game", "tidur")
                        e.label.startsWith("gagal") -> listOf("stres", "bosan", "diajak teman",
                            "lagi sendirian", "capek", "penasaran")
                        else -> emptyList()
                    }
                    askNote("$ edit log", "$label — ${e.label}", opts, e.note) { note ->
                        e.note = note
                        saveAndRender(h.name)
                        showHabitLog(h)
                    }
                }
            })
        }
        col.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360))
            addView(list)
        })
        col.addView(btn("tutup", palette.surface, palette.accent, palette.accent) {
            dialog.dismiss(); renderAll()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(10), 0, 0) }
            setPadding(dp(10), dp(10), dp(10), dp(10))
        })
        dialog = AlertDialog.Builder(this).setView(col).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private fun weekRow(h: HabitItem): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val today = HabitStore.startOfDay(System.currentTimeMillis())
        val names = listOf("SEN", "SEL", "RAB", "KAM", "JUM", "SAB", "MIN")
        val monday = HabitStore.startOfWeek(today)
        for (i in 0..6) {
            val day = monday + i * 86_400_000L
            val v = h.history[day]
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(if (i == 0) 0 else dp(3), 0, 0, 0) }
            }
            cell.addView(tv(when (v) { 1 -> "x"; 2 -> "s"; else -> "·" }, 12f,
                if (v == 1) palette.onAccent else palette.fgMuted, true).apply {
                gravity = Gravity.CENTER; minHeight = dp(24)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                TerminalTheme.applySharpBorder(this,
                    if (v == 1) palette.accent else palette.surface,
                    if (day == today) palette.amber else palette.border, dp(1))
            })
            cell.addView(tv(names[i], 8.5f, palette.fgMuted).apply { gravity = Gravity.CENTER })
            row.addView(cell)
        }
        return row
    }

    private fun habitHeader(h: HabitItem): LinearLayout {
        val done = HabitStore.reached(h)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(tv(if (done) "[x]" else "[ ]", 15f,
            if (done) palette.onAccent else palette.fg, true).apply {
            gravity = Gravity.CENTER; minWidth = dp(46); minHeight = dp(46)
            TerminalTheme.applySharpBorder(this,
                if (done) palette.amber else palette.surface,
                if (done) palette.amber else palette.border, dp(1))
            setOnClickListener {
                if (h.type == "sekali") {
                    h.progress = if (done) 0 else 1
                    afterProgress(h)
                } else toast("target ${h.target} ${h.unit} — pakai tombol + di bawah")
            }
        })
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(10), 0, dp(6), 0) }
        }
        mid.addView(tv(h.name, 14.5f, palette.accent, true))
        val typeLabel = h.type.uppercase(Locale("id", "ID"))
        val sched = if (h.type == "subtask" && h.repeat == "tiap minggu")
            "${h.target}x seminggu" else h.repeat
        val remind = if (h.reminderTime.isNotEmpty()) " · ⏰ ${h.reminderTime}" else ""
        val linked = if (h.linkedTaskId.isNotEmpty()) " · ↔ task" else ""
        mid.addView(tv("[$typeLabel] $sched$remind$linked", 10.5f, palette.fgMuted))
        row.addView(mid)
        row.addView(tv("🔥 ${h.streak}", 14f, palette.amber, true))
        return row
    }

    private fun habitCard(h: HabitItem): View {
        val done = HabitStore.reached(h)
        val c = card()
        val header = habitHeader(h)
        c.addView(header)
        val toggleMode = View.OnClickListener {
            if (!compactHabitIds.remove(h.id)) compactHabitIds.add(h.id)
            renderAll()
        }
        c.setOnClickListener(toggleMode)
        header.setOnClickListener(toggleMode)
        if (h.id in compactHabitIds) {
            c.addView(tv("${fmt(h.progress)} / ${fmt(h.target.coerceAtLeast(1))} ${h.unit}" +
                (if (done) " · tercapai" else "") + " · klik kartu buat detail",
                11f, palette.fgMuted).apply {
                setPadding(0, dp(8), 0, 0)
            })
            return c
        }
        val target = h.target.coerceAtLeast(1)
        c.addView(tv(
            if (done) "target tercapai — bonus kalau lanjut" else "menuju target",
            11f, palette.fgMuted).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        })
        c.addView(tv("${fmt(h.progress)} / ${fmt(target)} ${h.unit}", 15f, palette.accent, true))
        c.addView(progressBar(h.progress.toFloat() / target))

        if (h.type == "subtask") {
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            // Chip anak: ketuk +1 ke total induk.
            val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val inner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            h.subs.forEach { sub ->
                inner.addView(chip("${sub.name} ${sub.count}", sub.count > 0) {
                    sub.count += 1; h.progress += 1; afterProgress(h)
                })
            }
            inner.addView(chip("+ subtask", false) { addSubDialog(h) })
            scroll.addView(inner)
            chips.addView(scroll)
            c.addView(chips)
        }
        if (h.type == "hitung" || h.type == "durasi" || h.type == "subtask") {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(btn("−", palette.surface, palette.fg, palette.border) {
                if (h.type == "subtask") {
                    val sub = h.subs.lastOrNull { it.count > 0 }
                    if (sub != null) { sub.count -= 1; h.progress = (h.progress - 1).coerceAtLeast(0) }
                } else h.progress = (h.progress - h.step).coerceAtLeast(0)
                afterProgress(h)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(btn("+ ${h.step} ${h.unit}", palette.surfaceAlt, palette.accent, palette.accent) {
                if (h.type == "subtask") {
                    if (h.subs.isEmpty()) addSubDialog(h)
                    else { h.subs[0].count += 1; h.progress += 1; afterProgress(h) }
                } else { h.progress += h.step; afterProgress(h) }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(8), 0, 0, 0) }
            })
            c.addView(row)
        }
        c.addView(weekRow(h).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        })
        val foot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        }
        foot.addView(tv(
            "tercapai +${HabitStore.ptsFor(state, h.type)} poin" +
                if (state.penaltyMissOn) " · lupa −${state.penaltyMiss} poin" else "",
            10.5f, palette.amber).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val today = HabitStore.startOfDay(System.currentTimeMillis())
        if (!done && h.skipDay != today) {
            foot.addView(btn("skip", palette.surface, palette.fgMuted, palette.border) {
                h.skipDay = today; h.history[today] = 2
                HabitStore.logEvent(h, "skip")
                saveAndRender(h.name); toast("skip hari ini — rantai beku, tanpa denda")
            }.apply { setPadding(dp(8), dp(4), dp(8), dp(4)) })
        }
        foot.addView(btn("edit", palette.surface, palette.fgMuted, palette.border) {
            openHabitForm(h)
        }.apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), 0, 0, 0) }
        })
        c.addView(foot)
        return c
    }

    private fun addSubDialog(h: HabitItem) {
        val input = EditText(this).apply { hint = "nama subtask, mis. Renang" }
        AlertDialog.Builder(this)
            .setTitle("+ subtask ${h.name}")
            .setView(input)
            .setPositiveButton("Tambah") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    h.subs.add(HabitSub(name))
                    saveAndRender(h.name)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- sober ----------
    private fun soberClockText(h: HabitItem): String {
        val ms = HabitStore.displayMillis(h)
        val days = ms / 86_400_000L
        val hh = (ms / 3_600_000L) % 24
        val mm = (ms / 60_000L) % 60
        val ss = (ms / 1000L) % 60
        return "${days}h ${hh}j ${mm}m ${ss}d"
    }

    private fun frozenLabel(h: HabitItem): String =
        "❄ beku, belum check-in, sisa ${HabitStore.freezeDaysLeft(h)} hari ❄"

    private fun soberCard(h: HabitItem): View {
        val today = HabitStore.startOfDay(System.currentTimeMillis())
        val checkedIn = h.checkinDay == today
        val days = (HabitStore.displayMillis(h) / 86_400_000L).toInt()
        val frozen = HabitStore.isFrozen(h)
        val c = card()
        val d = resources.displayMetrics.density
        if (frozen) c.background = IceBackground(d)
        val iceText = 0xFFDFF4FF.toInt()
        val iceMuted = 0xFF9FD3EE.toInt()
        val iceLine = 0xFFA5E8FF.toInt()
        val muted = if (frozen) iceMuted else palette.fgMuted
        fun dashed(fill: Int, stroke: Int) = android.graphics.drawable.GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(1), stroke, dp(4).toFloat(), dp(3).toFloat())
        }
        // Kepala
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(tv(if (checkedIn) "[x]" else "[ ]", 15f,
            if (checkedIn) palette.onAccent else palette.fg, true).apply {
            gravity = Gravity.CENTER; minWidth = dp(46); minHeight = dp(46)
            TerminalTheme.applySharpBorder(this,
                if (checkedIn) palette.amber else palette.surface,
                if (checkedIn) palette.amber else palette.border, dp(1))
            if (frozen) {
                background = dashed(0x383896D2, iceLine)
                setTextColor(iceText)
            }
            setOnClickListener { toggleCheckin(h) }
        })
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(10), 0, dp(6), 0) }
        }
        mid.addView(tv(h.name, 14.5f, if (frozen) iceText else palette.accent, true))
        val since = SimpleDateFormat("d MMM yyyy", Locale("id", "ID")).format(Date(h.soberStart))
        val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        meta.addView(tv("SOBER", 9.5f, if (frozen) iceLine else palette.amber, true).apply {
            setPadding(dp(5), 0, dp(5), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setStroke(dp(1), if (frozen) iceLine else palette.amber)
            }
        })
        meta.addView(tv("  sejak $since", 10.5f, muted))
        mid.addView(meta)
        if (h.reminderTime.isNotEmpty())
            mid.addView(tv("⏰ Check-in ${h.reminderTime}", 10.5f, muted))
        head.addView(mid)
        val fire = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        }
        fire.addView(tv(if (frozen) "❄ $days" else "🔥 $days", 15f,
            if (frozen) iceLine else palette.amber, true))
        fire.addView(tv(if (frozen) "HARI · BEKU" else "HARI BERSIH", 8f, muted, true))
        val detail = tv(if (h.id in compactHabitIds) "▾ detail" else "▴ ringkas", 9f, muted, true).apply {
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = dashed(0, if (frozen) 0x807DD7F7.toInt() else palette.border)
        }
        fire.addView(detail)
        head.addView(fire)
        c.addView(head)
        // Klik kartu ganti mode: detail <-> ringkas, tiap klik bergantian.
        val toggleMode = View.OnClickListener {
            if (!compactHabitIds.remove(h.id)) compactHabitIds.add(h.id)
            renderAll()
        }
        c.setOnClickListener(toggleMode)
        head.setOnClickListener(toggleMode)
        mid.setOnClickListener(toggleMode)
        detail.setOnClickListener(toggleMode)
        if (h.id in compactHabitIds) {
            val clock = tv(soberClockText(h), 17f,
                if (frozen) 0xFFBAE6FD.toInt() else palette.accent, true).apply {
                setPadding(0, dp(8), 0, 0)
                if (frozen) setShadowLayer(12f, 0f, 0f, 0xFF7DD3FC.toInt())
            }
            soberClocks.add(h to clock)
            c.addView(clock)
            if (frozen) c.addView(tv(frozenLabel(h), 10.5f, 0xFFA5F3FC.toInt()))
            c.addView(tv("check-in hari ini " + if (checkedIn) "[x] bersih" else "[ ] belum" +
                " · klik kartu buat detail", 10.5f, palette.fgMuted))
            return c
        }

        val clock: TextView = if (frozen) IceClockView(this).apply {
            text = soberClockText(h)
            textSize = 30f
            typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            setTextColor(iceText)
            setShadowLayer(16f, 0f, 0f, 0xFF7DD3FC.toInt())
            setPadding(0, dp(10), 0, dp(20)) // ruang pantulan
        } else tv(soberClockText(h), 21f, palette.accent, true).apply {
            setPadding(0, dp(10), 0, 0)
        }
        soberClocks.add(h to clock)
        c.addView(clock)

        if (frozen) {
            val id = Locale("id", "ID")
            val date = SimpleDateFormat("d MMM yyyy", id)
            val real = System.currentTimeMillis() - h.soberStart
            val realText = "%dh %dj %dm %dd".format(real / 86_400_000L,
                real / 3_600_000L % 24, real / 60_000L % 60, real / 1000L % 60)
            val info = StringBuilder()
            if (h.checkinDay > 0L) info.append("jam berhenti di hitungan tengah malam (")
                .append(date.format(Date(h.checkinDay + 86_400_000L)))
                .append(" 00.00) · ")
            info.append("waktu asli tetap jalan: $realText\n")
                .append("centang [ ] di samping nama = cair, jam langsung lompat ke waktu asli")
            if (h.checkinDay > 0L) info.append("\nterakhir check-in ")
                .append(date.format(Date(h.checkinDay))).append(" 23.59")
            info.append("\nlewat tengah malam belum check-in = denda lupa -20 poin")

            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(9), dp(7), dp(9), dp(7))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x333896D2)
                    setStroke(dp(1), 0x997DD7F7.toInt())
                }
            }
            banner.addView(tv("❄ beku — belum check-in · sisa " +
                "${HabitStore.freezeDaysLeft(h)} hari sebelum gagal otomatis",
                11.5f, iceText, true))
            banner.addView(tv(info.toString(), 10.5f, iceMuted))
            c.addView(banner)
        }

        // --milestone
        val next = HabitStore.MILESTONES.firstOrNull { days < it.first }
        if (next != null) {
            val (m, pts) = next
            c.addView(tv("$days / $m hari bersih · +$pts poin",
                12.5f, palette.accent, true))
            c.addView(progressBar(days.toFloat() / m))
            c.addView(tv("${m - days} hari lagi", 10.5f, palette.fgMuted))
        } else {
            c.addView(tv("$days hari — semua milestone lewat. legenda.", 12.5f, palette.accent, true))
            c.addView(progressBar(1f))
        }

        // --catatan 2x2
        c.addView(fieldLabel("catatan"))
        val hemat = days * h.savePerDay
        val hematText = if (hemat >= 1000) "Rp${fmt(hemat / 1000)}rb" else "Rp${fmt(hemat)}"
        fun statRow(a: String, b: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(6)) }
            listOf(a, b).forEachIndexed { i, t ->
                addView(tv(t, 11.5f, palette.fg, true).apply {
                    gravity = Gravity.CENTER; setPadding(dp(6), dp(8), dp(6), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(if (i == 0) 0 else dp(6), 0, 0, 0) }
                    TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
                })
            }
        }
        c.addView(statRow("rekor ${maxOf(h.soberRecord, days)} hari", "gagal ${h.relapseCount}×"))
        c.addView(statRow("kambuh ditahan ${h.urgeCount}", "hemat $hematText"))
        val checkinDays = h.history.values.count { it == 1 }
        c.addView(tv("checkin $checkinDays hari", 11.5f, palette.fg, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(6), dp(8), dp(6), dp(8))
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
        })
        if (h.reason.isNotEmpty())
            c.addView(tv("// alasan: ${h.reason}", 11.5f, palette.amber))
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        }
        btnRow.addView(btn("kambuh", palette.surfaceAlt, palette.accent, palette.accent) {
            askNote("$ kambuh ditahan", "pulihnya pakai teknik apa?",
                listOf("napas pelan", "jalan keluar", "minum air", "mandi",
                    "chat teman", "main game", "tidur")) { note ->
                h.urgeCount += 1
                HabitStore.logEvent(h, "kambuh ditahan", note)
                HabitStore.addPoints(state, "menahan kambuh: ${h.name}", HabitStore.PTS_URGE)
                val tip = urgeTips[urgeTipIdx % urgeTips.size]; urgeTipIdx += 1
                saveAndRender(h.name)
                toast("kambuh ditahan +${HabitStore.PTS_URGE} poin · $tip")
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        btnRow.addView(btn("gagal", palette.surface, palette.danger, palette.danger) {
            confirmRelapse(h)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { setMargins(dp(8), 0, 0, 0) }
        })
        c.addView(btnRow)
        // --minggu ini
        c.addView(fieldLabel("minggu ini"))
        c.addView(weekRow(h))

        // --point denda
        c.addView(fieldLabel("point denda"))
        listOf(
            "- check-in +${state.ptsCheckin} point" to palette.amber,
            "- 24jam +${state.pts24h} point" to palette.amber,
            "- menahan kambuh +${HabitStore.PTS_URGE} point" to palette.amber,
            (if (state.penaltyRelapseOn) "- gagal -${state.penaltyRelapse} point"
             else "- gagal tanpa denda") to palette.danger,
            (if (state.penaltyMissOn) "- lupa checkin -${state.penaltyMiss} point"
             else "- lupa checkin tanpa denda") to palette.danger
        ).forEach { (line, color) -> c.addView(tv(line, 11.5f, color)) }
        c.addView(btn("edit", palette.surface, palette.fgMuted, palette.border) {
            openHabitForm(h)
        }.apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        })
        return c
    }

    private fun toggleCheckin(h: HabitItem) {
        val today = HabitStore.startOfDay(System.currentTimeMillis())
        if (h.checkinDay == today) {
            h.checkinDay = 0L
            if (h.history[today] == 1) h.history.remove(today)
            HabitStore.logEvent(h, "checkin dibuka lagi")
            HabitStore.addPoints(state, "check-in dibuka lagi: ${h.name}", -state.ptsCheckin)
            saveAndRender(h.name); toast("check-in dibuka, poin ditarik")
        } else {
            h.checkinDay = today
            h.history[today] = 1
            HabitStore.logEvent(h, "checkin bersih")
            HabitStore.addPoints(state, "check-in bersih: ${h.name}", state.ptsCheckin)
            saveAndRender(h.name); toast("[x] bersih hari ini +${state.ptsCheckin} poin")
        }
    }

    private fun confirmRelapse(h: HabitItem) {
        askNote("$ gagal", "gagal karena apa?",
            listOf("stres", "bosan", "diajak teman", "lagi sendirian",
                "capek", "penasaran")) { note -> doRelapse(h, note) }
    }

    private fun doRelapse(h: HabitItem, note: String) {
        val days = h.cleanDays()
        val penalty = if (state.penaltyRelapseOn)
            minOf(state.balance, state.penaltyRelapse) else 0
        AlertDialog.Builder(this)
            .setTitle("Gagal / reset sober?")
            .setMessage(
                "Penghitung ${h.name} balik ke 0 hari (sekarang $days hari).\n" +
                    "Rekor terpanjang ${maxOf(h.soberRecord, days)} hari tetap kesimpan.\n" +
                    if (penalty > 0) "Denda −$penalty poin (saldo ${state.balance} → ${state.balance - penalty})."
                    else "Tanpa denda poin."
            )
            .setPositiveButton("Reset") { _, _ ->
                h.soberRecord = maxOf(h.soberRecord, days)
                h.relapseCount += 1
                HabitStore.logEvent(h, "gagal (reset dari $days hari)", note)
                h.soberStart = System.currentTimeMillis()
                h.soberDaysAwarded = 0
                h.checkinDay = 0L
                h.milestonesAwarded.clear()
                h.streak = 0
                if (state.penaltyRelapseOn && state.penaltyRelapse > 0)
                    HabitStore.addPoints(state, "denda gagal/reset sober: ${h.name}",
                        -state.penaltyRelapse, penalty = true)
                saveAndRender(h.name)
                toast("reset ke 0. mulai lagi, rekor ${h.soberRecord} hari jadi target")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- Hadiah ----------
    private fun hadiahPage(): View {
        val col = LinearLayout(this)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(tv("$ hadiah", 15f, palette.accent, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        col.addView(head)

        col.addView(card().apply {
            addView(tv("🎁 SALDO POIN", 11f, palette.fgMuted, true))
            addView(tv("${fmt(state.balance)} poin", 26f, palette.amber, true))
            addView(tv("total didapat ${fmt(state.totalEarned)} · dibelanjakan ${fmt(state.totalSpent)}" +
                " · denda ${fmt(state.totalPenalty)}", 11f, palette.fgMuted))
        })

        col.addView(sectionTitle("katalog --hadiah", "[${state.rewards.size} hadiah]"))
        state.rewards.forEach { r -> col.addView(rewardSwipeWrap(r, rewardCard(r))) }

        val claimed = state.rewards.filter { it.claimedCount > 0 }
        if (claimed.isNotEmpty()) {
            col.addView(sectionTitle("sudah diklaim"))
            col.addView(card().apply {
                claimed.forEach { r ->
                    val whenText = if (r.lastClaimed > 0)
                        " · terakhir " + SimpleDateFormat("d MMM", Locale("id", "ID"))
                            .format(Date(r.lastClaimed)) else ""
                    addView(tv("[x] ${r.icon} ${r.name} — diklaim ${r.claimedCount}×$whenText",
                        11.5f, palette.fg))
                }
            })
        }

        col.addView(sectionTitle("riwayat poin",
            if (riwayatHidden) "[disembunyikan · munculin]" else "[terbaru · sembunyiin]").apply {
            setOnClickListener { riwayatHidden = !riwayatHidden; renderAll() }
        })
        if (!riwayatHidden) col.addView(card().apply {
            if (state.history.isEmpty()) addView(tv("// belum ada riwayat", 11.5f, palette.fgMuted))
            state.history.take(30).forEach { e ->
                val row = LinearLayout(this@HabitActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                row.addView(tv(e.label, 11f, palette.fg).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(tv(if (e.amount >= 0) "+${e.amount}" else "${e.amount}", 11.5f,
                    if (e.amount >= 0) palette.accent else palette.danger, true))
                addView(row)
            }
        })
        return pageScroll(col)
    }

    /** Geser kiri kartu hadiah = edit. */
    private fun rewardSwipeWrap(r: RewardItem, cardView: View): View {
        (cardView.layoutParams as? LinearLayout.LayoutParams)?.setMargins(0, 0, 0, 0)
        val editBg = tv("edit", 14f, palette.accent, true).apply {
            gravity = Gravity.CENTER
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.accent, dp(1))
            layoutParams = FrameLayout.LayoutParams(dp(96),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END)
        }
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop

        val wrap = object : FrameLayout(this) {
            var downX = 0f
            var downY = 0f
            var dragging = false

            fun check(ev: MotionEvent) {
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (!dragging && dx < -slop && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX; downY = ev.rawY; dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> check(ev)
                }
                return dragging
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        check(ev)
                        if (dragging) cardView.translationX =
                            (ev.rawX - downX).coerceIn(-width.toFloat(), 0f)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                        dragging = false
                        if (ev.actionMasked == MotionEvent.ACTION_UP &&
                            cardView.translationX < -width * 0.35f) {
                            editingReward = r; formInputs.clear()
                            page = "FormHadiah"; renderAll()
                        } else cardView.animate().translationX(0f).setDuration(160).start()
                    }
                }
                return true
            }
        }

        wrap.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(10)) }
        wrap.addView(editBg); wrap.addView(cardView)
        return wrap
    }

    private fun rewardCard(r: RewardItem): View {
        val afford = state.balance >= r.price
        val c = card()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(tv(r.icon, 22f, palette.fg).apply {
            gravity = Gravity.CENTER; minWidth = dp(52); minHeight = dp(52)
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
        })
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(10), 0, dp(8), 0) }
        }
        mid.addView(tv(r.name, 13.5f, palette.accent, true))
        if (r.note.isNotEmpty()) mid.addView(tv(r.note, 10.5f, palette.fgMuted))
        if (r.claimedCount > 0) {
            val whenText = if (r.lastClaimed > 0)
                " · terakhir " + SimpleDateFormat("d MMM", Locale("id", "ID"))
                    .format(Date(r.lastClaimed)) else ""
            mid.addView(tv("[x] sudah diklaim ${r.claimedCount}×$whenText", 10.5f, palette.fgMuted))
        }
        row.addView(mid)
        row.addView(tv(fmt(r.price), 16f, palette.amber, true))
        c.addView(row)
        c.addView(progressBar(if (r.price > 0) state.balance.toFloat() / r.price else 1f))
        if (afford) {
            c.addView(btn("beli — ${fmt(r.price)} poin", palette.accent, palette.onAccent, palette.accent) {
                AlertDialog.Builder(this)
                    .setTitle("Beli hadiah?")
                    .setMessage("${r.icon} ${r.name}\nHarga ${fmt(r.price)} poin " +
                        "(saldo ${fmt(state.balance)} → ${fmt(state.balance - r.price)}).")
                    .setPositiveButton("Beli") { _, _ ->
                        state.balance -= r.price
                        state.totalSpent += r.price
                        r.claimedCount += 1
                        r.lastClaimed = System.currentTimeMillis()
                        state.history.add(0, com.ciro.alarm.data.PointEntry(
                            System.currentTimeMillis(), "beli hadiah: ${r.name}", -r.price))
                        saveAndRender("Hadiah ${r.name}")
                        toast("🎁 ${r.name} kebeli. nikmati, itu hasil rantai kamu")
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        } else {
            c.addView(tv("kurang ${fmt(r.price - state.balance)} poin lagi", 11.5f, palette.fgMuted, true))
        }
        run {
            c.addView(btn("rm hadiah", palette.surface, palette.danger, palette.danger) {
                AlertDialog.Builder(this)
                    .setTitle("Hapus hadiah?")
                    .setMessage("${r.icon} ${r.name} dihapus dari katalog.")
                    .setPositiveButton("Hapus") { _, _ ->
                        state.rewards.remove(r)
                        HabitStore.resetPointsIfEmpty(state)
                        saveAndRender("Hadiah ${r.name}")
                    }
                    .setNegativeButton("Batal", null).show()
            }.apply {
                setPadding(dp(8), dp(4), dp(8), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            })
        }
        return c
    }


    /** Pengaturan poin didapat sober: check-in + lewat 24 jam (jumlah bisa diatur). */
    private fun earnSettingsCard(showSober: Boolean = true, showHabit: Boolean = false): View {
        val c = card()
        fun earnRow(tag: String, title: String, desc: String,
                    amount: () -> Int, setAmount: (Int) -> Unit): LinearLayout {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.accent, dp(1))
            }
            box.addView(tv("[$tag] $title", 12.5f, palette.accent, true))
            box.addView(tv(desc, 10.5f, palette.fgMuted))
            val amtRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            }
            amtRow.addView(tv("POIN DIDAPAT", 10f, palette.fgMuted, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            amtRow.addView(btn("−5", palette.surface, palette.fg, palette.border) {
                setAmount((amount() - 5).coerceAtLeast(0)); saveAndRender("Poin didapat")
            }.apply { setPadding(dp(8), dp(5), dp(8), dp(5)) })
            val amtInput = EditText(this).apply {
                setText(amount().toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(5), dp(8), dp(5))
                layoutParams = LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(dp(6), 0, dp(6), 0) }
                TerminalTheme.styleText(this, palette.accent, 14f, true)
                TerminalTheme.applySharpBorder(this, palette.surface, palette.accent, dp(1))
                setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) {
                        val v = text.toString().toIntOrNull()
                        if (v != null && v != amount()) {
                            setAmount(v.coerceAtLeast(0)); saveAndRender("Poin didapat")
                        }
                    }
                }
            }
            amtRow.addView(amtInput)
            amtRow.addView(tv("poin", 11f, palette.fgMuted))
            amtRow.addView(btn("+5", palette.surface, palette.fg, palette.border) {
                setAmount(amount() + 5); saveAndRender("Poin didapat")
            }.apply {
                setPadding(dp(8), dp(5), dp(8), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(6), 0, 0, 0) }
            })
            box.addView(amtRow)
            return box
        }
        if (!showSober || showHabit) {
            val types = if (showHabit) listOf("sekali", "hitung", "durasi", "subtask")
                else listOf(formType)
            for (t in types) c.addView(earnRow(t, "poin didapat — $t",
                "dapat segini tiap habit $t mencapai targetnya. dibuka lagi = ditarik lagi.",
                { HabitStore.ptsFor(state, t) },
                { v -> when (t) {
                    "sekali" -> state.ptsSekali = v; "hitung" -> state.ptsHitung = v
                    "durasi" -> state.ptsDurasi = v; else -> state.ptsSubtask = v
                } }))
        }
        if (showSober) c.addView(earnRow("check-in", "poin saat check-in bersih",
            "dapat segini tiap pencet check-in bersih hari ini. dibuka lagi = ditarik lagi.",
            { state.ptsCheckin }, { state.ptsCheckin = it }))
        if (showSober) c.addView(earnRow("24 jam", "poin saat melewati 24 jam bersih",
            "dapat segini tiap penghitung bersih lewat kelipatan 24 jam, masuk sendiri.",
            { state.pts24h }, { state.pts24h = it }))
        return c
    }

    /** Pengaturan denda: saklar ON/OFF + jumlah (stepper + ketik langsung). */
    private fun penaltySettingsCard(showRelapse: Boolean, showMiss: Boolean): View {
        val c = card()
        fun penaltyRow(
            tag: String, title: String, desc: String,
            isOn: () -> Boolean, amount: () -> Int,
            setOn: (Boolean) -> Unit, setAmount: (Int) -> Unit, stepBy: Int
        ): LinearLayout {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.danger, dp(1))
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(tv("[$tag]", 10.5f, palette.danger, true))
            head.addView(tv(" $title", 12.5f, palette.danger, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            head.addView(btn(if (isOn()) "ON" else "OFF",
                if (isOn()) palette.accent else palette.surface,
                if (isOn()) palette.onAccent else palette.fgMuted,
                if (isOn()) palette.accent else palette.border) {
                setOn(!isOn()); saveAndRender("Denda poin")
            }.apply { setPadding(dp(12), dp(5), dp(12), dp(5)) })
            box.addView(head)
            box.addView(tv(desc, 10.5f, palette.fgMuted))
            val amtRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            }
            amtRow.addView(tv("JUMLAH DENDA", 10f, palette.fgMuted, true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            amtRow.addView(btn("−$stepBy", palette.surface, palette.fg, palette.border) {
                setAmount((amount() - stepBy).coerceAtLeast(0)); saveAndRender("Denda poin")
            }.apply { setPadding(dp(8), dp(5), dp(8), dp(5)) })
            val amtInput = EditText(this).apply {
                setText(amount().toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(5), dp(8), dp(5))
                layoutParams = LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(dp(6), 0, dp(6), 0) }
                TerminalTheme.styleText(this, palette.danger, 14f, true)
                TerminalTheme.applySharpBorder(this, palette.surface, palette.danger, dp(1))
                setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) {
                        val v = text.toString().toIntOrNull()
                        if (v != null && v != amount()) {
                            setAmount(v.coerceAtLeast(0)); saveAndRender("Denda poin")
                        }
                    }
                }
            }
            amtRow.addView(amtInput)
            amtRow.addView(tv("poin", 11f, palette.fgMuted))
            amtRow.addView(btn("+$stepBy", palette.surface, palette.fg, palette.border) {
                setAmount(amount() + stepBy); saveAndRender("Denda poin")
            }.apply {
                setPadding(dp(8), dp(5), dp(8), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(6), 0, 0, 0) }
            })
            box.addView(amtRow)
            return box
        }
        if (showRelapse) c.addView(penaltyRow(
            "reset", "gagal / reset sober",
            "penghitung balik 0 hari + saldo kepotong segini. rekor terpanjang tetap kesimpan.",
            { state.penaltyRelapseOn }, { state.penaltyRelapse },
            { state.penaltyRelapseOn = it }, { state.penaltyRelapse = it }, 10
        ))
        if (showMiss) c.addView(penaltyRow(
            "lupa", "lupa check-in",
            "ganti hari belum check-in bersih atau target habit tidak tercapai = kepotong sekali per habit. " +
                "hari bersih sober tidak reset, cuma poinnya kepotong. skip tidak kena.",
            { state.penaltyMissOn }, { state.penaltyMiss },
            { state.penaltyMissOn = it }, { state.penaltyMiss = it }, 5
        ))
        c.addView(tv(
            "// denda kepotong sendiri: gagal pas tombol reset dikonfirmasi, " +
                "lupa pas ganti hari. saldo tidak pernah minus — denda lebih gede " +
                "dari saldo = kepotong sampai 0. total denda sejauh ini ${fmt(state.totalPenalty)} poin.",
            10.5f, palette.fgMuted))
        return c
    }

    // ---------- Stats (konsistensi + rantai 35 hari) ----------
    private fun statsPage(): View {
        val col = LinearLayout(this)
        col.addView(tv("$ stats --habit", 15f, palette.accent, true))
        val today = HabitStore.startOfDay(System.currentTimeMillis())
        col.addView(sectionTitle("konsistensi 35 hari"))
        col.addView(card().apply {
            if (state.habits.isEmpty()) addView(tv("// belum ada habit", 11.5f, palette.fgMuted))
            state.habits.forEach { h ->
                var done = 0; var scheduled = 0
                for (i in 34 downTo 0) {
                    val day = today - i * 86_400_000L
                    if (HabitStore.startOfDay(h.createdAt) > day && h.history[day] == null) continue
                    if (!HabitStore.scheduledOn(h, day)) continue
                    scheduled += 1
                    if (h.history[day] == 1) done += 1
                }
                val pct = if (scheduled > 0) done * 100 / scheduled else 0
                val row = LinearLayout(this@HabitActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                row.addView(tv(h.name, 11.5f, palette.fg).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(tv("$done/$scheduled · $pct% · 🔥 ${h.streak}", 11.5f, palette.accent, true))
                addView(row)
                addView(progressBar(pct / 100f))
            }
        })
        col.addView(sectionTitle("rantai --35 hari"))
        state.habits.forEach { h ->
            col.addView(card().apply {
                val head = LinearLayout(this@HabitActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                head.addView(tv(h.name, 12.5f, palette.accent, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                head.addView(tv("🔥 ${h.streak} · rekor ${maxOf(h.bestStreak, h.streak)}",
                    11f, palette.amber, true))
                addView(head)
                // Grid 35 hari: 5 baris x 7, hari ini sel terakhir.
                for (r in 0 until 5) {
                    val row = LinearLayout(this@HabitActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(4), 0, 0) }
                    }
                    for (colIdx in 0 until 7) {
                        val ago = 34 - (r * 7 + colIdx)
                        val day = today - ago * 86_400_000L
                        val v = h.history[day]
                        val scheduled = HabitStore.scheduledOn(h, day)
                        row.addView(tv(when (v) { 1 -> "x"; 2 -> "s"; else -> "·" }, 11f,
                            if (v == 1) palette.onAccent else palette.fgMuted, v == 1).apply {
                            gravity = Gravity.CENTER; minHeight = dp(26)
                            layoutParams = LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                            ).apply { setMargins(if (colIdx == 0) 0 else dp(3), 0, 0, 0) }
                            TerminalTheme.applySharpBorder(this,
                                when {
                                    v == 1 -> palette.accent
                                    !scheduled -> palette.bg
                                    else -> palette.surfaceAlt
                                },
                                if (day == today) palette.amber else palette.border, dp(1))
                        })
                    }
                    addView(row)
                }
            })
        }
        col.addView(tv("// x = tercapai/check-in · s = skip (rantai beku) · · = bolong/belum",
            10.5f, palette.fgMuted))
        return pageScroll(col)
    }

    // ---------- Profil habit ----------
    private fun profilPage(): View {
        val col = LinearLayout(this)
        col.addView(tv("$ profil --habit", 15f, palette.accent, true))
        col.addView(card().apply {
            addView(tv("🎁 saldo ${fmt(state.balance)} poin", 14f, palette.amber, true))
            addView(tv("${state.habits.size} habit · ${state.rewards.size} hadiah · " +
                "total didapat ${fmt(state.totalEarned)} poin", 11.5f, palette.fgMuted))
        })
        col.addView(sectionTitle("mode"))
        col.addView(card().apply {
            addView(btn("↩ balik ke mode task", palette.surfaceAlt, palette.accent, palette.accent) {
                finish()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            addView(tv("// data habit & task satu aplikasi, satu backup Telegram.",
                10.5f, palette.fgMuted).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            })
        })
        col.addView(sectionTitle("pengaturan"))
        val prefs = getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE)
        val soberNight = prefs.getBoolean("habit_sober_checkin_night", true)
        col.addView(card().apply {
            val row = LinearLayout(this@HabitActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(tv("check-in sober tiap malam", 12f, palette.fg).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(btn(if (soberNight) "ON" else "OFF",
                if (soberNight) palette.accent else palette.surface,
                if (soberNight) palette.onAccent else palette.fgMuted,
                if (soberNight) palette.accent else palette.border) {
                prefs.edit().putBoolean("habit_sober_checkin_night", !soberNight).apply()
                renderAll()
            }.apply { setPadding(dp(12), dp(5), dp(12), dp(5)) })
            addView(row)
            addView(tv("// pengingat habit lewat task terhubung (alarm task yang sama). " +
                "habit tanpa task terhubung tidak bunyi sendiri.",
                10.5f, palette.fgMuted).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            })
        })
        col.addView(sectionTitle("sinkron --backup"))
        col.addView(card().apply {
            addView(tv("habit, poin, dan hadiah ikut backup Telegram CiroTask " +
                "(file .cirotask yang sama).", 11.5f, palette.fg))
            addView(btn("\$ backup sekarang", palette.surfaceAlt, palette.accent, palette.accent) {
                BackupManager.triggerAutoBackup(
                    this@HabitActivity, repo.exportBackupJson(), "Mode Habit", "edit")
                toast("backup habit + task dikirim ke Telegram")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            })
        })
        return pageScroll(col)
    }

    // ---------- form habit ----------
    private fun openHabitForm(existing: HabitItem?) {
        editingHabitId = existing?.id
        formType = existing?.type ?: "sekali"
        formRepeat = existing?.repeat ?: "setiap hari"
        formLinked = existing?.linkedTaskId?.isNotEmpty() ?: true
        formInputs.clear()
        page = "FormHabit"
        renderAll()
    }

    private fun habitFormPage(): View {
        val existing = state.habits.firstOrNull { it.id == editingHabitId }
        val col = LinearLayout(this)
        col.addView(tv(if (existing == null) "$ tambah habit" else "$ edit habit",
            15f, palette.accent, true))
        col.addView(fieldLabel("nama habit"))
        col.addView(input("name", "cth. Minum air putih", existing?.name ?: ""))

        col.addView(fieldLabel("tipe habit"))
        val types = listOf(
            "sekali" to "[x] sekali\n1x pencet · 1/1 kali",
            "hitung" to "[+] hitung\ntarget angka · 6/8 cangkir",
            "durasi" to "[+] durasi\ntarget waktu · 35/30 mnt",
            "subtask" to "[+] subtask\nchip anak · Lari 1 · Yoga 1 · Tenis 0",
            "sober" to "[∞] sober — pantang\npenghitung hari bersih jalan sendiri · " +
                "milestone 1 · 3 · 7 · 14 · 30 · 60 · 90 hari · gagal = reset + denda poin, rekor tetap"
        )
        var i = 0
        while (i < types.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in 0..1) {
                if (i + j >= types.size) break
                val (key, label) = types[i + j]
                val wide = key == "sober"
                row.addView(TextView(this).apply {
                    text = label; setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, if (wide) 2f else 1f
                    ).apply { setMargins(if (j == 0) 0 else dp(6), 0, 0, dp(6)) }
                    TerminalTheme.styleText(this,
                        if (formType == key) palette.accent else palette.fg,
                        11.5f, formType == key)
                    TerminalTheme.applySharpBorder(this,
                        if (formType == key) palette.surfaceAlt else palette.surface,
                        if (formType == key) palette.accent else palette.border, dp(1))
                    setOnClickListener { formType = key; renderAll() }
                })
                if (wide) break
            }
            col.addView(row)
            i += if (types[i].first == "sober") 1 else 2
        }

        when (formType) {
            "hitung", "durasi" -> {
                col.addView(fieldLabel("target"))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(fieldLabel("angka"))
                    addView(input("target", "8",
                        (existing?.target ?: if (formType == "durasi") 30 else 8).toString(), true))
                })
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(8), 0, 0, 0) }
                    addView(fieldLabel("satuan"))
                    addView(input("unit", if (formType == "durasi") "mnt" else "cangkir",
                        existing?.unit ?: if (formType == "durasi") "mnt" else "cangkir"))
                })
                row.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(8), 0, 0, 0) }
                    addView(fieldLabel("+ per pencet"))
                    addView(input("step", "1", (existing?.step ?: 1).toString(), true))
                })
                col.addView(row)
            }
            "subtask" -> {
                col.addView(fieldLabel("target"))
                col.addView(input("target", "3x seminggu — angka target",
                    (existing?.target ?: 3).toString(), true))
                col.addView(fieldLabel("daftar subtask (pisah koma)"))
                col.addView(input("subs", "Lari, Yoga, Tenis",
                    existing?.subs?.joinToString(", ") { it.name } ?: "Lari, Yoga, Tenis"))
            }
            "sober" -> {
                col.addView(fieldLabel("sudah bersih berapa hari"))
                col.addView(input("cleanDays", "0",
                    (existing?.cleanDays() ?: 0).toString(), true))
                col.addView(fieldLabel("hemat per hari (Rp)"))
                col.addView(input("savePerDay", "10000",
                    (existing?.savePerDay ?: 0).toString(), true))
                col.addView(fieldLabel("alasan"))
                col.addView(input("reason", "napas enteng, dompet aman", existing?.reason ?: ""))
            }
        }

        col.addView(fieldLabel("jam pengingat"))
        col.addView(input("reminder", "07.00", existing?.reminderTime ?: "07.00"))

        if (formType != "sober") {
            col.addView(fieldLabel("pengulangan"))
            val repeats = listOf("setiap hari", "hari kerja", "tiap 2 hari", "tiap minggu")
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val inner = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            repeats.forEach { r ->
                inner.addView(chip(r, formRepeat == r) { formRepeat = r; renderAll() })
            }
            scroll.addView(inner); row.addView(scroll)
            col.addView(row)
        }

        col.addView(fieldLabel("terhubung ke task"))
        val linkCard = card()
        val linkRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        linkRow.addView(tv("buat task berulang\nmuncul juga di mode task, centangnya sinkron",
            11.5f, palette.fg).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        linkRow.addView(btn(if (formLinked) "ON" else "OFF",
            if (formLinked) palette.accent else palette.surface,
            if (formLinked) palette.onAccent else palette.fgMuted,
            if (formLinked) palette.accent else palette.border) {
            formLinked = !formLinked; renderAll()
        }.apply { setPadding(dp(12), dp(5), dp(12), dp(5)) })
        linkCard.addView(linkRow)
        col.addView(linkCard)

        col.addView(fieldLabel("poin didapat"))
        col.addView(earnSettingsCard(showSober = formType == "sober"))
        // Denda juga di form tambah/edit habit, sinkron mode edit Hadiah.
        col.addView(fieldLabel("denda poin"))
        col.addView(penaltySettingsCard(
            showRelapse = formType == "sober",
            showMiss = true
        ))

        col.addView(btn(if (existing == null) "\$ Tambah Habit" else "\$ Simpan Habit",
            palette.accent, palette.onAccent, palette.accent) {
            saveHabitForm(existing)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(10), dp(13), dp(10), dp(13))
        })
        if (existing != null) {
            col.addView(btn("hapus habit", palette.surface, palette.danger, palette.danger) {
                AlertDialog.Builder(this)
                    .setTitle("Hapus habit?")
                    .setMessage("${existing.name} dihapus. Kalau habit dan hadiah habis semua, poin dan riwayatnya ikut reset.")
                    .setPositiveButton("Hapus") { _, _ ->
                        state.habits.remove(existing)
                        HabitStore.resetPointsIfEmpty(state)
                        page = "Hari Ini"; saveAndRender(existing.name)
                    }
                    .setNegativeButton("Batal", null).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(8), 0, 0) }
            })
        }
        col.addView(btn("batal", palette.surface, palette.fgMuted, palette.border) {
            page = "Hari Ini"; renderAll()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        })
        return pageScroll(col)
    }

    private fun saveHabitForm(existing: HabitItem?) {
        fun text(key: String) = formInputs[key]?.text?.toString()?.trim() ?: ""
        val name = text("name")
        if (name.isEmpty()) { toast("nama habit kosong"); return }
        val h = existing ?: HabitItem(name = name, type = formType)
        h.name = name
        h.type = formType
        h.reminderTime = text("reminder")
        h.repeat = if (formType == "sober") "setiap hari" else formRepeat
        when (formType) {
            "sekali" -> { h.target = 1; h.unit = "kali"; h.step = 1 }
            "hitung", "durasi" -> {
                h.target = text("target").toIntOrNull()?.coerceAtLeast(1) ?: 1
                h.unit = text("unit").ifEmpty { if (formType == "durasi") "mnt" else "kali" }
                h.step = text("step").toIntOrNull()?.coerceAtLeast(1) ?: 1
            }
            "subtask" -> {
                h.target = text("target").toIntOrNull()?.coerceAtLeast(1) ?: 3
                h.unit = "kali"; h.step = 1
                val names = text("subs").split(",").map { it.trim() }.filter { it.isNotEmpty() }
                val oldCounts = h.subs.associate { it.name to it.count }
                h.subs = names.map { HabitSub(it, oldCounts[it] ?: 0) }.toMutableList()
                h.progress = h.subs.sumOf { it.count }
            }
            "sober" -> {
                val cleanDays = text("cleanDays").toIntOrNull()?.coerceAtLeast(0) ?: 0
                if (existing == null || cleanDays != h.cleanDays()) {
                    h.soberStart = System.currentTimeMillis() - cleanDays * 86_400_000L
                    h.milestonesAwarded = HabitStore.MILESTONES
                        .filter { cleanDays >= it.first }.map { it.first }.toMutableSet()
                    h.soberDaysAwarded = cleanDays
                }
                h.savePerDay = text("savePerDay").toIntOrNull()?.coerceAtLeast(0) ?: 0
                h.reason = text("reason")
                h.target = 1; h.unit = "hari"
                if (h.soberRecord < cleanDays) h.soberRecord = cleanDays
            }
        }
        HabitStore.syncPeriod(h)
        if (existing == null) state.habits.add(h)
        // Terhubung ke task: buat task berulang sederhana (alarm task yang
        // bunyi, centang habit -> task selesai; task selesai -> habit
        // tercapai saat mode habit dibuka).
        if (formLinked && h.linkedTaskId.isEmpty() && !h.isSober()) {
            val timeParts = h.reminderTime.replace(':', '.').split(".")
            val hour = timeParts.getOrNull(0)?.toIntOrNull() ?: -1
            val minute = timeParts.getOrNull(1)?.toIntOrNull() ?: 0
            val task = TaskItem(
                title = h.name, categoryCode = "MED",
                dateMillis = HabitStore.startOfDay(System.currentTimeMillis()),
                timeHour = hour, timeMinute = if (hour >= 0) minute else -1,
                reminderEnabled = hour >= 0, reminderMinutes = if (hour >= 0) 0 else -1,
                repeatUnit = when (h.repeat) {
                    "tiap minggu" -> RepeatUnit.WEEK
                    else -> RepeatUnit.DAY
                },
                repeatInterval = if (h.repeat == "tiap 2 hari") 2 else 1,
                repeatDays = if (h.repeat == "hari kerja")
                    listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
                        Calendar.THURSDAY, Calendar.FRIDAY) else emptyList(),
                notes = "task terhubung habit ${h.name}"
            )
            repo.upsertTask(task)
            AlarmScheduler.schedule(this, task)
            h.linkedTaskId = task.id
        }
        if (!formLinked) h.linkedTaskId = ""
        page = "Hari Ini"
        editingHabitId = null
        saveAndRender(h.name)
        toast(if (existing == null) "habit $name ditambah" else "habit $name disimpan")
    }

    // ---------- form hadiah ----------
    private fun rewardFormPage(): View {
        val col = LinearLayout(this)
        val editing = editingReward
        col.addView(tv(if (editing == null) "\$ tambah hadiah" else "\$ edit hadiah", 15f, palette.accent, true))
        col.addView(fieldLabel("nama hadiah"))
        col.addView(input("rname", "cth. Beli buku baru", editing?.name ?: ""))
        col.addView(fieldLabel("ikon"))
        col.addView(input("ricon", "🎁", editing?.icon ?: "🎁"))
        col.addView(fieldLabel("harga poin"))
        col.addView(input("rprice", "250", editing?.price?.toString() ?: "250", true))
        col.addView(fieldLabel("catatan"))
        col.addView(input("rnote", "buat apa hadiah ini", editing?.note ?: ""))
        col.addView(btn(if (editing == null) "\$ Tambah Hadiah" else "\$ Simpan Hadiah", palette.accent, palette.onAccent, palette.accent) {
            fun text(key: String) = formInputs[key]?.text?.toString()?.trim() ?: ""
            val name = text("rname")
            val price = text("rprice").toIntOrNull()?.coerceAtLeast(1) ?: 0
            if (name.isEmpty() || price <= 0) { toast("nama/harga hadiah belum bener"); return@btn }
            if (editing != null) {
                val target = state.rewards.firstOrNull { it.id == editing.id } ?: editing
                target.name = name; target.icon = text("ricon").ifEmpty { "🎁" }
                target.price = price; target.note = text("rnote")
                editingReward = null
            } else state.rewards.add(RewardItem(
                name = name, icon = text("ricon").ifEmpty { "🎁" },
                price = price, note = text("rnote")))
            page = "Hadiah"
            saveAndRender("Hadiah $name")
            toast(if (state.balance >= price) "hadiah ditambah — saldo cukup, bisa langsung beli"
                else "hadiah ditambah — kurang ${fmt(price - state.balance)} poin")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(10), dp(13), dp(10), dp(13))
        })
        col.addView(btn("batal", palette.surface, palette.fgMuted, palette.border) {
            editingReward = null; page = "Hadiah"; renderAll()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
        })
        return pageScroll(col)
    }
}
