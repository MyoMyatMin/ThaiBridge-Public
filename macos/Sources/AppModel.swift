import AppKit
import Combine
import Foundation
import ScreenCaptureKit

@MainActor
final class AppModel: ObservableObject {
    @Published var sessions: [Session] = []
    @Published var sources: [AudioSource] = []
    @Published var selectedSource: Int32?
    @Published var viewingID: UUID?
    @Published var viewedSegments: [Segment] = []
    @Published var activeSegments: [Segment] = []
    @Published var activeID: UUID?
    @Published var isBusy = false
    @Published var level: Double = 0
    @Published var pendingFrames = 0
    @Published var error: String?
    @Published var feedback: ContextMessage?
    @Published var hasImportedModel = false
    @Published var hasImportedStreamingModel = false
    @Published var showWorkspace = false
    #if THAIBRIDGE_STREAMING
    let captions = LiveCaptionsController()
    #endif

    private let store: LocalStore?
    private var instanceLock: AppInstanceLock?
    private var captureActivity: NSObjectProtocol?
    private var captureLease: CaptureLease?
    private var pipeline: CapturePipeline?
    private var stream: SCStream?
    private var source: AudioSource?
    private var sourceMonitor: Task<Void, Never>?
    private var finishing = false
    private var interruption: String?
    private var afterFinish: (() -> Void)?
    private let defaults = BridgePreferences.defaults

    init() {
        do {
            let repository = try LocalStore()
            let lock = try AppInstanceLock(root: repository.root)
            store = repository
            instanceLock = lock
            hasImportedModel = EdgeModel.hasCompleteFiles(repository.importedModel)
            hasImportedStreamingModel = EdgeStreamingModel.hasCompleteFiles(repository.importedStreamingModel)
            #if THAIBRIDGE_STREAMING
            captions.managedPackURL = repository.importedStreamingModel
            captions.refreshPackSelection()
            #endif
            do {
                let recovery = try repository.recover()
                sessions = recovery.sessions
                if recovery.warnings > 0 {
                    self.error = "ThaiBridge could not read some local session data or remove all temporary audio. Available sessions are shown."
                }
            }
            catch { self.error = "Could not read local sessions: \(error.localizedDescription)" }
        } catch {
            store = nil
            self.error = "Could not open private application storage: \(error.localizedDescription)"
        }
        #if THAIBRIDGE_STREAMING
        captions.onSaveSession = { [weak self] sourceName, finals, interrupted in
            guard let self else { return .failure(BridgeError("Application storage is unavailable.")) }
            return self.saveCaptionSession(sourceName: sourceName, finals: finals, interrupted: interrupted)
        }
        #endif
    }

    var modelURL: URL? { hasImportedModel ? store?.importedModel : EdgeModel.bundled }
    var keywordVerifierDirectory: URL? {
        if let modelURL, EdgeModel.hasKeywordVerifiers(modelURL) {
            return modelURL
        }
        if let bundled = Bundle.main.resourceURL?.appendingPathComponent("EdgeKeywords"),
           EdgeModel.hasKeywordVerifiers(bundled) {
            return bundled
        }
        return nil
    }
    var hasKeywordVerifiers: Bool { keywordVerifierDirectory != nil }
    var active: Session? { sessions.first { $0.id == activeID } }
    var viewed: Session? { sessions.first { $0.id == viewingID } }

    func refreshSources() async {
        do {
            let catalog = try await CaptureCatalog.load()
            sources = catalog.sources
            if !sources.contains(where: { $0.id == selectedSource }) {
                selectedSource = sources.first(where: { $0.bundleID == defaults.string(forKey: "sourceBundle") })?.id
            }
            if sources.isEmpty { showFeedback("Open the app you want to capture, then refresh sources.", in: .home, warning: true) }
        } catch { report(error) }
    }

