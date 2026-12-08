package com.example.chessassist

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Распознавание доски без нейросети: «Учить» запоминает силуэты фигур
 * с начальной позиции (белые снизу, либо с включённым «Флип»).
 * Тип фигуры определяется по силуэту, цвет по яркости.
 */
class BoardRecognizer {
    private val n = 24
    private val minCount = 55
    private val types = "PNBRQK"
    private var tmpl: Array<FloatArray>? = null
    private var thr = 128f

    private class Cell(val sil: BooleanArray, val count: Int, val lum: Float)

    private fun cell(b: Bitmap, r: Int, c: Int): Cell {
        val cw = b.width / 8
        val ch = b.height / 8
        val crop = Bitmap.createBitmap(b, c * cw, r * ch, cw, ch)
        val sc = Bitmap.createScaledBitmap(crop, n, n, true)
        val px = IntArray(n * n)
        sc.getPixels(px, 0, n, 0, 0, n, n)

        // фон клетки: медиана по краевому кольцу (устойчиво к подписям координат)
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (y in 0 until n) for (x in 0 until n) {
            if (x <= 2 || y <= 2 || x >= n - 3 || y >= n - 3) {
                val p = px[y * n + x]
                rs.add(Color.red(p)); gs.add(Color.green(p)); bs.add(Color.blue(p))
            }
        }
        rs.sort(); gs.sort(); bs.sort()
        val mr = rs[rs.size / 2]; val mg = gs[gs.size / 2]; val mb = bs[bs.size / 2]

        val mask = BooleanArray(n * n)
        for (y in 3 until n - 3) for (x in 3 until n - 3) {
            val p = px[y * n + x]
            val d = abs(Color.red(p) - mr) + abs(Color.green(p) - mg) + abs(Color.blue(p) - mb)
            mask[y * n + x] = d > 90
        }

        // заливка фона от границ: всё, что не достижимо, это силуэт (закрывает «дырки» внутри контура)
        val reach = BooleanArray(n * n)
        val q = ArrayDeque<Int>()
        for (i in 0 until n) for (j in intArrayOf(0, n - 1)) {
            q.add(i * n + j); q.add(j * n + i)
        }
        while (q.isNotEmpty()) {
            val v = q.removeFirst()
            if (reach[v] || mask[v]) continue
            reach[v] = true
            val x = v % n; val y = v / n
            if (x > 0) q.add(v - 1)
            if (x < n - 1) q.add(v + 1)
            if (y > 0) q.add(v - n)
            if (y < n - 1) q.add(v + n)
        }
        val sil = BooleanArray(n * n) { !reach[it] }
        val lums = ArrayList<Float>()
        var cnt = 0
        for (i in 0 until n * n) if (sil[i]) {
            cnt++
            val p = px[i]
            lums.add(0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p))
        }
        lums.sort()
        return Cell(sil, cnt, if (lums.isEmpty()) 0f else lums[lums.size / 2])
    }

    /** Начальная позиция на экране. Возвращает false, если картинка не похожа. */
    fun learn(b: Bitmap, flipped: Boolean): Boolean {
        val sums = Array(6) { FloatArray(n * n) }
        val cnt = IntArray(6)
        var wl = 0f; var wn = 0; var bl = 0f; var bn = 0
        val back = "RNBQKBNR"
        for (r in 0..7) for (c in 0..7) {
            val rr = if (flipped) 7 - r else r      // 0 = 8-я горизонталь, 7 = 1-я
            val cc = if (flipped) 7 - c else c
            val ce = cell(b, r, c)
            val should = rr <= 1 || rr >= 6
            if (should && ce.count < minCount) return false
            if (!should && ce.count >= minCount) return false
            if (!should) continue
            val t = if (rr == 1 || rr == 6) 0 else types.indexOf(back[cc])
            for (i in 0 until n * n) if (ce.sil[i]) sums[t][i] += 1f
            cnt[t]++
            if (rr >= 6) { wl += ce.lum; wn++ } else { bl += ce.lum; bn++ }
        }
        val wa = wl / wn
        val ba = bl / bn
        if (wa <= ba + 20f) return false
        thr = (wa + ba) / 2f
        tmpl = Array(6) { t -> FloatArray(n * n) { sums[t][it] / cnt[t] } }
        return true
    }

    /** Возвращает 8 строк расстановки FEN от 8-й горизонтали к 1-й. */
    fun recognize(b: Bitmap, flipped: Boolean): List<String>? {
        val t = tmpl ?: return null
        val rows = ArrayList<String>()
        for (rr in 0..7) {
            val sb = StringBuilder()
            var empty = 0
            for (cc in 0..7) {
                val r = if (flipped) 7 - rr else rr
                val c = if (flipped) 7 - cc else cc
                val ce = cell(b, r, c)
                if (ce.count < minCount) { empty++; continue }
                var best = 0
                var bestScore = -1f
                for (k in 0..5) {
                    var inter = 0f; var uni = 0f
                    for (i in 0 until n * n) {
                        val s = if (ce.sil[i]) 1f else 0f
                        inter += min(s, t[k][i]); uni += max(s, t[k][i])
                    }
                    val sc = if (uni > 0f) inter / uni else 0f
                    if (sc > bestScore) { bestScore = sc; best = k }
                }
                if (empty > 0) { sb.append(empty); empty = 0 }
                val ch = types[best]
                sb.append(if (ce.lum > thr) ch else ch.lowercaseChar())
            }
            if (empty > 0) sb.append(empty)
            rows.add(sb.toString())
        }
        return rows
    }
}

object Fen {
    private fun expand(row: String): String {
        val sb = StringBuilder()
        for (ch in row) if (ch.isDigit()) repeat(ch - '0') { sb.append('.') } else sb.append(ch)
        return sb.toString()
    }

    fun build(rows: List<String>, whiteToMove: Boolean): String? {
        val all = rows.joinToString("")
        if (all.count { it == 'K' } != 1 || all.count { it == 'k' } != 1) return null
        val r1 = expand(rows[7]); val r8 = expand(rows[0])
        if (r1.length != 8 || r8.length != 8) return null
        val c = StringBuilder()
        if (r1[4] == 'K' && r1[7] == 'R') c.append('K')
        if (r1[4] == 'K' && r1[0] == 'R') c.append('Q')
        if (r8[4] == 'k' && r8[7] == 'r') c.append('k')
        if (r8[4] == 'k' && r8[0] == 'r') c.append('q')
        if (c.isEmpty()) c.append('-')
        return rows.joinToString("/") + (if (whiteToMove) " w " else " b ") + c + " - 0 1"
    }
}
