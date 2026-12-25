# Changelog — LibrePods Pixel

Все значимые изменения форка **LibrePods Pixel** фиксируются в этом файле.
Формат основан на [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/).

---

## [v2.0.0-alpha.4-pixel.1] — 2026-12-26

Первый полноценный релиз форка **LibrePods Pixel** для **Google Pixel 11 (Android 17 / API 37)** и **AirPods Pro 3**, основанный на `librepods-org/librepods` (`2.0.0-alpha.4`).

### Добавлено (Added)
- **Две оптимизированные релизные сборки (flavor dimension `arch`):**
  - `pixel11Armv9`: сборка под `ARMv9.2-A` с аппаратной защитой **PAC + BTI** (`-mbranch-protection=standard`) и **16 KB ELF** выравниванием (`LOAD align 0x4000`, `zipalign -P 16 4`).
  - `universalArm64`: универсальная 64-битная сборка для всех Android 13+ устройств (16 KB ELF).
- **7 динамических плиток шторки Android (`Quick Settings`):**
  - *Режимы AirPods*, *Режимы · цикл*, *Перехват AirPods*, *Заряд AirPods*, *Разговор*, *Защита 82 дБ*, *Поиск AirPods* с динамическим рендерингом иконок (`1×1` и `2×1`) и добавлением в 1 тап через `StatusBarManager.requestAddTileService`.
- **Быстрая панель управления (`QuickSettingsDialogActivity`):** MD3E `ModalBottomSheet` с зарядом каждого наушника и кейса (`LinearWavyProgressIndicator` при зарядке), переключением 3/4 режимов, ползунком адаптивности, чипами «Разговор» / «Защита 82 дБ» и пресетами.
- **Локальный «Поиск AirPods» (без iPhone/iCloud):** BLE-радар RSSI («теплее / холоднее») с нарастающей виброотдачей, звуковой маяк в наушники и локальное сохранение GPS-точки последнего отключения Bluetooth.
- **Быстрые профили и автоматизации (`AutomationsScreen`):** 5 готовых профилей, авторежим при надевании наушников и автопереключение режимов по активному приложению (`LibrePodsAccessibilityService`).
- **4-кнопочный режим прослушивания («Выкл.»):** полная поддержка переключения «Выкл. / Прозрачность / Адаптивный / Шумоподавление» в интерфейсе и в Быстрой панели при активации «Режима «Выключено»».
- **Аккуратные русские пояснения ко всем неочевидным настройкам:** добавлены краткие описания для *«Распознавания разговора»* на главном экране, *«Пульса»*, *«Автообнаружения уха»*, *«Настройки автоперехвата»*, *«Паузы при засыпании»*, *«Защиты слуха»*, *«Слухового аппарата»*, *«Эквалайзера»*, *«Спецвозможностей»*, *«Всплывающих окон»*, *«Контроля осанки»*, *«Жестов и экрана 120 Гц»*, *«Размытия верхней панели»* и *«Автоматического микрофона»*.
- **Диагностика конфликта L2CAP:** автоматический баннер на главном экране, если параллельно запущенный оригинальный `me.kavishdevar.librepods` перехватывает канал AirPods.
- **ART Baseline Profile (`baseline-prof.txt`)** и конфигурация стабильности Compose (`compose-stability.conf`).

