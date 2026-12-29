# Архитектура PixelPods

Документ описывает внутреннее устройство форка **PixelPods** (`me.kavishdevar.librepods.pixel`) для **Google Pixel 11 (Android 17 / API 37, ARMv9.2-A)**, созданного на базе [librepods-org/librepods](https://github.com/librepods-org/librepods) под лицензией GPLv3.

---

## 1. Модульная структура проекта

```text
android/
├── core/                         # Протоколы Apple, BLE, AACP, ATT, модели AirPods
│   ├── bluetooth/
│   │   ├── aacp/                 # L2CAP-протокол Apple Accessory Control Protocol
│   │   ├── att/                  # GATT/ATT (Hearing Aid, Loud Sound Reduction, Transparency)
│   │   └── ble/                  # Декодер BLE-рекламы Apple (0x004C), IRK/ENC, радар RSSI
│   ├── devices/                  # AppleDevice, AppleState, AirPodsSpecs (Pro 1/2/3, AirPods 2/3/4, Max)
│   └── utils/                    # HeadTracking, PostureTracker, GestureFeedback (lazy SoundPool)
└── app/                          # Android 17 UI (Jetpack Compose + Material 3 Expressive), сервисы, QS, виджеты
    ├── pixel/                    # AirPodsRuntimeHub, PixelPrefsRepository, Smart Presets, Automations
    ├── services/
    │   ├── LibrePodsService.kt   # Единый Foreground Service (Bluetooth + AACP + BLE + шторка)
    │   ├── LibrePodsAccessibilityService.kt # Автопереключение режимов по активному приложению
    │   └── qs/                   # 11 динамических плиток Quick Settings + QsDynamicIconRenderer
    └── presentation/
        ├── activities/           # MainActivity, QuickSettingsDialogActivity (MD3E BottomSheet), WidgetConfig
        ├── components/primitives/# StyledScaffold, StyledList, StyledListItem, StyledToggle, StyledSlider...
        ├── components/map/       # Карта OpenStreetMap: MapTiles (загрузка и кэш), MapCamera, TileMap
        ├── overlays/             # PopupWindow и окна поверх экрана: IslandWindow, CaseCardWindow
        ├── design/               # MaterialExpressiveTheme, MotionScheme.expressive(), RobotoFlexExpressiveTypography
        └── screens/              # DeviceListScreen, AppleSettingsScreen, FindAirPodsScreen, AutomationsScreen, QuickSettingsConfigScreen
```

---

## 2. Протокольный стек: Bluetooth Classic + AACP + BLE

```mermaid
flowchart LR
    AirPods["AirPods Pro 3 (A3063)"] -->|L2CAP PSM 0x1001| AACP["AACPManager"]
    AirPods -->|BLE 0x004C Adv| BLE["BLEManager (IRK/ENC + EMA RSSI)"]
    AACP --> Device["AppleDevice (StateFlow)"]
    BLE --> Device
    Device --> Hub["AirPodsRuntimeHub"]
    Hub --> UI["Compose UI (MD3E 17)"]
    Hub --> QS["7 Quick Settings Tiles"]
    Hub --> Sheet["QuickSettingsDialogActivity"]
    Hub --> Radar["FindAirPodsScreen (BLE Radar)"]
    Hub --> Auto["Automations & Presets"]
```

### Ключевые особенности реализации без root
- **Одиночный канал AACP:** `LibrePodsService` удерживает единственное L2CAP-подключение к наушникам. При обнаружении конфликта с установленным оригинальным `me.kavishdevar.librepods` (который перехватывает L2CAP-сокет и отвечает `0x85`) на главном экране отображается баннер диагностики.
- **BLE-дешифровка и радар (`BLEManager.kt`):**
  - Ключи AES `SecretKeySpec` кэшируются один раз при обновлении списка устройств вместо аллокации на каждый BLE-пакет.
  - Сигнал RSSI сглаживается через экспоненциальное скользящее среднее (EMA), а публикации в Compose `StateFlow` ограничиваются частотой (110 мс в режиме активного радара / 1200 мс в фоне), исключая лишние пробуждения CPU.
  - Все изменения состояния наушников из одного рекламного пакета объединяются в один атомарный `device.updateState(...)` с проверкой неизменности батареи (`hasSameState`).
- **Разделение телеметрии от UI-состояния:** Сырой журнал AACP-пакетов вынесен из `AppleState` в отдельный `AppleDevice.aacpPackets: StateFlow`, который подписывается только на экране `DebugScreen`. Это полностью убирает лишние рекомпозиции всего интерфейса при каждом служебном пакете от наушников.

---

## 3. Архитектура двух сборок: ARMv9.2-A (Pixel 11) и Universal ARM64

Проект использует Android Gradle product flavors `arch`:

| Параметр | `pixel11Armv9` | `universalArm64` |
|---|---|---|
| Имя файла | `PixelPods-v2.0.0-alpha.6-200000006-pixel11-armv9-release.apk` | `PixelPods-v2.0.0-alpha.6-200000006-universal-arm64-release.apk` |
| Целевая ISA (`-march`) | `armv9.2-a` (`-O3`, `-ffunction-sections`, `-fdata-sections`) | `armv8-a` (базовый ARM64) |
| Аппаратная безопасность | **PAC + BTI** (`-mbranch-protection=standard`, секция `.note.gnu.property`: `BTI, PAC`) | Совместимость со всеми ARM64-устройствами (Android 13+) |
| Выравнивание ELF | **16 KB page alignment** (`LOAD align 0x4000`, `zipalign -P 16 4`) | **16 KB page alignment** (`LOAD align 0x4000`, `zipalign -P 16 4`) |
| Нативный код | `libfluoride_hooks.so` и `libhiddenapi.so` (с PAC+BTI) + R8 + ART Baseline Profile | То же с базовым набором инструкций ARMv8-A |

---

## 4. Производительность и оптимизации под 120 Гц

1. **Мгновенный холодный старт:**
   - Из `LibrePodsApplication.onCreate()` удалён блокирующий `runBlocking(Dispatchers.IO)` к Room SQLite. Начальные настройки темы/навигации загружаются синхронно за `< 1 мс` из легковесного `SharedPreferences("app_bootstrap_cache")`, синхронизируемого с Room в фоне.
   - `LibrePodsDatabase`, `IslandWindow`, `CaseCardWindow` и `GestureFeedback` (`SoundPool` + декодирование 3 WAV-файлов) переведены в ленивую инициализацию (`by lazy` / `ensureInitialized`), не затрагивая запуск основного UI.
   - В APK включён ART **Baseline Profile** (`app/src/main/baseline-prof.txt`), предкомпилирующий горячие классы запуска, Compose, BLE и AACP.
2. **Снижение нагрузки на GPU и видеопамять (Graphics PSS):**
   - В `StyledScaffold` `Modifier.hazeSource(hazeState)` подключается в Material-режиме **только** когда пользователь явно включил размытие верхней панели (`blurTopBarInMaterial = true`).
   - Тени `shadow(36.dp)` и обрезка по скруглениям экрана применяются **только** во время активного перехода между экранами (`LocalTransitionProgress != 0f`).
   - В `SwipeBack` предыдущий экран в стеке навигации (`previousEntry.Content()`) не рендерится в фоне, когда жест возврата не активен.
   - Все вызовы `ImageBitmap.imageResource(...)` в Compose заменены на кэшируемый `painterResource(...)` — исключено повторное декодирование PNG на UI-потоке.
3. **Стабильность Compose и R8:**
   - Конфигурация стабильности компилятора Compose (`app/compose-stability.conf`) помечает неизменяемые модели из `:core` и `:app` как стабильные для пропуска рекомпозиций.
   - На экране `FindAirPodsScreen` чтение `bleSightings` изолировано в `RadarSection`, а массивы колец и градиентов вынесены из 120fps `Canvas`.
   - На экране `HeartRateScreen` вычисления `min/avg/max`, `SoftBurst` и `Path`/`Brush` графика кэшируются через `remember` и `Modifier.drawWithCache`.
   - Правила ProGuard/R8 сужены до конкретных сериализуемых классов + добавлено удаление `Log.v` / `Log.d` в релизных сборках.

---

## 5. Дизайн-система: Android 17 Material 3 Expressive (MD3E)

- **SDK и библиотеки:** `compileSdk = 37`, `targetSdk = 37`, `androidx.compose.material3:1.5.0-beta01`, `Navigation 3 (1.2.0)`.
- **Тема и движение:** `MaterialExpressiveTheme` с `MotionScheme.expressive()`, динамическая палитра Monet (`dynamicDarkColorScheme` / `dynamicLightColorScheme`), поддержка pure AMOLED, `values-night/themes.xml` без белой вспышки на старте и полный edge-to-edge во всех Activity.
- **Типографика:** `RobotoFlexExpressiveTypography` покрывает всю шкалу `display*`, `headline*`, `title*`, `body*`, `label*` + `*Emphasized`.
- **Компоненты Android 16/17:**
  - `ListItemDefaults.segmentedShapes(index, count)` + `ListItemDefaults.SegmentedGap` для всех сгруппированных списков.
  - `Switch` с иконкой галочки на ползунке (и крестиком при включённом режиме доступности) + системная тактильная отдача `ToggleOn` / `ToggleOff`.
  - Spring-морфинг кнопок `ButtonDefaults.shapes()` и `IconButtonDefaults.shapes()`.
  - Связанные группы `ToggleButton` (`ButtonGroupDefaults.connected*ButtonShapes()`) с тактильным щелчком `SegmentTick`.
  - `LinearWavyProgressIndicator` при зарядке наушников/кейса в Быстрой панели и `LoadingIndicator` вместо устаревшего спиннера.

---

## 6. Инструменты Pixel (без root)

- **11 динамических плиток шторки (`services/qs/`):** Быстрая панель, Цикл режимов, Перехват на Pixel, Заряд AirPods, Разговор, Защита 82 дБА, Поиск AirPods, Шумодав ⇄ Прозрачность, Пресет, Датчик уха, Пульс. Каждая плитка рендерит динамические иконки/проценты через `QsDynamicIconRenderer` и поддерживает добавление в одно касание через `StatusBarManager.requestAddTileService`.
- **Поиск AirPods (`FindAirPodsScreen`):** карта `TileMap` с последним местом, звук для выбранной стороны, «Рядом» (`FinderRadar`: BLE, «теплее/холоднее») и маршрут. Место сохраняется при разрыве Bluetooth (`ACTION_ACL_DISCONNECTED`) и остаётся на телефоне. Интернет нужен только картинкам карты.
- **Напоминания (`LostAirPods`):** после разрыва связи телефон в течение часа несколько раз сравнивает своё место с последним местом наушников и напоминает, если вы ушли дальше 120 м. Молчит, если оба наушника были в кейсе или место отмечено как тихое.
- **Всплывающие окна (`presentation/overlays/`):** `IslandWindow` берёт размер и место из выреза камеры, `CaseCardWindow` из ширины экрана. Настройка только одна: что показывать (`PopupSettingsScreen`).
- **Профили и автоматизации (`AutomationsScreen`):** 5 быстрых пресетов, авторежим при надевании наушников и переключение режимов для выбранных приложений через `LibrePodsAccessibilityService`.
