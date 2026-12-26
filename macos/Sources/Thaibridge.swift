import AppKit
import ScreenCaptureKit
import SwiftUI

// The preview has its own recording permission and uses the original app’s preferences.
enum BridgePreferences {
    static let defaults = UserDefaults(suiteName: "org.thaibridge.macos") ?? .standard
}

@main
struct ThaiBridgeApp: App {
    @NSApplicationDelegateAdaptor(BridgeDelegate.self) private var delegate
    @StateObject private var model = AppModel()
    @StateObject private var shortcuts = ShortcutRegistry()
    @AppStorage("appearance", store: BridgePreferences.defaults) private var appearance = "System"

    init() {
        if CommandLine.arguments.dropFirst().first == "--smoke" {
            exit(runSmoke(Array(CommandLine.arguments.dropFirst(2))))
        }
    }

    var body: some Scene {
        WindowGroup {
            Dashboard(model: model, shortcuts: shortcuts)
                .defaultAppStorage(BridgePreferences.defaults)
                .preferredColorScheme(appearance == "Light" ? .light : appearance == "Dark" ? .dark : nil)
                .frame(minWidth: 690, minHeight: 495)
                .onAppear {
                    shortcuts.onAction = { [weak model] in model?.shortcut($0) }
                    delegate.model = model
                    #if THAIBRIDGE_STREAMING
                    model.captions.refreshAppearance()
                    #endif
                }
                .onChange(of: appearance) { _, _ in
                    #if THAIBRIDGE_STREAMING
                    model.captions.refreshAppearance()
                    #endif
                }
        }
        .defaultSize(width: 1120, height: 750)
        .commands {
            CommandGroup(replacing: .newItem) {}
            CommandMenu("Session") {
                Button("Start Recording") { Task { await model.start() } }
                    .disabled(model.activeID != nil || model.isBusy || model.selectedSource == nil)
                Button("Pause") { Task { await model.pause() } }.disabled(model.active?.status != .recording)
                Button("Resume") { Task { await model.resume() } }.disabled(model.active?.status != .paused)
                Button("Stop") { Task { await model.stop() } }.disabled(model.activeID == nil)
                #if THAIBRIDGE_STREAMING
                Divider()
                Button("Live Captions") { model.startLiveCaptions() }
                    .disabled(model.activeID != nil || model.isBusy || model.selectedSource == nil || model.captions.isRunning)
                Button("Stop Live Captions") { model.captions.stop() }
                    .disabled(!model.captions.isRunning)
                #endif
                Divider()
                Button("Add Bookmark") { model.bookmark() }.disabled(model.activeID == nil)
                Button("Show ThaiBridge") { NSApp.activate(ignoringOtherApps: true); NSApp.windows.first?.makeKeyAndOrderFront(nil) }
            }
        }
    }
}

@MainActor
final class BridgeDelegate: NSObject, NSApplicationDelegate {
    weak var model: AppModel?
    func applicationShouldTerminate(_ sender: NSApplication) -> NSApplication.TerminateReply {
        let done = model?.requestQuit { sender.reply(toApplicationShouldTerminate: true) } ?? true
        return done ? .terminateNow : .terminateLater
    }
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows visible: Bool) -> Bool {
        if !visible { sender.windows.first?.makeKeyAndOrderFront(nil) }
        return true
    }
}

enum Page: String, CaseIterable, Identifiable {
    case home = "Home", recording = "Recording", sessions = "Sessions", models = "Models", settings = "Settings"
    var id: Self { self }
    var icon: String {
        switch self {
        case .home: "house"
        case .recording: "waveform"
        case .sessions: "text.page"
        case .models: "cpu"
        case .settings: "gearshape"
        }
    }
}

