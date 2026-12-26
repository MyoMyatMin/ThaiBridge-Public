import Foundation

@main
struct VadCaptureTests {
    static func main() throws {
        let model = URL(fileURLWithPath: CommandLine.arguments[1])
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("thaibridge-vad-" + UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = try LocalStore(root: root)
        let session = Session(title: "Synthetic VAD", source: "Generated PCM")
        try store.begin(session)
        let done = DispatchSemaphore(value: 0)
        let pipeline = CapturePipeline(store: store, sessionID: session.id,
            decoder: try EdgeDecoder(directory: model), vadMode: .balanced) { output in
                if case let .finished(error) = output {
                    precondition(error == nil, error ?? "")
                    done.signal()
                }
            }

        let quiet = Int(TB_VAD_MAX) + 317
        let speech = 1600
        let tail = 12800
        let samples = [Int16](repeating: 0, count: quiet) +
            [Int16](repeating: 300, count: speech) + [Int16](repeating: 0, count: tail)

        pipeline.queue.sync {
            for first in stride(from: 0, to: samples.count, by: 709) {
                let input = Array(samples[first..<min(first + 709, samples.count)])
                pipeline.ingest(input, hasSignal: true, level: 0)
            }
        }
        pipeline.active(false)
        pipeline.active(true)
        pipeline.queue.async {
            pipeline.ingest([0, 0, 0], hasSignal: true, level: 0)
        }
        pipeline.finish()
        precondition(done.wait(timeout: .now() + 30) == .success)

        let segments = try store.segments(session.id)
        precondition(segments.count == 4)
        precondition(segments[0].start == 0 && segments[0].end == Int(TB_VAD_MAX) - Int(TB_VAD_PRE_ROLL))
        precondition(segments[0].original.isEmpty && segments[0].boosted == nil)
        precondition(segments[1].start == segments[0].end)
        precondition(segments[1].end >= quiet + speech + Int(TB_VAD_PAUSE) - Int(TB_VAD_PRE_ROLL))
        precondition(segments[2].start == segments[1].end && segments[2].end == samples.count)
        precondition(segments[3].start == samples.count && segments[3].end == samples.count + 3)
        precondition(segments.allSatisfy { $0.failure == nil })
        precondition(!FileManager.default.fileExists(atPath: store.pending(session.id).path))
        print("PASS: synthetic macOS capture spans, speech padding, pause/resume, tiny final tail and pending PCM cleanup.")
    }
}
