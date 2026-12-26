#!/bin/bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
repo=${THAIBRIDGE_REPO:-$(cd "$src/.." && pwd)}
app="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.3.0-preview.1}/ThaiBridge 0.3.0 Preview 1.app"
release="$repo/artifacts/releases/0.3.0-preview.1"
name=ThaiBridge-0.3.0-preview.1.dmg
mkdir -p "$release"
[[ ! -e "$release/$name" ]] || { echo "Disk image already exists." >&2; exit 1; }
codesign --verify --strict "$app"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir "$work/staging"
ditto --norsrc --noextattr --noqtn "$app" "$work/staging/${app##*/}"
codesign --verify --strict "$work/staging/${app##*/}"
ln -s /Applications "$work/staging/Applications"
if ! hdiutil create -fs HFS+ -format UDZO -volname "ThaiBridge 0.3.0 Preview 1" \
    -srcfolder "$work/staging" "$work/$name"; then
  # HFS+ image generation without a disk device, for restricted build environments.
  hdiutil makehybrid -hfs -hfs-volume-name "ThaiBridge 0.3.0 Preview 1" \
    -o "$work/$name" "$work/staging"
fi
mv "$work/$name" "$release/$name"
(cd "$release" && shasum -a 256 "$name" > "$name.sha256")
