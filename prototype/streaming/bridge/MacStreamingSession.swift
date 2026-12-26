import AppKit
import AVFoundation
import CoreMedia
import Foundation
import ScreenCaptureKit

/// Development host entry point. The event callback consumes transient results.
enum MacStreamingSession {
    enum Command { case continueCapture, stop, cancel }

    enum Interruption: LocalizedError, Equatable {
        case sourceClosed(String)
        case streamInterrupted(String)

        var errorDescription: String? {
            switch self {
            case let .sourceClosed(message): message
            case let .streamInterrupted(message): message
            }
        }
    }

    static func isSourceConfirmedClosed(_ source: AudioSource) -> Bool {
        if let app = NSRunningApplication(processIdentifier: source.id) {
            if app.isTerminated { return true }
            if let bid = app.bundleIdentifier, bid != source.bundleID { return true }
            return false
        }
        // Only treat a missing NSRunningApplication as closed when the kernel confirms the PID exited.
        return kill(source.id, 0) == -1 && errno == ESRCH
    }

    static func run(
        source: AudioSource, pack: URL, command: () -> Command,
        onEvent: @escaping @Sendable (StreamingCapture.Event) -> Void
    ) async throws -> StreamingSampleClock {
        let lease = try CaptureLease.reserve()
        defer { withExtendedLifetime(lease) {} }
        let worker = try StreamingCapture(path: pack.path, start: 0)
        let position: StreamingSampleClock
        do {
            position = try await capture(source: source, worker: worker, command: command, onEvent: onEvent)
        } catch {
            await Task.detached { worker.close() }.value
            throw error
        }
        await Task.detached { worker.close() }.value
        return position
    }

    private static func capture(
        source: AudioSource, worker: StreamingCapture, command: () -> Command,
        onEvent: @escaping @Sendable (StreamingCapture.Event) -> Void
    ) async throws -> StreamingSampleClock {
        func receive() throws -> StreamingCapture.Event? {
            let event = try worker.poll()
            if let event { onEvent(event) }
            return event
        }
        while true {
            try Task.checkCancellation()
            guard command() == .continueCapture else { throw CancellationError() }
            let event = try receive()
            if event?.type == "ready" { break }
            if event?.type == "terminal" { throw terminalError(event) }
            try await Task.sleep(for: .milliseconds(5))
        }

        let catalog = try await CaptureCatalog.load()
        try Task.checkCancellation()
        guard command() == .continueCapture else { throw CancellationError() }
        let input = StreamingApplicationAudio(worker: worker)
        let stream = try await catalog.start(source: source, output: input, queue: input.queue)
        var captureError: Error?
        var request = Command.continueCapture
        var lastSourceCheck = DispatchTime.now().uptimeNanoseconds
        var consecutiveClosedChecks = 0
        do {
            while request == .continueCapture {
                // Drain every queued event so reliable results never wait behind the poll cadence.
                while let event = try receive() {
                    if event.type == "terminal" { throw terminalError(event) }
                }
                request = Task.isCancelled ? .cancel : command()
                if request != .continueCapture { break }
                if let issue = input.failure {
                    captureError = issue
                    break
                }
                let now = DispatchTime.now().uptimeNanoseconds
                if now - lastSourceCheck >= 250_000_000 {
                    lastSourceCheck = now
                    if isSourceConfirmedClosed(source) {
                        consecutiveClosedChecks += 1
                        if consecutiveClosedChecks >= 2 {
                            captureError = Interruption.sourceClosed("\(source.name) appears to have closed. Further capture is unknown.")
                            break
                        }
                    } else {
                        consecutiveClosedChecks = 0
                    }
                }
                try await Task.sleep(for: .milliseconds(5))
            }
        } catch is CancellationError {
            request = .cancel
        } catch {
            captureError = error
            request = .cancel
        }

        input.beginStop()
        do { try await stream.stopCapture() }
        catch { if captureError == nil { captureError = error } }
        input.endCallbacks()
        if captureError == nil { captureError = input.failure }

        if request == .cancel || Task.isCancelled {
            if worker.cancel() == .accepted {
                // Observe the cancellation barrier even when the caller's task is cancelled.
                try await Task.detached {
                    while true {
                        if let event = try worker.poll() {
                            onEvent(event)
                            if event.type == "barrier" || event.type == "terminal" { return }
                        } else {
                            try await Task.sleep(for: .milliseconds(5))
                        }
                    }
                }.value
            }
            if let captureError { throw captureError }
            throw CancellationError()
        }

        guard worker.finishInput() != .invalid else { throw BridgeError("Invalid streaming end position.") }
        // Once Stop commits, drain the accepted audio even if the host task is cancelled.
        let terminal = try await Task.detached {
            while true {
                if let event = try worker.poll() {
                    onEvent(event)
                    if event.type == "terminal" { return event }
                } else {
                    try await Task.sleep(for: .milliseconds(5))
                }
            }
        }.value
        guard terminal.reason == "stopped" else { throw terminalError(terminal) }
        if let captureError { throw captureError }
        return input.position
    }