### Изменено и улучшено (Changed & Upgraded)
- **Android 17 Material 3 Expressive (`material3:1.5.0-beta01`, SDK 37):**
  - Добавлены 6 отсутствующих стилей `headlineSmall/Medium/Large` + `*Emphasized` в `RobotoFlexExpressiveTypography`.
  - Унифицированы заголовки секций (`labelLargeEmphasized`), `ListItemDefaults.segmentedShapes` + `SegmentedGap`, `Switch` с иконкой галочки `✓` и тактильным откликом `ToggleOn`/`ToggleOff`.
  - Включён spring-морфинг кнопок `ButtonDefaults.shapes()` и `IconButtonDefaults.shapes()`, связанные группы `ToggleButton` в правилах приложений, `LoadingIndicator` вместо `CircularProgressIndicator`, и тактильный щелчок `SegmentTick` при переключении режимов и на точках привязки слайдеров.
  - Исправлен баг веса шрифта в `StyledListItem` (строки с подзаголовком теперь визуально идентичны соседним), убраны конфликтующие внешние клипы в Material-режиме и кликабельный контейнер вокруг `StyledSlider`.
  - Настроены нативные светлая и тёмная темы (`values/themes.xml` и `values-night/themes.xml`) без зависимости от `AppCompat` и без белой вспышки при холодном старте на тёмной теме, плюс синхронизация системных панелей edge-to-edge во всех Activity.
  - Обновлены экраны: каталог 7 плиток собран в единый сегментированный список, `AppSettingsScreen` сгруппирован в секцию «Интерфейс», кнопка «Отключить» оформлена как error-tonal CTA, в `RecordingScreen` вместо сырого UUID отображается размер WAV-файла и добавлено пустое состояние, в `VersionInfoScreen` добавлены понятные названия версий, в `TransparencySettingsScreen` убраны жёсткие цвета iOS в Material-режиме.
- **Полная русская локализация (`665` строк):** выверены все переводы, исправлены перепутанные подписи «Быстрее / Быстрее всего» в настройках удержания ножки и сокращены 10 излишне длинных описаний.

### Оптимизировано (Performance)
- **Холодный старт (Pixel 11):** медиана снижена с `178 мс` до **`158 мс`** (лучший запуск **`139 мс`**, -21.9% от старой медианы) за счёт удаления `runBlocking(Dispatchers.IO)` из `Application.onCreate()`, синхронного `app_bootstrap_cache` (`< 1 мс`), ленивой инициализации `LibrePodsDatabase`, `IslandWindow`, `ProximityCardWindow`, `GestureFeedback` (`SoundPool`), удаления `AppCompat` и встроенного ART Baseline Profile.
- **Память (`TOTAL PSS` / `RSS`):** снижена с `129.5 МБ` до **`113.0 МБ`** (`-16.5 МБ`, `-12.7%` PSS; `-23.4 МБ` RSS).
- **120 Гц рендеринг (`AppleSettingsScreen`, 689 кадров активной прокрутки):** **99.85% плавных кадров** (`1` jank, `0` пропущенных Vsync, **P50 `5 мс` · P95 `6 мс` · P99 `8 мс`**).
- **Протокол и рекомпозиции:**
  - Сырой журнал `aacpPackets` вынесен из `AppleState` в отдельный `StateFlow` (только для `DebugScreen`).
  - В `BLEManager` кэшируются `SecretKeySpec`, троттлятся публикации RSSI-радара и объединяются обновления батареи без лишних эмиссий.
  - В `StyledScaffold` `hazeSource` и `shadow(36.dp)` подключаются только при активном размытии/переходе; в `SwipeBack` фоновый экран не рисуется в покое; `ImageBitmap.imageResource` заменён на `painterResource`; в `FindAirPodsScreen` чтение BLE-сигналов изолировано в `RadarSection`.
  - Сужены правила R8/ProGuard и добавлено вырезание `Log.v` / `Log.d` в релизе.

### Исправлено (Fixed)
- Исправлена ошибка `ReleaseNotesScreen`, где вложенная `LibrePodsTheme` сбрасывала пользовательскую тему/AMOLED и вела на битую ссылку тега.
- Исправлено обрезание текста при прокрутке на `PrivacyPolicyPage` (`.clip(RoundedCornerShape(36.dp))`).
- Исправлен сброс позиции ползунка в `0f` при отмене жеста (`onDragCancel`) в Apple-режиме `NoiseControlSettings`.
- Исправлено игнорирование `modifier` в `StyledIconButton` (Material-режим).
