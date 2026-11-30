# VibeCut

Мобильный видеоредактор для эдитов (Android): возможности Alight Motion, простота CapCut.
Один разработчик, без своих серверов: ИИ и анализ звука работают на телефоне. Интернет можно
использовать для сторонних сервисов (например, ML Kit скачивает модели перевода), но базовые функции должны работать без сети.
Макет всех экранов: `docs/mockup.html`. План и статус: `README.md`.

## Стек
- Kotlin 2.3, Jetpack Compose (Material3, compose-bom 2025.10.01), minSdk 26, target/compile 36.
- Media3 1.9.2: exoplayer + ui (превью), transformer + effect (экспорт).
- Gradle 9.3.1, AGP 9.1 (встроенный Kotlin — плагин `kotlin.android` не применять в app).
- JDK для сборки: `JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`.

## Структура `app/src/main/java/com/vibecut/app/`
- `model/` — чистые данные и функции без Android UI: Clip, Track, Music, SpeedCurve, Transform, Keyframes, Shake, TextLayer.
- `audio/` — анализ звука (BeatAnalyzer).
- `export/` — Exporter (Media3 Transformer) и видеоэффекты для экспорта.
- `ui/` — экраны и панели Compose. Цвета только из `VC` в `ui/Theme.kt`.

## Правила кода
- Весь текст в интерфейсе пишется в коде по-русски. Комментарии — на русском, коротко, объясняют «почему».
- Английский: словарь `app/src/main/assets/i18n/en.json` (ключ — русский текст, `${...}` → `{0}`), подставляется в `ui/I18n.kt`
  через обёртку `Text` (не импортировать `material3.Text`). После новых строк: `python scripts/i18n_missing.py` и дописать перевод.
- Тема тёмная/светлая: цвета только из `VC`; поверх видео и тёмных подложек — `VC.OnDark`, лайм для текста и значков — `VC.LimeFg`.
- Время: проектное время (мс от начала проекта) и время клипа (мс от начала куска) не путать;
  кривая скорости переводит одно в другое через `Clip.outOffsetAt` / `Clip.srcOffsetAt`.
- Превью и экспорт должны выглядеть одинаково: одна функция-источник правды на эффект
  (пример: `drawTextLayers` рисует текст и в превью, и в экспорте).
- Media3-классы проверять по настоящим jar перед использованием (javap), не по памяти:
  AAR лежат в `~/.gradle/caches/modules-2/files-2.1/androidx.media3/<модуль>/1.9.2/`.
- Новые панели — в стиле существующих (SpeedPanel, MusicPanel): тёмный фон `VC.Panel`, лаймовая главная кнопка, зоны нажатия ≥ 44dp.

## Команда агентов
Ведущий (основная сессия) планирует, пишет задания, встраивает готовые куски в `EditorScreen.kt`/`Exporter.kt` и принимает работу.
Исполнители — в `.claude/agents/`:
- `android-coder` (Sonnet) — пишет одну фичу в НОВЫХ файлах по заданию; чужие файлы не трогает, Gradle не запускает.
- `android-tester` (Haiku) — собирает, гоняет тесты на эмуляторе, присылает короткий отчёт.
- `code-scout` (Haiku) — только читает: находит, где что лежит, и отвечает коротко.

Правила параллельной работы:
- Два кодера не пишут в один файл. Общие типы (например `Transform`) ведущий создаёт ДО запуска кодеров.
- Сборку запускает только один агент за раз (ведущий или tester), иначе Gradle и эмулятор мешают друг другу.
- Встраивание в `EditorScreen.kt` и `Exporter.kt` делает только ведущий.

## Сборка и проверка
- Сборка: `./gradlew assembleDebug --console=plain` (в Git Bash НЕ ставить `MSYS_NO_PATHCONV=1` для gradlew — ломает classpath).
- Для `adb` в Git Bash, наоборот, нужен `MSYS_NO_PATHCONV=1`, иначе пути `/sdcard/...` портятся.
- adb: `/c/Users/A/AppData/Local/Android/Sdk/platform-tools/adb`, эмулятор: AVD `Medium_Phone_API_37.0`.
- Инструментальные тесты: `./gradlew installDebug installDebugAndroidTest`, затем положить тестовое видео в
  `/sdcard/Android/data/com.vibecut.app/files/vibecut_test.mp4` и запустить
  `adb shell am instrument -w -e class com.vibecut.app.<Тест> com.vibecut.app.test/androidx.test.runner.AndroidJUnitRunner`.
  (`connectedDebugAndroidTest` удаляет приложение вместе с тестовым видео.)
- Эмулятор медленный: запуск приложения 10–20 с, экспорт 8-секундного клипа ~1 мин.
