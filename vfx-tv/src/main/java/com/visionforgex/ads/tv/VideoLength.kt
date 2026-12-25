package com.visionforgex.ads.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MetadataRetriever

/**
 * A video's length, read before it plays when the app did not give it (Media3's MetadataRetriever reads the start of the
 * file or the playlist): the breaks are planned with it (no mid-roll after the end or in the last 30 seconds, the
 * post-roll in its place, Ad Manager's `vid_d`). 0 when it cannot be known in time (a live stream, an error, a slow
 * network): the breaks are then planned without it.
 */
@OptIn(UnstableApi::class)
internal object VideoLength {
    private val main = Handler(Looper.getMainLooper())

    /** Calls [done] once, on the main thread, with the length in milliseconds or 0, within [timeoutMs]. Call on the main thread. */
    fun read(context: Context, item: MediaItem, timeoutMs: Long, done: (Long) -> Unit) {
        val once = Once(done)
        main.postDelayed(once, timeoutMs)
        try {
            val r = MetadataRetriever.Builder(context.applicationContext, item).build()
            once.retriever = r
            val future = r.retrieveDurationUs()
            future.addListener({
                val us = try { future.get() } catch (_: Throwable) { C.TIME_UNSET }
                main.post { once.answer(if (us == C.TIME_UNSET || us <= 0) 0L else us / 1000) }
            }, { it.run() })
        } catch (_: Throwable) {
            main.post { once.answer(0L) }
        }
    }

    /** The one answer, on the main thread: the first of the length, an error or the timeout (which runs it). */
    private class Once(private val done: (Long) -> Unit) : Runnable {
        var retriever: MetadataRetriever? = null
        private var answered = false

        override fun run() = answer(0L)

        fun answer(ms: Long) {
            if (answered) return
            answered = true
            main.removeCallbacks(this)
            try { retriever?.close() } catch (_: Throwable) {}
            done(ms)
        }
    }
}
