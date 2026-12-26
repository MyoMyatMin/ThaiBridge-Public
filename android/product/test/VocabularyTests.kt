package org.thaibridge.app

import java.io.File
import java.nio.file.Files

fun main() {
    testRoundTripAndUnicode()
    testValidationRules()
    testImportConflictPreviewAndLimit()
    testEngineCompatibility()
    testByomKeywordVerifiersAndModelValidation()
    println("PASS · vocabulary round-trip, Unicode NFC, malformed/duplicate/limit validation, conflict separation, BYOM verifier/model checks, and Edge engine compatibility.")
}

private fun testRoundTripAndUnicode() {
    val raw = """
        Kubernetes = คูเบอร์เนทิส | คูเบอเนทีส
        Typhoon
        PostgreSQL = โพสต์เกรสคิวแอล | โพสต์เกรส | พีจี
    """.trimIndent()
    val parsed = parseVocabList(raw)
    check(parsed.size == 3)
    check(parsed[0] == VocabEntry("Kubernetes", listOf("คูเบอร์เนทิส", "คูเบอเนทีส")))
    check(parsed[1] == VocabEntry("Typhoon", emptyList()))
    check(parsed[2] == VocabEntry("PostgreSQL", listOf("โพสต์เกรสคิวแอล", "โพสต์เกรส", "พีจี")))

    val serialized = serializeVocabList(parsed)
    check(serialized == raw)
    check(parseVocabList(serialized) == parsed)
    check(keywordListValid(serialized))

    // Empty pronunciations around '|' are stripped cleanly.
    val messy = parseVocabList("  Docker  =  ด็อกเกอร์ |  | ดอกเกอร์  ")
    check(messy == listOf(VocabEntry("Docker", listOf("ด็อกเกอร์", "ดอกเกอร์"))))
}

private fun testValidationRules() {
    val existing = listOf(VocabEntry("Kubernetes", listOf("คูเบอร์เนทิส")))
    check(validateVocabEntry("", emptyList(), null, existing) != null)
    check(validateVocabEntry("Bad|Name", emptyList(), null, existing) != null)
    check(validateVocabEntry("Bad=Name", emptyList(), null, existing) != null)
    check(validateVocabEntry("kubernetes", emptyList(), null, existing) != null)
    // Editing the same index allows keeping the keyword.
    check(validateVocabEntry("Kubernetes", listOf("คูเบอร์เนทิส"), 0, existing) == null)
    check(validateVocabEntry("a".repeat(121), emptyList(), null, existing) != null)
    check(validateVocabEntry("Valid", listOf("1", "2", "3", "4"), null, existing) != null)
    check(validateVocabEntry("Valid", listOf("bad|pron"), null, existing) != null)
    check(validateVocabEntry("Valid", listOf("a".repeat(121)), null, existing) != null)
    check(validateVocabEntry("Valid", listOf("พ1", "", "พ2"), null, existing) == null)
}

private fun testImportConflictPreviewAndLimit() {
    val existing = listOf(
        VocabEntry("Kubernetes", listOf("คูเบอร์เนทิส")),
        VocabEntry("Docker", listOf("ด็อกเกอร์"))
    )
    val lines = listOf(
        "kubernetes = คูเบอ",           // duplicate of existing (case-insensitive)
        "Rust = รัสต์",                  // valid new
        "rust = รัส",                    // duplicate within import batch
        "= ไม่มีคำหลัก",                  // invalid: empty keyword
        "Bad|Word = พ",                  // invalid: pipe in keyword
        "TooMany = พ1 | พ2 | พ3 | พ4",   // invalid: 4 pronunciations
        "GraphQL = กราฟคิวแอล | กราฟ"     // valid new
    )
    val result = validateVocabImport(lines, existing)
    check(result.added.map { it.word } == listOf("Rust", "GraphQL"))
    check(result.duplicates == listOf("kubernetes", "rust"))
    check(result.invalid.size == 3)
    check(!result.stoppedAtLimit)

    // Verify 64-keyword hard cap.
    val nearFull = (1..63).map { VocabEntry("Word$it", emptyList()) }
    val batch = listOf("Word64 = หกสี่", "Word65 = หกห้า")
    val capped = validateVocabImport(batch, nearFull)
    check(capped.added.map { it.word } == listOf("Word64"))
    check(capped.stoppedAtLimit)
}

