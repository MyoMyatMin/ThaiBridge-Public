package org.thaibridge.app

import java.io.Closeable

internal data class Model(
    val id: String, val version: String, val engine: String, val profile: String
)

internal val EDGE = Model("typhoon-asr-edge", "da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8",
    "typhoon-rust@0974c697eea4070981d3eb13adced1e06113a1d3", "transducer/f32/threads=4/patch=off/boost=off")
internal const val BASE_ID = "whisper-base-multilingual-q5_1"
internal val BASE = Model(BASE_ID, "3e251d613ae82c33b1dcca9f0406c697c3f9d083",
    "whisper.cpp@371b5a7561823ab2bb32142d2751e35e7534727b",
    "q5_1/cpu/th/transcribe/greedy=1/threads=4/context=off/fallback=off/flash-attn=off")

internal interface AsrDecoder : Closeable {
    fun decode(pcm: ShortArray): String
}

internal interface ModelSettings {
    fun defaultId(): String
    fun saveDefault(id: String)
}

internal class ModelManager(
    private val settings: ModelSettings,
    private val adapters: Map<Model, () -> AsrDecoder>,
    private val removeFiles: (Model) -> Unit
) {
    private var active: Lease? = null
    private fun resolve(id: String): Model = adapters.keys.singleOrNull { it.id == id }
        ?: error(if (id == BASE_ID) "Whisper Base is unavailable in this build."
                 else "Unknown or incompatible model: $id")

    @Synchronized fun reserve(override: String? = null): Lease {
        check(active == null) { "Another session is loading, recording or draining." }
        return Lease(resolve(override ?: settings.defaultId())).also { active = it }
    }

    @Synchronized fun setDefault(id: String) {
        check(active == null) { "Model selection is locked until the session finishes." }
        settings.saveDefault(resolve(id).id)
    }

    @Synchronized fun publishInstall(id: String, install: (Model) -> Unit) {
        check(active?.model?.id != id) { "The model is in use." }
        install(resolve(id))
    }

    // The file operation shares the reservation lock so removal cannot race a new Start.
    @Synchronized fun remove(id: String) {
        check(active?.model?.id != id) { "The model is in use." }
        removeFiles(resolve(id))
    }

    internal inner class Lease internal constructor(val model: Model) : Closeable {
        private var opened = false
        private var closed = false
        private var handle: AsrDecoder? = null

        @Synchronized fun open() {
            check(!opened) { "Model lease was already opened or closed." }
            synchronized(this@ModelManager) { check(active === this) { "Inactive model reservation." } }
            opened = true
            handle = adapters.getValue(model).invoke()
        }

        @Synchronized fun decode(pcm: ShortArray): String =
            checkNotNull(handle) { "Model is not open." }.decode(pcm)

        @Synchronized override fun close() {
            if (closed) return
            closed = true
            opened = true
            // Never retry an uncertain native free. A failed release keeps the manager locked.
            val closing = handle
            handle = null
            closing?.close()
            synchronized(this@ModelManager) {
                if (active === this) active = null
            }
        }
    }
}
