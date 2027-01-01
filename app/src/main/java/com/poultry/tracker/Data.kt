package com.poultry.tracker

import android.content.Context
import androidx.room.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.*

/**
 * الصلاحيات: التطبيق يعمل افتراضياً بوضع العامل، ووضع صاحب العمل يُفتح برمز سري.
 * الرمز محفوظ مشفّراً (SHA-256 مع ملح) داخل الهاتف.
 */
object Role {
    var isOwner by androidx.compose.runtime.mutableStateOf(false)
        private set
    private var prefs: android.content.SharedPreferences? = null

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("role", Context.MODE_PRIVATE)
        isOwner = hasPin() && prefs!!.getBoolean("ownerDevice", false)
        if (prefs!!.getString("installId", null) == null)
            prefs!!.edit().putString("installId", java.util.UUID.randomUUID().toString()).apply()
        Prices.init(ctx)
        Settings.init(ctx)
        Lang.init(ctx)
    }

    // ---- مفتاح المزرعة: مشتق من رمز صاحب العمل، نفس الرمز = نفس المفتاح على كل الهواتف ----
    private val FARM_SALT = "PoultryTracker-farm-v1".toByteArray()
    private fun deriveKey(pin: String): String {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), FARM_SALT, 20000, 256)
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        return android.util.Base64.encodeToString(key, android.util.Base64.NO_WRAP)
    }
    fun farmKey(): ByteArray? = prefs?.getString("farmKey", null)?.let { android.util.Base64.decode(it, android.util.Base64.NO_WRAP) }
    val installId: String get() = prefs?.getString("installId", "") ?: ""
    /** رقم تسلسلي لكل ملف بيانات يُرسل من هذا الهاتف */
    fun nextSeq(): Long { val n = (prefs?.getLong("seq", 0) ?: 0) + 1; prefs?.edit()?.putLong("seq", n)?.apply(); return n }
    /** آخر تثبيت ورقم تسلسلي استُورد لكل مستودع (لكشف حذف البيانات وإعادة التثبيت) */
    fun lastImport(w: String): Pair<String?, Long> = prefs?.getString("imp_id_$w", null) to (prefs?.getLong("imp_seq_$w", 0) ?: 0)
    fun saveImport(w: String, id: String, seq: Long) { prefs?.edit()?.putString("imp_id_$w", id)?.putLong("imp_seq_$w", seq)?.apply() }
    fun hasPin() = prefs?.contains("pinHash") == true
    private fun hash(pin: String, salt: String) = java.security.MessageDigest.getInstance("SHA-256")
        .digest((salt + pin).toByteArray()).joinToString("") { "%02x".format(it) }

    /** إنشاء الرمز أو تغييره (يتطلب وضع صاحب العمل إن وُجد رمز سابق) */
    fun setPin(pin: String, rememberDevice: Boolean) {
        if (hasPin() && !isOwner) return
        val salt = java.util.UUID.randomUUID().toString()
        prefs?.edit()?.putString("pinSalt", salt)?.putString("pinHash", hash(pin, salt))
            ?.putString("farmKey", deriveKey(pin))?.putBoolean("ownerDevice", rememberDevice)?.apply()
        isOwner = true
    }
    fun unlock(pin: String, rememberDevice: Boolean): Boolean {
        val p = prefs ?: return false
        val ok = hash(pin, p.getString("pinSalt", "") ?: "") == p.getString("pinHash", null)
        if (ok) { isOwner = true; p.edit().putBoolean("ownerDevice", rememberDevice).putString("farmKey", deriveKey(pin)).apply() }
        return ok
    }
    fun lock() { isOwner = false; prefs?.edit()?.putBoolean("ownerDevice", false)?.apply() }

    /** العامل يعدّل اليوم والأمس فقط */
    fun canEditDay(dayNumber: Int, age: Int) = isOwner || dayNumber >= age - 1
}

/**
 * قائمة الأسعار (عند صاحب العمل): ثمن الوحدة لكل صنف.
 * العلف: ثمن الكيس، الغاز: الاسطوانة، النجارة: الكيس، التبن: القطعة، الدواء: ثمن 1000 غ/مل.
 */
object Prices {
    private var prefs: android.content.SharedPreferences? = null
    fun init(ctx: Context) { prefs = ctx.getSharedPreferences("prices", Context.MODE_PRIVATE) }
    private fun key(k: StockKind, name: String) = "${k.name}|${if (k == StockKind.MEDICINE) name.trim().lowercase() else ""}"
    fun get(k: StockKind, name: String = ""): Double = prefs?.getFloat(key(k, name), 0f)?.toDouble() ?: 0.0
    fun set(k: StockKind, name: String, v: Double) { prefs?.edit()?.putFloat(key(k, name), v.toFloat())?.apply() }
    fun all(): Map<String, Float> = prefs?.all?.mapNotNull { (k, v) -> (v as? Float)?.let { k to it } }?.toMap() ?: emptyMap()
    fun restore(m: Map<String, Float>) { prefs?.edit()?.clear()?.apply { m.forEach { (k, v) -> putFloat(k, v) } }?.apply() }
    /** الثمن المحسوب لكمية من صنف (الكمية بوحدة التخزين) */
    fun costOf(k: StockKind, name: String, qty: Double): Double {
        val p = get(k, name); if (p <= 0) return 0.0
        return when (k) {
            StockKind.FEED -> qty / FeedUnit.BAG.kg * p
            StockKind.MEDICINE -> qty / 1000.0 * p
            else -> qty * p
        }
    }
    fun unitLabel(k: StockKind) = when (k) {
        StockKind.FEED -> tr("دج / كيس 50 كغ", "DA / 50 kg bag"); StockKind.GAS -> tr("دج / اسطوانة", "DA / cylinder"); StockKind.MEDICINE -> tr("دج / 1000 غ أو مل", "DA / 1000 g or ml")
        StockKind.LITTER -> tr("دج / كيس", "DA / bag"); StockKind.STRAW -> tr("دج / قطعة", "DA / piece")
    }
}

/** اللغة: العربية أو الإنجليزية، تتبدل من الشريط العلوي */
object Lang {
    var en by androidx.compose.runtime.mutableStateOf(false)
        private set
    private var prefs: android.content.SharedPreferences? = null
    fun init(ctx: Context) { prefs = ctx.getSharedPreferences("lang", Context.MODE_PRIVATE); en = prefs!!.getBoolean("en", false) }
    fun toggle() { en = !en; prefs?.edit()?.putBoolean("en", en)?.apply() }
}

/** نص بلغتين */
fun tr(ar: String, en: String) = if (Lang.en) en else ar