    func start(modelOverride: String? = nil) async {
        guard let store, activeID == nil, !isBusy else { return }
        #if THAIBRIDGE_STREAMING
        guard !captions.isRunning else {
            error = "Stop live captions before starting a recording."
            return
        }
        #endif
        guard let selection = sources.first(where: { $0.id == selectedSource }) else {
            error = "Select a running application as the audio source."
            return
        }
        let modelID = modelOverride ?? defaults.string(forKey: "defaultModel") ?? EdgeModel.id
        guard modelID == EdgeModel.id else { error = "Choose an available model in Models."; return }
        guard let modelURL else { error = "Import the Typhoon ASR Edge model in Models."; return }
        isBusy = true
        interruption = nil
        feedback = nil
        defer { isBusy = false }
        let keywords = defaults.bool(forKey: "edgeBoostEnabled")
            ? defaults.string(forKey: "edgeKeywordList") ?? "" : ""
        let verifierDirectory = keywordVerifierDirectory
        if !keywords.isEmpty && verifierDirectory == nil {
            error = "Keyword boosting verifiers are not installed in your local Edge model folder. Prepare optional verifiers locally or turn off keyword boosting in Settings."
            return
        }
        let vadMode = defaults.string(forKey: "vadMode").flatMap(VadMode.init(rawValue:)) ?? .balanced
        let session = Session(title: selection.name + " · " + sessionDate(Date()),
                              source: selection.name)
        do {
            let lease = try CaptureLease.reserve()
            let catalog = try await CaptureCatalog.load()
            let decoder = try await Task.detached(priority: .userInitiated) {
                try EdgeModel.verify(modelURL)
                return try EdgeDecoder(directory: modelURL, keywordList: keywords, verifierDirectory: verifierDirectory)
            }.value
            try store.begin(session)
            sessions.insert(session, at: 0)
            activeID = session.id
            activeSegments = []
            pendingFrames = 0
            level = 0
            source = selection
            let capture = CapturePipeline(store: store, sessionID: session.id, decoder: decoder, vadMode: vadMode) { [weak self] event in
                DispatchQueue.main.async { self?.receive(event) }
            }
            pipeline = capture
            captureLease = lease
            captureActivity = ProcessInfo.processInfo.beginActivity(options: .userInitiatedAllowingIdleSystemSleep,
                                                                     reason: "Transcribe selected application audio")
            let started = try await catalog.start(source: selection, output: capture)
            guard activeID == session.id, !finishing else {
                try? await started.stopCapture()
                return
            }
            stream = started
            defaults.set(selection.bundleID, forKey: "sourceBundle")
            showWorkspace = true
            watchSource(selection)
        } catch {
            report(error)
            if pipeline != nil { await stop(reason: error.localizedDescription) }
        }
    }

    func pause() async {
        guard active?.status == .recording, !isBusy, !finishing else { return }
        isBusy = true
        defer { isBusy = false }
        // Freeze intake before stopping the native stream to avoid late samples on pause.
        pipeline?.active(false)
        do { try await stream?.stopCapture() }
        catch {
            await stop(reason: "Could not pause application audio: \(error.localizedDescription)")
            return
        }
        stream = nil
        updateActive { $0.status = .paused }
        level = 0
    }

    func resume() async {
        guard active?.status == .paused, let source, let pipeline, !isBusy, !finishing else { return }
        isBusy = true
        defer { isBusy = false }
        do {
            let catalog = try await CaptureCatalog.load()
            pipeline.active(true)
            let started = try await catalog.start(source: source, output: pipeline)
            guard self.pipeline === pipeline, !finishing else {
                try? await started.stopCapture()
                return
            }
            stream = started
            updateActive { $0.status = .recording }
        } catch { await stop(reason: "Could not resume: \(error.localizedDescription)") }
    }

    func stop(reason: String? = nil) async {
        guard let pipeline, !finishing else { return }
        finishing = true
        if let reason { interruption = reason }
        sourceMonitor?.cancel()
        sourceMonitor = nil
        updateActive { $0.status = .processing }
        let currentStream = stream
        stream = nil
        pipeline.active(false)
        do { try await currentStream?.stopCapture() }
        catch {
            if interruption == nil { interruption = "macOS could not finish capture: \(error.localizedDescription)" }
        }
        level = 0
        pipeline.finish()
    }

