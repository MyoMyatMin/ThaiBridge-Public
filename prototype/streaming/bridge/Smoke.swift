import AudioToolbox
import CoreMedia
import Foundation

private func awaitEvent(_ bridge: StreamingCapture,
                        _ matches: (StreamingCapture.Event) -> Bool) throws -> StreamingCapture.Event {
    let deadline = DispatchTime.now().uptimeNanoseconds + 15_000_000_000
    while DispatchTime.now().uptimeNanoseconds < deadline {
        if let event = try bridge.poll() {
            if matches(event) { return event }
            precondition(event.type != "terminal", event.detail ?? event.reason ?? "terminal")
        } else {
            Thread.sleep(forTimeInterval: 0.002)
        }
    }
    fatalError("timed out waiting for event")
}

@main
struct Smoke {
    static func main() throws {
        try checkCaptureClockAndOwnership()
        let model = CommandLine.arguments[1]
        let bridge = try StreamingCapture(path: model, start: 10_000, capacity: 16)
        defer { bridge.close() }
        let ready = try awaitEvent(bridge) { $0.type == "ready" }
        precondition(ready.provenance?.lookaheadMs == 960)
        let speech = [Int16](repeating: 500, count: 320)
        precondition(speech.withUnsafeBufferPointer { bridge.offer(start: 10_000, pcm: $0) } == .accepted)
        let first = try awaitEvent(bridge) { $0.kind == "started" }
        precondition(first.startSample == 10_000)
        precondition(bridge.reset(start: 0) == .accepted)
        let cancelled = try awaitEvent(bridge) { $0.kind == "cancelled" }
        precondition(cancelled.id == first.id)
        let barrier = try awaitEvent(bridge) { $0.type == "barrier" }
        precondition(barrier.nextSample == 0 && barrier.reset == true)
        let input = StreamingApplicationAudio(worker: bridge)
        try input.queue.sync {
            input.ingest(try sample(start: 0, count: 17, value: 0))
            input.ingest(try sample(start: 320, count: 137, value: 500))
            input.ingest(try sample(start: 457, count: 183, value: 500))
            input.ingest(try sample(start: 640, count: 17, value: 0))
        }
        input.endCallbacks()
        precondition(input.failure == nil)
        precondition(input.position.captured == 354 && input.position.end == 657)
        let gap = try awaitEvent(bridge) { $0.type == "gap" }
        precondition(gap.startSample == 0 && gap.endSample == 320)
        let second = try awaitEvent(bridge) { $0.kind == "started" }
        precondition(second.id! > first.id!)
        precondition(bridge.finishInput() == .accepted)
        let final = try awaitEvent(bridge) { $0.kind == "final" }
        precondition(final.id == second.id && final.startSample == 320 && final.endSample == 657 && final.reason == "explicit")
        precondition(final.provenance?.weightsSha256 == ready.provenance?.weightsSha256 && bridge.caption == nil)
        let stopped = try awaitEvent(bridge) { $0.type == "terminal" }
        precondition(stopped.reason == "stopped")
        bridge.close()
        precondition(bridge.stop(end: 657) == .unavailable)

        let missing = try StreamingCapture(path: model + "/missing", start: 0)
        let failed = try awaitEvent(missing) { $0.type == "terminal" }
        precondition(failed.reason == "load_failed" && failed.detail != nil)
        missing.close()

        let temp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: temp, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: temp) }
        try Data("unexpected configuration".utf8).write(to: temp.appendingPathComponent("config.json"))
        let corrupt = try StreamingCapture(path: temp.path, start: 0)
        defer { corrupt.close() }
        let rejected = try awaitEvent(corrupt) { $0.type == "terminal" }
        precondition(rejected.reason == "load_failed" && rejected.detail?.contains("checksum mismatch") == true)
        let duringLoad = try StreamingCapture(path: model, start: 0)
        duringLoad.close()
        precondition(tryPollEmpty(duringLoad))
        try checkCallbackCancel(model: model)
        print("PASS: Swift capture clock, rounding tolerance, ownership, native bridge, provenance, reset, gap, callback tail, callback cancel, load failure and close")
    }

    private static func checkCaptureClockAndOwnership() throws {
        do {
            let capture = try CaptureLease.reserve()
            withExtendedLifetime(capture) {
                precondition((try? CaptureLease.reserve()) == nil)
            }
        }
        _ = try CaptureLease.reserve()

        var clock = StreamingSampleClock()
        let start = try clock.append(CMTime(value: 480_000, timescale: 48_000), count: 117)
        let contiguous = try clock.append(CMTime(value: 480_351, timescale: 48_000), count: 223)
        let gap = try clock.append(CMTime(value: 481_200, timescale: 48_000), count: 17)
        precondition(start == 0 && contiguous == 117 && gap == 400 && clock.end == 417 && clock.captured == 357)
        precondition((try? clock.append(CMTime(value: 481_200, timescale: 48_000), count: 1)) == nil)
        precondition(clock.end == 417)
        // One-sample rounding either way stays contiguous. Two samples remain a gap or an overlap.
        let late = try clock.append(CMTime(value: 481_254, timescale: 48_000), count: 10)
        let early = try clock.append(CMTime(value: 481_278, timescale: 48_000), count: 10)
        precondition(late == 417 && early == 427 && clock.end == 437 && clock.snapped == 2)
        precondition((try? clock.append(CMTime(value: 481_305, timescale: 48_000), count: 1)) == nil)
        let twoSampleGap = try clock.append(CMTime(value: 481_317, timescale: 48_000), count: 1)
        precondition(twoSampleGap == 439 && clock.end == 440 && clock.captured == 378 && clock.snapped == 2)
    }

    /// Host Cancel on the callback route discards the staged partial frame and reports it.
    private static func checkCallbackCancel(model: String) throws {
        let bridge = try StreamingCapture(path: model, start: 0, capacity: 4)
        defer { bridge.close() }
        _ = try awaitEvent(bridge) { $0.type == "ready" }
        let input = StreamingApplicationAudio(worker: bridge)
        try input.queue.sync {
            input.ingest(try sample(start: 0, count: 17, value: 0))
            input.ingest(try sample(start: 17, count: 300, value: 0))
        }
        input.endCallbacks()
        precondition(input.failure == nil && input.position.end == 317)
        precondition(bridge.cancel() == .accepted)
        let gap = try awaitEvent(bridge) { $0.type == "gap" }
        precondition(gap.startSample == 0 && gap.endSample == 317 && gap.reason == "discarded_by_control")
        let barrier = try awaitEvent(bridge) { $0.type == "barrier" }
        precondition(barrier.nextSample == 317 && barrier.reset == false && bridge.caption == nil)
    }

    private static func sample(start: Int64, count: Int, value: Int16) throws -> CMSampleBuffer {
        var format = AudioStreamBasicDescription(mSampleRate: 16_000, mFormatID: kAudioFormatLinearPCM,
            mFormatFlags: kAudioFormatFlagIsSignedInteger | kAudioFormatFlagIsPacked,
            mBytesPerPacket: 2, mFramesPerPacket: 1, mBytesPerFrame: 2, mChannelsPerFrame: 1,
            mBitsPerChannel: 16, mReserved: 0)
        var description: CMAudioFormatDescription?
        let status = CMAudioFormatDescriptionCreate(allocator: nil, asbd: &format, layoutSize: 0, layout: nil,
                                                     magicCookieSize: 0, magicCookie: nil, extensions: nil,
                                                     formatDescriptionOut: &description)
        guard status == noErr, let description else { throw BridgeError("Could not create synthetic PCM format.") }
        var block: CMBlockBuffer?
        let bytes = count * MemoryLayout<Int16>.size
        guard CMBlockBufferCreateWithMemoryBlock(allocator: nil, memoryBlock: nil, blockLength: bytes,
                blockAllocator: nil, customBlockSource: nil, offsetToData: 0, dataLength: bytes,
                flags: kCMBlockBufferAssureMemoryNowFlag, blockBufferOut: &block) == noErr, let block else {
            throw BridgeError("Could not create synthetic PCM buffer.")
        }
        let result = [Int16](repeating: value, count: count).withUnsafeBytes {
            CMBlockBufferReplaceDataBytes(with: $0.baseAddress!, blockBuffer: block, offsetIntoDestination: 0, dataLength: bytes)
        }
        guard result == noErr else { throw BridgeError("Could not fill synthetic PCM buffer.") }
        var timing = CMSampleTimingInfo(duration: CMTime(value: 1, timescale: 16_000),
                                         presentationTimeStamp: CMTime(value: start, timescale: 16_000),
                                         decodeTimeStamp: .invalid)
        var sampleSize = MemoryLayout<Int16>.size
        var sample: CMSampleBuffer?
        guard CMSampleBufferCreateReady(allocator: nil, dataBuffer: block, formatDescription: description,
                sampleCount: count, sampleTimingEntryCount: 1, sampleTimingArray: &timing,
                sampleSizeEntryCount: 1, sampleSizeArray: &sampleSize, sampleBufferOut: &sample) == noErr, let sample else {
            throw BridgeError("Could not create synthetic sample buffer.")
        }
        return sample
    }

    private static func tryPollEmpty(_ bridge: StreamingCapture) -> Bool {
        do { return try bridge.poll() == nil } catch { return false }
    }
}
