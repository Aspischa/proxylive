#!/usr/bin/env bash
set -euo pipefail

VERSION="1.14.11"
REPO="singbox-libbox/libbox-android"
EXPECTED_AAR="a2b8e49ed9d1ac456dad1f0351fb00b6d0c5fc7472a275838481f21c42c571d2"
EXPECTED_SOURCES="b42e7a8022be0c618dbaaecf7f36f3d45f75619310b0b0759c382975f9f24e7b"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT/app/libs"
mkdir -p "$DEST"

fetch_and_verify() {
  local asset="$1" expected="$2" output="$3"
  if [[ -f "$output" ]] && [[ "$(sha256sum "$output" | cut -d' ' -f1)" == "$expected" ]]; then
    echo "Verified existing $asset"
    return
  fi
  rm -f "$output" "$DEST/$asset"
  local url="https://github.com/$REPO/releases/download/$VERSION/$asset"
  echo "Fetching $asset from the pinned release"
  if ! curl -fL --retry 3 --connect-timeout 20 --max-time 300 -o "$output" "$url"; then
    rm -f "$output"
    echo "Direct download failed; trying GitHub CLI" >&2
    if ! command -v gh >/dev/null 2>&1; then
      echo "::error title=libbox download failed::curl is unavailable and GitHub CLI is not installed" >&2
      return 1
    fi
    if ! gh release download "$VERSION" --repo "$REPO" --pattern "$asset" --dir "$DEST"; then
      echo "::error title=libbox download failed::Both direct download and gh release download failed for $asset" >&2
      return 1
    fi
    mv "$DEST/$asset" "$output"
  fi
  local actual
  actual="$(sha256sum "$output" | cut -d' ' -f1)"
  if [[ "$actual" != "$expected" ]]; then
    rm -f "$output"
    echo "::error title=libbox checksum mismatch::$asset expected $expected, got $actual" >&2
    return 1
  fi
  echo "Verified $asset ($actual)"
}

fetch_and_verify "libbox.aar" "$EXPECTED_AAR" "$DEST/libbox.aar"
fetch_and_verify "libbox-sources.jar" "$EXPECTED_SOURCES" "$DEST/libbox-sources.jar"
