package com.ciro.alarm.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.ciro.alarm.data.SubTask
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Halaman detail TERPISAH ala TickTick, tapi khas CiroTask: catatan dan
 * subtask TIDAK gabung satu halaman. Floating [catatan] membuka mode
 * "note" (judul gede + Deskripsi saja), floating [subtask] membuka
 * mode "subtask" (judul gede + checklist saja). Judul, catatan, dan
 * subtask diedit langsung di halaman ini dan tersimpan otomatis
 * (debounce + saat keluar), tanpa tombol simpan dan tanpa form edit.
 */
class TaskDetailActivity : AppCompatActivity() {
    private lateinit var repo: TaskRepository
    private lateinit var palette: TerminalPalette
    private lateinit var task: TaskItem
    private var mode = MODE_NOTE

    private lateinit var titleEt: EditText
    private var noteEt: EditText? = null
    private var tagTv: TextView? = null
    private var tags: List<String> = emptyList()

    private val subtasks = mutableListOf<SubTask>()
    private var subContainer: LinearLayout? = null
    private var subCountTv: TextView? = null

    private val saveHandler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { saveNow() }

    // Riwayat undo/redo catatan (snapshot teks, bukan per ketikan).
    private val noteHistory = mutableListOf<String>()
    private var noteHistoryIndex = 0
    private var applyingHistory = false
    private val historyHandler = Handler(Looper.getMainLooper())
    private val historyRunnable = Runnable { pushHistory() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        palette = TerminalTheme.palette(repo.getThemeMode())
        TerminalTheme.applySystemBars(window, palette)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_NOTE
        val taskId = intent.getStringExtra(EXTRA_TASK_ID)
        val found = repo.getTasks().find { it.id == taskId }
        if (found == null) {
            Toast.makeText(this, "task tidak ditemukan", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        task = found
        tags = task.tags
        subtasks.addAll(task.subtasks)
        if (mode == MODE_SUBTASK && subtasks.isEmpty()) subtasks.add(SubTask(title = ""))
        noteHistory.add(task.notes)
        buildUi()
    }

    override fun onPause() {
        super.onPause()
        saveHandler.removeCallbacks(saveRunnable)
        if (::task.isInitialized) saveNow()
    }

    override fun onDestroy() {
        saveHandler.removeCallbacks(saveRunnable)
        historyHandler.removeCallbacks(historyRunnable)
        super.onDestroy()
    }

    // ---------- simpan otomatis ----------
    private fun scheduleSave() {
        saveHandler.removeCallbacks(saveRunnable)
        saveHandler.postDelayed(saveRunnable, 600)
    }

    private fun saveNow() {
        if (!::titleEt.isInitialized) return
        val newTitle = titleEt.text.toString().trim().ifBlank { task.title }
        val updated = if (mode == MODE_NOTE) {
            task.copy(
                title = newTitle,
                notes = noteEt?.text?.toString()?.trim() ?: task.notes,
                tags = tags
            )
        } else {
            task.copy(
                title = newTitle,
                subtasks = subtasks
                    .filter { it.title.isNotBlank() }
                    .map { it.copy(title = it.title.trim()) }
            )
        }
        if (updated != task) {
            repo.upsertTask(updated)
            task = updated
        }
    }

    // ---------- UI ----------
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }

        // Bar atas: ‹ balik · $ --catatan/--subtask · tersimpan otomatis
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        topBar.addView(TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            minWidth = dp(36); minHeight = dp(36)
            contentDescription = "Balik ke daftar task"
            isClickable = true; isFocusable = true
            TerminalTheme.styleText(this, palette.accent, 20f, true)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            setOnClickListener { finish() }
        })
        topBar.addView(TextView(this).apply {
            text = TerminalTheme.amberDollar(
                if (mode == MODE_NOTE) "  \$ --catatan" else "  \$ --subtask", palette
            )
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.accent, 13f, true)
        })
        topBar.addView(TextView(this).apply {
            text = "tersimpan otomatis"
            TerminalTheme.styleText(this, palette.fgMuted, 9.5f, false)
        })
        root.addView(topBar)
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(palette.border)
        })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        // Judul gede, bisa diedit langsung (ala TickTick).
        titleEt = EditText(this).apply {
            setText(task.title)
            hint = "Judul task"
            setHintTextColor(palette.fgMuted)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, dp(4))
            maxLines = 3
            imeOptions = EditorInfo.IME_ACTION_NEXT
            TerminalTheme.styleText(this, palette.fg, 20f, true)
            addTextChangedListener(simpleWatcher { scheduleSave() })
        }
        col.addView(titleEt)

        // Konteks kecil: kategori · tanggal/jam.
        val catName = repo.getCategories().find { it.code == task.categoryCode }?.name
            ?: task.categoryCode
        val dateStr = if (task.dateMillis > 0) {
            val idLocale = Locale("id", "ID")
            val day = SimpleDateFormat("d MMM yyyy", idLocale).format(Date(task.dateMillis))
            if (task.timeHour >= 0)
                day + String.format(Locale.getDefault(), " %02d:%02d", task.timeHour, task.timeMinute)
            else day
        } else "tanpa tanggal"
        col.addView(TextView(this).apply {
            text = "$catName · $dateStr"
            setPadding(0, 0, 0, dp(14))
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        })

        if (mode == MODE_NOTE) buildNote(col) else buildSubtasks(col)

        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(col)
        })
        if (mode == MODE_NOTE) root.addView(noteToolbar())
        setContentView(root)

        // Mode tambah (kosong): langsung siap nulis.
        when {
            mode == MODE_NOTE && task.notes.isBlank() -> noteEt?.let { focusWithKeyboard(it) }
            mode == MODE_SUBTASK && task.subtasks.isEmpty() ->
                col.post { renderSubtasks(focusIndex = 0) }
        }
    }

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        letterSpacing = 0.05f
        setPadding(0, dp(2), 0, dp(8))
        TerminalTheme.styleText(this, palette.accent, 11f, true)
    }

    // ---------- halaman CATATAN saja ----------
    private fun buildNote(col: LinearLayout) {
        col.addView(sectionLabel("--CATATAN"))
        val et = EditText(this).apply {
            setText(task.notes)
            hint = "Deskripsi"
            setHintTextColor(palette.fgMuted)
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            gravity = Gravity.TOP
            minHeight = dp(320)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            TerminalTheme.styleText(this, palette.fg, 13.5f, false)
            setLineSpacing(0f, 1.35f)
            addTextChangedListener(simpleWatcher {
                scheduleSave()
                if (!applyingHistory) {
                    historyHandler.removeCallbacks(historyRunnable)
                    historyHandler.postDelayed(historyRunnable, 600)
                }
            })
        }
        noteEt = et
        col.addView(et)
        tagTv = TextView(this).apply {
            setPadding(0, dp(14), 0, 0)
            TerminalTheme.styleText(this, palette.amber, 11f, true)
        }
        col.addView(tagTv)
        renderTags()
    }

    private fun renderTags() {
        val tv = tagTv ?: return
        tv.text = if (tags.isEmpty()) "" else tags.joinToString("  ") { "#$it" }
        tv.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun noteToolbar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.surface)
        }
        bar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(palette.border)
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        fun tool(label: String, desc: String, onClick: () -> Unit) {
            row.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                minWidth = dp(44); minHeight = dp(36)
                setPadding(dp(6), 0, dp(6), 0)
                contentDescription = desc
                isClickable = true; isFocusable = true
                TerminalTheme.styleText(this, palette.fg, 12f, true)
                setOnClickListener { onClick() }
            })
        }
        tool("# tag", "Edit tag") { showTagDialog() }
        tool("A", "Format catatan") { showFormatDialog() }
        tool("undo", "Urungkan") { undoNote() }
        tool("redo", "Ulangi") { redoNote() }
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        tool("⌄", "Sembunyikan keyboard") { hideKeyboard() }
        bar.addView(row)
        return bar
    }

    private fun showTagDialog() {
        val et = EditText(this).apply {
            setText(tags.joinToString(", ") { "#$it" })
            hint = "#tag, #tag2"
            setHintTextColor(palette.fgMuted)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            TerminalTheme.styleText(this, palette.fg, 12.5f, false)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(4))
            addView(et)
        }
        AlertDialog.Builder(this)
            .setTitle("\$ tag --edit")
            .setView(wrap)
            .setPositiveButton("Simpan") { _, _ ->
                tags = TaskItem.parseTags(et.text.toString())
                renderTags()
                scheduleSave()
            }
            .setNegativeButton("Batal", null)
            .show()
        focusWithKeyboard(et)
    }

    private fun showFormatDialog() {
        val options = arrayOf(
            "tebal  **teks**", "miring  *teks*", "daftar  - baris", "kotak  [ ] baris"
        )
        AlertDialog.Builder(this)
            .setTitle("\$ format --catatan")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> wrapSelection("**")
                    1 -> wrapSelection("*")
                    2 -> prefixLine("- ")
                    else -> prefixLine("[ ] ")
                }
            }
            .show()
    }

    private fun wrapSelection(marker: String) {
        val et = noteEt ?: return
        val start = et.selectionStart.coerceAtLeast(0)
        val end = et.selectionEnd.coerceAtLeast(start)
        val selected = et.text.substring(start, end)
        et.text.replace(start, end, marker + selected + marker)
        val cursor = if (selected.isEmpty()) start + marker.length
            else start + marker.length + selected.length + marker.length
        et.setSelection(cursor.coerceAtMost(et.text.length))
        focusWithKeyboard(et)
    }

    private fun prefixLine(prefix: String) {
        val et = noteEt ?: return
        val cursor = et.selectionStart.coerceAtLeast(0)
        val lineStart = et.text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)) + 1
        et.text.insert(lineStart, prefix)
        et.setSelection((cursor + prefix.length).coerceAtMost(et.text.length))
        focusWithKeyboard(et)
    }

    private fun pushHistory() {
        val current = noteEt?.text?.toString() ?: return
        if (noteHistory.getOrNull(noteHistoryIndex) == current) return
        while (noteHistory.size > noteHistoryIndex + 1) {
            noteHistory.removeAt(noteHistory.lastIndex)
        }
        noteHistory.add(current)
        noteHistoryIndex = noteHistory.lastIndex
    }

    private fun applyHistory() {
        val et = noteEt ?: return
        applyingHistory = true
        et.setText(noteHistory[noteHistoryIndex])
        et.setSelection(et.text.length)
        applyingHistory = false
        scheduleSave()
    }

    private fun undoNote() {
        pushHistory()
        if (noteHistoryIndex > 0) {
            noteHistoryIndex--
            applyHistory()
        }
    }

    private fun redoNote() {
        if (noteHistoryIndex < noteHistory.lastIndex) {
            noteHistoryIndex++
            applyHistory()
        }
    }

    // ---------- halaman SUBTASK saja ----------
    private fun buildSubtasks(col: LinearLayout) {
        subCountTv = sectionLabel("")
        col.addView(subCountTv)
        subContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(subContainer)
        col.addView(TextView(this).apply {
            text = "+ tambah subtask"
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            isClickable = true; isFocusable = true
            TerminalTheme.styleText(this, palette.accent, 11.5f, true)
            background = dashedBg()
            setOnClickListener {
                subtasks.add(SubTask(title = ""))
                renderSubtasks(focusIndex = subtasks.lastIndex)
            }
        })
        renderSubtasks()
    }

    private fun updateSubCount() {
        val real = subtasks.filter { it.title.isNotBlank() }
        subCountTv?.text = "--SUBTASK [${real.count { it.isDone }}/${real.size} selesai]"
    }

    private fun renderSubtasks(focusIndex: Int = -1) {
        val container = subContainer ?: return
        updateSubCount()
        container.removeAllViews()
        subtasks.forEachIndexed { idx, st ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            // Kotak centang [ ]/[x] ala terminal.
            row.addView(TextView(this).apply {
                text = if (st.isDone) "[x]" else "[ ]"
                minWidth = dp(36)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(6))
                contentDescription =
                    if (st.isDone) "Subtask selesai, tekan untuk batalkan"
                    else "Tekan untuk selesaikan subtask"
                isClickable = true; isFocusable = true
                TerminalTheme.styleText(
                    this, if (st.isDone) palette.amber else palette.accent, 13f, true
                )
                setOnClickListener {
                    subtasks[idx] = subtasks[idx].copy(isDone = !subtasks[idx].isDone)
                    renderSubtasks()
                    scheduleSave()
                }
            })
            // Judul subtask diedit langsung di barisnya; Enter = subtask baru.
            val et = EditText(this).apply {
                setText(st.title)
                hint = "subtask"
                setHintTextColor(palette.fgMuted)
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(dp(2), dp(6), dp(2), dp(6))
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_NEXT
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(
                    this, if (st.isDone) palette.fgMuted else palette.fg, 12.5f, false
                )
                if (st.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                addTextChangedListener(simpleWatcher {
                    if (idx in subtasks.indices) {
                        subtasks[idx] = subtasks[idx].copy(title = text.toString())
                    }
                    updateSubCount()
                    scheduleSave()
                })
                setOnEditorActionListener { _, actionId, event ->
                    val enter = actionId == EditorInfo.IME_ACTION_NEXT ||
                        actionId == EditorInfo.IME_ACTION_DONE ||
                        (event?.keyCode == KeyEvent.KEYCODE_ENTER &&
                            event.action == KeyEvent.ACTION_DOWN)
                    if (enter) {
                        post {
                            subtasks.add(idx + 1, SubTask(title = ""))
                            renderSubtasks(focusIndex = idx + 1)
                            scheduleSave()
                        }
                        true
                    } else false
                }
            }
            row.addView(et)
            // Pegangan geser ≡: tahan + seret buat urutkan.
            row.addView(TextView(this).apply {
                text = "≡"
                minWidth = dp(36)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(6))
                contentDescription = "Tahan dan seret untuk urutkan subtask"
                TerminalTheme.styleText(this, palette.fgMuted, 15f, true)
                setOnTouchListener(gripTouchListener(idx, row))
            })
            // Hapus subtask.
            row.addView(TextView(this).apply {
                text = "×"
                minWidth = dp(32)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(6))
                contentDescription = "Hapus subtask"
                isClickable = true; isFocusable = true
                TerminalTheme.styleText(this, palette.danger, 14f, true)
                setOnClickListener {
                    if (idx in subtasks.indices) subtasks.removeAt(idx)
                    if (subtasks.isEmpty()) subtasks.add(SubTask(title = ""))
                    renderSubtasks()
                    scheduleSave()
                }
            })
            container.addView(row)
            if (idx == focusIndex) {
                et.post {
                    et.requestFocus()
                    et.setSelection(et.text.length)
                    showKeyboard(et)
                }
            }
        }
    }

    /** Seret baris subtask pakai pegangan ≡; lepas = urutan baru tersimpan. */
    private fun gripTouchListener(index: Int, row: View): View.OnTouchListener {
        var downY = 0f
        var target = index
        return View.OnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    target = index
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    row.elevation = dp(4).toFloat()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downY
                    row.translationY = dy
                    val rowH = row.height.coerceAtLeast(1)
                    target = (index + (dy / rowH).roundToInt())
                        .coerceIn(0, subtasks.lastIndex.coerceAtLeast(0))
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    row.translationY = 0f
                    row.elevation = 0f
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (e.actionMasked == MotionEvent.ACTION_UP &&
                        target != index && index in subtasks.indices
                    ) {
                        val moved = subtasks.removeAt(index)
                        subtasks.add(target.coerceIn(0, subtasks.size), moved)
                        renderSubtasks()
                        scheduleSave()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ---------- helper ----------
    private fun dashedBg() = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
        cornerRadius = 4f * resources.displayMetrics.density
        setColor(palette.surface)
        setStroke(
            dp(1), palette.accent,
            5f * resources.displayMetrics.density,
            4f * resources.displayMetrics.density
        )
    }

    private fun simpleWatcher(onChange: () -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { onChange() }
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun focusWithKeyboard(view: View) {
        view.post {
            view.requestFocus()
            if (view is EditText) view.setSelection(view.text.length)
            showKeyboard(view)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_MODE = "mode"
        const val MODE_NOTE = "note"
        const val MODE_SUBTASK = "subtask"
    }
}
