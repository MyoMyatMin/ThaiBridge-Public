import AppKit
import Foundation

@main
struct CaptionStateTests {
    static func main() {
        testLoadingAndListening()
        testPartialReplacementWithoutDuplication()
        testFinalDeduplicationAndBoundedHistory()
        testCancelGapAndBarrier()
        testFontSizeClamping()
        testStopAndDismissClearTemporaryText()
        testTerminalErrorStates()
        testRetryPreservesFinalsAcrossGenerations()
        testCompactDisplayMode()
        testNonActivatingPanelProperties()
        print("PASS: caption state, partial replacement, final dedup, retry preservation, compact mode, cancel/gap, font size, ephemeral dismiss, error states, and non-activating panel properties.")
    }

    private static func testLoadingAndListening() {
        var buffer = CaptionBuffer()
        precondition(buffer.phase == .idle)
        precondition(!buffer.hasText)

        buffer.beginLoading(sourceName: "Safari")
        precondition(buffer.phase == .loading)
        precondition(buffer.sourceName == "Safari")
        precondition(buffer.lookaheadMs == nil)

        buffer.apply(.ready(lookaheadMs: 960))
        precondition(buffer.phase == .listening)
        precondition(buffer.lookaheadMs == 960)
    }

    private static func testPartialReplacementWithoutDuplication() {
        var buffer = CaptionBuffer()
        buffer.beginLoading(sourceName: "Zoom")
        buffer.apply(.ready(lookaheadMs: 960))
        buffer.apply(.started(id: 1))
        buffer.apply(.partial(id: 1, text: "สวัสดี"))
        precondition(buffer.partial == ActivePartial(id: 1, text: "สวัสดี"))
        precondition(buffer.finals.isEmpty)

        // Subsequent partial replaces the earlier snapshot instead of appending.
        buffer.apply(.partial(id: 1, text: "สวัสดีครับ"))
        precondition(buffer.partial == ActivePartial(id: 1, text: "สวัสดีครับ"))
        precondition(buffer.finals.isEmpty)

        // Empty partial clears it.
        buffer.apply(.partial(id: 1, text: "   "))
        precondition(buffer.partial == nil)
    }

    private static func testFinalDeduplicationAndBoundedHistory() {
        var buffer = CaptionBuffer()
        buffer.beginLoading(sourceName: "Meet")
        buffer.apply(.ready(lookaheadMs: 960))
        buffer.apply(.partial(id: 1, text: "กำลังพูด"))
        buffer.apply(.final(id: 1, text: "กำลังพูดอยู่", startSample: 0, endSample: 16_000, reason: "endpoint"))
        precondition(buffer.partial == nil)
        precondition(buffer.finals.count == 1)
        precondition(buffer.finals[0].text == "กำลังพูดอยู่")

        // Duplicate final ID must not be added twice.
        buffer.apply(.final(id: 1, text: "กำลังพูดอยู่", startSample: 0, endSample: 16_000, reason: "endpoint"))
        precondition(buffer.finals.count == 1)

        // Empty finalized text clears partial without appending an empty row.
        buffer.apply(.partial(id: 2, text: "noise"))
        buffer.apply(.final(id: 2, text: "  ", startSample: 16_000, endSample: 20_000, reason: "endpoint"))
        precondition(buffer.partial == nil)
        precondition(buffer.finals.count == 1)

        // Bounded history caps memory and tracks trimmed count transparently.
        for i in 3...UInt64(CaptionBuffer.maxFinalCount + 25) {
            buffer.apply(.final(id: i, text: "ประโยค \(i)", startSample: i * 100, endSample: i * 100 + 50, reason: "endpoint"))
        }
        precondition(buffer.finals.count == CaptionBuffer.maxFinalCount)
        precondition(buffer.droppedFinalCount == 24)
        precondition(buffer.finals.last?.text == "ประโยค \(CaptionBuffer.maxFinalCount + 25)")
    }

    private static func testCancelGapAndBarrier() {
        var buffer = CaptionBuffer()
        buffer.beginLoading(sourceName: "Safari")
        buffer.apply(.ready(lookaheadMs: 960))
        buffer.apply(.partial(id: 10, text: "ไม่สมบูรณ์"))
        buffer.apply(.cancelled(id: 10))
        precondition(buffer.partial == nil)
        precondition(buffer.finals.isEmpty)

        buffer.apply(.gap(startSample: 320, endSample: 960, reason: "missing_capture"))
        precondition(buffer.gapCount == 1)
        precondition(buffer.lastGapSamples == 640)

        buffer.apply(.partial(id: 11, text: "ก่อนรีเซ็ต"))
        buffer.apply(.barrier)
        precondition(buffer.partial == nil)
    }

    private static func testFontSizeClamping() {
        var buffer = CaptionBuffer(fontSize: 5)
        precondition(buffer.fontSize == CaptionBuffer.minFontSize)
        buffer.adjustFontSize(by: 100)
        precondition(buffer.fontSize == CaptionBuffer.maxFontSize)
        buffer.adjustFontSize(by: -4)
        precondition(buffer.fontSize == CaptionBuffer.maxFontSize - 4)
        buffer.setFontSize(.nan)
        precondition(buffer.fontSize == CaptionBuffer.defaultFontSize)
    }

