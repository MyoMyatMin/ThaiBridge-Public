package org.thaibridge.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.File
import kotlin.math.abs

/** The .1 probe's MIC route, format, read size, polling cadence and release-before-tail lifecycle. */
internal class Microphone(
    private val storage: File,
    private val state: (String) -> Unit,
    private val segmentReleased: (CaptureSegment) -> Unit,
    private val progress: (Long, Float, Boolean) -> Unit
) : AudioInput {
    @Volatile private var requested = "Recording"
    @Synchronized fun pause() { if (requested == "Recording") requested = "Paused" }
    @Synchronized fun resume() { if (requested == "Paused") requested = "Recording" }
    @Synchronized override fun stop() { requested = "Stopped" }

    override fun record(sink: FrameSink) = recordFrames(sink)

    fun recordFrames(sink: MicrophoneFrames) {
        check(storage.usableSpace >= 1536L * 1024 * 1024) { "At least 1.5 GiB free is required before capture." }
        try {
            while (requested != "Stopped") {
                if (requested == "Paused") {
                    SystemClock.sleep(20)
                } else {
                    readSegment(sink)
                    sink.boundary()
                    if (requested == "Paused") {
                        progress(sink.captured, 0f, false)
                        state("Paused")
                    }
                }
            }
        } finally {
            progress(sink.captured, 0f, false)
            state("Draining")
        }
    }

    @SuppressLint("MissingPermission")
    private fun readSegment(sink: MicrophoneFrames) {
        val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "Microphone format unavailable." }
        val audio = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minimum * 2, RATE)).build()
        val buffer = ShortArray(320)
        val firstFrame = sink.captured
        var started: Long? = null
        var lastFrame = SystemClock.elapsedRealtime()
        var lastTelemetry = lastFrame
        var lastStorageCheck = lastFrame
        var sumSq = 0.0
        var maxAbs = 0
        var meterSamples = 0L
        try {
            synchronized(this) {
                if (requested != "Recording") return
                check(audio.state == AudioRecord.STATE_INITIALIZED && audio.sampleRate == RATE && audio.channelCount == 1) {
                    "Microphone format unavailable."
                }
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone start failed." }
                started = SystemClock.elapsedRealtimeNanos()
                state("Recording")
            }
            while (requested == "Recording") {
                val n = audio.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                check(n >= 0) { "AudioRecord error $n. Capture may have a gap." }
                val now = SystemClock.elapsedRealtime()
                val stalled = now - lastFrame > 500
                if (n > 0) {
                    val accepted = minOf(n.toLong(), MEETING_FRAMES - sink.captured).toInt()
                    sink.append(buffer, accepted)
                    for (i in 0 until accepted) {
                        val s = buffer[i].toInt()
                        val a = abs(s)
                        if (a > maxAbs) maxAbs = a
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    meterSamples += accepted
                }
                check(!stalled) { "Audio frames stalled over 500 ms. Capture may have a gap." }
                if (n == 0) { SystemClock.sleep(5); continue }
                lastFrame = now
                if (now - lastTelemetry >= 100) {
                    val level = computeAudioLevel(sumSq, meterSamples, maxAbs)
                    progress(sink.captured, level.normalized, level.signalDetected)
                    sumSq = 0.0
                    maxAbs = 0
                    meterSamples = 0L
                    lastTelemetry = now
                }
                if (now - lastStorageCheck >= 1000) {
                    lastStorageCheck = now
                    check(storage.usableSpace >= 512L * 1024 * 1024) { "Storage headroom reached." }
                }
                if (sink.captured >= MEETING_FRAMES) stop()
            }
        } finally {
            try {
                if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
            } finally {
                audio.release()
                started?.let { segmentReleased(CaptureSegment(firstFrame, sink.captured, it, SystemClock.elapsedRealtimeNanos())) }
                progress(sink.captured, 0f, false)
            }
        }
    }
}
