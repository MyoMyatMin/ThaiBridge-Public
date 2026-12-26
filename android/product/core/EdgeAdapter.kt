package org.thaibridge.app

import org.thaibridge.probe.Edge
import java.io.File

internal object EdgeAdapter {
    fun open(directory: File): AsrDecoder {
        ModelFiles.verify(directory, EDGE)
        val edge = Edge(directory)
        return object : AsrDecoder {
            override fun decode(pcm: ShortArray) = edge.pcm(pcm)
            override fun close() = edge.close()
        }
    }
}
