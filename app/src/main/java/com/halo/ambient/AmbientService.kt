package com.halo.ambient

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock

/**
 * Captures the screen into a 160x90 surface (the GPU does the downscale for free),
 * turns it into LED colours on a background thread and hands them to [LedSender].
 * Never touches full-resolution pixels → no video judder, no audio stutter.
 */
class AmbientService : Service() {
    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val ACTION_STOP = "com.halo.ambient.STOP"
        private const val W = 160
        private const val H = 90

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, AmbientService::class.java).setAction(ACTION_STOP))
        }
    }

    private val grabThread = HandlerThread("halo-grab").apply { start() }
    private val grab = Handler(grabThread.looper)
    private val engine = ColorEngine()
    private val sender = LedSender()
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var bridge: CodecBridge? = null
    private var buf = ByteArray(0)
    private var frames = 0
    private var fpsAt = 0L
    @Volatile private var stopping = false

    private val screenRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            sender.paused = i.action == Intent.ACTION_SCREEN_OFF
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            grab.post { shutdown(holdBlack = false, reason = "Stopped") }
            return START_NOT_STICKY
        }
        goForeground()                       // Android 14: must precede getMediaProjection()
        if (projection != null || stopping) return START_NOT_STICKY

        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data: Intent? = intent?.let {
            if (Build.VERSION.SDK_INT >= 33) it.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") it.getParcelableExtra(EXTRA_DATA)
        }
        val mp = if (code == Activity.RESULT_OK && data != null) runCatching {
            getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
        }.getOrNull() else null

        if (mp == null) {
            grab.post { shutdown(holdBlack = false, reason = "Screen capture not granted") }
            return START_NOT_STICKY
        }
        projection = mp
        grab.post { begin(mp) }
        return START_NOT_STICKY
    }

    private fun begin(mp: MediaProjection) {
        // Android 14 throws if no callback is registered before createVirtualDisplay().
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = shutdown(holdBlack = false, reason = "Capture ended by system")
        }, grab)

        val dw: Int; val dh: Int; val surface: android.view.Surface
        try {
            if (Live.config.codec) {
                val b = CodecBridge(grab) { px, w, h -> process(px, w, h, w * 4, 4) }
                bridge = b; surface = b.start(); dw = CodecBridge.W; dh = CodecBridge.H
            } else {
                val r = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)
                r.setOnImageAvailableListener({ onFrame(it) }, grab)
                reader = r; surface = r.surface; dw = W; dh = H
            }
            display = mp.createVirtualDisplay(
                "halo", dw, dh, 160, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, grab
            )
        } catch (e: Exception) {
            shutdown(holdBlack = false, reason = "Capture failed: ${e.message}"); return
        }

        val f = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenRx, f, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenRx, f)

        fpsAt = SystemClock.uptimeMillis()
        sender.start()
        Live.running = true
        Live.status = "Running"
    }

    private fun onFrame(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
            val plane = img.planes[0]
            val b = plane.buffer
            val len = b.remaining()
            if (buf.size < len) buf = ByteArray(len)
            b.get(buf, 0, len)
            process(buf, img.width, img.height, plane.rowStride, plane.pixelStride)
        } finally {
            img.close()
        }
    }

    private fun process(px: ByteArray, w: Int, h: Int, stride: Int, ps: Int) {
        val colors = engine.process(px, w, h, stride, ps, Live.config)
        sender.target = colors.copyOf()
        sender.blackSince = when {
            !engine.frameBlack -> 0L
            sender.blackSince == 0L -> Live.nowMs()
            else -> sender.blackSince
        }
        frames++
        val now = SystemClock.uptimeMillis()
        if (now - fpsAt >= 1000) {
            Live.captureFps = frames * 1000f / (now - fpsAt); frames = 0; fpsAt = now
        }
    }

    /** Always runs on the grab thread, so it can never race a frame in flight. */
    private fun shutdown(holdBlack: Boolean, reason: String) {
        if (stopping) return
        stopping = true
        Live.running = false
        Live.captureFps = 0f
        sender.stop(holdBlack)
        runCatching { unregisterReceiver(screenRx) }
        display?.release(); display = null
        reader?.close(); reader = null
        bridge?.stop(); bridge = null
        projection?.stop(); projection = null
        Live.status = reason
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        grabThread.quitSafely()
    }

    override fun onDestroy() {
        if (!stopping) grab.post { shutdown(holdBlack = false, reason = "Stopped") }
        super.onDestroy()
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("halo", "Ambient light", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "halo")
            .setContentTitle("HALO ambient light")
            .setContentText("Streaming screen colours to your LEDs")
            .setSmallIcon(applicationInfo.icon)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }
}
