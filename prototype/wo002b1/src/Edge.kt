package org.thaibridge.probe

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal class Edge(model: File) : Closeable {
    private var handle = open(model.absolutePath)
    init { check(handle != 0L) { "Model load failed. Verify the staged Edge files." } }

    fun wav(path: File): String = utf8(wavNative(handle, path.absolutePath))
    fun pcm(pcm: ShortArray): String = utf8(pcmNative(handle, pcm))

    private fun utf8(bytes: ByteArray?): String {
        checkNotNull(bytes) { "Edge decoder failed." }
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }

    override fun close() {
        if (handle != 0L) closeNative(handle)
        handle = 0
    }

    private external fun open(path: String): Long
    private external fun closeNative(handle: Long)
    private external fun wavNative(handle: Long, path: String): ByteArray?
    private external fun pcmNative(handle: Long, pcm: ShortArray): ByteArray?

    companion object {
        init { System.loadLibrary("thaibridge_edge") }
    }
}
