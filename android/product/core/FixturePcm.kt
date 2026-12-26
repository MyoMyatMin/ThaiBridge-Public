package org.thaibridge.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Shared by the debug fixture runners. The recording path supplies ShortArray frames directly. */
internal fun fixturePcm(file: File): ShortArray {
    val bytes = file.length()
    check(bytes in 2L..(CHUNK_FRAMES * 2L) && bytes % 2 == 0L) { "Invalid PCM fixture size." }
    val pcm = ShortArray((bytes / 2).toInt())
    ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
    return pcm
}
