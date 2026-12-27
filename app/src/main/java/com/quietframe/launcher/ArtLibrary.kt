package com.quietframe.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/** Something art mode can show. [work] is set for museum pieces, null for the owner's own images. */
data class ArtItem(val file: File, val caption: String, val work: Work? = null)

/**
 * Art sources:
 *  - Museum art: a rotating set of public-domain works picked from the bundled [Catalog]
 *    according to the choices in settings. The TV downloads each image straight from the
 *    museum that holds it, keeps a copy scaled to the screen, and swaps part of the set for
 *    new works every so often. Favorites are kept; hidden works never come back.
 *  - Mine: any .jpg/.png/.webp in the app's "art" folder (tools/push-art.ps1 copies them there).
 */
class ArtLibrary(context: Context) {
    private val app = context.applicationContext
    private val prefs = Prefs(app)

    val libraryDir: File = File(app.filesDir, "library").apply { mkdirs() }

    /** /sdcard/Android/data/com.quietframe.launcher/files */
    val externalRoot: File get() = app.getExternalFilesDir(null) ?: app.filesDir

    val userDir: File get() = (app.getExternalFilesDir("art") ?: File(app.filesDir, "art")).apply { mkdirs() }

    fun splashFile(): File? = listOf("splash.jpg", "splash.jpeg", "splash.png", "splash.webp")
        .map { File(externalRoot, it) }
        .firstOrNull { it.isFile }

    private fun fileFor(w: Work) = File(libraryDir, "${w.src}_${Sources.md5(w.key).take(16)}.jpg")

    // ---- What's on the TV ----

    private fun state(): State = synchronized(lock) {
        shared ?: State(libraryDir).also { it.load(); shared = it }
    }

    /** Downloaded museum works that fit the current choices, plus favorites. */
    fun museumItems(): List<ArtItem> {
        val filter = prefs.artFilter()
        val st = state()
        val (fits, rest) = synchronized(lock) {
            st.works.values.filter { fileFor(it).isFile }.partition { it.id in st.favorites || filter.matches(it) }
        }
        // Right after the choices change nothing fits yet: keep showing the old set meanwhile.
        return (if (fits.isEmpty()) rest else fits).map { ArtItem(fileFor(it), it.caption(), it) }
    }

    fun userItems(): List<ArtItem> {
        val files = userDir.listFiles() ?: return emptyList()
        return files.filter { it.isFile && it.extension.lowercase() in IMAGE_EXT }
            .sortedBy { it.name.lowercase() }
            .map { ArtItem(it, it.nameWithoutExtension.replace('_', ' ').replace('-', ' ')) }
    }

    /** Items for the chosen source. Falls back to whatever exists if that source is empty. */
    fun items(): List<ArtItem> = itemsWithNote().first

    /** Same as [items], plus a short description of what's playing (and why, if it fell back). */
    fun itemsWithNote(): Pair<List<ArtItem>, String> {
        val museum = museumItems()
        val mine = userItems()
        val name = prefs.collectionLabel()
        val (chosen, label) = when (prefs.artSource) {
            "curated" -> museum to "$name (${museum.size})"
            "mine" -> mine to "My art (${mine.size})"
            else -> (museum + mine) to "$name + my art (${museum.size + mine.size})"
        }
        if (chosen.isEmpty() && (museum.isNotEmpty() || mine.isNotEmpty())) {
            val fallback = museum + mine
            val why = if (prefs.artSource == "mine") "No images in My art yet" else "Museum art not downloaded yet"
            return fallback to "$why — showing everything available (${fallback.size})"
        }
        return chosen to label
    }

    fun isFavorite(work: Work): Boolean = synchronized(lock) { work.id in state().favorites }

    /** Favorites stay on the TV through every refresh and show whatever the filters say. */
    fun setFavorite(work: Work, favorite: Boolean) {
        val st = state()
        synchronized(lock) {
            if (favorite) st.favorites.add(work.id) else st.favorites.remove(work.id)
            st.saveIds("favorites.txt", st.favorites)
        }
    }

