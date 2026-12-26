import Carbon
import Combine
import Foundation

enum Shortcut: UInt32, CaseIterable, Identifiable {
    case one = 1, five, since, bookmark, show
    var id: UInt32 { rawValue }
    var label: String {
        switch self {
        case .one: "Copy last minute"
        case .five: "Copy last five minutes"
        case .since: "Copy since handoff & open AI"
        case .bookmark: "Add bookmark"
        case .show: "Show or hide window"
        }
    }
    var defaultKey: String {
        switch self {
        case .one: "1"
        case .five: "5"
        case .since: "T"
        case .bookmark: "S"
        case .show: "B"
        }
    }
    var scope: Scope {
        switch self {
        case .one: .one
        case .five: .five
        default: .since
        }
    }
}

@MainActor
final class ShortcutRegistry: ObservableObject {
    @Published var keys: [Shortcut: String] = [:]
    @Published var enabled: Bool
    @Published var warnings: [String] = []
    var onAction: ((Shortcut) -> Void)?
    private let defaults = BridgePreferences.defaults
    private var registered: [EventHotKeyRef] = []
    private var handler: EventHandlerRef?

    init() {
        enabled = defaults.object(forKey: "hotkeysEnabled") as? Bool ?? true
        for action in Shortcut.allCases { keys[action] = defaults.string(forKey: "hotkey.\(action.rawValue)") ?? action.defaultKey }
        var spec = EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed))
        InstallEventHandler(GetApplicationEventTarget(), { _, event, pointer in
            guard let event, let pointer else { return OSStatus(eventNotHandledErr) }
            var id = EventHotKeyID()
            let status = GetEventParameter(event, EventParamName(kEventParamDirectObject),
                                           EventParamType(typeEventHotKeyID), nil, MemoryLayout<EventHotKeyID>.size, nil, &id)
            guard status == noErr, id.signature == 0x54425247, let action = Shortcut(rawValue: id.id) else {
                return OSStatus(eventNotHandledErr)
            }
            let registry = Unmanaged<ShortcutRegistry>.fromOpaque(pointer).takeUnretainedValue()
            DispatchQueue.main.async { registry.onAction?(action) }
            return noErr
        }, 1, &spec, Unmanaged.passUnretained(self).toOpaque(), &handler)
        register()
    }

    deinit {
        registered.forEach { UnregisterEventHotKey($0) }
        if let handler { RemoveEventHandler(handler) }
    }

    func set(_ key: String, for action: Shortcut) {
        let normalized = key.uppercased().trimmingCharacters(in: .whitespacesAndNewlines)
        keys[action] = normalized
        defaults.set(normalized, forKey: "hotkey.\(action.rawValue)")
        register()
    }

    func setEnabled(_ value: Bool) {
        enabled = value
        defaults.set(value, forKey: "hotkeysEnabled")
        register()
    }

    private func register() {
        registered.forEach { UnregisterEventHotKey($0) }
        registered = []
        warnings = []
        guard enabled else { return }
        var used: Set<Int> = []
        for action in Shortcut.allCases {
            guard let key = keys[action], !key.isEmpty else { continue }
            guard let code = Self.keyCodes[key] else {
                warnings.append("\(action.label): enter one letter or digit.")
                continue
            }
            guard used.insert(code).inserted else {
                warnings.append("\(action.label): Option–Shift–\(key) is already assigned.")
                continue
            }
            var reference: EventHotKeyRef?
            let id = EventHotKeyID(signature: 0x54425247, id: action.rawValue)
            let status = RegisterEventHotKey(UInt32(code), UInt32(optionKey | shiftKey), id, GetApplicationEventTarget(), 0, &reference)
            if status == noErr, let reference { registered.append(reference) }
            else { warnings.append("\(action.label): Option–Shift–\(key) is unavailable.") }
        }
    }

    private static let keyCodes = [
        "A": kVK_ANSI_A, "B": kVK_ANSI_B, "C": kVK_ANSI_C, "D": kVK_ANSI_D, "E": kVK_ANSI_E,
        "F": kVK_ANSI_F, "G": kVK_ANSI_G, "H": kVK_ANSI_H, "I": kVK_ANSI_I, "J": kVK_ANSI_J,
        "K": kVK_ANSI_K, "L": kVK_ANSI_L, "M": kVK_ANSI_M, "N": kVK_ANSI_N, "O": kVK_ANSI_O,
        "P": kVK_ANSI_P, "Q": kVK_ANSI_Q, "R": kVK_ANSI_R, "S": kVK_ANSI_S, "T": kVK_ANSI_T,
        "U": kVK_ANSI_U, "V": kVK_ANSI_V, "W": kVK_ANSI_W, "X": kVK_ANSI_X, "Y": kVK_ANSI_Y, "Z": kVK_ANSI_Z,
        "0": kVK_ANSI_0, "1": kVK_ANSI_1, "2": kVK_ANSI_2, "3": kVK_ANSI_3, "4": kVK_ANSI_4,
        "5": kVK_ANSI_5, "6": kVK_ANSI_6, "7": kVK_ANSI_7, "8": kVK_ANSI_8, "9": kVK_ANSI_9
    ]
}

