package com.ciro.alarm.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.TextView
import com.ciro.alarm.data.TerminalThemeMode

data class TerminalPalette(
    val bg: Int,
    val surface: Int,
    val surfaceAlt: Int,
    val fg: Int,
    val fgMuted: Int,
    val border: Int,
    val accent: Int,
    val accentSoft: Int,
    val onAccent: Int,
    val danger: Int,
    val amber: Int
)

object TerminalTheme {
    // Font bisa diganti di Profil > PENGATURAN --SETTING > font.
    // Default JetBrains Mono; pilihan tersimpan di ciro_task_settings
    // (ikut backup). File font di res/font, di-subset biar APK ringan.
    const val FONT_PREF = "font_family"
    val FONT_CHOICES = listOf(
        "jetbrains" to "JetBrains Mono",
        "cascadia" to "Cascadia Code",
        "hack" to "Hack Nerd Font",
        "terminal" to "Terminal Vision"
    )

    fun fontChoice(ctx: android.content.Context): String =
        ctx.getSharedPreferences("ciro_task_settings", android.content.Context.MODE_PRIVATE)
            .getString(FONT_PREF, "jetbrains") ?: "jetbrains"

    fun setFontChoice(ctx: android.content.Context, choice: String) {
        ctx.getSharedPreferences("ciro_task_settings", android.content.Context.MODE_PRIVATE)
            .edit().putString(FONT_PREF, choice).apply()
        cachedChoice = null; cachedMono = null; cachedMonoBold = null
    }

    private var cachedChoice: String? = null
    private var cachedMono: Typeface? = null
    private var cachedMonoBold: Typeface? = null

    private fun load(ctx: android.content.Context, bold: Boolean): Typeface {
        val choice = fontChoice(ctx)
        if (choice != cachedChoice) {
            cachedChoice = choice; cachedMono = null; cachedMonoBold = null
        }
        val cached = if (bold) cachedMonoBold else cachedMono
        if (cached != null) return cached
        val res = when (choice) {
            "cascadia" -> if (bold) com.ciro.alarm.R.font.cascadia_code_bold
                else com.ciro.alarm.R.font.cascadia_code
            "hack" -> if (bold) com.ciro.alarm.R.font.hack_nerd_bold
                else com.ciro.alarm.R.font.hack_nerd
            // Terminal Vision cuma punya Regular; bold pakai file yang sama
            // (tanpa bold sintetis, titiknya tidak rusak).
            "terminal" -> com.ciro.alarm.R.font.terminal_vision
            else -> if (bold) com.ciro.alarm.R.font.jetbrains_mono_bold
                else com.ciro.alarm.R.font.jetbrains_mono
        }
        val face = try {
            ctx.resources.getFont(res)
        } catch (e: Exception) {
            if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
        }
        if (bold) cachedMonoBold = face else cachedMono = face
        return face
    }

    fun mono(ctx: android.content.Context): Typeface = load(ctx, false)

    fun monoBold(ctx: android.content.Context): Typeface = load(ctx, true)

    // Palet mengikuti mockup: blok aktif = permukaan gelap + teks aksen,
    // bukan blok hijau terang penuh yang mendominasi layar.
    fun palette(mode: TerminalThemeMode): TerminalPalette = when (mode) {
        TerminalThemeMode.DARK_GREEN -> TerminalPalette(
            bg = Color.parseColor("#0A0F0A"), surface = Color.parseColor("#10160F"),
            surfaceAlt = Color.parseColor("#16211A"), fg = Color.parseColor("#D7F5DE"),
            fgMuted = Color.parseColor("#7FA98C"), border = Color.parseColor("#2A4A33"),
            accent = Color.parseColor("#33FF66"), accentSoft = Color.parseColor("#12351C"),
            onAccent = Color.parseColor("#06130A"), danger = Color.parseColor("#FF5555"),
            amber = Color.parseColor("#FFB000")
        )
        TerminalThemeMode.DARK_AMBER -> TerminalPalette(
            bg = Color.parseColor("#0D0A05"), surface = Color.parseColor("#171208"),
            surfaceAlt = Color.parseColor("#211809"), fg = Color.parseColor("#F7E8C8"),
            fgMuted = Color.parseColor("#B08D4F"), border = Color.parseColor("#54401A"),
            accent = Color.parseColor("#FFB000"), accentSoft = Color.parseColor("#38280A"),
            onAccent = Color.parseColor("#171002"), danger = Color.parseColor("#FF5555"),
            amber = Color.parseColor("#FFB000")
        )
        TerminalThemeMode.LIGHT -> TerminalPalette(
            bg = Color.parseColor("#FBFCFB"), surface = Color.parseColor("#FFFFFF"),
            surfaceAlt = Color.parseColor("#EEF6EF"), fg = Color.parseColor("#1C2B1C"),
            fgMuted = Color.parseColor("#6B7A6B"), border = Color.parseColor("#C9D8CC"),
            accent = Color.parseColor("#0A7A2E"), accentSoft = Color.parseColor("#E2F3E6"),
            onAccent = Color.parseColor("#FFFFFF"), danger = Color.parseColor("#C62828"),
            amber = Color.parseColor("#A86E00")
        )
    }

    fun sharpBox(
        fill: Int, stroke: Int, strokePx: Int = -1, radiusDp: Float = 4f
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val density = android.content.res.Resources.getSystem().displayMetrics.density
            // Token radius tunggal persis mockup: sudut melembut, tetap kotak terminal.
            cornerRadius = radiusDp * density
            setColor(fill)
            // Lebar bawaan 1dp seperti mockup, bukan piksel mentah.
            setStroke(if (strokePx < 0) (1f * density).toInt().coerceAtLeast(1) else strokePx, stroke)
        }

    fun styleText(tv: TextView, color: Int, sizeSp: Float = 12f, bold: Boolean = false) {
        tv.typeface = if (bold) monoBold(tv.context) else mono(tv.context)
        tv.setTextColor(color)
        tv.textSize = sizeSp
        tv.includeFontPadding = false
    }

    fun applySharpBorder(
        view: View, fill: Int, stroke: Int, strokePx: Int = -1, radiusDp: Float = 4f
    ) {
        view.background = sharpBox(fill, stroke, strokePx, radiusDp)
    }

    /** Tanda $ prompt berwarna amber, teks sesudahnya tetap warna dasar TextView. */
    fun amberDollar(text: String, palette: TerminalPalette): CharSequence {
        val idx = text.indexOf('$')
        if (idx < 0) return text
        return android.text.SpannableString(text).apply {
            setSpan(
                android.text.style.ForegroundColorSpan(palette.amber),
                idx, idx + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    /** Status/navigation bar mengikuti tema (hitam di mode gelap, bukan ungu bawaan). */
    fun applySystemBars(window: android.view.Window, palette: TerminalPalette) {
        window.statusBarColor = palette.bg
        window.navigationBarColor = palette.bg
        val lightBg = (0.299 * Color.red(palette.bg) +
            0.587 * Color.green(palette.bg) + 0.114 * Color.blue(palette.bg)) > 160
        var flags = window.decorView.systemUiVisibility
        flags = if (lightBg) flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        else flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        flags = if (lightBg) flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        else flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        window.decorView.systemUiVisibility = flags
    }
}
