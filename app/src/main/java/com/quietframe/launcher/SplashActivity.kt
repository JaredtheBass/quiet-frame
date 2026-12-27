package com.quietframe.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * Custom splash shown after boot and when the TV turns on.
 * (Sony's own boot logo lives in the locked system partition and can't be replaced without root;
 * this appears right after it.)
 */
class SplashActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var closing = false
    private lateinit var root: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val lib = ArtLibrary(this)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION

        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val text = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(0xFFF4EFE6.toInt())
            textSize = 58f
            letterSpacing = 0.3f
            typeface = Fonts.extraLight(this@SplashActivity)
            this.text = prefs.splashText
        }

        when (prefs.splashStyle) {
            "image" -> {
                val file = lib.splashFile()
                if (file != null) {
                    val image = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    root.addView(image, FrameLayout.LayoutParams(match, match))
                    Bg.io.execute {
                        val bmp = ArtLibrary.decode(file, 1920, 1080)
                        handler.post { if (bmp != null) image.setImageBitmap(bmp) else root.addView(text, FrameLayout.LayoutParams(match, match)) }
                    }
                } else {
                    root.addView(text, FrameLayout.LayoutParams(match, match))
                }
            }
            "art" -> {
                val view = ArtView(this).apply { applyPrefs(prefs) }
                root.addView(view, FrameLayout.LayoutParams(match, match))
                Bg.io.execute {
                    val item = lib.items().randomOrNull()
                    val bmp = item?.let { ArtLibrary.decode(it.file, 1920, 1080) }
                    handler.post { if (bmp != null) view.show(bmp, item?.caption ?: "") else view.showMessage(prefs.splashText) }
                }
            }
            else -> root.addView(text, FrameLayout.LayoutParams(match, match))
        }

        root.alpha = 0f
        root.animate().alpha(1f).setDuration(700).start()
        handler.postDelayed({ close() }, prefs.splashSeconds.coerceIn(1, 30) * 1000L)
    }

    private fun close() {
        if (closing) return
        closing = true
        handler.removeCallbacksAndMessages(null)
        root.animate().alpha(0f).setDuration(450).withEndAction {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }.start()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE ->
                super.onKeyDown(keyCode, event)
            else -> { close(); true }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) finish()
    }
}
