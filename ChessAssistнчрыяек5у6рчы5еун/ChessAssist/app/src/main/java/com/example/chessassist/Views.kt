package com.example.chessassist

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Выделение рамки доски пальцем. */
class SelectView(c: Context, private val done: (Rect) -> Unit) : View(c) {
    private var x0 = 0f; private var y0 = 0f; private var x1 = 0f; private var y1 = 0f
    private val box = Paint().apply { color = Color.CYAN; style = Paint.Style.STROKE; strokeWidth = 6f }
    private val txt = Paint().apply { color = Color.WHITE; textSize = 48f; setShadowLayer(6f, 0f, 0f, Color.BLACK) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; x1 = x0; y1 = y0 }
            MotionEvent.ACTION_MOVE -> { x1 = e.x; y1 = e.y; invalidate() }
            MotionEvent.ACTION_UP -> {
                val s = max(abs(x1 - x0), abs(y1 - y0))
                val l = if (x1 >= x0) x0 else x0 - s
                val t = if (y1 >= y0) y0 else y0 - s
                done(Rect(l.toInt(), t.toInt(), (l + s).toInt(), (t + s).toInt()))
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0x33000000)
        c.drawText("Проведите по доске от угла к углу", 40f, 200f, txt)
        val s = max(abs(x1 - x0), abs(y1 - y0))
        val l = if (x1 >= x0) x0 else x0 - s
        val t = if (y1 >= y0) y0 else y0 - s
        c.drawRect(l, t, l + s, t + s, box)
    }
}

/** Стрелка лучшего хода поверх доски. */
class ArrowView(c: Context) : View(c) {
    private var mv: String? = null
    private var f: Rect? = null
    private var fl = false
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xB000C853.toInt(); style = Paint.Style.STROKE; strokeWidth = 18f; strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB000C853.toInt(); style = Paint.Style.FILL }

    fun set(m: String?, r: Rect, flipped: Boolean) { mv = m; f = r; fl = flipped; invalidate() }

    override fun onDraw(c: Canvas) {
        val m = mv ?: return
        val r = f ?: return
        if (m.length < 4) return
        val s = r.width() / 8f
        fun pt(file: Int, rank: Int) =
            if (!fl) PointF(r.left + (file + .5f) * s, r.top + (7 - rank + .5f) * s)
            else PointF(r.left + (7 - file + .5f) * s, r.top + (rank + .5f) * s)
        val a = pt(m[0] - 'a', m[1] - '1')
        val b = pt(m[2] - 'a', m[3] - '1')
        val len = hypot(b.x - a.x, b.y - a.y)
        if (len < 1f) return
        val ux = (b.x - a.x) / len; val uy = (b.y - a.y) / len
        val head = s * 0.45f
        c.drawLine(a.x, a.y, b.x - ux * head * 0.6f, b.y - uy * head * 0.6f, line)
        val p = Path().apply {
            moveTo(b.x, b.y)
            lineTo(b.x - ux * head - uy * head * .5f, b.y - uy * head + ux * head * .5f)
            lineTo(b.x - ux * head + uy * head * .5f, b.y - uy * head - ux * head * .5f)
            close()
        }
        c.drawPath(p, fill)
    }
}
