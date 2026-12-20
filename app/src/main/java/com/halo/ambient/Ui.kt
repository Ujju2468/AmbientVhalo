package com.halo.ambient

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView

/** Design tokens — see docs/DESIGN_SYSTEM.md. Pure monochrome; colour belongs to the LEDs. */
object Tok {
    const val BG = 0xFF000000.toInt()
    const val INK = 0xFFFFFFFF.toInt()
    const val SURFACE = 0xFF0D0D0D.toInt()
    const val LINE = 0xFF262626.toInt()
    const val MUTED = 0xFF8A8A8A.toInt()
    const val FAINT = 0xFF3A3A3A.toInt()
    const val MOTION = 160L
    lateinit var display: Typeface
    lateinit var body: Typeface
    lateinit var mono: Typeface

    fun init(c: Context) {
        fun face(file: String, weight: Int, fallback: Typeface): Typeface = runCatching {
            Typeface.Builder(c.assets, "fonts/$file").setFontVariationSettings("'wght' $weight").build()
        }.getOrNull() ?: fallback
        display = face("SpaceGrotesk.ttf", 700, Typeface.DEFAULT_BOLD)
        body = face("SpaceGrotesk.ttf", 500, Typeface.DEFAULT)
        mono = face("JetBrainsMono.ttf", 500, Typeface.MONOSPACE)
    }
}

fun Context.dp(v: Number): Int = (v.toFloat() * resources.displayMetrics.density + .5f).toInt()

fun Context.label(s: String, sp: Float, face: Typeface, color: Int = Tok.INK, track: Float = 0f) =
    TextView(this).apply {
        text = s; textSize = sp; typeface = face; setTextColor(color); letterSpacing = track; includeFontPadding = false
    }

/** HALO's one motion signature: focused surfaces invert to white, text to black, with a slight lift. */
class Invert(private val v: View, private val bg: GradientDrawable, private val texts: List<Pair<TextView, Int>>, private val idleBg: Int) {
    private var t = 0f
    private var anim: ValueAnimator? = null
    private val ev = ArgbEvaluator()

    init {
        v.setOnFocusChangeListener { _, focused -> go(if (focused) 1f else 0f) }
        paint()
    }

    private fun go(end: Float) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(t, end).apply {
            duration = Tok.MOTION; interpolator = DecelerateInterpolator()
            addUpdateListener { t = it.animatedValue as Float; paint() }
            start()
        }
        val s = if (end > 0f) 1.03f else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(Tok.MOTION).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun paint() {
        bg.setColor(ev.evaluate(t, idleBg, Tok.INK) as Int)
        for ((tv, idle) in texts) tv.setTextColor(ev.evaluate(t, idle, Tok.BG) as Int)
    }
}

/** Primary/secondary action. */
fun Context.pill(text: String, onClick: () -> Unit): TextView = label(text, 15f, Tok.display, Tok.INK, .22f).apply {
    gravity = Gravity.CENTER; isFocusable = true; isClickable = true
    val bg = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setStroke(dp(1), Tok.INK) }
    background = bg
    Invert(this, bg, listOf(this to Tok.INK), Tok.BG)
    setOnClickListener { onClick() }
}

/**
 * Settings row. ◀ ▶ calls [step] with -1/+1 (×5 while held); OK calls [click], else step(+1).
 * Rows without [step] let ◀ move focus back to the left panel.
 */
class Row(ctx: Context, title: String, private val value: () -> String,
          private val step: ((Int) -> Unit)? = null, private val click: (() -> Unit)? = null) : LinearLayout(ctx) {
    private val name = ctx.label(title, 17f, Tok.body)
    private val v = ctx.label("", 15f, Tok.mono, Tok.MUTED)

    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        isFocusable = true; isClickable = true
        setPadding(ctx.dp(22), 0, ctx.dp(22), 0)
        val bg = GradientDrawable().apply { cornerRadius = ctx.dp(14).toFloat() }
        background = bg
        addView(name, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(v)
        Invert(this, bg, listOf(name to Tok.INK, v to Tok.MUTED), Tok.SURFACE)
        setOnClickListener { val c = click; if (c != null) c() else step?.invoke(1); refresh() }
        setOnKeyListener { _, code, e ->
            val s = step
            if (s == null || e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val m = if (e.repeatCount > 8) 5 else 1
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { s(-m); refresh(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { s(m); refresh(); true }
                else -> false
            }
        }
        refresh()
    }

    fun refresh() {
        v.text = if (step != null) "‹  ${value()}  ›" else value()
    }
}

/** Live mini-TV: LED dots around a screen, drawn in the exact colours being sent. ~30 fps while visible. */
class PreviewView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pt = FloatArray(2)
    private val tick = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 33) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cfg = Live.config
        val n = cfg.total
        val pad = context.dp(22).toFloat()
        val w = width - 2 * pad; val h = height - 2 * pad
        val r = context.dp(6).toFloat()
        p.style = Paint.Style.FILL; p.color = 0xFF0A0A0A.toInt()
        c.drawRoundRect(pad, pad, pad + w, pad + h, r, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = context.dp(1).toFloat(); p.color = Tok.LINE
        c.drawRoundRect(pad, pad, pad + w, pad + h, r, r, p)
        p.style = Paint.Style.FILL

        val cols = Live.colors
        val live = cols.size == n && n > 0
        val o = context.dp(9).toFloat()
        val glow = context.dp(10).toFloat(); val dot = context.dp(2.5f).toFloat()
        for (k in 0 until n) {
            ColorEngine.ledPoint(ColorEngine.canonical(k, cfg), cfg, pt)
            val x = pad + pt[0] * w + (if (pt[0] == 0f) -o else if (pt[0] == 1f) o else 0f)
            val y = pad + pt[1] * h + (if (pt[1] == 0f) -o else if (pt[1] == 1f) o else 0f)
            p.color = if (live) cols[k] or 0xFF000000.toInt() else Tok.FAINT
            if (live) { p.alpha = 60; c.drawCircle(x, y, glow, p); p.alpha = 255 }
            c.drawCircle(x, y, dot, p)
        }
    }
}
