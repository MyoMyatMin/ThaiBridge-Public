import Foundation

@main
struct RecoveryTests {
    static func main() throws {
        let fm = FileManager.default
        let root = fm.temporaryDirectory.appendingPathComponent("thaibridge-recovery-" + UUID().uuidString)
        defer { try? fm.removeItem(at: root) }
        let store = try LocalStore(root: root)
        let pcm = Data(repeating: 0, count: 320)
        let corrupt = Data("{broken".utf8)

        func makeSession(_ title: String) throws -> Session {
            let session = Session(title: title, source: "Synthetic fixture")
            try store.begin(session)
            try pcm.write(to: store.pending(session.id).appendingPathComponent("1.pcm"))
            return session
        }

        var healthy = try makeSession("Healthy")
        healthy.cursor = 1
        try store.save(healthy)
        let original = Segment(id: 1, start: 0, end: 16_000, original: "original", edited: "edit", boosted: "boosted")
        try store.save(original, for: healthy.id)

        let damagedHeader = try makeSession("Damaged metadata")
        try store.save(original, for: damagedHeader.id)
        try corrupt.write(to: store.folder(damagedHeader.id).appendingPathComponent("session.json"))

        var damagedChunk = try makeSession("Damaged segment")
        damagedChunk.status = .completed
        try store.save(damagedChunk)
        try store.save(original, for: damagedChunk.id)
        try corrupt.write(to: store.folder(damagedChunk.id).appendingPathComponent("segment-000000002.json"))
        let oldSegment = Data(#"{"id":3,"start":32000,"end":48000,"original":"readable tail"}"#.utf8)
        let tail = try JSONDecoder().decode(Segment.self, from: oldSegment)
        precondition(tail.boosted == nil && tail.text == "readable tail")
        precondition(original.text == "edit" && original.boosted == "boosted" && original.original == "original")
        precondition(validKeywordList("ThaiBridge = ไทยบริดจ์ | ไทบริดจ์") && !validKeywordList("term = "))
        precondition(!validKeywordList(Array(repeating: "term", count: 65).joined(separator: "\n")))
        try store.save(tail, for: damagedChunk.id)

        let orphan = try makeSession("Missing metadata and transcript")
        try fm.removeItem(at: store.folder(orphan.id).appendingPathComponent("session.json"))

        let recovery = try store.recover()
        let sessions = Dictionary(uniqueKeysWithValues: recovery.sessions.map { ($0.id, $0) })
        let health = sessions[healthy.id]
        precondition(health?.cursor == 1 && health?.status == .interrupted)
        let repaired = sessions[damagedHeader.id]
        precondition(repaired?.title == "Recovered session" && repaired?.modelVersion == "unknown")
        let partial = sessions[damagedChunk.id]
        precondition(partial?.status == .interrupted && partial?.frames == 48_000)
        precondition(sessions[orphan.id] == nil && recovery.warnings == 1)
        let savedHealthy = try store.segments(healthy.id)
        let savedRepaired = try store.segments(damagedHeader.id)
        let savedPartial = try store.segments(damagedChunk.id)
        precondition(savedHealthy == [original] && savedRepaired == [original] && savedPartial == [original, tail])
        for session in [healthy, damagedHeader, damagedChunk, orphan] {
            precondition(!fm.fileExists(atPath: store.pending(session.id).path))
        }
        let files = try fm.contentsOfDirectory(at: store.folder(damagedHeader.id), includingPropertiesForKeys: nil)
        let archived = files.filter { $0.lastPathComponent.hasPrefix("session-corrupt-") }
        precondition(archived.count == 1)
        let archivedBytes = try Data(contentsOf: archived[0])
        precondition(archivedBytes == corrupt)
        let again = try store.recover()
        precondition(again.sessions.count == 3)
        precondition(again.sessions.first { $0.id == damagedChunk.id }?.issue == partial?.issue)
        print("PASS: isolated corrupt and missing metadata, retained original/edit and later segments, removed pending audio, and repeated recovery safely.")
    }
}
