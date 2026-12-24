package com.ciro.alarm.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.animation.LinearInterpolator
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.TaskItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

sealed class TaskRow {
    // key = kunci stabil untuk prefs collapse (collapse_task_<key>);
    // title = judul yang ditampilkan. Default key = title biar pemanggil
    // lama (header kosong) tidak berubah perilaku.
    data class Header(
        val title: String, val count: Int, val collapsed: Boolean = false,
        val key: String = title
    ) : TaskRow()
    data class Task(val item: TaskItem) : TaskRow()
}

class DashedLineView(ctx: android.content.Context, private val vertical: Boolean = false) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val p = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = d
        pathEffect = DashPathEffect(floatArrayOf(3f * d, 3f * d), 0f)
    }
    var lineColor: Int = 0
        set(v) { field = v; p.color = v; invalidate() }

    override fun onDraw(c: Canvas) {
        if (vertical) c.drawLine(width / 2f, 0f, width / 2f, height.toFloat(), p)
        else c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, p)
    }
}

/**
 * #tag di dalam kotak garis putus-putus amber seperti mockup, bukan cuma
 * tulisan. ReplacementSpan menggambar sendiri teks + kotaknya di dalam
 * baris meta (baris 2: #tag + pin).
 */
class DashedTagSpan(
    ctx: android.content.Context,
    private val textColor: Int,
    private val borderColor: Int
) : ReplacementSpan() {
    private val density = ctx.resources.displayMetrics.density
    private val padX = 5f * density
    private val padY = 2f * density
    private val boldMono = TerminalTheme.monoBold(ctx)

    private fun textPaint(base: Paint): Paint = Paint(base).apply {
        typeface = boldMono
        color = textColor
    }

    override fun getSize(
        paint: Paint, text: CharSequence?, start: Int, end: Int,
        fm: Paint.FontMetricsInt?
    ): Int {
        val p = textPaint(paint)
        if (fm != null) {
            val m = p.fontMetricsInt
            fm.ascent = m.ascent - padY.toInt()
            fm.descent = m.descent + padY.toInt()
            fm.top = fm.ascent
            fm.bottom = fm.descent
        }
        val w = if (text == null) 0f else p.measureText(text, start, end)
        return kotlin.math.ceil(w + padX * 2).toInt()
    }

    override fun draw(
        canvas: Canvas, text: CharSequence?, start: Int, end: Int,
        x: Float, top: Int, y: Int, bottom: Int, paint: Paint
    ) {
        if (text == null) return
        val p = textPaint(paint)
        val textW = p.measureText(text, start, end)
        val rect = android.graphics.RectF(
            x,
            y + p.fontMetrics.ascent - padY,
            x + textW + padX * 2,
            y + p.fontMetrics.descent + padY
        )
        // Isi amber sangat tipis seperti mockup, lalu garis putus-putus.
        canvas.drawRect(rect, Paint().apply {
            style = Paint.Style.FILL
            color = ColorUtils.setAlphaComponent(borderColor, 18)
        })
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
            color = borderColor
            pathEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
        })
        canvas.drawText(text, start, end, x + padX, y.toFloat(), p)
    }
}

/**
 * Border nyala berputar untuk kartu task terdekat (eksperimen mockup):
 * segmen hijau-amber (SweepGradient) mengelilingi kartu sambil glow.
 * Sudut digerakkan animator di adapter; drawable ini hanya menggambar.
 */
