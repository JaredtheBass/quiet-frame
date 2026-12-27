package com.quietframe.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import java.lang.ref.WeakReference

/**
 * Full-screen art mode. Lowers the backlight through IP control while showing,
 * restores it on exit. Any button (except volume and left/right) leaves art mode.
 */
class ArtActivity : Activity() {
    companion object {
        const val EXTRA_SCHEDULED = "scheduled"
        @Volatile var current: WeakReference<ArtActivity>? = null
    }

    private lateinit var prefs: Prefs
    private lateinit var artView: ArtView
    private lateinit var slideshow: ArtSlideshow
    private var powerHeld = false
    private var endingForStandby = false
    private var returningFromSettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        artView = ArtView(this).apply { applyPrefs(prefs) }
        artView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        setContentView(artView)
        slideshow = ArtSlideshow(
            this, artView,
            intervalMs = { prefs.slideMinutes.coerceAtLeast(1) * 60_000L },
            onLoaded = { note -> artView.showStatus("$note · ${matLabel(prefs.matte)} mat · new piece every ${intervalLabel()}", 6000, key = "source") },
        )
        current = WeakReference(this)
    }

    override fun onStart() {
        super.onStart()
        // Re-read every setting each time art mode comes to the front (including coming back from settings).
        artView.applyPrefs(prefs)
        if (returningFromSettings) {
            returningFromSettings = false
            artView.showStatus("Settings applied · mat: ${matLabel(prefs.matte)}", 6000, key = "settings")
        } else {
            artView.showStatus("OK keep or hide   ▼ settings   ◀ ▶ change art   ▲ title card   other buttons exit", 6000, key = "hint")
        }
        // Fixed software dimming applies at once; "auto" waits to see if the backlight changed.
        artView.dim = prefs.softDimLevel(hardwareDimmed = true)
        if (!powerHeld) {
            powerHeld = true
            ArtPower.enter(this) { r ->
                if (isFinishing || isDestroyed) return@enter
                artView.dim = prefs.softDimLevel(r.hardwareDimmed)
                if (r.message.isNotEmpty()) {
                    artView.showStatus(r.message, if (r.hardwareDimmed) 5000 else 12000, key = "dim")
                }
            }
        }
        slideshow.start()
    }

    override fun onStop() {
        slideshow.stop()
        releasePower(null)
        super.onStop()
        // Don't linger in the back stack (e.g. after switching to HDMI) — except while our own
        // settings screen is on top, so Back returns here with the new settings.
        if (!isFinishing && !isChangingConfigurations && !returningFromSettings) finish()
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    private fun matLabel(m: String): String = when (m) {
        "white" -> "Gallery white"
        "linen" -> "Warm linen"
        "charcoal" -> "Charcoal"
        "black" -> "Black"
        else -> "None"
    }

    private fun intervalLabel(): String = when (val m = prefs.slideMinutes) {
        1 -> "minute"
        in 2..59 -> "$m min"
        60 -> "hour"
        1440 -> "day"
        else -> "${m / 60} h"
    }

    private fun releasePower(after: (() -> Unit)?) {
        if (powerHeld) {
            powerHeld = false
            ArtPower.exit(this, after)
        } else if (after != null) {
            ArtPower.runAfterPending(after)
        }
    }

    /** Called by [ScheduleReceiver] when art hours end. */
    fun endOfSchedule() {
        if (endingForStandby) return
        endingForStandby = true
        val standby = prefs.outsideAction == "standby"
        val app = applicationContext
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        slideshow.stop()
        releasePower {
            if (standby) {
                try { BraviaClient(app).setPower(false) } catch (e: Exception) { /* system sleep timer takes over */ }
            }
        }
        finish()
    }

    /** OK button: keep the piece on screen as a favorite, or never show it again. */
    private fun showPieceMenu() {
        val item = slideshow.current ?: return
        val work = item.work
        if (work == null) {
            artView.showStatus("This is one of your own images — remove it from the art folder to stop showing it", 6000, key = "piece")
            return
        }
        val lib = ArtLibrary(this)
        val favorite = lib.isFavorite(work)
        val options = arrayOf(
            if (favorite) "Remove from favorites" else "Keep as a favorite",
            "Don't show this again",
            "Next piece",
        )
        AlertDialog.Builder(this)
            .setTitle(item.caption)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        lib.setFavorite(work, !favorite)
                        artView.showStatus(
                            if (favorite) "Removed from favorites" else "Kept — favorites stay through every refresh",
                            5000, key = "piece",
                        )
                    }
                    1 -> {
                        lib.hide(work)
                        artView.showStatus("Hidden for good", 4000, key = "piece")
                        slideshow.dropCurrent()
                    }
                    else -> slideshow.next()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE ->
                return super.onKeyDown(keyCode, event)
            KeyEvent.KEYCODE_DPAD_RIGHT -> { slideshow.next(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { slideshow.previous(); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_INFO -> {
                artView.showCaption = !artView.showCaption
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                showPieceMenu()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> {
                returningFromSettings = true
                startActivity(Intent(this, SettingsActivity::class.java))
                return true
            }
            else -> {
                finish()
                return true
            }
        }
    }
}
