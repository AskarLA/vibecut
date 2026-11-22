package com.vibecut.app.model

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Цветовая таблица из файла .cube (Adobe/Resolve). 3D: size³ точек, порядок как в формате —
 * красный меняется быстрее всех, потом зелёный, потом синий. 1D-таблица раскладывается в 3D (33³).
 * Значения уже приведены к 0..1 по DOMAIN_MIN/DOMAIN_MAX.
 */
class CubeLut(val title: String, val size: Int, val data: FloatArray) {

    private fun at(r: Int, g: Int, b: Int, ch: Int) = data[((b * size + g) * size + r) * 3 + ch]

    /** Цвет 0..1 на месте, трилинейная интерполяция — так же, как шейдер LookEffect. */
    fun apply(rgb: FloatArray) {
        val n = size - 1
        val x = rgb[0].coerceIn(0f, 1f) * n
        val y = rgb[1].coerceIn(0f, 1f) * n
        val z = rgb[2].coerceIn(0f, 1f) * n
        val r0 = x.toInt().coerceAtMost(n - 1); val g0 = y.toInt().coerceAtMost(n - 1); val b0 = z.toInt().coerceAtMost(n - 1)
        val fr = x - r0; val fg = y - g0; val fb = z - b0
        val out = FloatArray(3)
        for (ch in 0 until 3) {
            fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
            val c00 = lerp(at(r0, g0, b0, ch), at(r0 + 1, g0, b0, ch), fr)
            val c10 = lerp(at(r0, g0 + 1, b0, ch), at(r0 + 1, g0 + 1, b0, ch), fr)
            val c01 = lerp(at(r0, g0, b0 + 1, ch), at(r0 + 1, g0, b0 + 1, ch), fr)
            val c11 = lerp(at(r0, g0 + 1, b0 + 1, ch), at(r0 + 1, g0 + 1, b0 + 1, ch), fr)
            out[ch] = lerp(lerp(c00, c10, fg), lerp(c01, c11, fg), fb)
        }
        out.copyInto(rgb)
    }

    /**
     * Текстура для шейдера: ширина size·size, высота size; пиксель (r + b·size, g), RGBA8.
     * Красный и зелёный интерполирует сама текстура, синий — шейдер между двумя срезами.
     */
    fun toRgba(): ByteArray {
        val out = ByteArray(size * size * size * 4)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val i = (g * size * size + b * size + r) * 4
            for (ch in 0 until 3) out[i + ch] = (at(r, g, b, ch).coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
            out[i + 3] = 255.toByte()
        }
        return out
    }

