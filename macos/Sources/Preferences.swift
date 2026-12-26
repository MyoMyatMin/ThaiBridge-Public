import SwiftUI

struct PreferencesView: View {
    @ObservedObject var shortcuts: ShortcutRegistry
    @Binding var defaultModel: String
    @AppStorage("vadMode") private var vadMode = VadMode.balanced
    @AppStorage("edgeBoostEnabled") private var boostEnabled = false
    @AppStorage("edgeKeywordList") private var keywordList = ""
    @State private var showVocabularyManager = false
    @AppStorage("appearance") private var appearance = "System"
    @AppStorage("destination") private var destination = Destination.chatGPT
    @AppStorage("language") private var language = "English"
    @AppStorage("prompt") private var prompt = Prompt.translate
    @AppStorage("customPrompt") private var custom = ""
    @AppStorage("savedPrompts") private var encodedPrompts = Data()
    @State private var promptName = ""
    @State private var selectedPromptID: UUID?

    // Keep the same keys and stored prompt format as 0.1.
    private struct SavedPrompt: Codable, Identifiable {
        var id = UUID()
        let name: String
        let text: String
    }

    private var library: [SavedPrompt] {
        (try? JSONDecoder().decode([SavedPrompt].self, from: encodedPrompts)) ?? []
    }

