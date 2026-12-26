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
internal const val STREAMING_ID = "typhoon-asr-edge-streaming"
internal val STREAMING = Model(STREAMING_ID, "caca4873fdc8348e9cc6cac89d1090358510f2fb",
    "typhoon-asr-inference@0974c697", "streaming-960ms")

internal data class Recognition(val original: String, val boosted: String? = null)

internal interface AsrDecoder : Closeable {
    fun decode(pcm: ShortArray): String
    fun recognize(pcm: ShortArray) = Recognition(decode(pcm))
    fun enableKeywords(list: String) { error("Keyword boosting is unavailable for this engine.") }
}

internal fun Model.withKeywords(list: String): Model =
    if (id == EDGE.id && list.isNotEmpty()) copy(profile = profile.replace("boost=off", "boost=verified-v1")) else this

internal fun keywordListValid(list: String): Boolean {
    if (list.length > 8192 || '\u0000' in list) return false
    val lines = list.lineSequence().filter { it.isNotBlank() }.toList()
    return lines.size <= 64 && lines.all { line ->
        val parts = line.split('=', limit = 2)
        val forms = listOf(parts[0]) + (parts.getOrNull(1)?.split('|') ?: emptyList())
        forms.size <= 4 && forms.all { form ->
            val trimmed = form.trim()
            trimmed.isNotEmpty() && trimmed.codePointCount(0, trimmed.length) <= 120
        }
    }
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
    private var streaming: Closeable? = null
    private fun resolve(id: String): Model = adapters.keys.singleOrNull { it.id == id }
        ?: error(if (id == BASE_ID) "Whisper Base is unavailable in this build."
                 else "Unknown or incompatible model: $id")

    @Synchronized fun reserve(override: String? = null): Lease {
        check(active == null && streaming == null) { "Another session is loading, recording or draining." }
        return Lease(resolve(override ?: settings.defaultId())).also { active = it }
    }

    @Synchronized fun reserveStreaming(): Closeable {
        check(active == null && streaming == null) { "Another session is loading, recording or draining." }
        return object : Closeable {
            override fun close() = synchronized(this@ModelManager) {
                if (streaming === this) streaming = null
            }
        }.also { streaming = it }
    }

    @Synchronized fun setDefault(id: String) {
        check(active == null && streaming == null) { "Model selection is locked until the session finishes." }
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

    @Synchronized fun publishStreamingInstall(install: () -> Unit) {
        check(streaming == null) { "Quick Conversation is active." }
        install()
    }

    @Synchronized fun removeStreaming(remove: () -> Unit) {
        check(streaming == null) { "Quick Conversation is active." }
        remove()
    }

    internal inner class Lease internal constructor(val model: Model) : Closeable {
        private var opened = false
        private var closed = false
        private var handle: AsrDecoder? = null

        @Synchronized fun open(keywords: String = "") {
            check(!opened) { "Model lease was already opened or closed." }
            synchronized(this@ModelManager) { check(active === this) { "Inactive model reservation." } }
            opened = true
            handle = adapters.getValue(model).invoke()
            if (keywords.isNotEmpty()) checkNotNull(handle).enableKeywords(keywords)
        }

        @Synchronized fun decode(pcm: ShortArray): String =
            checkNotNull(handle) { "Model is not open." }.decode(pcm)

        @Synchronized fun recognize(pcm: ShortArray): Recognition =
            checkNotNull(handle) { "Model is not open." }.recognize(pcm)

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
