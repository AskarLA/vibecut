package com.vibecut.app.model

import org.json.JSONArray
import org.json.JSONObject

// Сериализация луков, корректирующих слоёв и формата кадра. Отсутствующие поля — значения по умолчанию
// (старые проекты их не содержат).

fun LookParams.toJson(): JSONObject = JSONObject()
    .put("exposure", exposure.toDouble())
    .put("contrast", contrast.toDouble())
    .put("saturation", saturation.toDouble())
    .put("temperature", temperature.toDouble())
    .put("tint", tint.toDouble())
    .put("shadowColor", shadowColor)
    .put("highlightColor", highlightColor)
    .put("split", split.toDouble())
    .put("fade", fade.toDouble())
    .put("bleach", bleach.toDouble())
    .put("diffusion", diffusion.toDouble())
    .put("halation", halation.toDouble())
    .put("grain", grain.toDouble())
    .put("vignette", vignette.toDouble())
    .put("chroma", chroma.toDouble())
    .apply { lut?.let { put("lut", it); put("lutAmount", lutAmount.toDouble()) } }

fun lookParamsFromJson(o: JSONObject?): LookParams {
    if (o == null) return LookParams()
    val d = LookParams()
    fun f(k: String, def: Float) = if (o.has(k)) o.optDouble(k, def.toDouble()).toFloat() else def
    return LookParams(
        exposure = f("exposure", d.exposure),
        contrast = f("contrast", d.contrast),
        saturation = f("saturation", d.saturation),
        temperature = f("temperature", d.temperature),
        tint = f("tint", d.tint),
        shadowColor = o.optInt("shadowColor", d.shadowColor),
        highlightColor = o.optInt("highlightColor", d.highlightColor),
        split = f("split", d.split),
        fade = f("fade", d.fade),
        bleach = f("bleach", d.bleach),
        diffusion = f("diffusion", d.diffusion),
        halation = f("halation", d.halation),
        grain = f("grain", d.grain),
        vignette = f("vignette", d.vignette),
        chroma = f("chroma", d.chroma),
        lut = o.optString("lut").ifEmpty { null },
        lutAmount = f("lutAmount", d.lutAmount),
    )
}

fun LookState.toJson(): JSONObject = JSONObject()
    .put("presetId", presetId)
    .put("params", params.toJson())
    .put("amount", amount.toDouble())

fun lookStateFromJson(o: JSONObject?): LookState {
    if (o == null) return LookState()
    val d = LookState()
    return LookState(
        presetId = o.optString("presetId", d.presetId),
        params = lookParamsFromJson(o.optJSONObject("params")),
        amount = if (o.has("amount")) o.optDouble("amount", 1.0).toFloat() else d.amount,
    )
}

fun AdjustLayer.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("atMs", atMs)
    .put("endMs", endMs)
    .put("look", look.toJson())
    .put("fadeMs", fadeMs)

/** null, если нет границ (битая запись). */
fun adjustLayerFromJson(o: JSONObject?): AdjustLayer? {
    if (o == null || !o.has("atMs") || !o.has("endMs")) return null
    return AdjustLayer(
        id = if (o.has("id")) o.optLong("id") else Clip.nextId(),
        atMs = o.optLong("atMs"),
        endMs = o.optLong("endMs"),
        look = lookStateFromJson(o.optJSONObject("look")),
        fadeMs = o.optLong("fadeMs", 0L),
    )
}

fun List<AdjustLayer>.toJsonArray(): JSONArray = JSONArray().also { a -> forEach { a.put(it.toJson()) } }

fun adjustLayersFromJson(a: JSONArray?): List<AdjustLayer> {
    if (a == null) return emptyList()
    return (0 until a.length()).mapNotNull { adjustLayerFromJson(a.optJSONObject(it)) }
}

fun FrameFormat.toJson(): JSONObject = JSONObject().put("width", width).put("height", height)

fun frameFormatFromJson(o: JSONObject?): FrameFormat {
    if (o == null) return FrameFormat()
    val d = FrameFormat()
    val w = o.optInt("width", d.width)
    val h = o.optInt("height", d.height)
    return if (w > 0 && h > 0) FrameFormat(w, h) else d
}
