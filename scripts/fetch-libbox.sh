#!/usr/bin/env bash
set -euo pipefail

VERSION="1.14.11"
REPO="singbox-libbox/libbox-android"
EXPECTED_AAR="a2b8e49ed9d1ac456dad1f0351fb00b6d0c5fc7472a275838481f21c42c571d2"
EXPECTED_SOURCES="b42e7a8022be0c618dbaaecf7f36f3d45f75619310b0b0759c382975f9f24e7b"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/app/libs"
mkdir -p "$DEST"

if ! command -v gh >/dev/null 2>&1; then
  echo "GitHub CLI (gh) is required to fetch the pinned libbox AAR." >&2
  exit 1
fi

fetch_and_verify() {
  local asset="$1" expected="$2" output="$3"
  if [[ -f "$output" ]] && [[ "$(sha256sum "$output" | cut -d' ' -f1)" == "$expected" ]]; then
    echo "Verified existing $asset"
    return
  fi
  rm -f "$output"
  gh release download "$VERSION" --repo "$REPO" --pattern "$asset" --dir "$DEST"
  local actual
  actual="$(sha256sum "$DEST/$asset" | cut -d' ' -f1)"
  if [[ "$actual" != "$expected" ]]; then
    rm -f "$DEST/$asset"
    echo "SHA-256 mismatch for $asset: expected $expected, got $actual" >&2
    exit 1
  fi
  mv "$DEST/$asset" "$output"
  echo "Verified $asset ($actual)"
}

fetch_and_verify "libbox.aar" "$EXPECTED_AAR" "$DEST/libbox.aar"
fetch_and_verify "libbox-sources.jar" "$EXPECTED_SOURCES" "$DEST/libbox-sources.jar"
