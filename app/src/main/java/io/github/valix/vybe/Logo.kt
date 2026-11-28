package io.github.valix.vybe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/** The Vybe logo: a V whose notch holds a gold play arrow, then "ybe". Traced from the original logo artwork (322 x 291 units). */
object Logo {
    const val GOLD = 0xFFE5A815.toInt()
    private const val W = 322f; private const val H = 291f
    private fun poly(vararg p: Float) = Path().apply { moveTo(p[0], p[1]); var i = 2; while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }; close() }
    private val vee = Path().apply {
        addPath(poly(0f, 0f, 80f, 0f, 190f, 208f, 155f, 285f))
        addPath(poly(260f, 0f, 322f, 0f, 250f, 136f, 206f, 108f))
    }
    private val arrow = poly(156f, 95f, 288f, 188f, 173f, 291f, 220f, 188f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-black", Typeface.NORMAL); letterSpacing = -0.02f }

    /** Just the V mark, top-left at x,y and h tall. */
    fun mark(c: Canvas, x: Float, y: Float, h: Float, ink: Int = Kit.TEXT) {
        val s = h / H
        c.save(); c.translate(x, y); c.scale(s, s)
        paint.color = ink; c.drawPath(vee, paint)
        paint.color = GOLD; c.drawPath(arrow, paint)
        c.restore()
    }

    /** The whole "Vybe" word, top-left at x,y and h tall (the b reaches the top of the V). Returns its width. */
    fun full(c: Canvas, x: Float, y: Float, h: Float, ink: Int = Kit.TEXT): Float {
        mark(c, x, y, h, ink)
        val s = h / H
        word.color = ink; word.textSize = h * 1.36f
        val tx = x + (W + 4f) * s
        c.drawText("ybe", tx, y + h, word)
        return tx - x + word.measureText("ybe")
    }

}
