package com.poultry.tracker

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * ملفات البيانات (ملف zip):
 *  - data.enc: البيانات مشفّرة AES-GCM بمفتاح مشتق من رمز صاحب العمل
 *  - photos/…: صور الأدوية والملاحظات
 *
 * نوعان:
 *  - "data": ملف مستودع يرسله العامل، يُدمج عند صاحب العمل دون تكرار
 *  - "backup": نسخة احتياطية كاملة لصاحب العمل (كل المستودعات، البيع، الأسعار)، تستبدل كل شيء عند الاستعادة
 */
object DataTransfer {
    private const val FORMAT = "poultry-tracker"
    private const val ENC_FORMAT = "poultry-tracker-enc"
    private const val VERSION = 2

    data class Result(val warehouse: String, val cycles: Int, val days: Int, val deliveries: Int, val warnings: List<String>)

    // ---------------- التشفير ----------------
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

    // ---------------- بناء البيانات ----------------
    private suspend fun warehouseJson(dao: PoultryDao, w: Warehouse, full: Boolean, photos: MutableSet<String>): JSONObject {
        fun photo(p: String?): JSONArray = JSONArray().apply {
            p.photoList().map { File(it) }.filter { it.exists() }.forEach { photos += it.absolutePath; put(it.name) }
        }

        val cycles = JSONArray()
        for (c in dao.cyclesOf(w.id)) {
            val days = JSONArray()
            for (d in dao.daysOnce(c.id)) {
                val r = d.day
                days.put(JSONObject()
                    .put("dayNumber", r.dayNumber).put("feedConsumed", r.feedConsumed)
                    .put("gasCylinders", r.gasCylinders).put("dead", r.dead).put("missing", r.missing)
                    .put("expense", r.expense).put("expenseNote", r.expenseNote).put("avgWeight", r.avgWeight)
                    .put("lightHours", r.lightHours).put("coolerHours", r.coolerHours).put("occupiedLength", r.occupiedLength).put("curtainGap", r.curtainGap)
                    .put("meds", JSONArray().apply {
                        d.meds.forEach { m ->
                            put(JSONObject().put("name", m.name).put("dose", m.dose).put("type", m.type.name)
                                .put("amount", m.amount).put("unit", m.unit).put("perLiters", m.perLiters)
                                .put("waterLiters", m.waterLiters).put("photos", photo(m.photoPath)))
                        }
                    })
                    .put("notes", JSONArray().apply {
                        d.notes.forEach { n ->
                            put(JSONObject().put("kind", n.kind.name).put("title", n.title).put("count", n.count)
                                .put("amount", if (full) n.amount else 0.0).put("note", n.note)
                                .put("photos", photo(n.photoPath)))
                        }
                    }))
            }
            val cj = JSONObject().put("name", c.name).put("startEpochDay", c.startEpochDay)
                .put("initialBirds", c.initialBirds).put("drinkerSwitchDay", c.drinkerSwitchDay)
                .put("drinkerCount", c.drinkerCount).put("breedId", c.breedId).put("drinkerLiters", c.drinkerLiters).put("days", days)
            if (full) {
                cj.put("chickCost", c.chickCost)
                cj.put("expenses", JSONArray().apply {
                    dao.expensesOnce(c.id).forEach { e -> put(JSONObject().put("epochDay", e.epochDay).put("title", e.title).put("amount", e.amount)) }
                })
            }
            if (full && c.soldEpochDay != null)
                cj.put("soldEpochDay", c.soldEpochDay).put("soldCount", c.soldCount).put("soldAmount", c.soldAmount)
            cycles.put(cj)
        }

        val dels = JSONArray()
        dao.deliveriesOnce(w.id).filter { full || it.quantity > 0 }.forEach { d ->
            dels.put(JSONObject().put("uid", d.uid).put("epochDay", d.epochDay).put("kind", d.kind.name)
                .put("itemName", d.itemName).put("quantity", d.quantity).put("unit", d.unit)
                .put("price", if (full) d.price else 0.0).put("note", d.note).put("confirmed", d.confirmed)
                .put("photos", photo(d.photoPath)))
        }

        return JSONObject().put("uid", w.uid).put("name", w.name).put("cityGas", w.cityGas)
            .put("specs", JSONObject().put("buildType", w.buildType).put("length", w.length).put("width", w.width)
                .put("height", w.height).put("coolers", w.coolers).put("coolerWatts", w.coolerWatts)
                .put("fans", w.fans).put("fanWatts", w.fanWatts).put("leds", w.leds).put("ledWatts", w.ledWatts)
                .put("expansionStages", w.expansionStages).put("curtainGap", w.curtainGap))
            .put("cycles", cycles).put("deliveries", dels)
    }

