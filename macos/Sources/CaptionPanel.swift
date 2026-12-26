import AppKit
import SwiftUI

/// Floating, movable, resizable always-on-top panel that does not steal focus
/// from the active application when shown or interacted with.
final class NonActivatingCaptionPanel: NSPanel {
    init(contentRect: NSRect) {
        super.init(
            contentRect: contentRect,
            styleMask: [.nonactivatingPanel, .titled, .resizable, .fullSizeContentView],
            backing: .buffered,
            defer: false
        )
        level = .floating
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .stationary]
        isFloatingPanel = true
        becomesKeyOnlyIfNeeded = true
        hidesOnDeactivate = false
        isMovableByWindowBackground = true
        titleVisibility = .hidden
        titlebarAppearsTransparent = true
        isReleasedWhenClosed = false
        hasShadow = true
        backgroundColor = .clear
        isOpaque = false
        minSize = NSSize(width: 360, height: 112)
        maxSize = NSSize(width: 1400, height: 640)
        standardWindowButton(.closeButton)?.isHidden = true
        standardWindowButton(.miniaturizeButton)?.isHidden = true
        standardWindowButton(.zoomButton)?.isHidden = true
    }

    override var canBecomeKey: Bool { false }
    override var canBecomeMain: Bool { false }
}

struct CaptionOverlayActions {
    let onStop: () -> Void
    let onRetry: () -> Void
    let onDismiss: () -> Void
    let onAdjustFontSize: (Double) -> Void
    let onSetDisplayMode: (CaptionDisplayMode) -> Void
    let onCopyAll: () -> Void
    let onSendTo: (CaptionHandoffTarget) -> Void
    let onSave: () -> Void
}

enum CaptionHandoffTarget: String, CaseIterable, Identifiable {
    case chatGPT = "ChatGPT"
    case gemini = "Gemini"
    case copyWithPrompt = "Copy with prompt"
    var id: String { rawValue }
}

struct CaptionOverlayView: View {
    @ObservedObject var store: LiveCaptionsStore
    let actions: CaptionOverlayActions
    @Environment(\.colorScheme) private var colorScheme

