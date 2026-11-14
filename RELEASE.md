# Выпуск VibeCut в Google Play

## 1. Ключ подписи (один раз)
В PowerShell из корня проекта:
```
.\scripts\create-upload-key.ps1
```
Скрипт спросит пароль и создаст `vibecut-upload.jks` и `keystore.properties`. Оба файла в `.gitignore`:
в git и на GitHub они не попадут. **Сделайте копию ключа и пароля** — без них не выпустить обновление.

Это *ключ загрузки*: Google Play переподписывает приложение своим ключом (Play App Signing),
поэтому потерянный ключ загрузки можно сбросить через поддержку Play Console.

## 2. Сборка
```
./gradlew bundleRelease
```
Файл для Google Play: `app/build/outputs/bundle/release/app-release.aab`.
Карта для расшифровки отчётов о падениях: `app/build/outputs/mapping/release/mapping.txt`
(Play Console подхватывает её из .aab автоматически).

Без ключа релиз подписывается отладочным ключом — так можно проверить сжатую сборку на телефоне
(`./gradlew installRelease`), но Google Play такой файл не примет.

## 3. Перед первой публикацией
- [ ] **Имя пакета** `com.vibecut.app` нельзя поменять после публикации. Проверьте, что оно свободно в Google Play,
      иначе смените `applicationId` в `app/build.gradle.kts` до первой загрузки.
- [ ] **AdMob:** замените тестовые ID на свои — `APPLICATION_ID` в `AndroidManifest.xml` и `TEST_UNIT_ID` в `ads/RewardedAds.kt`.
- [ ] **Подписка:** в Play Console создайте подписку `vibecut_pro` с базовыми планами `week`, `month`, `year`
      (у `year` — бесплатный пробный период).
- [ ] **Политика конфиденциальности** — нужна из-за рекламы и покупок; ссылку указать в Play Console.
- [ ] **Иконка 512×512, графика 1024×500, скриншоты** телефона.
- [ ] **Закрытое тестирование:** для новых личных аккаунтов Google требует его перед выходом в продакшн
      (сейчас — 12 тестировщиков в течение 14 дней; проверьте актуальные условия в Play Console).

## 4. Каждое обновление
Увеличьте `versionCode` (и при желании `versionName`) в `app/build.gradle.kts`, затем `./gradlew bundleRelease`.
