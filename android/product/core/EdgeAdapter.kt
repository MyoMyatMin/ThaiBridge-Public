package org.thaibridge.app

import org.thaibridge.probe.Edge
import java.io.File

internal object EdgeAdapter {
    fun open(directory: File, verifiers: (() -> File)? = null): AsrDecoder {
        ModelFiles.verify(directory, EDGE)
        val edge = Edge(directory)
        return object : AsrDecoder {
            override fun decode(pcm: ShortArray) = edge.pcm(pcm)
            override fun enableKeywords(list: String) =
                edge.enableKeywords(checkNotNull(verifiers) { "Edge acoustic verifiers are unavailable." }.invoke(), list)

            override fun recognize(pcm: ShortArray): Recognition {
                val (original, boosted) = edge.pcmWithKeywords(pcm)
                return Recognition(original, boosted)
            }

            override fun close() = edge.close()
        }
    }
}
