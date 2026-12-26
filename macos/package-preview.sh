#!/bin/bash
set -euo pipefail
src=$(cd "$(dirname "$0")" && pwd)
repo=${THAIBRIDGE_REPO:-$(cd "$src/.." && pwd)}
app="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.3.0-preview.1}/ThaiBridge 0.3.0 Preview 1.app"
release="$repo/artifacts/releases/0.3.0-preview.1"
name=ThaiBridge-0.3.0-preview.1.dmg
volume="ThaiBridge 0.3.0 Preview 1"
if [[ "${1:-}" == personal-0.4 || "${1:-}" == personal-0.4-corrected ]]; then
  volume="ThaiBridge 0.4 Personal Preview"
  app="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.4-personal-preview}/$volume.app"
  release="$repo/artifacts/releases/0.4.0-personal-preview"
  name=ThaiBridge-0.4.0-personal-preview.dmg
fi
if [[ "${1:-}" == personal-0.4-corrected ]]; then
  release="$release/macos-recovery"
  app="$release/ThaiBridge.app"
  name=ThaiBridge-0.4.0-personal-preview-corrected.dmg
  (cd "$release" && shasum -a 256 -c ThaiBridge.app.sha256)
fi
if [[ "${1:-}" == personal-0.5 ]]; then
  volume="ThaiBridge 0.5 Personal Preview"
  app="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.5-personal-preview}/$volume.app"
  release="$repo/artifacts/releases/0.5.0-personal-preview"
  name=ThaiBridge-0.5.0-personal-preview.dmg
fi
if [[ "${1:-}" == public-0.5.1 ]]; then
  volume="ThaiBridge 0.5.1 Preview"
  app="${THAIBRIDGE_MAC_OUTPUT:-$repo/artifacts/macos-0.5.1-public-byom}/$volume.app"
  release="$repo/artifacts/releases/0.5.1-public-byom"
  name=ThaiBridge-0.5.1-macos.dmg
fi
mkdir -p "$release"
[[ ! -e "$release/$name" ]] || { echo "Disk image already exists." >&2; exit 1; }
codesign --verify --deep --strict "$app"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir "$work/staging"
ditto --norsrc --noextattr --noqtn "$app" "$work/staging/${app##*/}"
codesign --verify --deep --strict "$work/staging/${app##*/}"
ln -s /Applications "$work/staging/Applications"
if ! hdiutil create -fs HFS+ -format UDZO -volname "$volume" \
    -srcfolder "$work/staging" "$work/$name"; then
  # Generate HFS+ without a disk device, then wrap it in a checksummed UDIF image.
  hdiutil makehybrid -hfs -hfs-volume-name "$volume" \
    -o "$work/hybrid.dmg" "$work/staging"
  rm -f "$work/$name"
  hdiutil convert "$work/hybrid.dmg" -format UDZO -o "$work/$name"
fi
hdiutil verify "$work/$name"
mv "$work/$name" "$release/$name"
(cd "$release" && shasum -a 256 "$name" > "$name.sha256")
