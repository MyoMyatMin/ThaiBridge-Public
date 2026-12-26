package org.thaibridge.app

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

internal const val RATE = 16_000
internal const val CHUNK_FRAMES = RATE * 10
internal data class Chunk(val sequence: Long, val firstFrame: Long, val pcm: ShortArray, val skipInference: Boolean = false)

internal data class AudioLevel(val normalized: Float, val signalDetected: Boolean)

/** Computes normalized dBFS level [0..1] from accumulated PCM16 RMS/peak without heap allocations. */
internal fun computeAudioLevel(sumSquares: Double, sampleCount: Long, maxAbs: Int): AudioLevel {
    if (sampleCount <= 0L) return AudioLevel(0f, false)
    val rms = sqrt(sumSquares / sampleCount) / 32768.0
    val peak = maxAbs / 32768.0
    if (rms <= 1e-5 && peak <= 1e-4) return AudioLevel(0f, false)
    val db = 20.0 * log10(maxOf(rms, 1e-5))
    // Map -54 dBFS (noise floor) .. -6 dBFS (near full scale) into [0f .. 1f].
    val normalized = ((db + 54.0) / 48.0).toFloat().coerceIn(0f, 1f)
    val signalDetected = peak >= 0.012 || db >= -44.0
    return AudioLevel(normalized, signalDetected)
}

internal fun measurePcmLevel(pcm: ShortArray, count: Int = pcm.size): AudioLevel {
    var sumSq = 0.0
    var maxAbs = 0
    val limit = minOf(count, pcm.size).coerceAtLeast(0)
    for (i in 0 until limit) {
        val sample = pcm[i].toInt()
        val a = abs(sample)
        if (a > maxAbs) maxAbs = a
        sumSq += sample.toDouble() * sample.toDouble()
    }
    return computeAudioLevel(sumSq, limit.toLong(), maxAbs)
}

/** Single producer. Frames are counted even if an offer fails, so a lost suffix stays visible. */
internal class FrameSink(private val size: Int, private val emit: (Chunk) -> Unit, mode: VadMode = VadMode.OFF) : MicrophoneFrames {
    private val vad = if (mode == VadMode.OFF) null else NativeVad(mode)
    private var analyzed = 0
    init { require(size > 0 && (vad == null || size == CHUNK_FRAMES)) }
    override var captured = 0L
        private set
    private val buffer = ShortArray(size)
    private var used = 0
    private var first = 0L
    private var sequence = 0L

    override fun append(input: ShortArray, count: Int) {
        require(count in 0..input.size)
        captured += count
        var offset = 0
        while (offset < count) {
            val length = minOf(count - offset, size - used)
            input.copyInto(buffer, used, offset, offset + length)
            used += length
            offset += length
            if (vad == null) {
                if (used == size) seal(used)
            } else {
                while (used - analyzed >= NativeVad.WINDOW) {
                    val decision = vad.window(buffer, analyzed, NativeVad.WINDOW)
                    analyzed += NativeVad.WINDOW
                    if (decision != 0) seal(abs(decision), decision < 0)
                }
            }
        }
    }

    override fun boundary() {
        if (used == 0) return
        val decision = vad?.window(buffer, analyzed, used - analyzed, end = true) ?: used
        analyzed = 0
        seal(abs(decision), decision < 0)
    }

    private fun seal(length: Int, skipInference: Boolean = false) {
        val chunk = Chunk(++sequence, first, buffer.copyOf(length), skipInference)
        first += length
        buffer.copyInto(buffer, 0, length, used)
        used -= length
        if (analyzed != 0) analyzed -= length
        emit(chunk)
    }
}

internal interface MicrophoneFrames {
    val captured: Long
    fun append(input: ShortArray, count: Int)
    fun boundary()
}

internal interface AudioInput {
    fun record(sink: FrameSink)
    fun stop()
}
