package org.thaibridge.dev.streaming

import org.json.JSONObject

/** Development-only bridge. Poll on one consumer and close away from capture/UI threads. */
class StreamingCapture(
    path: String,
    start: Long,
    capacity: Int = 24,
    quiet: Boolean = false,
    lookaheadMs: Int = 0
) : AutoCloseable {
    enum class Status { Accepted, Backpressure, Unavailable, Invalid }
    data class Caption(val id: Long, val text: String)

    private var handle = openNative(path.encodeToByteArray(), start, capacity, quiet, lookaheadMs)
    init { check(handle != 0L) { "Could not start streaming worker" } }

    @Volatile
    var caption: Caption? = null
        private set

    @Synchronized fun offer(start: Long, pcm: ShortArray): Status =
        withHandle { offerNative(it, start, pcm) }

    @Synchronized fun ingest(start: Long, pcm: ShortArray, count: Int): Status =
        withHandle { ingestNative(it, start, pcm, count) }
    @Synchronized fun finishInput(): Status = withHandle(::finishInputNative)

    @Synchronized fun cancel(): Status = withHandle { fenceNative(it, false, 0) }
    @Synchronized fun reset(start: Long): Status = withHandle { fenceNative(it, true, start) }

    @Synchronized fun stop(end: Long, tail: ShortArray = shortArrayOf()): Status =
        withHandle { stopNative(it, end, tail) }

    fun poll(): JSONObject? {
        val bytes = synchronized(this) {
            if (handle == 0L) null else pollNative(handle)
        } ?: return null
        val event = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
        synchronized(this) {
            if (handle == 0L) return@synchronized
            when (event.getString("type")) {
                "utterance" -> when (event.getString("kind")) {
                    "partial" -> caption = Caption(event.getLong("id"), event.getString("text"))
                    "cancelled", "final" -> caption = null
                }
                "barrier", "terminal" -> caption = null
            }
        }
        return event
    }

    override fun close() {
        val old = synchronized(this) {
            caption = null
            handle.also { handle = 0 }
        }
        if (old != 0L) closeNative(old)
    }

    private inline fun withHandle(call: (Long) -> Int): Status =
        if (handle == 0L) Status.Unavailable else Status.entries[call(handle)]

    private external fun openNative(path: ByteArray, start: Long, capacity: Int, quiet: Boolean, lookaheadMs: Int): Long
    private external fun offerNative(handle: Long, start: Long, pcm: ShortArray): Int
    private external fun ingestNative(handle: Long, start: Long, pcm: ShortArray, count: Int): Int
    private external fun finishInputNative(handle: Long): Int
    private external fun fenceNative(handle: Long, reset: Boolean, start: Long): Int
    private external fun stopNative(handle: Long, end: Long, tail: ShortArray): Int
    private external fun pollNative(handle: Long): ByteArray?
    private external fun closeNative(handle: Long)

    companion object {
        init { System.loadLibrary("thaibridge_capture_dev") }
    }
}
