package com.halo.ambient

/**
 * Immutable settings snapshot. Always replace, never mutate, so the capture and
 * sender threads can detect a change with a cheap reference check.
 */
data class Config(
    val host: String = "192.168.1.50",
    val protocol: Int = UDP,
    val top: Int = 30,
    val right: Int = 17,
    val bottom: Int = 30,
    val left: Int = 17,
    val clockwise: Boolean = true,
    val offset: Int = 0,
    val brightness: Int = 100,
    val saturation: Int = 120,
    val smoothing: Int = 55,
    val depth: Int = 12,
    val fps: Int = 60,
    val blackBars: Boolean = true,
    val autoStart: Boolean = true,
    val glow: Boolean = false,
    val codec: Boolean = false,     // compatibility capture (H.264 round-trip) for TVs that show black video
    val lounge: Boolean = false,    // static warm light instead of following the picture
) {
    val total: Int get() = top + right + bottom + left

    companion object {
        const val UDP = 0
        const val DDP = 1

        /** Ambilight-style presets: name to (saturation, smoothing). */
        val STYLES = listOf("NATURAL" to (100 to 50), "VIVID" to (150 to 40), "GAME" to (120 to 10), "CINEMA" to (115 to 70))
    }
}

/** Lock-free state shared between UI, capture thread and sender thread. */
object Live {
    @Volatile var config = Config()
    @Volatile var running = false
    @Volatile var colors = IntArray(0)
    @Volatile var captureFps = 0f
    @Volatile var sendFps = 0f
    @Volatile var status = "Ready"
    @Volatile var testUntil = 0L

    fun nowMs(): Long = System.nanoTime() / 1_000_000
}
