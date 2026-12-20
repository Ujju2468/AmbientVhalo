package com.halo.ambient

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.SystemClock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.util.Locale

/** One-tap health check of the whole chain: screen → HALO → Wi-Fi → ESP32 → WLED live mode. */
object Diagnostics {
    /** Blocking (≈1.5 s worst case): call from a background thread. */
    fun run(): String {
        val cfg = Live.config
        val sb = StringBuilder()
        fun line(mark: String, tag: String, text: String) { sb.append(mark).append(' ').append(tag.padEnd(7)).append(text).append('\n') }

        // 1. Screen capture
        when {
            !Live.running -> line("✗", "SCREEN", "HALO is not running. Press START first.")
            Live.captureFps >= 1f -> line("✓", "SCREEN", String.format(Locale.US, "%.0f frames/s captured", Live.captureFps))
            else -> line("!", "SCREEN", "running, but no frames. Static picture, or protected (DRM) video.")
        }
        // 2. Outgoing stream
        if (Live.sendFps >= 1f) line("✓", "STREAM", String.format(Locale.US, "%.0f packets/s to %s", Live.sendFps, cfg.host))
        else line("✗", "STREAM", "nothing is being sent")

        // 3. ESP32 / WLED JSON API
        val t0 = SystemClock.elapsedRealtime()
        try {
            val c = URL("http://${cfg.host}/json/info").openConnection() as HttpURLConnection
            c.connectTimeout = 1500; c.readTimeout = 1500
            try {
                if (c.responseCode != 200) {
                    line("!", "ESP32", "reachable, but no WLED API (custom firmware?). UDP may still work.")
                } else {
                    val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                    val ms = SystemClock.elapsedRealtime() - t0
                    line("✓", "ESP32", "${j.optString("name", "WLED")} · v${j.optString("ver")} · replied in $ms ms")
                    val sig = j.optJSONObject("wifi")?.optInt("signal", -1) ?: -1
                    if (sig in 0..59) line("!", "WI-FI", "ESP32 signal $sig% is weak. Expect lag; move the router or ESP32.")
                    else if (sig >= 0) line("✓", "WI-FI", "ESP32 signal $sig%")
                    val n = j.optJSONObject("leds")?.optInt("count", -1) ?: -1
                    if (n == cfg.total) line("✓", "LEDS", "$n on the ESP32 = $n in HALO")
                    else line("!", "LEDS", "ESP32 has $n, HALO is set to ${cfg.total}. Fix in LED LAYOUT.")
                    if (j.optBoolean("live")) line("✓", "SYNC", "ESP32 is receiving live data (${j.optString("lm")} from ${j.optString("lip")})")
                    else line("✗", "SYNC", "ESP32 is not in live mode. Check WLED ▸ Sync ▸ Receive UDP realtime.")
                }
            } finally { c.disconnect() }
        } catch (e: Exception) {
            line("✗", "ESP32", "no reply from ${cfg.host}. Wrong IP, off, or different Wi-Fi.")
        }
        return sb.toString().trimEnd()
    }
}

/** Finds WLED devices on the LAN via mDNS (_wled._tcp). Callbacks arrive on [ui]. */
object Finder {
    @Suppress("DEPRECATION")
    fun scan(ctx: Context, ui: Handler, done: (List<Pair<String, String>>) -> Unit) {
        val nsd = ctx.getSystemService(NsdManager::class.java)
        val found = LinkedHashMap<String, String>()
        val queue = ArrayDeque<NsdServiceInfo>()
        var busy = false
        var finished = false
        fun finish() { if (!finished) { finished = true; done(found.map { it.key to it.value }) } }

        fun next() {
            if (busy) return
            val s = queue.removeFirstOrNull() ?: return
            busy = true
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(si: NsdServiceInfo, code: Int) { ui.post { busy = false; next() } }
                override fun onServiceResolved(si: NsdServiceInfo) {
                    ui.post {
                        (si.host as? Inet4Address)?.hostAddress?.let { found[si.serviceName] = it }
                        busy = false; next()
                    }
                }
            })
        }

        val dl = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) { ui.post { queue.add(s); next() } }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { ui.post { finish() } }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        nsd.discoverServices("_wled._tcp", NsdManager.PROTOCOL_DNS_SD, dl)
        ui.postDelayed({
            runCatching { nsd.stopServiceDiscovery(dl) }
            finish()
        }, 4000)
    }
}
