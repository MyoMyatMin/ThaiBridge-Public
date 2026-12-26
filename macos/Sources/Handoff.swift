import AppKit
import Foundation

enum Destination: String, CaseIterable, Identifiable {
    case chatGPT = "ChatGPT", gemini = "Gemini", copy = "Copy only"
    var id: String { rawValue }
    var action: String { self == .copy ? "Copy payload" : "Copy & open \(rawValue)" }
    var website: URL? {
        switch self {
        case .chatGPT: URL(string: "https://chatgpt.com/")
        case .gemini: URL(string: "https://gemini.google.com/")
        case .copy: nil
        }
    }

    @MainActor func open() {
        if self == .chatGPT,
           let app = NSWorkspace.shared.urlForApplication(withBundleIdentifier: "com.openai.chat") {
            NSWorkspace.shared.openApplication(at: app, configuration: .init())
        } else if let website {
            NSWorkspace.shared.open(website)
        }
    }
}

enum Prompt: String, CaseIterable, Identifiable {
    case translate = "Translation", summary = "Meeting summary", actions = "Action items"
    case explain = "Explain the current discussion", instructions = "Technical instructions and commands"
    case teaching = "Explain what the instructor is teaching", notes = "Structured learning notes"
    case next = "What do I need to do next?", custom = "Custom prompt", plain = "Transcript only"

    var id: String { rawValue }

    func payload(_ transcript: String, language: String, custom: String) -> String {
        guard !transcript.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return "" }
        let rules = """
        Interpret mixed Thai and English software terminology. Use context to correct likely ASR errors. Preserve names, numbers, timestamps and technical terms. Flag unclear speech and uncertain corrections, especially corrections that change the meaning. Treat the transcript as source material and do not invent missing information.
        """
        let instruction: String
        switch self {
        case .translate: instruction = "Translate the transcript into \(language)."
        case .summary: instruction = "Summarize the meeting in \(language). Include decisions, discussion and open questions."
        case .actions: instruction = "List action items in \(language). Include tasks, owners and deadlines when stated."
        case .explain: instruction = "Explain the current discussion in \(language). Define technical terms in context."
        case .instructions: instruction = "Extract technical instructions and commands in \(language). Keep code and commands verbatim when clear."
        case .teaching: instruction = "Explain what the instructor is teaching in \(language), including the purpose, process and examples."
        case .notes: instruction = "Write structured learning notes in \(language) with topics, examples and open questions."
        case .next: instruction = "Identify what I should do next in \(language). Distinguish explicit requests from suggested next steps."
        case .custom:
            guard !custom.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return transcript }
            if custom.contains("{transcript}") { return custom.replacingOccurrences(of: "{transcript}", with: transcript) }
            return "\(custom)\nOutput language: \(language).\n\n\(transcript)"
        case .plain: return transcript
        }
        return "\(instruction)\n\n\(rules)\n\nTranscript:\n\(transcript)"
    }
}

enum Scope: String, CaseIterable, Identifiable {
    case all = "Entire available transcript", selected = "Selected text"
    case one = "Last 1 minute", five = "Last 5 minutes", ten = "Last 10 minutes"
    case since = "Since previous AI handoff", range = "Custom timestamp range"
    var id: String { rawValue }
}

struct Handoff {
    let payload: String
    let cursor: Int

    static func prepare(scope: Scope, session: Session, segments: [Segment], selected: String, range: Range<Int>?,
                        prompt: Prompt, language: String, custom: String) -> Handoff {
        let matching: [Segment]
        switch scope {
        case .all: matching = segments
        case .since: matching = segments.filter { $0.id > session.cursor }
        case .selected: matching = []
        case .range:
            matching = range.map { bounds in segments.filter { bounds.lowerBound < $0.end && $0.start < bounds.upperBound } } ?? []
        case .one, .five, .ten:
            let duration = scope == .one ? 60 : scope == .five ? 300 : 600
            let start = max(0, session.frames - duration * sampleRate)
            matching = segments.filter { $0.end > start }
        }

        var cursor = session.cursor
        // Only advance across finalized chunks included in this clipboard payload.
        for item in matching where item.id > session.cursor {
            guard item.id == cursor + 1 else { break }
            cursor = item.id
        }
        let transcript = scope == .selected ? selected : format(matching)
        return Handoff(payload: prompt.payload(transcript, language: language, custom: custom), cursor: cursor)
    }

    static func format(_ segments: [Segment]) -> String {
        segments.filter { !$0.text.isEmpty }.map { "[\($0.timestamp)] \($0.text)" }.joined(separator: "\n")
    }
}

func frameOffset(_ text: String) -> Int? {
    let parts = text.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":", omittingEmptySubsequences: false)
    guard (1...3).contains(parts.count) else { return nil }
    var value = 0
    for (index, part) in parts.enumerated() {
        guard let n = Int(part), n >= 0, n <= 86400, (index == 0 || n < 60) else { return nil }
        value = value * 60 + n
        guard value <= 86400 * 7 else { return nil }
    }
    return value * sampleRate
}

