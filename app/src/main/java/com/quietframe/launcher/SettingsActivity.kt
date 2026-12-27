package com.quietframe.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** D-pad friendly settings: every row opens a picker or text box. */
class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private var testResult = "Not tested"
    private var dimTestResult = ""
    private var dimTestRunning = false
    private var matchText = ""
    private var countedSig = ""
    private var matchRow: (() -> Unit)? = null
    private var libraryRow: (() -> Unit)? = null

    private val accent = 0xFFE8C99B.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFF111113.toInt())
            isFillViewport = true
        }
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(96), dp(36), dp(96), dp(48))
        }
        scroll.addView(list)
        setContentView(scroll)
        build()
    }

    private fun build(focusIndex: Int = 3) {
        val lib = ArtLibrary(this)
        list.removeAllViews()

        heading("Quiet Frame")
        info("Press OK on a row to change it. Changes apply right away.")

        section("Art")
        choice("Show", listOf("Museum art + my art" to "both", "Museum art" to "curated", "My art only" to "mine"),
            { prefs.artSource }) { prefs.artSource = it; artChanged() }
        choice("Collection", Catalog.PRESETS.map { it.label to it.id }, { prefs.preset }) { id ->
            prefs.preset = id
            // Collections keep your nudity and shape choices (a few, like manuscripts, need any shape).
            val mine = prefs.artFilter().copy(orientation = prefs.orientationChoice)
            Catalog.PRESETS.firstOrNull { it.id == id }?.let { prefs.setArtFilter(it.apply(mine)) }
            artChanged()
            rebuild()
        }
        info("A collection fills in the rows below. Change any of them to make your own mix.")
        multi("Kinds of art", Catalog.MEDIA.map { it.label to it.id }, { prefs.artMedia }, allowNone = false) { prefs.artMedia = it }
        multi("Subjects", Catalog.SUBJECTS.map { it.label to it.id }, { prefs.artSubjects }) { prefs.artSubjects = it }
        multi("Styles", Catalog.STYLES.map { it.label to it.id }, { prefs.artStyles }) { prefs.artStyles = it }
        multi("Regions", Catalog.REGIONS.map { it.label to it.id }, { prefs.artRegions }) { prefs.artRegions = it }
        multi("Periods", Catalog.ERAS.map { it.label to it.id }, { prefs.artEras }) { prefs.artEras = it }
        multi("Museums", Sources.ALL.map { it.name to it.id }, { prefs.artMuseums }) { prefs.artMuseums = it }
        custom(bool("Best-known works only", { prefs.highlightsOnly }) { prefs.highlightsOnly = it })
        bool("Hide nudity", { prefs.hideNudity }) { prefs.hideNudity = it }.onChange = { artChanged() }
        choice("Picture shape", Catalog.ORIENTATIONS.map { it.second to it.first }, { prefs.orientation }) {
            prefs.orientation = it
            prefs.orientationChoice = it
        }.onChange = { artChanged() }
        matchRow = row("Works that match", { matchText }) { _ -> countMatches() }
        countMatches()

        section("Art mode")
        choice("Change artwork every", listOf("1 minute" to 1, "5 minutes" to 5, "10 minutes" to 10, "15 minutes" to 15,
            "30 minutes" to 30, "1 hour" to 60, "3 hours" to 180, "Once a day" to 1440),
            { prefs.slideMinutes }) { prefs.slideMinutes = it }
        choice("Mat", listOf("Gallery white" to "white", "Warm linen" to "linen", "Charcoal" to "charcoal",
            "Black" to "black", "No mat (edge to edge)" to "none"),
            { prefs.matte }) { prefs.matte = it }
        bool("Show title card", { prefs.caption }) { prefs.caption = it }
        bool("Art behind the home screen", { prefs.homeArtBackground }) { prefs.homeArtBackground = it }
        action("Preview art mode") { _ -> startActivity(Intent(this, ArtActivity::class.java)) }
        info("In art mode, press OK to keep a piece as a favorite or to never see it again.")

        section("Low-power on")
        info("Uses Sony IP control (set up below) to dim the panel while art is showing, then restores your picture settings.")
        choice("Backlight during art", listOf("Don't change" to -1, "0 — dimmest" to 0, "2" to 2, "4" to 4, "6" to 6,
            "8" to 8, "10" to 10, "15" to 15, "20" to 20, "25" to 25),
            { prefs.artBrightness }) { prefs.artBrightness = it }
        choice("Dimming method", listOf(
            "Auto (try each until one works)" to "auto",
            "Sony backlight" to "sony",
            "Sony power saving" to "powersave",
            "Android brightness" to "android",
            "Software only" to "software"),
            { prefs.dimMethod }) { prefs.dimMethod = it }
        choice("Power saving level (for Sony power saving)", listOf("High" to "high", "Low" to "low"),
            { prefs.artPowerSave }) { prefs.artPowerSave = it }
        choice("Software dimming", listOf("Auto (if nothing else works)" to "auto", "Off" to "off",
            "Light" to "light", "Medium" to "medium", "Strong" to "strong"),
            { prefs.softDim }) { prefs.softDim = it }
        info("Software dimming darkens the picture itself. It looks dimmer but doesn't save power like the backlight does.")

        section("Schedule")
        val times = (0 until 48).map { Prefs.formatMinutes(it * 30) to it * 30 }
        choice("Art hours start", times, { prefs.artStartMin }) { prefs.artStartMin = it; Scheduler.scheduleNext(this) }
        choice("Art hours end", times, { prefs.artEndMin }) { prefs.artEndMin = it; Scheduler.scheduleNext(this) }
        info("Set start and end to the same time to allow art mode all day.")
        choice("Start art after idle on home", listOf("Never" to 0, "1 minute" to 1, "2 minutes" to 2, "5 minutes" to 5,
            "10 minutes" to 10, "15 minutes" to 15, "30 minutes" to 30, "1 hour" to 60),
            { prefs.idleMinutes }) { prefs.idleMinutes = it }
        choice("When art hours end", listOf("Put the TV in standby" to "standby", "Do nothing" to "nothing"),
            { prefs.outsideAction }) { prefs.outsideAction = it }
        bool("Turn the TV on when art hours start", { prefs.wakeAtStart }) { prefs.wakeAtStart = it }

        section("Screensaver")
        info("Quiet Frame is also the Android screensaver. It uses the art, interval and mat above.")
        bool("Clock on screensaver", { prefs.dreamClock }) { prefs.dreamClock = it }
        bool("Dim backlight for screensaver", { prefs.dreamLowPower }) { prefs.dreamLowPower = it }
        action("System screensaver settings") { _ -> open(Intent(Settings.ACTION_DREAM_SETTINGS)) }

        section("Splash screen")
        bool("Show after the TV boots", { prefs.splashBoot }) { prefs.splashBoot = it }
        bool("Show when the TV turns on", { prefs.splashWake }) { prefs.splashWake = it }
        choice("Splash style", listOf("Custom image" to "image", "Text" to "text", "Artwork" to "art"),
            { prefs.splashStyle }) { prefs.splashStyle = it }
        text("Splash text", { prefs.splashText }) { prefs.splashText = it.ifBlank { "Quiet Frame" } }
        choice("Splash length", listOf("1 second" to 1, "2 seconds" to 2, "3 seconds" to 3, "5 seconds" to 5, "8 seconds" to 8),
            { prefs.splashSeconds }) { prefs.splashSeconds = it }
        action("Preview splash") { _ -> startActivity(Intent(this, SplashActivity::class.java)) }
        info("Custom image: copy splash.jpg or splash.png (1920×1080) to\n${lib.externalRoot.path}\n" +
            "(tools/push-art.ps1 -Splash does this). Falls back to the text if no image is found.")

        section("TV control (IP control)")
        info("On the TV: Settings › Network & Internet › Home network › IP control › Authentication › " +
            "Normal and Pre-Shared Key, then set a key and enter the same key here.")
        text("TV IP address", { prefs.tvHost }, hint = "Blank = detect automatically") {
            prefs.tvHost = it.trim(); BraviaClient.clearCache()
        }
        text("Pre-shared key", { prefs.psk }, secret = true) { prefs.psk = it.trim() }
        action("Test connection", { testResult }) { refresh -> testConnection(refresh) }
        action("Try each dimming method", { dimTestResult }) { refresh -> testDimming(refresh) }

        section("Art library")
        libraryRow = row("On this TV", { lib.status() }) { refresh ->
            ArtLibrary.syncAsync(this, force = true, onProgress = refresh) { refresh() }
            Bg.main.postDelayed(refresh, 500)
        }
        choice("Works to keep on this TV", listOf("50 (about 30 MB)" to 50, "150 (about 90 MB)" to 150,
            "300 (about 180 MB)" to 300, "600 (about 360 MB)" to 600),
            { prefs.librarySize }) { prefs.librarySize = it; artChanged() }
        choice("Bring in new works", listOf("Every day" to 1, "Every week" to 7, "Every month" to 30, "Never" to 0),
            { prefs.rotateDays }) { prefs.rotateDays = it }
        info("Each refresh swaps about a third of the works for ones you haven't seen. Favorites always stay.")
        action("Get a whole new set now") { _ ->
            lib.requestFreshSet()
            artChanged()
            Toast.makeText(this, "New works will replace the current ones as they download", Toast.LENGTH_LONG).show()
        }
        action("Hidden works", { "${lib.hiddenCount()} hidden" }) { refresh ->
            if (lib.hiddenCount() == 0) return@action
            AlertDialog.Builder(this)
                .setTitle("Allow hidden works again?")
                .setMessage("Works you hid with “Don't show this again” may be picked in future refreshes.")
                .setPositiveButton("Allow again") { _, _ -> lib.clearHidden(); refresh() }
                .setNegativeButton("Cancel", null)
                .show()
        }
        info(catalogNote())
        info("Your own art: copy .jpg/.png files to\n${lib.userDir.path}\n(tools/push-art.ps1 does this).")
        action("Android TV settings") { _ -> open(Intent(Settings.ACTION_SETTINGS)) }
        info("Quiet Frame ${packageManager.getPackageInfo(packageName, 0).versionName} · open source · art courtesy of the museums named above")

        list.getChildAt(focusIndex.coerceIn(0, list.childCount - 1))?.requestFocus()
    }

    /** Rebuilds every row (after a collection is chosen), keeping the highlight where it was. */
    private fun rebuild() {
        val at = list.indexOfChild(list.focusedChild).takeIf { it >= 0 } ?: 3
        build(at)
    }

    /** Any change to what should be shown: fetch works for it, and recount. */
    private fun artChanged() {
        countMatches()
        ArtLibrary.syncAsync(this, force = true, onProgress = { libraryRow?.invoke() }) { libraryRow?.invoke() }
        Bg.main.postDelayed({ libraryRow?.invoke() }, 500)
    }

    private fun countMatches() {
        val filter = prefs.artFilter()
        val sig = filter.signature()
        countedSig = sig
        matchText = "Counting…"
        matchRow?.invoke()
        val app = applicationContext
        Bg.io.execute {
            val n = Catalog.count(app, filter)
            Bg.main.post {
                if (countedSig != sig) return@post
                matchText = if (filter.orientation == "any") "%,d".format(n) else "about %,d".format(n)
                matchRow?.invoke()
            }
        }
    }

    private fun catalogNote(): String {
        val index = Catalog.index(this)
        val total = index?.optInt("total") ?: 0
        val date = index?.optString("generated")?.take(10).orEmpty()
        val counts = index?.optJSONObject("sources")
        val museums = Sources.ALL.joinToString(", ") { s ->
            val n = counts?.optJSONObject(s.id)?.optInt("count") ?: 0
            if (n > 0) "${s.name} (%,d)".format(n) else s.name
        }
        return (if (total > 0) "Catalog: %,d public-domain works".format(total) + (if (date.isNotEmpty()) " as of $date" else "") + ", from "
        else "Public-domain works from ") + museums + ". Images are downloaded from each museum as they are needed."
    }

    private fun testConnection(refresh: () -> Unit) {
        testResult = "Testing…"
        refresh()
        val app = applicationContext
        Bg.io.execute {
            BraviaClient.clearCache()
            val c = BraviaClient(app)
            val msg = try {
                val host = c.resolveHost()
                    ?: throw BraviaClient.BraviaException("TV not found — is IP control on?")
                val s = c.getBrightnessSetting()
                val b = s.getString("currentValue").toInt()
                val range = s.optJSONArray("candidate")?.optJSONObject(0)?.let { "${it.optInt("min")}–${it.optInt("max")}" } ?: "?"
                val available = s.optBoolean("isAvailable", true)
                if (prefs.psk.isEmpty()) {
                    "Reached $host (backlight $b) but no key set — can read, can't change"
                } else {
                    c.setBrightness(b) // write test, same value
                    "OK · $host · backlight $b ($range)" + if (!available) " · TV says not adjustable now" else ""
                }
            } catch (e: Exception) {
                e.message ?: "Failed"
            }
            Bg.main.post { testResult = msg; refresh() }
        }
    }

    /**
     * Tries each dimming method for 5 seconds, restoring in between, and reports what the TV said.
     * Watch the screen: the row shows which method is running.
     */
    private fun testDimming(refresh: () -> Unit) {
        if (dimTestRunning) return
        dimTestRunning = true
        val app = applicationContext
        Bg.io.execute {
            val results = mutableListOf<String>()
            for ((i, m) in ArtPower.METHODS.withIndex()) {
                Bg.main.post { dimTestResult = "${i + 1}/3 ${ArtPower.methodLabel(m)} — is the screen dimmer?"; refresh() }
                val p = Prefs(app)
                val r = try {
                    ArtPower.applyMethod(app, p, m)
                    p.restorePending = true
                    Thread.sleep(5000)
                    "OK"
                } catch (e: Exception) {
                    Thread.sleep(1500)
                    "✗ ${e.message}"
                }
                ArtPower.restore(app)
                Thread.sleep(1500)
                results += "${ArtPower.methodLabel(m)}: $r"
            }
            Bg.main.post {
                dimTestRunning = false
                dimTestResult = results.joinToString(" · ") + " — set Dimming method to the one that visibly dimmed"
                refresh()
            }
        }
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Not available on this TV", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Row builders ----

    private fun heading(t: String) {
        list.addView(TextView(this).apply {
            text = t
            textSize = 30f
            font(Fonts.Weight.EXTRA_LIGHT)
            setTextColor(Color.WHITE)
        })
    }

    private fun section(t: String) {
        list.addView(TextView(this).apply {
            text = t.uppercase()
            textSize = 11f
            letterSpacing = 0.3f
            font(Fonts.Weight.REGULAR)
            setTextColor(accent)
            setPadding(0, dp(30), 0, dp(6))
        })
    }

    private fun info(t: String) {
        list.addView(TextView(this).apply {
            text = t
            textSize = 13f
            font(Fonts.Weight.LIGHT)
            setTextColor(0x99FFFFFF.toInt())
            setPadding(dp(4), dp(6), dp(4), dp(6))
            isFocusable = true // so the D-pad can scroll past long notes
        })
    }

    private fun row(title: String, value: () -> String, onClick: (refresh: () -> Unit) -> Unit): () -> Unit {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setBackgroundResource(R.drawable.row_bg)
            setPadding(dp(22), dp(12), dp(22), dp(12))
        }
        val t = TextView(this).apply {
            text = title
            textSize = 17f
            font(Fonts.Weight.LIGHT)
            setTextColor(Color.WHITE)
        }
        val v = TextView(this).apply {
            textSize = 15f
            font(Fonts.Weight.REGULAR)
            setTextColor(accent)
            gravity = Gravity.END
            maxWidth = dp(520)
        }
        r.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val refresh: () -> Unit = { v.text = value() }
        refresh()
        r.setOnClickListener { onClick(refresh) }
        list.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(6) })
        return refresh
    }

    /** Marks a row as one of the detailed art choices: changing it makes the collection "Custom". */
    private fun custom(row: ArtRow) {
        row.onChange = {
            if (prefs.preset != "custom") {
                prefs.preset = "custom"
                artChanged()
                rebuild()
            } else {
                artChanged()
            }
        }
    }

    private class ArtRow { var onChange: (() -> Unit)? = null }

    private fun <T> choice(title: String, options: List<Pair<String, T>>, get: () -> T, set: (T) -> Unit): ArtRow {
        val handle = ArtRow()
        row(title, { options.firstOrNull { it.second == get() }?.first ?: get().toString() }) { refresh ->
            val labels = options.map { it.first }.toTypedArray()
            val checked = options.indexOfFirst { it.second == get() }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, checked) { d, which ->
                    val changed = options[which].second != get()
                    set(options[which].second)
                    refresh()
                    d.dismiss()
                    if (changed) handle.onChange?.invoke()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        return handle
    }

    private fun bool(title: String, get: () -> Boolean, set: (Boolean) -> Unit): ArtRow =
        choice(title, listOf("On" to true, "Off" to false), get, set)

    /** Tick any number of options. Nothing ticked means "any" (unless [allowNone] is false). */
    private fun multi(
        title: String,
        options: List<Pair<String, String>>,
        get: () -> Set<String>,
        allowNone: Boolean = true,
        set: (Set<String>) -> Unit,
    ) {
        val handle = ArtRow()
        custom(handle)
        row(title, {
            val on = options.filter { it.second in get() }.map { it.first }
            when {
                on.isEmpty() || (allowNone && on.size == options.size) -> "Any"
                on.size <= 2 -> on.joinToString(", ")
                else -> "${on[0]}, ${on[1]} + ${on.size - 2} more"
            }
        }) { refresh ->
            val before = get()
            val ticked = options.map { it.second in before }.toBooleanArray()
            AlertDialog.Builder(this)
                .setTitle(if (allowNone) "$title — tick none for any" else title)
                .setMultiChoiceItems(options.map { it.first }.toTypedArray(), ticked) { _, which, on -> ticked[which] = on }
                .setPositiveButton("Done") { _, _ ->
                    var chosen = options.filterIndexed { i, _ -> ticked[i] }.map { it.second }.toSet()
                    if (chosen.isEmpty() && !allowNone) chosen = before
                    if (chosen != before) {
                        set(chosen)
                        refresh()
                        handle.onChange?.invoke()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun text(
        title: String,
        get: () -> String,
        hint: String = "",
        secret: Boolean = false,
        set: (String) -> Unit,
    ) {
        row(title, {
            val s = get()
            when {
                s.isEmpty() -> "Not set"
                secret -> "•".repeat(minOf(s.length, 8))
                else -> s
            }
        }) { refresh ->
            val input = EditText(this).apply {
                setText(get())
                this.hint = hint
                isSingleLine = true
                if (secret) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setView(input)
                .setPositiveButton("Save") { _, _ -> set(input.text.toString()); refresh() }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun action(title: String, value: () -> String = { "" }, onClick: (refresh: () -> Unit) -> Unit) =
        row(title, value, onClick)
}
