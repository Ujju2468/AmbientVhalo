package com.halo.ambient

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val rows = ArrayList<Row>()
    private lateinit var left: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var power: TextView
    private lateinit var stats: TextView
    private lateinit var status: TextView
    private lateinit var dot: View
    private var pulse: ObjectAnimator? = null
    private var testSender: LedSender? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Tok.init(this)
        window.decorView.setBackgroundColor(Tok.BG)
        setContentView(build())
        power.requestFocus()
        if (state == null) intro()
    }

    override fun onResume() { super.onResume(); ui.post(tick) }
    override fun onPause() { ui.removeCallbacks(tick); super.onPause() }
    override fun onDestroy() { testSender?.stop(false); super.onDestroy() }

    /** BACK inside the settings list returns to the power button instead of exiting. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK && currentFocus is Row) {
            if (e.action == KeyEvent.ACTION_UP) power.requestFocus()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    private val tick = object : Runnable {
        override fun run() {
            val c = Live.config
            val on = Live.running
            power.text = if (on) "STOP" else "START"
            stats.text = String.format(Locale.US, "LED %02.0f FPS   ·   SCREEN %02.0f FPS   ·   %d LEDS   ·   %s",
                Live.sendFps, Live.captureFps, c.total, if (c.protocol == Config.DDP) "DDP" else "UDP")
            status.text = Live.status.uppercase(Locale.US)
            if (on && pulse == null) {
                pulse = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, .15f).apply {
                    duration = 1100; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
                }
            } else if (!on && pulse != null) {
                pulse?.cancel(); pulse = null; dot.alpha = .15f
            }
            ui.postDelayed(this, 400)
        }
    }

    // ---------- actions ----------

    private fun edit(f: (Config) -> Config) {
        Live.config = f(Live.config)
        Store.save(this, Live.config)
        rows.forEach { it.refresh() }
    }

    private fun toggle() {
        if (Live.running) AmbientService.stop(this)
        else { Live.status = "Starting…"; startActivity(Intent(this, StartActivity::class.java)) }
    }

    private fun test() {
        Live.testUntil = Live.nowMs() + 8000
        if (!Live.running && testSender == null) {
            val s = LedSender().also { it.start() }
            testSender = s
            ui.postDelayed({ s.stop(false); testSender = null }, 8300)
        }
    }

    private fun askHost() {
        val et = EditText(this).apply {
            setText(Live.config.host); setSingleLine(); typeface = Tok.mono
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSelection(text.length)
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("WLED device IP").setView(et)
            .setPositiveButton("Save") { _, _ -> et.text.toString().trim().takeIf { it.isNotEmpty() }?.let { h -> edit { it.copy(host = h) } } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun diagnose() {
        Live.status = "Running diagnostics…"
        Thread {
            val report = Diagnostics.run()
            ui.post {
                val tv = label(report, 13f, Tok.mono, Tok.INK).apply { setPadding(dp(24), dp(12), dp(24), dp(4)); setLineSpacing(dp(4).toFloat(), 1f) }
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Connection check").setView(tv).setPositiveButton("Close", null).show()
            }
        }.start()
    }

    private fun find() {
        Toast.makeText(this, "Scanning for WLED…", Toast.LENGTH_SHORT).show()
        Finder.scan(this, ui) { list ->
            if (list.isEmpty()) {
                Toast.makeText(this, "No WLED found. Enter the IP manually.", Toast.LENGTH_LONG).show()
            } else {
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("WLED devices")
                    .setItems(list.map { "${it.first}   ${it.second}" }.toTypedArray()) { _, i -> edit { it.copy(host = list[i].second) } }
                    .show()
            }
        }
    }

    private fun help() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("One-time setup (from a PC)")
            .setMessage(
                "adb connect <TV-IP>:5555\n\n" +
                "adb shell appops set $packageName PROJECT_MEDIA allow\n" +
                "→ no capture prompt, enables start on boot\n\n" +
                "adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow\n" +
                "→ lets HALO launch itself after boot\n\n" +
                "adb shell dumpsys deviceidle whitelist +$packageName\n" +
                "→ stops the TV killing HALO in the background\n\n" +
                "adb shell device_config put privacy media_projection_indicators_enabled false\n" +
                "→ optional: hides the \"recording\" chip on Android 14 TVs\n\n" +
                "Black video? Set Capture mode to COMPATIBILITY.\n" +
                "DRM apps (JioHotstar, Netflix, Prime) stay black for every capture app; use DRM fallback glow there."
            )
            .setPositiveButton("Got it", null)
            .show()
    }

    // ---------- layout ----------

    private fun build(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(56), dp(40), dp(48), dp(28))
            setBackgroundColor(Tok.BG)
        }

        left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        brand.addView(label("HALO", 46f, Tok.display, track = .28f))
        dot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Tok.INK) }
            alpha = .15f
        }
        brand.addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { leftMargin = dp(16) })
        left.addView(brand)
        left.addView(label("AMBIENT LIGHT ENGINE", 11f, Tok.mono, Tok.MUTED, .3f), lp(top = 8))
        left.addView(PreviewView(this), LinearLayout.LayoutParams(-1, dp(230)).apply { topMargin = dp(24) })
        stats = label("", 11f, Tok.mono, Tok.MUTED, .06f)
        left.addView(stats, lp(top = 10))
        power = pill("START") { toggle() }
        left.addView(power, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(28) })
        left.addView(pill("TEST PATTERN") { test() }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(12) })
        status = label("", 11f, Tok.mono, Tok.MUTED, .2f)
        left.addView(status, lp(top = 18))
        left.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        left.addView(label("◀ ▶ ADJUST   ·   OK SELECT   ·   BACK HOME", 10f, Tok.mono, Tok.FAINT, .15f))
        root.addView(left, LinearLayout.LayoutParams(0, -1, .4f))

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(32)) }
        fun section(t: String) = list.addView(label(t, 11f, Tok.mono, Tok.MUTED, .3f), lp(top = 22, bottom = 10, start = 8))
        fun add(r: Row) { rows += r; list.addView(r, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(8) }) }
        fun num(t: String, unit: String, lo: Int, hi: Int, inc: Int, get: (Config) -> Int, set: (Config, Int) -> Config) =
            add(Row(this, t, { "${get(Live.config)}$unit" }, step = { d -> edit { set(it, (get(it) + d * inc).coerceIn(lo, hi)) } }))
        fun flag(t: String, get: (Config) -> Boolean, set: (Config, Boolean) -> Config) =
            add(Row(this, t, { if (get(Live.config)) "ON" else "OFF" }, step = { edit { set(it, !get(it)) } }))

        section("CONNECTION")
        add(Row(this, "Device IP", { Live.config.host }, click = { askHost() }))
        add(Row(this, "Find WLED on network", { "SCAN" }, click = { find() }))
        add(Row(this, "Connection check", { "RUN" }, click = { diagnose() }))
        add(Row(this, "Protocol", { if (Live.config.protocol == Config.DDP) "DDP" else "WLED UDP" },
            step = { edit { it.copy(protocol = 1 - it.protocol) } }))

        section("LED LAYOUT")
        num("Top", "", 0, 300, 1, { it.top }) { c, v -> c.copy(top = v) }
        num("Right", "", 0, 300, 1, { it.right }) { c, v -> c.copy(right = v) }
        num("Bottom", "", 0, 300, 1, { it.bottom }) { c, v -> c.copy(bottom = v) }
        num("Left", "", 0, 300, 1, { it.left }) { c, v -> c.copy(left = v) }
        add(Row(this, "Direction", { if (Live.config.clockwise) "CLOCKWISE" else "COUNTER" },
            step = { edit { it.copy(clockwise = !it.clockwise) } }))
        add(Row(this, "Start offset", { "${Live.config.offset}" },
            step = { d -> edit { it.copy(offset = Math.floorMod(it.offset + d, maxOf(1, it.total))) } }))

        section("PICTURE")
        add(Row(this, "Style", { Config.STYLES.firstOrNull { it.second == (Live.config.saturation to Live.config.smoothing) }?.first ?: "CUSTOM" },
            step = { d ->
                val cur = Config.STYLES.indexOfFirst { it.second == (Live.config.saturation to Live.config.smoothing) }
                val nxt = Config.STYLES[Math.floorMod(cur + (if (d < 0) -1 else 1), Config.STYLES.size)].second
                edit { it.copy(saturation = nxt.first, smoothing = nxt.second) }
            }))
        flag("Lounge light (static warm)", { it.lounge }) { c, v -> c.copy(lounge = v) }
        num("Brightness", "%", 5, 100, 5, { it.brightness }) { c, v -> c.copy(brightness = v) }
        num("Saturation", "%", 50, 200, 5, { it.saturation }) { c, v -> c.copy(saturation = v) }
        num("Smoothing", "%", 0, 95, 5, { it.smoothing }) { c, v -> c.copy(smoothing = v) }
        num("Edge depth", "%", 4, 30, 1, { it.depth }) { c, v -> c.copy(depth = v) }
        num("Frame rate", " fps", 20, 60, 5, { it.fps }) { c, v -> c.copy(fps = v) }
        flag("Black bar detection", { it.blackBars }) { c, v -> c.copy(blackBars = v) }

        section("SYSTEM")
        flag("Start on TV boot", { it.autoStart }) { c, v -> c.copy(autoStart = v) }
        flag("DRM fallback glow", { it.glow }) { c, v -> c.copy(glow = v) }
        add(Row(this, "Capture mode", { if (Live.config.codec) "COMPATIBILITY" else "STANDARD" },
            step = { edit { it.copy(codec = !it.codec) }; if (Live.running) Live.status = "Restart HALO to apply capture mode" }))
        add(Row(this, "Setup guide", { "OPEN" }, click = { help() }))

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(0, -1, .6f).apply { leftMargin = dp(44) })
        return root
    }

    private fun lp(top: Int = 0, bottom: Int = 0, start: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom); marginStart = dp(start)
        }

    /** Staggered fade-up of every element on first open. */
    private fun intro() {
        val views = (0 until left.childCount).map { left.getChildAt(it) } + (0 until list.childCount).map { list.getChildAt(it) }
        views.forEachIndexed { i, v ->
            v.alpha = 0f; v.translationY = dp(14).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(60L + i * 22L).setDuration(380)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }
}