    private static func terminalError(_ event: StreamingCapture.Event?) -> Error {
        BridgeError(event?.detail ?? event?.reason ?? "Streaming worker ended unexpectedly.")
    }
}

struct StreamingSampleClock: Sendable {
    /// Converting a contiguous buffer's presentation time to 16 kHz can round one sample
    /// either way. Treat that as contiguous instead of a gap or an overlap.
    static let roundingTolerance: UInt64 = 1
    private var origin: CMTime?
    private(set) var end: UInt64 = 0
    private(set) var captured: UInt64 = 0
    /// Callbacks whose rounded start was moved onto the running end.
    private(set) var snapped: UInt64 = 0

    mutating func append(_ pts: CMTime, count: Int) throws -> UInt64 {
        guard pts.isNumeric else { throw BridgeError("Missing audio presentation timestamp.") }
        guard (1...sampleRate).contains(count) else { throw BridgeError("Invalid streaming callback length.") }
        let base = origin ?? pts
        let relative = CMTimeConvertScale(CMTimeSubtract(pts, base), timescale: Int32(sampleRate),
                                          method: .roundHalfAwayFromZero)
        guard relative.isNumeric, var start = UInt64(exactly: relative.value) else {
            throw BridgeError("Application audio timestamp moved backward at sample \(end).")
        }
        let rounding = origin != nil && start != end &&
            start <= end + Self.roundingTolerance && start + Self.roundingTolerance >= end
        if rounding { start = end }
        guard start >= end else {
            throw BridgeError("Application audio timestamp moved backward at sample \(end).")
        }
        if rounding { snapped += 1 }
        origin = base
        end = start + UInt64(count)
        captured += UInt64(count)
        return start
    }
}

final class StreamingApplicationAudio: NSObject, SCStreamOutput, SCStreamDelegate, @unchecked Sendable {
    let queue = DispatchQueue(label: "org.thaibridge.streaming.capture", qos: .userInitiated)
    private let worker: StreamingCapture
    private var clock = StreamingSampleClock()
    private var requestedStop = false
    private var accepting = true
    private var issue: Error?
    var failure: Error? { queue.sync { issue } }
    var position: StreamingSampleClock { queue.sync { clock } }

    init(worker: StreamingCapture) { self.worker = worker }

    func beginStop() { queue.sync { requestedStop = true } }
    func endCallbacks() { queue.sync { accepting = false } }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        queue.async {
            guard self.accepting else { return }
            let native = error as NSError
            if self.requestedStop, native.domain == SCStreamErrorDomain,
               native.code == SCStreamError.Code.userStopped.rawValue { return }
            self.fail(error)
        }
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        if type == .audio { ingest(sample) }
    }

    // ScreenCaptureKit invokes this on queue. Synthetic checks use the same route.
    func ingest(_ sample: CMSampleBuffer) {
        dispatchPrecondition(condition: .onQueue(queue))
        guard accepting else { return }
        do {
            let pcm = try capturePCM(sample)
            let count = Int(pcm.frameLength)
            guard (1...sampleRate).contains(count) else { throw BridgeError("Invalid streaming callback length.") }
            let values: [Int16]
            if let channel = pcm.int16ChannelData?[0] {
                values = Array(UnsafeBufferPointer(start: channel, count: count))
            } else if let channel = pcm.floatChannelData?[0] {
                values = (0..<count).map { index in
                    let sample = channel[index]
                    return sample.isFinite ? Int16(min(1, max(-1, sample)) * 32767) : 0
                }
            } else {
                throw BridgeError("Unsupported application audio PCM encoding.")
            }
            let start = try clock.append(sample.presentationTimeStamp, count: count)
            let status = worker.ingest(start: start, pcm: values)
            guard status == .accepted || status == .backpressure else {
                throw BridgeError("Streaming rejected application audio at sample \(start).")
            }
        } catch { fail(error) }
    }

    private func fail(_ error: Error) {
        accepting = false
        issue = MacStreamingSession.Interruption.streamInterrupted(
            "Audio stream interrupted at sample \(clock.end): \(error.localizedDescription)"
        )
    }
}
