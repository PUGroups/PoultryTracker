package com.poultry.tracker

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.text.SimpleDateFormat
import java.util.*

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
    val name: String
)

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
    val soldAmount: Double = 0.0
) {
    val isActive get() = soldEpochDay == null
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
    val expense: Double = 0.0,        // مصروف العامل
    val expenseNote: String = ""
) {
    val feedRemaining get() = feedTotal - feedConsumed
}

enum class MedType(val label: String) { VACCINE("لقاح (فكسين)"), TREATMENT("دواء علاجي") }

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
    val photoPath: String? = null  // صورة علبة الدواء (ملف داخل التطبيق)
) {
    /** الكمية الفعلية التي يجب وضعها حسب الماء المستعمل */
    val required get() = if (perLiters > 0) amount * waterLiters / perLiters else 0.0
}

/** أنواع ملاحظات اليوم */
enum class NoteKind(val label: String) {
    DISEASE("مرض"), OBSERVATION("ملاحظة على الطيور"), CLEANING("تنظيف"), LITTER("نجارة الحطب")
}

val DISEASES = listOf("نيوكاسل", "كوكسيديا", "غامبورو", "التهاب الشعب الهوائية", "زكام تنفسي (CRD)",
    "إسهال", "كوليرا الطيور", "التهاب الأمعاء", "كساح / ضعف الأرجل", "إجهاد حراري")
val CLEANING_TYPES = listOf("تنظيف المشارب", "تنظيف المعالف", "تعقيم", "تهوية", "إزالة الفرشة المبللة", "تنظيف شامل")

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
)

data class DayWithMeds(
    @Embedded val day: DayRecord,
    @Relation(parentColumn = "id", entityColumn = "dayId") val meds: List<Medicine>,
    @Relation(parentColumn = "id", entityColumn = "dayId") val notes: List<DayNote> = emptyList()
)

val VACCINE_DAYS = listOf(7, 14, 21)
fun birdLabel(dayNumber: Int) = if (dayNumber <= 21) "كتاكيت" else "دجاج"

class Converters {
    @TypeConverter fun fromType(t: MedType) = t.name
    @TypeConverter fun toType(s: String) = MedType.valueOf(s)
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

@Database(entities = [Warehouse::class, Cycle::class, DayRecord::class, Medicine::class, DayNote::class], version = 6)
@TypeConverters(Converters::class)
abstract class PoultryDb : RoomDatabase() {
    abstract fun dao(): PoultryDao
    companion object {
        @Volatile private var inst: PoultryDb? = null
        fun get(c: Context) = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c, PoultryDb::class.java, "poultry.db")
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigrationFrom(1, 2, 3).build().also { inst = it }
        }
    }
}
