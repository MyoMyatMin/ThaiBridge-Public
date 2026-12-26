import CryptoKit
import Foundation
import Darwin

let sampleRate = 16_000

struct BridgeError: LocalizedError {
    var errorDescription: String?
    init(_ message: String) { errorDescription = message }
}

struct EdgeModel {
    static let id = "typhoon-asr-edge"
    static let name = "Typhoon ASR Edge"
    static let version = "da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8"
    static let runtime = "Typhoon Rust @ 0974c697eea4070981d3eb13adced1e06113a1d3"
    static let files = [
        "config.json": "b4db5767e8d2b81215966e0676901c3c0c0ca3b3f27a33072b136ea36b627419",
        "model.safetensors": "b8c0092a3bc1a9f900614ca077f8dcd625c1649949f48cfe739498ee91c13306",
        "tokenizer.json": "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea",
        "vocab.json": "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc"
    ]
    static var bundled: URL? {
        guard let directory = Bundle.main.resourceURL?.appendingPathComponent("Edge"),
              FileManager.default.fileExists(atPath: directory.appendingPathComponent("model.safetensors").path)
        else { return nil }
        return directory
    }

    static func verify(_ directory: URL) throws {
        for (name, checksum) in files {
            let url = directory.appendingPathComponent(name)
            guard try url.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile == true else {
                throw BridgeError("Missing model file: \(name)")
            }
            let handle = try FileHandle(forReadingFrom: url)
            defer { try? handle.close() }
            var hash = SHA256()
            while let block = try handle.read(upToCount: 1_048_576), !block.isEmpty {
                hash.update(data: block)
            }
            let actual = hash.finalize().map { String(format: "%02x", $0) }.joined()
            guard actual == checksum else { throw BridgeError("Model checksum did not match: \(name)") }
        }
    }

    static func install(from directory: URL, in root: URL) throws -> URL {
        let staged = root.appendingPathComponent(".model-\(UUID().uuidString)")
        let destination = root.appendingPathComponent("Edge")
        try LocalStore.privateDirectory(staged)
        defer { try? FileManager.default.removeItem(at: staged) }
        for name in files.keys {
            try FileManager.default.copyItem(at: directory.appendingPathComponent(name),
                                             to: staged.appendingPathComponent(name))
        }
        try verify(staged)
        if FileManager.default.fileExists(atPath: destination.path) {
            _ = try FileManager.default.replaceItemAt(destination, withItemAt: staged)
        } else {
            try FileManager.default.moveItem(at: staged, to: destination)
        }
        return destination
    }
}

final class EdgeDecoder: @unchecked Sendable {
    private let handle: UnsafeMutableRawPointer
    init(directory: URL) throws {
        guard let model = directory.path.withCString({ tb_open($0) }) else {
            throw BridgeError("Typhoon could not load the local model.")
        }
        handle = model
    }
    deinit { tb_close(handle) }

    func decode(_ data: Data) throws -> String {
        let result = data.withUnsafeBytes { raw -> UnsafeMutablePointer<CChar>? in
            guard !raw.isEmpty else { return nil }
            // Data does not promise Int16 alignment. Copy into typed storage before crossing FFI.
            var pcm = [Int16](repeating: 0, count: raw.count / 2)
            pcm.withUnsafeMutableBytes { $0.copyBytes(from: raw) }
            return pcm.withUnsafeBufferPointer { tb_pcm(handle, $0.baseAddress, $0.count) }
        }
        return try text(result)
    }

    func decode(wav path: String) throws -> String {
        try text(path.withCString { tb_wav(handle, $0) })
    }

    private func text(_ pointer: UnsafeMutablePointer<CChar>?) throws -> String {
        guard let pointer else { throw BridgeError("Typhoon could not decode this segment.") }
        defer { tb_free(pointer) }
        return String(cString: pointer).trimmingCharacters(in: .whitespacesAndNewlines)
    }
}

struct AudioSource: Identifiable, Equatable {
    let id: Int32
    let name: String
    let bundleID: String
}

