package com.quietframe.launcher

import android.content.Context
import android.graphics.Typeface
import android.widget.TextView

/**
 * App typography: Jost (SIL Open Font License), one variable font file in assets/fonts.
 *
 * To use a typeface of your own, put four files in app/src/main/res/font named
 * custom_extralight, custom_light, custom_regular and custom_bold (.ttf or .otf) and rebuild.
 * That folder is git-ignored so licensed fonts can't be committed by accident.
 */
object Fonts {
    enum class Weight(val custom: String, val wght: Int, val fallback: String) {
        EXTRA_LIGHT("custom_extralight", 200, "sans-serif-thin"),
        LIGHT("custom_light", 300, "sans-serif-light"),
        REGULAR("custom_regular", 400, "sans-serif"),
        BOLD("custom_bold", 600, "sans-serif-medium"),
    }

    private val cache = HashMap<Weight, Typeface>()

    fun get(context: Context, weight: Weight): Typeface = synchronized(cache) {
        cache.getOrPut(weight) {
            val app = context.applicationContext
            val res = app.resources
            @Suppress("DiscouragedApi")
            val id = res.getIdentifier(weight.custom, "font", app.packageName)
            val custom = if (id != 0) runCatching { res.getFont(id) }.getOrNull() else null
            custom
                ?: runCatching {
                    Typeface.Builder(app.assets, "fonts/Jost.ttf")
                        .setFontVariationSettings("'wght' ${weight.wght}")
                        .build()
                }.getOrNull()
                ?: Typeface.create(weight.fallback, Typeface.NORMAL)
        }
    }

    fun extraLight(c: Context) = get(c, Weight.EXTRA_LIGHT)
    fun light(c: Context) = get(c, Weight.LIGHT)
    fun regular(c: Context) = get(c, Weight.REGULAR)
    fun bold(c: Context) = get(c, Weight.BOLD)
}

fun TextView.font(weight: Fonts.Weight) {
    typeface = Fonts.get(context, weight)
}
