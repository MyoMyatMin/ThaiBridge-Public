import AppKit
import SwiftUI
import UniformTypeIdentifiers

struct TranscriptWorkspace: View {
    @ObservedObject var model: AppModel
    let session: Session
    let segments: [Segment]
    var goBack: (() -> Void)? = nil
    @State private var query = ""
    @State private var nearBottom = true
    @State private var follow = true
    @State private var selectSegment: Segment?
    @State private var openAssistAfterSelecting = false
    @State private var selectedText = ""
    @State private var editSegment: Segment?
    @State private var editText = ""
    @State private var rename = false
    @State private var delete = false
    @State private var title = ""
    @State private var showOriginal = false
    @State private var showAssist = false
    @State private var assist = AssistOptions()
    @State private var targetSegment: Int?
    @State private var jumpToLatest = false

    private var isActive: Bool { session.id == model.activeID }
    private var visible: [Segment] {
        segments.filter {
            let text = displayText($0)
            return !text.isEmpty && (query.isEmpty || text.localizedStandardContains(query) || $0.timestamp.contains(query))
        }
    }

    var body: some View {
        GeometryReader { geometry in
            let inline = geometry.size.width >= 850
            HStack(spacing: 0) {
                VStack(spacing: 0) {
                    header
                    Divider()
                    transcript
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Palette.canvas)

                if inline && showAssist {
                    Divider()
                    assistPanel.frame(width: 306)
                }
            }
            .sheet(isPresented: Binding(get: { showAssist && !inline }, set: {
                // Resizing into the inline layout must preserve the open inspector.
                if !inline && !$0 { showAssist = false }
            })) {
                assistPanel.frame(width: 400, height: 625)
            }
        }
        .sheet(item: $selectSegment, onDismiss: {
            if openAssistAfterSelecting {
                openAssistAfterSelecting = false
                showAssist = true
            }
        }) { segment in
            SelectionSheet(text: displayText(segment)) { selection in
                selectedText = selection
                assist.scope = .selected
                openAssistAfterSelecting = true
            }
        }
        .sheet(item: $editSegment) { segment in
            VStack(alignment: .leading, spacing: 12) {
                Text("Edit transcript").font(.headline)
                Text(segment.timestamp).font(.system(.caption, design: .monospaced)).foregroundStyle(.secondary)
                TextEditor(text: $editText).font(.body).frame(minHeight: 125)
                    .border(Palette.border)
                HStack {
                    Button("Restore Recognition") {
                        model.edit(segment, of: session.id, text: nil)
                        editSegment = nil
                    }.buttonStyle(NeutralControl())
                    Spacer()
                    Button("Cancel") { editSegment = nil }.keyboardShortcut(.cancelAction)
                    Button("Save") {
                        model.edit(segment, of: session.id, text: editText)
                        editSegment = nil
                    }
                    .buttonStyle(NeutralControl(prominent: true))
                    .keyboardShortcut(.defaultAction)
                }
            }.padding(20).frame(minWidth: 430)
        }
        .alert("Rename session", isPresented: $rename) {
            TextField("Name", text: $title)
            Button("Save") { model.rename(session.id, title: title) }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog("Delete this session and its transcript?", isPresented: $delete) {
            Button("Delete Session", role: .destructive) {
                model.delete(session.id)
                if model.viewingID != session.id { goBack?() }
            }
        }
    }

    private var assistPanel: some View {
        AssistPanel(model: model, session: session, segments: segments, selectedText: selectedText,
                    options: $assist, close: { showAssist = false })
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let goBack {
                Button(action: goBack) { Label("All Sessions", systemImage: "chevron.left") }
                    .buttonStyle(.plain).font(.callout.weight(.medium))
            }
            HStack(alignment: .center, spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(sessionDisplayTitle(session))
                        .font(.system(size: 23, weight: .semibold)).tracking(-0.35)
                        .lineLimit(2).accessibilityAddTraits(.isHeader)
                    Text("\(session.source)  ·  \(session.modelName)")
                        .font(.callout).foregroundStyle(.secondary)
                        .help(session.modelDetails)
                }
                Spacer(minLength: 6)
                VStack(alignment: .trailing, spacing: 4) {
                    StatusPill.session(session.status)
                    Text(clockTime(session.frames)).font(.system(size: 17, weight: .medium, design: .monospaced))
                        .accessibilityLabel("Duration \(clockTime(session.frames))")
                }
            }

            if isActive { captureControls }
            if let issue = session.issue {
                Label(issue, systemImage: "exclamationmark.triangle")
                    .font(.callout).foregroundStyle(.orange).fixedSize(horizontal: false, vertical: true)
            }

            actionBar
            HStack(spacing: 9) {
                SearchField(placeholder: "Search transcript", query: $query).frame(maxWidth: 320)
                Spacer(minLength: 2)
                if isActive {
                    Button {
                        follow.toggle()
                        if follow { jumpToLatest = true }
                    } label: { Label("Follow Live", systemImage: follow ? "checkmark.circle.fill" : "arrow.down.to.line") }
                    .buttonStyle(NeutralControl(selected: follow))
                    .accessibilityAddTraits(follow ? .isSelected : [])
                }
            }

            if !session.bookmarks.isEmpty { bookmarkBar }
            FeedbackLine(model: model, context: .transcript(session.id))
        }
        .frame(maxWidth: Palette.readingWidth)
        .padding(.horizontal, 22).padding(.vertical, 15)
        .frame(maxWidth: .infinity)
    }

    private var captureControls: some View {
        HStack(spacing: 9) {
            VStack(alignment: .leading, spacing: 3) {
                AudioMeter(level: session.status == .recording ? model.level : 0)
                Text(session.status == .recording && session.frames == 0
                     ? "Waiting for app audio"
                     : "\(clockTime(model.pendingFrames)) pending")
                    .font(.system(.caption, design: .monospaced)).foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(minWidth: 90, maxWidth: 160, alignment: .leading)
            Spacer(minLength: 0)
            if session.status == .recording {
                Button { Task { await model.pause() } } label: { Label("Pause", systemImage: "pause.fill") }
                    .buttonStyle(NeutralControl())
            } else if session.status == .paused {
                Button { Task { await model.resume() } } label: { Label("Resume", systemImage: "play.fill") }
                    .buttonStyle(NeutralControl(prominent: true))
            }
            Button { Task { await model.stop() } } label: { Label("Stop", systemImage: "stop.fill") }
                .buttonStyle(NeutralControl(prominent: session.status == .recording))
                .disabled(session.status == .processing)
            Button { model.bookmark() } label: { Image(systemName: "bookmark") }
                .buttonStyle(NeutralControl(iconOnly: true))
                .accessibilityLabel("Add bookmark").help("Add bookmark")
        }
        .padding(9)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 8))
        .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(Palette.border).allowsHitTesting(false) }
        .disabled(model.isBusy)
    }

    private var actionBar: some View {
        HStack(spacing: 7) {
            Button { plainCopy(segments) } label: { Label("Copy Transcript", systemImage: "doc.on.doc") }
                .buttonStyle(NeutralControl())
                .disabled(!segments.contains { !$0.text.isEmpty })
            Menu {
                Button("Export Text…") { export(markdown: false) }
                Button("Export Markdown…") { export(markdown: true) }
            } label: { Label("Export", systemImage: "square.and.arrow.up") }
                .fixedSize()
            Menu {
                Button("Rename…") { title = sessionDisplayTitle(session); rename = true }
                Toggle("Show Original Recognition", isOn: $showOriginal)
                Button("Copy Original Recognition") {
                    plainCopy(segments.map { Segment(id: $0.id, start: $0.start, end: $0.end, original: $0.original, failure: $0.failure) })
                }
                if goBack != nil && !isActive {
                    Divider()
                    Button("Delete Session…", role: .destructive) { delete = true }
                }
            } label: { Image(systemName: "ellipsis.circle") }
                .menuStyle(.borderlessButton).fixedSize().accessibilityLabel("Session actions")
            Spacer(minLength: 0)
            Button { showAssist.toggle() } label: { Label("AI Assist", systemImage: "sidebar.right") }
                .buttonStyle(NeutralControl(prominent: true, selected: showAssist))
                .accessibilityHint(showAssist ? "Closes the inspector" : "Opens the inspector")
        }
    }

    private var bookmarkBar: some View {
        HStack(spacing: 7) {
            Label("Bookmarks", systemImage: "bookmark")
                .font(.caption.weight(.medium)).foregroundStyle(.secondary)
            ScrollView(.horizontal) {
                HStack(spacing: 5) {
                    ForEach(session.bookmarks) { bookmark in
                        Button(clockTime(bookmark.frame)) {
                            let available = segments.filter { !displayText($0).isEmpty }
                            targetSegment = (available.first { $0.end > bookmark.frame } ?? available.last)?.id
                        }
                        .buttonStyle(NeutralControl())
                        .accessibilityLabel("Jump to bookmark \(clockTime(bookmark.frame))")
                    }
                }
            }.scrollIndicators(.hidden)
        }
    }

    private var transcript: some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if visible.isEmpty {
                        EmptyPanel(title: emptyTitle, symbol: query.isEmpty ? "text.alignleft" : "magnifyingglass",
                                   detail: query.isEmpty && isActive ? "Finalized segments appear as the recording is transcribed."
                                       : query.isEmpty ? "No transcript text was saved in this session." : "Try a different word or timestamp.")
                    }
                    ForEach(visible) { segment in
                        segmentRow(segment).id(segment.id)
                        Divider().opacity(0.65)
                    }
                    Color.clear.frame(height: 1).id("transcript-end")
                }
                .frame(maxWidth: Palette.readingWidth)
                .padding(.horizontal, 22).padding(.vertical, 9)
                .frame(maxWidth: .infinity)
            }
            .defaultScrollAnchor(isActive ? .bottom : .top, for: .initialOffset)
            .onScrollGeometryChange(for: Bool.self) { geometry in
                geometry.contentSize.height - geometry.visibleRect.maxY < 100
            } action: { _, value in nearBottom = value }
            .onChange(of: segments.last?.id) { _, _ in
                if isActive && follow && nearBottom && query.isEmpty { reader.scrollTo("transcript-end", anchor: .bottom) }
            }
            .onChange(of: jumpToLatest) { _, requested in
                guard requested else { return }
                query = ""
                DispatchQueue.main.async {
                    reader.scrollTo("transcript-end", anchor: .bottom)
                    jumpToLatest = false
                }
            }
            .onChange(of: targetSegment) { _, target in
                guard let target else { return }
                follow = false
                query = ""
                DispatchQueue.main.async {
                    reader.scrollTo(target, anchor: .top)
                    targetSegment = nil
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if isActive && !nearBottom && query.isEmpty {
                    Button { follow = true; jumpToLatest = true } label: { Label("Jump to Latest", systemImage: "arrow.down") }
                        .buttonStyle(NeutralControl()).padding(.vertical, 7)
                        .frame(maxWidth: .infinity).background(Palette.canvas)
                }
            }
        }
    }

    private var emptyTitle: String {
        if !query.isEmpty { return "No matching segments" }
        return isActive ? "Waiting for transcript" : "Empty transcript"
    }

    private func displayText(_ segment: Segment) -> String {
        showOriginal && segment.failure == nil ? segment.original : segment.text
    }

    private func segmentRow(_ segment: Segment) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 7) {
                Text(segment.timestamp).font(.system(size: 11, weight: .medium, design: .monospaced))
                    .foregroundStyle(.secondary)
                if let origin = segment.origin {
                    Text(origin.model.name).font(.caption).foregroundStyle(.secondary)
                        .help("Source \(origin.sessionID.uuidString), segment \(origin.segmentID), \(origin.timestamp)\n\(origin.model.details)")
                }
                if !showOriginal {
                    if segment.edited != nil { StatusPill(text: "Edited") }
                    else if segment.boosted != nil { StatusPill(text: "Keyword boost") }
                }
                Spacer(minLength: 5)
                Button {
                    let copySegment = showOriginal
                        ? Segment(id: segment.id, start: segment.start, end: segment.end, original: segment.original, failure: segment.failure)
                        : segment
                    plainCopy([copySegment])
                } label: { Image(systemName: "doc.on.doc") }
                    .buttonStyle(.plain).help("Copy segment").accessibilityLabel("Copy segment \(segment.timestamp)")
                Button {
                    selectSegment = segment
                } label: { Image(systemName: "text.cursor") }
                    .buttonStyle(.plain).help("Select text for AI").accessibilityLabel("Select text for AI from \(segment.timestamp)")
                if segment.failure == nil {
                    Button { editText = segment.text; editSegment = segment } label: { Image(systemName: "pencil") }
                        .buttonStyle(.plain).help("Edit segment").accessibilityLabel("Edit segment \(segment.timestamp)")
                }
            }
            .font(.system(size: 12)).foregroundStyle(.secondary)
            Text(displayText(segment))
                .font(.system(size: 15)).lineSpacing(5).textSelection(.enabled)
                .foregroundStyle(segment.failure == nil ? Color.primary : .orange)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 10)
    }

    private func plainCopy(_ selected: [Segment]) {
        let result = Handoff.prepare(scope: .all, session: session, segments: selected, selected: "", range: nil,
                                     prompt: .plain, language: "English", custom: "")
        model.copy(result, of: session.id, destination: .copy)
    }

    private func export(markdown: Bool) {
        let panel = NSSavePanel()
        panel.allowedContentTypes = markdown ? [UTType(filenameExtension: "md") ?? .text] : [.plainText]
        let name = sessionDisplayTitle(session)
        panel.nameFieldStringValue = "\(name.replacingOccurrences(of: "/", with: "-")).\(markdown ? "md" : "txt")"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        let heading = markdown ? "# \(name)\n\n" : "\(name)\n"
        let metadata = "\(sessionDate(session.started)) · \(session.source)\n\(session.modelDetails)\n"
        let bookmarks = session.bookmarks.map { "Bookmark \(clockTime($0.frame))" }.joined(separator: "\n")
        let body = [metadata, session.issue ?? "", bookmarks, Handoff.format(segments)]
            .filter { !$0.isEmpty }.joined(separator: "\n\n")
        do {
            try (heading + body + "\n").write(to: url, atomically: true, encoding: .utf8)
            model.showFeedback("Exported \(url.lastPathComponent).", in: .transcript(session.id))
        } catch { model.error = error.localizedDescription }
    }
}

