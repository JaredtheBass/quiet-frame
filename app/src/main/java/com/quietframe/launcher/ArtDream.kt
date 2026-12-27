package com.quietframe.launcher

import android.service.dreams.DreamService

/** Android screensaver that shows the same art as art mode. */
class ArtDream : DreamService() {
    private var slideshow: ArtSlideshow? = null
    private var artView: ArtView? = null
    private var powerHeld = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true
        val prefs = Prefs(this)
        val view = ArtView(this).apply { applyPrefs(prefs, forDream = true) }
        setContentView(view)
        artView = view
        slideshow = ArtSlideshow(this, view, intervalMs = { Prefs(this).slideMinutes.coerceAtLeast(1) * 60_000L })
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        slideshow?.start()
        val prefs = Prefs(this)
        if (prefs.dreamLowPower && !powerHeld) {
            artView?.dim = prefs.softDimLevel(hardwareDimmed = true)
            powerHeld = true
            ArtPower.enter(this) { r -> artView?.dim = prefs.softDimLevel(r.hardwareDimmed) }
        }
    }

    override fun onDreamingStopped() {
        slideshow?.stop()
        if (powerHeld) {
            powerHeld = false
            ArtPower.exit(this)
        }
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        slideshow?.stop()
        slideshow = null
        super.onDetachedFromWindow()
    }
}
