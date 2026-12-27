package com.quietframe.launcher

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt
import kotlin.random.Random

/** One public-domain artwork from the bundled catalog. */
data class Work(
    val src: String,
    val key: String,
    /** Width ÷ height, or 0 when the museum doesn't say. */
    val aspect: Float,
    val year: Int?,
    val bits: Int,
    val title: String,
    val artist: String,
    val date: String,
) {
    val id: String get() = "$src:$key"

    fun caption(): String {
        val t = if (title.length > 72) title.take(70).trimEnd() + "…" else title
        val who = listOf(artist, date).filter { it.isNotBlank() }.joinToString(", ")
        return listOf(if (who.isEmpty()) t else "$t — $who", Sources.credit(src)).joinToString(" · ")
    }

    fun toLine(): String = listOf(src, key, (aspect * 100).roundToInt(), year ?: "", bits.toString(16), title, artist, date).joinToString("\t")
}

/**
 * The art catalog: every public-domain work harvested by tools/catalog, shipped in
 * assets/catalog as one gzip TSV per medium. Nothing here keeps the catalog in memory:
 * it is streamed each time a new set of works is picked.
 */
object Catalog {
    private const val TAG = "QF/Catalog"

    data class Option(val id: String, val label: String, val bit: Int = 0)

    val MEDIA = listOf(
        Option("paintings", "Paintings"),
        Option("drawings", "Drawings & watercolors"),
        Option("prints", "Prints"),
        Option("photographs", "Photographs"),
        Option("textiles", "Textiles & wallpapers"),
        Option("manuscripts", "Manuscripts & calligraphy"),
    )

    // Bit positions are the catalog format: keep in step with TAGS in tools/catalog/lib.mjs.
    val SUBJECTS = listOf(
        Option("landscape", "Landscapes", 1 shl 0),
        Option("seascape", "Seascapes & ships", 1 shl 1),
        Option("city", "Cities & architecture", 1 shl 2),
        Option("portrait", "Portraits", 1 shl 3),
        Option("still_life", "Still lifes", 1 shl 4),
        Option("flowers", "Flowers & plants", 1 shl 5),
        Option("animals", "Animals & birds", 1 shl 6),
        Option("religious", "Religious", 1 shl 7),
        Option("myth_history", "Mythology & history", 1 shl 8),
        Option("daily_life", "Everyday life", 1 shl 9),
        Option("abstract", "Abstract & pattern", 1 shl 10),
        Option("winter", "Winter & snow", 1 shl 12),
        Option("night", "Night, dusk & dawn", 1 shl 13),
        Option("maps", "Maps & bird's-eye views", 1 shl 14),
    )
    const val NUDE = 1 shl 11
    val STYLES = listOf(
        Option("impressionism", "Impressionism & Post-Impressionism", 1 shl 15),
        Option("renaissance", "Renaissance", 1 shl 16),
        Option("baroque", "Baroque & Dutch Golden Age", 1 shl 17),
        Option("romantic_realism", "Romanticism & Realism", 1 shl 18),
        Option("rococo_neoclassical", "Rococo & Neoclassical", 1 shl 19),
        Option("modern", "Modern (Cubism, Expressionism, abstraction)", 1 shl 20),
        Option("nouveau_symbolism", "Art Nouveau & Symbolism", 1 shl 21),
        Option("ukiyo_e", "Japanese woodblock (ukiyo-e)", 1 shl 22),
    )
    val REGIONS = listOf(
        Option("europe", "Europe", 1 shl 23),
        Option("north_america", "United States & Canada", 1 shl 24),
        Option("japan", "Japan", 1 shl 25),
        Option("china_korea", "China & Korea", 1 shl 26),
        Option("south_asia", "India, Himalayas & Southeast Asia", 1 shl 27),
        Option("islamic_world", "Persia & the Islamic world", 1 shl 28),
        Option("africa_oceania_americas", "Africa, Oceania & the Americas", 1 shl 29),
    )
    const val HIGHLIGHT = 1 shl 30

