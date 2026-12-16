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
- Generated secrets are configuration only: the app cannot provision a server or make the proxy live without a VPS, Docker, open network port, and running MTProxy service. The resulting Telegram link works only after deployment.
- Demo locations and connect metrics are sample UI, not live proxy endpoints. Profile credentials are stored locally on the device/browser.

## Android APK

The `Build Android APK` GitHub Actions workflow creates an installable debug APK artifact on pushes to the active branch. The artifact is named `live-tg-proxy-debug-apk`.
