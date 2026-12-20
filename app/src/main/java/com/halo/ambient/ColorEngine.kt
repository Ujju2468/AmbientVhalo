package com.halo.ambient

import kotlin.math.max
import kotlin.math.min

/**
 * Turns a tiny RGBA frame into one colour per LED (0xRRGGBB, physical strip order).
 * Canonical order, seen from the front: left (bottom→top), top (left→right),
 * right (top→bottom), bottom (right→left). Direction + offset map it to the real strip.
 */
class ColorEngine {
    private var zones = IntArray(0)          // x0,y0,x1,y1 per canonical LED
    private var zonesFor: Config? = null
    private var zonesArea = -1L
    private var out = IntArray(0)
    private val bars = IntArray(4)           // crop: top, bottom, left, right (px)
    private val cand = IntArray(4)
    private var stable = 0

    /** True when the whole frame is black (DRM-protected video shows up like this). */
    var frameBlack = false
        private set

    fun process(px: ByteArray, w: Int, h: Int, stride: Int, ps: Int, cfg: Config): IntArray {
        val n = cfg.total
        if (out.size != n) out = IntArray(n)
        if (n == 0) return out
        scan(px, w, h, stride, ps, cfg.blackBars)

        val x0 = bars[2]; val y0 = bars[0]; val x1 = w - bars[3]; val y1 = h - bars[1]
        val area = (x0.toLong() shl 48) or (y0.toLong() shl 32) or (x1.toLong() shl 16) or y1.toLong()
        if (cfg !== zonesFor || area != zonesArea) {
            buildZones(cfg, x0, y0, x1, y1); zonesFor = cfg; zonesArea = area
        }

        for (k in 0 until n) {
            val z = canonical(k, cfg) * 4
            var r = 0; var g = 0; var b = 0; var c = 0
            for (y in zones[z + 1] until zones[z + 3]) {
                var i = y * stride + zones[z] * ps
                for (x in zones[z] until zones[z + 2]) {
                    r += px[i].toInt() and 255
                    g += px[i + 1].toInt() and 255
                    b += px[i + 2].toInt() and 255
                    i += ps; c++
                }
            }
            out[k] = if (c == 0) 0 else grade(r / c, g / c, b / c, cfg.saturation, cfg.brightness)
        }
        return out
    }

    /** Black-frame check + letterbox/pillarbox detection with hysteresis (no flicker). */
    private fun scan(px: ByteArray, w: Int, h: Int, stride: Int, ps: Int, detect: Boolean) {
        var black = true
        var y = 0
        while (y < h && black) {
            var x = 0
            while (x < w) { if (lum(px, y * stride + x * ps) > 6) { black = false; break }; x += 8 }
            y += 6
        }
        frameBlack = black
        if (black) return                     // keep last bars during black frames
        if (!detect) { bars.fill(0); return }

        var t = 0; while (t < h / 4 && darkRow(px, t, w, stride, ps)) t++
        var b = 0; while (b < h / 4 && darkRow(px, h - 1 - b, w, stride, ps)) b++
        val v = min(t, b)                     // bars are symmetric; a dark sky isn't a bar
        var l = 0; while (l < w / 5 && darkCol(px, l, v, h - v, stride, ps)) l++
        var r = 0; while (r < w / 5 && darkCol(px, w - 1 - r, v, h - v, stride, ps)) r++
        val s = min(l, r)

        if (cand[0] == v && cand[2] == s) stable++ else { cand[0] = v; cand[2] = s; stable = 0 }
        // Shrinking is always safe (content got brighter); growing needs ~0.5 s of agreement.
        if (stable >= 30 || (v <= bars[0] && s <= bars[2])) {
            bars[0] = v; bars[1] = v; bars[2] = s; bars[3] = s
        }
    }

    private fun lum(px: ByteArray, i: Int) =
        max(px[i].toInt() and 255, max(px[i + 1].toInt() and 255, px[i + 2].toInt() and 255))

    private fun darkRow(px: ByteArray, y: Int, w: Int, stride: Int, ps: Int): Boolean {
        var x = 0; val o = y * stride
        while (x < w) { if (lum(px, o + x * ps) > 20) return false; x += 2 }
        return true
    }

    private fun darkCol(px: ByteArray, x: Int, y0: Int, y1: Int, stride: Int, ps: Int): Boolean {
        var y = y0
        while (y < y1) { if (lum(px, y * stride + x * ps) > 20) return false; y += 2 }
        return true
    }

