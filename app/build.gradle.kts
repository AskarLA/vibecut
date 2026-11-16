import java.net.URL
import java.util.Properties
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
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

// Модели Whisper вшиваются в приложение (assets/whisper/). В git их нет: качаются один раз в build/.
abstract class FetchWhisperModels : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val dir = outputDir.get().asFile.resolve("whisper").apply { mkdirs() }
        // имя файла -> ожидаемый размер, байт
        val models = mapOf("ggml-base-q5_1.bin" to 59_700_000L, "ggml-small-q5_1.bin" to 190_000_000L)
        for ((name, size) in models) {
            val target = dir.resolve(name)
            if (target.isFile && target.length() > size * 0.9) continue
            val part = dir.resolve("$name.part")
            logger.lifecycle("Скачиваю $name ...")
            URL("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$name").openStream().use { i ->
                part.outputStream().use { o -> i.copyTo(o) }
            }
            check(part.length() > size * 0.9) { "$name скачан не полностью (${part.length()} байт)" }
            target.delete()
            check(part.renameTo(target)) { "Не удалось переименовать $name" }
        }
    }
}

val fetchWhisperModels = tasks.register<FetchWhisperModels>("fetchWhisperModels") {
    outputDir.set(layout.buildDirectory.dir("whisperAssets"))
    // Не качать повторно, если оба файла на месте.
    outputs.upToDateWhen {
        val d = outputDir.get().asFile.resolve("whisper")
        d.resolve("ggml-base-q5_1.bin").isFile && d.resolve("ggml-small-q5_1.bin").isFile
    }
}

android {
    namespace = "com.vibecut.app"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.vibecut.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            // Release даже для debug: Whisper без оптимизации непригоден.
            cmake { arguments += listOf("-DCMAKE_BUILD_TYPE=Release", "-DANDROID_STL=c++_static") }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Модели .bin лежат в assets без сжатия: быстрее копируются и не раздуваются.
    androidResources { noCompress += "bin" }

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
        variant.sources.assets?.addGeneratedSourceDirectory(fetchWhisperModels, FetchWhisperModels::outputDir)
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

    // Подписка PRO и реклама за награду
    implementation(libs.billing.ktx)
    implementation(libs.play.services.ads)

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
