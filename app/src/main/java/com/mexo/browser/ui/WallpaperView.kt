package com.mexo.browser.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mexo's own start-page wallpaper, drawn in code: a dotted wave sweeping
 * across the screen (dark) with pink/purple accents. Variants:
 * "wave" (dotted wave), "gradient" (soft colour gradient + sparse dots),
 * "plain" (nothing, just the theme background showing through).
 * This is an original drawing, not copied artwork.
 */
class WallpaperView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var variant: String = "wave"
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dark: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        when (variant) {
            "plain" -> Unit
            "gradient" -> drawGradient(canvas, w, h)
            else -> drawWave(canvas, w, h)
        }
    }

    private fun drawGradient(canvas: Canvas, w: Float, h: Float) {
        val colors = if (dark) {
            intArrayOf(0xFF0B0B10.toInt(), 0xFF2A1020.toInt(), 0xFF120A24.toInt(), 0xFF000000.toInt())
        } else {
            intArrayOf(0xFFF7F7FA.toInt(), 0xFFFCE4E9.toInt(), 0xFFE8E4FF.toInt(), 0xFFF5F5F7.toInt())
        }
        paint.shader = LinearGradient(0f, 0f, w, h, colors, null, Shader.TileMode.CLAMP)
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        drawDots(canvas, w, h, sparse = true)
    }

    private fun drawWave(canvas: Canvas, w: Float, h: Float) {
        // Base wash so the start page reads as a wallpaper, not a blank page.
        val base = if (dark) {
            intArrayOf(0xFF000000.toInt(), 0xFF0A0A12.toInt(), 0xFF000000.toInt())
        } else {
            intArrayOf(0xFFF5F5F7.toInt(), 0xFFECECF2.toInt(), 0xFFF5F5F7.toInt())
        }
        paint.shader = LinearGradient(0f, 0f, 0f, h, base, null, Shader.TileMode.CLAMP)
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        drawDots(canvas, w, h, sparse = false)
    }

    /**
     * Rows of small dots following two overlapping sine waves (one sweeping
     * through the upper third, one through the lower third), brighter and
     * pinker near the wave crests, fading away from them.
     */
    private fun drawDots(canvas: Canvas, w: Float, h: Float, sparse: Boolean) {
        val step = if (sparse) w / 26f else w / 38f
        val maxR = step * 0.16f
        val pink = intArrayOf(230, 57, 80)
        val purple = intArrayOf(150, 80, 220)
        val neutral = if (dark) intArrayOf(210, 210, 225) else intArrayOf(90, 90, 110)
        var row = 0
        var y = step * 0.5f
        while (y < h) {
            var col = 0
            var x = step * 0.5f
            while (x < w) {
                val u = x / w
                val v = y / h
                // Two wave bands.
                val wave1 = 0.30f + 0.16f * sin((u * 1.6f + 0.15f) * 2f * PI.toFloat()).toFloat()
                val wave2 = 0.78f + 0.13f * sin((u * 1.3f + 0.55f) * 2f * PI.toFloat()).toFloat()
                val d1 = kotlin.math.abs(v - wave1)
                val d2 = kotlin.math.abs(v - wave2)
                val d = minOf(d1, d2)
                val band = (1f - (d / 0.30f)).coerceIn(0f, 1f)
                if (band > 0.03f) {
                    val glow = band * band
                    val mixPink = if (d1 <= d2) 0.75f else 0.45f
                    val r = (neutral[0] + (pink[0] - neutral[0]) * mixPink * glow).toInt()
                    val g = (neutral[1] + ((pink[1] + purple[1]) / 2 - neutral[1]) * glow).toInt()
                    val b = (neutral[2] + (purple[2] - neutral[2]) * (1f - mixPink) * glow).toInt()
                    val alpha = ((if (dark) 235 else 200) * glow + 18).toInt().coerceIn(0, 255)
                    paint.color = Color.argb(alpha, r, g, b)
                    paint.style = Paint.Style.FILL
                    val radius = maxR * (0.35f + 0.65f * glow)
                    canvas.drawCircle(x, y, radius, paint)
                }
                x += step
                col++
            }
            y += step
            row++
        }
    }
}
