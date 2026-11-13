package com.vibecut.app.model

/**
 * Тарифы подписки VibeCut PRO.
 * В Google Play Console это одна подписка [PRODUCT_ID] с тремя базовыми планами [basePlanId];
 * у годового плана — предложение с бесплатным пробным периодом.
 */
enum class ProPlan(val basePlanId: String, val title: String) {
    WEEK("week", "Неделя"),
    MONTH("month", "Месяц"),
    YEAR("year", "Год");

    companion object {
        const val PRODUCT_ID = "vibecut_pro"
    }
}

/**
 * Цена тарифа, как её вернул Google Play (уже в валюте пользователя).
 * [offerToken] нужен, чтобы запустить покупку именно этого предложения.
 */
data class PlanOffer(
    val plan: ProPlan,
    /** Например «299 ₽» или «$4.99» — строка из Google Play, не форматировать самим. */
    val priceText: String,
    /** Срок одной оплаты по-русски: «в неделю», «в месяц», «в год». */
    val periodText: String,
    /** Дней бесплатного пробного периода; 0 — без пробного. */
    val trialDays: Int,
    val offerToken: String,
)
