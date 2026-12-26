import SwiftUI

struct SessionRow: View {
    let session: Session
    var selected = false
    let open: () -> Void
    @State private var isHovered = false

    private var details: String {
        let modelName = session.modelID == EdgeModel.id ? EdgeModel.name : session.modelID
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
    @State private var newTitle = ""

    private var matches: [Session] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return model.sessions.filter { session in
            term.isEmpty || [sessionDisplayTitle(session), session.title, session.source,
                             sessionDate(session.started), session.status.label,
                             session.modelID == EdgeModel.id ? EdgeModel.name : session.modelID].contains {
                $0.localizedStandardContains(term)
            }
        }
    }

    var body: some View {
        PageColumn {
            PageHeading(title: "Sessions", subtitle: "Find and review your saved transcripts.")
            VStack(alignment: .leading, spacing: 8) {
                SearchField(placeholder: "Search sessions", query: $query).frame(maxWidth: 320)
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
    }
}