    val ERAS = listOf(
        Option("pre1400", "Before 1400"),
        Option("1400", "1400s–1500s"),
        Option("1600", "1600s–1700s"),
        Option("1800", "1800s"),
        Option("1900", "1900 onward"),
    )
    private fun eraOf(year: Int): String = when {
        year < 1400 -> "pre1400"
        year < 1600 -> "1400"
        year < 1800 -> "1600"
        year < 1900 -> "1800"
        else -> "1900"
    }

    val ORIENTATIONS = listOf(
        "wide" to "Landscape only",
        "wide_square" to "Landscape & square",
        "any" to "Any shape",
    )

    data class Filter(
        val media: Set<String>,
        val subjects: Set<String>,
        val styles: Set<String>,
        val regions: Set<String>,
        val eras: Set<String>,
        val museums: Set<String>,
        val highlightsOnly: Boolean,
        val hideNudity: Boolean,
        val orientation: String,
    ) {
        private fun mask(options: List<Option>, chosen: Set<String>) = options.filter { it.id in chosen }.fold(0) { m, o -> m or o.bit }
        val subjectMask = mask(SUBJECTS, subjects)
        val styleMask = mask(STYLES, styles)
        val regionMask = mask(REGIONS, regions)

        fun aspectOk(aspect: Float): Boolean = when (orientation) {
            "wide" -> aspect >= 1.15f
            "wide_square" -> aspect >= 0.9f
            else -> true
        }

        fun matches(w: Work): Boolean =
            matches(w.bits, (w.aspect * 100).roundToInt(), w.year ?: NO_YEAR) && (museums.isEmpty() || w.src in museums)

        /** Everything except the museum test, on raw catalog fields ([aspect100] 0 = unknown shape). */
        fun matches(bits: Int, aspect100: Int, year: Int): Boolean {
            if (highlightsOnly && bits and HIGHLIGHT == 0) return false
            if (hideNudity && bits and NUDE != 0) return false
            if (subjectMask != 0 && bits and subjectMask == 0) return false
            if (styleMask != 0 && bits and styleMask == 0) return false
            if (regionMask != 0 && bits and regionMask == 0) return false
            if (eras.isNotEmpty() && (year == NO_YEAR || eraOf(year) !in eras)) return false
            // Works of unknown shape pass here; the downloaded image is measured before it is kept.
            if (aspect100 > 0 && !aspectOk(aspect100 / 100f)) return false
            return true
        }

        fun signature(): String = listOf(media, subjects, styles, regions, eras, museums).joinToString("/") { it.sorted().joinToString(",") } +
            "/$highlightsOnly/$hideNudity/$orientation"
    }

    /** Ready-made collections. "custom" means: whatever the detailed rows say. */
    data class Preset(val id: String, val label: String, val apply: (Filter) -> Filter)

    private val P = setOf("paintings")
    private val PD = setOf("paintings", "drawings")

    /** A collection: fixed choices, keeping the owner's nudity and picture-shape settings. */
    private fun preset(
        id: String,
        label: String,
        media: Set<String> = P,
        subjects: Set<String> = emptySet(),
        styles: Set<String> = emptySet(),
        regions: Set<String> = emptySet(),
        highlights: Boolean = false,
        anyShape: Boolean = false,
    ) = Preset(id, label) { mine ->
        Filter(media, subjects, styles, regions, emptySet(), emptySet(), highlights, mine.hideNudity,
            if (anyShape) "any" else mine.orientation)
    }

