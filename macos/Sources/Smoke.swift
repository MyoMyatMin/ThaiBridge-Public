import AVFoundation
import Foundation

func runSmoke(_ args: [String]) -> Int32 {
    do {
        guard let wav = args.first else {
            throw BridgeError("Usage: ThaiBridge --smoke <existing local test WAV> [<edge-model-dir>]")
        }
        let explicitModel = args.dropFirst().first.map { URL(fileURLWithPath: $0, isDirectory: true) }
        guard let model = explicitModel ?? EdgeModel.bundled else {
            throw BridgeError("No bundled model in BYOM build. Pass <edge-model-dir> as the second argument.")
        }
        try EdgeModel.verify(model)
        let decoder = try EdgeDecoder(directory: model)
        let audio = try AVAudioFile(forReading: URL(fileURLWithPath: wav), commonFormat: .pcmFormatInt16, interleaved: true)
        guard audio.processingFormat.sampleRate == Double(sampleRate), audio.processingFormat.channelCount == 1,
              audio.length > 0, audio.length < 30 * sampleRate,
              let buffer = AVAudioPCMBuffer(pcmFormat: audio.processingFormat, frameCapacity: AVAudioFrameCount(audio.length)) else {
            throw BridgeError("Use an existing short 16 kHz mono speech fixture.")
        }
        try audio.read(into: buffer)
        guard let channel = buffer.int16ChannelData?[0] else { throw BridgeError("Could not read the fixture PCM.") }
        let pcm = Array(UnsafeBufferPointer(start: channel, count: Int(buffer.frameLength)))
        let data = pcm.withUnsafeBytes { Data($0) }
        guard try !decoder.decode(data).isEmpty else { throw BridgeError("Typhoon returned no text for the test PCM.") }

        // Essential data check in a temporary store so no personal session is touched.
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("thaibridge-check-" + UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = try LocalStore(root: root)
        var session = Session(title: "Smoke", source: "Fixture")
        try store.begin(session)
        let first = Segment(id: 1, start: 0, end: 16000, original: "Original", edited: "Edited")
        let second = Segment(id: 2, start: 16000, end: 32000, original: "Recent")
        try store.save(first, for: session.id)
        try store.save(second, for: session.id)
        try Data(repeating: 0, count: 320).write(to: store.pending(session.id).appendingPathComponent("3.pcm"))
        session.cursor = 1
        try store.save(session)
        let recovered = try store.recover().sessions
        let segments = try store.segments(session.id)
        let handoff = Handoff.prepare(scope: .since, session: recovered[0], segments: segments, selected: "",
                                     range: nil, prompt: .plain, language: "English", custom: "")
        guard recovered[0].status == .interrupted, recovered[0].cursor == 1, segments[0].original == "Original",
              segments[0].text == "Edited", handoff.cursor == 2, handoff.payload.hasSuffix("Recent"),
              !FileManager.default.fileExists(atPath: store.pending(session.id).path) else {
            throw BridgeError("Persistence or handoff smoke check failed.")
        }
        print("Offline ASR, original text, handoff cursor, and interrupted-session cleanup passed.")
        return 0
    } catch {
        FileHandle.standardError.write(Data(("Smoke check failed: \(error.localizedDescription)\n").utf8))
        return 1
    }
}

