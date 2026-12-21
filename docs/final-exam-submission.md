# Final exam — online text (copy into OCS)

Fill in the lines marked `<...>` before submitting.

---

App name: VibeCut

Student name: <Surname Name>

APK link (Google Drive): <link, access: "Anyone with the link">

Demo video link: <YouTube unlisted or Google Drive link>

GitHub repository: https://github.com/AskarLA/vibecut

Store link (Google Play / App Store / TestFlight, if published): not published yet

**What problem does the app solve, and for whom? (2–3 sentences)**

Content creators and editors spend hours cutting long podcasts and interviews into vertical clips for TikTok, Reels and Shorts, and powerful mobile editors such as Alight Motion are hard to learn. VibeCut is an Android video editor that combines Alight Motion-level tools with CapCut-level simplicity. Its "Best moments" feature turns one long video into ready vertical shorts with word-by-word subtitles and face-following framing. All AI runs on the phone, so the user's video never leaves the device and the core features work offline.

**Key features (list):**

- Projects: create from the gallery, autosave, "My projects" with thumbnails, rename, duplicate, delete.
- Editor: timeline with frame thumbnails, trim, split, duplicate, delete, undo/redo, project frame formats (9:16, 16:9, 1:1, 4:5, 3:4, 21:9).
- "Best moments" (AI): finds the strongest parts of a long podcast or film and builds vertical shorts. It uses on-device speech recognition (Whisper), face tracking (MediaPipe) and an optional small on-device LLM (Qwen3-0.6B, ONNX Runtime) that rates the moments.
- Face tracker: auto-reframing to 9:16 that follows the speaker, a zoom level choice, a face frame in the preview, layers that follow the face.
- Subtitles: word-by-word shorts-style captions with karaoke highlighting, auto-emoji and translation to 15 languages (ML Kit).
- Keyframes and animation: position, scale, rotation, opacity, graph editor and easing curves, speed ramps (Hero, Montage, Bullet…), beat detection with cutting to the beat.
- Effects and color: GPU effects (glow, motion blur, shake, glitch, 3D tilt and others), transitions, LUTs, color wheels and curves, looks. Preview and export use the same code, so they look the same.
- AI tools on the phone: background removal, text behind a person, AI slow motion (RIFE), depth 3D zoom, voice denoise (RNNoise), vocal/music separation.
- Export: 720p–4K, 24–60 fps, quality and codec (H.264/H.265), estimated file size. Export runs in the background and is saved to Movies/VibeCut.
- Light/dark theme and Russian/English interface; an app icon and an animated splash screen.
- Diagnostics screen: device info, export self-test and the last crash report, which can be copied without a computer.

**Tech stack (state management, backend/API, local storage, packages):**

- Language and UI: Kotlin 2.3, Jetpack Compose (Material 3), minSdk 26, targetSdk 36.
- State management: Compose state (`remember`/`mutableStateOf`), Kotlin coroutines and `StateFlow`. A foreground service keeps exports and model downloads running in the background.
- Video: AndroidX Media3 1.9.2 (ExoPlayer for the preview; Transformer and Effect with custom OpenGL ES shaders for export), MediaCodec and MediaExtractor for frame analysis.
- On-device AI: MediaPipe Tasks Vision (face, pose, segmentation), ONNX Runtime (Whisper, RIFE, Depth Anything, Qwen3-0.6B), ML Kit Translate.
- Backend/API: no own server, by design. Third-party APIs: Pixabay and Pexels (stock B-roll search), ML Kit (downloads translation models), Google Play Billing (PRO subscription) and AdMob (rewarded ads). The code for both is ready; they still need to be set up in Play Console and AdMob.
- Local storage: projects as JSON plus a thumbnail in app storage (`filesDir/projects`), SharedPreferences for settings, a file cache for analysis results (face tracks, masks, transcripts).
- Build: Gradle 9.3, AGP 9.1, R8 minification for the release build.

**Known issues / what is not finished yet:**

- The APK is large (hundreds of MB) because the AI models are bundled so the app works offline. The optional LLM (~630 MB) is downloaded inside the app.
- Analysing a long video (about 1 hour) takes several minutes on a mid-range phone.
- Cropping a horizontal 1080p video to vertical enlarges it about 1.8×, so a low-quality source looks soft. A 1440p or 4K source gives a sharper result.
- Videos saved by YouTube downloaders (fragmented MP4) are converted once into a normal MP4 on first open. This takes extra storage.
- The face and pose neural networks do not run on the Android emulator, so face tracking is tested on real phones.
- The release APK is signed with a test key: it installs on any phone, but it is not the Google Play upload key yet. The app is not published on Google Play; subscriptions and ads use test IDs.
- Next: publish on Google Play, faster analysis of long videos, a sharper upscale for vertical crops, more templates.

**Test account (login + password), if the app needs one:** not needed. The app has no login.

---

## План демо-видео (2–3 мин, не для вставки)

| Время | Что показать |
|---|---|
| 0:00–0:10 | Запуск: заставка, главная, «Мои проекты» |
| 0:10–0:40 | Новый проект из галереи → редактор: таймлайн, обрезка, разрез, отмена |
| 0:40–1:10 | Эффект или переход, ключевые кадры, музыка с битами |
| 1:10–1:50 | «Лучшие моменты»: короткое видео с речью → найденные моменты → «Создать ролики» → шорт с субтитрами и лицом в кадре |
| 1:50–2:30 | Экспорт: настройки, прогресс, готовое видео в галерее |
| 2:30–2:50 | Профиль: тема, язык, «Диагностика»; режим полёта — показать, что всё работает без интернета |

Для «Лучших моментов» в записи берите видео на 3–5 минут: часовое анализируется слишком долго для ролика.
