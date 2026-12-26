import AppKit
import AVFoundation
import CoreGraphics
import Foundation
import ScreenCaptureKit

struct CaptureCatalog {
    let content: SCShareableContent
    var sources: [AudioSource] {
        content.applications.compactMap { app in
            guard app.processID != ProcessInfo.processInfo.processIdentifier,
                  !app.applicationName.isEmpty, !app.bundleIdentifier.isEmpty else { return nil }
            return AudioSource(id: app.processID, name: app.applicationName, bundleID: app.bundleIdentifier)
        }.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }

    static func load() async throws -> CaptureCatalog {
        guard CGPreflightScreenCaptureAccess() || CGRequestScreenCaptureAccess() else {
            throw BridgeError("Allow ThaiBridge 0.2 Preview in System Settings → Privacy & Security → Screen & System Audio Recording, then reopen the preview.")
        }
        return try await CaptureCatalog(content: SCShareableContent.excludingDesktopWindows(
            true, onScreenWindowsOnly: false))
    }

    func start(source: AudioSource, output: CapturePipeline) async throws -> SCStream {
        guard let app = content.applications.first(where: { $0.processID == source.id && $0.bundleIdentifier == source.bundleID }),
              NSRunningApplication(processIdentifier: source.id)?.isTerminated == false else {
            throw BridgeError("The selected application is no longer available.")
        }
        let window = content.windows.first(where: { $0.owningApplication?.processID == source.id && $0.isOnScreen })
        let display = window.flatMap { target in
            content.displays.first { $0.frame.intersects(target.frame) }
        } ?? content.displays.first
        guard let display else { throw BridgeError("ScreenCaptureKit did not find a display.") }

        let filter = SCContentFilter(display: display, including: [app], exceptingWindows: [])
        let configuration = SCStreamConfiguration()
        configuration.capturesAudio = true
        configuration.excludesCurrentProcessAudio = true
        configuration.sampleRate = sampleRate
        configuration.channelCount = 1
        configuration.width = 4
        configuration.height = 4
        configuration.minimumFrameInterval = CMTime(value: 1, timescale: 1)
        if #available(macOS 15, *) { configuration.captureMicrophone = false }
        let stream = SCStream(filter: filter, configuration: configuration, delegate: output)
        try stream.addStreamOutput(output, type: .audio, sampleHandlerQueue: output.queue)
        try await stream.startCapture()
        return stream
    }
}

final class CapturePipeline: NSObject, SCStreamOutput, SCStreamDelegate, @unchecked Sendable {
    enum Event: Sendable {
        case audio(frames: Int, pending: Int, level: Double)
        case segment(Segment)
        case fatal(String)
        case finished(String?)
    }

    private struct Chunk: Sendable {
        let id: Int
        let start: Int
        let end: Int
        let url: URL
        let hasSignal: Bool
    }

    let queue = DispatchQueue(label: "org.thaibridge.capture", qos: .userInitiated)
    private let decoding = DispatchQueue(label: "org.thaibridge.asr", qos: .userInitiated)
    private let store: LocalStore
    private let sessionID: UUID
    private let onEvent: @Sendable (Event) -> Void
    private let chunkFrames = 12 * sampleRate
    private let maxPending = 15
    private var decoder: EdgeDecoder?
    private var buffer = Data()
    private var hasSignal = false
    private var outstanding = 0
    private var frames = 0
    private var finalized = 0
    private var next = 1
    private var accepting = true
    private var finishing = false
    private var finished = false
    private var fatalError: String?
    private var failedPersistence = false
    private var lastMeter = DispatchTime(uptimeNanoseconds: 0)

    init(store: LocalStore, sessionID: UUID, decoder: EdgeDecoder, onEvent: @escaping @Sendable (Event) -> Void) {
        self.store = store
        self.sessionID = sessionID
        self.decoder = decoder
        self.onEvent = onEvent
    }

    private func emit(_ event: Event) { onEvent(event) }

    func active(_ enabled: Bool) {
        queue.async {
            guard self.fatalError == nil, !self.finishing else { return }
            self.accepting = enabled
            if !enabled { self.sealChunk() }
            self.publish(level: 0, force: true)
        }
    }

    func finish() {
        queue.async {
            guard !self.finishing else { return }
            self.finishing = true
            self.accepting = false
            if self.fatalError == nil { self.sealChunk() }
            self.publish(level: 0, force: true)
            self.finishWhenDrained()
        }
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        queue.async {
            // The app asks ScreenCaptureKit to stop during pause and stop.
            let nsError = error as NSError
            if nsError.domain == SCStreamErrorDomain && nsError.code == SCStreamError.Code.userStopped.rawValue {
                if self.accepting && !self.finishing { self.fail("macOS stopped the selected audio source.") }
                return
            }
            if self.accepting && !self.finishing {
                self.fail("Audio source stopped: \(error.localizedDescription)")
            }
        }
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sample: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .audio, accepting, fatalError == nil else { return }
        guard sample.isValid, CMSampleBufferDataIsReady(sample),
              let formatDescription = sample.formatDescription,
              let asbd = CMAudioFormatDescriptionGetStreamBasicDescription(formatDescription),
              let format = AVAudioFormat(streamDescription: asbd),
              Int(format.sampleRate) == sampleRate, format.channelCount == 1,
              let pcm = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(sample.numSamples)) else {
            fail("The audio source returned an unsupported format. An audio span may be missing.")
            return
        }
        pcm.frameLength = AVAudioFrameCount(sample.numSamples)
        let status = CMSampleBufferCopyPCMDataIntoAudioBufferList(sample, at: 0,
                                                                frameCount: Int32(sample.numSamples),
                                                                into: pcm.mutableAudioBufferList)
        guard status == noErr else {
            fail("Could not read an application-audio buffer. An audio span may be missing.")
            return
        }

