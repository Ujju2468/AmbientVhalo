package com.halo.ambient

import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.view.Surface

/**
 * "Compatibility" capture. Some TV chipsets (TCL, Amlogic, Hisense...) draw video on a hardware
 * overlay that a plain ImageReader can't see, but a video *encoder* can. So the screen is sent
 * through a tiny H.264 encoder → decoder → ImageReader loop. Costs ~1–3 frames of extra latency.
 * Everything runs on [handler] (the grab thread).
 */
class CodecBridge(private val handler: Handler, private val sink: (ByteArray, Int, Int) -> Unit) {
    companion object { const val W = 256; const val H = 144 }  // multiples of 16 for encoders

    private val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private var dec: MediaCodec? = null
    private val reader = ImageReader.newInstance(W, H, ImageFormat.YUV_420_888, 3)
    private val info = MediaCodec.BufferInfo()
    private var rgba = ByteArray(W * H * 4)
    private var input: Surface? = null

    /** Starts the pipeline and returns the surface the VirtualDisplay should draw into. */
    fun start(): Surface {
        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) try { convert(img) } finally { img.close() }
        }, handler)

        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 1_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_PRIORITY, 0)                       // real-time
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000) // keep frames flowing on static screens
        }
        enc.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(c: MediaCodec, index: Int) {}

            override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
                if (dec != null) return                       // format can be re-announced; never build a 2nd decoder
                val d = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                if (Build.VERSION.SDK_INT >= 30 &&
                    d.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
                        .isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
                ) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                d.configure(format, reader.surface, null, 0)
                d.start()
                dec = d
            }

            override fun onOutputBufferAvailable(c: MediaCodec, index: Int, bi: MediaCodec.BufferInfo) {
                val d = dec
                if (d != null && bi.size > 0 && (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    val di = d.dequeueInputBuffer(10_000)
                    val src = c.getOutputBuffer(index)
                    val dst = if (di >= 0) d.getInputBuffer(di) else null
                    if (src != null && dst != null) {
                        src.position(bi.offset); src.limit(bi.offset + bi.size)
                        dst.clear(); dst.put(src)
                        d.queueInputBuffer(di, 0, bi.size, bi.presentationTimeUs, 0)
                        drain(d)
                    }
                }
                c.releaseOutputBuffer(index, false)
            }

            override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
                Live.status = "Codec error: ${e.diagnosticInfo.take(40)}"
            }
        }, handler)

        enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val s = enc.createInputSurface()
        input = s
        enc.start()
        return s
    }

    private fun drain(d: MediaCodec) {
        while (true) {
            val o = d.dequeueOutputBuffer(info, 0)
            if (o >= 0) d.releaseOutputBuffer(o, true)       // true = render into the ImageReader
            else if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
        }
    }

    /** YUV_420_888 (BT.601, limited range) → RGBA for the colour engine. */
    private fun convert(img: Image) {
        val w = img.width; val h = img.height
        if (rgba.size < w * h * 4) rgba = ByteArray(w * h * 4)
        val py = img.planes[0]; val pu = img.planes[1]; val pv = img.planes[2]
        val yb = py.buffer; val ub = pu.buffer; val vb = pv.buffer
        var o = 0
        for (j in 0 until h) {
            for (i in 0 until w) {
                val c = ColorEngine.yuv(
                    yb.get(j * py.rowStride + i).toInt() and 255,
                    ub.get((j shr 1) * pu.rowStride + (i shr 1) * pu.pixelStride).toInt() and 255,
                    vb.get((j shr 1) * pv.rowStride + (i shr 1) * pv.pixelStride).toInt() and 255,
                )
                rgba[o] = (c shr 16).toByte(); rgba[o + 1] = (c shr 8).toByte(); rgba[o + 2] = c.toByte(); rgba[o + 3] = -1
                o += 4
            }
        }
        sink(rgba, w, h)
    }

    fun stop() {
        runCatching { enc.stop() }; runCatching { enc.release() }
        dec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        input?.release()
        reader.close()
    }
}
