import Foundation

struct MergePlan {
    let session: Session
    let segments: [Segment]
}

/// Plans a transcript-only copy in the chosen order. Native timestamps and
/// attribution travel with each segment, including through a subsequent merge.
func mergeSessions(sources: [Session], segmentsBySession: [UUID: [Segment]],
                   title: String, started: Date, continuous: Bool) throws -> MergePlan {
    let title = title.trimmingCharacters(in: .whitespacesAndNewlines)
    guard sources.count >= 2, Set(sources.map(\.id)).count == sources.count, !title.isEmpty else {
        throw BridgeError("Choose at least two distinct sessions and enter a name.")
    }
    var session = Session(title: title, source: "Merged from \(sources.count) sessions")
    session.started = started
    session.mergedSources = sources.map(\.id)
    var models: [TranscriptModel] = []
    var seenModels: Set<TranscriptModel> = []
    var segments: [Segment] = []
    var duration = 0

    for source in sources {
        guard !source.status.isOpen, let input = segmentsBySession[source.id], !input.isEmpty else {
            throw BridgeError("Only saved sessions with finalized transcript segments can be merged.")
        }
        let span = max(source.frames, input.map(\.end).max() ?? 0)
        let (total, overflow) = duration.addingReportingOverflow(span)
        guard !overflow else { throw BridgeError("The combined duration is too large.") }
        let offset = continuous ? duration : 0
        for segment in input.sorted(by: { $0.id < $1.id }) {
            let origin = segment.origin ?? SegmentOrigin(sessionID: source.id, segmentID: segment.id,
                start: segment.start, end: segment.end, model: TranscriptModel(source))
            if seenModels.insert(origin.model).inserted { models.append(origin.model) }
            segments.append(Segment(id: segments.count + 1, start: offset + segment.start,
                end: offset + segment.end, original: segment.original, edited: segment.edited,
                failure: segment.failure, boosted: segment.boosted, origin: origin))
        }
        duration = total
    }
    session.frames = duration
    session.mergedModels = models
    session.modelID = models.count == 1 ? models[0].id : "mixed"
    session.modelVersion = models.count == 1 ? models[0].version : "mixed"
    session.engine = models.count == 1 ? models[0].engine : "mixed"
    let incomplete = sources.contains { $0.status == .interrupted || $0.issue != nil } ||
        segments.contains { $0.failure != nil }
    session.status = incomplete ? .interrupted : .completed
    if incomplete { session.issue = "One or more sources are incomplete. This merge contains their saved transcript sections." }
    return MergePlan(session: session, segments: segments)
}

extension LocalStore {
    func publishMerge(_ plan: MergePlan) throws {
        let fm = FileManager.default
        let stage = root.appendingPathComponent(".merge-\(plan.session.id.uuidString)", isDirectory: true)
        try fm.createDirectory(at: stage, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
        defer { try? fm.removeItem(at: stage) }
        let encoder = JSONEncoder()
        for segment in plan.segments {
            let file = stage.appendingPathComponent(String(format: "segment-%09d.json", segment.id))
            try encoder.encode(segment).write(to: file, options: .atomic)
        }
        try encoder.encode(plan.session).write(to: stage.appendingPathComponent("session.json"), options: .atomic)
        try fm.moveItem(at: stage, to: folder(plan.session.id))
    }
}
