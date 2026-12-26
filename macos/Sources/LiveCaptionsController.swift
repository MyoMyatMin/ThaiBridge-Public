#if THAIBRIDGE_STREAMING
import AppKit
import Foundation
import ScreenCaptureKit
import SwiftUI

/// Coordinates the opt-in floating live captions session using the existing
/// ScreenCaptureKit route and MacStreamingSession bridge.
/// Captions stay strictly in memory unless the user explicitly saves them.
@MainActor
final class LiveCaptionsController: ObservableObject {
    @Published private(set) var isRunning = false
    @Published private(set) var isPanelVisible = false
    @Published private(set) var streamingPackURL: URL?

    let store: LiveCaptionsStore
    var managedPackURL: URL?
    var onSaveSession: ((String, [FinalCaption], Bool) -> Result<Void, Error>)?

    private var panelController: CaptionPanelController?
    private var task: Task<Void, Never>?
    private var lastSource: AudioSource?
    private var stopRequested = false
    private var dismissAfterStop = false
    private let defaults = BridgePreferences.defaults
    private let commandBox = CommandBox()

    private static let packKey = "streamingPackPath"
    private static let fontSizeKey = "captionFontSize"
    private static let displayModeKey = "captionDisplayMode"

    private final class CommandBox: @unchecked Sendable {
        private let lock = NSLock()
        private var value = MacStreamingSession.Command.continueCapture

        func set(_ command: MacStreamingSession.Command) {
            lock.lock()
            value = command
            lock.unlock()
        }

        func get() -> MacStreamingSession.Command {
            lock.lock()
            defer { lock.unlock() }
            return value
        }
    }

    init() {
        let savedSize = defaults.object(forKey: Self.fontSizeKey) as? Double ?? CaptionBuffer.defaultFontSize
        let savedMode = defaults.string(forKey: Self.displayModeKey).flatMap(CaptionDisplayMode.init(rawValue:)) ?? .transcript
        store = LiveCaptionsStore(fontSize: savedSize, displayMode: savedMode)
        streamingPackURL = resolveStreamingPack()
        let actions = CaptionOverlayActions(
            onStop: { [weak self] in self?.stop() },
            onRetry: { [weak self] in self?.retry() },
            onDismiss: { [weak self] in self?.dismiss() },
            onAdjustFontSize: { [weak self] delta in self?.adjustFontSize(by: delta) },
            onSetDisplayMode: { [weak self] mode in self?.setDisplayMode(mode) },
            onCopyAll: { [weak self] in self?.copyAll() },
            onSendTo: { [weak self] target in self?.sendTo(target) },
            onSave: { [weak self] in self?.saveTranscript() }
        )
        panelController = CaptionPanelController(store: store, actions: actions)
    }

    var isBusy: Bool { isRunning }

    func chooseStreamingPack() {
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.message = "Select the verified four-file Typhoon ASR Edge Streaming folder."
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do {
            try EdgeStreamingModel.verify(url)
        } catch {
            store.fail(error.localizedDescription, recoverable: false)
            showPanel()
            return
        }
        defaults.set(url.path, forKey: Self.packKey)
        streamingPackURL = url
    }

    func refreshPackSelection() {
        streamingPackURL = resolveStreamingPack()
    }

    func start(source: AudioSource, canStart: Bool) {
        beginSession(source: source, canStart: canStart, preservingFinals: false)
    }

    /// Retries on the exact same audio source without silently switching sources.
    func retry() {
        guard !isRunning, let source = lastSource else { return }
        beginSession(source: source, canStart: true, preservingFinals: true)
    }

