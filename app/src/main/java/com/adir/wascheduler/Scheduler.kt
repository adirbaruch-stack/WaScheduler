package com.adir.wascheduler

import android.app.*
import android.content.*
import kotlinx.coroutines.*
import java.time.*

object Scheduler {
    fun nextTime(t: Task, now: ZonedDateTime = ZonedDateTime.now()): Long =
        (0L..7L).asSequence()
            .map { ZonedDateTime.of(now.toLocalDate().plusDays(it), LocalTime.of(t.hour, t.minute), now.zone) }
            .first { it.isAfter(now) && (t.days == 0 || t.days and (1 shl (it.dayOfWeek.value - 1)) != 0) }
            .toInstant().toEpochMilli()

    private fun pending(c: Context, id: Int) = PendingIntent.getBroadcast(
        c, id, Intent(c, AlarmReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    suspend fun schedule(c: Context, task: Task) {
        val t = task.copy(enabled = true, nextAt = nextTime(task))
        val id = Db.dao(c).save(t).toInt().let { if (t.id != 0) t.id else it }
        val am = c.getSystemService(AlarmManager::class.java)
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.nextAt, pending(c, id))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.nextAt, pending(c, id))
        }
    }

    suspend fun cancel(c: Context, t: Task) {
        c.getSystemService(AlarmManager::class.java).cancel(pending(c, t.id))
        Db.dao(c).save(t.copy(enabled = false))
    }
}

fun notify(c: Context, id: Int, text: String, open: Intent? = null) {
    val nm = c.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("s", "שליחות", NotificationManager.IMPORTANCE_HIGH))
    val b = Notification.Builder(c, "s").setSmallIcon(android.R.drawable.ic_menu_send)
        .setContentTitle("תזמון הודעות").setContentText(text).setAutoCancel(true)
    if (open != null) b.setContentIntent(
        PendingIntent.getActivity(c, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    )
    nm.notify(id, b.build())
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val id = intent.getIntExtra("id", 0)
                if (id != 0) fire(c, id) else restore(c)
            } finally { result.finish() }
        }
    }

    private suspend fun fire(c: Context, id: Int) {
        val t = Db.dao(c).get(id)?.takeIf { it.enabled } ?: return
        if (t.days == 0) Db.dao(c).save(t.copy(enabled = false)) else Scheduler.schedule(c, t)
        val service = SendService.instance
        if (service != null) service.start(t)
        else notify(c, id, "שירות הנגישות כבוי. לחץ ושלח ידנית", whatsappIntent(t))
    }

    private suspend fun restore(c: Context) {
        Db.dao(c).all().filter { it.enabled }.forEach {
            if (it.days == 0 && it.nextAt <= System.currentTimeMillis()) {
                Db.dao(c).save(it.copy(enabled = false))
                notify(c, it.id, "הודעה חד פעמית לא נשלחה. לחץ ושלח ידנית", whatsappIntent(it))
            } else Scheduler.schedule(c, it)
        }
    }
}
