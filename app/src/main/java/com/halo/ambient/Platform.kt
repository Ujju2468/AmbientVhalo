package com.halo.ambient

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

class HaloApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Live.config = Store.load(this)
    }
}

/** SharedPreferences persistence for [Config]. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("halo", Context.MODE_PRIVATE)

    fun load(c: Context): Config {
        val p = prefs(c); val d = Config()
        fun i(k: String, v: Int) = p.getInt(k, v)
        fun b(k: String, v: Boolean) = p.getBoolean(k, v)
        return Config(
            host = p.getString("host", d.host) ?: d.host, protocol = i("protocol", d.protocol),
            top = i("top", d.top), right = i("right", d.right), bottom = i("bottom", d.bottom), left = i("left", d.left),
            clockwise = b("cw", d.clockwise), offset = i("offset", d.offset),
            brightness = i("bri", d.brightness), saturation = i("sat", d.saturation),
            smoothing = i("smooth", d.smoothing), depth = i("depth", d.depth), fps = i("fps", d.fps),
            blackBars = b("bars", d.blackBars), autoStart = b("auto", d.autoStart), glow = b("glow", d.glow),
            codec = b("codec", d.codec), lounge = b("lounge", d.lounge),
        )
    }

    fun save(c: Context, x: Config) {
        prefs(c).edit()
            .putString("host", x.host).putInt("protocol", x.protocol)
            .putInt("top", x.top).putInt("right", x.right).putInt("bottom", x.bottom).putInt("left", x.left)
            .putBoolean("cw", x.clockwise).putInt("offset", x.offset)
            .putInt("bri", x.brightness).putInt("sat", x.saturation)
            .putInt("smooth", x.smoothing).putInt("depth", x.depth).putInt("fps", x.fps)
            .putBoolean("bars", x.blackBars).putBoolean("auto", x.autoStart).putBoolean("glow", x.glow)
            .putBoolean("codec", x.codec).putBoolean("lounge", x.lounge)
            .apply()
    }
}

/**
 * Invisible activity that asks for screen capture, then hands the token to the service.
 * With `appops PROJECT_MEDIA allow` set once over ADB, the system skips the dialog,
 * which is what makes hands-free start on TV boot possible.
 */
class StartActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) return
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val ask = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()) // whole screen, not one app
        } else mpm.createScreenCaptureIntent()
        startActivityForResult(ask, 1)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK && data != null) {
            startForegroundService(
                Intent(this, AmbientService::class.java)
                    .putExtra(AmbientService.EXTRA_CODE, resultCode)
                    .putExtra(AmbientService.EXTRA_DATA, data)
            )
        } else {
            Live.status = "Capture permission denied"
        }
        finish()
    }
}

/** Starts HALO when the TV boots (including MediaTek/HTC "quick boot" variants). */
class BootReceiver : BroadcastReceiver() {
    private companion object {
        // Exported receiver: ignore anything that isn't a real boot signal.
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }

    override fun onReceive(c: Context, i: Intent) {
        if (i.action !in BOOT_ACTIONS || !Store.load(c).autoStart || Live.running) return
        runCatching {
            c.startActivity(Intent(c, StartActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
