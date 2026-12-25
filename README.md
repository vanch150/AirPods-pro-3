# LibrePods Pixel

<p align="center">
  <strong>Нативный Android 17 Material 3 Expressive клиент для AirPods Pro 3 на Google Pixel 11 (без root)</strong><br/>
  <em>Pixel 11 (ARMv9.2-A · PAC+BTI · 16 KB ELF) & Universal ARM64 fork of <a href="https://github.com/librepods-org/librepods">librepods-org/librepods</a></em>
</p>

<p align="center">
  <img alt="Android 17 (API 37)" src="https://img.shields.io/badge/Android-17%20(API%2037)-3DDC84?style=flat-square&logo=android&logoColor=white"/>
  <img alt="Material 3 Expressive" src="https://img.shields.io/badge/UI-Material%203%20Expressive-6750A4?style=flat-square"/>
  <img alt="ARMv9.2-A PAC+BTI" src="https://img.shields.io/badge/ABI-ARMv9.2--A%20(PAC%2BBTI)%20%2B%20ARM64-0091BD?style=flat-square"/>
  <img alt="16KB Page Size" src="https://img.shields.io/badge/ELF-16%20KB%20Aligned-1E88E5?style=flat-square"/>
  <img alt="120 Hz Verified" src="https://img.shields.io/badge/120%20Hz-99.85%25%20Smooth%20(P99%208ms)-00C853?style=flat-square"/>
  <img alt="License GPLv3" src="https://img.shields.io/badge/License-GPLv3-blue?style=flat-square"/>
</p>

---

## О проекте