    private var buffer: CaptionBuffer { store.buffer }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header
            Divider().opacity(0.45)
            if case let .error(message, recoverable) = buffer.phase {
                errorBanner(message: message, recoverable: recoverable)
                Divider().opacity(0.35)
            }
            content
            if buffer.hasFinalText || store.statusNotice != nil {
                Divider().opacity(0.35)
                footer
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(overlayBackground)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(Palette.border, lineWidth: 1)
                .allowsHitTesting(false)
        }
    }

    private var overlayBackground: some View {
        ZStack {
            Rectangle().fill(.ultraThinMaterial)
            (colorScheme == .dark ? Color(white: 0.08, opacity: 0.82) : Color(white: 0.99, opacity: 0.88))
        }
    }

    private var header: some View {
        HStack(spacing: 7) {
            statusIndicator
            if !buffer.sourceName.isEmpty {
                Text(buffer.sourceName)
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            if let ms = buffer.lookaheadMs, buffer.phase == .listening {
                Text("\(ms) ms")
                    .font(.system(size: 10, weight: .medium, design: .monospaced))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 5)
                    .padding(.vertical, 1)
                    .background(Palette.hover, in: Capsule())
                    .accessibilityLabel("Look-ahead \(ms) milliseconds")
            }
            if buffer.gapCount > 0 {
                Image(systemName: "exclamationmark.circle")
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .help("Audio gap detected (\(buffer.gapCount))")
                    .accessibilityLabel("Audio gap detected")
            }
            Spacer(minLength: 4)
            modeToggle
            HStack(spacing: 3) {
                overlayButton(label: "A−", accessibility: "Decrease caption text size") {
                    actions.onAdjustFontSize(-2)
                }
                .disabled(buffer.fontSize <= CaptionBuffer.minFontSize)
                overlayButton(label: "A+", accessibility: "Increase caption text size") {
                    actions.onAdjustFontSize(2)
                }
                .disabled(buffer.fontSize >= CaptionBuffer.maxFontSize)
            }
            if buffer.phase == .loading || buffer.phase == .listening {
                Button(action: actions.onStop) {
                    Text("Stop")
                        .font(.system(size: 11, weight: .semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Palette.selection, in: RoundedRectangle(cornerRadius: 6))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Stop live captions")
            }
            Button(action: actions.onDismiss) {
                Image(systemName: "xmark")
                    .font(.system(size: 11, weight: .semibold))
                    .frame(width: 22, height: 22)
                    .background(Palette.hover, in: RoundedRectangle(cornerRadius: 6))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Dismiss live captions")
            .help("Stop and clear temporary captions")
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
    }

    private var modeToggle: some View {
        HStack(spacing: 1) {
            ForEach(CaptionDisplayMode.allCases) { mode in
                let selected = buffer.displayMode == mode
                Button {
                    actions.onSetDisplayMode(mode)
                } label: {
                    Text(mode.rawValue)
                        .font(.system(size: 10, weight: selected ? .semibold : .medium))
                        .foregroundStyle(selected ? .primary : .secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(selected ? Palette.selection : .clear, in: RoundedRectangle(cornerRadius: 4))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(mode.rawValue) display mode")
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
        .padding(2)
        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 6))
    }

    private func errorBanner(message: String, recoverable: Bool) -> some View {
        HStack(alignment: .center, spacing: 8) {
            Image(systemName: "exclamationmark.triangle")
                .font(.system(size: 11))
                .foregroundStyle(.primary)
            Text(message)
                .font(.system(size: 11))
                .foregroundStyle(.primary)
                .lineLimit(2)
                .textSelection(.enabled)
            Spacer(minLength: 4)
            if recoverable {
                Button(action: actions.onRetry) {
                    Text("Retry")
                        .font(.system(size: 11, weight: .semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Palette.selection, in: RoundedRectangle(cornerRadius: 6))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Retry live captions on the same audio source")
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .background(Palette.hover)
    }

    private var footer: some View {
        HStack(spacing: 6) {
            if buffer.hasFinalText {
                Button(action: actions.onCopyAll) {
                    Label("Copy all", systemImage: "doc.on.doc")
                        .font(.system(size: 10.5, weight: .medium))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 5))
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Copy all finalized captions")

                Menu {
                    ForEach(CaptionHandoffTarget.allCases) { target in
                        Button(target.rawValue) { actions.onSendTo(target) }
                    }
                } label: {
                    Label("Send to", systemImage: "arrow.up.right.square")
                        .font(.system(size: 10.5, weight: .medium))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 5))
                }
                .menuStyle(.borderlessButton)
                .fixedSize()
                .accessibilityLabel("Send finalized captions to AI destination")

                Button(action: actions.onSave) {
                    Label(buffer.isSaved ? "Saved" : "Save", systemImage: buffer.isSaved ? "checkmark" : "square.and.arrow.down")
                        .font(.system(size: 10.5, weight: .medium))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(Palette.hover, in: RoundedRectangle(cornerRadius: 5))
                }
                .buttonStyle(.plain)
                .disabled(buffer.isSaved)
                .accessibilityLabel("Save finalized captions to Sessions")
            }
            Spacer(minLength: 4)
            if let notice = store.statusNotice {
                Text(notice)
                    .font(.system(size: 10.5, weight: .medium))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            } else if buffer.hasFinalText {
                let suffix = buffer.droppedFinalCount > 0 ? " · Showing latest \(buffer.finals.count) (\(buffer.droppedFinalCount) trimmed)" : ""
                Text((buffer.isSaved ? "Saved to Sessions" : "Temporary · Not saved") + suffix)
                    .font(.system(size: 10))
                    .foregroundStyle(.tertiary)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
    }

    @ViewBuilder private var statusIndicator: some View {
        switch buffer.phase {
        case .idle:
            Label("Stopped", systemImage: "stop.circle")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.secondary)
        case .loading:
            HStack(spacing: 5) {
                ProgressView().controlSize(.mini)
                Text("Loading…")
            }
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(.primary)
        case .listening:
            HStack(spacing: 5) {
                Circle().fill(Color.primary).frame(width: 6, height: 6)
                Text("Listening")
            }
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(.primary)
        case .stopping:
            HStack(spacing: 5) {
                ProgressView().controlSize(.mini)
                Text("Stopping…")
            }
            .font(.system(size: 11, weight: .semibold))
            .foregroundStyle(.secondary)
        case .error:
            Label("Interrupted", systemImage: "exclamationmark.triangle")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.primary)
        }
    }

    private func overlayButton(label: String, accessibility: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 11, weight: .medium))
                .frame(minWidth: 23, minHeight: 20)
                .background(Palette.hover, in: RoundedRectangle(cornerRadius: 5))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibility)
    }

    @ViewBuilder private var content: some View {
        if !buffer.hasText {
            VStack(alignment: .leading, spacing: 4) {
                Text(emptyMessage)
                    .font(.system(size: max(13, buffer.fontSize * 0.72)))
                    .foregroundStyle(.secondary)
                Text("Temporary only · Use Save to keep in Sessions")
                    .font(.system(size: 10))
                    .foregroundStyle(.tertiary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
        } else if buffer.displayMode == .compact {
            compactContent
        } else {
            transcriptContent
        }
    }

    private var compactContent: some View {
        let lines = buffer.compactLines
        return VStack(alignment: .leading, spacing: 4) {
            Spacer(minLength: 0)
            ForEach(lines.finalized) { item in
                Text(item.text)
                    .font(.system(size: buffer.fontSize, weight: .regular))
                    .foregroundStyle(.primary.opacity(lines.partial == nil ? 0.94 : 0.68))
                    .lineSpacing(3)
                    .lineLimit(lines.partial == nil ? 2 : 1)
                    .truncationMode(.head)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if let partial = lines.partial {
                Text(partial.text)
                    .font(.system(size: buffer.fontSize, weight: .medium))
                    .foregroundStyle(.primary)
                    .lineSpacing(3)
                    .lineLimit(2)
                    .truncationMode(.head)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    private var transcriptContent: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(buffer.finals) { item in
                        Text(item.text)
                            .font(.system(size: buffer.fontSize, weight: .regular))
                            .foregroundStyle(.primary.opacity(buffer.partial == nil ? 0.96 : 0.72))
                            .lineSpacing(4)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .id("final-\(item.id)")
                    }
                    if let partial = buffer.partial {
                        Text(partial.text)
                            .font(.system(size: buffer.fontSize, weight: .medium))
                            .foregroundStyle(.primary)
                            .lineSpacing(4)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .id("partial")
                    }
                    Color.clear.frame(height: 1).id("bottom")
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            .onChange(of: buffer.finals.count) { _, _ in
                withAnimation(.easeOut(duration: 0.12)) { proxy.scrollTo("bottom", anchor: .bottom) }
            }
            .onChange(of: buffer.partial?.text) { _, _ in
                proxy.scrollTo("bottom", anchor: .bottom)
            }
        }
    }

    private var emptyMessage: String {
        switch buffer.phase {
        case .loading: "Preparing Typhoon streaming model…"
        case .listening: "Listening for Thai speech…"
        case .stopping: "Finishing remaining audio…"
        case .idle: "Live captions stopped."
        case .error: "No finalized captions captured before interruption."
        }
    }
}

@MainActor
final class CaptionPanelController {
    private var panel: NonActivatingCaptionPanel?
    private let store: LiveCaptionsStore
    private let actions: CaptionOverlayActions

    init(store: LiveCaptionsStore, actions: CaptionOverlayActions) {
        self.store = store
        self.actions = actions
    }

    var isVisible: Bool { panel?.isVisible == true }

    func show() {
        let panel = ensurePanel()
        applyAppearance(to: panel)
        // Show without activating ThaiBridge or stealing focus from the active app.
        panel.orderFrontRegardless()
    }

    func hide() {
        panel?.orderOut(nil)
    }

    func applyAppearance(to target: NSPanel? = nil) {
        guard let panel = target ?? self.panel else { return }
        let choice = BridgePreferences.defaults.string(forKey: "appearance") ?? "System"
        switch choice {
        case "Light": panel.appearance = NSAppearance(named: .aqua)
        case "Dark": panel.appearance = NSAppearance(named: .darkAqua)
        default: panel.appearance = nil
        }
    }

    private func ensurePanel() -> NonActivatingCaptionPanel {
        if let existing = panel { return existing }
        let screenFrame = NSScreen.main?.visibleFrame ?? NSRect(x: 0, y: 0, width: 1280, height: 800)
        let width: CGFloat = min(700, max(440, screenFrame.width * 0.54))
        let height: CGFloat = store.buffer.displayMode == .compact ? 148 : 220
        let x = screenFrame.midX - width / 2
        let y = screenFrame.minY + 48
        let created = NonActivatingCaptionPanel(contentRect: NSRect(x: x, y: y, width: width, height: height))
        let rootView = CaptionOverlayView(store: store, actions: actions)
            .defaultAppStorage(BridgePreferences.defaults)
        created.contentView = NSHostingView(rootView: rootView)
        panel = created
        return created
    }
}
