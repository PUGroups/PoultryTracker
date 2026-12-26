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

            if (age in VACCINE_DAYS) notifyOnce("vac_${w.id}", tr("موعد الفكسين اليوم", "Vaccine due today"), tr("${w.name}: اليوم $age — لا تنسَ الفكسين", "${w.name}: day $age — do not forget the vaccine"))
            else if (age + 1 in VACCINE_DAYS) notifyOnce("vac1_${w.id}", tr("الفكسين غداً", "Vaccine tomorrow"), tr("${w.name}: غداً اليوم ${age + 1} موعد الفكسين", "${w.name}: tomorrow, day ${age + 1}, is vaccine day"))

            if (age == c.drinkerSwitchDay + 1) notifyOnce("drink_${w.id}", tr("الشربات الأوتوماتيكية", "Automatic drinkers"), tr("${w.name}: اليوم $age ابدأ الشربات الأوتوماتيكية", "${w.name}: day $age start automatic drinkers"))
            else if (age == c.drinkerSwitchDay) notifyOnce("drink1_${w.id}", tr("الشربات غداً", "Drinkers tomorrow"), tr("${w.name}: غداً الانتقال من الشربات المحمولة إلى الأوتوماتيكية", "${w.name}: tomorrow switch from portable to automatic drinkers"))

            if (age == c.expectedDays) notifyOnce("sale_${w.id}", tr("موعد البيع المتوقع", "Expected sale date"),
                tr("${w.name}: بلغت ${c.breed.label} مدة التربية المتوقعة (${c.expectedDays} يوم)", "${w.name}: ${c.breed.label} reached the expected rearing period (${c.expectedDays} days)"))

            val todayRec = mine.firstOrNull { it.day.dayNumber == age }
            if (todayRec == null && hour >= Settings.reminderHour)
                notifyOnce("rec_${w.id}", tr("لم يُسجَّل اليوم", "Day not recorded"), tr("${w.name}: سجّل الميت والأكل لليوم $age", "${w.name}: record dead and feed for day $age"))

            if (todayRec != null) {
                var birds = c.initialBirds
                mine.filter { it.day.dayNumber < age }.forEach { birds -= it.day.dead + it.day.missing }
                if (Settings.isHighMortality(todayRec.day.dead, birds))
                    notifyOnce("mort_${w.id}", tr("نفوق مرتفع", "High mortality"), tr("${w.name}: ${todayRec.day.dead} ميت اليوم (${"%.1f".format(todayRec.day.dead * 100.0 / birds)}%)", "${w.name}: ${todayRec.day.dead} dead today (${"%.1f".format(todayRec.day.dead * 100.0 / birds)}%)"))
            }

            val low = buildStock(w, c, allDays, dao.deliveriesOnce(w.id)).filter { it.isLow && it.received > 0 }
            if (low.isNotEmpty())
                notifyOnce("low_${w.id}", tr("اطلب التوصيل", "Request delivery"), "${w.name}: " + low.joinToString(tr("، ", ", ")) { l ->
                    tv(l.name) + (l.daysLeft?.let { tr(" (يكفي ${"%.1f".format(it)} يوم)", " (lasts ${"%.1f".format(it)} days)") } ?: tr(" (نفد)", " (out)"))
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
            val ch = NotificationChannel(CHANNEL, tr("تنبيهات المستودع", "Warehouse alerts"), NotificationManager.IMPORTANCE_DEFAULT)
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
