package io.github.daveskura.davegps

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A tiny four-shade screen, drawn one fat pixel at a time. 0 is blank, 3 is darkest. */
class Lcd {
    val pixels = ByteArray(W * H)
    private var clipTop = 0
    private var clipBottom = H

    fun clip(top: Int, bottom: Int) {
        clipTop = top
        clipBottom = bottom
    }

    fun noClip() = clip(0, H)

    fun px(x: Int, y: Int, c: Int = 3) {
        if (x in 0 until W && y >= clipTop && y < clipBottom) pixels[y * W + x] = c.toByte()
    }

    fun fill(x: Int, y: Int, w: Int, h: Int, c: Int = 3) {
        for (j in y until y + h) for (i in x until x + w) px(i, j, c)
    }

    fun box(x: Int, y: Int, w: Int, h: Int, c: Int = 3) {
        fill(x, y, w, 1, c)
        fill(x, y + h - 1, w, 1, c)
        fill(x, y, 1, h, c)
        fill(x + w - 1, y, 1, h, c)
    }

    fun line(x0: Double, y0: Double, x1: Double, y1: Double, c: Int = 3, dash: Int = 0) {
        // Clip first (Liang-Barsky): an end point may be thousands of kilometres off screen.
        val dx = x1 - x0
        val dy = y1 - y0
        var t0 = 0.0
        var t1 = 1.0
        val p = doubleArrayOf(-dx, dx, -dy, dy)
        val q = doubleArrayOf(x0, W - 1 - x0, y0 - clipTop, clipBottom - 1 - y0)
        for (i in 0..3) {
            if (p[i] == 0.0) {
                if (q[i] < 0) return
            } else {
                val r = q[i] / p[i]
                if (p[i] < 0) t0 = max(t0, r) else t1 = min(t1, r)
            }
        }
        if (t0 > t1) return
        val ax = x0 + t0 * dx
        val ay = y0 + t0 * dy
        val bx = x0 + t1 * dx
        val by = y0 + t1 * dy
        val steps = max(1, max(abs(bx - ax), abs(by - ay)).roundToInt())
        for (i in 0..steps) {
            if (dash > 0 && (i / dash) % 2 == 1) continue
            val t = i.toDouble() / steps
            px((ax + (bx - ax) * t).roundToInt(), (ay + (by - ay) * t).roundToInt(), c)
        }
    }

    fun circle(cx: Int, cy: Int, r: Int, c: Int = 3) {
        var x = r
        var y = 0
        var e = 1 - r
        while (x >= y) {
            for ((a, b) in arrayOf(x to y, y to x)) {
                px(cx + a, cy + b, c); px(cx - a, cy + b, c)
                px(cx + a, cy - b, c); px(cx - a, cy - b, c)
            }
            y++
            if (e < 0) e += 2 * y + 1 else { x--; e += 2 * (y - x) + 1 }
        }
    }

    fun triangle(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, c: Int = 3) {
        fun side(px: Double, py: Double, qx: Double, qy: Double, x: Int, y: Int) =
            (qx - px) * (y - py) - (qy - py) * (x - px)
        for (y in minOf(ay, by, cy).toInt() - 1..maxOf(ay, by, cy).toInt() + 1) {
            for (x in minOf(ax, bx, cx).toInt() - 1..maxOf(ax, bx, cx).toInt() + 1) {
                val s = side(ax, ay, bx, by, x, y)
                val t = side(bx, by, cx, cy, x, y)
                val u = side(cx, cy, ax, ay, x, y)
                if ((s >= 0 && t >= 0 && u >= 0) || (s <= 0 && t <= 0 && u <= 0)) px(x, y, c)
            }
        }
    }

    fun text(x: Int, y: Int, s: String, scale: Int = 1, c: Int = 3) {
        s.uppercase().forEachIndexed { i, ch ->
            val glyph = Font.glyph(ch)
            for (col in 0 until 5) for (row in 0 until 8) {
                if (glyph[col] shr row and 1 == 1) {
                    fill(x + (i * 6 + col) * scale, y + row * scale, scale, scale, c)
                }
            }
        }
    }

    fun textCentered(y: Int, s: String, scale: Int = 1, c: Int = 3) =
        text((W - width(s, scale)) / 2, y, s, scale, c)

    fun textRight(right: Int, y: Int, s: String, scale: Int = 1, c: Int = 3) =
        text(right - width(s, scale), y, s, scale, c)

    companion object {
        const val W = 120
        const val H = 148
        fun width(s: String, scale: Int = 1) = (s.length * 6 - 1) * scale
    }
}

/** Classic 5x7 character-LCD lettering: five columns per letter, lowest bit at the top. */
object Font {
    private const val ASCII =
        "0000000000 00005F0000 0007000700 147F147F14 242A7F2A12 2313086462 3649562050 0008070300 " +
        "001C224100 0041221C00 2A1C7F1C2A 08083E0808 0080703000 0808080808 0000606000 2010080402 " +
        "3E5149453E 00427F4000 7249494946 2141494D33 1814127F10 2745454539 3C4A494931 4121110907 " +
        "3649494936 464949291E 0000140000 0040340000 0008142241 1414141414 0041221408 0201590906 " +
        "3E415D594E 7C1211127C 7F49494936 3E41414122 7F4141413E 7F49494941 7F09090901 3E41415173 " +
        "7F0808087F 00417F4100 2040413F01 7F08142241 7F40404040 7F021C027F 7F0408107F 3E4141413E " +
        "7F09090906 3E4151215E 7F09192946 2649494932 03017F0103 3F4040403F 1F2040201F 3F4038403F " +
        "6314081463 0304780403 6159494D43"

    private val glyphs: Map<Char, IntArray> = buildMap {
        ASCII.split(' ').forEachIndexed { i, hex -> put(' ' + i, parse(hex)) }
        put('°', parse("0006090906"))
        put('±', parse("44445F4444"))
    }

    private fun parse(hex: String) = IntArray(5) { hex.substring(it * 2, it * 2 + 2).toInt(16) }

    fun has(ch: Char) = ch in glyphs

    fun glyph(ch: Char): IntArray = glyphs[ch] ?: glyphs.getValue('?')
}
