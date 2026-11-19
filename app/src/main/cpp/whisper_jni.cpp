// JNI-обёртка над whisper.cpp: init / transcribe / free.
#include <jni.h>
#include <string>
#include <cstring>
#include <vector>
#include <android/log.h>
#include "whisper.h"
#include "ggml-backend.h"

#define TAG "vcwhisper"

namespace {
// Оставляет только корректный UTF-8: токен может разрезать многобайтный символ, а NewStringUTF на таком падает.
std::string clean_utf8(const char *s) {
    std::string r;
    if (!s) return r;
    size_t i = 0, n = strlen(s);
    while (i < n) {
        unsigned char c = (unsigned char) s[i];
        int len = c < 0x80 ? 1 : (c >> 5) == 6 ? 2 : (c >> 4) == 14 ? 3 : 0;
        // 4-байтные (эмодзи) пропускаем: модифицированный UTF-8 в JNI их не принимает.
        bool ok = len > 0 && i + len <= n;
        for (int k = 1; ok && k < len; k++) ok = ((unsigned char) s[i + k] & 0xC0) == 0x80;
        if (ok) { r.append(s + i, len); i += len; } else i++;
    }
    return r;
}

struct ProgressCtx {
    JNIEnv *env;
    jobject cb;
    jmethodID mid;
};

/**
 * Самый быстрый вариант вычислений, который тянет этот процессор. Варианты лежат в APK отдельными .so;
 * ggml сам проверяет набор команд (ggml_backend_score) и не грузит неподходящий — поэтому идём от
 * самого быстрого к базовому и берём первый, что загрузился. Возвращает имя загруженного или "".
 */
std::string preferred; // для замеров: принудительный вариант (WhisperNative.preferBackend)

std::string load_cpu_backend() {
    static std::string loaded;
    static bool done = false;
    if (done) return loaded;
    done = true;
    if (!preferred.empty() && ggml_backend_load(preferred.c_str())) {
        loaded = preferred;
        __android_log_print(ANDROID_LOG_INFO, TAG, "CPU backend (forced): %s", preferred.c_str());
        return loaded;
    }
    static const char *variants[] = {
#if defined(__aarch64__)
        "libggml-cpu-android_armv8.6_1.so",
        "libggml-cpu-android_armv8.2_2.so",
        "libggml-cpu-android_armv8.2_1.so",
        "libggml-cpu-android_armv8.0_1.so",
#else
        "libggml-cpu-sapphirerapids.so",
        "libggml-cpu-icelake.so",
        "libggml-cpu-skylakex.so",
        "libggml-cpu-alderlake.so",
        "libggml-cpu-haswell.so",
        "libggml-cpu-sandybridge.so",
        "libggml-cpu-sse42.so",
        "libggml-cpu-x64.so",
#endif
    };
    for (const char *v : variants) {
        if (ggml_backend_load(v)) {
            loaded = v;
            __android_log_print(ANDROID_LOG_INFO, TAG, "CPU backend: %s", v);
            break;
        }
    }
    if (loaded.empty()) __android_log_print(ANDROID_LOG_ERROR, TAG, "no CPU backend loaded");
    return loaded;
}

void on_progress(struct whisper_context *, struct whisper_state *, int progress, void *user) {
    auto *p = static_cast<ProgressCtx *>(user);
    if (p->cb && p->mid) p->env->CallVoidMethod(p->cb, p->mid, (jint) progress);
}
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_vibecut_app_audio_WhisperNative_init(JNIEnv *env, jobject, jstring path) {
    if (load_cpu_backend().empty()) return 0;
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    return (jlong) (intptr_t) ctx;
}

/** Только для замеров: какой вариант грузить вместо самого быстрого. Вызывать до первого init. */
JNIEXPORT void JNICALL
Java_com_vibecut_app_audio_WhisperNative_preferBackend(JNIEnv *env, jobject, jstring name) {
    const char *n = env->GetStringUTFChars(name, nullptr);
    preferred = n;
    env->ReleaseStringUTFChars(name, n);
}

/** Какой вариант вычислений загружен (для «Диагностики» и тестов). */
JNIEXPORT jstring JNICALL
Java_com_vibecut_app_audio_WhisperNative_backend(JNIEnv *env, jobject) {
    return env->NewStringUTF(load_cpu_backend().c_str());
}

JNIEXPORT void JNICALL
Java_com_vibecut_app_audio_WhisperNative_free(JNIEnv *, jobject, jlong ptr) {
    if (ptr != 0) whisper_free((whisper_context *) (intptr_t) ptr);
}

/**
 * Возвращает плоский массив строк по 5 на слово: [startMs, endMs, noSpeechProb, уверенность 0..1, text, ...].
 * Уверенность — наименьшая вероятность токена слова: по ней в редакторе подсвечиваются слова «под вопросом».
 * language "auto" — Whisper сам определяет язык; translate — перевод речи на английский.
 * onProgress: объект с методом invoke(int) (kotlin (Int)->Unit через интерфейс WhisperNative.Progress).
 * При ошибке возвращает null.
 */
JNIEXPORT jobjectArray JNICALL
Java_com_vibecut_app_audio_WhisperNative_transcribe(JNIEnv *env, jobject, jlong ptr, jfloatArray pcm,
                                                    jstring lang, jboolean translate, jint threads, jint audioCtx, jobject cb) {
    auto *ctx = (whisper_context *) (intptr_t) ptr;
    jclass strCls = env->FindClass("java/lang/String");
    if (!ctx) return nullptr;

    jsize n = env->GetArrayLength(pcm);
    jfloat *data = env->GetFloatArrayElements(pcm, nullptr);
    const char *l = env->GetStringUTFChars(lang, nullptr);
    std::string language(l);
    env->ReleaseStringUTFChars(lang, l);

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_timestamps = false;
    wp.print_special = false;
    wp.translate = translate == JNI_TRUE;
    wp.language = language.c_str();
    wp.n_threads = threads;
    wp.token_timestamps = true;
    wp.max_len = 1;          // по одному слову на сегмент
    wp.split_on_word = true;
    wp.no_context = true;
    wp.single_segment = false;
    wp.suppress_blank = true;
    // Кусок короче 30 с: кодировщик считает только нужную часть окна, а не 30 с тишины (0 = всё окно).
    wp.audio_ctx = audioCtx;

    ProgressCtx pc{env, cb, nullptr};
    if (cb) {
        jclass c = env->GetObjectClass(cb);
        pc.mid = env->GetMethodID(c, "onProgress", "(I)V");
        wp.progress_callback = on_progress;
        wp.progress_callback_user_data = &pc;
    }

    int rc = whisper_full(ctx, wp, data, n);
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    if (rc != 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "whisper_full rc=%d", rc);
        return nullptr;
    }

