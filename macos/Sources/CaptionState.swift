import Foundation

/// Display mode for the floating captions overlay.
enum CaptionDisplayMode: String, CaseIterable, Identifiable, Sendable {
    case transcript = "Transcript"
    case compact = "Compact"
    var id: String { rawValue }
}

/// Pure value model for transient floating Thai captions.
/// Keeps finalized history bounded in memory and never writes captions to disk.
enum CaptionPhase: Equatable, Sendable {
    case idle
    case loading
    case listening
    case stopping
    case error(String, recoverable: Bool)

    var isActive: Bool {
        switch self {
        case .loading, .listening, .stopping: true
        case .idle, .error: false
        }
    }

    var errorMessage: String? {
        if case let .error(message, _) = self { return message }
        return nil
    }

    var isRecoverableError: Bool {
        if case let .error(_, recoverable) = self { return recoverable }
        return false
    }
}

struct FinalCaption: Identifiable, Equatable, Sendable {
    let id: UInt64
    let generation: UInt64
    let text: String
    let startSample: UInt64
    let endSample: UInt64
    let reason: String?

    var key: String { "\(generation)-\(id)" }
}

struct ActivePartial: Equatable, Sendable {
    let id: UInt64
    let text: String
}

enum CaptionEvent: Equatable, Sendable {
    case ready(lookaheadMs: UInt32)
    case started(id: UInt64)
    case partial(id: UInt64, text: String)
    case final(id: UInt64, text: String, startSample: UInt64, endSample: UInt64, reason: String?)
    case cancelled(id: UInt64)
    case gap(startSample: UInt64, endSample: UInt64, reason: String)
    case barrier
    case terminal(reason: String, detail: String?)
}

struct CaptionBuffer: Equatable, Sendable {
    static let defaultFontSize: Double = 22
    static let minFontSize: Double = 14
    static let maxFontSize: Double = 40
    static let maxFinalCount = 200

    private(set) var phase: CaptionPhase = .idle
    private(set) var sourceName: String = ""
    private(set) var lookaheadMs: UInt32?
    private(set) var partial: ActivePartial?
    private(set) var finals: [FinalCaption] = []
    private(set) var droppedFinalCount: Int = 0
    private(set) var gapCount: Int = 0
    private(set) var lastGapSamples: UInt64 = 0
    private(set) var fontSize: Double = defaultFontSize
    private(set) var displayMode: CaptionDisplayMode = .transcript
    private(set) var generation: UInt64 = 0
    private(set) var lastError: String?
    private(set) var isSaved = false

    private var seenFinalKeys: Set<String> = []
    private var nextDisplayID: UInt64 = 1

    init(fontSize: Double = defaultFontSize, displayMode: CaptionDisplayMode = .transcript) {
        self.fontSize = Self.clampFontSize(fontSize)
        self.displayMode = displayMode
    }

    static func clampFontSize(_ value: Double) -> Double {
        guard value.isFinite else { return defaultFontSize }
        return min(maxFontSize, max(minFontSize, value))
    }

    mutating func setFontSize(_ value: Double) {
        fontSize = Self.clampFontSize(value)
    }

    mutating func adjustFontSize(by delta: Double) {
        setFontSize(fontSize + delta)
    }

    mutating func setDisplayMode(_ mode: CaptionDisplayMode) {
        displayMode = mode
    }

    mutating func beginLoading(sourceName: String) {
        self.sourceName = sourceName
        phase = .loading
        lookaheadMs = nil
        partial = nil
        finals = []
        droppedFinalCount = 0
        seenFinalKeys = []
        nextDisplayID = 1
        generation = 0
        gapCount = 0
        lastGapSamples = 0
        lastError = nil
        isSaved = false
    }

    /// Starts a retry on the same source while preserving finalized captions already received.
    mutating func beginRetry(sourceName: String) {
        self.sourceName = sourceName
        generation += 1
        phase = .loading
        lookaheadMs = nil
        partial = nil
        lastError = nil
        isSaved = false
    }

    mutating func beginStopping() {
        guard phase == .loading || phase == .listening else { return }
        phase = .stopping
    }

    mutating func fail(_ message: String, recoverable: Bool = false) {
        partial = nil
        lastError = message
        phase = .error(message, recoverable: recoverable)
    }

    mutating func finishStopped() {
        partial = nil
        if case .error = phase { return }
        phase = .idle
    }

    mutating func markSaved() {
        isSaved = true
    }

