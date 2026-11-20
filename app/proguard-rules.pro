# VibeCut — правила R8 для релиза.
# Media3, Billing и AdMob приносят свои правила сами (consumer rules в их AAR).

# Номера строк в отчётах о падениях из Google Play (имена классов восстанавливает mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# WorkManager (его тянет AdMob) создаёт свою базу Room через отражение: класс *_Impl
# ищется по имени, и R8 без этого правила вырезает его — релиз падал при запуске
# («Failed to create an instance of androidx.work.impl.WorkDatabase»).
-keep class * extends androidx.room.RoomDatabase { <init>(); }

# Нейросети: ONNX Runtime и MediaPipe вызывают свои классы из нативного кода и через отражение —
# R8 не видит этих вызовов и вырезал бы классы (падение при первом же ИИ-эффекте в релизе).
-keep class ai.onnxruntime.** { *; }
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**

# Whisper сообщает прогресс из C++ через метод onProgress — имя должно сохраниться.
-keep interface com.vibecut.app.audio.WhisperNative$Progress { *; }
-keep class * implements com.vibecut.app.audio.WhisperNative$Progress { *; }

# ML Kit (перевод субтитров) находит свои компоненты по имени класса и создаёт их без параметров —
# R8 вырезал эти конструкторы («NoSuchMethodException: ...Registrar.<init>»), и перевод не запускался.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_translate.** { *; }
-dontwarn com.google.mlkit.**