    private func watchSource(_ selection: AudioSource) {
        sourceMonitor?.cancel()
        sourceMonitor = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(2))
                guard !Task.isCancelled else { return }
                let running = NSRunningApplication(processIdentifier: selection.id)
                if running?.isTerminated != false || running?.bundleIdentifier != selection.bundleID {
                    await self?.stop(reason: "\(selection.name) closed. Previously captured audio was processed.")
                    return
                }
            }
        }
    }

    private func receive(_ event: CapturePipeline.Event) {
        guard let id = activeID, let index = sessions.firstIndex(where: { $0.id == id }) else { return }
        switch event {
        case let .audio(frames, pending, measured):
            if sessions[index].frames != frames { sessions[index].frames = frames }
            pendingFrames = pending
            if sessions[index].status == .recording { level = measured }
        case let .segment(segment):
            activeSegments.append(segment)
            if viewingID == id { viewedSegments = activeSegments }
            persist(sessions[index])
            if segment.failure != nil { showFeedback("A segment could not be transcribed at \(clockTime(segment.start)).", in: .transcript(id), warning: true) }
        case let .fatal(message):
            interruption = message
            error = message
            Task { await stop(reason: message) }
        case let .finished(message):
            let issue = message ?? interruption
            sessions[index].status = issue == nil ? .completed : .interrupted
            sessions[index].issue = issue
            persist(sessions[index])
            if viewingID == nil || viewingID == id {
                viewingID = id
                viewedSegments = activeSegments
            }
            activeID = nil
            pipeline = nil
            captureLease = nil
            if let captureActivity { ProcessInfo.processInfo.endActivity(captureActivity) }
            captureActivity = nil
            source = nil
            finishing = false
            pendingFrames = 0
            level = 0
            afterFinish?()
            afterFinish = nil
        }
    }

    #if THAIBRIDGE_STREAMING
    func startLiveCaptions() {
        guard let selection = sources.first(where: { $0.id == selectedSource }) else {
            error = "Select a running application as the audio source."
            return
        }
        captions.start(source: selection, canStart: activeID == nil && !isBusy)
    }

    private func saveCaptionSession(sourceName: String, finals: [FinalCaption], interrupted: Bool) -> Result<Void, Error> {
        guard let store else { return .failure(BridgeError("Local session storage is unavailable.")) }
        var session = Session(title: "\(sourceName) · Captions · \(sessionDate(Date()))", source: sourceName)
        session.modelID = "typhoon-asr-edge-streaming"
        session.modelVersion = "caca4873"
        session.engine = "typhoon-asr-inference@0974c697"
        session.status = interrupted ? .interrupted : .completed
        if interrupted {
            session.issue = "Live captions ended after a capture interruption. Saved available finalized lines."
        }
        // Keep saved segment timestamps strictly monotonic and non-overlapping across retries.
        var offset = 0
        var segments: [Segment] = []
        segments.reserveCapacity(finals.count)
        for (index, item) in finals.enumerated() {
            let span = max(1, Int(min(item.endSample >= item.startSample ? item.endSample - item.startSample : 1, UInt64(Int.max / 4))))
            let start = offset
            let end = offset + span
            offset = end
            segments.append(Segment(id: index + 1, start: start, end: end, original: item.text))
        }
        session.frames = offset
        do {
            try store.begin(session)
            for seg in segments {
                try store.save(seg, for: session.id)
            }
            try store.clearPending(session.id)
            sessions.insert(session, at: 0)
            return .success(())
        } catch {
            return .failure(error)
        }
    }
    #endif

    func requestQuit(_ completion: @escaping () -> Void) -> Bool {
        if pipeline != nil {
            afterFinish = completion
            Task { await stop() }
            return false
        }
        #if THAIBRIDGE_STREAMING
        if captions.isRunning {
            captions.stopForQuit(completion)
            return false
        }
        #endif
        return true
    }

    private func updateActive(_ apply: (inout Session) -> Void) {
        guard let id = activeID, let i = sessions.firstIndex(where: { $0.id == id }) else { return }
        apply(&sessions[i])
        persist(sessions[i])
    }

    func open(_ id: UUID) {
        do {
            viewedSegments = id == activeID ? activeSegments : try store?.segments(id) ?? []
            viewingID = id
        } catch { report(error) }
    }

    func rename(_ id: UUID, title: String) {
        let title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty, let index = sessions.firstIndex(where: { $0.id == id }) else { return }
        var changed = sessions[index]
        changed.title = title
        if persist(changed) { sessions[index] = changed }
    }

    func delete(_ id: UUID) {
        guard id != activeID else { return }
        do {
            try store?.delete(id)
            sessions.removeAll { $0.id == id }
            if viewingID == id { viewingID = nil; viewedSegments = [] }
        } catch { report(error) }
    }

    func merge(ids: [UUID], title: String, continuous: Bool) throws -> Session {
        guard let store else { throw BridgeError("Local session storage is unavailable.") }
        let sources = ids.compactMap { id in sessions.first { $0.id == id } }
        guard sources.count == ids.count, !ids.contains(where: { $0 == activeID }) else {
            throw BridgeError("A selected session is unavailable or still recording.")
        }
        var segmentsBySession: [UUID: [Segment]] = [:]
        for source in sources {
            segmentsBySession[source.id] = try store.segmentsForMerge(source.id)
        }
        let plan = try mergeSessions(sources: sources, segmentsBySession: segmentsBySession,
                                     title: title, started: Date(), continuous: continuous)
        try store.publishMerge(plan)
        sessions.insert(plan.session, at: 0)
        return plan.session
    }

    func edit(_ segment: Segment, of id: UUID, text: String?) {
        do {
            var changed = segment
            changed.edited = text
            try store?.save(changed, for: id)
            if id == activeID, let i = activeSegments.firstIndex(where: { $0.id == segment.id }) { activeSegments[i] = changed }
            if viewingID == id, let i = viewedSegments.firstIndex(where: { $0.id == segment.id }) { viewedSegments[i] = changed }
        } catch { report(error) }
    }

    func bookmark() {
        updateActive { $0.bookmarks.append(Bookmark(frame: $0.frames)) }
        if let active { showFeedback("Bookmarked \(clockTime(active.frames)).", in: .transcript(active.id)) }
    }

    func copy(_ payload: Handoff, of id: UUID, destination: Destination, fromAssist: Bool = false) {
        let context: FeedbackContext = fromAssist ? .assist(id) : .transcript(id)
        guard !payload.payload.isEmpty else {
            showFeedback("No finalized text in this range.", in: context, warning: true)
            return
        }
        let pasteboard = NSPasteboard.general
        pasteboard.clearContents()
        guard pasteboard.setString(payload.payload, forType: .string) else {
            error = "Could not write the transcript to the clipboard."
            return
        }
        if let i = sessions.firstIndex(where: { $0.id == id }), payload.cursor > sessions[i].cursor {
            var changed = sessions[i]
            changed.cursor = payload.cursor
            if persist(changed) { sessions[i] = changed }
        }
        showFeedback("Copied to clipboard.", in: context)
        destination.open()
    }

    func resetCursor(_ id: UUID) {
        guard let i = sessions.firstIndex(where: { $0.id == id }) else { return }
        var changed = sessions[i]
        changed.cursor = 0
        if persist(changed) { sessions[i] = changed }
    }

    func installModel() async {
        guard let store, activeID == nil, !isBusy else { return }
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.message = "Select the verified four-file Typhoon ASR Edge export folder."
        guard panel.runModal() == .OK, let source = panel.url else { return }
        isBusy = true
        defer { isBusy = false }
        do {
            _ = try await Task.detached { try EdgeModel.install(from: source, in: store.root) }.value
            hasImportedModel = true
            showFeedback("Typhoon ASR Edge verified and imported.", in: .models)
        } catch { report(error) }
    }

    func removeModel() {
        guard let store, activeID == nil, !isBusy else { return }
        do {
            try FileManager.default.removeItem(at: store.importedModel)
            hasImportedModel = false
        } catch { report(error) }
    }

    func installStreamingModel() async {
        guard let store, activeID == nil, !isBusy else { return }
        #if THAIBRIDGE_STREAMING
        guard !captions.isRunning else {
            error = "Stop live captions before changing the streaming model."
            return
        }
        #endif
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.message = "Select the verified four-file Typhoon ASR Edge Streaming folder (edge-streaming-f32)."
        guard panel.runModal() == .OK, let source = panel.url else { return }
        isBusy = true
        defer { isBusy = false }
        do {
            _ = try await Task.detached { try EdgeStreamingModel.install(from: source, in: store.root) }.value
            hasImportedStreamingModel = true
            #if THAIBRIDGE_STREAMING
            captions.managedPackURL = store.importedStreamingModel
            captions.refreshPackSelection()
            #endif
            showFeedback("Typhoon ASR Edge Streaming verified and imported.", in: .models)
        } catch { report(error) }
    }

    func removeStreamingModel() {
        guard let store, activeID == nil, !isBusy else { return }
        #if THAIBRIDGE_STREAMING
        guard !captions.isRunning else {
            error = "Stop live captions before removing the streaming model."
            return
        }
        #endif
        do {
            try FileManager.default.removeItem(at: store.importedStreamingModel)
            hasImportedStreamingModel = false
            #if THAIBRIDGE_STREAMING
            captions.refreshPackSelection()
            #endif
        } catch { report(error) }
    }

    func shortcut(_ action: Shortcut) {
        if action == .bookmark { bookmark(); return }
        if action == .show {
            let app = NSApplication.shared
            if app.isActive, let window = app.keyWindow, window.isVisible { window.orderOut(nil) }
            else { app.activate(ignoringOtherApps: true); app.windows.first?.makeKeyAndOrderFront(nil) }
            return
        }
        guard let session = active ?? viewed else { showFeedback("Open a session first.", in: .home, warning: true); return }
        let segments = activeID == session.id ? activeSegments : viewedSegments
        let destination = action == .since ? Destination(rawValue: defaults.string(forKey: "destination") ?? "") ?? .chatGPT : .copy
        let prompt = action == .since ? Prompt(rawValue: defaults.string(forKey: "prompt") ?? "") ?? .translate : .plain
        let result = Handoff.prepare(scope: action.scope, session: session, segments: segments, selected: "", range: nil,
                                     prompt: prompt, language: defaults.string(forKey: "language") ?? "English",
                                     custom: defaults.string(forKey: "customPrompt") ?? "")
        copy(result, of: session.id, destination: destination)
    }

    func showFeedback(_ text: String, in context: FeedbackContext, warning: Bool = false) {
        let message = ContextMessage(text: text, context: context, warning: warning)
        feedback = message
        Task { [weak self] in
            try? await Task.sleep(for: .seconds(5))
            if self?.feedback?.id == message.id { self?.feedback = nil }
        }
    }

    @discardableResult private func persist(_ session: Session) -> Bool {
        do { try store?.save(session); return true }
        catch { report(error); return false }
    }

    private func report(_ error: Error) { self.error = error.localizedDescription }
}

