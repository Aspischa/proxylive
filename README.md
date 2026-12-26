# Genzo

Genzo — собственный Android VPN-клиент на Kotlin, Compose Material 3 и sing-box/libbox.
Projekt пока находится в активной стадии реализации; отсутствие device-tunnel или release
не помечается как завершённая функция.

## Текущий состав

-Russian dark Material 3 UI с нижней навигацией: Главная, Серверы, Источники, Приложения, Настройки.
- Room для profiles, source snapshots, routing lists/rules, app permissions, settings и latency results.
- WorkManager для scheduled/startup source updates; manual updates и сохранение последнего рабочего snapshot.
- URI/JSON import для VLESS, VMess, Shadowsocks, Trojan, Hysteria 2, TUIC, SOCKS и HTTP.
  MRTT/CQST не подменяются другими протоколами и требуют фактической спецификации.
- Extensible custom URI registry (`genzo-json` / `sing-box` и регистрация собственного parser).
- GitHub repository, RAW, subscription and text sources with warnings and atomic updates.
- Latency checks through the core's real local mixed proxy, with progress, cancellation and saved results.
- Android `VpnService` + libbox TUN integration, socket protection, statistics and per-app include/exclude lists.
- Domain/IP/CIDR routing rules with priority, validation, deduplication, URL updates and import/export.
- AES-GCM encrypted profile storage and password-based encrypted backup (PBKDF2).

## Core pin

`singbox-libbox/libbox-android` release **1.14.11** (sing-box **v1.14.11**), minSdk 24.
`scripts/fetch-libbox.sh` downloads the official AAR and sources JAR and verifies their SHA-256.
The AAR is deliberately not committed. Xray alone is not used because it does not cover TUIC.

## Build

Requirements: JDK 17, Android SDK 35, GitHub CLI for fetching libbox.

```bash
bash scripts/fetch-libbox.sh
./gradlew testDebugUnitTest assembleDebug
```

CI (`.github/workflows/ci.yml`) performs the same fetch, unit tests and debug APK build.
The debug APK is uploaded as a GitHub Actions artifact.

## Release status

No signed APK or GitHub Release has been published by this change yet. The release workflow
is intentionally gated on repository signing secrets:

- `GENZO_KEYSTORE_BASE64`
- `GENZO_KEYSTORE_PASSWORD`
- `GENZO_KEY_ALIAS`
- `GENZO_KEY_PASSWORD`

The requested **v1 / v2 / v3** label mapping still needs an explicit release decision. The
workflow accepts one of those labels and a monotonically increasing `versionCode`; it never
publishes an unsigned APK. A real VPN tunnel, protocol connectivity and on-device behavior
must be validated on Android hardware/emulator before calling the corresponding features complete.