class RotatingBorderDrawable(
    private val fill: Int,
    private val accent: Int,
    private val amber: Int,
    private val baseBorder: Int,
    private val density: Float
) : Drawable() {
    var angle: Float = 0f
        set(v) { field = v; invalidateSelf() }
    private val fillPaint = Paint().apply { style = Paint.Style.FILL; color = fill }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = density; color = baseBorder
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var gradient: SweepGradient? = null
    private val matrix = Matrix()

    override fun onBoundsChange(bounds: Rect) {
        gradient = SweepGradient(
            bounds.exactCenterX(), bounds.exactCenterY(),
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 0),
                accent, amber,
                ColorUtils.setAlphaComponent(amber, 0),
                ColorUtils.setAlphaComponent(accent, 0)
            ),
            floatArrayOf(0f, 0.18f, 0.32f, 0.5f, 1f)
        )
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val r = 4f * density
        val rect = RectF(b.left + density, b.top + density, b.right - density, b.bottom - density)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        canvas.drawRoundRect(rect, r, r, basePaint)
        val g = gradient ?: return
        matrix.setRotate(angle, b.exactCenterX(), b.exactCenterY())
        g.setLocalMatrix(matrix)
        // Glow lebar redup di bawah garis terang 2dp.
        glowPaint.shader = g
        glowPaint.strokeWidth = 5f * density
        glowPaint.alpha = 70
        canvas.drawRoundRect(rect, r, r, glowPaint)
        linePaint.shader = g
        linePaint.strokeWidth = 2f * density
        linePaint.alpha = 255
        canvas.drawRoundRect(rect, r, r, linePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Kartu task gaya mockup terminal + aksi geser:
 * - geser kanan penuh (>55% lebar) = auto selesai
 * - geser kiri penuh = hapus (undo di Snackbar pemanggil)
 * - geser separuh = berhenti terbuka, muncul tombol sesuai slot Profil
 *   (seimbang 3 lawan 3; default geser kanan = edit+selesai+tanggal
 *    [menu di kiri, edit paling kiri], geser kiri = wontdo+pin+hapus
 *    [menu di kanan]; slot kosong disembunyikan)
 * - tap kartu = BUKAN edit lagi: muncul 2 kotak floating kecil nempel
 *   kartu (catatan + subtask, isinya menyesuaikan ada/belum ada),
 *   tap lagi = floating tutup. Edit lewat menu geser.
 * - tap [ ] = selesai, tap subtask = toggle subtask
 * - tahan lama kartu = border aksen hijau selama jari menempel (mockup),
 *   lepas/geser/scroll = border kembali biasa; lepas setelah tahan-lama
 *   tidak membuka edit
 */
class TaskAdapter(
    private var rows: List<TaskRow>,
    private var palette: TerminalPalette,
    private val categoryName: (String) -> String,
    private val onToggleDone: (TaskItem) -> Unit,
    private val onToggleSubtask: (TaskItem, String) -> Unit,
    private val onEditClick: (TaskItem) -> Unit,
    private val onDateClick: (TaskItem) -> Unit,
    private val onSwipeComplete: (TaskItem) -> Unit,
    private val onSwipeDelete: (TaskItem) -> Unit,
    private val onPin: (TaskItem) -> Unit,
    private val onWontDo: (TaskItem) -> Unit,
    private val onCopy: (TaskItem) -> Unit = {},
    private val onArchive: (TaskItem) -> Unit = {},
    private val onHeaderClick: (String) -> Unit = {},
    // Floating catatan/subtask: tap kartu menoggle-nya, tap kotaknya
    // membuka halaman detail terpisah (catatan saja / subtask saja).
    private val onOpenNote: (TaskItem) -> Unit = {},
    private val onOpenSubtask: (TaskItem) -> Unit = {},
    // Id task yang floating-nya terbuka disimpan pemanggil supaya
    // balik dari halaman detail floating nongol lagi di kartu yang sama.
    initialFloatingTaskId: String? = null,
    private val onFloatingChanged: (String?) -> Unit = {},
    // Jam task terdekat tiba selagi daftar terbuka: pemanggil me-refresh
    // baris supaya border pindah ke task mendatang berikutnya dan tanda
    // terlewat muncul, bukan tulisan "sebentar lagi" selamanya.
    private val onNearestExpired: () -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    // Chip kategori yang sedang dibuka jadi nama penuh (PRI -> PRIBADI),
    // per task; klik lagi kembali ke singkatan 3 huruf pertama nama.
    private val expandedCatTaskIds = mutableSetOf<String>()

    // Task yang floating catatan/subtask-nya sedang terbuka (satu saja).
    private var floatingTaskId: String? = initialFloatingTaskId

    /** Tap kartu: floating buka/tutup (bukan edit). Task pinned tampil
     *  dobel (Ditandai + seksi tanggal): kedua barisnya ikut berubah. */
    private fun toggleFloating(item: TaskItem) {
        val oldId = floatingTaskId
        floatingTaskId = if (floatingTaskId == item.id) null else item.id
        onFloatingChanged(floatingTaskId)
        rows.forEachIndexed { i, row ->
            if (row is TaskRow.Task && (row.item.id == oldId || row.item.id == floatingTaskId)) {
                notifyItemChanged(i)
            }
        }
    }

    fun update(newRows: List<TaskRow>, newPalette: TerminalPalette) {
        rows = newRows
        palette = newPalette
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = if (rows[position] is TaskRow.Header) 0 else 1
    override fun getItemCount(): Int = rows.size

    /** Matikan border tahan-lama dan batalkan timer-nya, kembali ke border biasa. */
    private fun clearLongPressHighlight(h: TaskVH) {
        h.longPressRunnable?.let { h.card.removeCallbacks(it) }
        h.longPressRunnable = null
        if (h.longPressHighlighted) {
            h.longPressHighlighted = false
            val rb = h.rotatingBorder
            if (h.isNearest && rb != null) h.card.background = rb
            else TerminalTheme.applySharpBorder(
                h.card, palette.surface, palette.border, dp(h.card.context, 1)
            )
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is TaskVH) {
            clearLongPressHighlight(holder)
            stopNearestAnimation(holder)
            holder.boundTaskId = null
        }
        super.onViewRecycled(holder)
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is TaskVH) holder.nearestAnimator?.pause()
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is TaskVH && holder.isNearest) holder.nearestAnimator?.resume()
    }

    /** Hentikan animasi terdekat dan kembalikan isi kartu terlihat penuh. */
    private fun stopNearestAnimation(h: TaskVH) {
        h.nearestAnimator?.cancel()
        h.nearestAnimator = null
        h.rotatingBorder = null
        h.isNearest = false
        h.countdownTv.alpha = 0f
        h.countdownTv.visibility = View.GONE
        listOf(h.checkTv, h.catTv, h.main, h.side).forEach { it.alpha = 1f }
        setContentClickable(h, true)
    }

    /** Anak kartu yang bisa diklik ([ ], chip kategori, subtask).
     *  Saat isi kartu memudar jadi tulisan hitung mundur, klik mereka
     *  dimatikan: yang tidak terlihat tidak boleh bisa kepencet
     *  (mis. [ ] tak terlihat malah menyelesaikan task). Sentuhan
     *  tembus ke kartu, jadi tap tetap menoggle floating seperti biasa. */
    private fun setContentClickable(h: TaskVH, clickable: Boolean) {
        h.checkTv.isClickable = clickable
        h.catTv.isClickable = clickable
        for (i in 0 until h.subsBox.childCount) h.subsBox.getChildAt(i).isClickable = clickable
    }

    private fun dueMillis(item: TaskItem): Long? {
        if (item.isDone || item.wontDo || item.dateMillis <= 0 || item.timeHour < 0) return null
        return java.util.Calendar.getInstance().apply {
            timeInMillis = item.dateMillis
            set(java.util.Calendar.HOUR_OF_DAY, item.timeHour)
            set(java.util.Calendar.MINUTE, item.timeMinute.coerceAtLeast(0))
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** Posisi baris task belum selesai berikutnya yang paling dekat (satu saja,
     *  walau task pinned tampil dobel di Ditandai + seksi tanggal). */
    private fun nearestPosition(): Int {
        val now = System.currentTimeMillis()
        var bestPos = -1
        var bestDue = Long.MAX_VALUE
        rows.forEachIndexed { i, row ->
            if (row is TaskRow.Task) {
                val due = if (row.item.archived) null else dueMillis(row.item)
                if (due != null && due > now && due < bestDue) {
                    bestDue = due; bestPos = i
                }
            }
        }
        return bestPos
    }

    private fun countdownLabel(due: Long): String {
        if (due <= System.currentTimeMillis()) return "terlewat"
        val mins = ((due - System.currentTimeMillis()) / 60_000L).toInt()
        return when {
            mins < 1 -> "sebentar lagi"
            mins < 60 -> "$mins menit lagi"
            mins < 60 * 24 -> {
                val jam = mins / 60; val sisa = mins % 60
                if (sisa == 0) "$jam jam lagi" else "$jam jam $sisa menit lagi"
            }
            else -> {
                val hari = mins / (60 * 24); val jam = (mins % (60 * 24)) / 60
                if (jam == 0) "$hari hari lagi" else "$hari hari $jam jam lagi"
            }
        }
    }

    /**
     * Border berputar + isi kartu bergantian memudar jadi tulisan gede
     * hitung mundur lalu kembali, terus-menerus. Siklus 6 detik:
     * isi 2,6 dtk -> memudar 0,4 -> hitung mundur 2,6 -> memudar 0,4.
     * Overlay tidak clickable dan isi hanya alpha-nya yang berubah,
     * jadi tinggi kartu tetap dan klik/geser tidak terganggu.
     */
    private fun startNearestAnimation(h: TaskVH, item: TaskItem) {
        val due = dueMillis(item) ?: return
        val ctx = h.frame.context
        h.isNearest = true
        val border = RotatingBorderDrawable(
            palette.surface, palette.accent, palette.amber, palette.border,
            ctx.resources.displayMetrics.density
        )
        h.rotatingBorder = border
        h.card.background = border
        h.countdownTv.visibility = View.VISIBLE
        h.countdownTv.alpha = 0f
        TerminalTheme.styleText(h.countdownTv, palette.accent, 20f, true)
        var lastLabel = ""
        var contentClickable = true
        var expiryReported = false
        val content = listOf(h.checkTv, h.catTv, h.main, h.side)
        h.nearestAnimator = ValueAnimator.ofFloat(0f, 6000f).apply {
            duration = 6000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                if (h.boundTaskId != item.id) return@addUpdateListener
                val t = anim.animatedValue as Float
                border.angle = (t / 2400f * 360f) % 360f
                val label = countdownLabel(due)
                if (label != lastLabel) { lastLabel = label; h.countdownTv.text = label }
                val countdownAlpha = when {
                    t < 2600f -> 0f
                    t < 3000f -> (t - 2600f) / 400f
                    t < 5600f -> 1f
                    else -> 1f - (t - 5600f) / 400f
                }
                h.countdownTv.alpha = countdownAlpha
                content.forEach { it.alpha = 1f - countdownAlpha }
                // Isi yang sudah hampir hilang tidak boleh bisa diklik.
                val clickable = countdownAlpha < 0.5f
                if (clickable != contentClickable) {
                    contentClickable = clickable
                    setContentClickable(h, clickable)
                }
                // Jamnya tiba selagi daftar terbuka: minta refresh sekali
                // (di-post biar tidak rebind di tengah callback animator)
                // supaya border pindah ke task berikutnya.
                if (!expiryReported && due <= System.currentTimeMillis()) {
                    expiryReported = true
                    h.card.post { if (h.boundTaskId == item.id) onNearestExpired() }
                }
            }
            start()
        }
    }

    class HeaderVH(
        val root: LinearLayout, val label: TextView, val count: TextView, val line: DashedLineView
    ) : RecyclerView.ViewHolder(root)

    class TaskVH(
        val frame: FrameLayout,
        val cardWrap: LinearLayout,
        val card: LinearLayout,
        val floatingRow: LinearLayout,
        val noteBox: LinearLayout,
        val noteTitleTv: TextView,
        val noteSubTv: TextView,
        val subBox: LinearLayout,
        val subTitleTv: TextView,
        val subSubTv: TextView,
        val subProgress: LinearLayout,
        val leftActions: LinearLayout,
        val rightActions: LinearLayout,
        val checkTv: TextView,
        val catTv: TextView,
        val titleTv: TextView,
        val prioTv: TextView,
        val pinTv: TextView,
        val metaTv: TextView,
        val meta2Tv: TextView,
        val repeatTv: TextView,
        val reminderTv: TextView,
        val noteTv: TextView,
        val subsWrap: LinearLayout,
        val subsLine: DashedLineView,
        val subsBox: LinearLayout,
        val main: LinearLayout,
        val side: LinearLayout,
        val countdownTv: TextView
    ) : RecyclerView.ViewHolder(frame) {
        // Untuk border hijau tahan-lama: callback tertunda harus bisa
        // dibatalkan saat jari lepas / ViewHolder dipakai ulang, dan tidak
        // boleh menyalakan border untuk task lain setelah rebind.
        var boundTaskId: String? = null
        var longPressRunnable: Runnable? = null
        var longPressHighlighted: Boolean = false
        // Animasi task terdekat: animator + drawable border berputar.
        var nearestAnimator: ValueAnimator? = null
        var rotatingBorder: RotatingBorderDrawable? = null
        var isNearest: Boolean = false
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        if (viewType == 0) {
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val label = TextView(ctx)
            val count = TextView(ctx)
            val line = DashedLineView(ctx)
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                    .apply { setMargins(dp(ctx, 1), dp(ctx, 12), dp(ctx, 1), dp(ctx, 6)) }
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.BOTTOM
                    setPadding(0, 0, 0, dp(ctx, 4))
                    addView(label, LinearLayout.LayoutParams(0, wrap, 1f))
                    addView(count)
                })
                addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1)))
            }
            return HeaderVH(head, label, count, line)
        }
        fun actionBtn(label: String): TextView = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 62), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val leftActions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START
            )
            addView(actionBtn("[EDIT]"))
            addView(actionBtn("[x]\nSELESAI"))
            addView(actionBtn("[ ]\nTANGGAL"))
            addView(actionBtn("[ARSIP]"))
        }
        val rightActions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END
            )
            addView(actionBtn("[SKIP]"))
            addView(actionBtn("📌\nPin"))
            addView(actionBtn("[ARSIP]"))
            addView(actionBtn("[DEL]"))
        }

        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val checkTv = TextView(ctx).apply {
            letterSpacing = 0.02f
            setPadding(0, dp(ctx, 1), 0, 0)
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(ctx, 8) }
        }
        val catTv = TextView(ctx).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            minWidth = dp(ctx, 36); minHeight = dp(ctx, 22)
            setPadding(dp(ctx, 5), 0, dp(ctx, 5), 0)
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(ctx, 8) }
        }
        val titleTv = TextView(ctx)
        val metaTv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val meta2Tv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val repeatTv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val reminderTv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        // Catatan di kartu depan maks 5 baris; sisanya titik-titik.
        // Teks penuh dibuka lewat floating Catatan >.
        val noteTv = TextView(ctx).apply {
            setPadding(0, dp(ctx, 3), 0, 0)
            maxLines = 5
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val subsLine = DashedLineView(ctx, vertical = true)
        val subsBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 8), 0, 0, 0)
        }
        val subsWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 2), dp(ctx, 5), 0, 0)
            addView(subsLine, LinearLayout.LayoutParams(dp(ctx, 1), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(subsBox, LinearLayout.LayoutParams(0, wrap, 1f))
        }
        val main = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, wrap, 1f)
            addView(titleTv); addView(metaTv); addView(meta2Tv)
            addView(repeatTv); addView(reminderTv); addView(noteTv); addView(subsWrap)
        }
        val prioTv = TextView(ctx)
        val pinTv = TextView(ctx).apply { setPadding(0, dp(ctx, 4), 0, 0) }
        val side = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(ctx, 8) }
            addView(prioTv); addView(pinTv)
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
            addView(checkTv); addView(catTv); addView(main); addView(side)
        }
        // Dua kotak floating kecil nempel di bawah kartu (catatan +
        // subtask), muncul saat kartu diketuk. Isinya diisi di bind:
        // sudah ada = cuplikan/progres, belum ada = dashed
        // "+ add note" / "+ add subtask".
        fun floatingBox(): Triple<LinearLayout, TextView, TextView> {
            val title = TextView(ctx)
            val sub = TextView(ctx).apply {
                setPadding(0, dp(ctx, 3), 0, 0)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
                isClickable = true
                isFocusable = true
                // Tinggi kedua kotak selalu sama: ikut kotak tertinggi
                // (subtask punya bar progres, catatan tidak).
                minimumHeight = dp(ctx, 62)
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f
                )
                addView(title); addView(sub)
            }
            return Triple(box, title, sub)
        }
        val (noteBox, noteTitleTv, noteSubTv) = floatingBox()
        val (subBox, subTitleTv, subSubTv) = floatingBox()
        (subBox.layoutParams as LinearLayout.LayoutParams).marginStart = dp(ctx, 6)
        val subProgress = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 4)
            ).apply { topMargin = dp(ctx, 5) }
            addView(View(ctx), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f))
            addView(View(ctx), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        subBox.addView(subProgress)
        val floatingRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, wrap
            ).apply { topMargin = dp(ctx, 5) }
            addView(noteBox); addView(subBox)
        }
        // Tulisan hitung mundur dibungkus bareng KARTU saja, jadi ukurannya
        // otomatis ikut tinggi kartu dan selalu di tengah, tanpa dihitung manual.
        val countdownTv = TextView(ctx).apply {
            gravity = Gravity.CENTER
            isClickable = false
            isFocusable = false
            alpha = 0f
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val cardHost = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
            addView(card); addView(countdownTv)
        }
        // Kartu + floating bergerak bareng saat digeser.
        val cardWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
            addView(cardHost); addView(floatingRow)
        }
        val frame = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                .apply { setMargins(0, 0, 0, dp(ctx, 5)) }
            addView(leftActions); addView(rightActions); addView(cardWrap)
        }
        return TaskVH(
            frame, cardWrap, card, floatingRow, noteBox, noteTitleTv, noteSubTv,
            subBox, subTitleTv, subSubTv, subProgress,
            leftActions, rightActions, checkTv, catTv, titleTv,
            prioTv, pinTv, metaTv, meta2Tv, repeatTv, reminderTv,
            noteTv, subsWrap, subsLine, subsBox, main, side, countdownTv
        )
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is TaskRow.Header -> {
                val h = holder as HeaderVH
                // Header seksi bisa ditekan: ">" terbuka, "»" terlipat (mockup).
                val collapsible = row.count > 0
                val s = SpannableString("${if (row.collapsed) "»" else ">"} ${row.title}")
                s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, 0)
                h.label.text = s
                h.label.letterSpacing = 0.05f
                TerminalTheme.styleText(
                    h.label,
                    if (row.collapsed) palette.fgMuted else palette.accent, 12.5f, true
                )
                h.count.text = if (row.count > 0) "[${row.count}]" else ""
                TerminalTheme.styleText(h.count, palette.fgMuted, 11.8f, true)
                h.line.lineColor = palette.border
                h.root.isClickable = collapsible
                h.root.isFocusable = collapsible
                h.root.contentDescription = if (collapsible)
                    "${row.title}, ${if (row.collapsed) "terlipat, tekan untuk buka daftar" else "tekan untuk lipat daftar"}"
                else null
                h.root.setOnClickListener(if (collapsible) View.OnClickListener { onHeaderClick(row.key) } else null)
            }
            is TaskRow.Task -> bindTask(holder as TaskVH, row.item, position == nearestPosition())
        }
    }

    private fun bindTask(h: TaskVH, item: TaskItem, isNearest: Boolean = false) {
        val ctx = h.frame.context
        clearLongPressHighlight(h)
        stopNearestAnimation(h)
        h.boundTaskId = item.id
        h.cardWrap.translationX = 0f
        h.leftActions.visibility = View.INVISIBLE
        h.rightActions.visibility = View.INVISIBLE
        TerminalTheme.applySharpBorder(h.card, palette.surface, palette.border, dp(ctx, 1))

        h.checkTv.visibility = if (item.archived) View.GONE else View.VISIBLE
        h.checkTv.text = if (item.isDone) "[x]" else "[ ]"
        TerminalTheme.styleText(h.checkTv, if (item.isDone) palette.amber else palette.accent, 13f, true)
        h.checkTv.setOnClickListener { onToggleDone(item) }

        // Chip = 3 huruf pertama nama kategori (pribadi -> PRI, bukan kode
        // internal DEF). Klik chip memanjang jadi nama penuh PRIBADI di
        // tempat, klik lagi kembali PRI. Nama kategori tidak lagi ditulis
        // di samping tanggal.
        val catName = categoryName(item.categoryCode)
        val catShort = catName.filter { it.isLetterOrDigit() }.take(3).uppercase()
            .ifBlank { item.categoryCode }
        val catFull = catName.uppercase()
        fun renderCatChip() {
            h.catTv.text = if (item.id in expandedCatTaskIds) catFull else catShort
            h.catTv.contentDescription =
                if (item.id in expandedCatTaskIds) "Kategori $catName, tekan untuk singkat"
                else "Kategori $catShort, tekan untuk lihat nama penuh"
        }
        renderCatChip()
        h.catTv.isClickable = true
        h.catTv.setOnClickListener {
            if (item.id in expandedCatTaskIds) expandedCatTaskIds.remove(item.id)
            else expandedCatTaskIds.add(item.id)
            renderCatChip()
        }
        TerminalTheme.styleText(h.catTv, palette.accent, 9.9f, true)
        TerminalTheme.applySharpBorder(h.catTv, palette.surfaceAlt, palette.border, dp(ctx, 1))

        h.titleTv.text = item.title
        TerminalTheme.styleText(h.titleTv, palette.fg, 12.8f, true)
        val faded = item.isDone || item.wontDo
        h.titleTv.alpha = if (faded) 0.5f else 1f
        h.titleTv.paintFlags = if (faded)
            h.titleTv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        else h.titleTv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()

        // Kolom kanan: simbol prioritas (!!! merah = tinggi, !! oren =
        // sedang, ! abu = rendah, tanpa tanda = tanpa prioritas), lalu
        // pin di bawahnya (posisi bekas "loop"; "edit" sudah dihapus,
        // ketuk kartu membuka floating, edit lewat menu geser).
        h.prioTv.visibility = if (item.priority > 0) View.VISIBLE else View.GONE
        h.prioTv.text = when (item.priority) { 3 -> "!!!"; 2 -> "!!"; 1 -> "!"; else -> "" }
        h.prioTv.contentDescription = when (item.priority) {
            3 -> "Prioritas tinggi"; 2 -> "Prioritas sedang"; 1 -> "Prioritas rendah"; else -> null
        }
        TerminalTheme.styleText(
            h.prioTv,
            when (item.priority) {
                3 -> palette.danger
                2 -> 0xFFFF8C42.toInt()
                else -> 0xFF8A8A8A.toInt()
            },
            11.5f, true
        )
        h.side.visibility = if (item.priority > 0 || item.pinned) View.VISIBLE else View.GONE
        h.pinTv.visibility = if (item.pinned) View.VISIBLE else View.GONE
        h.pinTv.text = "📌"
        h.pinTv.contentDescription = if (item.pinned) "Ditandai" else null
        TerminalTheme.styleText(h.pinTv, palette.amber, 11f, false)

        // dateMillis <= 0 = tanpa tanggal (sentinel), jangan format epoch.
        // Format kartu: "21 Des 06:30, Senin" (tanpa jam: "21 Des, Senin").
        val dateStr = if (item.dateMillis > 0) {
            val idLocale = Locale("id", "ID")
            val day = SimpleDateFormat("d MMM", idLocale).format(Date(item.dateMillis))
            val weekday = SimpleDateFormat("EEEE", idLocale).format(Date(item.dateMillis))
            if (item.timeHour >= 0)
                day + String.format(Locale.getDefault(), " %02d:%02d", item.timeHour, item.timeMinute) +
                    ", " + weekday
            else "$day, $weekday"
        } else "tanpa tanggal"
        // Terlewat: belum selesai dan jatuh temponya sudah lewat.
        // Berjam = tanggal+jam itu sudah lewat dari sekarang; tanpa jam =
        // harinya sudah sebelum hari ini. Task selesai/SKIP tidak ditandai.
        val overdue = if (item.isDone || item.wontDo || item.dateMillis <= 0) false else {
            val due = java.util.Calendar.getInstance().apply {
                timeInMillis = item.dateMillis
                if (item.timeHour >= 0) {
                    // Berjam: lewat begitu jamnya terlewati.
                    set(java.util.Calendar.HOUR_OF_DAY, item.timeHour)
                    set(java.util.Calendar.MINUTE, item.timeMinute)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                } else {
                    // Tanpa jam: jatuh tempo habis di akhir hari itu.
                    set(java.util.Calendar.HOUR_OF_DAY, 23)
                    set(java.util.Calendar.MINUTE, 59)
                    set(java.util.Calendar.SECOND, 59)
                    set(java.util.Calendar.MILLISECOND, 999)
                }
            }
            due.timeInMillis < System.currentTimeMillis()
        }
        // Urutan kartu: 1 tanggal/jam (tanpa nama kategori — kategori
        // cukup chip PRI/PRIBADI); 2 #tag (pin di kolom kanan); 3 ulangi; 4 pengingat;
        // 5 catatan; 6 subtask. Baris kosong disembunyikan (GONE).
        h.metaTv.text = if (overdue) {
            // Tanggal/jam merah + "terlewat" di samping jamnya.
            SpannableStringBuilder(dateStr + " Terlewat").apply {
                setSpan(
                    ForegroundColorSpan(palette.danger),
                    0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setSpan(
                    StyleSpan(Typeface.BOLD),
                    0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        } else dateStr
        TerminalTheme.styleText(h.metaTv, palette.fgMuted, 10.5f, false)
        val sb2 = SpannableStringBuilder()
        fun addTag(text: String, color: Int) {
            if (sb2.isNotEmpty()) sb2.append("  ")
            val start = sb2.length
            sb2.append(text.replace(' ', '\u00A0'))
            sb2.setSpan(ForegroundColorSpan(color), start, sb2.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb2.setSpan(StyleSpan(Typeface.BOLD), start, sb2.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val snoozed = !item.isDone && item.snoozeUntilMillis > System.currentTimeMillis()
        // #tag tampil di kotak dashed amber seperti mockup, bukan tulisan saja.
        item.tags.forEach { tag ->
            if (sb2.isNotEmpty()) sb2.append("  ")
            val start = sb2.length
            sb2.append("#$tag".replace(' ', '\u00A0'))
            sb2.setSpan(
                DashedTagSpan(ctx, palette.amber, palette.amber),
                start, sb2.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (item.wontDo) addTag("[SKIP · tidak dilakukan]", palette.accent)
        h.meta2Tv.text = sb2
        h.meta2Tv.visibility = if (sb2.isEmpty()) View.GONE else View.VISIBLE
        TerminalTheme.styleText(h.meta2Tv, palette.fgMuted, 10.5f, false)

        // Baris 3: jenis ulangi saja.
        if (item.repeatUnit != RepeatUnit.NONE || item.repeatBasis == com.ciro.alarm.data.RepeatBasis.SELECTED_DATE) {
            h.repeatTv.text = if (item.archived) "↻" else "↻ ${repeatLabel(item)}"
            h.repeatTv.visibility = View.VISIBLE
            TerminalTheme.styleText(h.repeatTv, palette.accent, 10.5f, true)
        } else h.repeatTv.visibility = View.GONE

        // Baris 4: jenis pengingat saja.
        if (snoozed || item.constantReminder || (item.reminderEnabled && item.timeHour >= 0)) {
            h.reminderTv.text = when {
                snoozed -> "⏰ tunda hingga " +
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.snoozeUntilMillis))
                item.constantReminder -> "[CONST]"
                item.reminderMinutes > 0 -> "⏰ ${item.reminderMinutes}m"
                else -> "⏰ tepat waktu"
            }
            h.reminderTv.visibility = View.VISIBLE
            TerminalTheme.styleText(h.reminderTv, palette.amber, 10.5f, true)
        } else h.reminderTv.visibility = View.GONE

        // Arsip: jadwal dicoret + redup, border polos (nearest dikecualikan).
        listOf(h.metaTv, h.repeatTv, h.reminderTv).forEach { tv ->
            tv.paintFlags = if (item.archived)
                tv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            else tv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            tv.alpha = if (item.archived) 0.55f else 1f
        }

        if (item.notes.isNotBlank()) {
            val s = SpannableString("// ${item.notes}")
            s.setSpan(ForegroundColorSpan(palette.amber), 0, 2, 0)
            s.setSpan(StyleSpan(Typeface.BOLD), 0, 2, 0)
            h.noteTv.text = s
            h.noteTv.visibility = View.VISIBLE
            TerminalTheme.styleText(h.noteTv, palette.fgMuted, 11.2f, false)
        } else h.noteTv.visibility = View.GONE

        h.subsBox.removeAllViews()
        h.subsLine.lineColor = palette.border
        // Subtask di kartu depan maks 5 baris total: 5 subtask pertama,
        // tiap judul 1 baris titik-titik kalau panjang, dan subtask ke-5
        // ditambah " ..." kalau masih ada sisanya. Daftar penuh dibuka
        // lewat floating Subtask >.
        item.subtasks.take(5).forEachIndexed { i, st ->
            val tv = TextView(ctx).apply {
                val suffix = if (i == 4 && item.subtasks.size > 5) " ..." else ""
                val s = SpannableString("└─ ${if (st.isDone) "[x]" else "[ ]"} ${st.title}$suffix")
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                s.setSpan(ForegroundColorSpan(palette.amber), 0, 2, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 0, 2, 0)
                s.setSpan(ForegroundColorSpan(if (st.isDone) palette.amber else palette.accent), 3, 6, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 3, 6, 0)
                if (st.isDone) {
                    s.setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(palette.fg, 128)), 7, s.length, 0)
                    s.setSpan(StrikethroughSpan(), 7, s.length, 0)
                }
                text = s
                setPadding(0, if (i == 0) 0 else dp(ctx, 3), 0, 0)
                setOnClickListener { onToggleSubtask(item, st.id) }
            }
            TerminalTheme.styleText(tv, palette.fg, 11.5f, false)
            h.subsBox.addView(tv)
        }
        h.subsWrap.visibility = if (item.subtasks.isEmpty()) View.GONE else View.VISIBLE

        // Floating catatan + subtask (tap kartu): isinya cerdas
        // menyesuaikan. Catatan ada = cuplikan, belum ada =
        // dashed "+ add note". Subtask ada = progres x/y + bar,
        // belum ada = dashed "+ add subtask". Tap kotak membuka
        // halaman detail TERPISAH (catatan saja / subtask saja).
        val floatingOpen = floatingTaskId == item.id
        h.floatingRow.visibility = if (floatingOpen) View.VISIBLE else View.GONE
        if (floatingOpen) {
            fun dashedBox(view: View, fill: Int, stroke: Int) {
                view.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = 4f * ctx.resources.displayMetrics.density
                    setColor(fill)
                    setStroke(
                        dp(ctx, 1), stroke,
                        5f * ctx.resources.displayMetrics.density,
                        4f * ctx.resources.displayMetrics.density
                    )
                }
            }
            val hasNote = item.notes.isNotBlank()
            h.noteTitleTv.text = if (hasNote) "Catatan >" else "+ add note"
            TerminalTheme.styleText(
                h.noteTitleTv, if (hasNote) palette.accent else palette.fgMuted, 11f, true
            )
            h.noteSubTv.text = if (hasNote) item.notes.trim() else "belum ada catatan"
            TerminalTheme.styleText(h.noteSubTv, palette.fgMuted, 10.5f, false)
            if (hasNote) TerminalTheme.applySharpBorder(
                h.noteBox, palette.surfaceAlt, palette.accent, dp(ctx, 1)
            ) else dashedBox(h.noteBox, palette.surface, palette.fgMuted)
            h.noteBox.contentDescription =
                if (hasNote) "Buka catatan" else "Tambah catatan"
            h.noteBox.setOnClickListener { onOpenNote(item) }

            val subTotal = item.subtasks.size
            val subDone = item.subtasks.count { it.isDone }
            h.subTitleTv.text =
                if (subTotal > 0) "Subtask $subDone/$subTotal >" else "+ add subtask"
            TerminalTheme.styleText(
                h.subTitleTv, if (subTotal > 0) palette.amber else palette.fgMuted, 11f, true
            )
            h.subSubTv.text = if (subTotal > 0)
                if (subDone == subTotal) "semua selesai" else "${subTotal - subDone} belum selesai"
            else "belum ada subtask"
            TerminalTheme.styleText(h.subSubTv, palette.fgMuted, 10.5f, false)
            if (subTotal > 0) TerminalTheme.applySharpBorder(
                h.subBox, palette.surfaceAlt, palette.amber, dp(ctx, 1)
            ) else dashedBox(h.subBox, palette.surface, palette.fgMuted)
            h.subProgress.visibility = if (subTotal > 0) View.VISIBLE else View.GONE
            if (subTotal > 0) {
                val donePart = h.subProgress.getChildAt(0)
                val restPart = h.subProgress.getChildAt(1)
                donePart.setBackgroundColor(palette.amber)
                restPart.setBackgroundColor(palette.border)
                (donePart.layoutParams as LinearLayout.LayoutParams).weight =
                    subDone.toFloat()
                (restPart.layoutParams as LinearLayout.LayoutParams).weight =
                    (subTotal - subDone).toFloat()
                h.subProgress.requestLayout()
            }
            h.subBox.contentDescription =
                if (subTotal > 0) "Buka subtask" else "Tambah subtask"
            h.subBox.setOnClickListener { onOpenSubtask(item) }
        }

        // Tombol aksi separuh-geser mengikuti slot di Profil (aksi --geser),
        // tersimpan di prefs ciro_task_settings sebagai swipe_right_0..2 dan
        // swipe_left_0..2 (seimbang 3 lawan 3). Slot "none" disembunyikan.
        // Label/warna persis mockup (.sw-act-* dan SWIPE_ACT).
        // Geser penuh tetap selesai/hapus.
        val swipePrefs = ctx.getSharedPreferences("ciro_task_settings", android.content.Context.MODE_PRIVATE)
        fun swipeSlot(side: String, index: Int, default: String): String =
            ((swipePrefs.getString("swipe_${side}_$index", default) ?: default).lowercase())
                .let { if (it == "wontdo") "salin" else it }
        // Migrasi default lama geser kanan (selesai+tanggal, 2 slot) ke
        // default baru 3 slot: edit paling kiri, lalu selesai, tanggal.
        fun rightSwipeSlots(): List<String> {
            val slots = listOf(
                swipeSlot("right", 0, "edit"),
                swipeSlot("right", 1, "selesai"),
                swipeSlot("right", 2, "tanggal"),
                swipeSlot("right", 3, "archive")
            )
            return if (slots.take(3) == listOf("selesai", "tanggal", "tanggal"))
                listOf("edit", "selesai", "tanggal", "archive") else slots
        }
        fun runSwipeAction(action: String) {
            closeCard(h)
            when (action) {
                "edit" -> onEditClick(item)
                "selesai" -> onSwipeComplete(item)
                // [TGL] bukan edit full: popup grid tanggal ala TickTick.
                "tanggal" -> onDateClick(item)
                "pin" -> onPin(item)
                "wontdo" -> onWontDo(item)
                "salin" -> onCopy(item)
                "archive" -> onArchive(item)
                "hapus" -> onSwipeDelete(item)
            }
        }
        fun configureSwipeActions(container: LinearLayout, actions: List<String>) {
            for (i in 0 until container.childCount) {
                val tv = container.getChildAt(i) as TextView
                val action = actions.getOrNull(i) ?: "none"
                if (action == "none") {
                    tv.visibility = View.GONE
                    tv.setOnClickListener(null)
                    continue
                }
                tv.visibility = View.VISIBLE
                val (label, bg, fg) = when (action) {
                    "edit" -> Triple("[EDIT]\nEdit", 0xFFB967FF.toInt(), 0xFF160A24.toInt())
                    "selesai" -> Triple("[x]\nSelesai", 0xFF22C55E.toInt(), 0xFF04150A.toInt())
                    "tanggal" -> Triple("[TGL]\nTanggal", 0xFFFFB000.toInt(), 0xFF191200.toInt())
                    "pin" -> Triple("📌\nPin", 0xFFFF8C42.toInt(), 0xFF1F0E00.toInt())
                    "wontdo" -> Triple("[SKIP]\nTidak Akan Dilakukan", 0xFF3F4A3F.toInt(), 0xFFE6F2E6.toInt())
                    "salin" -> Triple("[COPY]\nSalin", 0xFF00D4FF.toInt(), 0xFF00141A.toInt())
                    "archive" -> Triple("[ARSIP]\nArchive", 0xFF8B93A7.toInt(), 0xFF0B0E14.toInt())
                    else -> Triple("[DEL]\nHapus", 0xFFE5484D.toInt(), 0xFFFFFFFF.toInt())
                }
                tv.text = label
                TerminalTheme.styleText(tv, fg, 9f, true)
                TerminalTheme.applySharpBorder(tv, bg, palette.border, dp(ctx, 1))
                tv.setOnClickListener { runSwipeAction(action) }
                tv.setOnLongClickListener(null)
            }
        }
        configureSwipeActions(h.leftActions, rightSwipeSlots())
        val leftSlots = listOf(
            swipeSlot("left", 0, "salin"),
            swipeSlot("left", 1, "pin"),
            swipeSlot("left", 2, "archive"),
            swipeSlot("left", 3, "hapus")
        )
        configureSwipeActions(
            h.rightActions,
            if (leftSlots.take(3) == listOf("salin", "pin", "hapus"))
                listOf("salin", "pin", "archive", "hapus") else leftSlots
        )

        attachSwipe(h, item)
        if (isNearest) startNearestAnimation(h, item)
    }

    private fun repeatLabel(item: TaskItem): String = item.repeatLabel()

    private fun dayName(calDay: Int): String = when (calDay) {
        java.util.Calendar.MONDAY -> "Sen"; java.util.Calendar.TUESDAY -> "Sel"
        java.util.Calendar.WEDNESDAY -> "Rab"; java.util.Calendar.THURSDAY -> "Kam"
        java.util.Calendar.FRIDAY -> "Jum"; java.util.Calendar.SATURDAY -> "Sab"
        else -> "Min"
    }

    private fun closeCard(h: TaskVH) {
        h.cardWrap.animate().translationX(0f).setDuration(160).start()
        h.leftActions.visibility = View.INVISIBLE
        h.rightActions.visibility = View.INVISIBLE
    }

    private fun attachSwipe(h: TaskVH, item: TaskItem) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var startTx = 0f
        var dragging = false
        var verticalScroll = false
        var movedBeyondSlop = false
        var pressActive = false

        // Tahan lama tanpa geser = border aksen (hijau di tema hijau)
        // seperti mockup; lepas jari / mulai geser / scroll = border mati.
        fun scheduleLongPressHighlight() {
            clearLongPressHighlight(h)
            val runnable = Runnable {
                if (pressActive && !dragging && !verticalScroll && !movedBeyondSlop &&
                    h.boundTaskId == item.id
                ) {
                    h.longPressHighlighted = true
                    TerminalTheme.applySharpBorder(
                        h.card, palette.surface, palette.accent, dp(h.card.context, 2)
                    )
                }
            }
            h.longPressRunnable = runnable
            h.card.postDelayed(runnable, ViewConfiguration.getLongPressTimeout().toLong())
        }

        // Anak kartu yang clickable ([ ], chip kategori, subtask) menelan sentuhan
        // sendiri, jadi border tahan-lama diamati di sana juga tanpa
        // menghalangi kliknya (return false = klik tetap jalan seperti biasa).
        fun observeChildLongPress(view: View) {
            var childDownX = 0f
            var childDownY = 0f
            view.setOnTouchListener { v, e ->
                val touchSlop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        childDownX = e.rawX
                        childDownY = e.rawY
                        dragging = false
                        verticalScroll = false
                        movedBeyondSlop = false
                        pressActive = true
                        scheduleLongPressHighlight()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(e.rawX - childDownX) > touchSlop ||
                            abs(e.rawY - childDownY) > touchSlop
                        ) {
                            movedBeyondSlop = true
                            clearLongPressHighlight(h)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pressActive = false
                        clearLongPressHighlight(h)
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        movedBeyondSlop = true
                        clearLongPressHighlight(h)
                    }
                }
                false
            }
        }
        observeChildLongPress(h.checkTv)
        observeChildLongPress(h.catTv)
        for (i in 0 until h.subsBox.childCount) observeChildLongPress(h.subsBox.getChildAt(i))

        fun restoreCardPosition() {
            h.cardWrap.animate().cancel()
            h.cardWrap.translationX = startTx
            h.leftActions.visibility = if (startTx > 4) View.VISIBLE else View.INVISIBLE
            h.rightActions.visibility = if (startTx < -4) View.VISIBLE else View.INVISIBLE
        }

        h.card.setOnTouchListener { v, e ->
            val touchSlop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downTime = e.eventTime
                    startTx = h.cardWrap.translationX
                    dragging = false
                    verticalScroll = false
                    movedBeyondSlop = false
                    pressActive = true
                    scheduleLongPressHighlight()
                    // Jangan tahan intercept di sini: RecyclerView harus bebas
                    // mengambil alih begitu gerakan terbukti scroll vertikal.
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (verticalScroll) {
                        // Gesture ini sudah milik scroll daftar, bukan klik/swipe kartu.
                        return@setOnTouchListener false
                    }

                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                        // Sudah bergerak: bukan tahan-lama lagi.
                        clearLongPressHighlight(h)
                    }

                    if (!dragging && abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        verticalScroll = true
                        restoreCardPosition()
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        return@setOnTouchListener false
                    }

                    if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        val tx = (startTx + dx).coerceIn(-v.width.toFloat(), v.width.toFloat())
                        h.cardWrap.translationX = tx
                        h.leftActions.visibility = if (tx > 4) View.VISIBLE else View.INVISIBLE
                        h.rightActions.visibility = if (tx < -4) View.VISIBLE else View.INVISIBLE
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    pressActive = false
                    clearLongPressHighlight(h)
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    val cleanTap = !dragging && !verticalScroll && !movedBeyondSlop &&
                        abs(dx) <= touchSlop && abs(dy) <= touchSlop &&
                        e.eventTime - downTime <= ViewConfiguration.getLongPressTimeout()
                    val tx = h.cardWrap.translationX
                    val w = v.width.toFloat().coerceAtLeast(1f)
                    when {
                        cleanTap -> {
                            // Tap kartu bukan edit lagi: floating
                            // catatan/subtask buka-tutup. Kalau menu
                            // geser lagi terbuka, tap menutupnya dulu.
                            if (abs(startTx) > 4f) closeCard(h) else toggleFloating(item)
                        }
                        !dragging -> restoreCardPosition()
                        tx > w * 0.55f -> {
                            h.cardWrap.animate().translationX(w).setDuration(160)
                                .withEndAction { onSwipeComplete(item) }.start()
                        }
                        tx < -w * 0.55f -> {
                            h.cardWrap.animate().translationX(-w).setDuration(160)
                                .withEndAction { onSwipeDelete(item) }.start()
                        }
                        tx > dp(v.context, 48) -> {
                            val openPx = visibleSwipeWidth(h.leftActions, v.context)
                            if (openPx > 0) h.cardWrap.animate().translationX(openPx.toFloat()).setDuration(160).start()
                            else closeCard(h)
                        }
                        tx < -dp(v.context, 48) -> {
                            val openPx = visibleSwipeWidth(h.rightActions, v.context)
                            if (openPx > 0) h.cardWrap.animate().translationX(-openPx.toFloat()).setDuration(160).start()
                            else closeCard(h)
                        }
                        else -> closeCard(h)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressActive = false
                    clearLongPressHighlight(h)
                    // Parent mengambil alih untuk scroll (atau sistem membatalkan
                    // gesture). Cancel bukan tap: jangan buka floating/aksi apa pun.
                    if (!verticalScroll) restoreCardPosition()
                    dragging = false
                    verticalScroll = false
                    movedBeyondSlop = false
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // Jari kedua membatalkan kemungkinan tap bersih.
                    movedBeyondSlop = true
                    clearLongPressHighlight(h)
                    true
                }
                else -> false
            }
        }
    }

    private fun visibleSwipeWidth(container: LinearLayout, ctx: android.content.Context): Int {
        var count = 0
        for (i in 0 until container.childCount) {
            if (container.getChildAt(i).visibility == View.VISIBLE) count++
        }
        return dp(ctx, 62 * count)
    }

    private fun dp(ctx: android.content.Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).toInt()
}
