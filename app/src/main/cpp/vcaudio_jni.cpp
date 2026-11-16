// JNI-обёртка над RNNoise: create / process / free.
#include <jni.h>
#include "rnnoise.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_vibecut_app_audio_DenoiseNative_create(JNIEnv *, jobject) {
    // NULL — встроенные веса из rnnoise_data.c
    return (jlong) rnnoise_create(nullptr);
}

// Обрабатывает count кадров по 480 сэмплов подряд (шкала −32768..32767), на месте.
JNIEXPORT void JNICALL
Java_com_vibecut_app_audio_DenoiseNative_process(JNIEnv *env, jobject, jlong ptr, jfloatArray buf, jint frames) {
    if (!ptr) return;
    jfloat *p = env->GetFloatArrayElements(buf, nullptr);
    if (!p) return;
    int n = rnnoise_get_frame_size();
    for (int i = 0; i < frames; i++) rnnoise_process_frame((DenoiseState *) ptr, p + i * n, p + i * n);
    env->ReleaseFloatArrayElements(buf, p, 0);
}

JNIEXPORT void JNICALL
Java_com_vibecut_app_audio_DenoiseNative_free(JNIEnv *, jobject, jlong ptr) {
    if (ptr) rnnoise_destroy((DenoiseState *) ptr);
}

}