/** ترجمة القيم المحفوظة بالعربية (الوحدات وأسماء الأصناف) عند العرض فقط */
private val STORED = mapOf("العلف" to "Feed", "كغ" to "kg", "اسطوانة" to "cylinder", "غ" to "g", "مل" to "ml",
    "كيس" to "bag", "قطعة" to "piece", "اسطوانة غاز" to "Gas cylinder", "نجارة الحطب" to "Wood shavings",
    "التبن" to "Straw", "اسطوانات الغاز" to "Gas cylinders")
fun tv(s: String) = if (Lang.en) STORED[s.trim()] ?: s else s

/** أدوات التاريخ: نعمل بـ "رقم اليوم منذ 1970" لتفادي مشاكل المناطق الزمنية */
object Dates {
    private const val DAY = 86_400_000L
    fun todayEpoch(): Long {
        val now = System.currentTimeMillis()
        return (now + TimeZone.getDefault().getOffset(now)) / DAY
    }
    fun format(epochDay: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(epochDay * DAY))
}

/** مستودع (بيت تربية) — لكل مستودع دوراته وإحصائياته الخاصة */
@Entity(tableName = "warehouses")
data class Warehouse(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(defaultValue = "0") val cityGas: Boolean = false,  // غاز المدينة: لا حاجة لاسطوانات
    val uid: String? = java.util.UUID.randomUUID().toString(),      // معرّف ثابت للمطابقة عند الاستيراد
    @ColumnInfo(defaultValue = "0") val buildType: Int = 0,         // 0 = مستودع مبني، 1 = بيت بلاستيكي مقوس
    @ColumnInfo(defaultValue = "0") val length: Double = 0.0,       // الطول (م)
    @ColumnInfo(defaultValue = "0") val width: Double = 0.0,        // العرض (م)
    @ColumnInfo(defaultValue = "0") val height: Double = 0.0,       // الارتفاع (م)
    @ColumnInfo(defaultValue = "0") val coolers: Int = 0,           // عدد المبردات
    @ColumnInfo(defaultValue = "0") val coolerWatts: Double = 0.0,  // قدرة المبرد الواحد (واط)
    @ColumnInfo(defaultValue = "0") val fans: Int = 0,              // عدد المراوح (تعمل مع المبردات)
    @ColumnInfo(defaultValue = "0") val fanWatts: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val leds: Int = 0,              // عدد لمبات LED
    @ColumnInfo(defaultValue = "0") val ledWatts: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val expansionStages: Int = 4,   // عدد مراحل التوسعة المخطط لها
    @ColumnInfo(defaultValue = "0") val curtainGap: Double = 2.0    // المسافة بين الحجاب الأول والثاني (م)
) {
    val gap get() = if (curtainGap > 0) curtainGap else 2.0
    val stages get() = if (expansionStages > 0) expansionStages else 4
    /** طول كل مرحلة من مراحل التوسعة */
    fun stageLength(k: Int) = length * k / stages
    val isArched get() = buildType == 1
    val typeLabel get() = if (isArched) tr("بيت بلاستيكي مقوس", "Arched plastic house") else tr("مستودع مبني", "Building")
    val area get() = length * width
    /** الحجم: مقطع البيت المقوس نصف قطع ناقص (العرض والارتفاع)، والمبني متوازي مستطيلات */
    val volume get() = if (isArched) Math.PI * (width / 2) * height / 2 * length else length * width * height
    val hasElectric get() = leds > 0 || coolers > 0 || fans > 0
    /** الاستهلاك اليومي التقديري (كيلوواط ساعي) */
    fun kwh(lightHours: Double, coolerHours: Double) =
        (leds * ledWatts * lightHours + (coolers * coolerWatts + fans * fanWatts) * coolerHours) / 1000.0
}

/** أنواع المخزون التي تصل على دفعات */
enum class StockKind(val arLabel: String, private val enLabel: String, private val arShort: String, private val enShort: String,
                     val unit: String /* الوحدة المحفوظة (لا تُترجم) */) {
    FEED("العلف", "Feed", "علف", "Feed", "كغ"), GAS("اسطوانات الغاز", "Gas cylinders", "غاز", "Gas", "اسطوانة"),
    MEDICINE("الدواء", "Medicine", "دواء", "Medicine", "غ"),
    LITTER("نجارة الحطب", "Wood shavings", "نجارة", "Shavings", "كيس"), STRAW("التبن", "Straw", "تبن", "Straw", "قطعة");
    val label get() = tr(arLabel, enLabel)
    val short get() = tr(arShort, enShort)
}