    var body: some View {
        PageColumn {
            PageHeading(title: "Settings", subtitle: "Personalize ThaiBridge on this Mac.")
            settingsSection("Appearance", symbol: "circle.lefthalf.filled") {
                HStack {
                    Text("Theme")
                    Spacer()
                    ForEach(["System", "Light", "Dark"], id: \.self) { option in
                        Button(option) { appearance = option }
                            .buttonStyle(NeutralControl(selected: appearance == option))
                            .accessibilityAddTraits(appearance == option ? .isSelected : [])
                    }
                }
            }

            settingsSection("Speech detection", symbol: "waveform") {
                Picker("Mode for new recordings", selection: $vadMode) {
                    ForEach(VadMode.allCases) { Text($0.rawValue).tag($0) }
                }
                Text("Balanced splits at pauses and skips very quiet intervals. Quiet speech is more sensitive. Off uses the previous fixed segments.")
                    .font(.caption).foregroundStyle(.secondary)
            }

            settingsSection("Custom Vocabulary (Edge Boosting)", symbol: "text.book.closed") {
                let count = VocabularyCodec.parse(keywordList).count
                HStack(spacing: 10) {
                    Toggle("Boost keywords in new Edge recordings", isOn: Binding(
                        get: { boostEnabled && count > 0 },
                        set: { boostEnabled = $0 && count > 0 }
                    ))
                    .disabled(count == 0)
                    Spacer()
                    StatusPill(text: "\(count) / \(VocabularyLimits.maxKeywords)")
                }
                Text("Manage per-entry keywords, up to 3 Thai pronunciations, bulk paste, and local .txt import/export. Original ASR text stays preserved; streaming captions stay unboosted.")
                    .font(.caption).foregroundStyle(.secondary)
                Button("Manage Custom Vocabulary…") { showVocabularyManager = true }
                    .buttonStyle(NeutralControl(prominent: true))
            }
            .sheet(isPresented: $showVocabularyManager) {
                VocabularyManagerSheet(boostEnabled: $boostEnabled, keywordList: $keywordList)
            }

            settingsSection("AI Assist Preferences", symbol: "rectangle.and.pencil.and.ellipsis") {
                LabeledContent("Preferred destination") {
                    Picker("Preferred destination", selection: $destination) {
                        ForEach(Destination.allCases) { Text($0.rawValue).tag($0) }
                    }.labelsHidden()
                }
                LabeledContent("Output language") {
                    Picker("Output language", selection: $language) {
                        Text("English").tag("English")
                        Text("Burmese").tag("Burmese")
                    }.labelsHidden()
                }
                LabeledContent("Preferred prompt") {
                    Picker("Preferred prompt", selection: $prompt) {
                        ForEach(Prompt.allCases) { Text($0.rawValue).tag($0) }
                    }.labelsHidden()
                }
            }

            settingsSection("Prompt Library", symbol: "text.alignleft") {
                if !library.isEmpty {
                    HStack {
                        Picker("Saved prompts", selection: $selectedPromptID) {
                            Text("Choose a prompt").tag(UUID?.none)
                            ForEach(library) { Text($0.name).tag(Optional($0.id)) }
                        }
                        Button("Use Prompt") {
                            if let entry = library.first(where: { $0.id == selectedPromptID }) {
                                custom = entry.text
                                prompt = .custom
                            }
                        }.buttonStyle(NeutralControl()).disabled(selectedPromptID == nil)
                        Button("Delete", role: .destructive) {
                            storePrompts(library.filter { $0.id != selectedPromptID })
                            selectedPromptID = nil
                        }.buttonStyle(NeutralControl()).disabled(selectedPromptID == nil)
                    }
                }
                Text("Custom prompt").font(.callout.weight(.semibold))
                TextEditor(text: $custom)
                    .font(.body).scrollContentBackground(.hidden)
                    .frame(minHeight: 86, idealHeight: 100, maxHeight: 135)
                    .padding(5)
                    .background(Palette.canvas, in: RoundedRectangle(cornerRadius: 7))
                    .overlay { RoundedRectangle(cornerRadius: 7).strokeBorder(Palette.border).allowsHitTesting(false) }
                    .accessibilityLabel("Custom prompt")
                Text("Use {transcript} to insert the selected transcript in your prompt.")
                    .font(.caption).foregroundStyle(.secondary)
                HStack {
                    TextField("Prompt name", text: $promptName).textFieldStyle(.roundedBorder)
                    Button("Save Prompt") { savePrompt() }.buttonStyle(NeutralControl(prominent: true))
                        .disabled(promptName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                                  custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }

            settingsSection("Keyboard Shortcuts", symbol: "keyboard") {
                Toggle("Enable global shortcuts", isOn: Binding(get: { shortcuts.enabled }, set: { shortcuts.setEnabled($0) }))
                Divider()
                ForEach(Shortcut.allCases) { action in
                    LabeledContent(action.label) {
                        HStack(spacing: 4) {
                            keyCap("⌥")
                            keyCap("⇧")
                            TextField("Key", text: Binding(get: { shortcuts.keys[action] ?? "" },
                                                          set: { shortcuts.set($0, for: action) }))
                                .textFieldStyle(.roundedBorder).multilineTextAlignment(.center).frame(width: 34)
                                .accessibilityLabel("Key for \(action.label), with Option and Shift")
                        }
                    }
                }
                Text("Enter one letter or digit, or clear the key to disable a shortcut.")
                    .font(.caption).foregroundStyle(.secondary)
                ForEach(shortcuts.warnings, id: \.self) { Text($0).font(.caption).foregroundStyle(.orange) }
            }

            settingsSection("Privacy and Data", symbol: "lock") {
                LabeledContent("Default model") {
                    Picker("Default model", selection: $defaultModel) { Text(EdgeModel.name).tag(EdgeModel.id) }
                        .labelsHidden()
                }
                Text("Transcription runs on this Mac. ThaiBridge removes temporary audio after processing and keeps finalized transcripts until you delete them.")
                Text("AI Assist copies the selected payload. You decide whether to paste and submit it in ChatGPT or Gemini.")
            }
        }
    }

    private func keyCap(_ modifier: String) -> some View {
        Text(modifier).font(.system(size: 12, weight: .medium)).frame(width: 22, height: 20)
            .background(Palette.hover, in: RoundedRectangle(cornerRadius: 4))
            .accessibilityHidden(true)
    }

    private func settingsSection<Content: View>(_ title: String, symbol: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 11) {
            Label(title, systemImage: symbol).font(.headline).accessibilityAddTraits(.isHeader)
            content().font(.callout)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(15)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 9))
        .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(Palette.border).allowsHitTesting(false) }
    }

    private func storePrompts(_ prompts: [SavedPrompt]) {
        encodedPrompts = (try? JSONEncoder().encode(prompts)) ?? encodedPrompts
    }

    private func savePrompt() {
        let name = promptName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, !custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        let entry = SavedPrompt(name: name, text: custom)
        storePrompts(library.filter { $0.name != name } + [entry])
        selectedPromptID = entry.id
        promptName = ""
    }
}

