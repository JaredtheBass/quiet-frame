package com.quietframe.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** The home screen: a clock, the TV's inputs, and three utility tiles. Nothing else. */
class HomeActivity : Activity() {
    companion object {
        private const val TAG = "QF/Home"
        @Volatile var isShowing = false
        private var splashShownThisProcess = false
    }

    private lateinit var prefs: Prefs
    private lateinit var bg: ImageView
    private lateinit var artCaption: TextView
    private lateinit var inputRow: LinearLayout
    private lateinit var utilRow: LinearLayout
    private lateinit var emptyHint: TextView
    private lateinit var inactiveSection: View
    private lateinit var inactiveRow: LinearLayout
    /** Unplugged inputs are tucked behind a "Not connected" tile until it's selected. */
    private var showInactive = false
    private val handler = Handler(Looper.getMainLooper())
    private var tim: TvInputManager? = null

    private val inputCallback = object : TvInputManager.TvInputCallback() {
        override fun onInputAdded(inputId: String) = refreshInputs()
        override fun onInputRemoved(inputId: String) = refreshInputs()
        override fun onInputUpdated(inputId: String) = refreshInputs()
        override fun onInputStateChanged(inputId: String, state: Int) = refreshInputs()
    }

    private val idleRunnable = Runnable {
        if (prefs.idleMinutes > 0 && prefs.inArtWindow()) {
            startActivity(Intent(this, ArtActivity::class.java))
        } else {
            scheduleIdle()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(R.layout.activity_home)
        bg = findViewById(R.id.bg)
        artCaption = findViewById(R.id.art_caption)
        inputRow = findViewById(R.id.input_row)
        utilRow = findViewById(R.id.util_row)
        emptyHint = findViewById(R.id.empty_hint)
        inactiveSection = findViewById(R.id.inactive_section)
        inactiveRow = findViewById(R.id.inactive_row)
        findViewById<TextView>(R.id.inactive_label).font(Fonts.Weight.REGULAR)
        findViewById<TextView>(R.id.clock).font(Fonts.Weight.EXTRA_LIGHT)
        findViewById<TextView>(R.id.date).font(Fonts.Weight.LIGHT)
        findViewById<TextView>(R.id.inputs_label).font(Fonts.Weight.REGULAR)
        artCaption.font(Fonts.Weight.LIGHT)
        emptyHint.font(Fonts.Weight.LIGHT)

        tim = getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager
        try { tim?.registerCallback(inputCallback, handler) } catch (e: Exception) { Log.w(TAG, "No input callbacks: ${e.message}") }

        buildUtilRow()
        maybeShowBootSplash()
    }

    override fun onDestroy() {
        try { tim?.unregisterCallback(inputCallback) } catch (e: Exception) { /* ignore */ }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        isShowing = true
        showInactive = false
        refreshInputs()
        loadBackground()
        scheduleIdle()
        ArtLibrary.syncAsync(this)
    }

    override fun onPause() {
        isShowing = false
        handler.removeCallbacks(idleRunnable)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home pressed while already home: fold away unplugged inputs, jump to the first input.
        if (showInactive) { showInactive = false; refreshInputs() }
        if (inputRow.childCount > 0) inputRow.getChildAt(0).requestFocus()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        scheduleIdle()
    }

    @Deprecated("Home has nowhere to go back to")
    override fun onBackPressed() {
        // Back folds the "Not connected" row away; otherwise home stays home.
        if (showInactive) toggleInactive()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            startActivity(Intent(this, SettingsActivity::class.java))
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun scheduleIdle() {
        handler.removeCallbacks(idleRunnable)
        val m = prefs.idleMinutes
        if (m > 0) handler.postDelayed(idleRunnable, m * 60_000L)
    }

    // ---- Boot splash ----

    private fun maybeShowBootSplash() {
        if (!prefs.splashBoot) return
        val bootCount = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        val firstSinceBoot = if (bootCount >= 0) {
            bootCount != prefs.lastSplashBoot
        } else {
            !splashShownThisProcess && SystemClock.elapsedRealtime() < 10 * 60_000L
        }
        splashShownThisProcess = true
        if (firstSinceBoot) {
            prefs.lastSplashBoot = bootCount
            startActivity(Intent(this, SplashActivity::class.java))
        }
    }

    // ---- Background art ----

    private fun loadBackground() {
        if (!prefs.homeArtBackground) {
            bg.setImageDrawable(null)
            artCaption.text = ""
            return
        }
        val app = applicationContext
        Bg.io.execute {
            val item = ArtLibrary(app).items().randomOrNull()
            val bmp = item?.let { ArtLibrary.decode(it.file, 1280, 720) }
            handler.post {
                if (bmp != null) {
                    bg.setImageBitmap(bmp)
                    artCaption.text = item?.caption ?: ""
                }
            }
        }
    }

    // ---- Inputs ----

    private fun refreshInputs() {
        val focusInInputs = inputRow.findFocus()?.let { inputRow.indexOfChild(it) } ?: -1
        val focusInInactive = inactiveRow.findFocus()?.let { inactiveRow.indexOfChild(it) } ?: -1
        inputRow.removeAllViews()
        inactiveRow.removeAllViews()

        val manager = tim
        val all: List<TvInputInfo> = try { manager?.tvInputList ?: emptyList() } catch (e: Exception) { emptyList() }
        val visible = all.filter { !it.isHidden(this) }
        // When an HDMI-CEC device (e.g. "Apple TV") is listed, show it instead of its bare port.
        val parentsWithDevices = visible.mapNotNull { it.parentId }.toSet()
        val shown = visible
            .filter { it.id !in parentsWithDevices }
            .sortedWith(compareBy<TvInputInfo>({ typeOrder(it) }, { naturalKey(defaultLabel(it)) }))

        for (info in shown) {
            val state = try {
                manager?.getInputState(info.id) ?: TvInputManager.INPUT_STATE_CONNECTED
            } catch (e: Exception) {
                TvInputManager.INPUT_STATE_CONNECTED
            }
            val title = customLabel(info) ?: defaultLabel(info)
            val subtitle = when {
                info.parentId != null -> all.firstOrNull { it.id == info.parentId }?.let { defaultLabel(it) } ?: "HDMI"
                title != defaultLabel(info) -> defaultLabel(info)
                else -> typeName(info)
            }
            val connected = state != TvInputManager.INPUT_STATE_DISCONNECTED
            val tile = makeTile(title, subtitle, connected, 168, 76) { openInput(info, title) }
            if (connected) inputRow.addView(tile) else inactiveRow.addView(tile)
        }

        val inactiveCount = inactiveRow.childCount
        if (inactiveCount > 0) {
            val label = if (showInactive) "Hide" else "$inactiveCount ${if (inactiveCount == 1) "input" else "inputs"}"
            inputRow.addView(makeTile("Not connected", label, true, 150, 76) { toggleInactive() })
        }
        inactiveSection.visibility = if (showInactive && inactiveCount > 0) View.VISIBLE else View.GONE

        emptyHint.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        when {
            focusInInactive >= 0 && showInactive && inactiveCount > 0 ->
                inactiveRow.getChildAt(focusInInactive.coerceIn(0, inactiveCount - 1)).requestFocus()
            inputRow.childCount > 0 && (focusInInputs >= 0 || focusInInactive >= 0 || currentFocus == null) ->
                inputRow.getChildAt(focusInInputs.coerceIn(0, inputRow.childCount - 1)).requestFocus()
        }
    }

    private fun toggleInactive() {
        showInactive = !showInactive
        refreshInputs()
        if (showInactive) {
            inactiveRow.getChildAt(0)?.requestFocus()
        } else if (inputRow.childCount > 0) {
            inputRow.getChildAt(inputRow.childCount - 1).requestFocus() // back on the "Not connected" tile
        }
    }

    private fun customLabel(info: TvInputInfo): String? =
        info.loadCustomLabel(this)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun defaultLabel(info: TvInputInfo): String =
        info.loadLabel(this)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: typeName(info)

    private fun typeName(info: TvInputInfo): String = when (info.type) {
        TvInputInfo.TYPE_HDMI -> "HDMI"
        TvInputInfo.TYPE_TUNER -> "Antenna / Cable"
        TvInputInfo.TYPE_COMPOSITE -> "Composite"
        TvInputInfo.TYPE_COMPONENT -> "Component"
        TvInputInfo.TYPE_DISPLAY_PORT -> "DisplayPort"
        TvInputInfo.TYPE_VGA -> "VGA"
        else -> "Input"
    }

    private fun typeOrder(info: TvInputInfo): Int = when (info.type) {
        TvInputInfo.TYPE_HDMI -> 0
        TvInputInfo.TYPE_TUNER -> 1
        else -> 2
    }

    /** "HDMI 10" sorts after "HDMI 2". */
    private fun naturalKey(s: String): String =
        Regex("\\d+").replace(s.lowercase()) { it.value.padStart(4, '0') }

    private fun openInput(info: TvInputInfo, label: String) {
        val uri = if (info.isPassthroughInput) {
            TvContract.buildChannelUriForPassthroughInput(info.id)
        } else {
            TvContract.buildChannelsUriForInput(info.id)
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No activity for $uri")
        } catch (e: SecurityException) {
            Log.w(TAG, "Not allowed to open $uri")
        }

        // Fallback 1: Sony IP control (HDMI only).
        val port = Regex("(\\d+)").find(defaultLabel(info))?.value?.toIntOrNull()
        if (info.type == TvInputInfo.TYPE_HDMI && port != null) {
            val app = applicationContext
            Bg.io.execute {
                val ok = try { BraviaClient(app).switchToHdmi(port); true } catch (e: Exception) { false }
                if (!ok) handler.post { Toast.makeText(app, "Couldn't open $label", Toast.LENGTH_LONG).show() }
            }
            return
        }
        // Fallback 2: open Sony's TV app directly.
        val tvApp = packageManager.getLeanbackLaunchIntentForPackage("com.sony.dtv.tvx")
            ?: packageManager.getLaunchIntentForPackage("com.sony.dtv.tvx")
        if (tvApp != null) startActivity(tvApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        else Toast.makeText(this, "Couldn't open $label", Toast.LENGTH_LONG).show()
    }

    // ---- Utility tiles ----

    private fun buildUtilRow() {
        utilRow.removeAllViews()
        utilRow.addView(makeTile("Art mode", "Show art now", true, 150, 52) {
            startActivity(Intent(this, ArtActivity::class.java))
        })
        utilRow.addView(makeTile("Quiet Frame", "Settings", true, 150, 52) {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        utilRow.addView(makeTile("TV settings", "Picture & sound", true, 150, 52) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, "Settings unavailable", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun makeTile(
        title: String,
        subtitle: String,
        active: Boolean,
        widthDp: Int,
        heightDp: Int,
        onClick: () -> Unit,
    ): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.tile_bg)
            isFocusable = true
            isClickable = true
            setPadding(dp(14), dp(8), dp(14), dp(8))
            alpha = if (active) 1f else 0.55f
            setOnClickListener { onClick() }
            setOnFocusChangeListener { v, hasFocus ->
                val s = if (hasFocus) 1.06f else 1f
                v.animate().scaleX(s).scaleY(s).setDuration(140).start()
                v.elevation = if (hasFocus) dpF(8f) else 0f
            }
        }
        tile.addView(TextView(this).apply {
            text = title
            textSize = if (heightDp >= 70) 16f else 14f
            letterSpacing = 0.02f
            font(Fonts.Weight.REGULAR)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        tile.addView(TextView(this).apply {
            text = subtitle
            textSize = 11f
            letterSpacing = 0.04f
            font(Fonts.Weight.LIGHT)
            setTextColor(0x99FFFFFF.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        tile.layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp)).apply { marginEnd = dp(14) }
        return tile
    }
}
