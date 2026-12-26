package org.thaibridge.app

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal data class WorkerProgress(
    val chunks: Long,
    val pendingChunks: Int,
    val acceptedFrames: Long,
    val finalizedFrames: Long,
    val pendingFrames: Long
)

/** Capture, persistence and inference have independent workers and one ordered sequence. */
internal class MeetingWorker(
    private val lease: ModelManager.Lease,
    private val store: SessionStore,
    private val spool: PendingAudio,
    private val id: String,
    private val source: AudioInput?,
    private val title: String = "",
    private val consent: Boolean = false,
    private val recovery: Meeting? = null,
    private val now: () -> Long = System::currentTimeMillis,
    keywords: String = "",
    vadMode: VadMode = VadMode.OFF,
    private val progress: (WorkerProgress) -> Unit = { _ -> }
) {
    private val keywords = recovery?.recoveryKeywords ?: keywords
    private val actualModel = lease.model.withKeywords(this.keywords)
    private val writes = ArrayBlockingQueue<Chunk>(8)
    private val captureProblem = AtomicReference<String?>()
    private val failure = AtomicReference<String?>()
    @Volatile private var stopped = false
    @Volatile private var cancelProcessing = false
    @Volatile private var capturedDone = false
    @Volatile private var writerDone = false
    private var accepted = recovery?.chunks ?: 0L
    private var committed = recovery?.chunks ?: 0L
    private var acceptedFrameCount = if (recovery != null) {
        recovery.finalized + spool.pendingFrames(recovery.id, recovery.chunks)
    } else 0L
    private var finalizedFrameCount = recovery?.finalized ?: 0L
    private val frames = FrameSink(CHUNK_FRAMES, ::offer, vadMode)

    private fun publishProgress() {
        progress(
            WorkerProgress(
                chunks = committed,
                pendingChunks = (accepted - committed).coerceAtLeast(0L).toInt(),
                acceptedFrames = acceptedFrameCount,
                finalizedFrames = finalizedFrameCount,
                pendingFrames = (acceptedFrameCount - finalizedFrameCount).coerceAtLeast(0L)
            )
        )
    }

    @Synchronized private fun offer(chunk: Chunk) {
        check(writes.offer(chunk)) { "Audio storage could not keep up. A recording gap is possible." }
        accepted = chunk.sequence
        acceptedFrameCount = chunk.firstFrame + chunk.pcm.size
        publishProgress()
    }

    @Synchronized private fun finalized(chunk: Chunk) {
        committed = chunk.sequence
        finalizedFrameCount = chunk.firstFrame + chunk.pcm.size
        publishProgress()
    }

    fun stop() {
        stopped = true
        source?.stop()
    }

    fun cancelProcessing() {
        failure.compareAndSet(null, "Transcription stopped before all audio was processed.")
        cancelProcessing = true
        stop()
    }

    fun interrupt(reason: String) {
        if (source != null) captureProblem.compareAndSet(null, reason)
        else failure.compareAndSet(null, reason)
        stop()
    }

    private fun capture() {
        try {
            if (!stopped) checkNotNull(source).record(frames)
        } catch (error: Exception) {
            interrupt(error.message ?: "Microphone capture interrupted.")
        } finally {
            try {
                frames.boundary()
            } catch (error: Exception) {
                interrupt(error.message ?: "Final audio chunk could not be queued.")
            } finally {
                capturedDone = true
            }
        }
    }

    private fun write() {
        try {
            while (!capturedDone || writes.isNotEmpty()) {
                val chunk = writes.poll(50, TimeUnit.MILLISECONDS) ?: continue
                spool.write(id, chunk)
            }
        } catch (error: Exception) {
            interrupt(error.message ?: "Pending audio storage failed.")
            while (!capturedDone) {
                writes.clear()
                Thread.sleep(20)
            }
        } finally {
            writes.clear()
            try {
                store.captureEnded(id, frames.captured, captureProblem.get())
            } catch (_: Exception) {
                interrupt("Could not record the final capture position.")
            } finally {
                writerDone = true
            }
        }
    }

    fun run(): String? {
        var began = false
        var writer: Thread? = null
        var mic: Thread? = null
        try {
            if (recovery == null) {
                store.begin(id, actualModel, title, consent, now(), keywords)
            } else {
                check(recovery.model == actualModel) { "The original model revision is required for recovery." }
                check(spool.pending(recovery, now())) { "Recoverable audio is unavailable or expired." }
                store.resume(id)
            }
            began = true
            if (!stopped) lease.open(keywords)
            if (!stopped && source != null) {
                mic = Thread(::capture, "thaibridge-microphone").also { it.start() }
                writer = Thread(::write, "thaibridge-audio-writer").also { it.start() }
            }
            if (source == null || writer != null) {
                while (!cancelProcessing) {
                    if (recovery != null) {
                        check(now() in recovery.started until recovery.recoveryUntil) { "Pending audio recovery expired." }
                        if (stopped) break
                    }
                    val next = committed + 1
                    val chunk = spool.read(id, next)
                    if (chunk != null) {
                        val result = if (chunk.skipInference) Recognition("") else lease.recognize(chunk.pcm)
                        if (recovery != null) {
                            check(now() in recovery.started until recovery.recoveryUntil) { "Pending audio recovery expired." }
                        }
                        store.commit(id, actualModel, chunk, result)
                        spool.consumed(id, next)
                        finalized(chunk)
                    } else {
                        if (source == null) break
                        // Recheck after publication fence before concluding there is no tail.
                        if (writerDone && spool.read(id, next) == null) break
                        Thread.sleep(50)
                    }
                }
            }
        } catch (error: LinkageError) {
            failure.compareAndSet(null, "Incompatible native ASR library.")
        } catch (error: Exception) {
            failure.compareAndSet(null, error.message ?: "Transcription interrupted.")
        } finally {
            stop()
            for (thread in listOfNotNull(mic, writer)) {
                while (thread.isAlive) {
                    try { thread.join() } catch (_: InterruptedException) {
                        failure.compareAndSet(null, "Transcription worker interrupted.")
                    }
                }
            }
            try { lease.close() } catch (_: Exception) {
                failure.set("Model release failed. Restart ThaiBridge.")
            } catch (_: LinkageError) {
                failure.set("Native model release failed. Restart ThaiBridge.")
            }
            if (began) finish()
        }
        return failure.get()
    }

    private fun finish() {
        try {
            val reason = failure.get() ?: captureProblem.get()
            if (recovery == null) {
                store.end(id, frames.captured, reason ?: if (frames.captured == 0L) "No microphone audio was captured." else null)
            } else {
                val latest = checkNotNull(store.find(id))
                val complete = recovery.captureEnded && latest.finalized == recovery.captured
                store.endRecovery(recovery, reason ?: recovery.captureProblem
                    ?: if (complete) null else "Recording interrupted. Only the recovered transcript is available.")
            }
            spool.prune(store, now())
            failure.compareAndSet(null, store.find(id)?.reason)
        } catch (_: Exception) {
            failure.compareAndSet(null, "Session finalization or audio cleanup could not be completed.")
            runCatching {
                if (recovery == null) store.end(id, frames.captured, failure.get())
                else store.endRecovery(recovery, failure.get())
            }
        }
    }
}
