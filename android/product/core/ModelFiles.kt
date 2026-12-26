package org.thaibridge.app

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal fun Model.displayName() = when (id) {
    "mixed" -> "Mixed models"
    EDGE.id -> "Typhoon ASR Edge"
    BASE.id -> "Whisper Base · Experimental"
    STREAMING.id -> "Typhoon Edge Streaming"
    else -> id
}

internal object ModelFiles {
    data class Asset(val name: String, val bytes: Long, val sha256: String)

    val KEYWORD_VERIFIERS: List<Asset> = listOf(
        Asset("kws_verifier.json", 500036, "22b68627adc75ccf83ff733207ee148157691cd431fd9befbca1a81e939da9c8"),
        Asset("kws_verifier_stage1.json", 498012, "da6fdacba778683f2686534b48d2394e6bb455def9b8dfb8ce7d629abfcc5d41")
    )

    fun assets(model: Model): List<Asset> = when (model) {
        EDGE -> listOf(
            Asset("config.json", 1330, "b4db5767e8d2b81215966e0676901c3c0c0ca3b3f27a33072b136ea36b627419"),
            Asset("model.safetensors", 132748060, "b8c0092a3bc1a9f900614ca077f8dcd625c1649949f48cfe739498ee91c13306"),
            Asset("tokenizer.json", 46585, "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea"),
            Asset("vocab.json", 29149, "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc")
        )
        BASE -> listOf(Asset(BASE_FILENAME, BASE_BYTES, BASE_SHA256))
        STREAMING -> listOf(
            Asset("config.json", 5383, "0acb316e4b331b68b524df9c1317d16cac98c64a61e44e9e94993df6abf85791"),
            Asset("model.safetensors", 133010220, "0cd47396198fd854df9e51dae7e9bdab4fb5f0de9686c870f842f13dfa8c04e7"),
            Asset("tokenizer.json", 46585, "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea"),
            Asset("vocab.json", 29149, "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc")
        )
        else -> error("Unknown model pack.")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var read = input.read(buffer)
            while (read >= 0) {
                digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun checkFile(file: File, asset: Asset) {
        check(file.isFile) { "Missing model file: ${asset.name}" }
        check(file.length() == asset.bytes) { "Corrupt model file (incorrect size): ${asset.name}" }
        check(sha256(file) == asset.sha256) {
            "Corrupt model file (checksum mismatch): ${asset.name}"
        }
    }

    fun verifyKeywordVerifiers(directory: File) {
        for (asset in KEYWORD_VERIFIERS) checkFile(directory.resolve(asset.name), asset)
    }

    fun hasVerifiedKeywordVerifiers(directory: File): Boolean =
        directory.isDirectory && runCatching { verifyKeywordVerifiers(directory) }.isSuccess

    fun verify(directory: File, model: Model) {
        val assets = assets(model)
        if (model == EDGE || model == STREAMING) {
            val other = if (model == EDGE) STREAMING else EDGE
            val cfg = directory.resolve("config.json")
            if (cfg.isFile && sha256(cfg) == assets(other).first { it.name == "config.json" }.sha256) {
                error("This folder contains ${other.displayName()}, not ${model.displayName()}.")
            }
            val actualNames = directory.list()?.toSet()
            val requiredNames = assets.map(Asset::name).toSet()
            val withVerifiers = requiredNames + KEYWORD_VERIFIERS.map(Asset::name)
            val validSet = actualNames != null && (
                actualNames == requiredNames ||
                    (model == EDGE && actualNames == withVerifiers)
                )
            check(validSet) {
                "${model.displayName()} files missing or incompatible. Import the verified four-file export."
            }
            for (asset in assets) checkFile(directory.resolve(asset.name), asset)
            if (model == EDGE && actualNames == withVerifiers) {
                verifyKeywordVerifiers(directory)
            }
            return
        }
        for (asset in assets) checkFile(directory.resolve(asset.name), asset)
    }

    fun prepare(
        parent: File,
        model: Model,
        extraAssets: List<Asset> = emptyList(),
        input: (Asset) -> InputStream
    ): File {
        check(parent.isDirectory || parent.mkdirs()) { "Model storage unavailable." }
        val allAssets = assets(model) + extraAssets
        check(parent.usableSpace >= MIN_FREE_BYTES + allAssets.sumOf { it.bytes }) { "Not enough free space for model import." }
        val dir = Files.createTempDirectory(parent.toPath(), ".import-").toFile()
        try {
            copyAssets(dir, allAssets, input)
            verify(dir, model)
            return dir
        } catch (error: Exception) {
            dir.deleteRecursively()
            throw error
        }
    }

    fun prepareKeywordVerifiers(parent: File, input: (Asset) -> InputStream): File {
        check(parent.isDirectory || parent.mkdirs()) { "Model storage unavailable." }
        check(parent.usableSpace >= MIN_FREE_BYTES + KEYWORD_VERIFIERS.sumOf { it.bytes }) {
            "Not enough free space for keyword verifier import."
        }
        val dir = Files.createTempDirectory(parent.toPath(), ".import-kws-").toFile()
        try {
            copyAssets(dir, KEYWORD_VERIFIERS, input)
            verifyKeywordVerifiers(dir)
            return dir
        } catch (error: Exception) {
            dir.deleteRecursively()
            throw error
        }
    }

    private fun copyAssets(dir: File, assets: List<Asset>, input: (Asset) -> InputStream) {
        for (asset in assets) input(asset).use { source ->
            dir.resolve(asset.name).outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var left = asset.bytes
                while (left > 0) {
                    val count = source.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    check(count > 0) { "Incomplete model file: ${asset.name}" }
                    output.write(buffer, 0, count)
                    left -= count
                }
                check(source.read() < 0) { "Oversized model file: ${asset.name}" }
                output.fd.sync()
            }
        }
    }

    fun publish(prepared: File, destination: File) {
        check(!destination.exists()) { "Remove the existing model before replacing it." }
        Files.move(prepared.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }

    fun publishReplace(prepared: File, destination: File) {
        val backup = if (destination.exists()) {
            File(destination.parentFile, ".old-${destination.name}-${System.nanoTime()}").also {
                Files.move(destination.toPath(), it.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
        } else null
        try {
            Files.move(prepared.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            backup?.deleteRecursively()
        } catch (error: Exception) {
            if (backup != null && !destination.exists()) {
                runCatching { Files.move(backup.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE) }
            }
            throw error
        }
    }
}
