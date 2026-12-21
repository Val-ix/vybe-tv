package io.github.valix.vybe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** Plain icons for the video controls, drawn about their centre on a 48-unit square. */
object Icons {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3.6f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private fun tri(x0: Float, x1: Float, h: Float) = Path().apply { moveTo(x0, -h); lineTo(x1, 0f); lineTo(x0, h); close() }
    private val star = Path().apply {
        for (k in 0 until 10) { val r = if (k % 2 == 0) 15f else 6.5f; val a = Math.toRadians(-90.0 + k * 36.0); val x = (r * Math.cos(a)).toFloat(); val y = (r * Math.sin(a)).toFloat() + 1f; if (k == 0) moveTo(x, y) else lineTo(x, y) }
        close()
    }
    private val play = tri(-11f, 17f, 17f)
    private val next = tri(-14f, 9f, 14f)
    private val prev = tri(14f, -9f, 14f)
    private val skip1 = tri(-16f, 0f, 13f); private val skip2 = tri(0f, 16f, 13f)
    private val speaker = Path().apply { moveTo(-18f, -6f); lineTo(-11f, -6f); lineTo(-2f, -14f); lineTo(-2f, 14f); lineTo(-11f, 6f); lineTo(-18f, 6f); close() }

    private val house = Path().apply { moveTo(-14f, -2f); lineTo(0f, -14f); lineTo(14f, -2f); moveTo(-10f, -5f); lineTo(-10f, 13f); lineTo(10f, 13f); lineTo(10f, -5f) }
    private val hill = Path().apply { moveTo(-12f, 9f); lineTo(-4f, -1f); lineTo(2f, 5f); lineTo(6f, 1f); lineTo(12f, 9f); close() }
    private val arrow = Path().apply { moveTo(3f, -21f); lineTo(14f, -13f); lineTo(2f, -6f); close() }
    private val small = tri(-4f, 6f, 6f)
    private val shuf = Path().apply { moveTo(-16f, -9f); lineTo(-7f, -9f); cubicTo(0f, -9f, 0f, 9f, 7f, 9f); lineTo(15f, 9f); moveTo(-16f, 9f); lineTo(-7f, 9f); cubicTo(0f, 9f, 0f, -9f, 7f, -9f); lineTo(15f, -9f) }
    private val mark = Path().apply { moveTo(-10f, -15f); lineTo(10f, -15f); lineTo(10f, 15f); lineTo(0f, 7f); lineTo(-10f, 15f); close() }

    fun draw(c: Canvas, id: String, x: Float, y: Float, color: Int, scale: Float = 1f) {
        fill.color = color; line.color = color
        c.save(); c.translate(x, y); c.scale(scale, scale)
        when (id) {
            "Play" -> c.drawPath(play, fill)
            "Pause" -> { c.drawRoundRect(-13f, -16f, -4f, 16f, 2f, 2f, fill); c.drawRoundRect(4f, -16f, 13f, 16f, 2f, 2f, fill) }
            "Next" -> { c.drawPath(next, fill); c.drawRoundRect(10f, -14f, 15f, 14f, 2f, 2f, fill) }
            "Prev" -> { c.drawPath(prev, fill); c.drawRoundRect(-15f, -14f, -10f, 14f, 2f, 2f, fill) }
            "Skip" -> { c.drawPath(skip1, fill); c.drawPath(skip2, fill) }
            "Subs" -> { c.drawRoundRect(-20f, -14f, 20f, 14f, 5f, 5f, line); c.drawLine(-12f, 1f, -3f, 1f, line); c.drawLine(4f, 1f, 12f, 1f, line); c.drawLine(-12f, 7.5f, 4f, 7.5f, line); c.drawLine(10f, 7.5f, 12f, 7.5f, line) }
            "Audio" -> { c.drawPath(speaker, fill); c.drawArc(-8f, -8f, 8f, 8f, -50f, 100f, false, line); c.drawArc(-15f, -15f, 15f, 15f, -50f, 100f, false, line) }
            "More" -> { c.drawLine(-5f, -10f, 5f, 0f, line); c.drawLine(5f, 0f, -5f, 10f, line) }
            "Refresh" -> { c.drawArc(-15f, -15f, 15f, 15f, -60f, 290f, false, line); c.drawPath(arrow, fill) }
            "Gear" -> { for (k in 0 until 8) { c.save(); c.rotate(k * 45f); c.drawRoundRect(-4f, -20f, 4f, -12f, 1.5f, 1.5f, fill); c.restore() }; c.drawCircle(0f, 0f, 13f, line); c.drawCircle(0f, 0f, 4.5f, fill) }
            "Search" -> { c.drawCircle(-4f, -4f, 11f, line); c.drawLine(4f, 4f, 13f, 13f, line) }
            "Home" -> { c.drawPath(house, line) }
            "Star" -> { c.drawPath(star, line) }
            "User" -> { c.drawCircle(0f, -7f, 7.5f, line); c.drawArc(-14f, 5f, 14f, 33f, 200f, 140f, false, line) }
            "Film" -> { c.drawRoundRect(-15f, -12f, 15f, 12f, 4f, 4f, line); c.drawLine(-15f, -4f, 15f, -4f, line); for (d in listOf(-8f, 0f, 8f)) c.drawLine(d - 2f, -12f, d + 2f, -4f, line) }
            "Tv" -> { c.drawRoundRect(-16f, -12f, 16f, 9f, 4f, 4f, line); c.drawLine(-7f, 15f, 7f, 15f, line) }
            "Music" -> { c.drawLine(4f, 8f, 4f, -14f, line); c.drawLine(4f, -14f, 13f, -10f, line); c.drawCircle(-1f, 9f, 5f, fill) }
            "Photo" -> { c.drawRoundRect(-15f, -12f, 15f, 12f, 4f, 4f, line); c.drawPath(hill, fill); c.drawCircle(7f, -5f, 2.6f, fill) }
            "Playlist" -> { for (d in -1..0) c.drawLine(-15f, d * 9f - 4f, 9f, d * 9f - 4f, line); c.drawLine(-15f, 14f, -1f, 14f, line); c.drawPath(android.graphics.Path().apply { moveTo(5f, 5f); lineTo(16f, 11.5f); lineTo(5f, 18f); close() }, fill) }
            "List" -> for (d in -1..1) { c.drawCircle(-12f, d * 8f, 2f, fill); c.drawLine(-5f, d * 8f, 14f, d * 8f, line) }
            "Menu" -> for (d in -1..1) c.drawCircle(d * 14f, 0f, 4.2f, fill)
            "Restart" -> { c.save(); c.scale(-1f, 1f); c.drawArc(-15f, -15f, 15f, 15f, -60f, 290f, false, line); c.drawPath(arrow, fill); c.restore(); c.drawPath(small, fill) }
            "Check" -> { c.drawCircle(0f, 0f, 15f, line); c.drawLine(-7f, 0f, -2f, 6f, line); c.drawLine(-2f, 6f, 8f, -6f, line) }
            "Shuffle" -> { c.drawPath(shuf, line); c.drawLine(10f, -14f, 15f, -9f, line); c.drawLine(15f, -9f, 10f, -4f, line); c.drawLine(10f, 4f, 15f, 9f, line); c.drawLine(15f, 9f, 10f, 14f, line) }
            "Bookmark" -> c.drawPath(mark, line)
            "BookmarkOn" -> { c.drawPath(mark, line); c.drawPath(mark, fill) }
        }
        c.restore()
    }
}
