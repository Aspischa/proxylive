# Live-TG-Proxy

Responsive Russian-language Telegram proxy companion app packaged with Capacitor for Android.

## Run locally

```sh
npm install
npm run build:web
python3 -m http.server 4173 --bind 0.0.0.0
```

Open the local or preview URL. The Android project is in `android/`; build a debug APK with `npm run android:debug` on a machine with JDK 21 and Android SDK installed.

## Features

- Responsive dashboard, saved proxy profiles, and Telegram handoff links.
- Appearance settings: choose a color theme and upload/remove a custom wallpaper independently. The optimized wallpaper stays in local app storage.
- MTProto profile generator: enter the address of your own VPS; the app creates a cryptographically random secret, Telegram link, and Docker launch command for `telegrammessenger/proxy`.
- Generated MTProto secrets are configuration only: the app cannot provision a server or make a proxy live without a VPS, Docker, an open port, and a running MTProxy service.
- Android-only WireGuard VPN routing: import a real `.conf` file for each location, choose installed apps that should use the tunnel, and leave all unselected apps on the normal connection. Android displays its standard VPN consent prompt. Only one Android VPN can run at a time.
- The GitHub catalog fetches public VLESS/VMess/Trojan/Shadowsocks-style URI feeds, deduplicates nodes, and refreshes stale sources every six hours when opened. Only known URI schemes are parsed; source files are never executed. Public nodes are untrusted.
- **Current engine limitation:** GitHub catalogue entries are currently browsable/copyable, but they do not yet start a tunnel. The native runtime in this build is WireGuard-only. Actual per-app routing for VLESS/VMess/Trojan/Clash needs the sing-box/libbox engine integration (GPL-3.0) before those nodes can connect.
- WireGuard profiles are held in Android encrypted shared preferences; browser preview cannot start a VPN. Demo locations are labels only until a real profile is imported.
- Android minimum SDK is 24 because of the WireGuard tunnel library.

## Android APK

The `Build Android APK` GitHub Actions workflow creates an installable debug APK artifact on pushes to the active branch. To publish a GitHub Release, push a version tag such as `v1.2.3`; after a successful build the workflow creates the release and attaches `Live-TG-Proxy-v1.2.3-debug.apk`. The APK is debug-signed for direct installation/testing and is not a Play Store production-signed build. Manual workflow runs and normal branch pushes do not publish a release.
