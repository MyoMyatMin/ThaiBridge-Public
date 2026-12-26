#!/bin/bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Compile CaptionState + NonActivatingCaptionPanel with a tiny Palette/preferences shim
# to avoid @main conflict with Thaibridge.swift.
cat > "$tmp/PaletteShim.swift" <<'EOF'
import AppKit
import SwiftUI
enum BridgePreferences { static let defaults = UserDefaults(suiteName: "org.thaibridge.macos.tests") ?? .standard }
enum Palette {
    static let border = Color.primary.opacity(0.11)
    static let selection = Color.primary.opacity(0.10)
    static let hover = Color.primary.opacity(0.055)
}
EOF
xcrun swiftc -swift-version 5 -target arm64-apple-macos15.0 -module-cache-path "$tmp/modules" \
  "$tmp/PaletteShim.swift" "$src/Sources/CaptionState.swift" "$src/Sources/CaptionPanel.swift" \
  "$src/Tests/CaptionStateTests.swift" -o "$tmp/caption-tests"
"$tmp/caption-tests"
