import SwiftUI

struct AssistOptions {
    var scope = Scope.since
    var start = "00:00"
    var end = ""
    var preview = false
}

struct AssistPanel: View {
    @ObservedObject var model: AppModel
    let session: Session
    let segments: [Segment]
    let selectedText: String
    @Binding var options: AssistOptions
    let close: () -> Void
    @AppStorage("destination") private var destination = Destination.chatGPT
    @AppStorage("prompt") private var prompt = Prompt.translate
    @AppStorage("language") private var language = "English"
    @AppStorage("customPrompt") private var custom = ""

    private var range: Range<Int>? {
        guard let start = frameOffset(options.start), let end = frameOffset(options.end), start < end else { return nil }
        return start..<end
    }
    private var result: Handoff {
        Handoff.prepare(scope: options.scope, session: session, segments: segments,
                        selected: selectedText, range: range, prompt: prompt, language: language, custom: custom)
    }

    var body: some View {
        let handoff = result
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Label("AI Assist", systemImage: "sidebar.right")
                    .font(.headline).accessibilityAddTraits(.isHeader)
                Spacer()
                Button(action: close) { Image(systemName: "xmark") }
                    .buttonStyle(NeutralControl(iconOnly: true)).accessibilityLabel("Close AI Assist")
            }.padding(14)

            Divider()
            ScrollView {
                VStack(alignment: .leading, spacing: 15) {
                    scopes
                    rangeDetails
                    if handoff.payload.isEmpty { emptyRange }
                    Divider()
                    controls
                    DisclosureGroup("Payload Preview", isExpanded: $options.preview) {
                        if options.preview {
                            Text(handoff.payload.isEmpty ? "No finalized text in this range." : handoff.payload)
                                .font(.callout)
                                .lineSpacing(3)
                                .textSelection(.enabled)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(8)
                                .background(Palette.canvas, in: RoundedRectangle(cornerRadius: 7))
                                .padding(.top, 5)
                        }
                    }
                    .font(.callout)

                    if options.preview && !handoff.payload.isEmpty {
                        ShareLink(item: handoff.payload) { Text("Share…") }
                            .controlSize(.small)
                    }
                }
                .padding(14)
            }
            Divider()
            VStack(alignment: .leading, spacing: 8) {
                FeedbackLine(model: model, context: .assist(session.id))
                HStack(spacing: 6) {
                    Button(destination.action) {
                        model.copy(handoff, of: session.id, destination: destination, fromAssist: true)
                    }.buttonStyle(NeutralControl(prominent: true))
                    if destination != .copy {
                        Button("Copy") {
                            model.copy(handoff, of: session.id, destination: .copy, fromAssist: true)
                        }.buttonStyle(NeutralControl())
                    }
                }.disabled(handoff.payload.isEmpty)
                Text("Paste the copied text into your AI app when you’re ready.")
                    .font(.caption).foregroundStyle(.secondary)
            }.padding(14)
        }
        .background(Palette.sidebar)
    }

    private var scopes: some View {
        VStack(alignment: .leading, spacing: 7) {
            Text("Transcript Range").font(.callout.weight(.semibold)).accessibilityAddTraits(.isHeader)
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 6) {
                scopeButton("Last 1 min", .one)
                scopeButton("Last 5 min", .five)
                scopeButton("Last 10 min", .ten)
                scopeButton("Entire session", .all)
            }
            VStack(spacing: 3) {
                scopeRow("Since Previous Handoff", icon: "clock.arrow.circlepath", scope: .since)
                scopeRow("Selected Text", icon: "text.cursor", scope: .selected)
                scopeRow("Custom Range", icon: "slider.horizontal.3", scope: .range)
            }
        }
    }

    private func scopeButton(_ label: String, _ scope: Scope) -> some View {
        Button {
            choose(scope)
        } label: { Text(label).frame(maxWidth: .infinity) }
            .buttonStyle(NeutralControl(selected: options.scope == scope))
            .accessibilityAddTraits(options.scope == scope ? .isSelected : [])
    }

    private func scopeRow(_ label: String, icon: String, scope: Scope) -> some View {
        Button {
            choose(scope)
        } label: {
            HStack(spacing: 7) {
                Image(systemName: icon).frame(width: 14)
                Text(label)
                Spacer(minLength: 3)
                if options.scope == scope { Image(systemName: "checkmark").accessibilityHidden(true) }
            }.frame(maxWidth: .infinity, alignment: .leading)
        }
        .buttonStyle(NeutralControl(selected: options.scope == scope))
        .accessibilityAddTraits(options.scope == scope ? .isSelected : [])
    }

    private func choose(_ scope: Scope) {
        options.scope = scope
        if model.feedback?.context == .assist(session.id) { model.feedback = nil }
    }

    @ViewBuilder private var rangeDetails: some View {
        if options.scope == .range {
            HStack {
                TextField("From (MM:SS)", text: $options.start)
                TextField("To (MM:SS)", text: $options.end)
            }.textFieldStyle(.roundedBorder)
        }
        if options.scope == .since && session.cursor > 0 {
            Button("Reset Handoff Cursor") { model.resetCursor(session.id) }
                .buttonStyle(.plain).font(.caption).foregroundStyle(.secondary)
                .help("Include earlier finalized text in the next handoff")
        }
    }

    private var emptyRange: some View {
        let explanation: String
        if options.scope == .range && range == nil {
            explanation = "Enter a start and later end time, such as 01:00 and 02:30."
        } else if options.scope == .selected {
            explanation = "Choose Select Text for AI on a transcript segment."
        } else if session.id == model.activeID && model.pendingFrames > 0 {
            explanation = "This range is empty. Pending audio will appear after transcription."
        } else if options.scope == .since && session.cursor > 0 {
            explanation = "No new finalized text. Choose another range or reset the handoff cursor."
        } else {
            explanation = "No finalized transcript text in this range."
        }
        return Text(explanation)
            .font(.caption).foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: 9) {
            Text("Prompt").font(.callout.weight(.semibold))
            Picker("Prompt", selection: $prompt) {
                ForEach(Prompt.allCases) { Text($0.rawValue).tag($0) }
            }.labelsHidden()
            if prompt == .custom {
                TextField("Custom prompt", text: $custom, axis: .vertical)
                    .lineLimit(2...4).textFieldStyle(.roundedBorder)
            }

            Text("Output Language").font(.callout.weight(.semibold))
            HStack(spacing: 5) {
                ForEach(["English", "Burmese"], id: \.self) { option in
                    Button(option) { language = option }
                        .buttonStyle(NeutralControl(selected: language == option))
                        .accessibilityAddTraits(language == option ? .isSelected : [])
                }
            }

            Text("Destination").font(.callout.weight(.semibold))
            HStack(spacing: 5) {
                ForEach(Destination.allCases) { option in
                    Button(option.rawValue) { destination = option }
                        .buttonStyle(NeutralControl(selected: destination == option))
                        .accessibilityAddTraits(destination == option ? .isSelected : [])
                }
            }
        }
    }
}

