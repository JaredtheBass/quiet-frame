package com.quietframe.launcher

import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * The open-access collections the catalog draws on, and how to turn a catalog entry into an
 * image URL sized for a TV. Ids match the `src` column written by tools/catalog.
 */
object Sources {
    /** [pauseMs] is the wait before each download from that host, to stay a polite guest. */
    class Source(val id: String, val name: String, val pauseMs: Long)

    val ALL = listOf(
        Source("met", "The Metropolitan Museum of Art", 400),
        Source("nga", "National Gallery of Art, Washington", 400),
        Source("aic", "Art Institute of Chicago", 1000),
        Source("cma", "Cleveland Museum of Art", 400),
        Source("si", "Smithsonian Institution", 400),
        Source("rijks", "Rijksmuseum", 400),
        Source("fng", "Finnish National Gallery", 400),
        Source("walters", "The Walters Art Museum", 400),
        Source("wc", "Wikimedia Commons", 3000),
    )
    private val byId = ALL.associateBy { it.id }

    fun credit(id: String): String = byId[id]?.name ?: ""
    fun pauseMs(id: String): Long = byId[id]?.pauseMs ?: 500

    private const val MET_API = "https://collectionapi.metmuseum.org/public/collection/v1"

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * Image URLs to try in order, about 1920 px on the long side where the host can resize.
     * The Met's files move, so its API is asked ([getString]) for the current address; an empty
     * list means the work can't be shown (withdrawn, no image, or no longer public domain).
     */
    fun imageUrls(work: Work, getString: (String) -> String): List<String> {
        val key = work.key
        return when (work.src) {
            "met" -> {
                val obj = JSONObject(getString("$MET_API/objects/$key"))
                if (!obj.optBoolean("isPublicDomain", false)) emptyList()
                else listOf(obj.optString("primaryImage")).filter { it.isNotEmpty() }
            }
            "nga" -> listOf("https://api.nga.gov/iiif/$key/full/!1920,1920/0/default.jpg")
            "aic" -> listOf("https://www.artic.edu/iiif/2/$key/full/1686,/0/default.jpg")
            "cma" -> listOf("https://openaccess-cdn.clevelandart.org/${enc(key)}/${enc(key)}_print.jpg")
            "si" -> listOf("https://ids.si.edu/ids/deliveryService?id=${enc(key)}&max=1920")
            "rijks" -> listOf("https://iiif.micr.io/$key/full/1920,/0/default.jpg")
            "fng" -> listOf(
                "https://kokoelma.kansallisgalleria.fi/media-assets/1/jpg/2000/$key.jpg",
                "https://kokoelma.kansallisgalleria.fi/media-assets/1/jpg/1000/$key.jpg",
            )
            "walters" -> listOf("https://art.thewalters.org/images/art/${enc(key)}")
            "wc" -> {
                // The key is "<thumbnail width>|<file name>". Commons files live under the first
                // hex digits of the MD5 of their name. Only ready-made thumbnails are requested:
                // they are light, cached on Wikimedia's side, and originals are throttled.
                val cut = key.indexOf('|')
                val width = if (cut > 0) key.substring(0, cut) else "1920"
                val file = key.substring(cut + 1)
                val h = md5(file)
                val name = enc(file)
                val base = "https://upload.wikimedia.org/wikipedia/commons/thumb/${h.substring(0, 1)}/${h.substring(0, 2)}/$name"
                if (file.endsWith(".tif", true) || file.endsWith(".tiff", true)) listOf("$base/lossy-page1-${width}px-$name.jpg")
                else listOf("$base/${width}px-$name")
            }
            else -> emptyList()
        }
    }
}
