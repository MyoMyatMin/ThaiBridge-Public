import AppKit
import SwiftUI
import UniformTypeIdentifiers

/// Monochrome split master-detail Custom Vocabulary Manager matching UI-REFINEMENT-0.5.md §3.3.
/// Shares the exact `Keyword = p1 | p2 | p3` format with Android and Typhoon Edge `edge_keywords.rs`.
struct VocabularyManagerSheet: View {
    @Binding var boostEnabled: Bool
    @Binding var keywordList: String
    @Environment(\.dismiss) private var dismiss

    @State private var entries: [VocabEntry] = []
    @State private var query = ""
    @State private var selectedID: UUID?
    @State private var draftWord = ""
    @State private var draftProns = ["", "", ""]
    @State private var validationError: String?
    @State private var feedback: String?

    @State private var showBulkPaste = false
    @State private var bulkText = ""
    @State private var pendingPreview: VocabImportPreview?

    private var filtered: [VocabEntry] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return entries }
        return entries.filter { entry in
            entry.word.lowercased().contains(q) ||
                entry.pronunciations.contains(where: { $0.lowercased().contains(q) })
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            topBar
            Divider()
            HSplitView {
                masterPane.frame(minWidth: 260, idealWidth: 300, maxWidth: 360)
                detailPane.frame(minWidth: 340, maxWidth: .infinity, maxHeight: .infinity)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            Divider()
            bottomBar
        }
        .frame(width: 760, height: 540)
        .background(Palette.canvas)
        .onAppear { loadEntries() }
        .sheet(isPresented: $showBulkPaste) { bulkPasteSheet }
        .sheet(item: Binding(
            get: { pendingPreview.map { IdentifiablePreview(preview: $0) } },
            set: { if $0 == nil { pendingPreview = nil } }
        )) { item in
            importPreviewSheet(item.preview)
        }
    }

    private var topBar: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Custom Vocabulary").font(.headline)
                Text("Applies to new Typhoon ASR Edge recordings. Original ASR text stays preserved.")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            Toggle("Enable boosting", isOn: Binding(
                get: { boostEnabled && !entries.isEmpty },
                set: { newValue in
                    boostEnabled = newValue && !entries.isEmpty
                    persist()
                }
            ))
            .toggleStyle(.switch)
            .disabled(entries.isEmpty)
            Button("Done") { dismiss() }
                .buttonStyle(NeutralControl(prominent: true))
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(Palette.surface)
    }

    private var masterPane: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) {
                Button { beginNewEntry() } label: {
                    Label("Add", systemImage: "plus")
                }
                .buttonStyle(NeutralControl(prominent: true))
                .disabled(entries.count >= VocabularyLimits.maxKeywords)

                Button("Bulk paste") {
                    bulkText = ""
                    showBulkPaste = true
                }
                .buttonStyle(NeutralControl())
                .disabled(entries.count >= VocabularyLimits.maxKeywords)

                Spacer(minLength: 2)

                Button { importFile() } label: {
                    Image(systemName: "square.and.arrow.down")
                }
                .buttonStyle(NeutralControl(iconOnly: true))
                .help("Import .txt file")
                .accessibilityLabel("Import vocabulary from local text file")

                Button { exportFile() } label: {
                    Image(systemName: "square.and.arrow.up")
                }
                .buttonStyle(NeutralControl(iconOnly: true))
                .disabled(entries.isEmpty)
                .help("Export .txt file")
                .accessibilityLabel("Export vocabulary to local text file")
            }

            SearchField(placeholder: "Filter keywords…", query: $query)

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("Quota").font(.caption).foregroundStyle(.secondary)
                    Spacer()
                    Text("\(entries.count) / \(VocabularyLimits.maxKeywords)")
                        .font(.system(.caption, design: .monospaced))
                        .foregroundStyle(.secondary)
                }
                ProgressView(value: Double(entries.count), total: Double(VocabularyLimits.maxKeywords))
                    .tint(.primary)
            }

            if filtered.isEmpty {
                VStack(spacing: 6) {
                    Text(entries.isEmpty ? "No keywords yet" : "No matches")
                        .font(.callout.weight(.medium))
                    Text(entries.isEmpty ? "Add a keyword, bulk paste, or import a .txt list." : "Try a different search filter.")
                        .font(.caption).foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    VStack(spacing: 3) {
                        ForEach(filtered) { entry in
                            let selected = entry.id == selectedID
                            Button { select(entry) } label: {
                                HStack(spacing: 8) {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(entry.word).font(.callout.weight(.medium)).lineLimit(1)
                                        if !entry.pronunciations.isEmpty {
                                            Text(entry.pronunciations.joined(separator: " · "))
                                                .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                        }
                                    }
                                    Spacer(minLength: 4)
                                    Text("\(entry.pronunciations.count)/\(VocabularyLimits.maxPronunciations)")
                                        .font(.system(size: 10, weight: .medium, design: .monospaced))
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 6).padding(.vertical, 2)
                                        .background(Palette.hover, in: Capsule())
                                }
                                .padding(.horizontal, 9).padding(.vertical, 7)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .background(selected ? Palette.selection : .clear, in: RoundedRectangle(cornerRadius: 7))
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(selected ? .isSelected : [])
                        }
                    }
                }
            }
        }
        .padding(14)
        .background(Palette.sidebar)
    }

    private var detailPane: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(selectedID == nil ? "New keyword" : "Edit keyword")
                    .font(.title3.weight(.semibold))
                Text("Format exported as Keyword = pronunciation 1 | pronunciation 2 | pronunciation 3 (up to 120 characters per form).")
                    .font(.caption).foregroundStyle(.secondary)

                VStack(alignment: .leading, spacing: 5) {
                    Text("Keyword").font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                    TextField("e.g. Kubernetes", text: $draftWord)
                        .textFieldStyle(.roundedBorder)
                }

                ForEach(0..<VocabularyLimits.maxPronunciations, id: \.self) { idx in
                    VStack(alignment: .leading, spacing: 5) {
                        Text("Thai pronunciation \(idx + 1) (optional)")
                            .font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                        TextField(idx == 0 ? "e.g. คูเบอร์เนทิส" : "Optional pronunciation", text: $draftProns[idx])
                            .textFieldStyle(.roundedBorder)
                    }
                }

                if let validationError {
                    Label(validationError, systemImage: "exclamationmark.triangle")
                        .font(.callout).foregroundStyle(.red)
                }

                HStack(spacing: 10) {
                    Button("Save changes") { saveDraft() }
                        .buttonStyle(NeutralControl(prominent: true))
                    if let id = selectedID {
                        Button("Delete", role: .destructive) { deleteEntry(id) }
                            .buttonStyle(NeutralControl())
                    }
                }
                .padding(.top, 4)
            }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Palette.canvas)
    }

    private var bottomBar: some View {
        HStack {
            Text(feedback ?? "Stored locally in macOS preferences · Compatible with Android ThaiBridge.")
                .font(.caption).foregroundStyle(.secondary)
            Spacer()
        }
        .padding(.horizontal, 16).padding(.vertical, 8)
        .background(Palette.surface)
    }

    private var bulkPasteSheet: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Bulk paste keywords").font(.headline)
            Text("One entry per line (Keyword = Thai 1 | Thai 2 | Thai 3). Existing keywords are never overwritten; changes are previewed before saving.")
                .font(.caption).foregroundStyle(.secondary)
            TextEditor(text: $bulkText)
                .font(.body).scrollContentBackground(.hidden)
                .frame(minHeight: 160)
                .padding(6)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 8))
                .overlay { RoundedRectangle(cornerRadius: 8).strokeBorder(Palette.border).allowsHitTesting(false) }
            HStack {
                Spacer()
                Button("Cancel") { showBulkPaste = false }.buttonStyle(NeutralControl())
                Button("Preview import") {
                    let lines = bulkText.split(whereSeparator: \.isNewline).map(String.init)
                    showBulkPaste = false
                    pendingPreview = VocabularyCodec.previewImport(lines: lines, existing: entries)
                }
                .buttonStyle(NeutralControl(prominent: true))
                .disabled(bulkText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
        }
        .padding(18)
        .frame(width: 480)
        .background(Palette.canvas)
    }

    private func importPreviewSheet(_ preview: VocabImportPreview) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Import preview").font(.headline)
            VStack(alignment: .leading, spacing: 6) {
                Text("New keywords to add: \(preview.added.count)").font(.callout.weight(.semibold))
                if !preview.duplicates.isEmpty {
                    Text("Duplicates skipped (existing kept): \(preview.duplicates.count)")
                        .font(.callout).foregroundStyle(.secondary)
                    Text(preview.duplicates.prefix(6).joined(separator: ", "))
                        .font(.caption).foregroundStyle(.secondary)
                }
                if !preview.invalid.isEmpty {
                    Text("Invalid lines skipped: \(preview.invalid.count)")
                        .font(.callout).foregroundStyle(.orange)
                    ForEach(Array(preview.invalid.prefix(5).enumerated()), id: \.offset) { _, item in
                        Text("• \(item.line) — \(item.reason)").font(.caption).foregroundStyle(.secondary)
                    }
                }
                if preview.stoppedAtLimit {
                    Text("Reached the \(VocabularyLimits.maxKeywords)-keyword limit; remaining entries were skipped.")
                        .font(.caption).foregroundStyle(.orange)
                }
            }
            if !preview.added.isEmpty {
                ScrollView {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(preview.added) { item in
                            Text(VocabularyCodec.serialize([item]))
                                .font(.system(.caption, design: .monospaced))
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                    }
                    .padding(8)
                }
                .frame(maxHeight: 160)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 7))
                .overlay { RoundedRectangle(cornerRadius: 7).strokeBorder(Palette.border).allowsHitTesting(false) }
            }
            HStack {
                Spacer()
                Button("Cancel") { pendingPreview = nil }.buttonStyle(NeutralControl())
                if !preview.added.isEmpty {
                    Button("Import \(preview.added.count)") {
                        entries.append(contentsOf: preview.added)
                        persist()
                        if let first = preview.added.first { select(first) }
                        feedback = "Imported \(preview.added.count) keyword\(preview.added.count == 1 ? "" : "s")."
                        pendingPreview = nil
                    }
                    .buttonStyle(NeutralControl(prominent: true))
                }
            }
        }
        .padding(18)
        .frame(width: 500)
        .background(Palette.canvas)
    }

    private struct IdentifiablePreview: Identifiable {
        let id = UUID()
        let preview: VocabImportPreview
    }

    private func loadEntries() {
        entries = VocabularyCodec.parse(keywordList)
        if let first = entries.first {
            select(first)
        } else {
            beginNewEntry()
        }
    }

    private func select(_ entry: VocabEntry) {
        selectedID = entry.id
        draftWord = entry.word
        draftProns = (0..<VocabularyLimits.maxPronunciations).map { idx in
            idx < entry.pronunciations.count ? entry.pronunciations[idx] : ""
        }
        validationError = nil
    }

    private func beginNewEntry() {
        selectedID = nil
        draftWord = ""
        draftProns = ["", "", ""]
        validationError = nil
    }

    private func saveDraft() {
        if let error = VocabularyCodec.validate(
            word: draftWord,
            pronunciations: draftProns,
            skipID: selectedID,
            existing: entries
        ) {
            validationError = error
            return
        }
        let cleanWord = VocabularyCodec.normalize(draftWord)
        let cleanProns = draftProns.map(VocabularyCodec.normalize).filter { !$0.isEmpty }
        if let id = selectedID, let idx = entries.firstIndex(where: { $0.id == id }) {
            entries[idx].word = cleanWord
            entries[idx].pronunciations = cleanProns
            feedback = "Updated \"\(cleanWord)\"."
        } else {
            guard entries.count < VocabularyLimits.maxKeywords else {
                validationError = "Maximum \(VocabularyLimits.maxKeywords) keywords reached."
                return
            }
            let created = VocabEntry(word: cleanWord, pronunciations: cleanProns)
            entries.append(created)
            select(created)
            feedback = "Added \"\(cleanWord)\"."
        }
        validationError = nil
        persist()
    }

    private func deleteEntry(_ id: UUID) {
        entries.removeAll { $0.id == id }
        persist()
        if let first = entries.first { select(first) } else { beginNewEntry() }
        feedback = "Removed keyword."
    }

    private func persist() {
        let serialized = VocabularyCodec.serialize(entries)
        keywordList = serialized
        if serialized.isEmpty { boostEnabled = false }
    }

    private func importFile() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.plainText]
        panel.canChooseDirectories = false
        panel.allowsMultipleSelection = false
        panel.message = "Select a local UTF-8 vocabulary .txt file."
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do {
            let text = try String(contentsOf: url, encoding: .utf8)
            let lines = text.split(whereSeparator: \.isNewline).map(String.init)
            pendingPreview = VocabularyCodec.previewImport(lines: lines, existing: entries)
        } catch {
            feedback = "Import failed: \(error.localizedDescription)"
        }
    }

    private func exportFile() {
        let text = VocabularyCodec.serialize(entries)
        guard !text.isEmpty else { return }
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.plainText]
        panel.nameFieldStringValue = "ThaiBridge-vocabulary.txt"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            feedback = "Exported \(entries.count) keyword\(entries.count == 1 ? "" : "s")."
        } catch {
            feedback = "Export failed: \(error.localizedDescription)"
        }
    }
}