    private func beginSession(source: AudioSource, canStart: Bool, preservingFinals: Bool) {
        guard canStart, !isRunning else { return }
        guard let pack = resolveStreamingPack() else {
            store.beginLoading(sourceName: source.name)
            store.fail("Select the verified Typhoon ASR Edge Streaming pack first.", recoverable: false)
            showPanel()
            return
        }
        lastSource = source
        streamingPackURL = pack
        stopRequested = false
        dismissAfterStop = false
        commandBox.set(.continueCapture)
        isRunning = true
        if preservingFinals {
            store.beginRetry(sourceName: source.name)
        } else {
            store.beginLoading(sourceName: source.name)
        }
        showPanel()

        let storeRef = store
        let box = commandBox
        task = Task { [weak self] in
            defer {
                Task { @MainActor in
                    guard let self else { return }
                    self.isRunning = false
                    self.task = nil
                    if self.dismissAfterStop {
                        self.dismissAfterStop = false
                        self.hideAndClear()
                    }
                }
            }
            do {
                _ = try await MacStreamingSession.run(
                    source: source,
                    pack: pack,
                    command: { box.get() },
                    onEvent: { event in
                        guard let mapped = Self.mapEvent(event) else { return }
                        Task { @MainActor in storeRef.apply(mapped) }
                    }
                )
                await MainActor.run { storeRef.finishStopped() }
            } catch is CancellationError {
                await MainActor.run { storeRef.finishStopped() }
            } catch {
                let classified = Self.classifyError(error)
                await MainActor.run { storeRef.fail(classified.message, recoverable: classified.recoverable) }
            }
        }
    }

    func stop() {
        guard isRunning, !stopRequested else { return }
        stopRequested = true
        store.beginStopping()
        commandBox.set(.stop)
    }

    func dismiss() {
        if isRunning {
            dismissAfterStop = true
            store.beginStopping()
            commandBox.set(.cancel)
        } else {
            hideAndClear()
        }
    }

    func stopForQuit(_ completion: @escaping () -> Void) {
        guard let activeTask = task else {
            hideAndClear()
            completion()
            return
        }
        dismissAfterStop = true
        commandBox.set(.stop)
        Task { @MainActor in
            await activeTask.value
            self.hideAndClear()
            completion()
        }
    }

    func adjustFontSize(by delta: Double) {
        store.adjustFontSize(by: delta)
        defaults.set(store.buffer.fontSize, forKey: Self.fontSizeKey)
    }

    func setDisplayMode(_ mode: CaptionDisplayMode) {
        store.setDisplayMode(mode)
        defaults.set(mode.rawValue, forKey: Self.displayModeKey)
    }

    func copyAll() {
        let text = store.buffer.plainFinalTranscript
        guard !text.isEmpty else {
            store.showNotice("No finalized text yet")
            return
        }
        let pasteboard = NSPasteboard.general
        pasteboard.clearContents()
        guard pasteboard.setString(text, forType: .string) else {
            store.showNotice("Copy failed")
            return
        }
        store.showNotice("Copied")
    }

    func sendTo(_ target: CaptionHandoffTarget) {
        let text = store.buffer.plainFinalTranscript
        guard !text.isEmpty else {
            store.showNotice("No finalized text yet")
            return
        }
        let prompt = Prompt(rawValue: defaults.string(forKey: "prompt") ?? "") ?? .translate
        let language = defaults.string(forKey: "language") ?? "English"
        let custom = defaults.string(forKey: "customPrompt") ?? ""
        let payload = prompt.payload(text, language: language, custom: custom)
        let pasteboard = NSPasteboard.general
        pasteboard.clearContents()
        guard pasteboard.setString(payload, forType: .string) else {
            store.showNotice("Copy failed")
            return
        }
        switch target {
        case .chatGPT:
            Destination.chatGPT.open()
            store.showNotice("Copied for ChatGPT")
        case .gemini:
            Destination.gemini.open()
            store.showNotice("Copied for Gemini")
        case .copyWithPrompt:
            store.showNotice("Prompt copied")
        }
    }

    func saveTranscript() {
        let finals = store.buffer.finals
        guard !finals.isEmpty else {
            store.showNotice("Nothing to save")
            return
        }
        guard let onSaveSession else {
            store.showNotice("Storage unavailable")
            return
        }
        let interrupted = store.buffer.lastError != nil
        let sourceName = store.buffer.sourceName.isEmpty ? "Live Captions" : store.buffer.sourceName
        switch onSaveSession(sourceName, finals, interrupted) {
        case .success:
            store.markSaved()
            store.showNotice("Saved to Sessions")
        case let .failure(error):
            store.showNotice("Save failed: \(error.localizedDescription)")
        }
    }

    func refreshAppearance() {
        panelController?.applyAppearance()
    }

    private func showPanel() {
        panelController?.show()
        isPanelVisible = true
    }

    private func hideAndClear() {
        panelController?.hide()
        store.clear()
        lastSource = nil
        isPanelVisible = false
    }

