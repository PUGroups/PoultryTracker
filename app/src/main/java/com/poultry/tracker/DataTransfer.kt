package com.poultry.tracker

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ملف بيانات المستودع: العامل يصدّره ويرسله، وصاحب العمل يستورده في نسخته.
 * الاستيراد يدمج ولا يكرر: الأيام تُستبدل بنسخة العامل، والتوصيلات تُضاف إن لم تكن موجودة،
 * وبيانات صاحب العمل (البيع، الأثمان، الناقص) تبقى كما هي.
 */
object DataTransfer {
    private const val FORMAT = "poultry-tracker"
    private const val VERSION = 1

    data class Result(val warehouse: String, val cycles: Int, val days: Int, val deliveries: Int)

    // ---------------- التصدير ----------------
    suspend fun export(ctx: Context, w: Warehouse) {
        val dao = PoultryDb.get(ctx).dao()
        val root = JSONObject()
            .put("format", FORMAT).put("version", VERSION)
            .put("exportedAt", Dates.format(Dates.todayEpoch()))
            .put("from", if (Role.isOwner) "owner" else "worker")
            .put("warehouse", JSONObject().put("name", w.name).put("cityGas", w.cityGas))

        val cycles = JSONArray()
        for (c in dao.cyclesOf(w.id)) {
            val days = JSONArray()
            for (d in dao.daysOnce(c.id)) {
                val r = d.day
                days.put(JSONObject()
                    .put("dayNumber", r.dayNumber).put("feedConsumed", r.feedConsumed)
                    .put("gasCylinders", r.gasCylinders).put("dead", r.dead)
                    .put("expense", r.expense).put("expenseNote", r.expenseNote)
                    .put("meds", JSONArray().apply {
                        d.meds.forEach { m ->
                            put(JSONObject().put("name", m.name).put("dose", m.dose).put("type", m.type.name)
                                .put("amount", m.amount).put("unit", m.unit).put("perLiters", m.perLiters)
                                .put("waterLiters", m.waterLiters))
                        }
                    })
                    .put("notes", JSONArray().apply {
                        d.notes.forEach { n ->
                            put(JSONObject().put("kind", n.kind.name).put("title", n.title).put("count", n.count)
                                .put("amount", if (Role.isOwner) n.amount else 0.0).put("note", n.note))
                        }
                    }))
            }
            cycles.put(JSONObject()
                .put("name", c.name).put("startEpochDay", c.startEpochDay).put("initialBirds", c.initialBirds)
                .put("days", days))
        }
        root.put("cycles", cycles)

        root.put("deliveries", JSONArray().apply {
            dao.deliveriesOnce(w.id).filter { Role.isOwner || it.quantity > 0 }.forEach { d ->
                put(JSONObject().put("epochDay", d.epochDay).put("kind", d.kind.name).put("itemName", d.itemName)
                    .put("quantity", d.quantity).put("unit", d.unit)
                    .put("price", if (Role.isOwner) d.price else 0.0).put("note", d.note))
            }
        })

        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val safe = w.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "warehouse" }
        val file = File(dir, "بيانات_${safe}_${Dates.format(Dates.todayEpoch())}.json")
        file.writeText(root.toString(1))

        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "بيانات المستودع: ${w.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "إرسال بيانات ${w.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---------------- الاستيراد ----------------
    suspend fun import(ctx: Context, uri: Uri): Result {
        val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: error("تعذّر فتح الملف")
        val root = JSONObject(text)
        require(root.optString("format") == FORMAT) { "هذا ليس ملف بيانات الدواجن" }

        val dao = PoultryDb.get(ctx).dao()
        val wj = root.getJSONObject("warehouse")
        val wName = wj.getString("name")
        val w = dao.warehouseByName(wName)
            ?: Warehouse(id = dao.insertWarehouse(Warehouse(name = wName, cityGas = wj.optBoolean("cityGas"))),
                name = wName, cityGas = wj.optBoolean("cityGas"))

        var nCycles = 0; var nDays = 0; var nDel = 0
        val cycles = root.getJSONArray("cycles")
        for (i in 0 until cycles.length()) {
            val cj = cycles.getJSONObject(i)
            val start = cj.getLong("startEpochDay")
            val cycleId = dao.cycleByStart(w.id, start)?.id ?: run {
                nCycles++
                dao.insertCycle(Cycle(warehouseId = w.id, name = cj.getString("name"),
                    startEpochDay = start, initialBirds = cj.getInt("initialBirds")))
            }
            val days = cj.getJSONArray("days")
            for (j in 0 until days.length()) {
                val dj = days.getJSONObject(j)
                val num = dj.getInt("dayNumber")
                dao.deleteDayAt(cycleId, num)   // نسخة العامل تحلّ محل اليوم (الأدوية والملاحظات تُحذف معه)
                val dayId = dao.insertDay(DayRecord(
                    cycleId = cycleId, dayNumber = num,
                    feedConsumed = dj.optDouble("feedConsumed", 0.0), gasCylinders = dj.optInt("gasCylinders"),
                    dead = dj.optInt("dead"), expense = dj.optDouble("expense", 0.0),
                    expenseNote = dj.optString("expenseNote")))
                dj.optJSONArray("meds")?.let { a ->
                    for (k in 0 until a.length()) {
                        val m = a.getJSONObject(k)
                        dao.insertMed(Medicine(dayId = dayId, name = m.getString("name"), dose = m.optString("dose"),
                            type = runCatching { MedType.valueOf(m.getString("type")) }.getOrDefault(MedType.TREATMENT),
                            amount = m.optDouble("amount", 0.0), unit = m.optString("unit", "غ"),
                            perLiters = m.optDouble("perLiters", 100.0), waterLiters = m.optDouble("waterLiters", 0.0)))
                    }
                }
                dj.optJSONArray("notes")?.let { a ->
                    for (k in 0 until a.length()) {
                        val n = a.getJSONObject(k)
                        val kind = runCatching { NoteKind.valueOf(n.getString("kind")) }.getOrNull() ?: continue
                        dao.insertNote(DayNote(dayId = dayId, kind = kind, title = n.optString("title"),
                            count = n.optInt("count"), amount = n.optDouble("amount", 0.0), note = n.optString("note")))
                    }
                }
                nDays++
            }
        }

        val existing = dao.deliveriesOnce(w.id)
        val dels = root.optJSONArray("deliveries") ?: JSONArray()
        for (i in 0 until dels.length()) {
            val d = dels.getJSONObject(i)
            val kind = runCatching { StockKind.valueOf(d.getString("kind")) }.getOrNull() ?: continue
            val day = d.getLong("epochDay"); val name = d.getString("itemName"); val q = d.getDouble("quantity")
            val dup = existing.any { it.epochDay == day && it.kind == kind &&
                it.itemName.trim().equals(name.trim(), true) && kotlin.math.abs(it.quantity - q) < 1e-6 }
            if (!dup) {
                dao.insertDelivery(Delivery(warehouseId = w.id, epochDay = day, kind = kind, itemName = name,
                    quantity = q, unit = d.optString("unit"), price = d.optDouble("price", 0.0), note = d.optString("note")))
                nDel++
            }
        }
        return Result(wName, nCycles, nDays, nDel)
    }
}