    companion object {
        const val MAX_SIZE = 65

        /** Разбор текста .cube; ошибка формата — исключение с понятным текстом. */
        fun parse(text: String, fallbackTitle: String = "LUT"): CubeLut {
            var title = fallbackTitle
            var size3 = 0
            var size1 = 0
            val min = floatArrayOf(0f, 0f, 0f)
            val max = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>()
            for (raw in text.lineSequence()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(Regex("\\s+"))
                when (parts[0].uppercase()) {
                    "TITLE" -> title = line.substringAfter(parts[0]).trim().trim('"').ifEmpty { title }
                    "LUT_3D_SIZE" -> size3 = parts.getOrNull(1)?.toIntOrNull() ?: error("плохой LUT_3D_SIZE")
                    "LUT_1D_SIZE" -> size1 = parts.getOrNull(1)?.toIntOrNull() ?: error("плохой LUT_1D_SIZE")
                    "DOMAIN_MIN" -> for (i in 0 until 3) min[i] = parts.getOrNull(i + 1)?.toFloatOrNull() ?: 0f
                    "DOMAIN_MAX" -> for (i in 0 until 3) max[i] = parts.getOrNull(i + 1)?.toFloatOrNull() ?: 1f
                    "LUT_3D_INPUT_RANGE", "LUT_1D_INPUT_RANGE" -> {
                        val lo = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
                        val hi = parts.getOrNull(2)?.toFloatOrNull() ?: 1f
                        for (i in 0 until 3) { min[i] = lo; max[i] = hi }
                    }
                    else -> {
                        if (parts.size < 3) continue
                        val v = parts.take(3).map { it.toFloatOrNull() }
                        if (v.any { it == null }) continue // неизвестное ключевое слово
                        v.forEach { values += it!! }
                    }
                }
            }
            // Значения таблицы — выход; DOMAIN описывает вход, но выход в нём же — нормируем по нему.
            fun norm(v: Float, ch: Int) = ((v - min[ch]) / (max[ch] - min[ch]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
            if (size3 > 0) {
                require(size3 in 2..MAX_SIZE) { "размер таблицы $size3 — поддерживается до $MAX_SIZE" }
                require(values.size == size3 * size3 * size3 * 3) { "в файле ${values.size / 3} точек, ждали ${size3 * size3 * size3}" }
                val data = FloatArray(values.size) { i -> norm(values[i], i % 3) }
                return CubeLut(title, size3, data)
            }
            if (size1 > 0) {
                require(values.size == size1 * 3) { "в файле ${values.size / 3} точек, ждали $size1" }
                // 1D: каждый канал своей кривой; раскладываем в куб 33³.
                val n = 33
                val data = FloatArray(n * n * n * 3)
                fun curve(ch: Int, x: Float): Float {
                    val f = x * (size1 - 1)
                    val i = f.toInt().coerceAtMost(size1 - 2)
                    val t = f - i
                    return norm(values[i * 3 + ch] + (values[(i + 1) * 3 + ch] - values[i * 3 + ch]) * t, ch)
                }
                for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
                    val k = ((b * n + g) * n + r) * 3
                    data[k] = curve(0, r / (n - 1f)); data[k + 1] = curve(1, g / (n - 1f)); data[k + 2] = curve(2, b / (n - 1f))
                }
                return CubeLut(title, n, data)
            }
            error("нет LUT_3D_SIZE или LUT_1D_SIZE — это не файл .cube")
        }
    }
}

/** Свои LUT пользователя: копии файлов в памяти приложения (files/luts/<id>.cube) и кэш разобранных. */
object LutLibrary {
    data class Entry(val id: String, val title: String)

    private val cache = ConcurrentHashMap<String, CubeLut>()

    private fun dir(c: Context) = File(c.filesDir, "luts").apply { mkdirs() }

    /** id безопасен для имени файла: только буквы, цифры, _ и -. */
    private fun safe(id: String) = id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    fun list(c: Context): List<Entry> =
        (dir(c).listFiles { f -> f.name.endsWith(".cube") } ?: emptyArray())
            .sortedBy { it.lastModified() }
            .mapNotNull { f ->
                val id = f.name.removeSuffix(".cube")
                runCatching { Entry(id, get(c, id)?.title ?: id) }.getOrNull()
            }

    /** Импорт из файла пользователя: сначала разбор (ошибка — исключение), потом копия к себе. */
    fun import(c: Context, uri: Uri, name: String): Entry {
        val text = c.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("файл не открылся")
        val lut = CubeLut.parse(text, name.substringBeforeLast('.').ifBlank { "LUT" })
        val id = "lut_" + System.currentTimeMillis()
        File(dir(c), "$id.cube").writeText(text)
        cache[id] = lut
        return Entry(id, lut.title)
    }

    fun delete(c: Context, id: String) {
        if (!safe(id)) return
        File(dir(c), "$id.cube").delete()
        cache.remove(id)
    }

    /** Разобранная таблица по id; null — файла нет (удалён или проект с другого телефона). */
    fun get(c: Context, id: String): CubeLut? {
        if (!safe(id)) return null
        cache[id]?.let { return it }
        val f = File(dir(c), "$id.cube")
        if (!f.exists()) return null
        return runCatching { CubeLut.parse(f.readText(), id) }.getOrNull()?.also { cache[id] = it }
    }

    /** Для превью миниатюр и шейдера, если таблица уже загружена (без доступа к файлам). */
    fun cached(id: String): CubeLut? = cache[id]
}