/** توصيل دفعة (علف، غاز، دواء) — المخزون للمستودع وينتقل الباقي بين الدورات */
@Entity(
    tableName = "deliveries",
    foreignKeys = [ForeignKey(Warehouse::class, ["id"], ["warehouseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("warehouseId")]
)
data class Delivery(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val warehouseId: Long,
    val epochDay: Long,
    val kind: StockKind,
    val itemName: String,     // اسم الدواء (أو "العلف" / "اسطوانة غاز")
    val quantity: Double,     // العلف بالكغ، الغاز بالعدد، الدواء بالغ أو المل
    val unit: String,
    val price: Double = 0.0,
    val note: String = "",
    @ColumnInfo(defaultValue = "1") val confirmed: Boolean = true,  // توصيل العامل بانتظار تأكيد صاحب العمل
    val uid: String? = java.util.UUID.randomUUID().toString(),
    val photoPath: String? = null                                   // صور الصنف (الدواء) مفصولة بسطر جديد
) {
    val photos get() = photoPath.photoList()
}

/** دورة تربية: تبدأ بتسجيل واحد وتنتهي عند البيع */
@Entity(
    tableName = "cycles",
    foreignKeys = [ForeignKey(Warehouse::class, ["id"], ["warehouseId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("warehouseId")]
)
data class Cycle(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val warehouseId: Long,
    val name: String,
    val startEpochDay: Long,          // تاريخ دخول الكتاكيت
    val initialBirds: Int,            // عدد الكتاكيت عند البداية
    val soldEpochDay: Long? = null,   // تاريخ البيع (null = الدورة جارية)
    val soldCount: Int = 0,
    val soldAmount: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val chickCost: Double = 0.0,  // ثمن الكتاكيت الإجمالي
    @ColumnInfo(defaultValue = "7") val drinkerSwitchDay: Int = 7,  // آخر يوم للشربات المحمولة، بعده الأوتوماتيكية
    @ColumnInfo(defaultValue = "0") val drinkerCount: Int = 0,      // عدد الشربات المحمولة (0 = المقترح)
    @ColumnInfo(defaultValue = "0") val drinkerLiters: Double = 0.0, // سعة الشربة الواحدة (لتر)
    @ColumnInfo(defaultValue = "0") val breedId: Int = 0            // السلالة (Breed)
) {
    /** عدد الشربات المحمولة المقترح: شربة لكل 80 كتكوت تقريباً */
    val suggestedDrinkers get() = (initialBirds + 79) / 80
    /** عدد الشربات المحمولة: ما حدده المستخدم، وإلا المقترح */
    val manualDrinkers get() = if (drinkerCount > 0) drinkerCount else suggestedDrinkers
    val breed get() = Breed.of(breedId)
    /** اليوم المتوقع للبيع حسب السلالة */
    val expectedDays get() = breed.expectedDays
    val litersPerDrinker get() = if (drinkerLiters > 0) drinkerLiters else 4.0
    val isActive get() = soldEpochDay == null
    /** الفرق بين المتبقي حسب السجل والمُباع فعلاً (يُحسب عند البيع) */
    fun saleGap(remaining: Int) = if (isActive) 0 else remaining - soldCount
    /** آخر يوم في الدورة: اليوم الحالي أو يوم البيع */
    val lastEpochDay get() = soldEpochDay ?: Dates.todayEpoch()
    /** العمر باليوم — يتحرك تلقائياً كل يوم */
    val age get() = (lastEpochDay - startEpochDay + 1).toInt().coerceAtLeast(1)
}

/** بيانات يوم معيّن (تُسجَّل عند الحاجة، اليوم موجود حتى لو لم يُسجَّل) */
@Entity(
    tableName = "days",
    foreignKeys = [ForeignKey(Cycle::class, ["id"], ["cycleId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["cycleId", "dayNumber"], unique = true)]
)
data class DayRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cycleId: Long,
    val dayNumber: Int,
    val feedTotal: Double = 0.0,      // الأكل الإجمالي (كغ)
    val feedConsumed: Double = 0.0,   // الأكل الذي انتهى اليوم
    val gasCylinders: Int = 0,        // اسطوانات الغاز
    val dead: Int = 0,                // الميت
    @ColumnInfo(defaultValue = "0") val missing: Int = 0,   // مفقود: اختفى أو أكلته حيوانات
    val expense: Double = 0.0,        // مصروف العامل
    val expenseNote: String = "",
    @ColumnInfo(defaultValue = "0") val avgWeight: Int = 0,  // متوسط وزن العيّنة (غ)، 0 = لم يُوزن
    @ColumnInfo(defaultValue = "0") val lightHours: Double = 0.0,   // ساعات الإضاءة
    @ColumnInfo(defaultValue = "0") val coolerHours: Double = 0.0,  // ساعات تشغيل المبردات والمراوح
    @ColumnInfo(defaultValue = "0") val occupiedLength: Double = 0.0, // توسعة: الطول المشغول بعد التوسعة (م)، 0 = لا توسعة
    @ColumnInfo(defaultValue = "0") val curtainGap: Double = 0.0      // المسافة بين الحجابين في هذه التوسعة (م)
) {
    val feedRemaining get() = feedTotal - feedConsumed
}

enum class MedType(private val ar: String, private val en: String) {
    VACCINE("لقاح (فكسين)", "Vaccine"), TREATMENT("دواء علاجي", "Treatment");
    val label get() = tr(ar, en)
}

@Entity(
    tableName = "medicines",
    foreignKeys = [ForeignKey(DayRecord::class, ["id"], ["dayId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("dayId")]
)
data class Medicine(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dayId: Long,
    val name: String,
    val dose: String,              // ملاحظة إضافية اختيارية
    val type: MedType,
    val amount: Double = 0.0,      // المقدار (مثلاً 50)
    val unit: String = "غ",        // غ أو مل
    val perLiters: Double = 100.0, // لكل كم لتر ماء (افتراضياً 100)
    val waterLiters: Double = 0.0, // كمية الماء المستعملة اليوم
    val photoPath: String? = null  // صور الدواء (مسارات ملفات داخل التطبيق، مفصولة بسطر جديد)
) {
    /** الكمية الفعلية التي يجب وضعها حسب الماء المستعمل */
    val required get() = if (perLiters > 0) amount * waterLiters / perLiters else 0.0
    /** ما يُخصم من المخزون: حسب الماء إن وُجد، وإلا المقدار نفسه */
    val consumed get() = if (waterLiters > 0) required else amount
    val photos get() = photoPath.photoList()
}

/** أنواع ملاحظات اليوم */
enum class NoteKind(private val ar: String, private val en: String) {
    DISEASE("مرض", "Disease"), OBSERVATION("ملاحظة على الطيور", "Bird observation"), CLEANING("تنظيف", "Cleaning"),
    LITTER("نجارة الحطب", "Wood shavings"), STRAW("التبن", "Straw");
    val label get() = tr(ar, en)
}

/**
 * معلومات عامة عن المرض: الأعراض الشائعة وفصيلة العلاج التي يقررها البيطري.
 * لا تحدد دواءً بعينه ولا جرعة: التشخيص والعلاج عند الطبيب البيطري.
 */
/** لون الفضلات ودلالته المحتملة */
class DroppingColor(val argb: Long, private val ar: String, private val en: String, private val meanAr: String, private val meanEn: String) {
    val name get() = tr(ar, en)
    val meaning get() = tr(meanAr, meanEn)
}

class DiseaseInfo(val ar: String, val en: String, private val symAr: String, private val symEn: String,
                  private val treatAr: String, private val treatEn: String, val colors: List<DroppingColor> = emptyList()) {
    val name get() = tr(ar, en)
    val symptoms get() = tr(symAr, symEn)
    val treatment get() = tr(treatAr, treatEn)
    fun matches(title: String) = title.trim().equals(ar, true) || title.trim().equals(en, true)
}

val DISEASE_INFO = listOf(
    DiseaseInfo("نيوكاسل", "Newcastle",
        "مرض فيروسي شديد العدوى. في الطيور غير المحصّنة: نفوق مفاجئ، خمول، وصعوبة تنفس. في المحصّنة جزئياً قد تغلب أعراض عصبية (التواء الرقبة، رعشة، شلل) أو إسهال أو خمول، مع مخاط شفاف من الفم. لا توجد علامة واحدة تكفي للتشخيص: يلزم تأكيد مخبري.",
        "Highly contagious viral disease. In unvaccinated birds: sudden death, lethargy and breathing difficulty. In partly vaccinated birds nervous signs (twisted neck, tremors, paralysis), diarrhea or depression may dominate, with clear mucus from the mouth. No single sign confirms it: lab confirmation is needed.",
        "لا يوجد علاج. الوقاية باللقاح والأمن الحيوي الصارم (الأحذية، المعدات، الزوار، الطيور البرية). استدعِ البيطري فوراً: المرض يجب التبليغ عنه في كثير من البلدان. قد يقترح البيطري فيتامينات وأملاحاً لدعم الطيور ومضاداً حيوياً للعدوى البكتيرية المصاحبة فقط.",
        "No treatment exists. Prevention is vaccination and strict biosecurity (boots, equipment, visitors, wild birds). Call the vet immediately: the disease is notifiable in many countries. The vet may suggest vitamins and electrolytes for support, and an antibiotic only for secondary bacterial infection."),
    DiseaseInfo("كوكسيديا", "Coccidiosis",
        "طفيلي معوي يصيب غالباً الطيور الصغيرة على الفرشة. إسهال مائي أو مخاطي أو مدمم (الدم يدل غالباً على كوكسيديا الأعورين)، مخاط شفاف إلى برتقالي في الفضلات، جفاف، ريش منفوش وخمول، عرف شاحب، قلة أكل، وتأخر النمو. تزداد مع الازدحام والفرشة المبللة.",
        "Intestinal parasite, mostly in young birds on litter. Watery, mucoid or bloody diarrhea (blood often means cecal coccidiosis), clear to orange mucus in droppings, dehydration, ruffled feathers and depression, pale comb, low appetite, poor growth. Worse with crowding and wet litter.",
        "استشر البيطري في دورة قصيرة من مضادات الكوكسيديا، مع أملاح لتعويض الجفاف. الأهم إصلاح أسباب التربية: جفّف الفرشة وغيّر المبللة وخفّف الازدحام. الوقاية باللقاح أو بإضافات وقائية في العلف حسب البيطري.",
        "Ask the vet about a short course of anticoccidial medication, with electrolytes for dehydration. Fixing husbandry matters most: keep litter dry, replace wet litter, reduce crowding. Prevention is by vaccine or preventive feed additives as the vet advises."),
    DiseaseInfo("غامبورو", "Gumboro",
        "مرض فيروسي يصيب الكتاكيت الصغيرة، وأشد ما يكون بين 3 و6 أسابيع. يبدأ فجأة: خمول، إسهال مائي (غالباً أبيض)، ريش منفوش، جفاف، ارتجاف، نقر حول فتحة المجمع، اتساخ الريش الخلفي، وترنح، مع ارتفاع سريع في النفوق. الإصابة قبل 3 أسابيع قد تكون بلا أعراض لكنها تُضعف المناعة بشدة.",
        "Viral disease of young chicks, most severe at 3–6 weeks. Sudden onset: lethargy, watery (often white) diarrhea, ruffled feathers, dehydration, trembling, vent pecking, soiled rear feathers, incoordination, with rapidly rising mortality. Infection before 3 weeks may show no signs but severely weakens immunity.",
        "لا يوجد علاج مباشر للفيروس. الوقاية باللقاح في الوقت المناسب. استشر البيطري في الأملاح والفيتامينات لدعم الطيور، ومضاد حيوي إن ظهرت عدوى ثانوية (لأن المناعة تضعف). الفيروس يبقى في المستودع أشهراً: نظّف وعقّم جيداً بين الدورات.",
        "No direct treatment for the virus. Prevention is timely vaccination. Ask the vet about electrolytes and vitamins for support, and an antibiotic if secondary infection appears (immunity is weakened). The virus survives in the house for months: clean and disinfect well between flocks."),
    DiseaseInfo("التهاب الشعب الهوائية", "Infectious bronchitis",
        "فيروس تنفسي سريع الانتشار، يصيب غالباً كل القطيع. سعال وعطس وخرخرة تستمر 10 إلى 14 يوماً بسبب المخاط في القصبة الهوائية، مع قلة الأكل والنمو. بعض السلالات تصيب الكلى: خمول، ريش منفوش، فضلات مبللة، عطش زائد، ونفوق.",
        "Fast-spreading respiratory virus, often affecting the whole flock. Coughing, sneezing and rales for 10–14 days from mucus in the trachea, with lower feed intake and growth. Some strains affect the kidneys: lethargy, ruffled feathers, wet droppings, excessive thirst and deaths.",
        "لا يوجد علاج للفيروس نفسه. يستعمل البيطري مضادات حيوية للعدوى البكتيرية الثانوية فقط. الوقاية باللقاح (أنواع الفيروس لا تحمي من بعضها، فيختار البيطري اللقاح المناسب). حسّن التهوية وقلّل الأمونيا وحافظ على الحرارة.",
        "No treatment for the virus itself. The vet uses antibiotics only for secondary bacterial infections. Prevention is vaccination (virus types do not cross-protect, so the vet picks the right vaccine). Improve ventilation, reduce ammonia, keep the right temperature."),
    DiseaseInfo("زكام تنفسي (CRD)", "Respiratory (CRD)",
        "مرض بكتيري مزمن (ميكوبلازما). خرخرة وسعال وعطس وصعوبة تنفس، إفرازات من الأنف، التهاب العين وتورم الجفون والوجه. يصيب كثيراً من الطيور لكن نفوقه قليل، ويشتد مع فيروسات الجهاز التنفسي وبكتيريا E. coli وسوء التهوية.",
        "Chronic bacterial disease (mycoplasma). Rales, coughing, sneezing and breathing difficulty, nasal discharge, conjunctivitis and swollen eyelids and face. Many birds are affected but mortality is low; worse with respiratory viruses, E. coli and poor ventilation.",
        "استشر البيطري في مضاد حيوي فعّال ضد الميكوبلازما (بعض المضادات الحيوية لا تؤثر فيها). العلاج يخفف الأعراض لكنه لا يقضي على العدوى، فالطيور تبقى حاملة للمرض. الوقاية: كتاكيت من أمهات سليمة، أمن حيوي، وتهوية جيدة.",
        "Ask the vet about an antibiotic effective against mycoplasma (some antibiotics do not work on it). Treatment eases signs but does not clear the infection: birds stay carriers. Prevention: chicks from clean breeders, biosecurity, good ventilation."),
    DiseaseInfo("إسهال", "Diarrhea",
        "فضلات مائية أو مخاطية أو بلون غير طبيعي، فرشة مبللة، اتساخ الريش حول المجمع، عطش أو خمول. الفضلات العادية بنية أو مخضرة مع غطاء أبيض (اليوريا)، والفضلات الأعورية بنية داكنة لزجة كريهة الرائحة مرة أو مرتين يومياً وهي طبيعية.",
        "Watery, mucoid or abnormally colored droppings, wet litter, soiled vent feathers, thirst or lethargy. Normal droppings are brown or greenish with a white cap (urates); cecal droppings are dark brown, sticky and smelly once or twice a day, and are normal.",
        "الإسهال عَرَض وليس مرضاً: له أسباب بكتيرية وطفيلية وفيروسية وغذائية وحرارية. استشر البيطري لمعرفة السبب، فقد يحتاج مضاداً حيوياً أو مضاد كوكسيديا أو لا يحتاج دواءً، مع أملاح لتعويض السوائل. تأكد من نظافة الماء والعلف وجفاف الفرشة.",
        "Diarrhea is a symptom, not a disease: causes can be bacterial, parasitic, viral, feed or heat. Ask the vet for the cause; it may need an antibiotic, an anticoccidial, or no medicine at all, plus electrolytes for fluids. Check water and feed hygiene and keep litter dry.",
        listOf(
            DroppingColor(0xFF2E7D32, "أخضر مع فضلات قليلة", "Green with little fecal matter",
                "غالباً الطائر لا يأكل. استبعد الأمراض العامة: E. coli أو نيوكاسل أو التهاب الشعب الهوائية، وفي الحالات الحادة كوليرا الطيور.",
                "Often the bird is not eating. Rule out systemic disease: E. coli, Newcastle, infectious bronchitis, and in acute cases fowl cholera."),
            DroppingColor(0xFFEEEEEE, "أبيض كثير (يوريا)", "Lots of white (urates)",
                "قد يدل على مرض الكلى، أو أمراض فيروسية مثل التهاب الشعب الهوائية، أو أمراض تُضعف المناعة مثل غامبورو، أو جفاف وقلة شرب.",
                "May indicate kidney disease, viral diseases such as infectious bronchitis, immune diseases such as Gumboro, or dehydration and low water intake."),
            DroppingColor(0xFFC62828, "أحمر أو مدمم", "Red or bloody",
                "غالباً كوكسيديا، خاصة كوكسيديا الأعورين. يحتاج البيطري بسرعة.",
                "Usually coccidiosis, especially cecal coccidiosis. Needs the vet quickly."),
            DroppingColor(0xFFE65100, "برتقالي أو مخاطي لامع", "Orange or shiny mucus",
                "زيادة تساقط خلايا بطانة الأمعاء أو المخاط، وقد يصاحب الكوكسيديا.",
                "More shedding of intestinal lining cells or mucus; may accompany coccidiosis."),
            DroppingColor(0xFFF9A825, "أصفر رغوي أو دهني", "Yellow, foamy or greasy",
                "قد يدل على مشكلة معوية (بكتيريا أو طفيليات). إذا تكرر فاطلب فحص الفضلات.",
                "May indicate an intestinal problem (bacteria or parasites). If it repeats, ask for a fecal test."),
            DroppingColor(0xFF212121, "أسود أو قطراني", "Black or tar-like",
                "قد يدل على نزيف في أعلى الجهاز الهضمي.",
                "May indicate bleeding high in the digestive tract."),
            DroppingColor(0xFF90CAF9, "مائي مع بول كثير", "Watery with lots of urine",
                "غالباً من الحر وكثرة الشرب، وقد يكون من مرض (غالباً بكتيري). راجع الحرارة والتهوية.",
                "Often from heat and drinking a lot; may also be disease (often bacterial). Check temperature and ventilation."),
        )),
    DiseaseInfo("كوليرا الطيور", "Fowl cholera",
        "مرض بكتيري معدٍ، يصيب الطيور الأكبر سناً أكثر. الحاد: نفوق مفاجئ كثير دون أعراض سابقة، حمى، زرقة العرف والدلايات، قلة أكل، ريش منفوش، مخاط من الفم، إسهال أخضر مائي، وصعوبة تنفس. المزمن: تورم الدلايات والمفاصل وعرج.",
        "Contagious bacterial disease, more common in older birds. Acute: many sudden deaths without earlier signs, fever, bluish comb and wattles, low appetite, ruffled feathers, mucus from the mouth, green watery diarrhea and breathing difficulty. Chronic: swollen wattles and joints, lameness.",
        "استشر البيطري: المضادات الحيوية تقلّل النفوق في الحالة الحادة لكن بعض الطيور تبقى حاملة للمرض. توجد لقاحات للوقاية. تخلّص من النافق بسرعة، ونظّف وعقّم، وامنع القوارض والطيور البرية.",
        "Ask the vet: antibiotics reduce deaths in an acute outbreak, but some birds remain carriers. Vaccines exist for prevention. Remove dead birds quickly, clean and disinfect, and keep out rodents and wild birds."),
    DiseaseInfo("التهاب الأمعاء", "Enteritis",
        "أشهره التهاب الأمعاء النخري (بكتيريا كلوستريديوم)، غالباً في دجاج اللحم بين 2 و5 أسابيع وبعد الكوكسيديا. خمول شديد، ريش منفوش، إسهال، جفاف، قلة أكل، وقد تكون العلامة الوحيدة ارتفاعاً مفاجئاً في النفوق.",
        "Most known is necrotic enteritis (clostridium bacteria), usually in broilers at 2–5 weeks and after coccidiosis. Severe depression, ruffled feathers, diarrhea, dehydration, low appetite; sometimes the only sign is a sudden rise in deaths.",
        "العلاج بمضاد حيوي في ماء الشرب يحدده البيطري. البروبيوتيك (مكمل) يساعد في الوقاية والعلاج. عالج الكوكسيديا إن وُجدت، وراجع العلف (الإكثار من القمح والشعير ومسحوق السمك يزيد الخطر)، وحافظ على جفاف الفرشة.",
        "Treatment is an antibiotic in drinking water chosen by the vet. Probiotics (a supplement) help prevent and treat it. Treat coccidiosis if present, review the feed (lots of wheat, barley or fish meal raises the risk), and keep litter dry."),
    DiseaseInfo("كساح / ضعف الأرجل", "Rickets / leg weakness",
        "اضطراب غذائي في الكتاكيت الصغيرة: تردد في الحركة، عرج، جلوس كثير، أرجل ملتوية أو منحرفة، عظام لينة تنثني، وضعف النمو.",
        "Nutritional disorder in young chicks: reluctance to move, lameness, sitting a lot, bent or deviated legs, soft bending bones, poor growth.",
        "السبب غالباً نقص فيتامين D3 أو الفوسفور، أو خلل في نسبة الكالسيوم إلى الفوسفور في العلف (كثيراً من خطأ في خلط العلف). استشر البيطري أو أخصائي التغذية في فيتامين D3 ومكملات الكالسيوم والفوسفور، وراجع مصدر العلف.",
        "Usually a lack of vitamin D3 or phosphorus, or a wrong calcium-to-phosphorus ratio in the feed (often a feed mixing error). Ask the vet or a nutritionist about vitamin D3 and calcium and phosphorus supplements, and check the feed source."),
    DiseaseInfo("إجهاد حراري", "Heat stress",
        "يبدأ عند حوالي 30 درجة، ويشتد مع الرطوبة. لهاث وتنفس من الفم، فتح الأجنحة بعيداً عن الجسم، الجلوس قرب الجدران أو المشارب، شرب كثير وأكل قليل، خمول، وارتفاع مفاجئ في النفوق، خاصة في الطيور الكبيرة.",
        "Starts around 30 °C and worsens with humidity. Panting and open-mouth breathing, wings held away from the body, crouching near walls or drinkers, drinking a lot and eating little, lethargy, and sudden spikes in deaths, especially in older birds.",
        "ليس مرضاً معدياً. شغّل المبردات والتهوية، ووفّر ماءً بارداً نظيفاً. يمكن إضافة أملاح (إلكتروليت) في ماء الشرب حتى ثلاثة أيام لتعويض ما يُفقد، بعد استشارة البيطري. لا تُطعم الطيور في أشد ساعات الحر، فزيادة الأكل وقت الحر تزيد النفوق.",
        "Not infectious. Run coolers and ventilation and provide clean cool water. Electrolytes can be added to drinking water for up to three days to replace losses, after asking the vet. Do not feed during the hottest hours: eating more in the heat raises deaths."),
)

val DISEASES get() = DISEASE_INFO.map { it.name }
fun diseaseInfo(title: String) = DISEASE_INFO.firstOrNull { it.matches(title) }
val CLEANING_TYPES get() = listOf(tr("تنظيف المشارب", "Drinkers cleaning"), tr("تنظيف المعالف", "Feeders cleaning"), tr("تعقيم", "Disinfection"), tr("تهوية", "Ventilation"), tr("إزالة الفرشة المبللة", "Wet litter removal"), tr("تنظيف شامل", "Full cleaning"))

/** ملاحظة يومية: مرض، ملاحظة على الطيور، تنظيف، أو إضافة نجارة */
@Entity(
    tableName = "day_notes",
    foreignKeys = [ForeignKey(DayRecord::class, ["id"], ["dayId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("dayId")]
)
data class DayNote(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val dayId: Long,
    val kind: NoteKind,
    val title: String = "",       // اسم المرض أو نوع التنظيف
    val count: Int = 0,           // عدد الطيور المصابة أو عدد أكياس النجارة
    val amount: Double = 0.0,     // ثمن النجارة (دج)
    val note: String = "",
    val photoPath: String? = null
) {
    val photos get() = photoPath.photoList()
}

/** عدة صور في خانة واحدة: المسارات مفصولة بسطر جديد (متوافق مع الصورة الواحدة القديمة) */
fun String?.photoList(): List<String> = this?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
fun List<String>.joinPhotos(): String? = if (isEmpty()) null else joinToString("\n")

data class DayWithMeds(
    @Embedded val day: DayRecord,
    @Relation(parentColumn = "id", entityColumn = "dayId") val meds: List<Medicine>,
    @Relation(parentColumn = "id", entityColumn = "dayId") val notes: List<DayNote> = emptyList()
)

val VACCINE_DAYS: List<Int> get() = Settings.vaccineDays

/** إعدادات صاحب العمل */
object Settings {
    private var prefs: android.content.SharedPreferences? = null
    fun init(ctx: Context) { prefs = ctx.getSharedPreferences("settings2", Context.MODE_PRIVATE) }
    /** أيام التلقيح (افتراضياً 7، 14، 21) */
    var vaccineDays: List<Int>
        get() = prefs?.getString("vaccineDays", null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.sorted()
            ?: listOf(7, 14, 21)
        set(v) { prefs?.edit()?.putString("vaccineDays", v.distinct().sorted().joinToString(","))?.apply() }
    /** نسبة النفوق اليومي التي تُعتبر مرتفعة (%) */
    var mortalityAlert: Double
        get() = prefs?.getFloat("mortality", 1f)?.toDouble() ?: 1.0
        set(v) { prefs?.edit()?.putFloat("mortality", v.toFloat())?.apply() }
    /** طريقة التنبيه: true = عدد الميت، false = نسبة مئوية */
    var mortalityByCount: Boolean
        get() = prefs?.getBoolean("mortalityByCount", false) ?: false
        set(v) { prefs?.edit()?.putBoolean("mortalityByCount", v)?.apply() }
    /** عدد الميت في اليوم الذي يُعتبر مرتفعاً */
    var mortalityCount: Int
        get() = prefs?.getInt("mortalityCount", 50) ?: 50
        set(v) { prefs?.edit()?.putInt("mortalityCount", v)?.apply() }
    /** هل النفوق مرتفع حسب الطريقة المختارة */
    fun isHighMortality(dead: Int, birdsStart: Int): Boolean = dead > 0 && if (mortalityByCount) dead > mortalityCount
        else birdsStart > 0 && dead * 100.0 / birdsStart > mortalityAlert
    /** التنبيه عندما يكفي المخزون هذا العدد من الأيام أو أقل */
    var lowStockDays: Double
        get() = prefs?.getFloat("lowDays", 2f)?.toDouble() ?: 2.0
        set(v) { prefs?.edit()?.putFloat("lowDays", v.toFloat())?.apply() }
    /** ساعة التذكير إذا لم يُسجَّل اليوم */
    var reminderHour: Int
        get() = prefs?.getInt("reminderHour", 19) ?: 19
        set(v) { prefs?.edit()?.putInt("reminderHour", v)?.apply() }
    /** ثمن الكيلوواط ساعي (دج) */
    var kwhPrice: Double
        get() = prefs?.getFloat("kwhPrice", 0f)?.toDouble() ?: 0.0
        set(v) { prefs?.edit()?.putFloat("kwhPrice", v.toFloat())?.apply() }
    var notifications: Boolean
        get() = prefs?.getBoolean("notifications", true) ?: true
        set(v) { prefs?.edit()?.putBoolean("notifications", v)?.apply() }
}

/**
 * السلالات: منحنى الوزن المرجعي (غ حسب اليوم)، مدة التربية المتوقعة، الكثافة المقترحة، وتسمية الطيور.
 * المصادر: Ross 308 و Arbor Acres Plus (Aviagen 2022)، Cobb500 (2022)، ديك رومي Hybrid Converter (ذكور، Hendrix Genetics).
 */
enum class Breed(private val ar: String, private val en: String, val isTurkey: Boolean,
                 private val weights: List<Pair<Int, Int>>, val expectedDays: Int, val drinkerDays: Int) {
    ROSS_308("روس 308", "Ross 308", false,
        listOf(0 to 44, 7 to 213, 14 to 533, 21 to 1012, 28 to 1616, 35 to 2296, 42 to 2998, 49 to 3681, 56 to 4318), 45, 7),
    COBB_500("كوب 500", "Cobb 500", false,
        listOf(0 to 42, 7 to 202, 14 to 570, 21 to 1116, 28 to 1783, 35 to 2521, 42 to 3278, 49 to 4001, 56 to 4641), 45, 7),
    ARBOR_ACRES("أربور إيكرز بلس", "Arbor Acres Plus", false,
        listOf(0 to 44, 7 to 209, 14 to 527, 21 to 1006, 28 to 1611, 35 to 2287, 42 to 2981, 49 to 3649, 56 to 4263), 45, 7),
    TURKEY("ديك رومي", "Turkey", true,
        listOf(0 to 55, 7 to 160, 14 to 360, 21 to 730, 28 to 1340, 35 to 2060, 42 to 2940, 49 to 3990, 56 to 5100,
            63 to 6270, 70 to 7590, 77 to 9010, 84 to 10420, 91 to 11900, 98 to 13440, 105 to 14940, 112 to 16470,
            119 to 17920, 126 to 19260, 133 to 20510, 140 to 21700, 147 to 22850, 154 to 23940), 150, 14);

    val label get() = tr(ar, en)

    /** الوزن المرجعي التقريبي (غ) لهذا اليوم */
    fun weight(day: Int): Int {
        val (a, b) = weights.zipWithNext().firstOrNull { day in it.first.first..it.second.first } ?: return weights.last().second
        return a.second + (b.second - a.second) * (day - a.first) / (b.first - a.first)
    }

    /** الكثافة المقترحة التقريبية (طائر/م²) حسب العمر */
    fun density(day: Int): Double = if (isTurkey) when {
        day <= 42 -> 9.0      // حتى 6 أسابيع
        day <= 98 -> 4.5      // 6 إلى 14 أسبوعاً
        else -> 3.0
    } else when {
        day <= 7 -> 40.0
        day <= 14 -> 25.0
        day <= 21 -> 18.0
        day <= 28 -> 14.0
        day <= 35 -> 12.0
        else -> 10.0
    }

    /** تسمية الطيور حسب العمر */
    fun birdLabel(day: Int) = if (isTurkey) { if (day <= 56) tr("فراخ الرومي", "Poults") else tr("ديك رومي", "Turkeys") }
        else { if (day <= 21) tr("كتاكيت", "Chicks") else tr("دجاج", "Chickens") }

    companion object { fun of(i: Int) = entries.getOrElse(i) { ROSS_308 } }
}

fun refWeight(day: Int, breed: Breed = Breed.ROSS_308) = breed.weight(day)
fun recDensity(day: Int, breed: Breed = Breed.ROSS_308) = breed.density(day)

/** الوزن التقديري للطائر اليوم (غ): آخر وزن عيّنة مُقدَّم حسب المعيار، وإلا المعيار */
fun estWeight(day: Int, sampleDay: Int?, sampleGrams: Int?, breed: Breed = Breed.ROSS_308): Int =
    if (sampleDay != null && sampleGrams != null && sampleGrams > 0 && refWeight(sampleDay, breed) > 0)
        (sampleGrams.toDouble() * refWeight(day, breed) / refWeight(sampleDay, breed)).toInt()
    else refWeight(day, breed)

/** مصروف إضافي على الدورة (كهرباء، نقل، ...) — لصاحب العمل */
@Entity(
    tableName = "expenses",
    foreignKeys = [ForeignKey(Cycle::class, ["id"], ["cycleId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("cycleId")]
)
data class Expense(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cycleId: Long,
    val epochDay: Long,
    val title: String,
    val amount: Double
)
fun birdLabel(dayNumber: Int, breed: Breed = Breed.ROSS_308) = breed.birdLabel(dayNumber)

class Converters {
    @TypeConverter fun fromType(t: MedType) = t.name
    @TypeConverter fun toType(s: String) = MedType.valueOf(s)
    @TypeConverter fun fromStock(k: StockKind) = k.name
    @TypeConverter fun toStock(s: String) = StockKind.valueOf(s)
    @TypeConverter fun fromKind(k: NoteKind) = k.name
    @TypeConverter fun toKind(s: String) = NoteKind.valueOf(s)
}

@Dao
interface PoultryDao {
    @Query("SELECT * FROM warehouses ORDER BY id") fun warehouses(): Flow<List<Warehouse>>
    @Insert suspend fun insertWarehouse(w: Warehouse): Long
    @Update suspend fun updateWarehouse(w: Warehouse)
    @Delete suspend fun deleteWarehouse(w: Warehouse)

    @Query("SELECT * FROM cycles ORDER BY id DESC") fun cycles(): Flow<List<Cycle>>
    @Query("SELECT * FROM cycles WHERE warehouseId = :wid") suspend fun cyclesOf(wid: Long): List<Cycle>
    @Transaction @Query("SELECT * FROM days WHERE cycleId = :cycleId") suspend fun daysOnce(cycleId: Long): List<DayWithMeds>
    @Insert suspend fun insertCycle(c: Cycle): Long
    @Update suspend fun updateCycle(c: Cycle)
    @Delete suspend fun deleteCycle(c: Cycle)

    @Transaction @Query("SELECT * FROM days WHERE cycleId = :cycleId")
    fun days(cycleId: Long): Flow<List<DayWithMeds>>

    @Insert suspend fun insertDay(d: DayRecord): Long
    @Update suspend fun updateDay(d: DayRecord)
    @Insert suspend fun insertMed(m: Medicine)
    @Query("DELETE FROM medicines WHERE dayId = :dayId") suspend fun clearMeds(dayId: Long)
    @Insert suspend fun insertNote(n: DayNote)

    @Transaction @Query("SELECT * FROM days WHERE cycleId IN (SELECT id FROM cycles WHERE warehouseId = :wid)")
    fun warehouseDays(wid: Long): Flow<List<DayWithMeds>>
    @Query("SELECT * FROM deliveries WHERE warehouseId = :wid ORDER BY epochDay DESC, id DESC")
    fun deliveries(wid: Long): Flow<List<Delivery>>
    @Query("SELECT * FROM deliveries WHERE warehouseId = :wid ORDER BY epochDay, id")
    suspend fun deliveriesOnce(wid: Long): List<Delivery>
    @Insert suspend fun insertDelivery(d: Delivery)
    @Update suspend fun updateDelivery(d: Delivery)
    @Query("SELECT * FROM expenses WHERE cycleId = :cid ORDER BY epochDay") fun expenses(cid: Long): Flow<List<Expense>>
    @Query("SELECT * FROM expenses WHERE cycleId = :cid ORDER BY epochDay") suspend fun expensesOnce(cid: Long): List<Expense>
    @Insert suspend fun insertExpense(e: Expense)
    @Delete suspend fun deleteExpense(e: Expense)
    @Query("SELECT * FROM cycles") suspend fun cyclesOnce(): List<Cycle>
    @Query("SELECT * FROM warehouses WHERE uid = :uid LIMIT 1") suspend fun warehouseByUid(uid: String): Warehouse?
    @Query("SELECT * FROM warehouses") suspend fun warehousesOnce(): List<Warehouse>
    @Query("SELECT photoPath FROM medicines WHERE dayId = :dayId AND photoPath IS NOT NULL") suspend fun medPhotos(dayId: Long): List<String>
    @Query("SELECT photoPath FROM day_notes WHERE dayId = :dayId AND photoPath IS NOT NULL") suspend fun notePhotos(dayId: Long): List<String>
    @Query("SELECT * FROM deliveries WHERE price = 0 AND quantity > 0") suspend fun unpricedDeliveries(): List<Delivery>
    @Query("SELECT * FROM warehouses WHERE name = :name LIMIT 1") suspend fun warehouseByName(name: String): Warehouse?
    @Query("SELECT * FROM cycles WHERE warehouseId = :wid AND startEpochDay = :start LIMIT 1") suspend fun cycleByStart(wid: Long, start: Long): Cycle?
    @Query("DELETE FROM days WHERE cycleId = :cycleId AND dayNumber = :num") suspend fun deleteDayAt(cycleId: Long, num: Int)
    @Delete suspend fun deleteDelivery(d: Delivery)
    @Query("DELETE FROM day_notes WHERE dayId = :dayId") suspend fun clearNotes(dayId: Long)
}

/** إضافة عمود الصورة دون مسح البيانات الموجودة */
val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE medicines ADD COLUMN photoPath TEXT")
    }
}

/** جدول ملاحظات اليوم — بدون مسح البيانات */
val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `day_notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`dayId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `title` TEXT NOT NULL, `count` INTEGER NOT NULL, " +
            "`amount` REAL NOT NULL, `note` TEXT NOT NULL, `photoPath` TEXT, " +
            "FOREIGN KEY(`dayId`) REFERENCES `days`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_day_notes_dayId` ON `day_notes` (`dayId`)")
    }
}

/** نظام المخزون بالدفعات + غاز المدينة، مع تحويل البيانات القديمة إلى رصيد أول */
val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE warehouses ADD COLUMN cityGas INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS `deliveries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`warehouseId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `kind` TEXT NOT NULL, `itemName` TEXT NOT NULL, " +
            "`quantity` REAL NOT NULL, `unit` TEXT NOT NULL, `price` REAL NOT NULL, `note` TEXT NOT NULL, " +
            "FOREIGN KEY(`warehouseId`) REFERENCES `warehouses`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_deliveries_warehouseId` ON `deliveries` (`warehouseId`)")
        // العلف: أول "أكل إجمالي" مسجّل في كل دورة يصبح رصيداً أول
        db.execSQL("INSERT INTO deliveries (warehouseId, epochDay, kind, itemName, quantity, unit, price, note) " +
            "SELECT c.warehouseId, c.startEpochDay + d.dayNumber - 1, 'FEED', 'العلف', d.feedTotal, 'كغ', 0, 'رصيد سابق (تحويل تلقائي)' " +
            "FROM days d JOIN cycles c ON c.id = d.cycleId WHERE d.feedTotal > 0 AND d.dayNumber = " +
            "(SELECT MIN(d2.dayNumber) FROM days d2 WHERE d2.cycleId = d.cycleId AND d2.feedTotal > 0)")
        // الغاز: كان يُسجَّل كعدد إجمالي، يصبح رصيداً أول ويبدأ العدّ من جديد كاسطوانات منتهية
        db.execSQL("INSERT INTO deliveries (warehouseId, epochDay, kind, itemName, quantity, unit, price, note) " +
            "SELECT c.warehouseId, c.startEpochDay, 'GAS', 'اسطوانة غاز', MAX(d.gasCylinders), 'اسطوانة', 0, 'رصيد سابق (تحويل تلقائي)' " +
            "FROM days d JOIN cycles c ON c.id = d.cycleId GROUP BY d.cycleId HAVING MAX(d.gasCylinders) > 0")
        db.execSQL("UPDATE days SET gasCylinders = 0")
    }
}

/** صور التوصيلات (صور الأدوية في المخزون) */
val MIGRATION_15_16 = object : androidx.room.migration.Migration(15, 16) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE deliveries ADD COLUMN photoPath TEXT")
    }
}

/** السلالة */
val MIGRATION_14_15 = object : androidx.room.migration.Migration(14, 15) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE cycles ADD COLUMN breedId INTEGER NOT NULL DEFAULT 0")
    }
}

/** عدد الشربات المحمولة وسعتها */
val MIGRATION_13_14 = object : androidx.room.migration.Migration(13, 14) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE cycles ADD COLUMN drinkerCount INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE cycles ADD COLUMN drinkerLiters REAL NOT NULL DEFAULT 0")
    }
}

/** المسافة بين الحجابين لكل توسعة */
val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE days ADD COLUMN curtainGap REAL NOT NULL DEFAULT 0")
    }
}

/** التوسعة والحجابين */
val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE days ADD COLUMN occupiedLength REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE warehouses ADD COLUMN expansionStages INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE warehouses ADD COLUMN curtainGap REAL NOT NULL DEFAULT 0")
    }
}