enum SessionStatus: String, Codable {
    case recording, paused, processing, completed, interrupted
    var label: String { rawValue.capitalized }
    var isOpen: Bool { self == .recording || self == .paused || self == .processing }
}

struct Bookmark: Identifiable, Codable {
    var id = UUID()
    let frame: Int
}

struct Session: Identifiable, Codable {
    var id = UUID()
    var title: String
    var started = Date()
    let source: String
    var modelID = EdgeModel.id
    var modelVersion = EdgeModel.version
    var engine = EdgeModel.runtime
    var status = SessionStatus.recording
    var frames = 0
    var cursor = 0
    var bookmarks: [Bookmark] = []
    var issue: String?

    enum CodingKeys: String, CodingKey {
        case id, title, started, source, modelID, modelVersion, engine, status, frames, cursor, bookmarks, issue
    }

    init(title: String, source: String) {
        self.title = title
        self.source = source
    }


}

struct Segment: Identifiable, Codable, Equatable {
    let id: Int
    let start: Int
    let end: Int
    let original: String
    var edited: String? = nil
    var failure: String? = nil
    var text: String { failure.map { "[Transcription unavailable: \($0)]" } ?? edited ?? original }
    var timestamp: String { "\(clockTime(start))–\(clockTime(end))" }
}

