import org.gradle.api.file.ConfigurableFileCollection
import java.io.File
import java.net.URL
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.TaskAction

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Ключ подписи для Google Play лежит ВНЕ git: keystore.properties + файл .jks (см. RELEASE.md).
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val hasUploadKey = keystoreProps.getProperty("storeFile") != null

// Ключи стоков для «Вставок» — строки PIXABAY_KEY=... и/или PEXELS_KEY=... в local.properties, вне git.
// Нет ключа — приложение собирается, а вкладка «Вставки» просит его добавить.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Модели Whisper вшиваются в приложение (assets/whisper/). В git их нет: качаются один раз в build/.
/**
 * Встроенные ИИ-модели: списки — txt-файлы в папке app/models, строка — «<путь в assets> <размер, байт> <URL>».
 * (Путь со звёздочкой в комментарии открыл бы вложенный комментарий Kotlin и спрятал бы весь блок android.)
 * Качаются один раз в build/modelAssets и попадают в assets приложения; в git их нет.
 */
abstract class FetchModels : DefaultTask() {
    @get:InputFiles
    abstract val manifests: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val root = outputDir.get().asFile
        for (line in manifests.files.sortedBy { it.name }.flatMap { it.readLines() }) {
            val l = line.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            val (path, sizeStr, url) = l.split(Regex("""\s+"""), limit = 3)
            val size = sizeStr.toLong()
            val target = root.resolve(path).apply { parentFile.mkdirs() }
            if (target.isFile && target.length() > size * 0.9) continue
            val part = File(target.path + ".part")
            logger.lifecycle("Скачиваю модель $path ...")
            URL(url).openStream().use { i -> part.outputStream().use { o -> i.copyTo(o) } }
            check(part.length() > size * 0.9) { "$path скачан не полностью (${part.length()} байт)" }
            target.delete()
            check(part.renameTo(target)) { "Не удалось переименовать $path" }
        }
    }
}

val fetchModels = tasks.register<FetchModels>("fetchModels") {
    manifests.from(fileTree("models") { include("*.txt") })
    outputDir.set(layout.buildDirectory.dir("modelAssets"))
}

android {
    namespace = "com.vibecut.app"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        buildConfigField("String", "PEXELS_KEY", "\"${localProps.getProperty("PEXELS_KEY", "").trim()}\"")
        buildConfigField("String", "PIXABAY_KEY", "\"${localProps.getProperty("PIXABAY_KEY", "").trim()}\"")
        // Облачные «Идеи для роликов» (Gemini): GEMINI_KEY=... в local.properties. Нет ключа — кнопка скрыта.
        buildConfigField("String", "GEMINI_KEY", "\"${localProps.getProperty("GEMINI_KEY", "").trim()}\"")
        applicationId = "com.vibecut.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            // Release даже для debug: Whisper без оптимизации непригоден.
            // c++_shared: библиотек ggml несколько (варианты под процессоры), им нужна одна общая libc++.
            cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_shared") }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Модели .bin лежат в assets без сжатия: быстрее копируются и не раздуваются.
    // Модели нейросетей храним без сжатия: читаются напрямую и не тратят время на распаковку.
    androidResources { noCompress += listOf("bin", "onnx", "tflite", "task") }

    signingConfigs {
        if (hasUploadKey) create("upload") {
            storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8: убирает неиспользуемый код и ресурсы — приложение меньше и быстрее.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Без своего ключа релиз подписывается отладочным — только для проверки на телефоне.
            // Такой файл Google Play не примет: сначала создайте ключ (RELEASE.md).
            signingConfig = if (hasUploadKey) signingConfigs.getByName("upload") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchModels, FetchModels::outputDir)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.transformer)
    implementation(libs.media3.effect)

    // ИИ на телефоне: MediaPipe — вырезание человека, лицо и тело; ONNX Runtime — RIFE, глубина, разделение трека.
    implementation("com.google.mediapipe:tasks-vision:0.10.21")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    // Перевод субтитров на телефоне: модель языка (~30 МБ) скачивается один раз, дальше без интернета.
    implementation("com.google.mlkit:translate:17.0.3")

    // Подписка PRO и реклама за награду
    implementation(libs.billing.ktx)
    implementation(libs.play.services.ads)

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