    private fun writeZip(file: File, encrypted: String, photos: Set<String>) {
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            z.putNextEntry(ZipEntry("data.enc")); z.write(encrypted.toByteArray()); z.closeEntry()
            photos.forEach { p ->
                val f = File(p)
                z.putNextEntry(ZipEntry("photos/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
    }

    private fun share(ctx: Context, file: File, title: String) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun outFile(ctx: Context, name: String): File {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val safe = name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "data" }
        return File(dir, "${safe}_${Dates.format(Dates.todayEpoch())}.ptdata")
    }

    private fun header(kind: String) = JSONObject()
        .put("format", FORMAT).put("version", VERSION).put("kind", kind)
        .put("exportedAt", Dates.format(Dates.todayEpoch()))
        .put("from", if (Role.isOwner) "owner" else "worker")
        .put("installId", Role.installId).put("seq", Role.nextSeq())

    // ---------------- التصدير ----------------
    /** ملف مستودع واحد (يرسله العامل لصاحب العمل) */
    suspend fun export(ctx: Context, w: Warehouse) {
        val key = Role.farmKey() ?: error(tr("يجب أن يضع صاحب العمل الرمز على هذا الهاتف أولاً", "The owner must set the code on this phone first"))
        val dao = PoultryDb.get(ctx).dao()
        val photos = mutableSetOf<String>()
        val root = header("data").put("warehouses", JSONArray().put(warehouseJson(dao, w, Role.isOwner, photos)))
        val file = outFile(ctx, tr("بيانات_${w.name}", "data_${w.name}"))
        writeZip(file, encrypt(root.toString(), key), photos)
        share(ctx, file, tr("بيانات المستودع: ${w.name}", "Warehouse data: ${w.name}"))
    }

    /** نسخة احتياطية كاملة (صاحب العمل) */
    suspend fun backup(ctx: Context) {
        require(Role.isOwner) { tr("النسخة الاحتياطية لصاحب العمل", "Backup is for the owner") }
        val key = Role.farmKey() ?: error(tr("لا يوجد رمز", "No code"))
        val dao = PoultryDb.get(ctx).dao()
        val photos = mutableSetOf<String>()
        val ws = JSONArray()
        dao.warehousesOnce().forEach { ws.put(warehouseJson(dao, it, true, photos)) }
        val prices = JSONObject().apply { Prices.all().forEach { (k, v) -> put(k, v.toDouble()) } }
        val root = header("backup").put("warehouses", ws).put("prices", prices)
        val file = outFile(ctx, tr("نسخة_احتياطية", "backup"))
        writeZip(file, encrypt(root.toString(), key), photos)
        share(ctx, file, tr("نسخة احتياطية — متابعة الدواجن", "Backup — Poultry Tracker"))
    }

    // ---------------- القراءة ----------------
    private class Package(val root: JSONObject, val photos: Map<String, ByteArray>)

    private fun readPackage(ctx: Context, uri: Uri): Package {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error(tr("تعذّر فتح الملف", "Could not open the file"))
        var encText: String? = null
        val photos = mutableMapOf<String, ByteArray>()
        if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val data = z.readBytes()
                    when {
                        e.name == "data.enc" -> encText = String(data)
                        e.name.startsWith("photos/") -> photos[e.name.substringAfterLast('/')] = data
                    }
                }
            }
        } else encText = String(bytes)   // ملفات الإصدار السابق

