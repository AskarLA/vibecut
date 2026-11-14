package com.vibecut.app.model

/**
 * Карточка проекта для списка «Мои проекты»: только то, что нужно показать,
 * без загрузки всего проекта.
 */
data class ProjectSummary(
    val id: String,
    val name: String,
    /** Длина готового видео, мс. */
    val durationMs: Long,
    val clipCount: Int,
    /** Когда проект меняли последний раз, System.currentTimeMillis(). */
    val updatedAt: Long,
    /** Путь к JPEG-превью в памяти приложения или null, если превью ещё нет. */
    val thumbPath: String?,
)