    private static func testStopAndDismissClearTemporaryText() {
        var buffer = CaptionBuffer()
        buffer.beginLoading(sourceName: "Safari")
        buffer.apply(.ready(lookaheadMs: 960))
        buffer.apply(.partial(id: 1, text: "ชั่วคราว"))
        buffer.apply(.final(id: 2, text: "บันทึกชั่วคราว", startSample: 0, endSample: 1000, reason: "explicit"))
        buffer.beginStopping()
        precondition(buffer.phase == .stopping)
        buffer.apply(.terminal(reason: "stopped", detail: nil))
        precondition(buffer.phase == .idle)
        precondition(buffer.partial == nil)
        precondition(buffer.finals.count == 1)

        // Dismiss clears all temporary caption data.
        buffer.clear()
        precondition(buffer.phase == .idle)
        precondition(!buffer.hasText)
        precondition(buffer.sourceName.isEmpty)
        precondition(buffer.gapCount == 0)
    }

    private static func testTerminalErrorStates() {
        var buffer = CaptionBuffer()
        buffer.beginLoading(sourceName: "Safari")
        buffer.apply(.final(id: 1, text: "ก่อนเกิดข้อผิดพลาด", startSample: 0, endSample: 500, reason: "endpoint"))
        buffer.apply(.terminal(reason: "load_failed", detail: "checksum mismatch"))
        if case let .error(message, recoverable) = buffer.phase {
            precondition(message.contains("checksum mismatch"))
            precondition(!recoverable)
        } else {
            fatalError("expected error phase")
        }
        // Finalized captions remain accessible on error.
        precondition(buffer.plainFinalTranscript == "ก่อนเกิดข้อผิดพลาด")
        // A later stopped terminal must not mask the error.
        buffer.apply(.terminal(reason: "stopped", detail: nil))
        if case .error = buffer.phase {} else {
            fatalError("error phase should remain visible")
        }
    }

    private static func testRetryPreservesFinalsAcrossGenerations() {
        var buffer = CaptionBuffer()
        buffer.beginLoading(sourceName: "Brave Browser")
        buffer.apply(.ready(lookaheadMs: 960))
        buffer.apply(.final(id: 1, text: "ประโยคแรก", startSample: 0, endSample: 16_000, reason: "endpoint"))
        buffer.fail("Audio stream interrupted.", recoverable: true)
        precondition(buffer.phase.isRecoverableError)
        precondition(buffer.finals.count == 1)

        buffer.beginRetry(sourceName: "Brave Browser")
        precondition(buffer.phase == .loading)
        precondition(buffer.finals.count == 1)
        buffer.apply(.ready(lookaheadMs: 960))
        // New worker restarts utterance IDs at 1; generation separates it from the pre-retry final.
        buffer.apply(.final(id: 1, text: "ประโยคที่สอง", startSample: 0, endSample: 16_000, reason: "endpoint"))
        precondition(buffer.finals.count == 2)
        precondition(buffer.finals.map(\.text) == ["ประโยคแรก", "ประโยคที่สอง"])
        // Duplicate within the same generation is still ignored.
        buffer.apply(.final(id: 1, text: "ประโยคที่สอง", startSample: 0, endSample: 16_000, reason: "endpoint"))
        precondition(buffer.finals.count == 2)

        buffer.markSaved()
        precondition(buffer.isSaved)
        buffer.apply(.final(id: 2, text: "ประโยคที่สาม", startSample: 16_000, endSample: 32_000, reason: "endpoint"))
        precondition(!buffer.isSaved)
    }

    private static func testCompactDisplayMode() {
        var buffer = CaptionBuffer(displayMode: .compact)
        precondition(buffer.displayMode == .compact)
        buffer.beginLoading(sourceName: "Brave Browser")
        buffer.apply(.ready(lookaheadMs: 960))
        buffer.apply(.final(id: 1, text: "หนึ่ง", startSample: 0, endSample: 100, reason: "endpoint"))
        buffer.apply(.final(id: 2, text: "สอง", startSample: 100, endSample: 200, reason: "endpoint"))
        buffer.apply(.final(id: 3, text: "สาม", startSample: 200, endSample: 300, reason: "endpoint"))
        let noPartial = buffer.compactLines
        precondition(noPartial.finalized.map(\.text) == ["สอง", "สาม"])
        precondition(noPartial.partial == nil)

        buffer.apply(.partial(id: 4, text: "กำลังพูด"))
        let withPartial = buffer.compactLines
        precondition(withPartial.finalized.map(\.text) == ["สาม"])
        precondition(withPartial.partial?.text == "กำลังพูด")
        buffer.setDisplayMode(.transcript)
        precondition(buffer.displayMode == .transcript)
    }

    private static func testNonActivatingPanelProperties() {
        let panel = NonActivatingCaptionPanel(contentRect: NSRect(x: 0, y: 0, width: 520, height: 180))
        precondition(panel.styleMask.contains(.nonactivatingPanel))
        precondition(panel.styleMask.contains(.resizable))
        precondition(panel.level == .floating)
        precondition(panel.isFloatingPanel)
        precondition(!panel.hidesOnDeactivate)
        precondition(panel.isMovableByWindowBackground)
        precondition(!panel.canBecomeKey)
        precondition(!panel.canBecomeMain)
        precondition(panel.collectionBehavior.contains(.canJoinAllSpaces))
    }
}