        val wrapper = runCatching { JSONObject(encText ?: "") }.getOrNull()
        require(wrapper?.optString("format") == ENC_FORMAT) { tr("هذا ليس ملف بيانات محمياً من التطبيق", "This is not a protected app data file") }
        val key = Role.farmKey() ?: error(tr("لا يوجد رمز صاحب العمل على هذا الهاتف", "No owner code on this phone"))
        val root = runCatching { JSONObject(decrypt(wrapper!!, key)) }.getOrElse {
            error(tr("الملف غير موثوق: صُنع برمز مختلف عن رمزك أو عُدِّل بعد إرساله", "Untrusted file: made with a different code or modified after it was sent"))
        }
        require(root.optString("format") == FORMAT) { tr("هذا ليس ملف بيانات الدواجن", "This is not a poultry data file") }
        // تحويل ملفات الإصدار 1 (مستودع واحد)
        if (!root.has("warehouses") && root.has("warehouse")) {
            val w = root.getJSONObject("warehouse")
            w.put("cycles", root.optJSONArray("cycles") ?: JSONArray())
            w.put("deliveries", root.optJSONArray("deliveries") ?: JSONArray())
            root.put("warehouses", JSONArray().put(w))
        }
        return Package(root, photos)
    }

    private fun savePhoto(ctx: Context, pkg: Package, name: String?): String? {
        if (name.isNullOrEmpty()) return null
        val data = pkg.photos[name] ?: return null
        val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
        val f = File(dir, name)
        if (!f.exists()) f.writeBytes(data)
        return f.absolutePath
    }

    private fun Warehouse.withSpecs(j: JSONObject?): Warehouse = if (j == null) this else copy(
        buildType = j.optInt("buildType"), length = j.optDouble("length", 0.0), width = j.optDouble("width", 0.0),
        height = j.optDouble("height", 0.0), coolers = j.optInt("coolers"), coolerWatts = j.optDouble("coolerWatts", 0.0),
        fans = j.optInt("fans"), fanWatts = j.optDouble("fanWatts", 0.0), leds = j.optInt("leds"), ledWatts = j.optDouble("ledWatts", 0.0),
        expansionStages = j.optInt("expansionStages", 4), curtainGap = j.optDouble("curtainGap", 2.0))

    /** صور سطر (قائمة "photos" الجديدة أو "photo" القديمة) */
    private fun savePhotos(ctx: Context, pkg: Package, j: JSONObject): String? {
        val names = j.optJSONArray("photos")?.let { a -> (0 until a.length()).map { a.getString(it) } }
            ?: listOfNotNull(j.str("photo"))
        return names.mapNotNull { savePhoto(ctx, pkg, it) }.joinPhotos()
    }

    private fun JSONObject.str(k: String) = optString(k).takeIf { it.isNotEmpty() && it != "null" }

    /** إدخال أيام دورة (الأيام الموجودة تُستبدل) */
    private suspend fun writeDays(ctx: Context, dao: PoultryDao, pkg: Package, cycleId: Long, days: JSONArray): Int {
        for (j in 0 until days.length()) {
            val dj = days.getJSONObject(j)
            val num = dj.getInt("dayNumber")
            dao.deleteDayAt(cycleId, num)
            val dayId = dao.insertDay(DayRecord(
                cycleId = cycleId, dayNumber = num,
                feedConsumed = dj.optDouble("feedConsumed", 0.0), gasCylinders = dj.optInt("gasCylinders"),
                dead = dj.optInt("dead"), missing = dj.optInt("missing"),
                expense = dj.optDouble("expense", 0.0), expenseNote = dj.optString("expenseNote"),
                avgWeight = dj.optInt("avgWeight"),
                lightHours = dj.optDouble("lightHours", 0.0), coolerHours = dj.optDouble("coolerHours", 0.0),
                occupiedLength = dj.optDouble("occupiedLength", 0.0), curtainGap = dj.optDouble("curtainGap", 0.0)))
            dj.optJSONArray("meds")?.let { a ->
                for (k in 0 until a.length()) {
                    val m = a.getJSONObject(k)
                    dao.insertMed(Medicine(dayId = dayId, name = m.getString("name"), dose = m.optString("dose"),
                        type = runCatching { MedType.valueOf(m.getString("type")) }.getOrDefault(MedType.TREATMENT),
                        amount = m.optDouble("amount", 0.0), unit = m.optString("unit", "غ"),
                        perLiters = m.optDouble("perLiters", 100.0), waterLiters = m.optDouble("waterLiters", 0.0),
                        photoPath = savePhotos(ctx, pkg, m)))
                }
            }
            dj.optJSONArray("notes")?.let { a ->
                for (k in 0 until a.length()) {
                    val n = a.getJSONObject(k)
                    val kind = runCatching { NoteKind.valueOf(n.getString("kind")) }.getOrNull() ?: continue
                    dao.insertNote(DayNote(dayId = dayId, kind = kind, title = n.optString("title"),
                        count = n.optInt("count"), amount = n.optDouble("amount", 0.0), note = n.optString("note"),
                        photoPath = savePhotos(ctx, pkg, n)))
                }
            }
        }
        return days.length()
    }

    // ---------------- الاستيراد (دمج ملف العامل) ----------------
    suspend fun import(ctx: Context, uri: Uri): Result {
        val pkg = readPackage(ctx, uri)
        val root = pkg.root
        require(root.optString("kind", "data") != "backup") { tr("هذا ملف نسخة احتياطية: استعمل زر «استعادة»", "This is a backup file: use the Restore button") }
        val fromWorker = root.optString("from") != "owner"
        val dao = PoultryDb.get(ctx).dao()
        val warnings = mutableListOf<String>()
        var nCycles = 0; var nDays = 0; var nDel = 0
        val names = mutableListOf<String>()
        val inst = root.optString("installId"); val seq = root.optLong("seq")

        val ws = root.getJSONArray("warehouses")
        for (i in 0 until ws.length()) {
            val wj = ws.getJSONObject(i)
            val wName = wj.getString("name"); names += wName
            val wUid = wj.str("uid")

            // المطابقة بالمعرّف أولاً، ثم بالاسم (ويُعتمد معرّف العامل حتى لا يتأثر بتغيير الاسم لاحقاً)
            val w = wUid?.let { dao.warehouseByUid(it) }
                ?: dao.warehouseByName(wName)?.let { found ->
                    if (wUid != null && found.uid != wUid) found.copy(uid = wUid).also { dao.updateWarehouse(it) } else found
                }
                ?: Warehouse(name = wName, cityGas = wj.optBoolean("cityGas"), uid = wUid ?: java.util.UUID.randomUUID().toString())
                    .withSpecs(wj.optJSONObject("specs")).let { it.copy(id = dao.insertWarehouse(it)) }

            // كشف حذف البيانات وإعادة التثبيت، أو ملف قديم
            val trackKey = w.uid ?: wName
            val (lastInst, lastSeq) = Role.lastImport(trackKey)
            if (lastInst != null && lastInst != inst)
                warnings += tr("«$wName»: الملف من تثبيت جديد للتطبيق على هاتف العامل، ربما حُذفت البيانات وأُعيد إدخالها. راجع الأرقام.", "\"$wName\": file from a new app install on the worker phone, data may have been deleted and re-entered. Check the numbers.")
            else if (lastInst == inst && seq <= lastSeq)
                warnings += tr("«$wName»: هذا الملف أقدم من آخر ملف استوردته من نفس الهاتف.", "\"$wName\": this file is older than the last file imported from the same phone.")
            Role.saveImport(trackKey, inst, maxOf(seq, if (lastInst == inst) lastSeq else 0))

            val cycles = wj.getJSONArray("cycles")
            for (c in 0 until cycles.length()) {
                val cj = cycles.getJSONObject(c)
                val start = cj.getLong("startEpochDay")
                val cycleId = dao.cycleByStart(w.id, start)?.id ?: run {
                    nCycles++
                    dao.insertCycle(Cycle(warehouseId = w.id, name = cj.getString("name"),
                        startEpochDay = start, initialBirds = cj.getInt("initialBirds"),
                        drinkerSwitchDay = cj.optInt("drinkerSwitchDay", 7), breedId = cj.optInt("breedId")))
                }
                // يوم الشربات يحدده العامل أيضاً: نأخذ قيمته
                dao.cyclesOf(w.id).firstOrNull { it.id == cycleId }?.let { ex ->
                    val upd = ex.copy(drinkerSwitchDay = cj.optInt("drinkerSwitchDay", ex.drinkerSwitchDay),
                        drinkerCount = cj.optInt("drinkerCount", ex.drinkerCount), drinkerLiters = cj.optDouble("drinkerLiters", ex.drinkerLiters))
                    if (upd != ex) dao.updateCycle(upd)
                }
                nDays += writeDays(ctx, dao, pkg, cycleId, cj.getJSONArray("days"))
            }

            val existing = dao.deliveriesOnce(w.id)
            val dels = wj.optJSONArray("deliveries") ?: JSONArray()
            for (k in 0 until dels.length()) {
                val d = dels.getJSONObject(k)
                val kind = runCatching { StockKind.valueOf(d.getString("kind")) }.getOrNull() ?: continue
                val uid = d.str("uid")
                val day = d.getLong("epochDay"); val name = d.getString("itemName"); val q = d.getDouble("quantity")
                val dup = if (uid != null) existing.any { it.uid == uid }
                else existing.any { it.epochDay == day && it.kind == kind &&
                    it.itemName.trim().equals(name.trim(), true) && kotlin.math.abs(it.quantity - q) < 1e-6 }
                if (dup) continue
                val given = d.optDouble("price", 0.0)
                val price = if (given > 0) given else if (q > 0) Prices.costOf(kind, name, q) else 0.0
                dao.insertDelivery(Delivery(warehouseId = w.id, epochDay = day, kind = kind, itemName = name,
                    quantity = q, unit = d.optString("unit"), price = price, note = d.optString("note"),
                    confirmed = !fromWorker && d.optBoolean("confirmed", true),
                    uid = uid ?: java.util.UUID.randomUUID().toString(), photoPath = savePhotos(ctx, pkg, d)))
                nDel++
            }
        }
        return Result(names.joinToString(tr("، ", ", ")), nCycles, nDays, nDel, warnings)
    }

    // ---------------- الاستعادة (تستبدل كل البيانات) ----------------
    suspend fun restore(ctx: Context, uri: Uri): Result {
        require(Role.isOwner) { tr("الاستعادة لصاحب العمل", "Restore is for the owner") }
        val pkg = readPackage(ctx, uri)
        val root = pkg.root
        require(root.optString("kind") == "backup") { tr("هذا ليس ملف نسخة احتياطية", "This is not a backup file") }
        val db = PoultryDb.get(ctx)
        db.clearAllTables()
        val dao = db.dao()
        var nCycles = 0; var nDays = 0; var nDel = 0

        val ws = root.getJSONArray("warehouses")
        for (i in 0 until ws.length()) {
            val wj = ws.getJSONObject(i)
            val wid = dao.insertWarehouse(Warehouse(name = wj.getString("name"), cityGas = wj.optBoolean("cityGas"),
                uid = wj.str("uid") ?: java.util.UUID.randomUUID().toString()).withSpecs(wj.optJSONObject("specs")))
            val cycles = wj.getJSONArray("cycles")
            for (c in 0 until cycles.length()) {
                val cj = cycles.getJSONObject(c)
                val cid = dao.insertCycle(Cycle(warehouseId = wid, name = cj.getString("name"),
                    startEpochDay = cj.getLong("startEpochDay"), initialBirds = cj.getInt("initialBirds"),
                    soldEpochDay = if (cj.has("soldEpochDay")) cj.getLong("soldEpochDay") else null,
                    soldCount = cj.optInt("soldCount"), soldAmount = cj.optDouble("soldAmount", 0.0),
                    chickCost = cj.optDouble("chickCost", 0.0), drinkerSwitchDay = cj.optInt("drinkerSwitchDay", 7),
                    drinkerCount = cj.optInt("drinkerCount"), drinkerLiters = cj.optDouble("drinkerLiters", 0.0),
                    breedId = cj.optInt("breedId")))
                cj.optJSONArray("expenses")?.let { a ->
                    for (k in 0 until a.length()) {
                        val e = a.getJSONObject(k)
                        dao.insertExpense(Expense(cycleId = cid, epochDay = e.getLong("epochDay"), title = e.getString("title"), amount = e.getDouble("amount")))
                    }
                }
                nCycles++
                nDays += writeDays(ctx, dao, pkg, cid, cj.getJSONArray("days"))
            }
            val dels = wj.optJSONArray("deliveries") ?: JSONArray()
            for (k in 0 until dels.length()) {
                val d = dels.getJSONObject(k)
                val kind = runCatching { StockKind.valueOf(d.getString("kind")) }.getOrNull() ?: continue
                dao.insertDelivery(Delivery(warehouseId = wid, epochDay = d.getLong("epochDay"), kind = kind,
                    itemName = d.getString("itemName"), quantity = d.getDouble("quantity"), unit = d.optString("unit"),
                    price = d.optDouble("price", 0.0), note = d.optString("note"),
                    confirmed = d.optBoolean("confirmed", true),
                    uid = d.str("uid") ?: java.util.UUID.randomUUID().toString(), photoPath = savePhotos(ctx, pkg, d)))
                nDel++
            }
        }
        root.optJSONObject("prices")?.let { p ->
            Prices.restore(p.keys().asSequence().associateWith { p.getDouble(it).toFloat() })
        }
        return Result(tr("كل المستودعات (${ws.length()})", "All warehouses (${ws.length()})"), nCycles, nDays, nDel, emptyList())
    }

    /** تطبيق قائمة الأسعار على كل التوصيلات التي بلا ثمن */
    suspend fun applyPrices(ctx: Context): Int {
        val dao = PoultryDb.get(ctx).dao(); var n = 0
        dao.unpricedDeliveries().forEach { dl ->
            val p = Prices.costOf(dl.kind, dl.itemName, dl.quantity)
            if (p > 0) { dao.updateDelivery(dl.copy(price = p)); n++ }
        }
        return n
    }
}