        let count = Int(pcm.frameLength)
        var peak: Float = 0
        var squares: Float = 0
        var values = [Int16](repeating: 0, count: count)
        if let channel = pcm.floatChannelData?[0] {
            for i in 0..<count {
                let v = channel[i].isFinite ? min(1, max(-1, channel[i])) : 0
                values[i] = Int16(v * 32767)
                peak = max(peak, abs(v))
                squares += v * v
            }
        } else if let channel = pcm.int16ChannelData?[0] {
            for i in 0..<count {
                let v = Float(channel[i]) / 32768
                values[i] = channel[i]
                peak = max(peak, abs(v))
                squares += v * v
            }
        } else {
            fail("Could not convert application audio to 16-bit PCM. An audio span may be missing.")
            return
        }
        let level = max(0, min(1, (20 * log10(max(0.00001, sqrt(squares / Float(max(1, count))))) + 56) / 50))
        ingest(values, hasSignal: peak >= 0.003, level: Double(level))
    }

    // Byte-aligned writes and sustained disk limits apply equally to live input and diagnostics.
    func ingest(_ pcm: [Int16], hasSignal: Bool, level: Double) {
        guard accepting, fatalError == nil else { return }
        var offset = 0
        while offset < pcm.count && fatalError == nil {
            let count = min(pcm.count - offset, chunkFrames - buffer.count / 2)
            buffer.append(pcm[offset..<(offset + count)].withUnsafeBytes { Data($0) })
            self.hasSignal = self.hasSignal || hasSignal
            frames += count
            offset += count
            if buffer.count / 2 == chunkFrames { sealChunk() }
        }
        publish(level: level)
    }

    private func publish(level: Double, force: Bool = false) {
        let time = DispatchTime.now()
        guard force || time.uptimeNanoseconds - lastMeter.uptimeNanoseconds >= 100_000_000 else { return }
        lastMeter = time
        emit(.audio(frames: frames, pending: max(0, frames - finalized), level: level))
    }

    private func sealChunk() {
        guard !buffer.isEmpty else { return }
        let start = frames - buffer.count / 2
        guard outstanding < maxPending else {
            fail("The transcription queue reached three minutes. Capture stopped. Audio from \(clockTime(start)) is missing.")
            return
        }
        let url = store.pending(sessionID).appendingPathComponent("\(next).pcm")
        let chunk = Chunk(id: next, start: start, end: frames, url: url, hasSignal: hasSignal)
        do { try buffer.write(to: url, options: .atomic) }
        catch {
            fail("Could not save temporary audio at \(clockTime(start)). Capture stopped: \(error.localizedDescription)")
            return
        }
        buffer.removeAll(keepingCapacity: true)
        hasSignal = false
        next += 1
        outstanding += 1
        decoding.async { self.process(chunk) }
    }

    private func process(_ chunk: Chunk) {
        let segment: Segment
        do {
            guard let decoder else { throw BridgeError("No decoder is loaded.") }
            let original = chunk.hasSignal ? try decoder.decode(Data(contentsOf: chunk.url)) : ""
            segment = Segment(id: chunk.id, start: chunk.start, end: chunk.end, original: original)
        } catch {
            segment = Segment(id: chunk.id, start: chunk.start, end: chunk.end, original: "",
                              failure: error.localizedDescription)
        }
        queue.async {
            defer {
                self.outstanding -= 1
                self.publish(level: 0, force: !self.accepting)
                self.finishWhenDrained()
            }
            guard !self.failedPersistence else { return }
            do {
                try self.store.save(segment, for: self.sessionID)
                self.finalized = chunk.end
                self.emit(.segment(segment))
            } catch {
                self.failedPersistence = true
                self.fail("The transcript could not be saved at \(clockTime(chunk.start)). Capture stopped: \(error.localizedDescription)")
                return
            }
            do { try FileManager.default.removeItem(at: chunk.url) }
            catch { self.fail("Could not remove temporary audio: \(error.localizedDescription)") }
        }
    }

    private func fail(_ message: String) {
        guard fatalError == nil else { return }
        let start = frames - buffer.count / 2
        var detail = message
        if !buffer.isEmpty {
            detail += " Unfinished audio from \(clockTime(start)) to \(clockTime(frames)) may be missing."
        }
        fatalError = detail
        accepting = false
        buffer.removeAll(keepingCapacity: false)
        publish(level: 0, force: true)
        emit(.fatal(detail))
    }

    private func finishWhenDrained() {
        guard finishing, outstanding == 0, !finished else { return }
        finished = true
        decoder = nil
        do { try store.clearPending(sessionID) }
        catch {
            fatalError = [fatalError, "Temporary audio cleanup failed: \(error.localizedDescription)"].compactMap { $0 }.joined(separator: " ")
        }
        emit(.finished(fatalError))
    }
}