private fun testEngineCompatibility() {
    val entries = (1..64).map { VocabEntry("Term$it", listOf("คำ$it", "เสียง$it", "ทับศัพท์$it")) }
    val serialized = serializeVocabList(entries)
    check(keywordListValid(serialized))
}

private fun testByomKeywordVerifiersAndModelValidation() {
    val tmp = Files.createTempDirectory("tb-byom-android-").toFile()
    try {
        // Missing verifiers -> false and verify throws
        val empty = File(tmp, "empty").apply { mkdirs() }
        check(!ModelFiles.hasVerifiedKeywordVerifiers(empty))
        check(runCatching { ModelFiles.verifyKeywordVerifiers(empty) }.isFailure)

        // Corrupt verifier rejected
        val corrupt = File(tmp, "corrupt").apply { mkdirs() }
        for (asset in ModelFiles.KEYWORD_VERIFIERS) {
            corrupt.resolve(asset.name).writeBytes(ByteArray(16) { 0x42 })
        }
        check(!ModelFiles.hasVerifiedKeywordVerifiers(corrupt))
        check(runCatching { ModelFiles.verifyKeywordVerifiers(corrupt) }.isFailure)

        // If local workspace has verified exports & verifiers, run full real-file checks too
        val repoRoot = File(System.getProperty("user.dir"))
        val batchSrc = File(repoRoot, "artifacts/edge-export")
        val streamSrc = File(repoRoot, "artifacts/wo006-streaming/edge-streaming-f32")
        val verSrc = File(repoRoot, "artifacts/src/typhoon-asr-inference/models/typhoon-asr-edge")
        if (batchSrc.isDirectory && streamSrc.isDirectory && verSrc.isDirectory) {
            // Valid 4-file batch & streaming verify cleanly
            val batchClean = File(tmp, "edge-clean").apply { mkdirs() }
            for (a in ModelFiles.assets(EDGE)) batchSrc.resolve(a.name).copyTo(batchClean.resolve(a.name))
            val streamClean = File(tmp, "stream-clean").apply { mkdirs() }
            for (a in ModelFiles.assets(STREAMING)) streamSrc.resolve(a.name).copyTo(streamClean.resolve(a.name))
            ModelFiles.verify(batchClean, EDGE)
            ModelFiles.verify(streamClean, STREAMING)
            // Swapped batch <-> streaming rejected with clear message
            val swapErr1 = runCatching { ModelFiles.verify(streamClean, EDGE) }.exceptionOrNull()
            check(swapErr1 != null && swapErr1.message.orEmpty().contains("Streaming"))
            val swapErr2 = runCatching { ModelFiles.verify(batchClean, STREAMING) }.exceptionOrNull()
            check(swapErr2 != null && swapErr2.message.orEmpty().contains("Typhoon ASR Edge"))

            // Standalone local keyword verifier prepare + publishReplace
            val stagedKws = ModelFiles.prepareKeywordVerifiers(tmp) { asset ->
                verSrc.resolve(asset.name).inputStream()
            }
            val destKws = File(tmp, "edge-keywords")
            ModelFiles.publishReplace(stagedKws, destKws)
            check(ModelFiles.hasVerifiedKeywordVerifiers(destKws))

            // Batch Edge with optional local keyword verifiers alongside 4 model files
            val combined = File(tmp, "edge-combined").apply { mkdirs() }
            for (a in ModelFiles.assets(EDGE)) batchSrc.resolve(a.name).copyTo(combined.resolve(a.name))
            for (v in ModelFiles.KEYWORD_VERIFIERS) verSrc.resolve(v.name).copyTo(combined.resolve(v.name))
            ModelFiles.verify(combined, EDGE)
            check(ModelFiles.hasVerifiedKeywordVerifiers(combined))

            // Partial (1 of 2) verifier file rejected
            val partial = File(tmp, "edge-partial").apply { mkdirs() }
            for (a in ModelFiles.assets(EDGE)) batchSrc.resolve(a.name).copyTo(partial.resolve(a.name))
            verSrc.resolve("kws_verifier.json").copyTo(partial.resolve("kws_verifier.json"))
            check(runCatching { ModelFiles.verify(partial, EDGE) }.isFailure)
        }
    } finally {
        tmp.deleteRecursively()
    }
}
