package com.poultry.tracker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.*
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * فحص دوري (كل 3 ساعات) يرسل إشعارات:
 *  - موعد الفكسين اليوم أو غداً
 *  - مخزون قارب على النفاد
 *  - اليوم لم يُسجَّل بعد (بعد ساعة التذكير)
 *  - نفوق مرتفع اليوم
 * كل إشعار يُرسل مرة واحدة في اليوم.
 */
class DailyCheckWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Role.init(ctx)
        if (!Settings.notifications) return Result.success()
        val dao = PoultryDb.get(ctx).dao()
        val today = Dates.todayEpoch()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val sent = ctx.getSharedPreferences("notified", Context.MODE_PRIVATE)

        fun notifyOnce(key: String, title: String, text: String) {
            val k = "${key}_$today"
            if (sent.getBoolean(k, false)) return
            Reminders.show(ctx, k.hashCode(), title, text)
            sent.edit().putBoolean(k, true).apply()
        }

        val cycles = dao.cyclesOnce()
        for (w in dao.warehousesOnce()) {
            val c = cycles.firstOrNull { it.warehouseId == w.id && it.isActive } ?: continue
            val allDays = cycles.filter { it.warehouseId == w.id }.flatMap { dao.daysOnce(it.id) }
            val mine = allDays.filter { it.day.cycleId == c.id }
            val age = c.age

            if (age in VACCINE_DAYS) notifyOnce("vac_${w.id}", "موعد الفكسين اليوم", "${w.name}: اليوم $age — لا تنسَ الفكسين")
            else if (age + 1 in VACCINE_DAYS) notifyOnce("vac1_${w.id}", "الفكسين غداً", "${w.name}: غداً اليوم ${age + 1} موعد الفكسين")

            if (age == c.drinkerSwitchDay + 1) notifyOnce("drink_${w.id}", "الشربات الأوتوماتيكية", "${w.name}: اليوم $age ابدأ الشربات الأوتوماتيكية")
            else if (age == c.drinkerSwitchDay) notifyOnce("drink1_${w.id}", "الشربات غداً", "${w.name}: غداً الانتقال من الشربات المحمولة إلى الأوتوماتيكية")

            val todayRec = mine.firstOrNull { it.day.dayNumber == age }
            if (todayRec == null && hour >= Settings.reminderHour)
                notifyOnce("rec_${w.id}", "لم يُسجَّل اليوم", "${w.name}: سجّل الميت والأكل لليوم $age")

            if (todayRec != null) {
                var birds = c.initialBirds
                mine.filter { it.day.dayNumber < age }.forEach { birds -= it.day.dead + it.day.missing }
                if (birds > 0 && todayRec.day.dead * 100.0 / birds > Settings.mortalityAlert)
                    notifyOnce("mort_${w.id}", "نفوق مرتفع", "${w.name}: ${todayRec.day.dead} ميت اليوم (${"%.1f".format(todayRec.day.dead * 100.0 / birds)}%)")
            }

            val low = buildStock(w, c, allDays, dao.deliveriesOnce(w.id)).filter { it.isLow && it.received > 0 }
            if (low.isNotEmpty())
                notifyOnce("low_${w.id}", "اطلب التوصيل", "${w.name}: " + low.joinToString("، ") { l ->
                    l.name + (l.daysLeft?.let { " (يكفي ${"%.1f".format(it)} يوم)" } ?: " (نفد)")
                })
        }
        return Result.success()
    }
}

object Reminders {
    private const val CHANNEL = "farm"

    fun schedule(ctx: Context) {
        createChannel(ctx)
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
            "daily-check", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DailyCheckWorker>(3, TimeUnit.HOURS).build())
    }

    private fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "تنبيهات المستودع", NotificationManager.IMPORTANCE_DEFAULT)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    fun show(ctx: Context, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setColor(0xFFB45309.toInt())
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }   // قد يرفض المستخدم الإذن
    }
}
