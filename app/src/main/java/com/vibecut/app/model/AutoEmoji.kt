package com.vibecut.app.model

/**
 * Автоэмодзи для субтитров: по основам слов фразы подбирается один подходящий эмодзи.
 * Ставится не на каждую фразу (иначе пестрит): не чаще, чем раз в [MIN_GAP_MS], и только при явном совпадении.
 * Словарь — основы слов (начало слова), русские и английские, чтобы ловить падежи и формы.
 */
object AutoEmoji {
    private const val MIN_GAP_MS = 2_500L

    private val RULES: List<Pair<List<String>, String>> = listOf(
        listOf("деньг", "денег", "миллион", "доллар", "рубл", "богат", "заработ", "money", "rich", "cash", "million") to "💰",
        listOf("огон", "огне", "пожар", "=жар", "горяч", "fire", "=hot") to "🔥",
        listOf("любл", "любов", "люби", "сердц", "love", "heart") to "❤️",
        listOf("смешн", "смех", "смеш", "=ржу", "угар", "funny", "laugh", "=lol") to "😂",
        listOf("шок", "ужас", "кошмар", "страш", "жесть", "shock", "scary", "crazy") to "😱",
        listOf("=вау", "=ого", "невероятн", "потрясающ", "офиген", "wow", "amazing", "incredible") to "🤯",
        listOf("круто", "крут", "стильн", "cool") to "😎",
        listOf("телефон", "смартфон", "айфон", "phone", "iphone") to "📱",
        listOf("время", "времен", "минут", "секунд", "=час", "=time", "minute") to "⏰",
        listOf("идея", "=идеи", "=идею", "=идей", "мысл", "idea", "think") to "💡",
        listOf("музык", "песн", "трек", "=бит", "music", "song", "beat") to "🎵",
        listOf("футбол", "спорт", "трениров", "=зал", "football", "sport", "=gym", "workout") to "💪",
        listOf("=еда", "=еду", "=еды", "кушат", "вкусн", "пицц", "бургер", "food", "=eat", "pizza") to "🍔",
        listOf("работ", "бизнес", "офис", "компани", "work", "job", "business") to "💼",
        listOf("глаз", "смотр", "видел", "look", "watch", "=see") to "👀",
        listOf("мозг", "=умный", "=умная", "учеб", "учит", "знани", "brain", "smart", "learn", "study") to "🧠",
        listOf("успех", "=рост", "вверх", "ракет", "запуск", "success", "grow", "launch") to "🚀",
        listOf("проблем", "ошибк", "опасн", "внимани", "problem", "mistake", "danger", "warning") to "⚠️",
        listOf("секрет", "тайн", "secret") to "🤫",
        listOf("побед", "выигр", "лучш", "чемпион", "=win", "best", "champion") to "🏆",
        listOf("грустн", "печал", "плак", "слез", "sad", "cry") to "😢",
        listOf("=злой", "злит", "бесит", "angry", "=mad") to "😡",
        listOf("машин", "тачк", "=авто", "=car", "drive") to "🚗",
        listOf("друг", "друз", "команд", "friend", "team") to "🤝",
        listOf("правд", "честн", "факт", "true", "fact", "honest") to "✅",
        listOf("никогда", "нельзя", "never") to "❌",
        listOf("вопрос", "почему", "зачем", "question", "why") to "🤔",
        listOf("видео", "камер", "сним", "video", "camera", "film") to "🎬",
    )

    // «=слово» — только целое слово: иначе «час» ловил бы «часть», а «бит» — «битва».
    private fun matches(word: String, stem: String): Boolean =
        if (stem.startsWith("=")) word == stem.substring(1) else word.startsWith(stem)

    /** Эмодзи для фразы или null. */
    fun pick(text: String): String? {
        val words = text.lowercase().split(' ', ',', '.', '!', '?', ';', ':', '«', '»', '"', '—', '-').filter { it.isNotBlank() }
        for ((stems, emoji) in RULES) {
            if (words.any { w -> stems.any { s -> matches(w, s) } }) return emoji
        }
        return null
    }

    /** Расставляет эмодзи субтитрам (обычные тексты не трогает); on = false — убирает все. */
    fun apply(layers: List<TextLayer>, on: Boolean): List<TextLayer> {
        if (!on) return layers.map { if (it.subtitle && it.emoji.isNotEmpty()) it.copy(emoji = "") else it }
        var lastAt = Long.MIN_VALUE / 2
        val chosen = HashMap<Long, String>()
        for (l in layers.filter { it.subtitle }.sortedBy { it.startMs }) {
            if (l.startMs - lastAt < MIN_GAP_MS) continue
            val e = pick(l.text) ?: continue
            chosen[l.id] = e
            lastAt = l.startMs
        }
        return layers.map { if (it.subtitle) it.copy(emoji = chosen[it.id] ?: "") else it }
    }
}
