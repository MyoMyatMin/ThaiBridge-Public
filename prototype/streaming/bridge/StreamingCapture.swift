import Foundation

/// Development-only bridge. Poll from one consumer and close off capture/UI queues.
final class StreamingCapture: @unchecked Sendable {
    enum Status: Int32 { case accepted, backpressure, unavailable, invalid }
    enum Failure: Error { case openFailed }
    struct Caption { let id: UInt64; let text: String }
    struct Event: Decodable, Sendable {
        struct Provenance: Decodable, Sendable {
            let model: String
            let sourceRevision: String
            let runtimeRevision: String
            let weightsSha256: String
            let configSha256: String
            let lookaheadMs: UInt32
        }
        struct Anchor: Decodable, Sendable { let token: Int; let sample: UInt64 }
        let type: String
        let kind: String?
        let id: UInt64?
        let text: String?
        let startSample: UInt64?
        let endSample: UInt64?
        let onsetSample: UInt64?
        let nextSample: UInt64?
        let reset: Bool?
        let reason: String?
        let detail: String?
        let anchors: [Anchor]?
        let unresolved: [UInt64]?
        let provenance: Provenance?
    }

    private let lock = NSLock()
    private var handle: OpaquePointer?
    private var transient: Caption?
    var caption: Caption? { locked { transient } }

    init(path: String, start: UInt64, capacity: UInt32 = 24, quiet: Bool = false) throws {
        guard !path.utf8.contains(0),
              let pointer = path.withCString({ tb_capture_open($0, start, capacity, quiet) })
        else { throw Failure.openFailed }
        handle = pointer
    }

    func offer(start: UInt64, pcm: UnsafeBufferPointer<Int16>) -> Status {
        guard pcm.count == 320 else { return .invalid }
        return call { tb_capture_offer($0, start, pcm.baseAddress, UInt32(pcm.count)) }
    }

    func ingest(start: UInt64, pcm: [Int16]) -> Status {
        guard (1...16_000).contains(pcm.count) else { return .invalid }
        return pcm.withUnsafeBufferPointer { samples in
            call { tb_capture_ingest($0, start, samples.baseAddress, UInt32(samples.count)) }
        }
    }

    func finishInput() -> Status { call { tb_capture_finish_input($0) } }
    func cancel() -> Status { call { tb_capture_fence($0, false, 0) } }
    func reset(start: UInt64) -> Status { call { tb_capture_fence($0, true, start) } }

    func stop(end: UInt64, tail: [Int16] = []) -> Status {
        guard tail.count < 320 else { return .invalid }
        return tail.withUnsafeBufferPointer { pcm in
            call { tb_capture_stop($0, end, pcm.baseAddress, UInt32(pcm.count)) }
        }
    }

    func poll() throws -> Event? {
        let raw = locked { handle.flatMap { tb_capture_poll($0) } }
        guard let raw else { return nil }
        defer { tb_capture_free(raw) }
        let decoder = JSONDecoder()
        decoder.keyDecodingStrategy = .convertFromSnakeCase
        let data = Data(bytes: raw, count: strlen(raw))
        let event = try decoder.decode(Event.self, from: data)
        locked {
            guard handle != nil else { return }
            if event.kind == "partial", let id = event.id, let text = event.text {
                transient = Caption(id: id, text: text)
            } else if ["final", "cancelled"].contains(event.kind ?? "") ||
                        ["barrier", "terminal"].contains(event.type) {
                transient = nil
            }
        }
        return event
    }

    func close() {
        let old = locked {
            let old = handle
            handle = nil
            transient = nil
            return old
        }
        if let old { tb_capture_close(old) }
    }

    deinit { close() }

    private func call(_ action: (OpaquePointer) -> Int32) -> Status {
        locked {
            guard let handle else { return .unavailable }
            return Status(rawValue: action(handle)) ?? .invalid
        }
    }

    private func locked<T>(_ action: () throws -> T) rethrows -> T {
        lock.lock()
        defer { lock.unlock() }
        return try action()
    }
}