    val PRESETS = listOf(
        preset("masterpieces", "Masterpieces", highlights = true),
        preset("paintings", "All paintings"),
        // By subject
        preset("landscapes", "Landscapes & nature", PD, subjects = setOf("landscape", "seascape", "flowers", "animals")),
        preset("seascapes", "Seascapes & ships", PD, subjects = setOf("seascape")),
        preset("cities", "Cities & architecture", PD, subjects = setOf("city")),
        preset("still_flowers", "Still lifes & flowers", PD, subjects = setOf("still_life", "flowers")),
        preset("animals", "Animals & birds", PD, subjects = setOf("animals")),
        preset("portraits", "Portraits", subjects = setOf("portrait")),
        preset("daily_life", "Scenes of everyday life", subjects = setOf("daily_life")),
        preset("winter", "Winter & snow", setOf("paintings", "drawings", "prints"), subjects = setOf("winter")),
        preset("night", "Night, dusk & dawn", PD, subjects = setOf("night")),
        preset("religious", "Religious art", subjects = setOf("religious")),
        preset("myth", "Mythology & history", subjects = setOf("myth_history")),
        // By style
        preset("impressionism", "Impressionism", styles = setOf("impressionism")),
        preset("old_masters", "Old Masters", styles = setOf("renaissance", "baroque", "rococo_neoclassical")),
        preset("renaissance", "Renaissance", styles = setOf("renaissance")),
        preset("dutch", "Baroque & Dutch Golden Age", styles = setOf("baroque")),
        preset("romantic", "Romanticism & Realism", styles = setOf("romantic_realism")),
        preset("nouveau", "Art Nouveau & Symbolism", setOf("paintings", "drawings", "prints"), styles = setOf("nouveau_symbolism")),
        preset("modern", "Abstract & modern", setOf("paintings", "drawings", "prints"), styles = setOf("modern")),
        // By place
        preset("american", "American art", regions = setOf("north_america")),
        preset("ukiyo_e", "Japanese prints", setOf("prints"), styles = setOf("ukiyo_e")),
        preset("east_asia", "East Asian painting", regions = setOf("japan", "china_korea")),
        preset("south_asia", "Indian & Himalayan painting", setOf("paintings", "drawings", "manuscripts"), regions = setOf("south_asia"), anyShape = true),
        preset("islamic", "Persian & Islamic art", setOf("paintings", "drawings", "manuscripts", "textiles"), regions = setOf("islamic_world"), anyShape = true),
        // By kind
        preset("botanical", "Botanical & natural history", setOf("drawings", "prints"), subjects = setOf("flowers", "animals")),
        preset("maps", "Maps & city views", setOf("prints", "drawings"), subjects = setOf("maps", "city")),
        preset("photographs", "Early photography", setOf("photographs")),
        preset("patterns", "Patterns, textiles & wallpapers", setOf("textiles")),
        preset("manuscripts", "Illuminated manuscripts", setOf("manuscripts"), anyShape = true),
        preset("everything", "Everything", MEDIA.map { it.id }.toSet()),
        Preset("custom", "Custom (use the rows below)") { it },
    )

