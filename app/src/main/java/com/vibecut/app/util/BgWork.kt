package com.vibecut.app.util

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vibecut.app.ui.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Долгие задачи (скачивание нейросети, экспорт, поиск моментов), которые не должны пропадать, если
 * свернуть приложение. Пока есть хоть одна задача, работает служба переднего плана с уведомлением:
 * без неё Android может выгрузить свёрнутое приложение, и задача оборвётся.
 */
object BgWork {
    /** Область на всё время жизни процесса: уход с экрана задачи из неё не отменяет. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    enum class Kind { DOWNLOAD, RENDER }
    internal class Task(val title: String, val kind: Kind, val percent: Int?)

    private val tasks = LinkedHashMap<String, Task>()

    internal fun snapshot(): List<Task> = synchronized(tasks) { tasks.values.toList() }

    /** Задача началась: поднимаем службу (если её ещё нет) и показываем уведомление. */
    fun begin(context: Context, key: String, title: String, kind: Kind) {
        synchronized(tasks) { tasks[key] = Task(title, kind, null) }
        val app = context.applicationContext
        // Из фона Android 12+ службу поднять не даст — тогда задача просто идёт, пока жив процесс.
        runCatching { ContextCompat.startForegroundService(app, Intent(app, BgWorkService::class.java)) }
        BgWorkService.refresh()
    }

    /** Прогресс 0..1. Уведомление обновляется только при смене целого процента — иначе система режет частоту. */
    fun progress(key: String, p: Float) {
        val pct = (p.coerceIn(0f, 1f) * 100).toInt()
        val changed = synchronized(tasks) {
            val t = tasks[key] ?: return
            if (t.percent == pct) false else { tasks[key] = Task(t.title, t.kind, pct); true }
        }
        if (changed) BgWorkService.refresh()
    }

    /** Задача закончилась. [doneText] — короткое уведомление «готово», если приложение в этот момент свёрнуто. */
    fun end(context: Context, key: String, doneText: String? = null) {
        synchronized(tasks) { tasks.remove(key) }
        BgWorkService.refresh()
        if (doneText != null && !inForeground()) BgWorkService.notifyDone(context.applicationContext, doneText)
    }

    private fun inForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}

/** Служба переднего плана для [BgWork]: живёт, пока есть задачи, и показывает их прогресс. */
class BgWorkService : Service() {
    companion object {
        private const val CHANNEL = "work"
        private const val ID_WORK = 7001
        private const val ID_DONE = 7002
        @Volatile private var instance: BgWorkService? = null
        private val main = android.os.Handler(android.os.Looper.getMainLooper())

        /** Перерисовать уведомление или остановить службу, если задач больше нет. Можно звать с любого потока. */
        fun refresh() {
            val s = instance ?: return
            main.post { s.update() }
        }

        fun notifyDone(c: Context, text: String) {
            channel(c)
            val n = NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("VibeCut")
                .setContentText(tr(text))
                .setContentIntent(openApp(c))
                .setAutoCancel(true)
                .build()
            runCatching { c.getSystemService(NotificationManager::class.java).notify(ID_DONE, n) }
        }

        private fun channel(c: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Фоновые задачи"), NotificationManager.IMPORTANCE_LOW))
            }
        }

        /** Нажатие на уведомление возвращает в приложение туда же, где оно было. */
        private fun openApp(c: Context): PendingIntent? {
            val i = c.packageManager.getLaunchIntentForPackage(c.packageName) ?: return null
            return PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }

    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForeground обязателен в первые секунды после запуска, даже если задача уже успела закончиться.
        val tasks = BgWork.snapshot()
        runCatching {
            // Напрямую, не через ServiceCompat: core 1.15 срезает тип mediaProcessing (Android 15) до «none»,
            // и система отказывает (проверено на эмуляторе: InvalidForegroundServiceTypeException).
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID_WORK, build(tasks), type(tasks))
            else startForeground(ID_WORK, build(tasks))
            started = true
        }.onFailure { android.util.Log.w("BgWork", "startForeground не удался", it) }
        if (tasks.isEmpty()) stop()
        return START_NOT_STICKY
    }

    private fun update() {
        val tasks = BgWork.snapshot()
        if (tasks.isEmpty()) { stop(); return }
        if (!started) return
        runCatching { getSystemService(NotificationManager::class.java).notify(ID_WORK, build(tasks)) }
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        started = false
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    // Android 15: у служб скачивания и обработки видео лимит 6 часов — по нему просто останавливаемся.
    override fun onTimeout(startId: Int, fgsType: Int) = stop()

    private fun type(tasks: List<BgWork.Task>): Int = when {
        Build.VERSION.SDK_INT >= 35 && tasks.any { it.kind == BgWork.Kind.RENDER } ->
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING or
                (if (tasks.any { it.kind == BgWork.Kind.DOWNLOAD }) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        else -> 0
    }

    private fun build(tasks: List<BgWork.Task>): Notification {
        channel(this)
        val main = tasks.firstOrNull()
        val title = main?.let { tr(it.title) } ?: "VibeCut"
        val more = tasks.size - 1
        val text = buildString {
            main?.percent?.let { append("$it%") }
            if (more > 0) { if (isNotEmpty()) append(" · "); append(tr("ещё задач: $more")) }
            if (isEmpty()) append(tr("Можно свернуть приложение — работа продолжится"))
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(if (main?.kind == BgWork.Kind.DOWNLOAD) android.R.drawable.stat_sys_download else android.R.drawable.ic_popup_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setProgress(100, main?.percent ?: 0, main?.percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp(this))
            .build()
    }
}
