package com.vibecut.app.ai

import android.content.Context
import com.vibecut.app.util.BgWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Скачивание нейросети «умного выбора» в фоне: не зависит от экрана (можно уйти назад или свернуть
 * приложение), прогресс виден в уведомлении. Экран лишь показывает [state].
 */
object LlmDownload {
    /** progress != null — идёт скачивание; error — почему остановилось. */
    data class State(val progress: Float? = null, val error: String? = null)

    private const val KEY = "llm"
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var job: Job? = null

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        _state.value = State(progress = 0f)
        BgWork.begin(app, KEY, "Скачиваю нейросеть", BgWork.Kind.DOWNLOAD)
        job = BgWork.scope.launch {
            var done: String? = null
            try {
                LocalLlm.download(app) { p ->
                    // Колбэк приходит с IO-потока: StateFlow и BgWork это выдерживают.
                    _state.value = State(progress = p)
                    BgWork.progress(KEY, p)
                }
                _state.value = State()
                done = "Нейросеть скачана — умный выбор готов"
            } catch (e: CancellationException) {
                _state.value = State(error = "Скачивание остановлено — продолжится с того же места")
                throw e
            } catch (e: Exception) {
                _state.value = State(error = "Не получилось скачать: ${e.message}. Проверьте интернет — продолжится с того же места.")
                done = "Нейросеть не скачалась — откройте VibeCut, чтобы продолжить"
            } finally {
                BgWork.end(app, KEY, done)
            }
        }
    }

    fun cancel() { job?.cancel() }
}