    fun parse(line: String): Work? {
        val f = line.split('\t')
        if (f.size < 8) return null
        return try {
            Work(f[0], f[1], (f[2].toIntOrNull() ?: 0) / 100f, f[3].toIntOrNull(), f[4].toLong(16).toInt(), f[5], f[6], f[7])
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** Opens a catalog file by name. The app reads from its assets; tests read from disk. */
    fun interface Opener {
        fun open(name: String): InputStream
    }

    private fun assets(context: Context) = Opener { context.assets.open("catalog/$it") }

    private const val NO_YEAR = Int.MIN_VALUE

    /** Reads a whole number from part of a line without allocating; [NO_YEAR] if empty or malformed. */
    private fun number(s: String, from: Int, to: Int, radix: Int): Int {
        if (from >= to) return NO_YEAR
        var i = from
        val negative = s[i] == '-'
        if (negative) i++
        var v = 0L
        while (i < to) {
            val d = Character.digit(s[i], radix)
            if (d < 0) return NO_YEAR
            v = v * radix + d
            i++
        }
        return (if (negative) -v else v).toInt()
    }

    /**
     * Streams one medium's file and hands over the works that pass [filter]. A TV's processor is
     * slow and the files are long, so lines are tested on their numeric fields first and only
     * the ones that pass are split into a [Work].
     */
    private inline fun scan(opener: Opener, medium: String, filter: Filter, each: (Work) -> Unit) {
        try {
            opener.open("$medium.qfc").use { raw ->
                BufferedReader(InputStreamReader(GZIPInputStream(raw, 1 shl 16), Charsets.UTF_8), 1 shl 16).useLines { lines ->
                    for (line in lines) {
                        val t1 = line.indexOf('\t')
                        val t2 = line.indexOf('\t', t1 + 1)
                        val t3 = line.indexOf('\t', t2 + 1)
                        val t4 = line.indexOf('\t', t3 + 1)
                        val t5 = line.indexOf('\t', t4 + 1)
                        if (t1 < 0 || t2 < 0 || t3 < 0 || t4 < 0 || t5 < 0) continue
                        val bits = number(line, t4 + 1, t5, 16)
                        val aspect = number(line, t2 + 1, t3, 10)
                        if (bits == NO_YEAR || aspect == NO_YEAR) continue
                        if (!filter.matches(bits, aspect, number(line, t3 + 1, t4, 10))) continue
                        if (filter.museums.isNotEmpty() && line.substring(0, t1) !in filter.museums) continue
                        parse(line)?.let(each)
                    }
                }
            }
        } catch (e: java.io.IOException) {
            Log.w(TAG, "Catalog file for $medium unavailable: ${e.message}")
        }
    }

    /** A fixed-size uniform random sample of everything offered to it. */
    private class Reservoir(private val size: Int) {
        val items = ArrayList<Work>(minOf(size, 256))
        var seen = 0
        fun offer(w: Work, random: Random) {
            seen++
            if (items.size < size) items.add(w)
            else {
                val j = random.nextInt(seen)
                if (j < size) items[j] = w
            }
        }
    }

    /**
     * Picks up to [n] random matching works, skipping ids in [exclude].
     *
     * Plain random picks would mirror the catalog's bulk: mostly prints, and mostly whichever
     * source lists the most. So each kind of art gets an equal share, and within a kind each
     * museum's share grows with the square root of how many matching works it has — the big
     * collections still lead, but every museum shows up.
     */
    fun sample(context: Context, filter: Filter, n: Int, exclude: Set<String>, random: Random = Random.Default): List<Work> =
        sample(assets(context), filter, n, exclude, random)

    fun sample(opener: Opener, filter: Filter, n: Int, exclude: Set<String>, random: Random = Random.Default): List<Work> {
        val media = MEDIA.map { it.id }.filter { it in filter.media }
        if (media.isEmpty() || n <= 0) return emptyList()
        val each = (n + media.size - 1) / media.size
        val picks = ArrayList<Work>()
        val spare = ArrayList<Work>()
        for (m in media) {
            val bySource = LinkedHashMap<String, Reservoir>()
            scan(opener, m, filter) { w ->
                if (w.id in exclude) return@scan
                bySource.getOrPut(w.src) { Reservoir(n) }.offer(w, random)
            }
            val pools = bySource.values.filter { it.items.isNotEmpty() }.onEach { it.items.shuffle(random) }
            val weights = pools.map { kotlin.math.sqrt(it.seen.toDouble()) }.toDoubleArray()
            var taken = 0
            while (taken < each) {
                // Weighted draw among the museums that still have something to give.
                var total = 0.0
                for (i in pools.indices) if (pools[i].items.isNotEmpty()) total += weights[i]
                if (total <= 0.0) break
                var r = random.nextDouble() * total
                var chosen = -1
                for (i in pools.indices) {
                    if (pools[i].items.isEmpty()) continue
                    chosen = i
                    r -= weights[i]
                    if (r < 0) break
                }
                picks.add(pools[chosen].items.removeAt(pools[chosen].items.size - 1))
                taken++
            }
            pools.forEach { spare.addAll(it.items) }
        }
        // A kind of art with few matches leaves room: fill it from what the others had left.
        spare.shuffle(random)
        picks.addAll(spare.take((n - picks.size).coerceAtLeast(0)))
        picks.shuffle(random)
        return picks.take(n)
    }

    /** How many works match. Streams the selected catalog files (a second or two on a TV). */
    fun count(context: Context, filter: Filter): Int = count(assets(context), filter)

    fun count(opener: Opener, filter: Filter): Int {
        var n = 0
        for (m in MEDIA) if (m.id in filter.media) scan(opener, m.id, filter) { n++ }
        return n
    }

    /** Catalog summary written by the builder: totals, per-museum counts, date. */
    fun index(context: Context): JSONObject? = try {
        JSONObject(context.assets.open("catalog/index.json").bufferedReader().use { it.readText() })
    } catch (e: Exception) {
        null
    }
}
