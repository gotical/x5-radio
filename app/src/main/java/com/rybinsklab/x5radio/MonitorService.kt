package com.rybinsklab.x5radio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone

/**
 * Foreground service: следит за расписанием EiBi и будит пользователя,
 * когда нужная станция выходит в эфир.
 *
 * Работает как «будильник по эфиру»: приложение не обязано быть открыто —
 * сервис держит wakelock и каждые 30 с сверяет список станций с текущим UTC.
 */
class MonitorService : Service() {

    companion object {
        const val CHANNEL_ID = "x5radio_monitor"
        const val CHANNEL_ALARM = "x5radio_alarm"
        const val NOTIF_ID = 1001
        const val NOTIF_ALARM_ID = 1002

        const val ACTION_START = "com.rybinsklab.x5radio.START"
        const val ACTION_STOP = "com.rybinsklab.x5radio.STOP"

        /** Список станций для будильника (сохраняется в prefs). */
        const val PREFS = "ryblab_monitor"
        const val K_ALARMS = "alarms"

        fun start(ctx: Context) {
            val i = Intent(ctx, MonitorService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i)
            } else {
                ctx.startService(i)
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MonitorService::class.java))
        }

        /** Статический доступ к будильникам (для вызова из ViewModel). */
        fun addAlarmStatic(ctx: Context, a: Alarm) {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val raw = p.getString(K_ALARMS, "") ?: ""
            val list = raw.lines().mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 9) return@mapNotNull null
                Alarm(
                    id = f[0].toLongOrNull() ?: return@mapNotNull null,
                    freqKhz = f[1].toIntOrNull() ?: return@mapNotNull null,
                    station = f[2], country = f[3], mode = f[4],
                    onUtc = f[5].toIntOrNull() ?: return@mapNotNull null,
                    offUtc = f[6].toIntOrNull() ?: return@mapNotNull null,
                    days = f[7], enabled = f[8] == "1",
                )
            }.toMutableList()
            list.removeAll { it.id == a.id }
            list.add(a)
            val text = list.joinToString("\n") {
                listOf(
                    it.id, it.freqKhz, it.station, it.country, it.mode,
                    it.onUtc, it.offUtc, it.days, if (it.enabled) "1" else "0"
                ).joinToString("\t")
            }
            p.edit().putString(K_ALARMS, text).apply()
        }

        /** Сколько будильников включено. */
        fun alarmCount(ctx: Context): Int {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val raw = p.getString(K_ALARMS, "") ?: ""
            return raw.lines().count { it.isNotBlank() && it.endsWith("\t1") }
        }
    }

    private lateinit var db: RadioDb
    private var job: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        db = RadioDb(applicationContext)
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildServiceNotification())
        startWatching()
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -------------------------------------------------------------- слежение

    private fun startWatching() {
        job?.cancel()
        job = CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            while (isActive) {
                checkAlarms()
                delay(30_000)
            }
        }
    }

    /** Проверка будильников: если станция в эфире и ещё не сообщали — уведомляем. */
    private fun checkAlarms() {
        val alarms = loadAlarms()
        if (alarms.isEmpty()) return
        val nowUtcMin = currentUtcMinutes()
        val dayOfWeek = currentUtcDayOfWeek()
        val fired = loadFired()
        val newFired = fired.toMutableSet()
        var changed = false

        for (a in alarms) {
            if (!a.enabled) continue
            val key = "${a.id}:${a.dateTag}"
            if (key in newFired) continue
            val entry = a.entry ?: continue
            if (!entry.isOnAir(nowUtcMin, dayOfWeek)) continue
            newFired.add(key)
            changed = true
            notifyAlarm(a, entry)
        }
        if (changed) saveFired(newFired)
    }

    private fun notifyAlarm(a: Alarm, entry: Eibi.Entry) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val open = PendingIntent.getActivity(
            this, a.id.toInt(),
            Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                putExtra("freq_khz", entry.freqKhz)
                putExtra("mode", entry.mode)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Станция в эфире: ${entry.station}")
            .setContentText(
                "${entry.freqKhz} кГц · ${entry.mode} · ${Eibi.countryName(entry.country)}" +
                    " · ${entry.onText()} UTC"
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify(NOTIF_ALARM_ID + a.id.toInt(), n)
    }

    // -------------------------------------------------------------- уведомления

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "Слежение за эфиром",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Сервис слежения за расписанием EiBi" }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALARM, "Будильник по эфиру",
                NotificationManager.IMPORTANCE_HIGH
            ).apply { description = "Уведомления о выходе станций в эфир" }
        )
    }

    private fun buildServiceNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val count = loadAlarms().count { it.enabled }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("X5 Радио — слежение за эфиром")
            .setContentText(
                if (count > 0) "Будильников: $count. Проверка каждые 30 с."
                else "Будильников нет. Добавьте станции в разделе «Эфир»."
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    // -------------------------------------------------------------- будильники (prefs)

    /** Будильник на станцию EiBi. */
    data class Alarm(
        val id: Long,
        val freqKhz: Int,
        val station: String,
        val country: String,
        val mode: String,
        val onUtc: Int,
        val offUtc: Int,
        val days: String,
        val enabled: Boolean,
        val dateTag: String = "",
    ) {
        /** Заглушка для расчёта isOnAir (координаты не важны). */
        val entry: Eibi.Entry?
            get() = Eibi.Entry(
                freqKhz = freqKhz, band = "", mode = mode, onUtc = onUtc, offUtc = offUtc,
                country = country, language = "", lat = 0.0, lon = 0.0, power = 0,
                station = station, days = days,
            )
    }

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadAlarms(): List<Alarm> {
        val raw = prefs().getString(K_ALARMS, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 9) return@mapNotNull null
            Alarm(
                id = f[0].toLongOrNull() ?: return@mapNotNull null,
                freqKhz = f[1].toIntOrNull() ?: return@mapNotNull null,
                station = f[2],
                country = f[3],
                mode = f[4],
                onUtc = f[5].toIntOrNull() ?: return@mapNotNull null,
                offUtc = f[6].toIntOrNull() ?: return@mapNotNull null,
                days = f[7],
                enabled = f[8] == "1",
            )
        }
    }

    private fun saveAlarms(list: List<Alarm>) {
        val text = list.joinToString("\n") {
            listOf(
                it.id, it.freqKhz, it.station, it.country, it.mode,
                it.onUtc, it.offUtc, it.days, if (it.enabled) "1" else "0"
            ).joinToString("\t")
        }
        prefs().edit().putString(K_ALARMS, text).apply()
    }

    /** Публичный API для UI: список будильников. */
    fun alarms(): List<Alarm> = loadAlarms()

    fun addAlarm(a: Alarm) {
        val list = loadAlarms().toMutableList()
        list.removeAll { it.id == a.id }
        list.add(a)
        saveAlarms(list)
    }

    fun removeAlarm(id: Long) {
        saveAlarms(loadAlarms().filter { it.id != id })
    }

    private fun loadFired(): Set<String> =
        prefs().getStringSet("fired", emptySet()) ?: emptySet()

    private fun saveFired(set: Set<String>) {
        prefs().edit().putStringSet("fired", set).apply()
    }

    private fun currentUtcMinutes(): Int {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    /** День недели UTC: 1=Пн … 7=Вс (как в EiBi). */
    private fun currentUtcDayOfWeek(): Int {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        // Calendar: SUNDAY=1 … SATURDAY=7 → EiBi: Mo=1 … Su=7
        return when (c.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1; Calendar.TUESDAY -> 2; Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4; Calendar.FRIDAY -> 5; Calendar.SATURDAY -> 6
            else -> 7
        }
    }
}