/** نوع المستودع وأبعاده وتجهيزاته، ساعات الإضاءة والتبريد، ويوم تغيير الشربات */
val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        listOf("buildType INTEGER", "length REAL", "width REAL", "height REAL", "coolers INTEGER", "coolerWatts REAL",
            "fans INTEGER", "fanWatts REAL", "leds INTEGER", "ledWatts REAL").forEach {
            db.execSQL("ALTER TABLE warehouses ADD COLUMN $it NOT NULL DEFAULT 0")
        }
        db.execSQL("ALTER TABLE days ADD COLUMN lightHours REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE days ADD COLUMN coolerHours REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE cycles ADD COLUMN drinkerSwitchDay INTEGER NOT NULL DEFAULT 7")
    }
}

/** الوزن، ثمن الكتاكيت، والمصاريف الإضافية */
val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE days ADD COLUMN avgWeight INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE cycles ADD COLUMN chickCost REAL NOT NULL DEFAULT 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS `expenses` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`cycleId` INTEGER NOT NULL, `epochDay` INTEGER NOT NULL, `title` TEXT NOT NULL, `amount` REAL NOT NULL, " +
            "FOREIGN KEY(`cycleId`) REFERENCES `cycles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_expenses_cycleId` ON `expenses` (`cycleId`)")
    }
}

/** معرّفات ثابتة للمستودعات والتوصيلات + تأكيد التوصيلات */
val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE warehouses ADD COLUMN uid TEXT")
        db.execSQL("UPDATE warehouses SET uid = lower(hex(randomblob(16))) WHERE uid IS NULL")
        db.execSQL("ALTER TABLE deliveries ADD COLUMN confirmed INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE deliveries ADD COLUMN uid TEXT")
        db.execSQL("UPDATE deliveries SET uid = lower(hex(randomblob(16))) WHERE uid IS NULL")
    }
}

/** عمود الطيور المفقودة */
val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE days ADD COLUMN missing INTEGER NOT NULL DEFAULT 0")
    }
}

@Database(entities = [Expense::class, Warehouse::class, Delivery::class, Cycle::class, DayRecord::class, Medicine::class, DayNote::class], version = 16)
@TypeConverters(Converters::class)
abstract class PoultryDb : RoomDatabase() {
    abstract fun dao(): PoultryDao
    companion object {
        @Volatile private var inst: PoultryDb? = null
        fun get(c: Context) = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c, PoultryDb::class.java, "poultry.db")
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)
                .fallbackToDestructiveMigrationFrom(1, 2, 3).build().also { inst = it }
        }
    }
}