private struct AudioMeter: View {
    let level: Double
    @State private var levels = Array(repeating: 0.0, count: 24)

    var body: some View {
        HStack(spacing: 2.5) {
            ForEach(levels.indices, id: \.self) { i in
                Capsule().fill(Color.primary.opacity(0.20 + 0.62 * levels[i]))
                    .frame(maxWidth: 4)
                    .frame(height: max(2, 18 * levels[i]))
            }
        }
        .frame(maxWidth: .infinity, minHeight: 19, alignment: .leading)
        .onChange(of: level) { _, next in
            levels.removeFirst()
            levels.append(next)
        }
        .accessibilityLabel("Application audio level")
        .accessibilityValue("\(Int(level * 100)) percent")
    }
}


private struct SelectionSheet: View {
    @Environment(\.dismiss) private var dismiss
    let text: String
    let completed: (String) -> Void
    @State private var selection = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Select transcript text").font(.headline)
            SelectableText(text: text, selection: $selection)
                .frame(minWidth: 420, minHeight: 155)
                .border(.quaternary)
            HStack {
                Spacer()
                Button("Cancel") { dismiss() }
                Button("Use selection") { completed(selection); dismiss() }
                    .keyboardShortcut(.defaultAction).disabled(selection.isEmpty)
            }
        }.padding(20)
    }
}

private struct SelectableText: NSViewRepresentable {
    let text: String
    @Binding var selection: String

    func makeCoordinator() -> Coordinator { Coordinator(selection: $selection) }
    func makeNSView(context: Context) -> NSScrollView {
        let scroll = NSTextView.scrollableTextView()
        if let content = scroll.documentView as? NSTextView {
            content.string = text
            content.isEditable = false
            content.isSelectable = true
            content.font = .systemFont(ofSize: NSFont.systemFontSize)
            content.textContainerInset = NSSize(width: 8, height: 8)
            content.delegate = context.coordinator
        }
        return scroll
    }
    func updateNSView(_ view: NSScrollView, context: Context) {}

    final class Coordinator: NSObject, NSTextViewDelegate {
        var selection: Binding<String>
        init(selection: Binding<String>) { self.selection = selection }
        func textViewDidChangeSelection(_ notification: Notification) {
            guard let view = notification.object as? NSTextView else { return }
            selection.wrappedValue = (view.string as NSString).substring(with: view.selectedRange())
        }
    }
}

