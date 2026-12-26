import SwiftUI

struct Dashboard: View {
    @ObservedObject var model: AppModel
    @ObservedObject var shortcuts: ShortcutRegistry
    @Environment(\.colorScheme) private var colorScheme
    @State private var page = Page.home
    @State private var reviewing = false
    @State private var sessionQuery = ""
    @State private var isSidebarVisible = true
    @State private var isSourcePickerOpen = false
    @State private var modelOverride = ""
    @State private var isRefreshing = false
    @State private var showTechnical = false
    @AppStorage("defaultModel") private var defaultModel = EdgeModel.id

    var body: some View {
        HSplitView {
            if isSidebarVisible {
                sidebar.frame(minWidth: 155, idealWidth: 184, maxWidth: 230)
            }
            detail
                .frame(minWidth: 410, maxWidth: .infinity, maxHeight: .infinity)
                .background(Palette.canvas)
                .layoutPriority(1)
        }
        .navigationTitle(page == .sessions && reviewing ? "Session Review" : page.rawValue)
        .toolbar {
            ToolbarItem(placement: .navigation) {
                Button {
                    isSidebarVisible.toggle()
                } label: {
                    Label(isSidebarVisible ? "Hide Sidebar" : "Show Sidebar", systemImage: "sidebar.left")
                }
                .help(isSidebarVisible ? "Hide sidebar" : "Show sidebar")
            }
        }
        .tint(colorScheme == .dark ? Color(white: 0.83) : Color(white: 0.18))
        .onChange(of: model.showWorkspace) { _, show in
            guard show else { return }
            model.showWorkspace = false
            page = .recording
        }
        .onChange(of: model.activeID) { previous, current in
            guard let previous, current == nil, page == .recording else { return }
            if let finished = model.sessions.first(where: { $0.id == previous }) {
                openSession(finished)
            } else {
                reviewing = false
                page = .sessions
            }
        }
        .alert("ThaiBridge", isPresented: Binding(get: { model.error != nil }, set: { if !$0 { model.error = nil } })) {
            Button("OK", role: .cancel) { model.error = nil }
        } message: {
            Text(model.error ?? "")
        }
    }

