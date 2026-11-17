package com.vibecut.app.ai

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.vibecut.app.util.Diagnostics

/**
 * Общие настройки ONNX Runtime для RIFE и глубины.
 * XNNPACK — ускоритель свёрток под ARM/x86 из состава ORT: те же веса, тот же результат, но быстрее
 * обычного процессорного пути. Операции, которых в XNNPACK нет (grid_sample у RIFE), остаются на
 * обычном пути — поэтому его пул потоков тоже не урезаем до одного. Режим выбран замером OrtSpeedTest.
 * RIFE в XNNPACK не запускается (Resize в его графе XNNPACK не принимает) — у него обычный путь.
 */
object Ort {
    enum class Mode { CPU, XNNPACK }

    // По замеру OrtSpeedTest XNNPACK не принимает ни RIFE, ни Depth Anything (Resize) — по умолчанию обычный путь.
    // Режим оставлен для новых моделей: включать после замера.
    @Volatile
    var mode = Mode.CPU

    /** Потоков на нейросеть: больше 4 упирается в маленькие ядра телефона и только мешает. */
    val threads: Int get() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    fun options(m: Mode = mode): OrtSession.SessionOptions {
        val o = OrtSession.SessionOptions()
        o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        o.setIntraOpNumThreads(threads)
        // Без «прокрутки» потоки ORT не жгут процессор вхолостую между кадрами — телефон меньше греется.
        o.addConfigEntry("session.intra_op.allow_spinning", "0")
        if (m == Mode.XNNPACK) o.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        return o
    }

    /** Сессия в текущем режиме; если XNNPACK на этом телефоне не завёлся — обычный процессорный путь. */
    fun create(env: OrtEnvironment, model: ByteArray, tag: String, prefer: Mode = mode): OrtSession {
        if (prefer != Mode.CPU) try {
            return options(prefer).use { env.createSession(model, it) }
                .also { Diagnostics.log(tag, "Сессия создана: $prefer, потоков $threads") }
        } catch (e: Exception) {
            Diagnostics.log(tag, "$mode не завёлся, считаем на обычном процессорном пути: ${e.message}", e)
        }
        return options(Mode.CPU).use { env.createSession(model, it) }
            .also { Diagnostics.log(tag, "Сессия создана: CPU, потоков $threads") }
    }
}
