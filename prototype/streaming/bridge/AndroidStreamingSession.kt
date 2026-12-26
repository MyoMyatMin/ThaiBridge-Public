package org.thaibridge.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import org.thaibridge.dev.streaming.StreamingCapture
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference

/** Call on a development worker after obtaining foreground microphone permission. */
internal object AndroidStreamingSession {
    enum class Command { Continue, Stop, Cancel }

    fun run(
        product: Product,
        pack: File,
        command: () -> Command,
        onEvent: (JSONObject) -> Unit,
        lookaheadMs: Int = 960,
        quiet: Boolean = false,
        onLevel: (Float, Boolean) -> Unit = { _, _ -> }
    ): Long {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Run streaming off the UI thread." }
        check(product.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            "Microphone permission denied."
        }
        // 192 frames = 3.84 s (123 KiB) absorbs >1 s mobile encoder chunks without dropping capture.
        return product.models.reserveStreaming().use {
            StreamingCapture(pack.absolutePath, 0, capacity = 192, quiet = quiet, lookaheadMs = lookaheadMs).use { worker ->
                runCapture(product, worker, command, onEvent, onLevel)
            }
        }
    }

    private fun runCapture(
        product: Product,
        worker: StreamingCapture,
        command: () -> Command,
        onEvent: (JSONObject) -> Unit,
        onLevel: (Float, Boolean) -> Unit
    ): Long {
        fun nextEvent(): JSONObject? = worker.poll()?.also(onEvent)
        while (true) {
            if (command() != Command.Continue) throw CancellationException("Stopped before model readiness.")
            val event = nextEvent()
            when (event?.getString("type")) {
                "ready" -> break
                "terminal" -> error(event.optString("detail", event.getString("reason")))
                null -> SystemClock.sleep(5)
            }
        }

        val frames = object : MicrophoneFrames {
            @Volatile override var captured = 0L
                private set

            override fun append(input: ShortArray, count: Int) {
                val start = captured
                captured += count
                if (count == 0) return
                when (worker.ingest(start, input, count)) {
                    StreamingCapture.Status.Accepted, StreamingCapture.Status.Backpressure -> Unit
                    else -> error("Streaming rejected microphone input at sample $start.")
                }
            }

            override fun boundary() = Unit
        }
        val mic = Microphone(product.noBackupFilesDir, {}, {}) { _, level, signal -> onLevel(level, signal) }
        val captureFailure = AtomicReference<Exception?>()
        val producer = Thread({
            try {
                mic.recordFrames(frames)
            } catch (error: Exception) {
                captureFailure.set(error)
            }
        }, "ThaiBridge streaming microphone")
        producer.start()

        try {
            var finishing: Command? = null
            while (true) {
                val event = nextEvent()
                when (event?.getString("type")) {
                    "barrier" -> if (finishing == Command.Cancel)
                        throw CancellationException("Streaming cancelled at sample ${frames.captured}.")
                    "terminal" -> {
                        if (event.getString("reason") != "stopped") {
                            error("Streaming ended at input sample ${frames.captured}: ${event.optString("detail", event.getString("reason"))}")
                        }
                        captureFailure.get()?.let {
                            throw IllegalStateException("Microphone stopped at sample ${frames.captured}. Further audio is unknown.", it)
                        }
                        return frames.captured
                    }
                    null -> SystemClock.sleep(5)
                }
                if (finishing == null) {
                    val request = if (!producer.isAlive) Command.Stop else command()
                    if (request != Command.Continue) {
                        mic.stop()
                        joinProducer(producer)
                        finishing = request
                        val status = if (request == Command.Cancel) worker.cancel() else worker.finishInput()
                        // A worker which just failed can already have a terminal event queued.
                        check(status != StreamingCapture.Status.Invalid) { "Invalid streaming end position." }
                    }
                }
            }
        } finally {
            mic.stop()
            joinProducer(producer)
        }
    }

    private fun joinProducer(producer: Thread) {
        var interrupted = false
        while (producer.isAlive) {
            try { producer.join() }
            catch (_: InterruptedException) { interrupted = true }
        }
        if (interrupted) Thread.currentThread().interrupt()
    }
}
