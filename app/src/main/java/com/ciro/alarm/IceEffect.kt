package com.ciro.alarm
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.widget.TextView

/** Latar kartu beku: gradasi es, border, salju turun, tumpukan salju. */
class IceBackground(private val d: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val r = RectF(bounds)
        val w = r.width(); val h = r.height()
        if (w <= 0 || h <= 0) return
        canvas.save()
        canvas.clipRect(r)

        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            0xFF0E2A40.toInt(), 0xFF081A2A.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(r, p)
        glow(canvas, r.left, r.top, w * .8f, 0x40A5E8FF)
        glow(canvas, r.right, r.top, w * .8f, 0x337DD7F7)
        glow(canvas, r.centerX(), r.bottom, w * .8f, 0x3038A0DC)

        // Salju: posisi tetap per keping, jadi tidak loncat.
        p.shader = null
        p.color = 0xFFEAF8FF.toInt()
        p.textAlign = Paint.Align.CENTER
        p.setShadowLayer(4 * d, 0f, 0f, 0xFFBEF0FF.toInt())
        val now = SystemClock.uptimeMillis() / 1000f
        for (i in 0 until 30) {
            val dur = 6f + (i % 5) * 1.4f
            val t = ((now + i * .83f) % dur) / dur
            val x = r.left + w * ((i * 41 + 7) % 97) / 100f +
                kotlin.math.sin(t * 6.28f) * 8 * d
            val y = r.top + t * (h + 20 * d) - 10 * d
            p.textSize = (10 + (i % 4) * 3) * d
            p.alpha = (230 * minOf(1f, t * 8, (1 - t) * 4)).toInt()
            canvas.drawText(if (i % 3 == 0) "*" else "❄", x, y, p)
        }
        p.clearShadowLayer()
        p.alpha = 255

        // Tumpukan salju di dasar.
        p.color = 0xE6F0FBFF.toInt()
        for ((cx, rad) in listOf(.12f to 46f, .42f to 64f, .74f to 52f, .96f to 40f)) {
            val x = r.left + w * cx
            canvas.drawOval(x - rad * d, r.bottom - 6 * d, x + rad * d, r.bottom + 6 * d, p)
        }

        p.style = Paint.Style.STROKE
        p.strokeWidth = 2 * d
        p.color = 0xFF7DD7F7.toInt()
        canvas.drawRect(r, p)
        canvas.restore()
        invalidateSelf() // frame berikutnya
    }

    private fun glow(c: Canvas, x: Float, y: Float, rad: Float, color: Int) {
        p.color = Color.WHITE
        p.shader = RadialGradient(x, y, rad, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, rad, p)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Angka balok es bergradasi + pantulan di bawahnya. */
class IceClockView(context: Context) : TextView(context) {
    override fun onDraw(canvas: Canvas) {
        paint.shader = LinearGradient(0f, paddingTop.toFloat(), 0f, paddingTop + textSize * 1.2f,
            intArrayOf(Color.WHITE, 0xFFDFF6FF.toInt(), 0xFF6FC3EA.toInt(), 0xFFC9F1FF.toInt()),
            null, Shader.TileMode.CLAMP)
        super.onDraw(canvas)
        val base = (baseline + 2 * resources.displayMetrics.density)
        canvas.save()
        canvas.clipRect(0f, base, width.toFloat(), height.toFloat())
        canvas.saveLayerAlpha(0f, base, width.toFloat(), height.toFloat(), 55)
        canvas.scale(1f, -1f, 0f, base)
        super.onDraw(canvas)
        canvas.restore()
        canvas.restore()
    }
}