    /** Removes a work for good: it is deleted and never picked again. */
    fun hide(work: Work) {
        val st = state()
        synchronized(lock) {
            st.hidden.add(work.id)
            st.favorites.remove(work.id)
            st.works.remove(work.id)
            fileFor(work).delete()
            st.saveIds("hidden.txt", st.hidden)
            st.saveIds("favorites.txt", st.favorites)
            st.saveWorks()
        }
    }

    fun favoriteCount(): Int = synchronized(lock) { state().favorites.size }
    fun hiddenCount(): Int = synchronized(lock) { state().hidden.size }

    fun clearHidden() {
        val st = state()
        synchronized(lock) { st.hidden.clear(); st.saveIds("hidden.txt", st.hidden) }
    }

    /** Asks for a whole new set: each new download pushes out one of the current works. */
    fun requestFreshSet() {
        prefs.rotateBudget = prefs.librarySize
        prefs.lastRotate = System.currentTimeMillis()
    }

    /** One line for the settings screen. */
    fun status(): String {
        val filter = prefs.artFilter()
        val st = state()
        val (have, favs) = synchronized(lock) {
            st.works.values.count { it.id !in st.favorites && filter.matches(it) } to st.favorites.size
        }
        val parts = mutableListOf("$have of ${prefs.librarySize} on this TV")
        if (favs > 0) parts += "$favs kept as favorites"
        if (isSyncing) parts += "downloading…"
        else if (lastNote.isNotEmpty()) parts += lastNote
        return parts.joinToString(" · ")
    }

    // ---- Keeping the set filled and fresh ----

    private enum class Result { OK, REJECT, RETRY }

    /**
     * Fills the library up to its size, and when a refresh is due swaps part of it for new
     * works. Blocking; one run at a time. Returns how many works were added.
     */
    fun sync(onProgress: (() -> Unit)? = null): Int {
        if (!syncing.compareAndSet(false, true)) return 0
        var added = 0
        try {
            File(app.filesDir, "curated").deleteRecursively() // art cache of versions before 2.0
            // Start over whenever the choices change while downloading.
            while (syncPass(onProgress) { added++ }) Unit
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed: ${e.message}")
        } finally {
            syncing.set(false)
            lastAttempt = SystemClock.elapsedRealtime()
        }
        return added
    }

    /** One run under one set of choices. True if they changed part-way and it should run again. */
    private fun syncPass(onProgress: (() -> Unit)?, onAdded: () -> Unit): Boolean {
        if (prefs.artSource == "mine") return false
        val filter = prefs.artFilter()
        val sig = filter.signature()
        val target = prefs.librarySize
        val st = state()
        synchronized(lock) {
            if (st.works.values.removeAll { !fileFor(it).isFile }) st.saveWorks()
            if (prefs.librarySig != sig) {
                // New choices: forget picks made under the old ones.
                st.queue.clear()
                st.saveQueue()
                prefs.librarySig = sig
                prefs.rotateBudget = 0
                exhaustedSig = ""
            }
        }
        val now = System.currentTimeMillis()
        val days = prefs.rotateDays
        if (prefs.lastRotate == 0L) prefs.lastRotate = now
        else if (days > 0 && now - prefs.lastRotate >= days * 86_400_000L) {
            prefs.rotateBudget = max(1, target / 3)
            prefs.lastRotate = now
        }
        lastNote = ""
        var failures = 0
        var attempts = 0
        var changed = false
        while (failures < 3) {
            if (prefs.artSource == "mine") break
            if (prefs.artFilter().signature() != sig || prefs.librarySize != target) {
                changed = true
                break
            }
            val budget = prefs.rotateBudget
            val have = synchronized(lock) { st.works.values.count { it.id !in st.favorites && filter.matches(it) } }
            val need = max(0, target - have) + budget
            if (need <= 0) break
            if (libraryDir.usableSpace < MIN_FREE_SPACE) {
                lastNote = "the TV's storage is nearly full"
                break
            }
            // A backstop against going round forever if a museum starts refusing everything.
            if (++attempts > target * 4 + 100) {
                lastNote = "many works couldn't be fetched — will try again"
                break
            }
            val work = nextPick(st, filter, need)
            if (work == null) {
                if (have < target) lastNote = "only $have works match these choices"
                prefs.rotateBudget = 0
                break
            }
            when (download(work, filter)) {
                Result.OK -> {
                    failures = 0
                    onAdded()
                    synchronized(lock) {
                        st.works[work.id] = work
                        if (budget > 0) prefs.rotateBudget = budget - 1
                        trim(st, filter, target)
                        st.saveWorks()
                    }
                    onProgress?.invoke()
                }
                Result.REJECT -> Unit
                Result.RETRY -> {
                    // Probably the connection, not the work: put it back for another day.
                    failures++
                    synchronized(lock) { st.queue.addLast(work); st.saveQueue() }
                }
            }
        }
        if (failures >= 3) lastNote = "couldn't reach the museums — will try again"
        if (!changed) synchronized(lock) { trim(st, filter, target); st.saveWorks() }
        return changed
    }

