package com.vibecut.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vibecut.app.ui.I18n
import com.vibecut.app.ui.VC
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Английский интерфейс и светлая тема: словарь, шаблоны с числами, склеенные строки, сохранение выбора. */
@RunWith(AndroidJUnit4::class)
class I18nTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private var oldLang = I18n.Lang.RU
    private var oldTheme = I18n.Theme.SYSTEM

    @After
    fun restore() {
        I18n.setLang(ctx, oldLang)
        I18n.setTheme(ctx, oldTheme)
    }

    @Test
    fun englishStrings() {
        I18n.init(ctx); oldLang = I18n.lang; oldTheme = I18n.theme
        I18n.setLang(ctx, I18n.Lang.EN)
        assertEquals("Done", I18n.tr("Готово"))
        // Шаблон с двумя числами и printf-формат.
        assertEquals("AI is rating moment 3 of 15…", I18n.tr("Нейросеть оценивает момент 3 из 15…"))
        assertEquals("Moment 1:05", I18n.tr("Момент 1:05"))
        assertEquals("0.5s", I18n.tr("0.5с"))
        // Склеенная строка переводится по кускам; без кириллицы — как есть.
        assertEquals("Delete · Done", I18n.tr("Удалить · Готово"))
        assertEquals("VibeCut 1080p", I18n.tr("VibeCut 1080p"))
        // Неизвестный русский текст (например, имя проекта) остаётся как был.
        assertEquals("Мой отпуск", I18n.tr("Мой отпуск"))

        I18n.setLang(ctx, I18n.Lang.RU)
        assertEquals("Готово", I18n.tr("Готово"))
    }

    @Test
    fun themeSwitch() {
        I18n.init(ctx); oldLang = I18n.lang; oldTheme = I18n.theme
        I18n.setTheme(ctx, I18n.Theme.LIGHT)
        assertFalse(VC.dark)
        assertTrue("светлый фон", VC.Bg.red > 0.9f)
        assertTrue("тёмный текст", VC.Fg.red < 0.2f)
        I18n.setTheme(ctx, I18n.Theme.DARK)
        assertTrue(VC.dark)
        assertTrue("тёмный фон", VC.Bg.red < 0.1f)
    }
}
