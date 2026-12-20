import com.halo.ambient.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketTimeoutException

var failed = 0
fun check(name: String, ok: Boolean, info: String = "") {
    println((if (ok) "  PASS  " else "  FAIL  ") + name + if (info.isEmpty()) "" else "  ($info)")
    if (!ok) failed++
}
fun hex(c: Int) = "%06X".format(c)

/** 160x90 frame: 11px letterbox, left half red, right half blue, top band green. */
fun frame(w: Int = 160, h: Int = 90, bar: Int = 11): ByteArray {
    val px = ByteArray(w * h * 4)
    for (y in bar until h - bar) for (x in 0 until w) {
        val i = (y * w + x) * 4
        val c = when { y < bar + 10 -> 0x00FF00; x < w / 2 -> 0xFF0000; else -> 0x0000FF }
        px[i] = (c ushr 16).toByte(); px[i + 1] = (c ushr 8).toByte(); px[i + 2] = c.toByte(); px[i + 3] = -1
    }
    return px
}

fun main() {
    println("ColorEngine")
    val cfg = Config(top = 20, right = 10, bottom = 20, left = 10, saturation = 100, brightness = 100, depth = 10)
    val e = ColorEngine()
    val px = frame()
    var out = IntArray(0)
    val t0 = System.nanoTime()
    repeat(200) { out = e.process(px, 160, 90, 640, 4, cfg) }
    val us = (System.nanoTime() - t0) / 200 / 1000
    check("frame cost", us < 2000, "$us µs per frame")
    check("left side red (letterbox cropped)", out.slice(0 until 8).all { it == 0xFF0000 }, out.slice(0 until 10).map(::hex).toString())
    check("top side green", out.slice(10 until 30).all { it == 0x00FF00 })
    check("right side blue", out.slice(32 until 40).all { it == 0x0000FF })
    check("bottom right→left: blue then red", out[40] == 0x0000FF && out[59] == 0xFF0000)

    val e2 = ColorEngine()
    val noBars = cfg.copy(blackBars = false)
    val o2 = e2.process(px, 160, 90, 640, 4, noBars)
    check("without bar detection top samples the black bar", o2[20] == 0, hex(o2[20]))

    val ccw = cfg.copy(clockwise = false, offset = 0)
    val o3 = ColorEngine().also { repeat(40) { _ -> it.process(px, 160, 90, 640, 4, ccw) } }.process(px, 160, 90, 640, 4, ccw)
    check("counter-clockwise: LED1 is bottom (blue/red), not left", o3[1] == 0xFF0000 || o3[1] == 0x0000FF)
    check("offset wraps", ColorEngine.canonical(0, cfg.copy(offset = -1)) == cfg.total - 1)

    val blackPx = ByteArray(160 * 90 * 4)
    e.process(blackPx, 160, 90, 640, 4, cfg)
    check("black frame detected (DRM case)", e.frameBlack)
    val gr = ColorEngine.grade(200, 100, 100, 150, 100)
    check("grade: saturation boost widens R-G gap", (gr ushr 16) - ((gr ushr 8) and 255) > 100, hex(gr))
    check("grade: near-black snaps off", ColorEngine.grade(2, 2, 2, 100, 100) == 0)

    check("yuv: red / white / black", ColorEngine.yuv(81, 90, 240) == 0xFF0000 && ColorEngine.yuv(235, 128, 128) == 0xFFFFFF && ColorEngine.yuv(16, 128, 128) == 0)

    println("LedProtocol")
    val buf = ByteArray(1500)
    val lens = ArrayList<Int>()
    LedProtocol.build(IntArray(94) { 0x112233 }, Config.UDP, 2, 0, buf) { lens += it }
    check("DRGB 94 LEDs = 1 packet of 284 B", lens == listOf(284) && buf[0] == 2.toByte() && buf[1] == 2.toByte() && buf[2] == 0x11.toByte())
    lens.clear(); val starts = ArrayList<Int>()
    LedProtocol.build(IntArray(600), Config.UDP, 2, 0, buf) { lens += it; starts += ((buf[2].toInt() and 255) shl 8) or (buf[3].toInt() and 255) }
    check("DNRGB 600 LEDs chunked", lens == listOf(4 + 489 * 3, 4 + 111 * 3) && starts == listOf(0, 489), "$lens $starts")
    lens.clear(); val flags = ArrayList<Int>()
    LedProtocol.build(IntArray(600), Config.DDP, 0, 3, buf) { lens += it; flags += buf[0].toInt() and 255 }
    check("DDP 600 LEDs: push flag only on last", flags == listOf(0x40, 0x41) && lens == listOf(1450, 370), "$flags $lens")

    println("LedSender → fake WLED on 127.0.0.1:21324")
    val wled = DatagramSocket(21324).apply { soTimeout = 1000 }
    Live.config = cfg.copy(host = "127.0.0.1", fps = 60, smoothing = 55)
    val sender = LedSender()
    sender.target = IntArray(cfg.total) { 0xFFFFFF }
    sender.start()
    val rx = ByteArray(1500); val p = DatagramPacket(rx, rx.size)
    var count = 0; var lastR = 0
    val tEnd = System.currentTimeMillis() + 1000
    while (System.currentTimeMillis() < tEnd) { wled.receive(p); count++; lastR = rx[2].toInt() and 255 }
    check("~60 packets/s received", count in 54..66, "$count")
    check("smoothing converged to white within 1 s", lastR >= 250, "R=$lastR")
    sender.stop(holdBlack = true)
    var lastPkt = ByteArray(0)
    try { while (true) { wled.receive(p); lastPkt = rx.copyOf(p.length) } } catch (_: SocketTimeoutException) {}
    check("stop(hold) sends black + timeout 255", lastPkt.size == 2 + cfg.total * 3 && lastPkt[1] == 255.toByte() && lastPkt.drop(2).all { it == 0.toByte() })
    wled.close()

    println("Latency + jitter (target change → packet on the wire)")
    val w2 = DatagramSocket(21324).apply { soTimeout = 1000 }
    Live.config = cfg.copy(host = "127.0.0.1", fps = 60, smoothing = 0)
    val s2 = LedSender(); s2.target = IntArray(cfg.total); s2.start()
    Thread.sleep(300)
    val gaps = ArrayList<Long>(); var prev = System.nanoTime()
    val tEnd2 = System.currentTimeMillis() + 2000
    while (System.currentTimeMillis() < tEnd2) { w2.receive(p); val n = System.nanoTime(); gaps += (n - prev) / 1_000_000; prev = n }
    check("jitter: max gap between packets < 50 ms over 2 s", gaps.drop(1).maxOrNull()!! < 50, "max ${gaps.drop(1).maxOrNull()} ms, avg ${gaps.drop(1).average().toInt()} ms")
    val lat = ArrayList<Long>()
    repeat(20) {
        s2.target = IntArray(cfg.total); Thread.sleep(80)
        while (true) { try { w2.soTimeout = 5; w2.receive(p) } catch (_: SocketTimeoutException) { break } }
        w2.soTimeout = 1000
        val t = System.nanoTime(); s2.target = IntArray(cfg.total) { 0xFF0000 }
        do { w2.receive(p) } while ((rx[2].toInt() and 255) < 250)
        lat += (System.nanoTime() - t) / 1_000_000
    }
    check("latency: frame → UDP out < 25 ms (smoothing off)", lat.sorted()[lat.size / 2] < 25, "median ${lat.sorted()[lat.size / 2]} ms, worst ${lat.max()} ms")
    s2.stop(false)

    Live.config = cfg.copy(host = "127.0.0.1", lounge = true, brightness = 100, smoothing = 0)
    val s3 = LedSender(); s3.start(); Thread.sleep(150)
    w2.receive(p); w2.receive(p)
    check("lounge mode sends warm white", (rx[2].toInt() and 255) == 255 && (rx[3].toInt() and 255) in 165..175, "${rx[2].toInt() and 255},${rx[3].toInt() and 255},${rx[4].toInt() and 255}")
    s3.stop(false); w2.close()

    println(if (failed == 0) "\nALL TESTS PASSED" else "\n$failed TEST(S) FAILED")
    if (failed > 0) kotlin.system.exitProcess(1)
}