    /** Next work to fetch: from the saved queue, refilled with random catalog picks when empty. */
    private fun nextPick(st: State, filter: Catalog.Filter, need: Int): Work? {
        repeat(2) {
            synchronized(lock) {
                while (st.queue.isNotEmpty()) {
                    val w = st.queue.removeFirst()
                    if (w.id !in st.works && w.id !in st.hidden && w.id !in st.skipped && filter.matches(w)) {
                        st.saveQueue()
                        return w
                    }
                }
            }
            val sig = filter.signature()
            if (exhaustedSig == sig) return null
            val exclude = synchronized(lock) {
                HashSet<String>(st.works.keys).apply {
                    addAll(st.hidden)
                    // Works skipped only for their shape are welcome again once that shape is.
                    st.skipped.forEach { (id, aspect) -> if (aspect == 0 || !filter.aspectOk(aspect / 100f)) add(id) }
                }
            }
            val picks = Catalog.sample(app, filter, min(need + need / 3 + 5, 400), exclude)
            if (picks.isEmpty()) {
                exhaustedSig = sig
                return null
            }
            synchronized(lock) { st.queue.addAll(picks); st.saveQueue() }
        }
        return null
    }

    /** Drops works the current choices no longer cover, then the oldest ones beyond [target]. */
    private fun trim(st: State, filter: Catalog.Filter, target: Int) {
        val rotating = st.works.values.filter { it.id !in st.favorites }
        val (fits, rest) = rotating.partition { filter.matches(it) }
        if (fits.size >= min(target, 12)) rest.forEach { fileFor(it).delete(); st.works.remove(it.id) }
        if (fits.size > target) {
            fits.sortedBy { fileFor(it).lastModified() }.take(fits.size - target).forEach {
                fileFor(it).delete()
                st.works.remove(it.id)
            }
        }
    }

    private fun skip(work: Work, aspect: Int) {
        val st = state()
        synchronized(lock) {
            st.skipped[work.id] = aspect
            st.saveSkipped()
        }
    }

