package org.thaibridge.probe

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal class Edge(model: File) : Closeable {
    private var handle = open(model.absolutePath)
    init { check(handle != 0L) { "Model load failed. Verify the staged Edge files." } }

    private var keywords = 0L

    fun wav(path: File): String = utf8(wavNative(handle, path.absolutePath))
    fun pcm(pcm: ShortArray): String = utf8(pcmNative(handle, pcm))

    fun enableKeywords(directory: File, list: String) {
        check(keywords == 0L)
        keywords = keywordsOpen(handle, directory.absolutePath, list.toByteArray(Charsets.UTF_8))
        check(keywords != 0L) { "Edge keyword list or acoustic verifiers could not be loaded." }
    }

    fun pcmWithKeywords(pcm: ShortArray): Pair<String, String?> {
        if (keywords == 0L) return pcm(pcm) to null
        val texts = checkNotNull(keywordsPcm(handle, keywords, pcm)) { "Edge keyword inference failed." }
        return utf8(texts[0]) to texts[1]?.let(::utf8)
    }

    private fun utf8(bytes: ByteArray?): String {
        checkNotNull(bytes) { "Edge decoder failed." }
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }

    override fun close() {
        if (keywords != 0L) keywordsClose(keywords)
        keywords = 0L
        if (handle != 0L) closeNative(handle)
        handle = 0
    }

    private external fun open(path: String): Long
    private external fun closeNative(handle: Long)
    private external fun wavNative(handle: Long, path: String): ByteArray?
    private external fun pcmNative(handle: Long, pcm: ShortArray): ByteArray?

    private external fun keywordsOpen(model: Long, directory: String, list: ByteArray): Long
    private external fun keywordsClose(entries: Long)
    private external fun keywordsPcm(model: Long, entries: Long, pcm: ShortArray): Array<ByteArray?>?

    companion object {
        init { System.loadLibrary("thaibridge_edge") }
    }
}
