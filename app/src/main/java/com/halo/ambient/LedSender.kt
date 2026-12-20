package com.halo.ambient

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.locks.LockSupport
import kotlin.math.exp

/**
 * Fixed-rate sender thread. Capture only pushes [target]; this loop eases the LEDs
 * toward it at cfg.fps, so output stays fluid even when the screen is static
 * (a VirtualDisplay emits no frames when nothing changes).
 */
class LedSender {
    @Volatile var target = IntArray(0)
    @Volatile var blackSince = 0L
    @Volatile var paused = false
    @Volatile private var alive = false
    @Volatile private var holdOnStop = false
    private var thread: Thread? = null

    fun start() {
        if (alive) return
        alive = true
        thread = Thread(::loop, "halo-send").apply { isDaemon = true; start() }
    }

    /** [holdBlack] = keep LEDs dark (TV off). Otherwise WLED returns to its own state after 2 s. */
    fun stop(holdBlack: Boolean) {
        holdOnStop = holdBlack
        alive = false
        thread?.let { LockSupport.unpark(it); it.join(800) }
        thread = null
    }

    private fun loop() {
        val sock = DatagramSocket()
        val buf = ByteArray(1500)
        var host = ""
        var addr: InetAddress? = null
        var error: String? = null
        var cur = FloatArray(0)
        var out = IntArray(0)
        var seq = 0; var frames = 0; var dark = false
        var last = System.nanoTime(); var fpsAt = last; var resolvedAt = 0L

        fun send(colors: IntArray, timeout: Int, proto: Int) {
            val a = addr ?: return
            val port = LedProtocol.port(proto)
            try {
                LedProtocol.build(colors, proto, timeout, seq++, buf) { len -> sock.send(DatagramPacket(buf, len, a, port)) }
            } catch (e: Exception) {
                error = "Network error: ${e.message}"
            }
        }

        try {
            while (alive) {
                val cfg = Live.config
                val n = cfg.total
                val now = System.nanoTime()
                val dt = (now - last) / 1e9f; last = now

                // Re-resolve on change, and every 5 s while unresolved (Wi-Fi may come up after boot).
                if (cfg.host != host || (addr == null && now - resolvedAt > 5_000_000_000L)) {
                    host = cfg.host; resolvedAt = now
                    addr = try { InetAddress.getByName(host) } catch (e: Exception) { null }
                    if (addr == null) Live.status = "Can't resolve $host"
                }
                if (cur.size != n * 3) { cur = FloatArray(n * 3); out = IntArray(n) }

                if (paused) {                                   // screen off → LEDs off
                    if (!dark) { repeat(3) { send(IntArray(n), LedProtocol.HOLD, cfg.protocol) }; dark = true }
                    Live.colors = IntArray(0)
                    LockSupport.parkNanos(100_000_000); continue
                }
                dark = false

                val ms = now / 1_000_000
                val tgt = when {
                    ms < Live.testUntil -> ColorEngine.testPattern(cfg)
                    cfg.lounge -> ColorEngine.lounge(cfg)
                    cfg.glow && blackSince > 0 && ms - blackSince > 2500 -> ColorEngine.glow(cfg)
                    else -> target
                }

                // Time-based exponential easing: same feel at any fps.
                val s = cfg.smoothing / 100f
                val tau = s * s * 0.5f
                val a = if (tau < 0.001f) 1f else 1f - exp(-dt / tau)
                for (i in 0 until n) {
                    val c = if (i < tgt.size) tgt[i] else 0
                    val j = i * 3
                    cur[j] += (((c ushr 16) and 255) - cur[j]) * a
                    cur[j + 1] += (((c ushr 8) and 255) - cur[j + 1]) * a
                    cur[j + 2] += ((c and 255) - cur[j + 2]) * a
                    out[i] = ((cur[j] + .5f).toInt() shl 16) or ((cur[j + 1] + .5f).toInt() shl 8) or (cur[j + 2] + .5f).toInt()
                }
                send(out, LedProtocol.TIMEOUT, cfg.protocol)
                Live.colors = out.copyOf()

                frames++
                if (now - fpsAt >= 1_000_000_000L) {
                    Live.sendFps = frames * 1e9f / (now - fpsAt); frames = 0; fpsAt = now
                    if (addr != null) Live.status = error ?: "Streaming → $host"
                    error = null
                }
                val wait = 1_000_000_000L / cfg.fps.coerceIn(10, 120) - (System.nanoTime() - now)
                if (wait > 0) LockSupport.parkNanos(wait)
            }
            if (holdOnStop) repeat(3) { send(IntArray(Live.config.total), LedProtocol.HOLD, Live.config.protocol) }
        } finally {
            sock.close()
            Live.colors = IntArray(0)
            Live.sendFps = 0f
        }
    }
}
