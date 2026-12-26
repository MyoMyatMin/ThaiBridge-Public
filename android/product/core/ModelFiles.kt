package org.thaibridge.app

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal fun Model.displayName() = when (id) {
    EDGE.id -> "Typhoon ASR Edge"
    BASE.id -> "Whisper Base · Experimental"
    else -> id
}

internal object ModelFiles {
    data class Asset(val name: String, val bytes: Long, val sha256: String)

    fun assets(model: Model): List<Asset> = when (model) {
        EDGE -> listOf(
            Asset("config.json", 1330, "b4db5767e8d2b81215966e0676901c3c0c0ca3b3f27a33072b136ea36b627419"),
            Asset("model.safetensors", 132748060, "b8c0092a3bc1a9f900614ca077f8dcd625c1649949f48cfe739498ee91c13306"),
            Asset("tokenizer.json", 46585, "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea"),
            Asset("vocab.json", 29149, "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc")
        )
        BASE -> listOf(Asset(BASE_FILENAME, BASE_BYTES, BASE_SHA256))
        else -> error("Unknown model pack.")
    }

    fun checkFile(file: File, asset: Asset) {
        check(file.isFile) { "Missing model file: ${asset.name}" }
        check(file.length() == asset.bytes) { "Corrupt model file (incorrect size): ${asset.name}" }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            var read = input.read(buffer)
            while (read >= 0) {
                digest.update(buffer, 0, read)
                read = input.read(buffer)
            }
        }
        check(digest.digest().joinToString("") { "%02x".format(it) } == asset.sha256) {
            "Corrupt model file (checksum mismatch): ${asset.name}"
        }
    }

    fun verify(directory: File, model: Model) {
        val assets = assets(model)
        if (model == EDGE) {
            check(directory.list()?.toSet()?.let { it == assets.map(Asset::name).toSet() } == true) {
                "Edge model files missing or incompatible. Import the four-file export."
            }
        }
        for (asset in assets) checkFile(directory.resolve(asset.name), asset)
    }

    fun prepare(parent: File, model: Model, input: (Asset) -> InputStream): File {
        check(parent.isDirectory || parent.mkdirs()) { "Model storage unavailable." }
        val assets = assets(model)
        check(parent.usableSpace >= MIN_FREE_BYTES + assets.sumOf { it.bytes }) { "Not enough free space for model import." }
        val dir = Files.createTempDirectory(parent.toPath(), ".import-").toFile()
        try {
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
            verify(dir, model)
            return dir
        } catch (error: Exception) {
            dir.deleteRecursively()
            throw error
        }
    }

    fun publish(prepared: File, destination: File) {
        check(!destination.exists()) { "Remove the existing model before replacing it." }
        Files.move(prepared.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }
}
