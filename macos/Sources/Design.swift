import AppKit
import SwiftUI

func sessionDate(_ date: Date) -> String {
    let timeZone = TimeZone.current
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = timeZone
    return date.formatted(Date.FormatStyle(date: .abbreviated, time: .shortened,
                                         locale: Locale(identifier: "en_US"), calendar: calendar, timeZone: timeZone))
}

enum Palette {
    static let canvas = Color(nsColor: NSColor(name: nil) {
        $0.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua ? NSColor(white: 0.09, alpha: 1) : NSColor(white: 0.985, alpha: 1)
    })
    static let sidebar = Color(nsColor: NSColor(name: nil) {
        $0.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua ? NSColor(white: 0.115, alpha: 1) : NSColor(white: 0.95, alpha: 1)
    })
    static let surface = Color(nsColor: NSColor(name: nil) {
        $0.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua ? NSColor(white: 0.14, alpha: 1) : .white
    })
    static let border = Color.primary.opacity(0.11)
    static let selection = Color.primary.opacity(0.10)
    static let hover = Color.primary.opacity(0.055)
    static let contentWidth: CGFloat = 820
    static let readingWidth: CGFloat = 680
}

struct NeutralControl: ButtonStyle {
    var prominent = false
    var selected = false
    var iconOnly = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        Body(content: configuration.label, prominent: prominent, selected: selected, iconOnly: iconOnly,
             scheme: scheme, enabled: enabled, pressed: configuration.isPressed)
    }

    private struct Body<Content: View>: View {
        let content: Content
        let prominent: Bool
        let selected: Bool
        let iconOnly: Bool
        let scheme: ColorScheme
        let enabled: Bool
        let pressed: Bool
        @State private var hovering = false

        var body: some View {
            content
                .font(.system(size: 12, weight: prominent || selected ? .semibold : .medium))
                .foregroundStyle(prominent ? (scheme == .dark ? Color.black : .white) : .primary)
                .padding(.horizontal, iconOnly ? 8 : 11)
                .frame(minWidth: iconOnly ? 30 : nil, minHeight: 30)
                .background {
                    RoundedRectangle(cornerRadius: 7).fill(background)
                }
                .overlay {
                    RoundedRectangle(cornerRadius: 7).strokeBorder(prominent ? .clear : Palette.border)
                }
                .contentShape(RoundedRectangle(cornerRadius: 7))
                .opacity(enabled ? 1 : 0.43)
                .onHover { hovering = $0 }
        }

        private var background: Color {
            if prominent { return (scheme == .dark ? Color(white: 0.94) : Color(white: 0.12)).opacity(pressed ? 0.82 : hovering ? 0.93 : 1) }
            return pressed || selected ? Palette.selection : hovering ? Palette.hover : Palette.surface
        }
    }
}

struct PageHeading: View {
    let title: String
    let subtitle: String
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.system(size: 30, weight: .semibold)).tracking(-0.65)
                .accessibilityAddTraits(.isHeader)
            Text(subtitle).font(.system(size: 13)).foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct StatusPill: View {
    let text: String
    var symbol: String? = nil
    var color: Color = .secondary
    var body: some View {
        HStack(spacing: 5) {
            if let symbol { Image(systemName: symbol).accessibilityHidden(true) }
            Text(text).lineLimit(1)
        }
        .font(.system(size: 11, weight: .medium))
        .foregroundStyle(color)
        .padding(.horizontal, 8).padding(.vertical, 4)
        .background(color.opacity(0.11), in: Capsule())
        .fixedSize(horizontal: true, vertical: false)
    }

    static func session(_ status: SessionStatus) -> Self {
        switch status {
        case .recording: Self(text: "Recording", symbol: "circle.fill", color: .red)
        case .paused: Self(text: "Paused", symbol: "pause.fill")
        case .processing: Self(text: "Processing", symbol: "waveform")
        case .completed: Self(text: "Completed", symbol: "checkmark")
        case .interrupted: Self(text: "Interrupted", symbol: "exclamationmark.triangle", color: .orange)
        }
    }
}

struct PageColumn<Content: View>: View {
    @ViewBuilder var content: Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) { content }
                .frame(maxWidth: Palette.contentWidth)
                .padding(.horizontal, 26).padding(.vertical, 28)
                .frame(maxWidth: .infinity)
        }
        .background(Palette.canvas)
    }
}

struct EmptyPanel: View {
    let title: String
    let symbol: String
    let detail: String
    var body: some View {
        VStack(spacing: 8) {
            Image(systemName: symbol).font(.system(size: 25)).foregroundStyle(.secondary)
            Text(title).font(.headline)
            Text(detail).font(.callout).foregroundStyle(.secondary).multilineTextAlignment(.center)
                .frame(maxWidth: 340)
        }
        .padding(24)
        .frame(maxWidth: .infinity, alignment: .center)
        .accessibilityElement(children: .combine)
    }
}

struct SearchField: View {
    let placeholder: String
    @Binding var query: String
    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
            TextField(placeholder, text: $query).textFieldStyle(.plain)
            if !query.isEmpty {
                Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary) }
                    .buttonStyle(.plain).accessibilityLabel("Clear search")
            }
        }
        .font(.callout).padding(.horizontal, 10).frame(height: 33)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 7))
        .overlay { RoundedRectangle(cornerRadius: 7).strokeBorder(Palette.border).allowsHitTesting(false) }
    }
}

enum FeedbackContext: Equatable {
    case home, models, transcript(UUID), assist(UUID)
}
struct ContextMessage: Identifiable {
    let id = UUID()
    let text: String
    let context: FeedbackContext
    let warning: Bool
}

struct FeedbackLine: View {
    @ObservedObject var model: AppModel
    let context: FeedbackContext

    var body: some View {
        if let feedback = model.feedback, feedback.context == context {
            HStack(alignment: .top, spacing: 7) {
                Image(systemName: feedback.warning ? "exclamationmark.circle" : "checkmark.circle")
                Text(feedback.text).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 4)
                Button { model.feedback = nil } label: { Image(systemName: "xmark") }
                    .buttonStyle(.plain).accessibilityLabel("Dismiss feedback")
            }
            .font(.callout)
            .foregroundStyle(feedback.warning ? Color.orange : .secondary)
            .padding(9)
            .background(Palette.hover, in: RoundedRectangle(cornerRadius: 7))
        }
    }
}

struct AppGlyph: View {
    let source: AudioSource?
    var body: some View {
        Group {
            if let source, let icon = NSRunningApplication(processIdentifier: source.id)?.icon {
                Image(nsImage: icon).resizable().scaledToFit()
            } else {
                Image(systemName: "speaker.wave.2").font(.system(size: 14, weight: .medium))
            }
        }
        .frame(width: 30, height: 30)
        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 8))
        .accessibilityHidden(true)
    }
}


func sessionDisplayTitle(_ session: Session) -> String {
    let prefix = session.source + " · "
    guard session.title.hasPrefix(prefix) else { return session.title }
    let date = session.title.dropFirst(prefix.count)
    let legacyPattern = #"^\d{1,2} [A-Za-z]{3} \d{4} BE at \d{1,2}:\d{2}(?: [AP]M)?$"#
    return date.range(of: legacyPattern, options: .regularExpression) == nil
        ? session.title : prefix + sessionDate(session.started)
}
