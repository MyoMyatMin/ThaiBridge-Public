package org.thaibridge.app

import java.text.Normalizer
import java.util.Locale

internal const val VOCAB_MAX_KEYWORDS = 64
internal const val VOCAB_MAX_PRONS = 3
internal const val VOCAB_MAX_FORM_LEN = 120

internal data class VocabEntry(val word: String, val prons: List<String>)

internal data class VocabImportResult(
    val added: List<VocabEntry>,
    val duplicates: List<String>,
    val invalid: List<Pair<String, String>>,
    val stoppedAtLimit: Boolean
)

private fun normalizeVocabForm(raw: String): String =
    Normalizer.normalize(raw.trim(), Normalizer.Form.NFC)

private fun vocabKey(word: String): String =
    normalizeVocabForm(word).lowercase(Locale.ROOT)

internal fun parseVocabList(text: String): List<VocabEntry> =
    text.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        val parts = line.split('=', limit = 2)
        val word = normalizeVocabForm(parts[0])
        val prons = if (parts.size > 1) {
            parts[1].split('|').map(::normalizeVocabForm).filter { it.isNotEmpty() }
        } else {
            emptyList()
        }
        if (word.isEmpty()) null else VocabEntry(word, prons.take(VOCAB_MAX_PRONS))
    }.toList()

internal fun serializeVocabList(entries: List<VocabEntry>): String =
    entries.joinToString("\n") { entry ->
        val word = normalizeVocabForm(entry.word)
        val prons = entry.prons.map(::normalizeVocabForm).filter { it.isNotEmpty() }
        if (prons.isEmpty()) word else "$word = ${prons.joinToString(" | ")}"
    }

internal fun validateVocabEntry(
    word: String,
    prons: List<String>,
    skipIdx: Int?,
    existing: List<VocabEntry>
): String? {
    val w = normalizeVocabForm(word)
    if (w.isEmpty()) return "Keyword cannot be empty."
    if (w.contains('|') || w.contains('=')) return "Remove '|' and '=' from the keyword field."
    if (w.length > VOCAB_MAX_FORM_LEN) return "Keyword exceeds $VOCAB_MAX_FORM_LEN characters."
    val key = vocabKey(w)
    val dup = existing.withIndex().any { (i, k) -> i != skipIdx && vocabKey(k.word) == key }
    if (dup) return "\"$w\" is already in the list."
    val cleanProns = prons.map(::normalizeVocabForm).filter { it.isNotEmpty() }
    if (cleanProns.size > VOCAB_MAX_PRONS) return "Maximum $VOCAB_MAX_PRONS pronunciations per keyword."
    for (p in cleanProns) {
        if (p.contains('|') || p.contains('=')) return "Remove '|' and '=' from pronunciations."
        if (p.length > VOCAB_MAX_FORM_LEN) return "Pronunciation exceeds $VOCAB_MAX_FORM_LEN characters."
    }
    return null
}

/**
 * Validates an import or bulk-paste batch against the current list without mutating it.
 * Separates duplicates/conflicts from malformed entries so the user can preview changes
 * before saving. Never silently overwrites existing keywords.
 */
internal fun validateVocabImport(lines: List<String>, existing: List<VocabEntry>): VocabImportResult {
    val added = mutableListOf<VocabEntry>()
    val duplicates = mutableListOf<String>()
    val invalid = mutableListOf<Pair<String, String>>()
    val working = existing.toMutableList()
    var stoppedAtLimit = false

    for (rawLine in lines) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        val parts = line.split('=', limit = 2)
        val word = normalizeVocabForm(parts[0])
        val rawProns = if (parts.size > 1) parts[1].split('|').map(::normalizeVocabForm) else emptyList()
        val prons = rawProns.filter { it.isNotEmpty() }

        if (word.isEmpty()) {
            invalid += line to "Keyword cannot be empty."
            continue
        }
        if (word.contains('|') || word.contains('=')) {
            invalid += line to "Remove '|' and '=' from the keyword field."
            continue
        }
        if (word.length > VOCAB_MAX_FORM_LEN) {
            invalid += line to "Keyword exceeds $VOCAB_MAX_FORM_LEN characters."
            continue
        }
        if (prons.size > VOCAB_MAX_PRONS) {
            invalid += line to "Maximum $VOCAB_MAX_PRONS pronunciations per keyword."
            continue
        }
        val badPron = prons.firstOrNull { it.contains('|') || it.contains('=') || it.length > VOCAB_MAX_FORM_LEN }
        if (badPron != null) {
            invalid += line to if (badPron.length > VOCAB_MAX_FORM_LEN) {
                "Pronunciation exceeds $VOCAB_MAX_FORM_LEN characters."
            } else {
                "Remove '|' and '=' from pronunciations."
            }
            continue
        }

        val key = vocabKey(word)
        if (working.any { vocabKey(it.word) == key }) {
            duplicates += word
            continue
        }
        if (working.size >= VOCAB_MAX_KEYWORDS) {
            stoppedAtLimit = true
            continue
        }
        val entry = VocabEntry(word, prons)
        working += entry
        added += entry
    }
    return VocabImportResult(added, duplicates, invalid, stoppedAtLimit)
}