func clockTime(_ frames: Int) -> String {
    let seconds = max(0, frames) / sampleRate
    if seconds >= 3600 { return String(format: "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60) }
    return String(format: "%02d:%02d", seconds / 60, seconds % 60)
}

struct LocalStore: Sendable {
    let root: URL

    init(root: URL? = nil) throws {
        if let root { self.root = root } else {
            self.root = try FileManager.default.url(for: .applicationSupportDirectory,
                                                    in: .userDomainMask, appropriateFor: nil, create: true)
                .appendingPathComponent("ThaiBridge", isDirectory: true)
        }
        try Self.privateDirectory(self.root)
        var privateRoot = self.root
        try privateRoot.setResourceValues(URLResourceValues.excludedFromBackup)
    }

    static func privateDirectory(_ url: URL) throws {
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true,
                                               attributes: [.posixPermissions: 0o700])
    }

    var importedModel: URL {
        root.appendingPathComponent("Edge", isDirectory: true)
    }

    func folder(_ id: UUID) -> URL { root.appendingPathComponent(id.uuidString, isDirectory: true) }
    func pending(_ id: UUID) -> URL { folder(id).appendingPathComponent("pending", isDirectory: true) }
    func begin(_ session: Session) throws {
        try Self.privateDirectory(folder(session.id))
        try Self.privateDirectory(pending(session.id))
        try save(session)
    }

    func save(_ session: Session) throws {
        try JSONEncoder().encode(session).write(to: folder(session.id).appendingPathComponent("session.json"), options: .atomic)
    }

    func save(_ segment: Segment, for id: UUID) throws {
        let url = folder(id).appendingPathComponent(String(format: "segment-%09d.json", segment.id))
        try JSONEncoder().encode(segment).write(to: url, options: .atomic)
    }

    func segments(_ id: UUID) throws -> [Segment] {
        try readSegments(id).segments
    }

    private func readSegments(_ id: UUID) throws -> (segments: [Segment], damaged: Bool) {
        let paths = try FileManager.default.contentsOfDirectory(
            at: folder(id), includingPropertiesForKeys: [.isRegularFileKey, .isSymbolicLinkKey]
        )
        var segments: [Segment] = []
        var damaged = false
        for path in paths where path.lastPathComponent.hasPrefix("segment-") && path.pathExtension == "json" {
            let values = try? path.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
            guard values?.isRegularFile == true, values?.isSymbolicLink != true,
                  let data = try? Data(contentsOf: path),
                  let segment = try? JSONDecoder().decode(Segment.self, from: data),
                  path.lastPathComponent == String(format: "segment-%09d.json", segment.id),
                  segment.id > 0, segment.start >= 0, segment.end >= segment.start else {
                damaged = true
                continue
            }
            segments.append(segment)
        }
        return (segments.sorted { $0.id < $1.id }, damaged)
    }

    func recover() throws -> (sessions: [Session], warnings: Int) {
        let keys: Set<URLResourceKey> = [.isDirectoryKey, .isSymbolicLinkKey, .creationDateKey]
        let folders = try FileManager.default.contentsOfDirectory(at: root, includingPropertiesForKeys: Array(keys))
        var sessions: [Session] = []
        var warnings = 0
        for dir in folders {
            guard let id = UUID(uuidString: dir.lastPathComponent),
                  dir.lastPathComponent == id.uuidString,
                  let values = try? dir.resourceValues(forKeys: keys),
                  values.isDirectory == true, values.isSymbolicLink != true else { continue }

            var cleanupFailed = false
            do { try clearPending(id) }
            catch {
                warnings += 1
                cleanupFailed = true
            }

            do {
                let metadata = dir.appendingPathComponent("session.json")
                let saved = try? JSONDecoder().decode(Session.self, from: Data(contentsOf: metadata))
                let valid = saved.flatMap { $0.id == id && $0.frames >= 0 && $0.cursor >= 0 ? $0 : nil }
                let recovered = try readSegments(id)
                guard valid != nil || !recovered.segments.isEmpty else {
                    warnings += 1
                    continue
                }
                var session = valid ?? Session(title: "Recovered session", source: "Unknown")
                var canSave = true
                if valid == nil {
                    session.id = id
                    session.started = values.creationDate ?? Date()
                    session.modelID = "unknown"
                    session.modelVersion = "unknown"
                    session.engine = "unknown"
                    let backup = dir.appendingPathComponent("session-corrupt-\(UUID().uuidString).json")
                    do { try FileManager.default.copyItem(at: metadata, to: backup) }
                    catch let error as CocoaError where error.code == .fileNoSuchFile || error.code == .fileReadNoSuchFile {}
                    catch {
                        canSave = false
                        warnings += 1
                    }
                }

                var issues: [String] = []
                if valid == nil {
                    issues.append("Session metadata was unreadable. The date is approximate and model attribution is unknown.")
                } else if session.status.isOpen {
                    issues.append("Unexpected exit. Saved transcript recovered. The unfinished tail may be missing.")
                }
                if recovered.damaged {
                    issues.append("Some saved transcript sections are unreadable. Readable sections were retained.")
                }

                if !issues.isEmpty {
                    session.status = .interrupted
                    session.frames = max(session.frames, recovered.segments.map(\.end).max() ?? 0)
                    let existing = session.issue ?? ""
                    let additions = issues.filter { !existing.contains($0) }
                    if !additions.isEmpty {
                        session.issue = ([existing] + additions).filter { !$0.isEmpty }.joined(separator: " ")
                        if canSave {
                            do { try save(session) }
                            catch { warnings += 1 }
                        }
                    }
                }
                if cleanupFailed {
                    session.issue = [session.issue, "Temporary audio cleanup failed. ThaiBridge will retry on the next launch."]
                        .compactMap { $0 }.joined(separator: " ")
                }
                sessions.append(session)
            } catch {
                warnings += 1
            }
        }
        return (sessions.sorted { $0.started > $1.started }, warnings)
    }

    func clearPending(_ id: UUID) throws {
        do { try FileManager.default.removeItem(at: pending(id)) }
        catch let error as CocoaError where error.code == .fileNoSuchFile || error.code == .fileReadNoSuchFile {}
    }

    func delete(_ id: UUID) throws { try FileManager.default.removeItem(at: folder(id)) }
}

private extension URLResourceValues {
    static var excludedFromBackup: URLResourceValues {
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        return values
    }
}


final class AppInstanceLock {
    private let descriptor: Int32

    init(root: URL) throws {
        let path = root.appendingPathComponent(".instance").path
        let fd = Darwin.open(path, O_CREAT | O_RDWR, 0o600)
        guard fd >= 0 else { throw BridgeError("Could not lock local session storage.") }
        guard flock(fd, LOCK_EX | LOCK_NB) == 0 else {
            Darwin.close(fd)
            throw BridgeError("ThaiBridge is already using local session storage.")
        }
        descriptor = fd
    }

    deinit { Darwin.close(descriptor) }
}
