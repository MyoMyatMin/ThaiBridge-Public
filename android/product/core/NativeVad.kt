package org.thaibridge.app

internal enum class VadMode(val title: String) {
    BALANCED("Balanced"), QUIET("Quiet speech"), OFF("Off")
}

internal class NativeVad(private val mode: VadMode) {
    private val state = IntArray(3)

    fun window(pcm: ShortArray, offset: Int, count: Int, end: Boolean = false): Int {
        require(count in 0..WINDOW && (end || count == WINDOW))
        return step(state, pcm, offset, count, mode == VadMode.QUIET, end)
    }

    private external fun step(state: IntArray, pcm: ShortArray, offset: Int,
                              count: Int, quiet: Boolean, end: Boolean): Int

    companion object {
        const val WINDOW = 320

        init { System.loadLibrary("thaibridge_audio") }
    }
}
