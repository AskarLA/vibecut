package com.vibecut.app.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxValue
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.JsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import java.util.regex.Pattern
import kotlin.coroutines.coroutineContext
import kotlin.math.exp

/**
 * Маленькая языковая модель прямо на телефоне (Qwen3-0.6B, 8 бит, ONNX Runtime — та же библиотека,
 * что у остальных нейросетей VibeCut). Без облака и без оплаты: модель скачивается один раз (≈620 МБ),
 * дальше работает без интернета. Лицензия модели — Apache 2.0.
 *
 * Здесь она не пишет текст, а оценивает: «насколько этот кусок расшифровки хорош как отдельный шортс»
 * — по вероятностям ответа-цифры 1…9 (один проход по тексту, без генерации).
 */
object LocalLlm {
    private const val REPO = "https://huggingface.co/onnx-community/Qwen3-0.6B-ONNX/resolve/main/"
    /** Файлы модели: путь в репозитории → имя на телефоне. */
    private val FILES = listOf("config.json" to "config.json", "tokenizer.json" to "tokenizer.json", "onnx/model_int8.onnx" to "model_int8.onnx")
    /** Приблизительный размер скачивания — для подписи на кнопке. */
    const val DOWNLOAD_MB = 630
    private const val CHUNK = 32

    fun dir(c: Context) = File(c.filesDir, "llm/qwen3-0.6b")

    fun isReady(c: Context): Boolean = FILES.all { (_, name) -> File(dir(c), name).let { it.isFile && it.length() > 0 } }

