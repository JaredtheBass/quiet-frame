package com.quietframe.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Feeds an [ArtView] from the [ArtLibrary]: shuffle, decode off the main thread, advance on a timer. */
class ArtSlideshow(
    context: Context,
    private val view: ArtView,
    private val intervalMs: () -> Long,
    /** Called on the main thread after (re)loading, with a summary of what's showing. */
    private val onLoaded: ((String) -> Unit)? = null,
) {
    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var items: List<ArtItem> = emptyList()
    private var index = -1
    private var running = false
    private var generation = 0

    private val tick = Runnable { step(1) }
    private val reload = Runnable { load() }

    fun start() {
        if (running) return
        running = true
        load()
    }

    fun stop() {
        running = false
        generation++
        handler.removeCallbacksAndMessages(null)
        // Next start() reloads from scratch, picking up any changed source or interval.
        items = emptyList()
        index = -1
    }

    fun next() = step(1)
    fun previous() = step(-1)

    /** The piece on screen, if any. */
    val current: ArtItem? get() = items.getOrNull(index)

    /** Takes the piece on screen out of this run (after it was hidden) and moves on. */
    fun dropCurrent() {
        if (index !in items.indices) return
        items = items.filterIndexed { i, _ -> i != index }
        index--
        if (items.isEmpty()) load() else step(1)
    }

    private fun load() {
        val gen = generation
        Bg.io.execute {
            val (found, note) = ArtLibrary(app).itemsWithNote()
            val list = found.shuffled()
            handler.post {
                if (!running || gen != generation) return@post
                val firstLoad = index == -1 && items.isEmpty()
                items = list
                if (firstLoad && list.isNotEmpty()) onLoaded?.invoke(note)
                index = -1
                if (items.isEmpty()) {
                    view.showMessage(
                        if (ArtLibrary.isSyncing) "Fetching the first works from the museums…"
                        else "No art yet. Check the TV's internet connection, or add your own images."
                    )
                    ArtLibrary.syncAsync(app)
                    handler.postDelayed(reload, 10_000)
                } else {
                    step(1)
                }
            }
        }
    }

    private fun step(delta: Int) {
        if (!running || items.isEmpty()) return
        handler.removeCallbacks(tick)
        index = ((index + delta) % items.size + items.size) % items.size
        val item = items[index]
        val gen = generation
        val w = maxOf(view.width, 1920)
        val h = maxOf(view.height, 1080)
        Bg.io.execute {
            val bmp = ArtLibrary.decode(item.file, w, h)
            handler.post {
                if (!running || gen != generation) return@post
                if (bmp != null) view.show(bmp, item.caption)
                // Pick up newly downloaded or newly copied art at the end of each pass.
                if (index == items.size - 1) handler.postDelayed(reload, intervalMs())
                else handler.postDelayed(tick, intervalMs())
            }
        }
    }
}
