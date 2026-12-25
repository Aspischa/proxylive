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
- Android sing-box/libbox VPN runtime is integrated for VLESS, VMess, Trojan, Shadowsocks, Hysteria2, and TUIC nodes from URI links, simple Clash YAML `proxies:` lists, or sing-box JSON outbounds. Choose apps in Routing, then tap a compatible catalog node's connect button; selected apps use the tunnel and the rest stay direct.
- The catalog downloads/refreshes each GitHub or custom HTTPS subscription into the node list and replaces each source's previous snapshot on successful updates. It also imports local `.txt`, `.yaml`/`.yml`, and `.json` files. Android fetches natively to avoid WebView CORS restrictions.
- On Android, the catalog download does not run reachability probes. The user can explicitly refresh ping; TCP nodes are tested with two connection attempts and endpoints that do not answer are removed. Hysteria2/TUIC use UDP and are marked untested rather than incorrectly removed by a TCP-only check. A reachable TCP port does not prove that proxy authentication or protocol handshake succeeds.
- Subscription content is treated as untrusted data; only recognized proxy fields are imported.
- sing-box and WireGuard profile secrets are stored in Android encrypted shared preferences. Browser preview cannot start a VPN. Demo locations are labels only until a real profile is imported.
- sing-box/libbox is GPL-3.0. This project and APK source are distributed under GPL-3.0; third-party license text and notices are included in the APK assets. Every automatic APK release also attaches the exact Live-TG-Proxy source archive; the bundled sing-box source is linked in the release notes and license notice.
- Android minimum SDK is 24 for WireGuard and sing-box. The downloadable APK currently targets arm64-v8a to keep its file size manageable.
- Notifications tab (`Оповещения` in the menu and the bell in the top bar): a persistent on-device journal of errors and important events (`proxylive-notifications-v1` in localStorage, max 200 entries). This replaces the old single green toast (2.5 s), which made sing-box failures such as `SB-021 · Создание объекта параметров libbox` disappear unseen. Every failure now lands in the journal first — with SB code and libbox phase parsed from the native status (e.g. `SB-ERR at SB-021`), time, source and details — and only then is duplicated as a sticky error toast (red ✕) with an «Оповещения →» button that opens the tab at that entry. The tab has unread badges (menu + bell), severity/code search and filters, mark-all-read, clear-read, per-entry details/code copy/delete, repeat collapsing for identical errors within a minute, and a one-tap diagnostic report for the developer. sing-box/WireGuard connect/disconnect, profile import, installed-apps list, catalog refresh/ping and unhandled JS errors all report through `notifyUser()`/`reportError()` (`window.ProxyliveNotifications`); proxy secrets and config contents are never written to the journal. Note: the journal records failures — it does not by itself fix why libbox can hang at a phase; the copied report is what to send for that diagnosis.

## Android APK

The `Build Android APK` GitHub Actions workflow builds a **release-signed** APK on pushes to the active branch and on manual runs. After every successful build it also creates a uniquely numbered GitHub Release (`build-<run number>`) with `Live-TG-Proxy-build-<run number>-release.apk` attached.

Signing: `signing/proxylive-release.p12` (PKCS12, RSA-3072, alias `proxylive-release`) is committed **password-encrypted** — safe to keep in this public repo. The password lives only in the `RELEASE_KEYSTORE_PASSWORD` repository secret (Settings → Secrets and variables → Actions); it is never committed and is not in the published source archives (the workflow excludes the keystore from `git archive`). `android/app/build.gradle` reads `RELEASE_STORE_FILE`/`RELEASE_STORE_PASSWORD`/`RELEASE_KEY_ALIAS`/`RELEASE_KEY_PASSWORD` from the environment and enables APK Signature Schemes **V1+V2+V3**; CI verifies all three with `apksigner` before publishing. Every signed build uses the same key, so new builds install as updates over previous signed builds. The first signed build does **not** update over older debug-signed builds (`build-53` and earlier) — uninstall the old app once. Keep an offline backup of the keystore and its password (see `signing/proxylive-signing.txt` in the workspace that generated it; that file is git-ignored): losing them means no future build can update installed copies.
