package com.quietframe.launcher

import android.content.Context
import android.provider.Settings
import android.util.Log
import java.util.concurrent.Executors

/**
 * The "low-power on" part of art mode: dim the panel while art is on screen, then put
 * everything back. Sony's IP control refuses picture changes ("Illegal State") while an
 * Android app is in front on some firmware, so there are three ways to dim:
 *
 *  - "sony":      Sony picture Brightness (the real backlight) over IP control
 *  - "powersave": Sony Power saving (Low/High) over IP control — also lowers the backlight
 *  - "android":   Android's own screen brightness (needs WRITE_SETTINGS, granted by setup/update.ps1)
 *
 * "auto" tries them in that order. Software dimming (in ArtView) covers anything left.
 * enter()/exit() must be called on the main thread; work runs in order on one background thread.
 */
object ArtPower {
    private const val TAG = "QF/ArtPower"
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var holders = 0

    data class DimResult(val hardwareDimmed: Boolean, val message: String)

    val METHODS = listOf("sony", "powersave", "android")

    fun methodLabel(m: String): String = when (m) {
        "sony" -> "Sony backlight"
        "powersave" -> "Sony power saving"
        "android" -> "Android brightness"
        "software" -> "Software only"
        else -> "Auto"
    }

    fun enter(context: Context, onResult: ((DimResult) -> Unit)? = null) {
        val app = context.applicationContext
        holders++
        exec.execute {
            val r = try { applyArtSettings(app) } catch (e: Exception) { DimResult(false, "Can't dim: ${e.message}") }
            Log.i(TAG, "enter: $r")
            onResult?.let { cb -> Bg.main.post { cb(r) } }
        }
    }

    fun exit(context: Context, after: (() -> Unit)? = null) {
        val app = context.applicationContext
        holders = maxOf(0, holders - 1)
        val shouldRestore = holders == 0
        exec.execute {
            if (shouldRestore) restore(app)
            after?.invoke()
        }
    }

    fun runAfterPending(block: () -> Unit) = exec.execute(block)

    fun restoreIfPending(context: Context) {
        val app = context.applicationContext
        if (holders > 0) return
        exec.execute { if (holders == 0) restore(app) }
    }

    private fun applyArtSettings(app: Context): DimResult {
        val p = Prefs(app)
        if (!p.lowPowerEnabled || p.dimMethod == "software") return DimResult(false, "")
        if (p.restorePending) restore(app) // start from the user's real values

        val methods = if (p.dimMethod == "auto") METHODS else listOf(p.dimMethod)
        val errors = mutableListOf<String>()
        for (m in methods) {
            try {
                val note = applyMethod(app, p, m)
                p.restorePending = true
                val fellBack = if (errors.isNotEmpty()) " (${errors.joinToString("; ")})" else ""
                return DimResult(true, "Dimmed: $note$fellBack")
            } catch (e: Exception) {
                errors += "${methodLabel(m)}: ${e.message}"
            }
        }
        return DimResult(false, "Can't dim — ${errors.joinToString("; ")}")
    }

    /** Applies one method, saving what it changes. Throws if it can't. */
    fun applyMethod(app: Context, p: Prefs, method: String): String {
        val level = if (p.artBrightness >= 0) p.artBrightness else 6
        when (method) {
            "sony" -> {
                requireIpControl(app, p)
                val c = BraviaClient(app)
                val before = c.getBrightnessOrThrow()
                c.setBrightness(level)
                if (p.savedBrightness < 0) p.savedBrightness = before
                return "Sony backlight $before → $level"
            }
            "powersave" -> {
                requireIpControl(app, p)
                val c = BraviaClient(app)
                val before = c.getPowerSaving() ?: throw IllegalStateException("TV didn't report power saving")
                val mode = if (p.artPowerSave == "low") "low" else "high"
                c.setPowerSaving(mode)
                if (p.savedPowerSave.isEmpty()) p.savedPowerSave = before
                return "Sony power saving $before → $mode"
            }
            "android" -> {
                if (!Settings.System.canWrite(app)) {
                    throw IllegalStateException("not allowed yet — run tools\\update.ps1 once")
                }
                val cr = app.contentResolver
                val before = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1)
                val beforeMode = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                val target = (level * 255 / 50).coerceIn(1, 255)
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, target)
                if (p.savedSysBrightness < 0 && before >= 0) {
                    p.savedSysBrightness = before
                    p.savedSysBrightnessMode = beforeMode
                }
                return "Android brightness $before → $target"
            }
        }
        throw IllegalArgumentException("unknown method $method")
    }

    private fun requireIpControl(app: Context, p: Prefs) {
        BraviaClient(app).resolveHost() ?: throw IllegalStateException("IP control not answering")
        if (p.psk.isEmpty()) throw IllegalStateException("no pre-shared key set")
    }

    /** Puts back everything any method changed. Safe to call repeatedly. */
    fun restore(app: Context) {
        val p = Prefs(app)
        if (!p.restorePending) return
        var ok = true
        if (p.savedPowerSave.isNotEmpty()) {
            if (runCatching { BraviaClient(app).setPowerSaving(p.savedPowerSave) }.isSuccess) p.savedPowerSave = "" else ok = false
        }
        if (p.savedBrightness >= 0) {
            if (runCatching { BraviaClient(app).setBrightness(p.savedBrightness) }.isSuccess) p.savedBrightness = -1 else ok = false
        }
        if (p.savedSysBrightness >= 0) {
            val r = runCatching {
                val cr = app.contentResolver
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, p.savedSysBrightness)
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, p.savedSysBrightnessMode)
            }
            if (r.isSuccess) p.savedSysBrightness = -1 else ok = false
        }
        if (ok) p.restorePending = false else Log.w(TAG, "Restore incomplete; will retry later")
    }
}
