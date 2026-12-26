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

        row(tr("المستودع", "Warehouse"), w.name)
        row(tr("تاريخ التصدير", "Export date"), Dates.format(Dates.todayEpoch()))
        row(tr("النوع", "Type"), w.typeLabel, tr("الطول×العرض×الارتفاع (م)", "Length×Width×Height (m)"), "${num(w.length)}×${num(w.width)}×${num(w.height)}", tr("المساحة (م²)", "Area (m²)"), num(w.area))
        row(tr("مبردات", "Coolers"), w.coolers, tr("مراوح", "Fans"), w.fans, tr("لمبات LED", "LED bulbs"), w.leds)
        row()

        for (c in cycles) {
            val days = dao.daysOnce(c.id).associateBy { it.day.dayNumber }
            row(tr("الدورة", "Cycle"), c.name, tr("البداية", "Start"), Dates.format(c.startEpochDay), tr("عدد الكتاكيت", "Chicks count"), c.initialBirds,
                tr("الحالة", "Status"), if (c.isActive) tr("جارية", "Active") else tr("مُباعة في ${Dates.format(c.soldEpochDay!!)}", "Sold on ${Dates.format(c.soldEpochDay!!)}"))
            row(tr("اليوم", "Day"), tr("التاريخ", "Date"), tr("النوع", "Type"), tr("العدد في البداية", "Count at start"), tr("الميت", "Dead"), tr("المتبقي", "Remaining"),
                tr("الأكل المنتهي (كغ)", "Feed used (kg)"),
                tr("اسطوانات غاز انتهت", "Gas cylinders emptied"), tr("مصروف العامل (دج)", "Worker expense (DA)"), tr("ملاحظة المصروف", "Expense note"), tr("الأدوية", "Medicines"), tr("ملاحظات اليوم", "Day notes"))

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
                val notesTxt = (listOfNotNull(r?.day?.occupiedLength?.takeIf { it > 0 }?.let { tr("توسعة إلى ${num(it)} م", "Expansion to ${num(it)} m") }) +
                    (r?.notes?.map { noteText(it) } ?: emptyList())).joinToString(" | ")
                val meds = r?.meds?.joinToString(" | ") { m ->
                    buildString {
                        append("${m.type.label}: ${m.name}")
                        if (m.amount > 0) append(tr(" ${num(m.amount)}${tv(m.unit)}/${num(m.perLiters)}ل", " ${num(m.amount)}${tv(m.unit)}/${num(m.perLiters)}L"))
                        if (m.waterLiters > 0) append(tr(" ماء ${num(m.waterLiters)}ل = ${num(m.required)}${tv(m.unit)}", " water ${num(m.waterLiters)}L = ${num(m.required)}${tv(m.unit)}"))
                        if (m.dose.isNotBlank()) append(" (${m.dose})")
                    }
                } ?: ""
                row(n, Dates.format(c.startEpochDay + n - 1), birdLabel(n, c.breed), start, dd, birds,
                    r?.day?.feedConsumed,
                    r?.day?.gasCylinders, r?.day?.expense, r?.day?.expenseNote, meds, notesTxt)
            }
            row()
            row(tr("ملخص الدورة", "Cycle summary"))
            days.values.filter { it.day.avgWeight > 0 }.maxByOrNull { it.day.dayNumber }?.let { wr ->
                row(tr("آخر وزن للعيّنة (غ)", "Last sample weight (g)"), wr.day.avgWeight, tr("اليوم", "Day"), wr.day.dayNumber, tr("المعيار التقريبي (غ)", "Approx. reference (g)"), refWeight(wr.day.dayNumber, c.breed))
            }
            if (Role.isOwner) {
                val res = cycleResult(c, days.values, dao.expensesOnce(c.id), w)
                row(tr("ثمن الكتاكيت", "Chicks cost"), res.chicks, "العلف", res.feed, tr("الغاز", "Gas"), res.gas, tr("الأدوية", "Medicines"), res.meds)
                row(tr("النجارة والتبن", "Shavings & straw"), res.litter, tr("مصروف العامل", "Worker expense"), res.worker, tr("مصاريف أخرى", "Other expenses"), res.other)
                row(tr("الكهرباء (ك.و.س)", "Electricity (kWh)"), num(res.kwh), tr("ثمن الكهرباء", "Electricity cost"), res.electricity)
                row(tr("مجموع التكاليف", "Total costs"), res.costs, tr("الربح الصافي", "Net profit"), if (c.isActive) "" else res.profit)
            }
            row(tr("إجمالي الميت", "Total dead"), dead, tr("نسبة النفوق %", "Mortality %"),
                if (c.initialBirds > 0) num(dead * 100.0 / c.initialBirds) else "")
            row(tr("إجمالي الأكل المستهلك (كغ)", "Total feed used (kg)"), feed, tr("الأكل لكل طائر حي (كغ)", "Feed per live bird (kg)"), if (birds > 0) num(feed / birds) else "")
            if (!w.cityGas) row(tr("إجمالي اسطوانات الغاز المنتهية", "Total gas cylinders emptied"), gas)
            row(tr("إجمالي مصروف العامل (دج)", "Total worker expense (DA)"), expense)
            row(tr("نجارة الحطب (كيس)", "Wood shavings (bags)"), litterBags, tr("ثمن النجارة (دج)", "Shavings cost (DA)"), if (Role.isOwner) litterCost else "")
            row(tr("حالات المرض المسجّلة", "Recorded disease cases"), sick, tr("مرات التنظيف", "Cleanings"), cleanings)
            if (!c.isActive && Role.isOwner) {
                row(tr("المُباع", "Sold"), c.soldCount, tr("مبلغ البيع (دج)", "Sale amount (DA)"), c.soldAmount)
                row(tr("المتبقي حسب السجل", "Remaining per records"), birds, tr("المفقود عند البيع (اختفى / أكلته حيوانات)", "Missing at sale (disappeared / eaten by animals)"), birds - c.soldCount)
                row(tr("الصافي بعد مصروف العامل والنجارة (دج)", "Net after worker expense and shavings (DA)"), c.soldAmount - expense - litterCost)
            }
            row(); row()
        }

        // سجل التوصيلات والمخزون الحالي
        val dels = dao.deliveriesOnce(w.id)
        row(tr("سجل التوصيلات", "Deliveries log"))
        row(tr("التاريخ", "Date"), tr("النوع", "Type"), tr("الصنف", "Item"), tr("الكمية", "Quantity"), tr("الوحدة", "Unit"), tr("الثمن (دج)", "Price (DA)"), tr("ملاحظة", "Note"))
        dels.forEach { dl -> row(Dates.format(dl.epochDay), dl.kind.label, tv(dl.itemName), dl.quantity, dl.unit, if (Role.isOwner) dl.price else "", dl.note) }
        row()
        row(tr("ملخص التوصيلات", "Deliveries summary"))
        dels.groupBy { it.kind to tv(it.itemName).trim().lowercase() }.forEach { (_, all) ->
            val ds = all.filter { it.quantity > 0 }; val sh = all.filter { it.quantity < 0 }.sumOf { -it.quantity }
            row(tv(all.first().itemName), "${num(ds.sumOf { it.quantity })} ${tv(all.first().unit)}", tr("عدد الدفعات", "Batches"), ds.size,
                tr("إجمالي الثمن (دج)", "Total price (DA)"), if (Role.isOwner) ds.sumOf { it.price } else "", tr("الناقص", "Shortage"), if (sh > 0) "${num(sh)} ${tv(all.first().unit)}" else "")
        }
        row()
        val allDays = cycles.flatMap { dao.daysOnce(it.id) }
        row(tr("المخزون الحالي", "Current stock"))
        row(tr("العلف (كغ)", "Feed (kg)"), dels.filter { it.kind == StockKind.FEED }.sumOf { it.quantity } - allDays.sumOf { it.day.feedConsumed })
        if (!w.cityGas) row(tr("اسطوانات الغاز الممتلئة", "Full gas cylinders"),
            dels.filter { it.kind == StockKind.GAS }.sumOf { it.quantity } - allDays.sumOf { it.day.gasCylinders })
        listOf(StockKind.LITTER to NoteKind.LITTER, StockKind.STRAW to NoteKind.STRAW).forEach { (k, nk) ->
            val got = dels.filter { it.kind == k }.sumOf { it.quantity }
            if (got > 0) row("${k.label} (${tv(k.unit)})", got - allDays.flatMap { it.notes }.filter { it.kind == nk }.sumOf { it.count })
        }
        dels.filter { it.kind == StockKind.MEDICINE }.groupBy { tv(it.itemName).trim().lowercase() }.forEach { (k, ds) ->
            val used = allDays.flatMap { it.meds }.filter { it.name.trim().lowercase() == k }.sumOf { it.consumed }
            row(tv(ds.first().itemName), "${num(ds.sumOf { it.quantity } - used)} ${tv(ds.first().unit)}")
        }

        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val safe = w.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "warehouse" }
        val file = File(dir, "${safe}_${Dates.format(Dates.todayEpoch())}.csv")
        file.writeText(sb.toString())

        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, tr("سجل المستودع: ${w.name}", "Warehouse log: ${w.name}"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, tr("تصدير سجل ${w.name}", "Export log ${w.name}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun num(x: Double) =
        if (x % 1.0 == 0.0) x.toLong().toString()
        else "%.2f".format(java.util.Locale.US, x).trimEnd('0').trimEnd('.')
}
