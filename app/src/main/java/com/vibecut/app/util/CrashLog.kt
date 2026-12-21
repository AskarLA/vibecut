package com.vibecut.app.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * «Чёрный ящик»: причина последнего вылета приложения переживает перезапуск, чтобы её можно было
 * скопировать из «Диагностики» без компьютера и USB-отладки.
 *  - Ошибки Kotlin/Java: свой обработчик пишет стек в файл перед падением.
 *  - Падения в нативном коде (кодеки, нейросети) и убийство системой из-за памяти обработчик не видит —
 *    их Android 11+ сам помнит в ApplicationExitInfo, оттуда и берём.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    private val fmt = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)

    fun install(context: Context) {
        val app = context.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(app.filesDir, FILE).writeText("${fmt.format(Date())} поток «${thread.name}»\n$sw".take(20_000))
            }
            prev?.uncaughtException(thread, e)
        }
    }

    /** Текст для отчёта: последний стек Kotlin/Java и последние причины завершения от системы. Пусто — вылетов не было. */
    fun report(context: Context): String = buildString {
        File(context.filesDir, FILE).takeIf { it.isFile }?.let {
            appendLine("-- Ошибка в коде --")
            appendLine(it.readText().take(6_000))
        }
        if (Build.VERSION.SDK_INT >= 30) {
            val am = context.getSystemService(ActivityManager::class.java)
            val exits = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 5) }.getOrDefault(emptyList())
            // Обычные выходы (свайп из недавних, выход пользователем) не интересны.
            val bad = exits.filter { it.reason in BAD_REASONS }.take(3)
            for (x in bad) {
                appendLine("-- Завершение ${fmt.format(Date(x.timestamp))}: ${reasonName(x.reason)} --")
                x.description?.let { appendLine(it) }
                appendLine("Память процесса: PSS ${x.pss / 1024} МБ, RSS ${x.rss / 1024} МБ")
                // Для нативных падений (API 31+) и зависаний система хранит трассу — берём начало, там причина.
                val trace = runCatching { x.traceInputStream?.use { s -> String(s.readNBytesCompat(12_000)) } }.getOrNull()
                if (!trace.isNullOrBlank()) appendLine(trace)
            }
        }
    }.trim()

    fun clear(context: Context) { File(context.filesDir, FILE).delete() }

    private val BAD_REASONS = if (Build.VERSION.SDK_INT >= 30) setOf(
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
    ) else emptySet()

    // Числа — константы ApplicationExitInfo.REASON_* (API 30): 2 SIGNALED, 3 LOW_MEMORY, 4 CRASH, 5 CRASH_NATIVE,
    // 6 ANR, 7 INITIALIZATION_FAILURE, 9 EXCESSIVE_RESOURCE_USAGE.
    private fun reasonName(r: Int): String = when (r) {
        2 -> "система закрыла процесс (сигнал)"
        3 -> "нехватка памяти (система выгрузила)"
        4 -> "ошибка в коде"
        5 -> "падение в нативном коде (кодек, нейросеть, графика)"
        6 -> "приложение зависло (ANR)"
        7 -> "ошибка запуска"
        9 -> "слишком много ресурсов"
        else -> "код $r"
    }

    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) { val k = read(buf, off, n - off); if (k <= 0) break; off += k }
        return buf.copyOf(off)
    }
}
