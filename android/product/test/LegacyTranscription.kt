package org.thaibridge.app

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val MAX_PENDING = 12

internal class Transcription(
    private val lease: ModelManager.Lease,
    private val source: AudioInput,
    private val store: SessionStore,
    private val id: String,
    capacity: Int = MAX_PENDING,
    chunkFrames: Int = CHUNK_FRAMES,
    private val progress: (Long, Int) -> Unit = { _, _ -> }
) {
    private val queue = ArrayBlockingQueue<Chunk>(capacity)
    private val done = CountDownLatch(1)
    private val problem = AtomicReference<String?>()
    @Volatile private var stopping = false
    private var accepted = 0L
    private var committed = 0L
    private val sink = FrameSink(chunkFrames, ::enqueue)

    @Synchronized private fun enqueue(chunk: Chunk) {
        check(queue.offer(chunk)) { "Transcription queue full. Capture interrupted." }
        accepted++
        progress(committed, (accepted - committed).toInt())
    }

    @Synchronized private fun committed(chunk: Chunk) {
        committed = chunk.sequence
        progress(committed, (accepted - committed).toInt())
    }

    fun stop() {
        stopping = true
        source.stop()
    }

    fun interrupt(reason: String) {
        problem.compareAndSet(null, reason)
        stop()
    }

    private fun capture() {
        try {
            source.record(sink)
        } catch (error: Exception) {
            interrupt(error.message ?: "Microphone capture interrupted.")
        } finally {
            try {
                sink.boundary()
            } catch (error: Exception) {
                interrupt(error.message ?: "Final partial chunk could not be queued.")
            } finally {
                done.countDown()
            }
        }
    }

    /** Called once on a background thread. Capture and its tail finish before the lease is released. */
    fun run(): String? {
        var capture: Thread? = null
        var began = false
        try {
            store.begin(id, lease.model)
            began = true
            if (!stopping) lease.open()
            if (!stopping) {
                capture = Thread(::capture, "thaibridge-microphone").also { it.start() }
                while (done.count != 0L || queue.isNotEmpty()) {
                    val chunk = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    val text = lease.decode(chunk.pcm)
                    try {
                        store.commit(id, lease.model, chunk, text)
                    } catch (error: Exception) {
                        throw IllegalStateException("Transcript storage failed.", error)
                    }
                    committed(chunk)
                }
            }
        } catch (error: LinkageError) {
            interrupt("Incompatible native ASR library.")
        } catch (error: Exception) {
            interrupt(error.message ?: "Transcription failed.")
        } finally {
            source.stop()
            // A worker interrupt must never release the model while the producer still runs.
            while (capture?.isAlive == true) {
                try {
                    capture.join()
                } catch (_: InterruptedException) {
                    interrupt("Transcription worker interrupted.")
                }
            }
            queue.clear()
            try {
                if (began) store.end(id, sink.captured, problem.get())
            } catch (_: Exception) {
                problem.compareAndSet(null, "Session finalization could not be persisted.")
                if (began) runCatching { store.end(id, sink.captured, problem.get()) }
            } finally {
                try {
                    lease.close()
                } catch (_: LinkageError) {
                    problem.set("Native model release failed. Restart ThaiBridge.")
                    if (began) runCatching { store.end(id, sink.captured, problem.get()) }
                } catch (_: Exception) {
                    problem.set("Model release failed. Restart ThaiBridge.")
                    if (began) runCatching { store.end(id, sink.captured, problem.get()) }
                }
            }
        }
        return problem.get()
    }
}