    /**
     * Скачивание с докачкой: каждый файл сначала в .part (при обрыве продолжится с того же места), потом
     * переименование. Прогресс 0..1 по байтам. Отмена корутины останавливает скачивание.
     */
    suspend fun download(c: Context, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val d = dir(c).apply { mkdirs() }
        // Размеры заранее (HEAD) — чтобы прогресс шёл по всем файлам сразу.
        val sizes = FILES.map { (path, _) ->
            val conn = (URL(REPO + path).openConnection() as HttpURLConnection).apply { requestMethod = "HEAD"; instanceFollowRedirects = true }
            try { conn.contentLengthLong.coerceAtLeast(1L) } finally { conn.disconnect() }
        }
        val total = sizes.sum().toFloat()
        var doneBefore = 0L
        for ((k, pair) in FILES.withIndex()) {
            val (path, name) = pair
            val out = File(d, name)
            if (out.isFile && out.length() > 0) { doneBefore += sizes[k]; continue }
            val part = File(d, "$name.part")
            var have = if (part.isFile) part.length() else 0L
            val conn = (URL(REPO + path).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 30_000
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            try {
                // Сервер не поддержал докачку — начинаем файл заново.
                if (have > 0 && conn.responseCode != 206) have = 0L
                if (conn.responseCode !in 200..299) error("сервер ответил ${conn.responseCode}")
                java.io.FileOutputStream(part, have > 0).use { o ->
                    conn.inputStream.use { inp ->
                        val buf = ByteArray(1 shl 16)
                        var last = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = inp.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            have += n
                            if (have - last > 1_000_000) { last = have; onProgress((doneBefore + have) / total) }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            // Связь может оборваться без ошибки — тогда файл короче, чем на сервере. Недокачанное не считаем готовым:
            // .part остаётся, и следующий запуск продолжит с того же места.
            if (sizes[k] > 1 && part.length() < sizes[k]) error("скачивание оборвалось на ${part.length() / 1_000_000} из ${sizes[k] / 1_000_000} МБ")
            check(part.renameTo(out)) { "не удалось сохранить $name" }
            doneBefore += sizes[k]
            onProgress(doneBefore / total)
        }
        onProgress(1f)
    }

    fun delete(c: Context) { dir(c).deleteRecursively() }

    // ---------------- Токенизатор (byte-level BPE, формат tokenizer.json) ----------------

    class Tokenizer(file: File) {
        private val vocab = HashMap<String, Int>(160_000)
        private val ranks = HashMap<String, Int>(160_000)
        private val added = LinkedHashMap<String, Int>()
        private var pattern: Pattern? = null
        private val idToToken = HashMap<Int, String>()
        private val cache = HashMap<String, IntArray>()

        init {
            JsonReader(InputStreamReader(file.inputStream(), Charsets.UTF_8).buffered(1 shl 16)).use { r ->
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "added_tokens" -> {
                            r.beginArray()
                            while (r.hasNext()) {
                                var id = -1; var content = ""
                                r.beginObject()
                                while (r.hasNext()) when (r.nextName()) { "id" -> id = r.nextInt(); "content" -> content = r.nextString(); else -> r.skipValue() }
                                r.endObject()
                                if (id >= 0) added[content] = id
                            }
                            r.endArray()
                        }
                        "pre_tokenizer" -> readPre(r)
                        "model" -> {
                            r.beginObject()
                            while (r.hasNext()) when (r.nextName()) {
                                "vocab" -> { r.beginObject(); while (r.hasNext()) { val t = r.nextName(); vocab[t] = r.nextInt() }; r.endObject() }
                                "merges" -> {
                                    r.beginArray()
                                    var rank = 0
                                    while (r.hasNext()) {
                                        // Новые tokenizer.json пишут пару массивом, старые — строкой «a b».
                                        val key = if (r.peek() == android.util.JsonToken.BEGIN_ARRAY) {
                                            r.beginArray(); val a = r.nextString(); val b = r.nextString(); r.endArray(); "$a $b"
                                        } else r.nextString()
                                        ranks[key] = rank++
                                    }
                                    r.endArray()
                                }
                                else -> r.skipValue()
                            }
                            r.endObject()
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
            }
            for ((t, i) in vocab) idToToken[i] = t
            for ((t, i) in added) idToToken[i] = t
        }

        private fun readPre(r: JsonReader) {
            // Ищем шаблон Split → pattern → Regex (могут быть вложены в Sequence).
            when (r.peek()) {
                android.util.JsonToken.BEGIN_OBJECT -> {
                    r.beginObject()
                    while (r.hasNext()) {
                        val n = r.nextName()
                        // На Android регулярки ICU: \s и \p{L} и так по Юникоду, флаг UNICODE_CHARACTER_CLASS не поддерживается.
                        if (n == "Regex") pattern = Pattern.compile(r.nextString())
                        else readPre(r)
                    }
                    r.endObject()
                }
                android.util.JsonToken.BEGIN_ARRAY -> { r.beginArray(); while (r.hasNext()) readPre(r); r.endArray() }
                else -> r.skipValue()
            }
        }

        fun id(token: String): Int? = added[token] ?: vocab[token]

        fun encode(text: String): IntArray {
            val out = ArrayList<Int>()
            // Особые токены (<|im_start|> и т. п.) — целиком, остальное — по BPE.
            var rest = Normalizer.normalize(text, Normalizer.Form.NFC)
            while (rest.isNotEmpty()) {
                var best = -1; var bestTok = ""
                for (t in added.keys) { val i = rest.indexOf(t); if (i >= 0 && (best < 0 || i < best)) { best = i; bestTok = t } }
                val plain = if (best < 0) rest else rest.substring(0, best)
                if (plain.isNotEmpty()) encodePlain(plain, out)
                if (best < 0) break
                out += added.getValue(bestTok)
                rest = rest.substring(best + bestTok.length)
            }
            return out.toIntArray()
        }

        private fun encodePlain(s: String, out: MutableList<Int>) {
            val m = (pattern ?: Pattern.compile("\\S+|\\s+")).matcher(s)
            while (m.find()) {
                val piece = m.group()
                val ids = cache.getOrPut(piece) { bpe(toByteChars(piece)) }
                ids.forEach { out += it }
            }
        }

        private fun bpe(word: String): IntArray {
            var parts = word.map { it.toString() }.toMutableList()
            while (parts.size > 1) {
                var bi = -1; var br = Int.MAX_VALUE
                for (i in 0 until parts.size - 1) {
                    val r = ranks["${parts[i]} ${parts[i + 1]}"] ?: continue
                    if (r < br) { br = r; bi = i }
                }
                if (bi < 0) break
                // Сливаем все вхождения именно этой пары (a, b), слева направо.
                val a = parts[bi]
                val b = parts[bi + 1]
                val next = ArrayList<String>(parts.size - 1)
                var i = 0
                while (i < parts.size) {
                    if (i < parts.size - 1 && parts[i] == a && parts[i + 1] == b) { next += a + b; i += 2 }
                    else { next += parts[i]; i++ }
                }
                parts = next
            }
            return IntArray(parts.size) { vocab[parts[it]] ?: 0 }
        }

        fun decode(ids: IntArray): String {
            val sb = StringBuilder()
            val bytes = java.io.ByteArrayOutputStream()
            fun flush() { if (bytes.size() > 0) { sb.append(bytes.toString("UTF-8")); bytes.reset() } }
            for (i in ids) {
                val t = idToToken[i] ?: continue
                if (added.containsKey(t)) { flush(); sb.append(t); continue }
                for (ch in t) bytes.write(CHAR_TO_BYTE[ch] ?: continue)
            }
            flush()
            return sb.toString()
        }

        companion object {
            /** Байт → печатный символ (как в GPT-2), и обратно. */
            private val BYTE_TO_CHAR = CharArray(256)
            private val CHAR_TO_BYTE = HashMap<Char, Int>()

            init {
                val bs = ArrayList<Int>()
                bs += ('!'.code..'~'.code); bs += ('¡'.code..'¬'.code); bs += ('®'.code..'ÿ'.code)
                val cs = ArrayList(bs)
                var n = 0
                for (b in 0 until 256) if (b !in bs) { bs += b; cs += 256 + n; n++ }
                for (k in bs.indices) { BYTE_TO_CHAR[bs[k]] = cs[k].toChar(); CHAR_TO_BYTE[cs[k].toChar()] = bs[k] }
            }

            fun toByteChars(s: String): String {
                val b = s.toByteArray(Charsets.UTF_8)
                val sb = StringBuilder(b.size)
                for (x in b) sb.append(BYTE_TO_CHAR[x.toInt() and 0xFF])
                return sb.toString()
            }
        }
    }

    // ---------------- Модель ----------------

    /** Загруженная модель: открывать на время работы и закрывать — занимает ~0,7 ГБ памяти. */
    class Model(c: Context) : AutoCloseable {
        private val env = OrtEnvironment.getEnvironment()
        private val session: OrtSession
        val tok: Tokenizer
        private val layers: Int
        private val kvHeads: Int
        private val headDim: Int

        init {
            val d = dir(c)
            val cfg = org.json.JSONObject(File(d, "config.json").readText())
            layers = cfg.getInt("num_hidden_layers")
            kvHeads = cfg.getInt("num_key_value_heads")
            headDim = cfg.optInt("head_dim", cfg.getInt("hidden_size") / cfg.getInt("num_attention_heads"))
            tok = Tokenizer(File(d, "tokenizer.json"))
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            session = env.createSession(File(d, "model_int8.onnx").absolutePath, opts)
        }

        /**
         * Вероятности следующего токена после ids (распределение по candidates). Текст прогоняется кусками по
         * CHUNK токенов с кэшем ключей/значений: логиты всего словаря (~152 тыс.) хранятся только для куска,
         * а не для всего текста — иначе на телефоне не хватило бы памяти.
         */
        fun nextProbs(ids: IntArray, candidates: IntArray): FloatArray {
            val inputs = session.inputNames
            var past: Map<String, OnnxValue> = (0 until layers).flatMap { l ->
                listOf("key", "value").map { kv ->
                    "past_key_values.$l.$kv" to OnnxTensor.createTensor(env, FloatBuffer.allocate(0), longArrayOf(1, kvHeads.toLong(), 0, headDim.toLong())) as OnnxValue
                }
            }.toMap()
            var pos = 0
            var last: FloatArray? = null
            try {
                while (pos < ids.size) {
                    val n = minOf(CHUNK, ids.size - pos)
                    val feed = HashMap<String, OnnxTensor>()
                    val idsT = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { ids[pos + it].toLong() }), longArrayOf(1, n.toLong()))
                    val mask = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(pos + n) { 1L }), longArrayOf(1, (pos + n).toLong()))
                    feed["input_ids"] = idsT
                    feed["attention_mask"] = mask
                    var posT: OnnxTensor? = null
                    if ("position_ids" in inputs) {
                        posT = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n) { (pos + it).toLong() }), longArrayOf(1, n.toLong()))
                        feed["position_ids"] = posT
                    }
                    for ((k, v) in past) if (k in inputs) feed[k] = v as OnnxTensor
                    val res = session.run(feed)
                    idsT.close(); mask.close(); posT?.close()
                    // Логиты последнего токена куска — только нужные кандидаты.
                    val logits = res.get("logits").get() as OnnxTensor
                    val shape = logits.info.shape
                    val vocab = shape[2].toInt()
                    val fb = logits.floatBuffer
                    val base = (n - 1) * vocab
                    last = FloatArray(candidates.size) { fb.get(base + candidates[it]) }
                    // Новый кэш — выходы present.*; старый закрываем.
                    val next = HashMap<String, OnnxValue>()
                    for (l in 0 until layers) for (kv in listOf("key", "value")) {
                        val v = res.get("present.$l.$kv").orElse(null) ?: continue
                        next["past_key_values.$l.$kv"] = v
                    }
                    past.values.forEach { runCatching { it.close() } }
                    past = next
                    logits.close()
                    pos += n
                }
            } finally {
                past.values.forEach { runCatching { it.close() } }
            }
            val l = last ?: return FloatArray(candidates.size)
            val mx = l.max()
            val e = FloatArray(l.size) { exp(l[it] - mx) }
            val s = e.sum()
            return FloatArray(e.size) { e[it] / s }
        }

        /**
         * Оценка куска расшифровки как отдельного шортса, 1…9 (матожидание по вероятностям цифр-ответов).
         * Режим без «размышлений» Qwen3: пустой блок think сразу в ответе ассистента.
         */
        fun rateMoment(text: String): Float {
            val prompt = "<|im_start|>system\nТы опытный монтажёр коротких вертикальных видео.<|im_end|>\n" +
                "<|im_start|>user\nВот фрагмент расшифровки длинного видео:\n«${text.take(1200)}»\n" +
                "Насколько этот фрагмент хорош как отдельный короткий ролик: законченная мысль, понятно без контекста, " +
                "интересно с первых слов? Ответь одной цифрой от 1 до 9.<|im_end|>\n" +
                "<|im_start|>assistant\n<think>\n\n</think>\n\n"
            val digits = IntArray(9) { tok.id("${it + 1}") ?: 0 }
            val p = nextProbs(tok.encode(prompt), digits)
            val sum = p.sum().coerceAtLeast(1e-6f)
            return (0 until 9).sumOf { ((it + 1) * p[it]).toDouble() }.toFloat() / sum
        }

        override fun close() { runCatching { session.close() } }
    }
}
