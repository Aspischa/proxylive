# libbox dependency

CI runs `scripts/fetch-libbox.sh`, which downloads the official
`singbox-libbox/libbox-android` release `1.14.11` and verifies its SHA-256.
The AAR is intentionally not committed. For a local build, run the same script
with GitHub CLI authentication, then run `./gradlew assembleDebug`.

Core version: sing-box 1.14.11. Minimum Android API: 24.
