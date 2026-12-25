package com.poultry.tracker

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * ملف بيانات المستودع: العامل يصدّره ويرسله، وصاحب العمل يستورده في نسخته.
 * الاستيراد يدمج ولا يكرر: الأيام تُستبدل بنسخة العامل، والتوصيلات تُضاف إن لم تكن موجودة،
 * وبيانات صاحب العمل (البيع، الأثمان، الناقص) تبقى كما هي.
 */
object DataTransfer {
    private const val FORMAT = "poultry-tracker"
    private const val VERSION = 1

    data class Result(val warehouse: String, val cycles: Int, val days: Int, val deliveries: Int, val warnings: List<String>)

    // ---- تشفير بمفتاح المزرعة (AES-GCM): لا يُقرأ ولا يُعدَّل إلا برمز صاحب العمل ----
    private const val ENC_FORMAT = "poultry-tracker-enc"
    private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)

    private fun encrypt(plain: String, key: ByteArray): String {
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return JSONObject().put("format", ENC_FORMAT).put("v", 1).put("iv", b64(iv))
            .put("data", b64(c.doFinal(plain.toByteArray()))).toString()
    }
    private fun decrypt(wrapper: JSONObject, key: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(wrapper.getString("iv"))))
        return String(c.doFinal(unb64(wrapper.getString("data"))))
    }

    // ---------------- التصدير ----------------
    suspend fun export(ctx: Context, w: Warehouse) {
        val key = Role.farmKey() ?: error("يجب أن يضع صاحب العمل الرمز على هذا الهاتف أولاً")
        val dao = PoultryDb.get(ctx).dao()
        val root = JSONObject()
            .put("format", FORMAT).put("version", VERSION)
            .put("exportedAt", Dates.format(Dates.todayEpoch()))
            .put("from", if (Role.isOwner) "owner" else "worker")
            .put("installId", Role.installId).put("seq", Role.nextSeq())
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
        val file = File(dir, "بيانات_${safe}_${Dates.format(Dates.todayEpoch())}.ptdata")
        file.writeText(encrypt(root.toString(), key))

        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "بيانات المستودع: ${w.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "إرسال بيانات ${w.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---------------- الاستيراد ----------------
    /** تطبيق قائمة الأسعار على كل التوصيلات التي بلا ثمن */
    suspend fun applyPrices(ctx: Context): Int {
        val dao = PoultryDb.get(ctx).dao(); var n = 0
        dao.unpricedDeliveries().forEach { dl ->
            val p = Prices.costOf(dl.kind, dl.itemName, dl.quantity)
            if (p > 0) { dao.updateDelivery(dl.copy(price = p)); n++ }
        }
        return n
    }

    suspend fun import(ctx: Context, uri: Uri): Result {
        val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: error("تعذّر فتح الملف")
        val wrapper = runCatching { JSONObject(text) }.getOrNull()
        require(wrapper?.optString("format") == ENC_FORMAT) { "هذا ليس ملف بيانات محمياً من التطبيق" }
        val key = Role.farmKey() ?: error("لا يوجد رمز صاحب العمل على هذا الهاتف")
        val root = runCatching { JSONObject(decrypt(wrapper!!, key)) }.getOrElse {
            error("الملف غير موثوق: صُنع برمز مختلف عن رمزك أو عُدِّل بعد إرساله")
        }
        require(root.optString("format") == FORMAT) { "هذا ليس ملف بيانات الدواجن" }

        // كشف حذف البيانات وإعادة التثبيت، أو إرسال ملف قديم
        val warnings = mutableListOf<String>()
        val wNameIn = root.getJSONObject("warehouse").getString("name")
        val inst = root.optString("installId"); val seq = root.optLong("seq")
        val (lastInst, lastSeq) = Role.lastImport(wNameIn)
        if (lastInst != null && lastInst != inst)
            warnings += "الملف من تثبيت جديد للتطبيق على هاتف العامل: ربما حُذفت البيانات وأُعيد إدخالها. راجع الأرقام."
        else if (lastInst == inst && seq <= lastSeq)
            warnings += "هذا الملف أقدم من آخر ملف استوردته من نفس الهاتف."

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
                val given = d.optDouble("price", 0.0)
                val price = if (given > 0) given else if (q > 0) Prices.costOf(kind, name, q) else 0.0
                dao.insertDelivery(Delivery(warehouseId = w.id, epochDay = day, kind = kind, itemName = name,
                    quantity = q, unit = d.optString("unit"), price = price, note = d.optString("note")))
                nDel++
            }
        }
        Role.saveImport(wName, inst, maxOf(seq, if (lastInst == inst) lastSeq else 0))
        return Result(wName, nCycles, nDays, nDel, warnings)
    }
}