**LibrePods Pixel** (`me.kavishdevar.librepods.pixel`) — специализированный форк открытого проекта [LibrePods](https://github.com/librepods-org/librepods), адаптированный под **Google Pixel 11 (Android 17)** и **AirPods Pro 3** для максимально удобной повседневной работы **без root и без устройств Apple**.

### Что добавлено и переработано в форке
- **Android 17 Material 3 Expressive (MD3E):** динамическая палитра Monet, полная типографика Roboto Flex Expressive (`display` / `headline` / `title` / `body` / `label` + `*Emphasized`), `MotionScheme.expressive()`, сегментированные списки `ListItemDefaults.segmentedShapes`, переключатели с галочкой `✓` и тактильным откликом `ToggleOn`/`ToggleOff`, spring-морфинг кнопок `ButtonDefaults.shapes()`, `LinearWavyProgressIndicator` при зарядке, `LoadingIndicator`, нативные светлая/тёмная стартовые темы без белой вспышки.
- **100% выверенная русская локализация (`665` строк):** естественные формулировки без «машинного» перевода и аккуратные краткие пояснения для всех ключевых функций (включая **«Распознавание разговора»** прямо на главном экране, «Автообнаружение уха», «Пауза при засыпании», «Защита слуха 82 дБА», «Спецвозможности», «Жесты и экран 120 Гц» и др.).
- **7 динамических плиток шторки Android (Quick Settings):** адаптируются под форматы `1×1` и `2×1` на Pixel и добавляются в шторку в одно касание.
- **Быстрая панель управления (`QuickSettingsDialogActivity`):** компактный `ModalBottomSheet` поверх любого экрана с зарядом каждого наушника/кейса, режимами прослушивания, адаптивным ползунком, чипами «Разговор» / «Защита 82 дБ» и быстрыми профилями.
- **Локальный «Поиск AirPods» без iPhone/iCloud:** BLE-радар RSSI («теплее / холоднее») с нарастающей виброотдачей, звуковой маяк в наушники и автоматическое сохранение последней GPS-точки при разрыве Bluetooth.
- **Быстрые профили и автоматизации:** 5 готовых сценариев, авторежим при надевании наушников и переключение режимов для выбранных приложений (YouTube, музыка, карты и т.д.).
- **Две официальные релизные сборки + встроенный ART Baseline Profile:** нативная **ARMv9.2-A (PAC + BTI, 16 KB ELF)** под Pixel 11 и **Universal ARM64** под остальные смартфоны.

---

## Скриншоты (Google Pixel 11 · Android 17)

| Главный экран | Настройки AirPods Pro 3 | Быстрая панель (шторка) | 7 плиток шторки Pixel |
| :---: | :---: | :---: | :---: |
| ![Главный экран](docs/screenshots/01-home.png) | ![Настройки AirPods](docs/screenshots/02-device-settings.png) | ![Быстрая панель](docs/screenshots/03-quick-panel.png) | ![Плитки шторки](docs/screenshots/04-qs-tiles.png) |

| Локальный поиск (BLE-радар) | Профили и автоматизации | Настройки приложения | Сборка ARMv9.2 (Pixel 11) |
| :---: | :---: | :---: | :---: |
| ![Поиск AirPods](docs/screenshots/05-find-airpods.png) | ![Автоматизации](docs/screenshots/06-automations.png) | ![Настройки](docs/screenshots/07-app-settings.png) | ![О сборке](docs/screenshots/08-about-build.png) |

---

## Какую сборку выбрать (ARMv9.2 vs Universal ARM64)

Обе сборки подписываются, выровнены под **16 KB page size** (`zipalign -P 16 4`, `LOAD align 0x4000`) и содержат предкомпилированный **ART Baseline Profile** (`assets/dexopt/baseline.prof`).

| Сборка (APK) | Кому подходит | Набор инструкций (ISA) | Защита (PAC / BTI) | Размер |
| :--- | :--- | :--- | :--- | :---: |
| **`LibrePods-Pixel-...-pixel11-armv9-release.apk`** | **Google Pixel 11** и другие устройства на ARMv9.2-A (Android 15–17) | `armv9.2-a` (`-O3`, нативные флаги clang) | **Включены (`BTI, PAC`)** в `libfluoride_hooks.so` и `libhiddenapi.so` | **10.50 МБ** |
| **`LibrePods-Pixel-...-universal-arm64-release.apk`** | Любые смартфоны на 64-битном ARM64 (Android 13+) | `armv8-a` (универсальный baseline) | Не требуются для совместимости | **10.50 МБ** |

> [!TIP]
> Готовые подписанные APK и контрольные суммы `SHA256SUMS.txt` прикреплены в разделе **[Releases](../../releases)** этого репозитория.

---

## Установка и настройка

1. **Скачайте APK** из последнего [Release](../../releases) (для Pixel 11 выберите файл с суффиксом `pixel11-armv9-release.apk`).
2. **Удалите или остановите оригинальный LibrePods** (`me.kavishdevar.librepods`), если он был установлен ранее — два клиента одновременно конфликтуют за один L2CAP-канал управления AirPods. (LibrePods Pixel также автоматически предупредит баннером, если обнаружит конфликт.)
3. **Установите APK** и выдайте запрошенные разрешения (`Устройства поблизости / Bluetooth`, `Уведомления`; `Геолокация` — только по желанию для сохранения последней точки отключения в «Поиске AirPods»).
4. **Сопрягите AirPods Pro 3** в системном Bluetooth Android — наушники сразу появятся на главном экране.

### Как включить 4-ю кнопку «Выкл.» (без шумоподавления и прозрачности)
По умолчанию Apple скрывает режим «Выкл.», оставляя 3 кнопки («Прозрачность», «Адаптивный», «Шумоподавление»). Чтобы вернуть 4-ю кнопку (например, для экономии заряда в тихом месте):
- Откройте карточку наушников (`eirPods Pro`) → пролистайте вниз → включите **«Режим «Выключено»»**.
- На главном экране, в настройках наушников и в Быстрой панели сразу появятся все **4 кнопки** (`Выкл. · Прозр. · Адапт. · Шумодав`).

---

## 7 динамических плиток шторки Android

Откройте **Инструменты Pixel → Шторка и плитки Pixel** и добавьте нужные плитки одним нажатием:

1. **Режимы AirPods** — показывает иконку активного режима (`1×1`) или режим + заряд Л/П/К (`2×1`), открывает Быструю панель.
2. **Режимы · цикл** — мгновенно переключает режимы по кругу без открытия панели.
3. **Перехват AirPods** — перехват наушников с ПК или другого устройства обратно на Pixel в одно нажатие.
4. **Заряд AirPods** — круговая шкала с цифрами заряда (`1×1`) или детальный заряд Л/П/К (`2×1`, работает даже по BLE).
5. **Разговор** — быстрое включение/выключение «Распознавания разговора».
6. **Защита 82 дБ** — быстрый переключатель лимита громкости EN 352 (82 дБА).
7. **Поиск AirPods** — мгновенный запуск BLE-радара и звукового маяка.

---

## Возможности без root vs с root (Xposed)

| Функция | Без root (Pixel 11 из коробки) | Требует root + Xposed (`Act as Apple device`) |
| :--- | :---: | :---: |
| Шумоподавление / Прозрачность / Адаптивный / Выкл. (4 кнопки) | Да | Да |
| Регулировка силы Адаптивного шумодава | Да | Да |
| Точный заряд Л / П / Кейса + 7 плиток шторки + Быстрая панель | Да | Да |
| Автообнаружение уха, Пауза при засыпании, Защита слуха 82 дБА (EN 352) | Да | Да |
| Распознавание разговора, Персонализированная громкость, Жесты головой | Да | Да |
| Пульс (AirPods Pro 3) + график истории | Да | Да |
| Диктофон с микрофона AirPods, Локальный Поиск (BLE-радар + GPS), Автоматизации | Да | Да |
| Тонкая кастомизация прозрачности, Слуховой аппарат (аудиограмма), Снижение громких звуков | — | Да |
| Автоматический мультипоинт Apple | — (ручной перехват в 1 тап через плитку) | Да |

---

## Производительность (реальные замеры на Pixel 11 · Android 17)

Проведена глубокая оптимизация запуска, рендеринга 120 Гц, памяти и фонового BLE/AACP-стека (подробности в [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)):

| Метрика (Google Pixel 11, 120 Гц) | До оптимизации | После оптимизации | Изменение |
| :--- | :---: | :---: | :---: |
| **Холодный старт (`am start -W`, медиана)** | `178 мс` (лучший `156 мс`) | **`158 мс`** (лучший **`139 мс`**) | **-11.2%** медиана / **-21.9%** пик |
| **Память `TOTAL PSS` (`speed-profile`)** | `129.5 МБ` (`132 633 КБ`) | **`113.0 МБ`** (`115 763 КБ`) | **-16.5 МБ (-12.7%)** |
| **Память `TOTAL RSS`** | `249.8 МБ` (`249 760 КБ`) | **`226.3 МБ`** (`226 320 КБ`) | **-23.4 МБ (-9.4%)** |
| **Прокрутка 120 Гц (`AppleSettingsScreen`, 689 кадров)** | — | **99.85% плавных** (`1` jank / `0` missed vsync) | **P50: `5 мс` · P95: `6 мс` · P99: `8 мс`** |
| **Аварийные падения / ошибки L2CAP `0x85`** | — | **`0` / `0`** | Стабильная работа |

Ключевые оптимизации:
- Удалён `runBlocking(Dispatchers.IO)` из `Application.onCreate()` (синхронный `app_bootstrap_cache` `< 1 мс` + ленивые `database`, `IslandWindow`, `ProximityCardWindow`, `GestureFeedback`).
- Вынесен сырой буфер AACP-пакетов из `AppleState` — фоновые пакеты больше не вызывают рекомпозицию UI.
- Кэширование `SecretKeySpec`, троттлинг BLE-эмиссий, атомарное обновление батареи с проверкой изменений.
- Условные `hazeSource`, `shadow(36.dp)` и рендер предыдущего экрана в `SwipeBack` только во время переходов; замена `ImageBitmap.imageResource` на `painterResource`; `compose-stability.conf`; удаление транзитивного `AppCompat`; встроенный ART **Baseline Profile** (`baseline-prof.txt`).

---

## Сборка из исходников

Требования: **JDK 21**, **Android SDK (API 37)**, **NDK r30**.

```powershell
$env:JAVA_HOME = "C:\Program Files\Microsoft\jdk-21.0.13.103-hotspot"
Set-Location android
.\gradlew.bat :app:testFossPixel11Armv9DebugUnitTest :app:collectReleaseArtifacts --no-daemon
```

Готовые APK сохраняются в папку `release/`. Подробное описание архитектуры модулей см. в [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), историю изменений — в [CHANGELOG.md](CHANGELOG.md).

---

## Благодарности и лицензия

- Оригинальный проект: **[librepods-org/librepods](https://github.com/librepods-org/librepods)** (Kavish Devar и контрибьюторы LibrePods).
- Лицензия: **GNU General Public License v3.0 (GPLv3)** — см. [LICENSE](LICENSE).
