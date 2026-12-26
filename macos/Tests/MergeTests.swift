import Foundation

@main
struct MergeTests {
    static func main() throws {
        let fm = FileManager.default
        let root = fm.temporaryDirectory.appendingPathComponent("thaibridge-merge-" + UUID().uuidString)
        defer { try? fm.removeItem(at: root) }
        let store = try LocalStore(root: root)

        func makeSession(_ title: String, source: String, frames: Int) throws -> Session {
            var session = Session(title: title, source: source)
            session.frames = frames
            session.status = .completed
            try store.begin(session)
            return session
        }

        let s1 = try makeSession("First session", source: "App A", frames: 32_000)
        try store.save(Segment(id: 1, start: 0, end: 16_000, original: "alpha"), for: s1.id)
        try store.save(Segment(id: 2, start: 16_000, end: 32_000, original: "beta", edited: "Beta edited", boosted: "Boosted beta"), for: s1.id)

        var s2 = try makeSession("Second session", source: "App B", frames: 16_000)
        s2.modelID = "other-model"
        s2.modelVersion = "other-version"
        s2.engine = "other-engine"
        try store.save(s2)
        try store.save(Segment(id: 1, start: 0, end: 8_000, original: "gamma"), for: s2.id)
        try store.save(Segment(id: 2, start: 8_000, end: 16_000, original: "delta"), for: s2.id)

        let segments1 = try store.segmentsForMerge(s1.id)
        let segments2 = try store.segmentsForMerge(s2.id)
        let started = Date(timeIntervalSinceReferenceDate: 0)

        try Data("keep audio untouched".utf8).write(to: store.pending(s1.id).appendingPathComponent("1.pcm"))
        func snapshot(_ id: UUID) throws -> [String: Data] {
            let enumerator = fm.enumerator(at: store.folder(id), includingPropertiesForKeys: [.isRegularFileKey])!
            var files: [String: Data] = [:]
            for case let url as URL in enumerator where try url.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true {
                files[url.path] = try Data(contentsOf: url)
            }
            return files
        }
        let before = try [snapshot(s1.id), snapshot(s2.id)]

        // Continuous timestamps: rebased, sequential ids, source references and mixed model identity.
        let merged = try mergeSessions(sources: [s1, s2],
                                   segmentsBySession: [s1.id: segments1, s2.id: segments2],
                                   title: "Merged review", started: started, continuous: true)
        precondition(merged.session.title == "Merged review")
        precondition(merged.session.source == "Merged from 2 sessions")
        precondition(merged.session.started == started)
        precondition(merged.session.status == .completed)
        precondition(merged.session.frames == 48_000)
        precondition(merged.session.cursor == 0)
        precondition(merged.session.modelID == "mixed" && merged.session.modelName == "Mixed models")
        precondition(merged.session.mergedModels == [TranscriptModel(s1), TranscriptModel(s2)])
        precondition(merged.session.modelDetails.contains("other-version"))
        precondition(merged.session.mergedSources == [s1.id, s2.id])
        precondition(merged.segments.map(\.id) == [1, 2, 3, 4])
        let preserved = merged.segments[1]
        precondition(preserved.original == "beta" && preserved.boosted == "Boosted beta" && preserved.text == "Beta edited")
        precondition(preserved.origin == SegmentOrigin(sessionID: s1.id, segmentID: 2,
            start: 16_000, end: 32_000, model: TranscriptModel(s1)))
        precondition(merged.segments[2].origin?.start == 0 && merged.segments[2].start == 32_000)
        precondition(merged.segments[3].timestamp == "00:02–00:03")

        // Non-continuous: each source keeps its original timestamps.
        let split = try mergeSessions(sources: [s1, s2],
                                  segmentsBySession: [s1.id: segments1, s2.id: segments2],
                                  title: "Split review", started: started, continuous: false)
        precondition(split.segments[2].start == 0 && split.segments[2].end == 8_000)
        precondition(split.segments[3].start == 8_000 && split.segments[3].end == 16_000)
        precondition(split.segments[3].timestamp == "00:00–00:01")

        // Reordered sources follow the chosen order and retain each source attribution.
        let reordered = try mergeSessions(sources: [s2, s1],
                                      segmentsBySession: [s1.id: segments1, s2.id: segments2],
                                      title: "Reordered", started: started, continuous: true)
        precondition(reordered.session.modelID == "mixed")
        precondition(reordered.segments[0].origin?.sessionID == s2.id)
        precondition(reordered.segments[2].origin?.sessionID == s1.id)
        precondition(reordered.segments[2].start == 16_000 && reordered.segments[2].end == 32_000)

        // Round trip through the store preserves the merge, including source references.
        try store.publishMerge(merged)
        precondition(!fm.fileExists(atPath: store.pending(merged.session.id).path))
        // A collision fails without overwriting the first published merge.
        do {
            try store.publishMerge(merged)
            preconditionFailure("A published merge was overwritten.")
        } catch {}
        let stages = try fm.contentsOfDirectory(atPath: root.path)
        precondition(!stages.contains { $0.hasPrefix(".merge-") })
        let back = try store.segments(merged.session.id)
        precondition(back == merged.segments)
        let data = try Data(contentsOf: store.folder(merged.session.id).appendingPathComponent("session.json"))
        let decoded = try JSONDecoder().decode(Session.self, from: data)
        precondition(decoded.frames == 48_000 && decoded.status == .completed)

        let nested = try mergeSessions(sources: [merged.session, s2],
            segmentsBySession: [merged.session.id: back, s2.id: segments2],
            title: "Nested", started: started, continuous: true)
        precondition(nested.session.mergedSources == [merged.session.id, s2.id])
        precondition(nested.segments[1].origin == preserved.origin)
        var sameModel = s2
        sameModel.modelID = s1.modelID
        sameModel.modelVersion = s1.modelVersion
        sameModel.engine = s1.engine
        let homogeneous = try mergeSessions(sources: [s1, sameModel],
            segmentsBySession: [s1.id: segments1, s2.id: segments2],
            title: "Same model", started: started, continuous: true)
        precondition(homogeneous.session.mergedModels == [TranscriptModel(s1)])
        sameModel.modelVersion = "next-version"
        sameModel.status = .interrupted
        let mixedVersions = try mergeSessions(sources: [s1, sameModel],
            segmentsBySession: [s1.id: segments1, s2.id: segments2],
            title: "Different versions", started: started, continuous: true)
        precondition(mixedVersions.session.modelName == "Mixed models")
        precondition(mixedVersions.session.issue != nil && mixedVersions.session.status == .interrupted)
        precondition((try? mergeSessions(sources: [s1, s1], segmentsBySession: [s1.id: segments1],
            title: "Duplicate", started: started, continuous: true)) == nil)
        precondition((try? mergeSessions(sources: [s1, s2], segmentsBySession: [s1.id: segments1],
            title: "Missing source", started: started, continuous: true)) == nil)

        // Compare all original metadata, segment and pending-audio bytes.
        let after = try [snapshot(s1.id), snapshot(s2.id)]
        precondition(before == after)
        let again1 = try store.segments(s1.id)
        let again2 = try store.segments(s2.id)
        precondition(again1 == segments1)
        precondition(again2 == segments2)
        precondition(fm.fileExists(atPath: store.pending(s1.id).path))
        precondition(fm.fileExists(atPath: store.pending(s2.id).path))

        let damaged = try makeSession("Malformed", source: "Synthetic", frames: 16_000)
        let invalidFile = store.folder(damaged.id).appendingPathComponent("segment-000000001.json")
        try Data("{broken".utf8).write(to: invalidFile)
        precondition((try? store.segmentsForMerge(damaged.id)) == nil)

        let abandoned = root.appendingPathComponent(".merge-\(UUID().uuidString)")
        try fm.createDirectory(at: abandoned, withIntermediateDirectories: false)
        try Data("partial stage".utf8).write(to: abandoned.appendingPathComponent("session.json"))
        let recovery = try store.recover()
        precondition(!fm.fileExists(atPath: abandoned.path))
        precondition(recovery.sessions.map(\.id).contains(merged.session.id))

        print("PASS: merge creates a completed session with rebased or original timestamps, preserves source-session references, original text, edits, model attribution, and leaves sources untouched.")
    }
}
