# Genzo

Genzo — собственный Android VPN-клиент на Kotlin, Compose Material 3 и sing-box/libbox.
Проект находится в активной стадии реализации. Наличие исходников и успешная сборка не
подтверждают работу туннеля, конкретного сервера или установку подписанного APK на устройство.

## Проверенный статус

CI run `52104930131` успешно выполнил:

- загрузку official `libbox 1.14.11` AAR/sources и проверку SHA-256;
- unit tests, включая разбор GitHub-ссылок;
- `assembleDebug` и `assembleRelease`;
- проверку APK Signature Schemes v1, v2 и v3, versionName/versionCode и upload signed/debug artifacts.

Device VPN tunnel, реальные protocol connections, latency через сервер, per-app routing и
установка signed APK ещё не проверены на Android hardware/emulator. GitHub Release **Genzo**
(tag `v6`, `versionCode=6`) опубликован из CI run `52104930131`; релизы `v1`, `v2`, `v3`, `v4` и `v5` сохранены.
Текущие изменения опубликованы в релизе `v6`; signed APK также доступен как artifact
`genzo-release-apk` из этого CI run.

## Состав исходников

- Russian dark Material 3 UI с прокручиваемой нижней навигацией: Главная, Серверы, Источники,
  «Скачать из GitHub», Приложения и Настройки.
- GitHub downloader accepts public repository, blob and RAW URLs, downloads independent text
  documents and imports supported profiles without executing repository code.
- Room для profiles, source snapshots, routing lists/rules, app permissions, settings и latency results.
- Пользовательский фон выбирается из галереи, сохраняется в Room (миграция 1 → 2) и не отправляется
  на сервер; изображение декодируется с уменьшением размера.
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
properties must be treated as public. The **Genzo** GitHub Release (tag `v6`) was published from
CI run `52104930131` with the signed APK attached; the previous `v1`, `v2`, `v3`, `v4` and `v5` releases remain available.
The release workflow (`.github/workflows/release.yml`) uses these files and does not require
GitHub Actions secrets. It accepts `v1`, `v2`, `v3`, `v4`, `v5` or `v6` as a separate version label and a positive
`versionCode`. CI also supports manual `publish_release` dispatch, which builds the requested
Android version and publishes the verified signed APK under the release title **Genzo**.
The v1/v2/v3 APK signature schemes are all enabled independently of that label. A real VPN tunnel,
protocol connectivity and on-device behavior must be validated before calling the corresponding
features complete.

## Исправления sing-box и источников (в релизе v6)

- Конфигурация sing-box 1.14 использует современные TUN, DNS и route-action поля вместо
  deprecated special outbounds; это устраняет известную ошибку `decode config` при генерации.
- Parser явно обрабатывает raw/TCP и gRPC, а неподдерживаемые `xhttp` и неизвестные транспорты
  отклоняются без молчаливой подмены протокола.
- Добавлена загрузка публичных subscription-источников, опубликованных oweng; существующий
  `igareck` source сохранён. Неполные строки импорта пропускаются с предупреждением.
- Device VPN tunnel, real protocol connections, latency, routing и установка APK всё ещё требуют
  проверки на Android hardware/emulator.

## Изменения источника и интерфейса (в релизе v4)

- Добавлен `https://github.com/igareck/vpn-configs-for-russia` один раз как включённый GitHub-источник
  с интервалом 60 минут. Существующие WorkManager обновления по расписанию, при запуске и вручную
  могут его обновлять. Из большого репозитория выбираются поддерживаемые файлы конфигураций;
  routing-списки не импортируются.
- Убраны экран и вкладка «Маршрутизация» только из интерфейса. Сохранённые Room-правила и backend
  functionality остались без изменений.
- **Приложения** используют LazyColumn, поиск по названию/package name, иконки PackageManager
  и сортировку выбранных приложений сверху.
- В нижнюю навигацию добавлен inset жестов, снизу контента — 24 dp. Кнопки получили явные отступы
  без изменения порядка вкладок.
- Device VPN, подключение по протоколам, маршрутизация, установка APK и работа GitHub/фона
  на устройстве остаются непроверенными.

## Экран «Серверы» и общий пинг (в релизе v5)

- Экран серверов использует LazyColumn для больших импортированных списков; сортировка кэшируется
  при обновлениях прогресса, чтобы не пересоздавать весь список.
- Добавлены карточка источников с реальными счётчиками и индикатором обновления, скруглённые
  строки серверов, иконки протоколов и меню действий для каждого профиля.
- Кнопка **«Пинг»** запускает общую проверку задержки всех профилей с прогрессом и отменой.
  Ошибка одного сервера записывается как неудачный результат, после чего проверка продолжается.
- Device-проверка нового интерфейса и реальных latency-результатов остаётся необходимой.

## Исправление зависания и пустого GitHub-импорта (в релизе v4)

- UI-действия, разбор/шифрование профилей, Room- и файловые операции, latency-тесты и очистка
  service переведены на фоновые dispatcher'ы; main-potок больше не блокируется этими операциями.
- Android Keystore-ключ кэшируется в памяти repository, поэтому массовый импорт не открывает
  Keystore заново для каждого профиля; сам ключ по-прежнему хранится в Android Keystore.
- Обновления источников сериализованы, повторные нажатия latency/settings не теряют состояния,
  а незавершённый первый импорт GitHub повторяется при следующем запуске.
- При ошибке RAW-загрузки используется GitHub API. Parser также принимает неэкранированные пробелы
  и пунктуацию в названиях профилей, чтобы такие строки не пропадали.
- CI run `52085934598` прошёл успешно; signed APK опубликован в релизе `v4` и доступен как artifact
  `genzo-release-apk`. Device-проверка остаётся необходимой.
