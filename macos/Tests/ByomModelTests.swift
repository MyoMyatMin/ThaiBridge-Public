import Foundation

@main
struct ByomModelTests {
    static func expect(_ condition: Bool, _ message: String) {
        if !condition {
            fputs("FAIL: \(message)\n", stderr)
            exit(1)
        }
    }

    static func expectThrows(_ message: String, contains expected: String, _ block: () throws -> Void) {
        do {
            try block()
            fputs("FAIL: expected error for \(message)\n", stderr)
            exit(1)
        } catch {
            let desc = error.localizedDescription
            if !desc.contains(expected) {
                fputs("FAIL: \(message) threw '\(desc)' which did not contain '\(expected)'\n", stderr)
                exit(1)
            }
        }
    }

    static func main() throws {
        let args = Array(CommandLine.arguments.dropFirst())
        guard args.count >= 2 else {
            fputs("Usage: byom-tests <batch-edge-dir> <streaming-edge-dir> [verifier-dir]\n", stderr)
            exit(2)
        }
        let batchSource = URL(fileURLWithPath: args[0], isDirectory: true)
        let streamSource = URL(fileURLWithPath: args[1], isDirectory: true)
        let verifierSource = args.count >= 3 ? URL(fileURLWithPath: args[2], isDirectory: true) : nil

        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("thaibridge-byom-tests-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: root) }

        // 1. Fresh install without bundled or imported models
        let store = try LocalStore(root: root)
        expect(EdgeModel.bundled == nil, "BYOM test binary should have no bundled Edge model")
        expect(!EdgeModel.hasCompleteFiles(store.importedModel), "fresh store has no batch Edge model")
        expect(!EdgeStreamingModel.hasCompleteFiles(store.importedStreamingModel), "fresh store has no streaming model")

        // 2. Missing file handling (empty directory)
        let emptyDir = root.appendingPathComponent("empty", isDirectory: true)
        try FileManager.default.createDirectory(at: emptyDir, withIntermediateDirectories: true)
        expectThrows("batch missing file", contains: "Missing model file") {
            try EdgeModel.verify(emptyDir)
        }
        expectThrows("streaming missing file", contains: "Missing model file") {
            try EdgeStreamingModel.verify(emptyDir)
        }

        // 3. Incompatible model cross-detection (streaming folder passed to batch, batch passed to streaming)
        expectThrows("streaming into batch", contains: "Typhoon ASR Edge Streaming") {
            try EdgeModel.verify(streamSource)
        }
        expectThrows("batch into streaming", contains: "batch Typhoon ASR Edge") {
            try EdgeStreamingModel.verify(batchSource)
        }

        // 4. Corrupted file detection (single-byte mutation in config.json)
        let corruptBatch = root.appendingPathComponent("corrupt-batch", isDirectory: true)
        try FileManager.default.copyItem(at: batchSource, to: corruptBatch)
        let cfg = corruptBatch.appendingPathComponent("config.json")
        var bytes = try Data(contentsOf: cfg)
        bytes[0] ^= 0xFF
        try bytes.write(to: cfg)
        expectThrows("corrupted batch config.json", contains: "corrupted or incompatible") {
            try EdgeModel.verify(corruptBatch)
        }

        let corruptStream = root.appendingPathComponent("corrupt-stream", isDirectory: true)
        try FileManager.default.copyItem(at: streamSource, to: corruptStream)
        let scfg = corruptStream.appendingPathComponent("config.json")
        var sbytes = try Data(contentsOf: scfg)
        sbytes[0] ^= 0xFF
        try sbytes.write(to: scfg)
        expectThrows("corrupted streaming config.json", contains: "corrupted or incompatible") {
            try EdgeStreamingModel.verify(corruptStream)
        }

        // 5. Valid batch + streaming import into LocalStore
        let installedBatch = try EdgeModel.install(from: batchSource, in: store.root)
        expect(installedBatch.path == store.importedModel.path, "batch installed to LocalStore.importedModel")
        expect(EdgeModel.hasCompleteFiles(store.importedModel), "batch files complete after install")
        try EdgeModel.verify(store.importedModel)

        let installedStream = try EdgeStreamingModel.install(from: streamSource, in: store.root)
        expect(installedStream.path == store.importedStreamingModel.path, "streaming installed to LocalStore.importedStreamingModel")
        expect(EdgeStreamingModel.hasCompleteFiles(store.importedStreamingModel), "streaming files complete after install")
        try EdgeStreamingModel.verify(store.importedStreamingModel)

        // 6. Optional local keyword verifiers import when present
        if let verifierSource {
            let batchWithKws = root.appendingPathComponent("batch-with-kws", isDirectory: true)
            try FileManager.default.copyItem(at: batchSource, to: batchWithKws)
            for name in EdgeModel.optionalVerifiers.keys {
                try FileManager.default.copyItem(
                    at: verifierSource.appendingPathComponent(name),
                    to: batchWithKws.appendingPathComponent(name)
                )
            }
            _ = try EdgeModel.install(from: batchWithKws, in: store.root)
            expect(EdgeModel.hasKeywordVerifiers(store.importedModel), "optional keyword verifiers imported alongside Edge")
        }

        // 7. Upgrade & session preservation across store reload
        var session = Session(title: "Pre-upgrade session", source: "Browser")
        session.status = .completed
        try store.begin(session)
        try store.save(Segment(id: 1, start: 0, end: 16_000, original: "สวัสดีครับ", edited: "สวัสดีครับผม"), for: session.id)
        try store.clearPending(session.id)

        let reloaded = try LocalStore(root: root)
        let recovery = try reloaded.recover()
        expect(recovery.warnings == 0, "no warnings on clean reload")
        expect(recovery.sessions.count == 1 && recovery.sessions[0].title == "Pre-upgrade session", "session preserved across upgrade")
        let segs = try reloaded.segments(session.id)
        expect(segs.count == 1 && segs[0].original == "สวัสดีครับ" && segs[0].edited == "สวัสดีครับผม", "original & edited text preserved")
        expect(EdgeModel.hasCompleteFiles(reloaded.importedModel), "imported batch model preserved across upgrade")
        expect(EdgeStreamingModel.hasCompleteFiles(reloaded.importedStreamingModel), "imported streaming model preserved across upgrade")

        print("ByomModelTests: ALL PASSED (fresh, missing, incompatible, corrupt, batch+streaming import, verifiers, upgrade preservation)")
    }
}