    int segs = whisper_full_n_segments(ctx);
    jobjectArray out = env->NewObjectArray(segs * 5, strCls, nullptr);
    const whisper_token eot = whisper_token_eot(ctx);
    for (int i = 0; i < segs; i++) {
        // Время в whisper — сотые доли секунды.
        std::string a = std::to_string((long long) whisper_full_get_segment_t0(ctx, i) * 10);
        std::string b = std::to_string((long long) whisper_full_get_segment_t1(ctx, i) * 10);
        std::string ns = std::to_string(whisper_full_get_segment_no_speech_prob(ctx, i));
        // Служебные токены (метки времени, конец текста) идут после eot — их вероятность не про слово.
        float pmin = 1.0f;
        int nt = whisper_full_n_tokens(ctx, i);
        for (int j = 0; j < nt; j++) {
            if (whisper_full_get_token_id(ctx, i, j) >= eot) continue;
            float p = whisper_full_get_token_p(ctx, i, j);
            if (p < pmin) pmin = p;
        }
        std::string pp = std::to_string(pmin);
        const char *t = whisper_full_get_segment_text(ctx, i);
        jstring text = env->NewStringUTF(clean_utf8(t).c_str());
        env->SetObjectArrayElement(out, i * 5, env->NewStringUTF(a.c_str()));
        env->SetObjectArrayElement(out, i * 5 + 1, env->NewStringUTF(b.c_str()));
        env->SetObjectArrayElement(out, i * 5 + 2, env->NewStringUTF(ns.c_str()));
        env->SetObjectArrayElement(out, i * 5 + 3, env->NewStringUTF(pp.c_str()));
        env->SetObjectArrayElement(out, i * 5 + 4, text);
        env->DeleteLocalRef(text);
    }
    return out;
}

}
