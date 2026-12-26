import Foundation

enum VocabularyLimits {
    static let maxKeywords = 64
    static let maxPronunciations = 3
    static let maxFormLength = 120
}

struct VocabEntry: Identifiable, Equatable, Sendable {
    var id = UUID()
    var word: String
    var pronunciations: [String]
}

struct VocabInvalidLine: Equatable, Sendable {
    let line: String
    let reason: String
}

struct VocabImportPreview: Equatable, Sendable {
    let added: [VocabEntry]
    let duplicates: [String]
    let invalid: [VocabInvalidLine]
    let stoppedAtLimit: Bool
}

enum VocabularyCodec {
    static func normalize(_ raw: String) -> String {
        raw.trimmingCharacters(in: .whitespacesAndNewlines).precomposedStringWithCanonicalMapping
    }

    static func key(_ word: String) -> String {
        normalize(word).lowercased()
    }

    static func parse(_ text: String) -> [VocabEntry] {
        text.split(whereSeparator: \.isNewline).compactMap { rawLine in
            let line = normalize(String(rawLine))
            guard !line.isEmpty else { return nil }
            let parts = line.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            let word = normalize(String(parts[0]))
            guard !word.isEmpty else { return nil }
            let prons: [String]
            if parts.count > 1 {
                prons = parts[1]
                    .split(separator: "|", omittingEmptySubsequences: false)
                    .map { normalize(String($0)) }
                    .filter { !$0.isEmpty }
            } else {
                prons = []
            }
            return VocabEntry(word: word, pronunciations: Array(prons.prefix(VocabularyLimits.maxPronunciations)))
        }
    }

    static func serialize(_ entries: [VocabEntry]) -> String {
        entries.map { entry in
            let word = normalize(entry.word)
            let prons = entry.pronunciations.map(normalize).filter { !$0.isEmpty }
            return prons.isEmpty ? word : "\(word) = \(prons.joined(separator: " | "))"
        }.joined(separator: "\n")
    }

    static func validate(
        word: String,
        pronunciations: [String],
        skipID: UUID? = nil,
        existing: [VocabEntry]
    ) -> String? {
        let w = normalize(word)
        if w.isEmpty { return "Keyword cannot be empty." }
        if w.contains("|") || w.contains("=") { return "Remove '|' and '=' from the keyword field." }
        if w.count > VocabularyLimits.maxFormLength {
            return "Keyword exceeds \(VocabularyLimits.maxFormLength) characters."
        }
        let targetKey = key(w)
        if existing.contains(where: { $0.id != skipID && key($0.word) == targetKey }) {
            return "\"\(w)\" is already in the list."
        }
        let cleanProns = pronunciations.map(normalize).filter { !$0.isEmpty }
        if cleanProns.count > VocabularyLimits.maxPronunciations {
            return "Maximum \(VocabularyLimits.maxPronunciations) pronunciations per keyword."
        }
        for pron in cleanProns {
            if pron.contains("|") || pron.contains("=") {
                return "Remove '|' and '=' from pronunciations."
            }
            if pron.count > VocabularyLimits.maxFormLength {
                return "Pronunciation exceeds \(VocabularyLimits.maxFormLength) characters."
            }
        }
        return nil
    }

    /// Validates an import or bulk-paste batch without mutating existing entries.
    /// Separates duplicates/conflicts from invalid lines for explicit user preview.
    static func previewImport(lines: [String], existing: [VocabEntry]) -> VocabImportPreview {
        var added: [VocabEntry] = []
        var duplicates: [String] = []
        var invalid: [VocabInvalidLine] = []
        var working = existing
        var stoppedAtLimit = false

        for raw in lines {
            let line = normalize(raw)
            guard !line.isEmpty else { continue }
            let parts = line.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            let word = normalize(String(parts[0]))
            let prons: [String]
            if parts.count > 1 {
                prons = parts[1]
                    .split(separator: "|", omittingEmptySubsequences: false)
                    .map { normalize(String($0)) }
                    .filter { !$0.isEmpty }
            } else {
                prons = []
            }

            if word.isEmpty {
                invalid.append(VocabInvalidLine(line: line, reason: "Keyword cannot be empty."))
                continue
            }
            if word.contains("|") || word.contains("=") {
                invalid.append(VocabInvalidLine(line: line, reason: "Remove '|' and '=' from the keyword field."))
                continue
            }
            if word.count > VocabularyLimits.maxFormLength {
                invalid.append(VocabInvalidLine(line: line, reason: "Keyword exceeds \(VocabularyLimits.maxFormLength) characters."))
                continue
            }
            if prons.count > VocabularyLimits.maxPronunciations {
                invalid.append(VocabInvalidLine(line: line, reason: "Maximum \(VocabularyLimits.maxPronunciations) pronunciations per keyword."))
                continue
            }
            if let bad = prons.first(where: { $0.contains("|") || $0.contains("=") || $0.count > VocabularyLimits.maxFormLength }) {
                let reason = bad.count > VocabularyLimits.maxFormLength
                    ? "Pronunciation exceeds \(VocabularyLimits.maxFormLength) characters."
                    : "Remove '|' and '=' from pronunciations."
                invalid.append(VocabInvalidLine(line: line, reason: reason))
                continue
            }

            let k = key(word)
            if working.contains(where: { key($0.word) == k }) {
                duplicates.append(word)
                continue
            }
            if working.count >= VocabularyLimits.maxKeywords {
                stoppedAtLimit = true
                continue
            }
            let entry = VocabEntry(word: word, pronunciations: prons)
            working.append(entry)
            added.append(entry)
        }

        return VocabImportPreview(
            added: added,
            duplicates: duplicates,
            invalid: invalid,
            stoppedAtLimit: stoppedAtLimit
        )
    }
}
