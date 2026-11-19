package com.vibecut.app.audio

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Перевод субтитров через Google ML Kit: перевод идёт на телефоне, интернет нужен только один раз —
 * скачать модель языка (~30 МБ на язык). Качество — как у офлайн-переводчика Google: смысл передаёт, но
 * шутки и сленг лучше проверить глазами.
 */
object SubtitleTranslate {
    /** Языки для выбора: код BCP-47 и название. ML Kit знает около 60 языков; здесь самые нужные. */
    val LANGS = listOf(
        "ru" to "Русский", "en" to "English", "uk" to "Українська", "es" to "Español", "de" to "Deutsch",
        "fr" to "Français", "it" to "Italiano", "pt" to "Português", "tr" to "Türkçe", "pl" to "Polski",
        "ar" to "العربية", "hi" to "हिन्दी", "ja" to "日本語", "ko" to "한국어", "zh" to "中文",
    )

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }

    /**
     * Переводит тексты по порядку. onProgress: 0..0,2 — скачивание модели, дальше — перевод фраз.
     * Пустые строки остаются пустыми.
     */
    suspend fun translate(texts: List<String>, from: String, to: String, onProgress: (Float) -> Unit): List<String> {
        val src = TranslateLanguage.fromLanguageTag(from) ?: error("Язык «$from» не поддерживается")
        val dst = TranslateLanguage.fromLanguageTag(to) ?: error("Язык «$to» не поддерживается")
        if (src == dst) return texts
        val t = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
        try {
            onProgress(0f)
            // Модель качается и по мобильной сети: она небольшая, а без неё перевод не начнётся.
            t.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
            onProgress(0.2f)
            return texts.mapIndexed { i, s ->
                val r = if (s.isBlank()) s else t.translate(s).await()
                onProgress(0.2f + 0.8f * (i + 1) / texts.size)
                r
            }
        } finally {
            t.close()
        }
    }
}