    private var sidebar: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                Image(systemName: "waveform").font(.system(size: 14, weight: .semibold)).accessibilityHidden(true)
                Text("ThaiBridge").font(.system(size: 15, weight: .semibold))
            }
            .padding(.horizontal, 9).padding(.top, 10)
            VStack(spacing: 3) {
                ForEach(Page.allCases) { item in
                    SidebarItem(title: item.rawValue, symbol: item.icon, selected: page == item,
                                recording: item == .recording && model.active?.status == .recording) {
                        if page != item {
                            model.feedback = nil
                            page = item
                        }
                        if item == .sessions { reviewing = false }
                    }
                }
            }
            Spacer()
            if let active = model.active {
                Button { page = .recording } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        StatusPill.session(active.status)
                        Text(active.source).font(.callout.weight(.medium)).lineLimit(1)
                        Text(clockTime(active.frames)).font(.system(.caption, design: .monospaced)).foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(10)
                    .background(Palette.hover, in: RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)
                .accessibilityHint("Opens the active recording")
            }
        }
        .padding(.horizontal, 10).padding(.bottom, 10)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Palette.sidebar)
    }

    @ViewBuilder private var detail: some View {
        switch page {
        case .home: home
        case .recording:
            if let session = model.active {
                TranscriptWorkspace(model: model, session: session, segments: model.activeSegments)
                    .id(session.id)
            } else { recordingIdle }
        case .sessions:
            if reviewing, let session = model.viewed {
                TranscriptWorkspace(model: model, session: session, segments: model.viewedSegments,
                                    goBack: { reviewing = false })
                    .id(session.id)
            } else {
                SessionLibrary(model: model, query: $sessionQuery, open: openSession)
            }
        case .models: models
        case .settings: PreferencesView(shortcuts: shortcuts, defaultModel: $defaultModel)
        }
    }

    private func openSession(_ session: Session) {
        if session.id == model.activeID {
            page = .recording
        } else {
            if model.viewingID != session.id { model.open(session.id) }
            guard model.viewingID == session.id else { return }
            reviewing = true
            page = .sessions
        }
    }

    private var recordingIdle: some View {
        PageColumn {
            VStack(alignment: .leading, spacing: 15) {
                PageHeading(title: "No active recording",
                            subtitle: "Set up an audio source to start recording.")
                Button {
                    page = .home
                } label: {
                    Label("Set Up Recording", systemImage: "waveform")
                }
                .buttonStyle(NeutralControl(prominent: true))
            }
            if let latest = model.sessions.first {
                VStack(alignment: .leading, spacing: 7) {
                    Text("Latest Session").font(.headline).accessibilityAddTraits(.isHeader)
                    Divider()
                    SessionRow(session: latest, open: { openSession(latest) })
                }
            }
        }
    }

    private var home: some View {
        PageColumn {
            PageHeading(title: "New Session", subtitle: "Transcribe Thai audio from a running app on this Mac.")
            VStack(alignment: .leading, spacing: 17) {
                VStack(alignment: .leading, spacing: 7) {
                    Text("Audio source").font(.headline).accessibilityAddTraits(.isHeader)
                    HStack(spacing: 9) {
                        sourcePicker
                        if !model.sources.isEmpty {
                            Button { refresh() } label: {
                                Label("Refresh", systemImage: "arrow.clockwise")
                                    .frame(minHeight: 44)
                            }
                            .buttonStyle(NeutralControl())
                            .disabled(isRefreshing)
                            .help("Refresh running apps")
                        }
                    }
                }

                Divider()

                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Session model").font(.headline)
                        Text(model.modelURL == nil ? "Model setup required — import Typhoon ASR Edge" : "Local inference")
                            .font(.caption).foregroundStyle(model.modelURL == nil ? Color.orange : .secondary)
                    }
                    Spacer(minLength: 12)
                    if model.modelURL == nil {
                        Button("Set up models…") { page = .models }
                            .buttonStyle(NeutralControl(prominent: true))
                    } else {
                        Picker("Session model", selection: $modelOverride) {
                            Text("Use default").tag("")
                            Text(EdgeModel.name).tag(EdgeModel.id)
                        }
                        .labelsHidden().fixedSize()
                    }
                }

                if model.modelURL == nil {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: "arrow.down.doc")
                            .foregroundStyle(.secondary)
                            .padding(.top, 2)
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Bring Your Own Model (Offline)").font(.callout.weight(.semibold))
                            Text("This build does not bundle model weights. Prepare Typhoon ASR Edge locally with tools/prepare-models.py, then import the verified four-file folder.")
                                .font(.caption).foregroundStyle(.secondary)
                            HStack(spacing: 8) {
                                Button("Import Edge folder…") { Task { await model.installModel() } }
                                    .buttonStyle(NeutralControl(prominent: true))
                                    .disabled(model.isBusy)
                                Button("Open Models") { page = .models }
                                    .buttonStyle(NeutralControl())
                            }
                        }
                    }
                    .padding(12)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Palette.canvas, in: RoundedRectangle(cornerRadius: 8))
                    .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(Palette.border).allowsHitTesting(false) }
                }

                HStack(spacing: 10) {
                    if model.activeID != nil {
                        Button("Return to recording") { page = .recording }.buttonStyle(NeutralControl(prominent: true))
                    } else {
                        Button {
                            Task {
                                await model.start(modelOverride: modelOverride.isEmpty ? nil : modelOverride)
                            }
                        } label: { Label("Start Recording", systemImage: "waveform") }
                        .buttonStyle(NeutralControl(prominent: true))
                        .disabled(model.selectedSource == nil || model.modelURL == nil || model.isBusy || isCaptionsRunning)
                    }
                    if model.isBusy && model.activeID == nil {
                        ProgressView().controlSize(.small)
                        Text("Preparing Typhoon…").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    if model.modelURL != nil { StatusPill(text: "Offline ready", symbol: "checkmark.circle") }
                }

                #if THAIBRIDGE_STREAMING
                Divider()
                LiveCaptionsControls(model: model)
                #endif
            }
            .padding(19)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 12))
            .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Palette.border).allowsHitTesting(false) }

            if model.sources.isEmpty {
                Label("macOS may ask for Screen & System Audio Recording access when you find apps.",
                      systemImage: "lock")
                    .font(.callout).foregroundStyle(.secondary)
            }
            FeedbackLine(model: model, context: .home)

            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text("Recent Sessions").font(.headline).accessibilityAddTraits(.isHeader)
                    Spacer()
                    Button("View all") { reviewing = false; page = .sessions }
                        .buttonStyle(NeutralControl())
                }
                if model.sessions.isEmpty {
                    EmptyPanel(title: "No sessions yet", symbol: "text.page",
                               detail: "Your saved transcripts will appear here after your first recording.")
                } else {
                    ForEach(model.sessions.prefix(5)) { session in
                        SessionRow(session: session, open: { openSession(session) })
                        if session.id != model.sessions.prefix(5).last?.id { Divider() }
                    }
                }
            }
        }
    }

    private var sourcePicker: some View {
        let selected = model.sources.first { $0.id == model.selectedSource }
        let canChoose = !model.sources.isEmpty
        return Button {
            if canChoose { isSourcePickerOpen.toggle() }
            else { refresh() }
        } label: {
            HStack(spacing: 10) {
                AppGlyph(source: selected)
                Text(selected?.name ?? (canChoose ? "Select a running app" : "Find running apps"))
                    .font(.callout.weight(.semibold))
                    .lineLimit(1)
                Spacer(minLength: 8)
                if isRefreshing {
                    ProgressView().controlSize(.small)
                } else {
                    Image(systemName: canChoose ? "chevron.down" : "magnifyingglass")
                        .font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        }
        .buttonStyle(NeutralControl(selected: isSourcePickerOpen))
        .disabled(isRefreshing)
        .accessibilityLabel(canChoose ? "Application audio source" : "Find running apps")
        .accessibilityValue(selected?.name ?? "")
        .popover(isPresented: $isSourcePickerOpen, arrowEdge: .bottom) {
            ScrollView {
                VStack(spacing: 3) {
                    ForEach(model.sources) { source in
                        let isSelected = source.id == model.selectedSource
                        Button {
                            model.selectedSource = source.id
                            isSourcePickerOpen = false
                        } label: {
                            HStack(spacing: 9) {
                                AppGlyph(source: source)
                                Text(source.name).font(.callout.weight(.medium)).lineLimit(1)
                                Spacer(minLength: 8)
                                if isSelected {
                                    Image(systemName: "checkmark").font(.caption.weight(.semibold))
                                        .accessibilityHidden(true)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding(.horizontal, 7).padding(.vertical, 3)
                            .background(isSelected ? Palette.selection : .clear,
                                        in: RoundedRectangle(cornerRadius: 7))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(isSelected ? .isSelected : [])
                    }
                }
                .padding(7)
            }
            .frame(width: 280, height: CGFloat(min(model.sources.count, 7) * 39 + 14))
        }
    }

    private var isCaptionsRunning: Bool {
        #if THAIBRIDGE_STREAMING
        model.captions.isRunning
        #else
        false
        #endif
    }

    private func refresh() {
        guard !isRefreshing else { return }
        isRefreshing = true
        Task {
            await model.refreshSources()
            isRefreshing = false
        }
    }

    private var models: some View {
        PageColumn {
            PageHeading(title: "Models", subtitle: "Import and verify local offline models prepared from official upstream sources.")
            VStack(alignment: .leading, spacing: 16) {
                HStack(alignment: .center, spacing: 11) {
                    Image(systemName: "cpu").font(.system(size: 19)).frame(width: 36, height: 36)
                        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 8))
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("\(EdgeModel.name) (Batch)").font(.headline)
                        Text(model.hasImportedModel ? "Imported into private app storage" : model.modelURL == nil ? "Not installed — required for meeting recording" : "Bundled model files")
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 6)
                    StatusPill(text: model.modelURL == nil ? "Setup required" : "Ready",
                               symbol: model.modelURL == nil ? "exclamationmark.triangle" : "checkmark.circle",
                               color: model.modelURL == nil ? .orange : .secondary)
                }

                HStack {
                    if defaultModel == EdgeModel.id { StatusPill(text: "Default") }
                    if model.modelURL != nil { StatusPill(text: "Available offline") }
                    if model.modelURL != nil {
                        StatusPill(text: model.hasKeywordVerifiers ? "Keyword verifiers ready" : "Keyword verifiers optional")
                    }
                    Spacer()
                }

                DisclosureGroup("Technical details", isExpanded: $showTechnical) {
                    VStack(alignment: .leading, spacing: 7) {
                        LabeledContent("Model revision", value: EdgeModel.version)
                        LabeledContent("Runtime", value: EdgeModel.runtime)
                        LabeledContent("Local prep tool", value: "python3 tools/prepare-models.py batch")
                    }
                    .font(.callout).textSelection(.enabled)
                    .padding(.top, 6)
                }

                Divider()
                HStack {
                    Button(model.hasImportedModel ? "Replace model folder…" : "Import model folder…") { Task { await model.installModel() } }
                        .buttonStyle(NeutralControl(prominent: true))
                    if model.hasImportedModel {
                        Button("Remove imported copy") { model.removeModel() }.buttonStyle(NeutralControl())
                    }
                    if model.isBusy && model.activeID == nil { ProgressView().controlSize(.small) }
                }
                .disabled(model.activeID != nil || model.isBusy)
                if model.activeID != nil {
                    Text("Finish the current session to manage model files.").font(.caption).foregroundStyle(.secondary)
                }
            }
            .padding(19)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 12))
            .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Palette.border).allowsHitTesting(false) }

            #if THAIBRIDGE_STREAMING
            VStack(alignment: .leading, spacing: 16) {
                HStack(alignment: .center, spacing: 11) {
                    Image(systemName: "captions.bubble").font(.system(size: 19)).frame(width: 36, height: 36)
                        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 8))
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("\(EdgeStreamingModel.name) (Optional)").font(.headline)
                        Text(model.hasImportedStreamingModel ? "Imported into private app storage" : model.captions.streamingPackURL != nil ? "Using external folder" : "Not installed — optional for Floating Live Captions")
                            .font(.callout).foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 6)
                    StatusPill(text: model.captions.streamingPackURL == nil ? "Not installed" : "Ready",
                               symbol: model.captions.streamingPackURL == nil ? "circle.dashed" : "checkmark.circle",
                               color: .secondary)
                }

                HStack {
                    StatusPill(text: "960 ms look-ahead")
                    if model.captions.streamingPackURL != nil { StatusPill(text: "Available offline") }
                    Spacer()
                }

                Text("Prepare locally with `python3 tools/prepare-models.py streaming`, then import the verified `edge-streaming-f32` folder.")
                    .font(.caption).foregroundStyle(.secondary)

                Divider()
                HStack {
                    Button(model.hasImportedStreamingModel ? "Replace streaming folder…" : "Import streaming folder…") {
                        Task { await model.installStreamingModel() }
                    }
                    .buttonStyle(NeutralControl(prominent: !model.hasImportedStreamingModel))
                    if model.hasImportedStreamingModel {
                        Button("Remove imported copy") { model.removeStreamingModel() }.buttonStyle(NeutralControl())
                    }
                }
                .disabled(model.activeID != nil || model.isBusy || model.captions.isRunning)
                if model.captions.isRunning {
                    Text("Stop live captions to manage streaming model files.").font(.caption).foregroundStyle(.secondary)
                }
            }
            .padding(19)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 12))
            .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(Palette.border).allowsHitTesting(false) }
            #endif

            FeedbackLine(model: model, context: .models)
        }
    }
}

private struct SidebarItem: View {
    let title: String
    let symbol: String
    let selected: Bool
    let recording: Bool
    let action: () -> Void
    @State private var hovering = false

    var body: some View {
        Button(action: action) {
            HStack(spacing: 9) {
                Image(systemName: symbol).frame(width: 19).accessibilityHidden(true)
                Text(title)
                Spacer(minLength: 4)
                if recording {
                    Circle().fill(.red).frame(width: 6, height: 6)
                        .accessibilityLabel("Active recording")
                }
            }
            .font(.system(size: 13, weight: selected ? .semibold : .medium))
            .padding(.horizontal, 8).frame(height: 34)
            .background(selected ? Palette.selection : hovering ? Palette.hover : .clear, in: RoundedRectangle(cornerRadius: 7))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain).onHover { hovering = $0 }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

