package org.thaibridge.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal const val BASE_FILENAME = "ggml-base-q5_1.bin"
internal const val BASE_BYTES = 59_707_625L
internal const val BASE_SHA256 = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"

internal object WhisperNative {
    init { System.loadLibrary("thaibridge_whisper") }
    external fun open(path: String): Long
    external fun decode(handle: Long, pcm: ShortArray): ByteArray
    external fun close(handle: Long)
}

internal object WhisperAdapter {
    fun open(file: File): AsrDecoder {
        check(file.isFile) { "Whisper Base model file is missing." }
        check(file.length() == BASE_BYTES) { "Whisper Base model size differs from the pinned file." }
        ModelFiles.checkFile(file, ModelFiles.assets(BASE).single())
        val handle = WhisperNative.open(file.absolutePath)
        check(handle != 0L) { "Whisper Base native initialization failed." }
        return object : AsrDecoder {
            private var context = handle

            override fun decode(pcm: ShortArray): String {
                check(context != 0L) { "Whisper decoder is closed." }
                return decodeText(WhisperNative.decode(context, pcm))
            }

            override fun close() {
                val closing = context
                context = 0
                WhisperNative.close(closing)
            }
        }
    }

    internal fun decodeText(bytes: ByteArray): String {
        try {
            return Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (error: CharacterCodingException) {
            throw IllegalStateException("Whisper returned invalid UTF-8.", error)
        }
    }
}
