package com.vibecut.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Просим у Android постоянный доступ к выбранному файлу.
 * Без этого доступ к видео и музыке из галереи пропадает после перезапуска телефона,
 * и сохранённый проект больше не открылся бы.
 * Некоторые источники не дают постоянный доступ — тогда просто работаем как раньше.
 */
fun Context.keepReadAccess(uri: Uri) {
    try {
        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (e: SecurityException) {
        // Источник не поддерживает постоянный доступ — не страшно.
    }
}