    private fun download(work: Work, filter: Catalog.Filter): Result {
        val urls = try {
            Sources.imageUrls(work, ::httpGetString)
        } catch (e: HttpStatusException) {
            if (e.code == 429 || e.code >= 500) return Result.RETRY
            emptyList()
        } catch (e: IOException) {
            return Result.RETRY
        } catch (e: Exception) {
            emptyList()
        }
        if (urls.isEmpty()) {
            skip(work, 0)
            return Result.REJECT
        }
        val out = fileFor(work)
        val raw = File(libraryDir, "${out.nameWithoutExtension}.download")
        val tmp = File(libraryDir, "${out.nameWithoutExtension}.tmp")
        try {
            Thread.sleep(Sources.pauseMs(work.src))
            var fetched = false
            for (u in urls) {
                when (fetch(u, raw)) {
                    Result.OK -> fetched = true
                    Result.RETRY -> return Result.RETRY
                    Result.REJECT -> Unit
                }
                if (fetched) break
            }
            if (!fetched) {
                skip(work, 0)
                return Result.REJECT
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(raw.path, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0 || max(w, h) < MIN_LONG_SIDE) {
                Log.i(TAG, "${work.id}: image unreadable or too small (${w}x$h)")
                skip(work, 0)
                return Result.REJECT
            }
            // The catalog's shape comes from the object's measurements (often with frame or
            // sheet); the image itself has the last word, with a little leeway.
            val aspect = w.toFloat() / h
            if (!filter.aspectOk(aspect * 1.06f)) {
                skip(work, max(1, (aspect * 100).toInt()))
                return Result.REJECT
            }
            val bmp = decode(raw, 1920, 1080)
            if (bmp == null) {
                skip(work, 0)
                return Result.REJECT
            }
            FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bmp.recycle()
            return if (tmp.renameTo(out)) Result.OK else Result.REJECT
        } catch (e: IOException) {
            return Result.RETRY
        } finally {
            raw.delete()
            tmp.delete()
        }
    }

    /** GET into [dest]. On HTTP 429/503 waits and tries again. */
    private fun fetch(url: String, dest: File): Result {
        var wait = 20_000L
        repeat(3) {
            try {
                httpGetToFile(url, dest)
                return Result.OK
            } catch (e: HttpStatusException) {
                if (e.code == 429 || e.code == 503) {
                    // Wait as long as the server asks (within reason), or longer each time.
                    val pause = maxOf(wait, minOf(e.retryAfterSeconds * 1000L, 120_000L))
                    Log.i(TAG, "Rate limited (${e.code}); waiting ${pause / 1000}s")
                    Thread.sleep(pause)
                    wait *= 2
                } else {
                    Log.i(TAG, "HTTP ${e.code} for $url")
                    return if (e.code >= 500) Result.RETRY else Result.REJECT
                }
            } catch (e: TooLargeException) {
                return Result.REJECT
            } catch (e: IOException) {
                Log.i(TAG, "Network: ${e.message}")
                return Result.RETRY
            }
        }
        return Result.RETRY
    }

    /** Everything the library remembers, as small text files beside the images. */
    private class State(private val dir: File) {
        val works = LinkedHashMap<String, Work>()
        val queue = ArrayDeque<Work>()
        val favorites = HashSet<String>()
        val hidden = HashSet<String>()
        /** id → 0 (unusable) or the image's real width ÷ height × 100 (skipped for its shape). */
        val skipped = LinkedHashMap<String, Int>()

        private fun lines(name: String): List<String> = try {
            File(dir, name).takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        private fun write(name: String, lines: Collection<String>) {
            try {
                val tmp = File(dir, "$name.new")
                tmp.writeText(lines.joinToString("\n"))
                tmp.renameTo(File(dir, name))
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't save $name: ${e.message}")
            }
        }

        fun load() {
            lines("works.tsv").mapNotNull(Catalog::parse).forEach { works[it.id] = it }
            lines("queue.tsv").mapNotNull(Catalog::parse).forEach { queue.addLast(it) }
            favorites.addAll(lines("favorites.txt"))
            hidden.addAll(lines("hidden.txt"))
            lines("skipped.txt").forEach {
                val p = it.split('\t')
                skipped[p[0]] = p.getOrNull(1)?.toIntOrNull() ?: 0
            }
        }

        fun saveWorks() = write("works.tsv", works.values.map { it.toLine() })
        fun saveQueue() = write("queue.tsv", queue.map { it.toLine() })
        fun saveIds(name: String, ids: Set<String>) = write(name, ids)
        fun saveSkipped() {
            // Old entries fall off the end; at worst a dud is tried again someday.
            while (skipped.size > MAX_SKIPPED) skipped.remove(skipped.keys.first())
            write("skipped.txt", skipped.map { (id, a) -> "$id\t$a" })
        }
    }

    companion object {
        private const val TAG = "QF/Art"
        /**
         * Museums and Wikimedia ask automated clients to say who they are and where to complain.
         * If you publish a fork, put its project page here.
         */
        private const val PROJECT_URL = "https://github.com/JaredtheBass/quiet-frame"
        private val USER_AGENT = "QuietFrame/2.0 (" + PROJECT_URL.ifEmpty { "open-source TV art frame" } + ")"
        private const val MIN_LONG_SIDE = 1000
        private const val MAX_DOWNLOAD = 80L * 1024 * 1024
        private const val MAX_SKIPPED = 4000
        private const val MIN_FREE_SPACE = 200L * 1024 * 1024
        private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp")
        private val lock = Any()
        private var shared: State? = null
        private val syncing = AtomicBoolean(false)
        @Volatile private var lastAttempt = 0L
        @Volatile private var lastNote = ""
        @Volatile private var exhaustedSig = ""

        val isSyncing: Boolean get() = syncing.get()

        /** Fire-and-forget [sync], at most once every 10 minutes unless forced. */
        fun syncAsync(context: Context, force: Boolean = false, onProgress: (() -> Unit)? = null, onDone: ((Int) -> Unit)? = null) {
            val now = SystemClock.elapsedRealtime()
            if (!force && lastAttempt != 0L && now - lastAttempt < 10 * 60_000L) return
            if (syncing.get()) return
            lastAttempt = now
            val app = context.applicationContext
            Bg.io.execute {
                val added = ArtLibrary(app).sync(onProgress?.let { cb -> { Bg.main.post(cb) } })
                onDone?.let { cb -> Bg.main.post { cb(added) } }
            }
        }

        /** Decodes an image so it fits inside maxW x maxH without wasting memory. */
        fun decode(file: File, maxW: Int, maxH: Int): Bitmap? {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                val w = bounds.outWidth
                val h = bounds.outHeight
                if (w <= 0 || h <= 0) return null
                val target = min(maxW.toFloat() / w, maxH.toFloat() / h)
                var sample = 1
                if (target < 1f) {
                    while (w / (sample * 2) >= w * target && h / (sample * 2) >= h * target) sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeFile(file.path, opts) ?: return null
                val fit = min(maxW.toFloat() / decoded.width, maxH.toFloat() / decoded.height)
                if (fit < 0.95f) {
                    val nw = (decoded.width * fit).toInt().coerceAtLeast(1)
                    val nh = (decoded.height * fit).toInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(decoded, nw, nh, true)
                    if (scaled !== decoded) decoded.recycle()
                    scaled
                } else {
                    decoded
                }
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "Out of memory decoding ${file.name}")
                null
            } catch (e: Exception) {
                Log.w(TAG, "Decode ${file.name} failed: ${e.message}")
                null
            }
        }

        private fun open(url: String): HttpURLConnection {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", USER_AGENT)
            c.setRequestProperty("AIC-User-Agent", USER_AGENT) // Art Institute of Chicago asks for this
            return c
        }

        private fun httpGetString(url: String): String {
            val c = open(url)
            try {
                if (c.responseCode !in 200..299) throw HttpStatusException(c.responseCode, url)
                return c.inputStream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        }

        class HttpStatusException(val code: Int, url: String, val retryAfterSeconds: Int = 0) : Exception("HTTP $code for $url")
        class TooLargeException(url: String) : Exception("Image too large: $url")

        private fun httpGetToFile(url: String, dest: File) {
            val c = open(url)
            try {
                if (c.responseCode !in 200..299) {
                    throw HttpStatusException(c.responseCode, url, c.getHeaderField("Retry-After")?.trim()?.toIntOrNull() ?: 0)
                }
                if (c.contentLengthLong > MAX_DOWNLOAD) throw TooLargeException(url)
                c.inputStream.use { input ->
                    FileOutputStream(dest).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_DOWNLOAD) throw TooLargeException(url)
                            out.write(buf, 0, n)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
        }
    }
}