    /// Clears all transient caption text and resets state to idle.
    mutating func clear() {
        phase = .idle
        sourceName = ""
        lookaheadMs = nil
        partial = nil
        finals = []
        droppedFinalCount = 0
        seenFinalKeys = []
        nextDisplayID = 1
        generation = 0
        gapCount = 0
        lastGapSamples = 0
        lastError = nil
        isSaved = false
    }

    mutating func apply(_ event: CaptionEvent) {
        switch event {
        case let .ready(ms):
            lookaheadMs = ms
            if phase == .loading {
                phase = .listening
            }

        case .started:
            break

        case let .partial(id, text):
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty {
                if partial?.id == id { partial = nil }
            } else {
                // Replace the active partial snapshot in place without duplicating text.
                partial = ActivePartial(id: id, text: trimmed)
            }

        case let .final(id, text, startSample, endSample, reason):
            if partial?.id == id {
                partial = nil
            }
            let dedupKey = "\(generation)-\(id)"
            guard !seenFinalKeys.contains(dedupKey) else { return }
            seenFinalKeys.insert(dedupKey)
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            let displayID = nextDisplayID
            nextDisplayID += 1
            finals.append(FinalCaption(
                id: displayID,
                generation: generation,
                text: trimmed,
                startSample: startSample,
                endSample: endSample,
                reason: reason
            ))
            isSaved = false
            if finals.count > Self.maxFinalCount {
                let excess = finals.count - Self.maxFinalCount
                finals.removeFirst(excess)
                droppedFinalCount += excess
            }

        case let .cancelled(id):
            if partial?.id == id {
                partial = nil
            }

        case let .gap(startSample, endSample, _):
            if endSample > startSample {
                gapCount += 1
                lastGapSamples = endSample - startSample
            }

        case .barrier:
            partial = nil

        case let .terminal(reason, detail):
            partial = nil
            if reason == "stopped" {
                if case .error = phase { return }
                phase = .idle
            } else {
                let message = Self.describeTerminal(reason: reason, detail: detail)
                lastError = message
                phase = .error(message, recoverable: reason == "decode_failed" || reason == "event_backpressure")
            }
        }
    }

    var hasText: Bool {
        !finals.isEmpty || partial != nil
    }

    var hasFinalText: Bool {
        !finals.isEmpty
    }

    var plainFinalTranscript: String {
        finals.map(\.text).joined(separator: "\n")
    }

    /// Compact subtitle view: active partial plus latest finalized line(s), capped at 2-3 lines.
    var compactLines: (finalized: [FinalCaption], partial: ActivePartial?) {
        if let partial {
            return (Array(finals.suffix(1)), partial)
        }
        return (Array(finals.suffix(2)), nil)
    }

    static func describeTerminal(reason: String, detail: String?) -> String {
        let base: String
        switch reason {
        case "load_failed": base = "Could not load the streaming model pack."
        case "decode_failed": base = "Streaming transcription stopped after a decoder error."
        case "event_backpressure": base = "Streaming output fell behind and stopped."
        default: base = "Streaming ended unexpectedly (\(reason))."
        }
        guard let detail = detail?.trimmingCharacters(in: .whitespacesAndNewlines), !detail.isEmpty else {
            return base
        }
        return "\(base) \(detail)"
    }
}

/// Main-actor observable wrapper around CaptionBuffer for the floating SwiftUI overlay.
@MainActor
final class LiveCaptionsStore: ObservableObject {
    @Published private(set) var buffer: CaptionBuffer
    @Published var statusNotice: String?

    init(fontSize: Double = CaptionBuffer.defaultFontSize, displayMode: CaptionDisplayMode = .transcript) {
        buffer = CaptionBuffer(fontSize: fontSize, displayMode: displayMode)
    }

    func beginLoading(sourceName: String) { statusNotice = nil; buffer.beginLoading(sourceName: sourceName) }
    func beginRetry(sourceName: String) { statusNotice = nil; buffer.beginRetry(sourceName: sourceName) }
    func beginStopping() { buffer.beginStopping() }
    func fail(_ message: String, recoverable: Bool = false) { buffer.fail(message, recoverable: recoverable) }
    func finishStopped() { buffer.finishStopped() }
    func markSaved() { buffer.markSaved() }
    func clear() { statusNotice = nil; buffer.clear() }
    func apply(_ event: CaptionEvent) { buffer.apply(event) }

    func setFontSize(_ value: Double) { buffer.setFontSize(value) }
    func adjustFontSize(by delta: Double) { buffer.adjustFontSize(by: delta) }
    func setDisplayMode(_ mode: CaptionDisplayMode) { buffer.setDisplayMode(mode) }

    func showNotice(_ text: String) {
        statusNotice = text
        Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            if self?.statusNotice == text { self?.statusNotice = nil }
        }
    }
}
