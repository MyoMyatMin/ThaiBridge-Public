import Foundation

@main
struct VocabularyTests {
    static func main() {
        testRoundTripAndUnicode()
        testValidationRules()
        testImportConflictPreviewAndLimit()
        testEdgeParserCompatibility()
        print("PASS: macOS vocabulary round-trip, Unicode NFC, validation, import conflict preview, 64-limit, and Edge compatibility.")
    }

    private static func testRoundTripAndUnicode() {
        let raw = [
            "Kubernetes = คูเบอร์เนทิส | คูเบอเนทีส",
            "Typhoon",
            "PostgreSQL = โพสต์เกรสคิวแอล | โพสต์เกรส | พีจี"
        ].joined(separator: "\n")
        let parsed = VocabularyCodec.parse(raw)
        precondition(parsed.count == 3)
        precondition(parsed[0].word == "Kubernetes" && parsed[0].pronunciations == ["คูเบอร์เนทิส", "คูเบอเนทีส"])
        precondition(parsed[1].word == "Typhoon" && parsed[1].pronunciations.isEmpty)
        precondition(parsed[2].word == "PostgreSQL" && parsed[2].pronunciations.count == 3)

        let serialized = VocabularyCodec.serialize(parsed)
        precondition(serialized == raw)
        precondition(validKeywordList(serialized))

        // Empty pronunciations around '|' are stripped cleanly.
        let messy = VocabularyCodec.parse("  Docker  =  ด็อกเกอร์ |  | ดอกเกอร์  ")
        precondition(messy.count == 1 && messy[0].word == "Docker" && messy[0].pronunciations == ["ด็อกเกอร์", "ดอกเกอร์"])
    }

    private static func testValidationRules() {
        let existing = [VocabEntry(word: "Kubernetes", pronunciations: ["คูเบอร์เนทิส"])]
        precondition(VocabularyCodec.validate(word: "", pronunciations: [], existing: existing) != nil)
        precondition(VocabularyCodec.validate(word: "Bad|Name", pronunciations: [], existing: existing) != nil)
        precondition(VocabularyCodec.validate(word: "Bad=Name", pronunciations: [], existing: existing) != nil)
        precondition(VocabularyCodec.validate(word: "kubernetes", pronunciations: [], existing: existing) != nil)
        // Editing the same ID allows keeping the same keyword.
        precondition(VocabularyCodec.validate(word: "Kubernetes", pronunciations: ["คูเบอร์เนทิส"], skipID: existing[0].id, existing: existing) == nil)
        precondition(VocabularyCodec.validate(word: String(repeating: "a", count: 121), pronunciations: [], existing: existing) != nil)
        precondition(VocabularyCodec.validate(word: "Valid", pronunciations: ["1", "2", "3", "4"], existing: existing) != nil)
        precondition(VocabularyCodec.validate(word: "Valid", pronunciations: ["bad|pron"], existing: existing) != nil)
        precondition(VocabularyCodec.validate(word: "Valid", pronunciations: ["พ1", "", "พ2"], existing: existing) == nil)
    }

    private static func testImportConflictPreviewAndLimit() {
        let existing = [
            VocabEntry(word: "Kubernetes", pronunciations: ["คูเบอร์เนทิส"]),
            VocabEntry(word: "Docker", pronunciations: ["ด็อกเกอร์"])
        ]
        let lines = [
            "kubernetes = คูเบอ",
            "Rust = รัสต์",
            "rust = รัส",
            "= ไม่มีคำหลัก",
            "Bad|Word = พ",
            "TooMany = พ1 | พ2 | พ3 | พ4",
            "GraphQL = กราฟคิวแอล | กราฟ"
        ]
        let preview = VocabularyCodec.previewImport(lines: lines, existing: existing)
        precondition(preview.added.map(\.word) == ["Rust", "GraphQL"])
        precondition(preview.duplicates == ["kubernetes", "rust"])
        precondition(preview.invalid.count == 3)
        precondition(!preview.stoppedAtLimit)

        let nearFull = (1...63).map { VocabEntry(word: "Word\($0)", pronunciations: []) }
        let capped = VocabularyCodec.previewImport(lines: ["Word64 = หกสี่", "Word65 = หกห้า"], existing: nearFull)
        precondition(capped.added.map(\.word) == ["Word64"])
        precondition(capped.stoppedAtLimit)
    }

    private static func testEdgeParserCompatibility() {
        let entries = (1...64).map { VocabEntry(word: "Term\($0)", pronunciations: ["คำ\($0)", "เสียง\($0)", "ทับศัพท์\($0)"]) }
        let serialized = VocabularyCodec.serialize(entries)
        precondition(validKeywordList(serialized))
    }
}
