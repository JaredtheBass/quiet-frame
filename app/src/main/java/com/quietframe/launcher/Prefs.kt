package com.quietframe.launcher

import android.content.Context
import java.util.Calendar

/** All user settings, stored in one SharedPreferences file. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("quietframe", Context.MODE_PRIVATE)

    private fun str(key: String, def: String): String = sp.getString(key, def) ?: def
    private fun int(key: String, def: Int): Int = sp.getInt(key, def)
    private fun bool(key: String, def: Boolean): Boolean = sp.getBoolean(key, def)
    private fun putStr(key: String, v: String) = sp.edit().putString(key, v).apply()
    private fun putInt(key: String, v: Int) = sp.edit().putInt(key, v).apply()
    private fun putBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()

    // ---- Art ----
    /** "both", "curated" (museum art only) or "mine". */
    var artSource: String get() = str("artSource", "both"); set(v) = putStr("artSource", v)

    private fun ids(key: String, def: String): Set<String> = str(key, def).split(',').filter { it.isNotEmpty() }.toSet()
    private fun putIds(key: String, v: Set<String>) = putStr(key, v.sorted().joinToString(","))

    /** Ready-made collection, or "custom" once any detailed choice below is changed by hand. */
    var preset: String get() = str("preset", "masterpieces"); set(v) = putStr("preset", v)
    var artMedia: Set<String> get() = ids("artMedia", "paintings").ifEmpty { setOf("paintings") }; set(v) = putIds("artMedia", v)
    /** Empty means "any" for each of these. */
    var artSubjects: Set<String> get() = ids("artSubjects", ""); set(v) = putIds("artSubjects", v)
    var artStyles: Set<String> get() = ids("artStyles", ""); set(v) = putIds("artStyles", v)
    var artRegions: Set<String> get() = ids("artRegions", ""); set(v) = putIds("artRegions", v)
    var artEras: Set<String> get() = ids("artEras", ""); set(v) = putIds("artEras", v)
    var artMuseums: Set<String> get() = ids("artMuseums", ""); set(v) = putIds("artMuseums", v)
    var highlightsOnly: Boolean get() = bool("highlightsOnly", true); set(v) = putBool("highlightsOnly", v)
    var hideNudity: Boolean get() = bool("hideNudity", true); set(v) = putBool("hideNudity", v)
    /** "wide", "wide_square" or "any". */
    var orientation: String get() = str("orientation", "wide_square"); set(v) = putStr("orientation", v)
    /** The shape picked by hand, restored when a collection that forces "any" is left. */
    var orientationChoice: String get() = str("orientationChoice", "wide_square"); set(v) = putStr("orientationChoice", v)

    fun artFilter() = Catalog.Filter(artMedia, artSubjects, artStyles, artRegions, artEras, artMuseums,
        highlightsOnly, hideNudity, orientation)

    fun setArtFilter(f: Catalog.Filter) {
        artMedia = f.media; artSubjects = f.subjects; artStyles = f.styles; artRegions = f.regions
        artEras = f.eras; artMuseums = f.museums
        highlightsOnly = f.highlightsOnly; hideNudity = f.hideNudity; orientation = f.orientation
    }

    fun collectionLabel(): String = when (val p = preset) {
        "custom" -> "Custom collection"
        else -> Catalog.PRESETS.firstOrNull { it.id == p }?.label ?: "Museum art"
    }

    /** How many museum works to keep on the TV (favorites come on top). */
    var librarySize: Int get() = int("librarySize", 150); set(v) = putInt("librarySize", v)
    /** Swap a third of the set for new works every this many days; 0 = never. */
    var rotateDays: Int get() = int("rotateDays", 7); set(v) = putInt("rotateDays", v)
    var lastRotate: Long get() = sp.getLong("lastRotate", 0L); set(v) = sp.edit().putLong("lastRotate", v).apply()
    /** Works still to be swapped in by the current refresh. */
    var rotateBudget: Int get() = int("rotateBudget", 0); set(v) = putInt("rotateBudget", v)
    /** The filter the saved download queue was picked under. */
    var librarySig: String get() = str("librarySig", ""); set(v) = putStr("librarySig", v)

    var slideMinutes: Int get() = int("slideMinutes", 15); set(v) = putInt("slideMinutes", v)
    /** "white", "linen", "charcoal", "black", "none". */
    var matte: String get() = str("matte", "white"); set(v) = putStr("matte", v)
    var caption: Boolean get() = bool("caption", true); set(v) = putBool("caption", v)
    var homeArtBackground: Boolean get() = bool("homeArtBackground", true); set(v) = putBool("homeArtBackground", v)

    // ---- Low power ----
    /** Sony "Brightness" (backlight, 0-50) while art is showing. -1 = leave alone. */
    var artBrightness: Int get() = int("artBrightness", 6); set(v) = putInt("artBrightness", v)
    /** Level used by the "Sony power saving" dimming method: "low" or "high". */
    var artPowerSave: String
        get() = str("artPowerSave", "high").let { if (it == "off") "high" else it }
        set(v) = putStr("artPowerSave", v)
    /** Darkens the picture itself: "auto" (only if backlight control fails), "off", "light", "medium", "strong". */
    var softDim: String get() = str("softDim", "auto"); set(v) = putStr("softDim", v)

    /** Overlay strength (0 = none) for software dimming. */
    fun softDimLevel(hardwareDimmed: Boolean): Float = when (softDim) {
        "light" -> 0.3f
        "medium" -> 0.5f
        "strong" -> 0.7f
        "auto" -> if (hardwareDimmed || !lowPowerEnabled) 0f else 0.5f
        else -> 0f
    }

    // ---- Schedule (minutes after midnight) ----
    var artStartMin: Int get() = int("artStartMin", 7 * 60); set(v) = putInt("artStartMin", v)
    var artEndMin: Int get() = int("artEndMin", 23 * 60); set(v) = putInt("artEndMin", v)
    var idleMinutes: Int get() = int("idleMinutes", 10); set(v) = putInt("idleMinutes", v)
    /** What to do when art hours end: "standby" or "nothing". */
    var outsideAction: String get() = str("outsideAction", "standby"); set(v) = putStr("outsideAction", v)
    var wakeAtStart: Boolean get() = bool("wakeAtStart", true); set(v) = putBool("wakeAtStart", v)

    // ---- Screensaver ----
    var dreamClock: Boolean get() = bool("dreamClock", false); set(v) = putBool("dreamClock", v)
    var dreamLowPower: Boolean get() = bool("dreamLowPower", true); set(v) = putBool("dreamLowPower", v)

    // ---- Splash ----
    var splashBoot: Boolean get() = bool("splashBoot", true); set(v) = putBool("splashBoot", v)
    var splashWake: Boolean get() = bool("splashWake", true); set(v) = putBool("splashWake", v)
    /** "image", "text" or "art". */
    var splashStyle: String get() = str("splashStyle", "image"); set(v) = putStr("splashStyle", v)
    var splashText: String get() = str("splashText", "Quiet Frame"); set(v) = putStr("splashText", v)
    var splashSeconds: Int get() = int("splashSeconds", 3); set(v) = putInt("splashSeconds", v)
    var lastSplashBoot: Int get() = int("lastSplashBoot", -2); set(v) = putInt("lastSplashBoot", v)

    // ---- Sony IP control ----
    var tvHost: String get() = str("tvHost", ""); set(v) = putStr("tvHost", v)
    var psk: String get() = str("psk", ""); set(v) = putStr("psk", v)

    // ---- Saved picture settings to restore after art mode ----
    var restorePending: Boolean get() = bool("restorePending", false); set(v) = sp.edit().putBoolean("restorePending", v).commit().let { }
    var savedBrightness: Int get() = int("savedBrightness", -1); set(v) = sp.edit().putInt("savedBrightness", v).commit().let { }
    var savedPowerSave: String get() = str("savedPowerSave", ""); set(v) = sp.edit().putString("savedPowerSave", v).commit().let { }
    var savedSysBrightness: Int get() = int("savedSysBrightness", -1); set(v) = sp.edit().putInt("savedSysBrightness", v).commit().let { }
    var savedSysBrightnessMode: Int get() = int("savedSysBrightnessMode", 0); set(v) = sp.edit().putInt("savedSysBrightnessMode", v).commit().let { }

    /** "auto", "sony", "powersave", "android" or "software". */
    var dimMethod: String get() = str("dimMethod", "auto"); set(v) = putStr("dimMethod", v)

    /** "Backlight during art: Don't change" turns all dimming off. */
    val lowPowerEnabled: Boolean get() = artBrightness >= 0

    /** True when "now" falls inside art hours. Start == end means all day. */
    fun inArtWindow(now: Calendar = Calendar.getInstance()): Boolean {
        val s = artStartMin
        val e = artEndMin
        if (s == e) return true
        val m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return if (s < e) m in s until e else (m >= s || m < e)
    }

    companion object {
        fun formatMinutes(min: Int): String {
            val h = min / 60
            val m = min % 60
            val h12 = if (h % 12 == 0) 12 else h % 12
            val ampm = if (h < 12) "AM" else "PM"
            return "%d:%02d %s".format(h12, m, ampm)
        }
    }
}
