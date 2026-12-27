package com.quietframe.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.random.Random

/** Runs the app's own catalog code against the catalog files that ship in the APK. */
class CatalogTest {
    private val dir = File("src/main/assets/catalog")
    private val opener = Catalog.Opener { File(dir, it).inputStream() }
    private val base = Catalog.Filter(setOf("paintings"), emptySet(), emptySet(), emptySet(), emptySet(), emptySet(),
        highlightsOnly = false, hideNudity = true, orientation = "wide_square")
    private val everything = base.copy(media = Catalog.MEDIA.map { it.id }.toSet(), hideNudity = false, orientation = "any")

    @Test
    fun everyLineParsesAndNamesAKnownSource() {
        val sources = Sources.ALL.map { it.id }.toSet()
        var lines = 0
        for (m in Catalog.MEDIA) {
            GZIPInputStream(File(dir, "${m.id}.qfc").inputStream()).bufferedReader().useLines { seq ->
                for (line in seq) {
                    if (line.isEmpty()) continue
                    val w = Catalog.parse(line)
                    assertNotNull("Unparseable line in ${m.id}: $line", w)
                    assertTrue("Unknown source ${w!!.src}", w.src in sources)
                    assertTrue("Empty title: $line", w.title.isNotBlank())
                    assertEquals("Line doesn't survive a round trip", w, Catalog.parse(w.toLine()))
                    lines++
                }
            }
        }
        assertEquals(lines, Catalog.count(opener, everything))
        assertTrue("Catalog looks too small: $lines", lines > 100_000)
    }

    @Test
    fun everyCollectionHasPlentyToShow() {
        for (preset in Catalog.PRESETS) {
            if (preset.id == "custom") continue
            val n = Catalog.count(opener, preset.apply(base))
            println("%-34s %,d".format(preset.label, n))
            assertTrue("${preset.label} matches only $n works", n >= 300)
        }
    }

    @Test
    fun everyCategoryIsUsed() {
        for (o in Catalog.SUBJECTS) assertTrue(o.label, Catalog.count(opener, everything.copy(subjects = setOf(o.id))) >= 200)
        for (o in Catalog.STYLES) assertTrue(o.label, Catalog.count(opener, everything.copy(styles = setOf(o.id))) >= 200)
        for (o in Catalog.REGIONS) assertTrue(o.label, Catalog.count(opener, everything.copy(regions = setOf(o.id))) >= 200)
        for (o in Catalog.ERAS) assertTrue(o.label, Catalog.count(opener, everything.copy(eras = setOf(o.id))) >= 200)
        for (s in Sources.ALL) assertTrue(s.name, Catalog.count(opener, everything.copy(museums = setOf(s.id))) >= 200)
    }

    @Test
    fun samplingRespectsFiltersAndExclusions() {
        val filter = base.copy(media = setOf("paintings", "prints"), subjects = setOf("landscape"))
        val first = Catalog.sample(opener, filter, 120, emptySet(), Random(1))
        assertEquals(120, first.size)
        assertEquals(120, first.map { it.id }.toSet().size)
        assertTrue(first.all { filter.matches(it) })
        assertTrue(first.none { it.bits and Catalog.NUDE != 0 })
        assertTrue(first.all { it.aspect == 0f || it.aspect >= 0.9f })
        val ids = first.map { it.id }.toSet()
        val second = Catalog.sample(opener, filter, 120, ids, Random(2))
        assertTrue(second.none { it.id in ids })
    }

    @Test
    fun noSingleMuseumCrowdsOutTheRest() {
        val picks = Catalog.sample(opener, base, 300, emptySet(), Random(3))
        assertEquals(300, picks.size)
        val shares = picks.groupingBy { it.src }.eachCount()
        println(shares.entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" })
        assertTrue("Only ${shares.size} museums in 300 picks", shares.size >= 7)
        assertTrue("One museum has ${shares.values.max()} of 300", shares.values.max() <= 150)
    }

    @Test
    fun aSmallResultIsReturnedWhole() {
        val narrow = everything.copy(museums = setOf("rijks"), styles = setOf("ukiyo_e"))
        val n = Catalog.count(opener, narrow)
        assertEquals(n.coerceAtMost(50), Catalog.sample(opener, narrow, 50, emptySet()).size)
    }

    @Test
    fun imageAddressesAreFormedForEverySource() {
        for (s in Sources.ALL) {
            if (s.id == "met") continue // asks the museum's API
            val w = Work(s.id, "abc-123", 1.5f, 1900, 0, "T", "A", "1900")
            val urls = Sources.imageUrls(w) { error("no network in tests") }
            assertTrue(s.id, urls.isNotEmpty() && urls.all { it.startsWith("https://") })
        }
        // File names with spaces and accents must be escaped.
        for (src in listOf("wc", "walters", "si", "cma")) {
            val urls = Sources.imageUrls(Work(src, "Zürich view (1900) a b.jpg", 0f, null, 0, "T", "", "")) { "" }
            assertTrue(src, urls.all { ' ' !in it && 'ü' !in it })
        }
    }
}