    private func resolveStreamingPack() -> URL? {
        if let managed = managedPackURL, EdgeStreamingModel.hasCompleteFiles(managed) {
            return managed
        }
        if let path = defaults.string(forKey: Self.packKey), !path.isEmpty {
            let url = URL(fileURLWithPath: path, isDirectory: true)
            if EdgeStreamingModel.hasCompleteFiles(url) { return url }
        }
        if let bundled = Bundle.main.resourceURL?.appendingPathComponent("EdgeStreaming", isDirectory: true),
           EdgeStreamingModel.hasCompleteFiles(bundled) {
            return bundled
        }
        return nil
    }

    private static func looksLikeStreamingPack(_ url: URL) -> Bool {
        let fm = FileManager.default
        return ["config.json", "model.safetensors", "tokenizer.json", "vocab.json"]
            .allSatisfy { fm.fileExists(atPath: url.appendingPathComponent($0).path) }
    }

    nonisolated private static func mapEvent(_ event: StreamingCapture.Event) -> CaptionEvent? {
        switch event.type {
        case "ready":
            return .ready(lookaheadMs: event.provenance?.lookaheadMs ?? 0)
        case "utterance":
            guard let id = event.id else { return nil }
            switch event.kind {
            case "started":
                return .started(id: id)
            case "partial":
                return .partial(id: id, text: event.text ?? "")
            case "final":
                return .final(
                    id: id,
                    text: event.text ?? "",
                    startSample: event.startSample ?? 0,
                    endSample: event.endSample ?? 0,
                    reason: event.reason
                )
            case "cancelled":
                return .cancelled(id: id)
            default:
                return nil
            }
        case "gap":
            return .gap(
                startSample: event.startSample ?? 0,
                endSample: event.endSample ?? 0,
                reason: event.reason ?? "missing_capture"
            )
        case "barrier":
            return .barrier
        case "terminal":
            return .terminal(reason: event.reason ?? "unknown", detail: event.detail)
        default:
            return nil
        }
    }

    private static func classifyError(_ error: Error) -> (message: String, recoverable: Bool) {
        if let interruption = error as? MacStreamingSession.Interruption {
            switch interruption {
            case let .sourceClosed(message):
                return (message, false)
            case let .streamInterrupted(message):
                return (message, true)
            }
        }
        let nsError = error as NSError
        if nsError.domain == SCStreamErrorDomain,
           nsError.code == SCStreamError.Code.userDeclined.rawValue {
            return (screenCapturePermissionMessage(error: nsError), false)
        }
        return (error.localizedDescription, true)
    }
}

struct LiveCaptionsControls: View {
    @ObservedObject var model: AppModel
    @ObservedObject private var captions: LiveCaptionsController

    init(model: AppModel) {
        self.model = model
        self._captions = ObservedObject(wrappedValue: model.captions)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Live Captions (Streaming · 960 ms)").font(.headline)
                    Text(packSubtitle)
                        .font(.caption)
                        .foregroundStyle(captions.streamingPackURL == nil ? Color.orange : .secondary)
                        .lineLimit(1)
                        .truncationMode(.middle)
                }
                Spacer(minLength: 8)
                Button(model.hasImportedStreamingModel ? "Replace Pack…" : "Import Pack…") {
                    Task { await model.installStreamingModel() }
                }
                    .buttonStyle(NeutralControl())
                    .disabled(captions.isRunning || model.activeID != nil || model.isBusy)
                if captions.isRunning {
                    Button { captions.stop() } label: {
                        Label("Stop Captions", systemImage: "stop.fill")
                    }
                    .buttonStyle(NeutralControl(prominent: true))
                } else {
                    Button { model.startLiveCaptions() } label: {
                        Label("Live Captions", systemImage: "captions.bubble")
                    }
                    .buttonStyle(NeutralControl())
                    .disabled(model.selectedSource == nil || model.activeID != nil || model.isBusy || captions.streamingPackURL == nil)
                }
            }
            Text("Floating overlay stays temporary until you choose Save.")
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
    }

    private var packSubtitle: String {
        if model.hasImportedStreamingModel {
            return "Imported streaming model ready"
        }
        if let url = captions.streamingPackURL {
            return "Pack: \(url.lastPathComponent)"
        }
        return "Streaming model not imported yet"
    }
}
#endif