    private fun buildZones(cfg: Config, x0: Int, y0: Int, x1: Int, y1: Int) {
        if (zones.size != cfg.total * 4) zones = IntArray(cfg.total * 4)
        val cw = x1 - x0; val ch = y1 - y0
        val dx = max(1, cw * cfg.depth / 100); val dy = max(1, ch * cfg.depth / 100)
        var i = 0
        fun put(ax: Int, ay: Int, bx: Int, by: Int) {
            zones[i] = ax; zones[i + 1] = ay; zones[i + 2] = max(bx, ax + 1); zones[i + 3] = max(by, ay + 1); i += 4
        }
        val (l, t, r, b) = listOf(cfg.left, cfg.top, cfg.right, cfg.bottom)
        for (j in 0 until l) put(x0, y1 - (j + 1) * ch / l, x0 + dx, y1 - j * ch / l)
        for (j in 0 until t) put(x0 + j * cw / t, y0, x0 + (j + 1) * cw / t, y0 + dy)
        for (j in 0 until r) put(x1 - dx, y0 + j * ch / r, x1, y0 + (j + 1) * ch / r)
        for (j in 0 until b) put(x1 - (j + 1) * cw / b, y1 - dy, x1 - j * cw / b, y1)
    }

    companion object {
        /** Saturation boost around luma, then brightness. Near-black snaps to off (no flicker). */
        fun grade(r0: Int, g0: Int, b0: Int, sat: Int, bri: Int): Int {
            val l = (r0 * 299 + g0 * 587 + b0 * 114) / 1000
            val r = (l + (r0 - l) * sat / 100).coerceIn(0, 255) * bri / 100
            val g = (l + (g0 - l) * sat / 100).coerceIn(0, 255) * bri / 100
            val b = (l + (b0 - l) * sat / 100).coerceIn(0, 255) * bri / 100
            if (max(r, max(g, b)) < 3) return 0
            return (r shl 16) or (g shl 8) or b
        }

        /** Physical strip index → canonical position. */
        fun canonical(k: Int, cfg: Config): Int {
            val n = cfg.total
            val o = Math.floorMod(cfg.offset, n)
            return if (cfg.clockwise) (o + k) % n else Math.floorMod(o - k, n)
        }

        /** Canonical position → point on the screen edge, as fractions 0..1. */
        fun ledPoint(c: Int, cfg: Config, p: FloatArray) {
            var j = c
            if (j < cfg.left) { p[0] = 0f; p[1] = 1f - (j + .5f) / cfg.left; return }; j -= cfg.left
            if (j < cfg.top) { p[0] = (j + .5f) / cfg.top; p[1] = 0f; return }; j -= cfg.top
            if (j < cfg.right) { p[0] = 1f; p[1] = (j + .5f) / cfg.right; return }; j -= cfg.right
            p[0] = 1f - (j + .5f) / cfg.bottom; p[1] = 1f
        }

        /** Setup aid: left = red, top = green, right = blue, bottom = white. */
        fun testPattern(cfg: Config): IntArray {
            val s = 255 * cfg.brightness / 100
            val side = intArrayOf(s shl 16, s shl 8, s, (s shl 16) or (s shl 8) or s)
            val a = cfg.left; val b = a + cfg.top; val c = b + cfg.right
            return IntArray(cfg.total) { k ->
                val p = canonical(k, cfg)
                side[if (p < a) 0 else if (p < b) 1 else if (p < c) 2 else 3]
            }
        }

        /** BT.601 limited-range YUV → 0xRRGGBB (used by the compatibility capture path). */
        fun yuv(y: Int, u: Int, v: Int): Int {
            val yy = (y - 16) * 298; val uu = u - 128; val vv = v - 128
            val r = ((yy + 409 * vv + 128) shr 8).coerceIn(0, 255)
            val g = ((yy - 100 * uu - 208 * vv + 128) shr 8).coerceIn(0, 255)
            val b = ((yy + 516 * uu + 128) shr 8).coerceIn(0, 255)
            return (r shl 16) or (g shl 8) or b
        }

        /** Lounge light: steady warm white at the chosen brightness. */
        fun lounge(cfg: Config): IntArray {
            val k = cfg.brightness
            val c = ((255 * k / 100) shl 16) or ((170 * k / 100) shl 8) or (95 * k / 100)
            return IntArray(cfg.total) { c }
        }

        /** Soft warm glow used when the picture is black for a while (e.g. DRM apps). */
        fun glow(cfg: Config): IntArray {
            val k = cfg.brightness
            val c = ((255 * k / 400) shl 16) or ((150 * k / 400) shl 8) or (70 * k / 400)
            return IntArray(cfg.total) { c }
        }
    }
}
