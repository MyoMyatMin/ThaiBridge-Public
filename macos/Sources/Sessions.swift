import SwiftUI

struct SessionRow: View {
    let session: Session
    var selected = false
    let open: () -> Void
    @State private var isHovered = false

    private var details: String {
        let modelName = session.modelName
        let date = sessionDate(session.started)
        if sessionDisplayTitle(session) == session.source + " · " + date { return modelName }
        return "\(date)  ·  \(session.source)  ·  \(modelName)"
    }

    var body: some View {
        Button(action: open) {
            HStack(spacing: 11) {
                Image(systemName: "text.page")
                    .frame(width: 30, height: 30)
                    .background(Palette.hover, in: RoundedRectangle(cornerRadius: 7))
                    .foregroundStyle(.secondary).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text(sessionDisplayTitle(session)).font(.system(size: 13, weight: .semibold)).lineLimit(1)
                    Text(details)
                        .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 6)
                VStack(alignment: .trailing, spacing: 4) {
                    Text(clockTime(session.frames)).font(.system(.callout, design: .monospaced))
                    Text(session.status.label)
                        .font(.caption)
                        .foregroundStyle(session.status == .recording ? Color.red : session.status == .interrupted ? Color.orange : .secondary)
                }
                Image(systemName: "chevron.right").font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(.secondary).accessibilityHidden(true)
            }
            .padding(.horizontal, 9).padding(.vertical, 9)
            .background(selected ? Palette.selection : isHovered ? Palette.hover : .clear,
                        in: RoundedRectangle(cornerRadius: 8))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .onHover { isHovered = $0 }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

struct SessionLibrary: View {
    @ObservedObject var model: AppModel
    @Binding var query: String
    let open: (Session) -> Void
    @State private var pendingRename: Session?
    @State private var pendingDelete: Session?
    @State private var showMerge = false
    @State private var newTitle = ""

    private var matches: [Session] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return model.sessions.filter { session in
            term.isEmpty || [sessionDisplayTitle(session), session.title, session.source,
                             sessionDate(session.started), session.status.label,
                             session.modelSearchText].contains {
                $0.localizedStandardContains(term)
            }
        }
    }

    private var mergeable: [Session] {
        model.sessions.filter { !$0.status.isOpen && $0.id != model.activeID }
    }

    var body: some View {
        PageColumn {
            PageHeading(title: "Sessions", subtitle: "Find and review your saved transcripts.")
            VStack(alignment: .leading, spacing: 8) {
                SearchField(placeholder: "Search sessions", query: $query).frame(maxWidth: 320)
                Button { showMerge = true } label: {
                    Label("Merge Sessions…", systemImage: "square.merge")
                }
                .buttonStyle(NeutralControl())
                .disabled(mergeable.count < 2)
                if matches.isEmpty {
                    EmptyPanel(title: model.sessions.isEmpty ? "No saved sessions" : "No matching sessions",
                               symbol: model.sessions.isEmpty ? "text.page" : "magnifyingglass",
                               detail: model.sessions.isEmpty ? "Start a recording from Home." : "Try a different name, app, model, date, or status.")
                } else {
                    LazyVStack(spacing: 0) {
                        ForEach(matches) { session in
                            SessionRow(session: session, selected: model.viewingID == session.id, open: { open(session) })
                                .contextMenu {
                                    Button("Open Transcript") { open(session) }
                                    Button("Rename…") {
                                        newTitle = sessionDisplayTitle(session)
                                        pendingRename = session
                                    }
                                    Button("Delete…", role: .destructive) { pendingDelete = session }
                                        .disabled(session.id == model.activeID)
                                }
                            if session.id != matches.last?.id { Divider() }
                        }
                    }
                }
            }
        }
        .alert("Rename session", isPresented: Binding(get: { pendingRename != nil },
                                                      set: { if !$0 { pendingRename = nil } })) {
            TextField("Name", text: $newTitle)
            Button("Save") { if let pendingRename { model.rename(pendingRename.id, title: newTitle) }; pendingRename = nil }
            Button("Cancel", role: .cancel) {}
        }
        .confirmationDialog("Delete this session and its transcript?", isPresented: Binding(
            get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }
        )) {
            Button("Delete Session", role: .destructive) {
                if let pendingDelete { model.delete(pendingDelete.id) }
                pendingDelete = nil
            }
        }
        .sheet(isPresented: $showMerge) {
            MergeSessions(model: model, onMerge: { session in open(session) })
                .frame(width: 540, height: 690)
        }
    }
}

struct MergeSessions: View {
    @ObservedObject var model: AppModel
    let onMerge: (Session) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<UUID> = []
    @State private var ordered: [UUID] = []
    @State private var title = ""
    @State private var continuous = true
    @State private var mergeError: String?

    private var mergeable: [Session] {
        model.sessions.filter { !$0.status.isOpen && $0.id != model.activeID }
    }

    private func session(_ id: UUID) -> Session? { model.sessions.first { $0.id == id } }

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Merge Sessions").font(.system(size: 30, weight: .semibold)).tracking(-0.65)
                Text("Choose saved transcripts, order them, and create a new merged session.")
                    .font(.system(size: 13)).foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            selectionPanel
            orderingPanel
            optionsPanel
            if let mergeError {
                Text(mergeError).font(.caption).foregroundStyle(.primary)
            }

