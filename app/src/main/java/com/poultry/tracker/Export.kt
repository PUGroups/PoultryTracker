package com.poultry.tracker

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** تصدير سيرورة العمل الكاملة لمستودع واحد كملف CSV يفتح في Excel */
object Exporter {

    suspend fun exportWarehouse(ctx: Context, w: Warehouse) {
        val dao = PoultryDb.get(ctx).dao()
        val cycles = dao.cyclesOf(w.id).sortedBy { it.startEpochDay }
        val sb = StringBuilder("\uFEFF") // BOM حتى يقرأ Excel العربية بشكل صحيح

        fun row(vararg v: Any?) {
            sb.append(v.joinToString(",") { x ->
                val s = when (x) { null -> ""; is Double -> num(x); else -> x.toString() }
                "\"" + s.replace("\"", "\"\"") + "\""
            }).append("\r\n")
        }

        row("المستودع", w.name)
        row("تاريخ التصدير", Dates.format(Dates.todayEpoch()))
        row("النوع", w.typeLabel, "الطول×العرض×الارتفاع (م)", "${num(w.length)}×${num(w.width)}×${num(w.height)}", "المساحة (م²)", num(w.area))
        row("مبردات", w.coolers, "مراوح", w.fans, "لمبات LED", w.leds)
        row()

        for (c in cycles) {
            val days = dao.daysOnce(c.id).associateBy { it.day.dayNumber }
            row("الدورة", c.name, "البداية", Dates.format(c.startEpochDay), "عدد الكتاكيت", c.initialBirds,
                "الحالة", if (c.isActive) "جارية" else "مُباعة في ${Dates.format(c.soldEpochDay!!)}")
            row("اليوم", "التاريخ", "النوع", "العدد في البداية", "الميت", "المتبقي",
                "الأكل المنتهي (كغ)",
                "اسطوانات غاز انتهت", "مصروف العامل (دج)", "ملاحظة المصروف", "الأدوية", "ملاحظات اليوم")

            var birds = c.initialBirds
            var missing = 0
            var dead = 0; var feed = 0.0; var gas = 0; var expense = 0.0
            var litterBags = 0; var litterCost = 0.0; var sick = 0; var cleanings = 0
            for (n in 1..c.age) {
                val r = days[n]
                val start = birds
                val dd = r?.day?.dead ?: 0
                val mm = r?.day?.missing ?: 0
                birds -= dd + mm
                dead += dd; missing += mm
                if (r != null) {
                    feed += r.day.feedConsumed; gas += r.day.gasCylinders; expense += r.day.expense
                    r.notes.forEach { n ->
                        when (n.kind) {
                            NoteKind.LITTER -> { litterBags += n.count; litterCost += n.amount }
                            NoteKind.DISEASE -> sick += n.count
                            NoteKind.CLEANING -> cleanings++
                            else -> {}
                        }
                    }
                }
                val notesTxt = (listOfNotNull(r?.day?.occupiedLength?.takeIf { it > 0 }?.let { "توسعة إلى ${num(it)} م" }) +
                    (r?.notes?.map { noteText(it) } ?: emptyList())).joinToString(" | ")
                val meds = r?.meds?.joinToString(" | ") { m ->
                    buildString {
                        append("${m.type.label}: ${m.name}")
                        if (m.amount > 0) append(" ${num(m.amount)}${m.unit}/${num(m.perLiters)}ل")
                        if (m.waterLiters > 0) append(" ماء ${num(m.waterLiters)}ل = ${num(m.required)}${m.unit}")
                        if (m.dose.isNotBlank()) append(" (${m.dose})")
                    }
                } ?: ""
                row(n, Dates.format(c.startEpochDay + n - 1), birdLabel(n), start, dd, birds,
                    r?.day?.feedConsumed,
                    r?.day?.gasCylinders, r?.day?.expense, r?.day?.expenseNote, meds, notesTxt)
            }
            row()
            row("ملخص الدورة")
            days.values.filter { it.day.avgWeight > 0 }.maxByOrNull { it.day.dayNumber }?.let { wr ->
                row("آخر وزن للعيّنة (غ)", wr.day.avgWeight, "اليوم", wr.day.dayNumber, "المعيار التقريبي (غ)", refWeight(wr.day.dayNumber))
            }
            if (Role.isOwner) {
                val res = cycleResult(c, days.values, dao.expensesOnce(c.id), w)
                row("ثمن الكتاكيت", res.chicks, "العلف", res.feed, "الغاز", res.gas, "الأدوية", res.meds)
                row("النجارة والتبن", res.litter, "مصروف العامل", res.worker, "مصاريف أخرى", res.other)
                row("الكهرباء (ك.و.س)", num(res.kwh), "ثمن الكهرباء", res.electricity)
                row("مجموع التكاليف", res.costs, "الربح الصافي", if (c.isActive) "" else res.profit)
            }
            row("إجمالي الميت", dead, "نسبة النفوق %",
                if (c.initialBirds > 0) num(dead * 100.0 / c.initialBirds) else "")
            row("إجمالي الأكل المستهلك (كغ)", feed, "الأكل لكل طائر حي (كغ)", if (birds > 0) num(feed / birds) else "")
            if (!w.cityGas) row("إجمالي اسطوانات الغاز المنتهية", gas)
            row("إجمالي مصروف العامل (دج)", expense)
            row("نجارة الحطب (كيس)", litterBags, "ثمن النجارة (دج)", if (Role.isOwner) litterCost else "")
            row("حالات المرض المسجّلة", sick, "مرات التنظيف", cleanings)
            if (!c.isActive && Role.isOwner) {
                row("المُباع", c.soldCount, "مبلغ البيع (دج)", c.soldAmount)
                row("المتبقي حسب السجل", birds, "المفقود عند البيع (اختفى / أكلته حيوانات)", birds - c.soldCount)
                row("الصافي بعد مصروف العامل والنجارة (دج)", c.soldAmount - expense - litterCost)
            }
            row(); row()
        }

        // سجل التوصيلات والمخزون الحالي
        val dels = dao.deliveriesOnce(w.id)
        row("سجل التوصيلات")
        row("التاريخ", "النوع", "الصنف", "الكمية", "الوحدة", "الثمن (دج)", "ملاحظة")
        dels.forEach { dl -> row(Dates.format(dl.epochDay), dl.kind.label, dl.itemName, dl.quantity, dl.unit, if (Role.isOwner) dl.price else "", dl.note) }
        row()
        row("ملخص التوصيلات")
        dels.groupBy { it.kind to it.itemName.trim().lowercase() }.forEach { (_, all) ->
            val ds = all.filter { it.quantity > 0 }; val sh = all.filter { it.quantity < 0 }.sumOf { -it.quantity }
            row(all.first().itemName, "${num(ds.sumOf { it.quantity })} ${all.first().unit}", "عدد الدفعات", ds.size,
                "إجمالي الثمن (دج)", if (Role.isOwner) ds.sumOf { it.price } else "", "الناقص", if (sh > 0) "${num(sh)} ${all.first().unit}" else "")
        }
        row()
        val allDays = cycles.flatMap { dao.daysOnce(it.id) }
        row("المخزون الحالي")
        row("العلف (كغ)", dels.filter { it.kind == StockKind.FEED }.sumOf { it.quantity } - allDays.sumOf { it.day.feedConsumed })
        if (!w.cityGas) row("اسطوانات الغاز الممتلئة",
            dels.filter { it.kind == StockKind.GAS }.sumOf { it.quantity } - allDays.sumOf { it.day.gasCylinders })
        listOf(StockKind.LITTER to NoteKind.LITTER, StockKind.STRAW to NoteKind.STRAW).forEach { (k, nk) ->
            val got = dels.filter { it.kind == k }.sumOf { it.quantity }
            if (got > 0) row("${k.label} (${k.unit})", got - allDays.flatMap { it.notes }.filter { it.kind == nk }.sumOf { it.count })
        }
        dels.filter { it.kind == StockKind.MEDICINE }.groupBy { it.itemName.trim().lowercase() }.forEach { (k, ds) ->
            val used = allDays.flatMap { it.meds }.filter { it.name.trim().lowercase() == k }.sumOf { it.consumed }
            row(ds.first().itemName, "${num(ds.sumOf { it.quantity } - used)} ${ds.first().unit}")
        }

        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val safe = w.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "warehouse" }
        val file = File(dir, "${safe}_${Dates.format(Dates.todayEpoch())}.csv")
        file.writeText(sb.toString())

        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "سجل المستودع: ${w.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "تصدير سجل ${w.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun num(x: Double) =
        if (x % 1.0 == 0.0) x.toLong().toString()
        else "%.2f".format(java.util.Locale.US, x).trimEnd('0').trimEnd('.')
}
