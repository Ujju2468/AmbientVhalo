package com.halo.ambient

/**
 * WLED realtime packets.
 *  - DRGB  (UDP 21324): [2, timeout, R,G,B...]                 up to 490 LEDs
 *  - DNRGB (UDP 21324): [4, timeout, startHi, startLo, RGB...] chunks of 489
 *  - DDP   (UDP 4048):  10-byte header + RGB, chunks of 480, push flag on last
 */
object LedProtocol {
    const val WLED_PORT = 21324
    const val DDP_PORT = 4048
    const val HOLD = 255          // WLED: stay in realtime mode until told otherwise
    const val TIMEOUT = 2         // seconds; WLED falls back to its own state if we vanish
    private const val DRGB_MAX = 490
    private const val DNRGB_MAX = 489
    private const val DDP_MAX = 480

    fun port(protocol: Int) = if (protocol == Config.DDP) DDP_PORT else WLED_PORT

    /** Writes each packet of one frame into [buf] (>= 1500 bytes) and passes its length to [emit]. */
    fun build(colors: IntArray, protocol: Int, timeout: Int, seq: Int, buf: ByteArray, emit: (Int) -> Unit) {
        val n = colors.size
        if (n == 0) return
        if (protocol == Config.DDP) {
            var start = 0
            while (start < n) {
                val cnt = minOf(DDP_MAX, n - start); val off = start * 3; val len = cnt * 3
                buf[0] = (if (start + cnt >= n) 0x41 else 0x40).toByte()  // v1 (+ push on last)
                buf[1] = (seq % 15 + 1).toByte()
                buf[2] = 0x0B                                              // RGB, 8 bit
                buf[3] = 1                                                 // default output
                buf[4] = (off ushr 24).toByte(); buf[5] = (off ushr 16).toByte()
                buf[6] = (off ushr 8).toByte(); buf[7] = off.toByte()
                buf[8] = (len ushr 8).toByte(); buf[9] = len.toByte()
                rgb(colors, start, cnt, buf, 10); emit(10 + len); start += cnt
            }
        } else if (n <= DRGB_MAX) {
            buf[0] = 2; buf[1] = timeout.toByte()
            rgb(colors, 0, n, buf, 2); emit(2 + n * 3)
        } else {
            var start = 0
            while (start < n) {
                val cnt = minOf(DNRGB_MAX, n - start)
                buf[0] = 4; buf[1] = timeout.toByte()
                buf[2] = (start ushr 8).toByte(); buf[3] = start.toByte()
                rgb(colors, start, cnt, buf, 4); emit(4 + cnt * 3); start += cnt
            }
        }
    }

    private fun rgb(c: IntArray, from: Int, cnt: Int, buf: ByteArray, at: Int) {
        var o = at
        for (i in from until from + cnt) {
            val v = c[i]
            buf[o] = (v ushr 16).toByte(); buf[o + 1] = (v ushr 8).toByte(); buf[o + 2] = v.toByte(); o += 3
        }
    }
}
