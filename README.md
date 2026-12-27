# Genzo

Genzo — собственный Android VPN-клиент на Kotlin, Compose Material 3 и sing-box/libbox.
Проект находится в активной стадии реализации. Наличие исходников и успешная сборка не
подтверждают работу туннеля, конкретного сервера или установку подписанного APK на устройство.

## Проверенный статус

CI run `52024035503` успешно выполнил:

- загрузку official `libbox 1.14.11` AAR/sources и проверку SHA-256;
- unit tests;
- `assembleDebug` и upload `genzo-debug-apk` как GitHub Actions artifact;
- `assembleRelease` как unsigned validation build (в том run release APK не публиковался).

Текущая configuration additionally uses the repository signing file, enables APK Signature Schemes
v1, v2 and v3, verifies all three and uploads `genzo-release-apk`; its result is tracked by the latest CI run.

Device VPN tunnel, реальные protocol connections, latency through a server, per-app routing и
установка signed APK ещё не проверены на Android hardware/emulator. GitHub Release **Genzo**
(tag `v1`) опубликован из CI run `52029355420`; signed APK прикреплён к релизу и также доступен
как Actions artifact `genzo-release-apk`.

## Состав исходников

- Russian dark Material 3 UI с нижней навигацией: Главная, Серверы, Источники, Приложения, Настройки.
- Room для profiles, source snapshots, routing lists/rules, app permissions, settings и latency results.
- WorkManager для scheduled/startup source updates; manual updates и сохранение последнего рабочего snapshot.
- URI/JSON import для VLESS, VMess, Shadowsocks, Trojan, Hysteria 2, TUIC, SOCKS и HTTP.
  MRTT/CQST не подменяются другими протоколами и требуют фактической спецификации.
- Extensible custom URI registry (`genzo-json` / `sing-box` и регистрация собственного parser).
- GitHub repository, RAW, subscription and text sources with warnings and atomic updates.
- Latency checks through the core's local mixed proxy, with progress, cancellation and saved results.
- Android `VpnService` + libbox TUN integration, socket protection, statistics and per-app include/exclude lists.
- Domain/IP/CIDR routing rules with priority, validation, deduplication, URL updates and import/export.
- AES-GCM encrypted profile storage and password-based encrypted backup (PBKDF2).

Эти пункты описывают реализованные компоненты исходников, а не подтверждённую device functionality.

## Core pin

`singbox-libbox/libbox-android` release **1.14.11** (sing-box **v1.14.11**), minSdk 24.
`scripts/fetch-libbox.sh` downloads the official AAR and sources JAR and verifies their SHA-256.
The AAR is deliberately not committed. Xray alone is not used because it does not cover TUIC.

## Build

Requirements: JDK 17, Android SDK 35. GitHub CLI is optional when direct release download works.

```bash
bash scripts/fetch-libbox.sh
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

CI (`.github/workflows/ci.yml`) performs the same fetch, unit tests and both APK builds.
The debug and signed release APKs are uploaded as separate GitHub Actions artifacts; neither
artifact is a GitHub Release by itself.

## Release status

Signing uses `signing/genzo-release.p12` and `signing/genzo-release.properties`. These files are
intentionally committed at the user's request; the repository is public, so the key and its
properties must be treated as public. The **Genzo** GitHub Release (tag `v1`) was published from
CI run `52029355420` with the signed APK attached. The release workflow
(`.github/workflows/release.yml`) uses these files and does not require GitHub Actions secrets.
It accepts `v1`, `v2` or `v3` as a separate version label and a positive `versionCode`. CI also
supports manual `publish_release` dispatch, which publishes the verified signed APK under the
release title **Genzo**. The v1/v2/v3 APK signature schemes are all enabled independently of
that label. A real VPN tunnel, protocol connectivity and on-device behavior must be validated
before calling the corresponding features complete.