            HStack {
                Spacer(minLength: 0)
                Button { dismiss() } label: { Text("Cancel") }
                    .buttonStyle(NeutralControl())
                Button { commit() } label: { Text("Merge") }
                    .buttonStyle(NeutralControl(prominent: true))
                    .disabled(ordered.count < 2 || title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
        .padding(22)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(Palette.canvas)
        .onChange(of: selected) { _, _ in
            let kept = ordered.filter { selected.contains($0) }
            ordered = kept + mergeable.map(\.id).filter { selected.contains($0) && !kept.contains($0) }
        }
    }

    private var selectionPanel: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Sessions").font(.headline).accessibilityAddTraits(.isHeader)
                Spacer()
                Text("\(selected.count) selected").font(.caption).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 9).padding(.vertical, 9)
            if mergeable.isEmpty {
                EmptyPanel(title: "No sessions to merge", symbol: "text.page",
                           detail: "Save at least two sessions before merging.")
            } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(mergeable) { session in
                            mergeRow(session)
                            if session.id != mergeable.last?.id { Divider() }
                        }
                    }
                }
                .frame(maxHeight: 280)
            }
        }
    }

    private func mergeRow(_ session: Session) -> some View {
        let isSelected = selected.contains(session.id)
        return Button { toggle(session.id) } label: {
            HStack(spacing: 11) {
                Image(systemName: isSelected ? "checkmark.square.fill" : "square")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(isSelected ? .primary : .secondary)
                VStack(alignment: .leading, spacing: 3) {
                    Text(sessionDisplayTitle(session)).font(.system(size: 12, weight: .medium)).lineLimit(1)
                    Text("\(sessionDate(session.started)) · \(session.source) · \(session.modelName) · \(clockTime(session.frames))")
                        .font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 6)
            }
            .padding(.horizontal, 9).padding(.vertical, 7)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background(isSelected ? Palette.selection : .clear, in: RoundedRectangle(cornerRadius: 7))
        .padding(.horizontal, 9)
    }

    private var orderingPanel: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text("Order").font(.headline).accessibilityAddTraits(.isHeader)
                Spacer()
                Text("Change the merge order with the arrow buttons").font(.caption2).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 9).padding(.vertical, 9)
            if ordered.isEmpty {
                Text("Select sessions above to order them.")
                    .font(.caption).foregroundStyle(.secondary)
                    .padding(.horizontal, 9).padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                ScrollView {
                    LazyVStack(spacing: 0) {
                        ForEach(Array(ordered.enumerated()), id: \.element) { index, id in
                            orderRow(index: index, id: id)
                            if index != ordered.count - 1 { Divider() }
                        }
                    }
                }
                .frame(maxHeight: 220)
            }
        }
    }

    private func orderRow(index: Int, id: UUID) -> some View {
        Group {
            if let session = session(id) {
                HStack(spacing: 9) {
                    Text("\(index + 1)").font(.system(size: 11, weight: .medium, design: .monospaced))
                        .foregroundStyle(.secondary).frame(width: 20, alignment: .leading)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(sessionDisplayTitle(session)).font(.system(size: 12, weight: .medium)).lineLimit(1)
                        Text("\(sessionDate(session.started)) · \(clockTime(session.frames))")
                            .font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                    }
                    Spacer(minLength: 6)
                    VStack(spacing: 2) {
                        Button { moveSession(from: index, to: index - 1) } label: {
                            Image(systemName: "chevron.up").font(.system(size: 11, weight: .semibold))
                        }
                        .disabled(index == 0).buttonStyle(.plain)
                        .accessibilityLabel("Move session up")
                        Button { moveSession(from: index, to: index + 1) } label: {
                            Image(systemName: "chevron.down").font(.system(size: 11, weight: .semibold))
                        }
                        .disabled(index == ordered.count - 1).buttonStyle(.plain)
                        .accessibilityLabel("Move session down")
                    }
                }
                .padding(.horizontal, 9).padding(.vertical, 7)
                .contentShape(Rectangle())
                .background(Palette.selection, in: RoundedRectangle(cornerRadius: 7))
                .padding(.horizontal, 9)
            } else {
                EmptyView()
            }
        }
    }

    private var optionsPanel: some View {
        VStack(alignment: .leading, spacing: 11) {
            Text("Name").font(.callout.weight(.medium)).accessibilityAddTraits(.isHeader)
            TextField("Merged transcript", text: $title).textFieldStyle(.plain)
                .padding(.horizontal, 10).frame(height: 33)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 7))
                .overlay { RoundedRectangle(cornerRadius: 7).strokeBorder(Palette.border).allowsHitTesting(false) }
            Divider()
            Toggle("Continuous timestamps", isOn: $continuous)
            Text("When enabled, each selected session is offset by the duration of the sessions before it. When disabled, timestamps may repeat.")
                .font(.caption2).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
        }
    }

    private func toggle(_ id: UUID) {
        if selected.contains(id) { selected.remove(id) } else { selected.insert(id) }
    }

    private func moveSession(from: Int, to: Int) {
        guard from != to, from >= 0, to < ordered.count else { return }
        ordered.insert(ordered.remove(at: from), at: to)
    }

    private func commit() {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        do {
            let merged = try model.merge(ids: ordered, title: trimmed, continuous: continuous)
            dismiss()
            onMerge(merged)
        } catch {
            mergeError = error.localizedDescription
        }
    }
}

