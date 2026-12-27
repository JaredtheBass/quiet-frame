package com.quietframe.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.View
import android.view.animation.DecelerateInterpolator
import java.util.Date
import kotlin.math.max
import kotlin.math.min

/** Draws one artwork inside a gallery-style mat, cross-fading between pieces. */
class ArtView(context: Context) : View(context) {
    private var current: Bitmap? = null
    private var previous: Bitmap? = null
    private var currentCaption = ""
    private var previousCaption = ""
    private var fade = 1f
    private var animator: ValueAnimator? = null
    private var message: String? = null

    var showCaption = true
        set(v) { field = v; invalidate() }
    var showClock = false
        set(v) { field = v; updateClockTicks(); invalidate() }

    /** Software dimming: 0 = none, 0.7 = strong. Darkens the picture, not the backlight. */
    var dim = 0f
        set(v) { field = v.coerceIn(0f, 0.9f); invalidate() }

    /** Status lines by topic (e.g. "dim", "source"), each expiring on its own. */
    private val statusLines = LinkedHashMap<String, String>()
    private val statusClears = HashMap<String, Runnable>()
    private val statusPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        color = 0xE6FFFFFF.toInt()
        setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
    }

    /** Small note in the bottom-left corner that disappears after a few seconds. */
    fun showStatus(text: String, durationMs: Long = 8000, key: String = "main") {
        statusLines[key] = text
        statusClears[key]?.let { removeCallbacks(it) }
        val clear = Runnable { statusLines.remove(key); statusClears.remove(key); invalidate() }
        statusClears[key] = clear
        postDelayed(clear, durationMs)
        invalidate()
    }

    private var matteColor = Color.BLACK
    private var matteFrac = 0f
    private var bevelColor = 0
    private var inkColor = 0xCCFFFFFF.toInt()

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val captionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.RIGHT
        letterSpacing = 0.03f
    }
    private val clockPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val messagePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    }
    private val rect = RectF()

    private val clockTick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 20_000)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        captionPaint.typeface = Fonts.light(context)
        clockPaint.typeface = Fonts.extraLight(context)
        messagePaint.typeface = Fonts.light(context)
        statusPaint.typeface = Fonts.regular(context)
    }

    fun applyPrefs(p: Prefs, forDream: Boolean = false) {
        setMatte(p.matte)
        showCaption = p.caption
        showClock = forDream && p.dreamClock
    }

    /** Woven texture for the linen mat; null for flat mats. */
    private var matteShader: BitmapShader? = null
    private val mattePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun setMatte(style: String) {
        matteShader = null
        when (style) {
            "white" -> { matteColor = 0xFFF1EEE7.toInt(); matteFrac = 0.12f; bevelColor = 0xFFFFFFFF.toInt(); inkColor = 0x8C000000.toInt() }
            "linen" -> {
                // Oatmeal linen: visibly warmer and darker than gallery white, with a fine weave.
                matteColor = 0xFFCDBC9E.toInt(); matteFrac = 0.13f; bevelColor = 0xFFEDE4D3.toInt(); inkColor = 0x993A2C1A.toInt()
                matteShader = linenTexture(matteColor)
            }
            "charcoal" -> { matteColor = 0xFF1C1C1E.toInt(); matteFrac = 0.11f; bevelColor = 0xFF34343A.toInt(); inkColor = 0x99FFFFFF.toInt() }
            "black" -> { matteColor = 0xFF000000.toInt(); matteFrac = 0.09f; bevelColor = 0; inkColor = 0x99FFFFFF.toInt() }
            else -> { matteColor = 0xFF000000.toInt(); matteFrac = 0f; bevelColor = 0; inkColor = 0xB3FFFFFF.toInt() }
        }
        invalidate()
    }

    fun showMessage(text: String) {
        message = text
        invalidate()
    }

    fun show(bitmap: Bitmap, caption: String) {
        message = null
        animator?.cancel()
        previous = current
        previousCaption = currentCaption
        current = bitmap
        currentCaption = caption
        fade = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2500
            interpolator = DecelerateInterpolator()
            addUpdateListener { fade = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    previous = null
                    previousCaption = ""
                }
            })
            start()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateClockTicks()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(clockTick)
        statusClears.values.forEach { removeCallbacks(it) }
        statusClears.clear()
        statusLines.clear()
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun updateClockTicks() {
        removeCallbacks(clockTick)
        if (showClock && isAttachedToWindow) post(clockTick)
    }

    override fun onDraw(canvas: Canvas) {
        val shader = matteShader
        if (shader != null) {
            mattePaint.shader = shader
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), mattePaint)
        } else {
            canvas.drawColor(matteColor)
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val margin = h * matteFrac

        message?.let {
            messagePaint.color = inkColor
            messagePaint.textSize = h * 0.032f
            canvas.drawText(it, w / 2f, h / 2f, messagePaint)
            return
        }

        previous?.let { drawArt(canvas, it, 1f - fade, margin) }
        current?.let { drawArt(canvas, it, fade, margin) }

        if (showCaption) {
            captionPaint.textSize = h * 0.019f
            val x = w - max(margin, h * 0.05f)
            val y = if (margin > 0f) h - margin * 0.42f else h - h * 0.045f
            if (margin <= 0f) captionPaint.setShadowLayer(6f, 0f, 2f, 0xAA000000.toInt()) else captionPaint.clearShadowLayer()
            val maxWidth = w * 0.6f
            drawCaption(canvas, previousCaption, 1f - fade, x, y, maxWidth)
            drawCaption(canvas, currentCaption, fade, x, y, maxWidth)
        }

        if (showClock) {
            clockPaint.textSize = h * 0.05f
            clockPaint.color = inkColor
            if (margin <= 0f) clockPaint.setShadowLayer(8f, 0f, 2f, 0xAA000000.toInt()) else clockPaint.clearShadowLayer()
            val time = DateFormat.getTimeFormat(context).format(Date())
            val x = max(margin, h * 0.05f)
            val y = if (margin > 0f) margin * 0.72f else h * 0.1f
            canvas.drawText(time, x, y, clockPaint)
        }

        if (dim > 0f) canvas.drawColor(Color.argb((dim * 255).toInt(), 0, 0, 0))

        if (statusLines.isNotEmpty()) {
            statusPaint.textSize = h * 0.02f
            var y = h - h * 0.04f
            for (line in statusLines.values.toList().asReversed()) {
                val shown = TextUtils.ellipsize(line, statusPaint, w * 0.8f, TextUtils.TruncateAt.END).toString()
                canvas.drawText(shown, h * 0.04f, y, statusPaint)
                y -= statusPaint.textSize * 1.5f
            }
        }
    }

    private fun drawCaption(canvas: Canvas, text: String, alpha: Float, x: Float, y: Float, maxWidth: Float) {
        if (text.isEmpty() || alpha <= 0.01f) return
        captionPaint.color = inkColor
        captionPaint.alpha = (Color.alpha(inkColor) * alpha).toInt()
        val shown = TextUtils.ellipsize(text, captionPaint, maxWidth, TextUtils.TruncateAt.END).toString()
        canvas.drawText(shown, x, y, captionPaint)
    }

    private fun drawArt(canvas: Canvas, b: Bitmap, alpha: Float, margin: Float) {
        if (alpha <= 0.01f || b.isRecycled) return
        val availW = width - 2f * margin
        val availH = height - 2f * margin
        val s = min(availW / b.width, availH / b.height)
        val dw = b.width * s
        val dh = b.height * s
        rect.set((width - dw) / 2f, (height - dh) / 2f, (width + dw) / 2f, (height + dh) / 2f)
        val a = (alpha * 255).toInt().coerceIn(0, 255)

        if (margin > 0f) {
            // Soft drop shadow under the opening.
            val sh = height * 0.004f
            shadowPaint.color = Color.argb((a * 0.18f).toInt(), 0, 0, 0)
            canvas.drawRect(rect.left + sh, rect.top + sh * 1.5f, rect.right + sh, rect.bottom + sh * 1.5f, shadowPaint)
            // Bevelled edge of the mat cut.
            if (bevelColor != 0) {
                val bw = height * 0.006f
                bevelPaint.strokeWidth = bw
                bevelPaint.color = bevelColor
                bevelPaint.alpha = a
                canvas.drawRect(rect.left - bw / 2f, rect.top - bw / 2f, rect.right + bw / 2f, rect.bottom + bw / 2f, bevelPaint)
            }
        }
        bmpPaint.alpha = a
        canvas.drawBitmap(b, null, rect, bmpPaint)
    }

    private fun linenTexture(base: Int): BitmapShader {
        val size = 128
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(base)
        val p = Paint()
        val rnd = java.util.Random(11)
        // Horizontal weft threads, then vertical warp threads, each with slight random shade.
        for (y in 0 until size) {
            val a = rnd.nextInt(14)
            p.color = if (rnd.nextBoolean()) Color.argb(a, 0, 0, 0) else Color.argb(a, 255, 255, 255)
            c.drawRect(0f, y.toFloat(), size.toFloat(), y + 1f, p)
        }
        for (x in 0 until size) {
            val a = rnd.nextInt(10)
            p.color = if (rnd.nextBoolean()) Color.argb(a, 0, 0, 0) else Color.argb(a, 255, 255, 255)
            c.drawRect(x.toFloat(), 0f, x + 1f, size.toFloat(), p)
        }
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
}
