package com.poultry.tracker

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/** يوم في الدورة (مسجّل أو لا) مع القيم المحسوبة تراكمياً */
data class DayItem(
    val dayNumber: Int,
    val date: String,
    val record: DayWithMeds?,
    val birdsStart: Int,       // العدد في بداية اليوم
    val birdsRemaining: Int,   // المتبقي بعد الميت
    val breed: Breed = Breed.ROSS_308
) {
    val label get() = birdLabel(dayNumber, breed)
    val isVaccineDay get() = dayNumber in VACCINE_DAYS
    /** نسبة النفوق في هذا اليوم (%) */
    val highMortality: Boolean get() = Settings.isHighMortality(record?.day?.dead ?: 0, birdsStart)
    val mortality: Double? get() = record?.day?.dead?.takeIf { it > 0 && birdsStart > 0 }?.let { it * 100.0 / birdsStart }
}

/** آخر وزن للعيّنة ومؤشر التحويل الغذائي */
data class WeightInfo(val day: Int, val grams: Int, val ref: Int, val fcr: Double?) {
    val vsRef get() = if (ref > 0) (grams - ref) * 100.0 / ref else 0.0
}

/** حساب نتيجة الدورة: المداخيل − كل المصاريف (حسب قائمة الأسعار) */
data class CycleResult(
    val income: Double, val chicks: Double, val feed: Double, val gas: Double, val meds: Double,
    val litter: Double, val worker: Double, val other: Double, val missingPrices: List<String>,
    val kwh: Double = 0.0, val electricity: Double = 0.0
) {
    val costs get() = chicks + feed + gas + meds + litter + worker + other + electricity
    val profit get() = income - costs
}

fun cycleResult(c: Cycle, recs: Collection<DayWithMeds>, expenses: List<Expense>, w: Warehouse): CycleResult {
    val cityGas = w.cityGas
    val kwh = recs.sumOf { w.kwh(it.day.lightHours, it.day.coolerHours) }
    val feedKg = recs.sumOf { it.day.feedConsumed }
    val gas = recs.sumOf { it.day.gasCylinders }.toDouble()
    val notes = recs.flatMap { it.notes }
    val litter = notes.filter { it.kind == NoteKind.LITTER }.sumOf { it.count }.toDouble()
    val straw = notes.filter { it.kind == NoteKind.STRAW }.sumOf { it.count }.toDouble()
    val meds = recs.flatMap { it.meds }
    val missing = mutableListOf<String>()
    fun cost(k: StockKind, name: String, q: Double): Double {
        if (q <= 0) return 0.0
        val v = Prices.costOf(k, name, q)
        if (v == 0.0) missing += if (k == StockKind.MEDICINE) name else k.label
        return v
    }
    return CycleResult(
        income = c.soldAmount, chicks = c.chickCost,
        feed = cost(StockKind.FEED, "", feedKg),
        gas = if (cityGas) 0.0 else cost(StockKind.GAS, "", gas),
        meds = meds.groupBy { it.name.trim().lowercase() }.values.sumOf { g -> cost(StockKind.MEDICINE, g.first().name, g.sumOf { it.consumed }) },
        litter = cost(StockKind.LITTER, "", litter) + cost(StockKind.STRAW, "", straw),
        worker = recs.sumOf { it.day.expense },
        other = expenses.sumOf { it.amount },
        missingPrices = (missing + if (kwh > 0 && Settings.kwhPrice <= 0) listOf(tr("الكهرباء", "Electricity")) else emptyList()).distinct(),
        kwh = kwh, electricity = kwh * Settings.kwhPrice)
}

/** سطر مخزون: ما وصل − ما استُهلك، مع تقدير الأيام المتبقية */
data class StockLine(
    val kind: StockKind,
    val name: String,
    val unit: String,
    val received: Double,
    val used: Double,
    val perDay: Double?,       // معدل الاستهلاك اليومي الأخير
    val photos: List<String> = emptyList()   // صور الصنف (للأدوية)
) {
    val stock get() = received - used
    val daysLeft get() = perDay?.takeIf { it > 0 }?.let { (stock / it).coerceAtLeast(0.0) }
    val isLow get() = stock <= 0.0001 || (daysLeft != null && daysLeft!! <= Settings.lowStockDays)
}

data class UiState(
    val warehouses: List<Warehouse> = emptyList(),
    val warehouse: Warehouse? = null,
    val activeAges: Map<Long, Int> = emptyMap(),   // عمر الدورة الجارية لكل مستودع
    val cycle: Cycle? = null,
    val items: List<DayItem> = emptyList(),
    val pastCycles: List<Cycle> = emptyList(),
    val totalDead: Int = 0,
    val totalMissing: Int = 0,
    val totalExpense: Double = 0.0,
    val totalFeed: Double = 0.0,
    val totalGas: Int = 0,
    val litterBags: Int = 0,
    val litterCost: Double = 0.0,
    val lastCleaningDay: Int? = null,
    val diseaseCases: Int = 0,
    val stock: List<StockLine> = emptyList(),
    val deliveries: List<Delivery> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val weight: WeightInfo? = null,
    val result: CycleResult? = null
) {
    /** التوسعات المسجّلة (اليوم، الطول) بالترتيب */
    val expansions get() = items.mapNotNull { i -> i.record?.day?.occupiedLength?.takeIf { it > 0 }?.let { i.dayNumber to it } }.sortedBy { it.first }
    /** الطول المشغول حالياً */
    val occupied get() = expansions.lastOrNull()?.second
    /** الوزن التقديري للطائر اليوم (غ) */
    val estGrams: Int get() = cycle?.let { estWeight(it.age, weight?.day, weight?.grams, it.breed) } ?: 0
    /** المساحة المستعملة الآن: الجزء المشغول، وإلا كل المستودع */
    val usedArea: Double get() = warehouse?.let { w -> (occupied?.let { it * w.width } ?: w.area) } ?: 0.0
    /** المساحة المقترحة لعمر اليوم (م²) */
    val recArea: Double get() = cycle?.let { remaining / recDensity(it.age, it.breed) } ?: 0.0
    /** هل حان وقت التوسعة: الكثافة أعلى من المقترح بأكثر من 10% */
    val needsExpansion: Boolean get() = cycle?.isActive == true && usedArea > 0 && (warehouse?.let { occupied == null || occupied!! < it.length } == true) &&
        remaining / usedArea > recDensity(cycle!!.age, cycle!!.breed) * 1.1
    /** المسافة الحالية بين الحجابين: من آخر توسعة، وإلا من إعداد المستودع */
    val currentGap: Double get() = items.firstOrNull { (it.record?.day?.occupiedLength ?: 0.0) > 0 }?.record?.day?.curtainGap
        ?.takeIf { it > 0 } ?: (warehouse?.gap ?: 2.0)
    /** المتبقي حسب السجل (آخر يوم) */
    val remaining get() = items.firstOrNull()?.birdsRemaining ?: (cycle?.initialBirds ?: 0)
    /** ما سُجّل كناقص في المخزون لكل صنف */
    fun shortageOf(k: StockKind, name: String? = null) = deliveries
        .filter { it.kind == k && it.quantity < 0 && (name == null || it.itemName.trim().equals(name.trim(), true)) }
        .sumOf { -it.quantity }
    val feedStock get() = stock.firstOrNull { it.kind == StockKind.FEED }
    val gasStock get() = stock.firstOrNull { it.kind == StockKind.GAS }
    val medStock get() = stock.filter { it.kind == StockKind.MEDICINE }
    fun stockOf(k: StockKind) = stock.firstOrNull { it.kind == k }
    val lowStock get() = stock.filter { it.isLow && it.received > 0 }
}

private fun key(n: String) = n.trim().lowercase()

/** المخزون = كل ما وصل للمستودع − كل ما استُهلك فيه (عبر كل الدورات) */
fun buildStock(w: Warehouse, c: Cycle?, allDays: List<DayWithMeds>, dels: List<Delivery>): List<StockLine> {
    val current = allDays.filter { it.day.cycleId == c?.id && c.isActive }
    // آخر 3 أيام مسجّلة في الدورة الجارية لحساب المعدّل
    val recent = current.sortedByDescending { it.day.dayNumber }.take(3)
    fun recentAvg(sel: (DayWithMeds) -> Double): Double? =
        if (recent.isEmpty()) null else recent.sumOf(sel) / recent.size

    val lines = mutableListOf<StockLine>()
    lines += StockLine(StockKind.FEED, "العلف", "كغ",
        dels.filter { it.kind == StockKind.FEED }.sumOf { it.quantity },
        allDays.sumOf { it.day.feedConsumed },
        recentAvg { it.day.feedConsumed })

    if (!w.cityGas) {
        val gasUsedNow = current.sumOf { it.day.gasCylinders }
        lines += StockLine(StockKind.GAS, tr("اسطوانات الغاز", "Gas cylinders"), "اسطوانة",
            dels.filter { it.kind == StockKind.GAS }.sumOf { it.quantity },
            allDays.sumOf { it.day.gasCylinders }.toDouble(),
            if (c != null && c.isActive && gasUsedNow > 0) gasUsedNow.toDouble() / c.age else null)
    }

    // النجارة والتبن: ما وصل − ما فُرش (من ملاحظات اليوم)
    listOf(StockKind.LITTER to NoteKind.LITTER, StockKind.STRAW to NoteKind.STRAW).forEach { (sk, nk) ->
        val recentUse = recent.sumOf { r -> r.notes.filter { it.kind == nk }.sumOf { it.count } }
        lines += StockLine(sk, sk.label, sk.unit,
            dels.filter { it.kind == sk }.sumOf { it.quantity },
            allDays.sumOf { r -> r.notes.filter { it.kind == nk }.sumOf { it.count } }.toDouble(),
            if (recentUse > 0) recentUse.toDouble() / recent.size else null)
    }

    val medDels = dels.filter { it.kind == StockKind.MEDICINE }.groupBy { key(it.itemName) }
    val allMeds = allDays.flatMap { it.meds }.groupBy { key(it.name) }
    medDels.forEach { (k, ds) ->
        val used = allMeds[k]?.sumOf { it.consumed } ?: 0.0
        val recentUse = recent.sumOf { r -> r.meds.filter { key(it.name) == k }.sumOf { it.consumed } }
        lines += StockLine(StockKind.MEDICINE, ds.first().itemName.trim(), ds.first().unit,
            ds.sumOf { it.quantity }, used, photos = ds.flatMap { it.photos }.distinct().filter { java.io.File(it).exists() },
            perDay =
            if (recentUse > 0) recentUse / recent.size else null)
    }
    return lines
}


@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = PoultryDb.get(app).dao()

    /** يتغير عند منتصف الليل حتى يتحرك العمر والقائمة تلقائياً والتطبيق مفتوح */
    private val today = flow {
        while (true) { emit(Dates.todayEpoch()); delay(60_000) }
    }.distinctUntilChanged()

    private val selectedId = MutableStateFlow<Long?>(null)
    fun select(w: Warehouse) { selectedId.value = w.id }

    val state: StateFlow<UiState> = combine(dao.warehouses(), dao.cycles(), selectedId, today) { ws, cs, sel, _ ->
        val w = ws.firstOrNull { it.id == sel } ?: ws.firstOrNull()
        val mine = cs.filter { it.warehouseId == w?.id }
        val c = mine.firstOrNull { it.isActive } ?: mine.firstOrNull()
        val ages = cs.filter { it.isActive }.associate { it.warehouseId to it.age }
        Triple(UiState(warehouses = ws, warehouse = w, activeAges = ages), c, mine)
    }.flatMapLatest { (base, c, mine) ->
        val w = base.warehouse ?: return@flatMapLatest flowOf(base)
        val exps = if (c == null) flowOf(emptyList()) else dao.expenses(c.id)
        combine(dao.warehouseDays(w.id), dao.deliveries(w.id), exps) { allDays, dels, ex ->
            val stock = buildStock(w, c, allDays, dels)
            if (c == null) base.copy(pastCycles = mine, stock = stock, deliveries = dels)
            else {
                val recs = allDays.filter { it.day.cycleId == c.id }
                build(base, c, recs, mine).let { st ->
                    st.copy(stock = stock, deliveries = dels, expenses = ex,
                        result = cycleResult(c, recs, ex, w), weight = weightInfo(st.items, recs))
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, UiState())

    private fun build(base: UiState, c: Cycle, recs: List<DayWithMeds>, all: List<Cycle>): UiState {
        val byDay = recs.associateBy { it.day.dayNumber }
        var birds = c.initialBirds
        val items = (1..c.age).map { n ->
            val r = byDay[n]
            val start = birds
            birds -= (r?.day?.dead ?: 0) + (r?.day?.missing ?: 0)
            DayItem(n, Dates.format(c.startEpochDay + n - 1), r, start, birds, c.breed)
        }.reversed()
        return base.copy(
            cycle = c, items = items, pastCycles = all.filter { it.id != c.id },
            totalDead = recs.sumOf { it.day.dead },
            totalMissing = recs.sumOf { it.day.missing },
            totalExpense = recs.sumOf { it.day.expense },
            totalFeed = recs.sumOf { it.day.feedConsumed },
            totalGas = recs.sumOf { it.day.gasCylinders },
            litterBags = recs.sumOf { r -> r.notes.filter { it.kind == NoteKind.LITTER }.sumOf { it.count } },
            litterCost = recs.sumOf { r -> r.notes.filter { it.kind == NoteKind.LITTER }.sumOf { it.amount } },
            lastCleaningDay = recs.filter { r -> r.notes.any { it.kind == NoteKind.CLEANING } }.maxOfOrNull { it.day.dayNumber },
            diseaseCases = recs.sumOf { r -> r.notes.filter { it.kind == NoteKind.DISEASE }.sumOf { it.count } }
        )
    }

    private fun weightInfo(items: List<DayItem>, recs: List<DayWithMeds>): WeightInfo? {
        val last = recs.filter { it.day.avgWeight > 0 }.maxByOrNull { it.day.dayNumber } ?: return null
        val d = last.day.dayNumber
        val alive = items.firstOrNull { it.dayNumber == d }?.birdsRemaining ?: return null
        val feed = recs.filter { it.day.dayNumber <= d }.sumOf { it.day.feedConsumed }
        val meat = alive * last.day.avgWeight / 1000.0
        return WeightInfo(d, last.day.avgWeight, refWeight(d, items.firstOrNull()?.breed ?: Breed.ROSS_308), if (meat > 0 && feed > 0) feed / meat else null)
    }

    fun addExpense(title: String, amount: Double) = viewModelScope.launch {
        val c = state.value.cycle ?: return@launch
        dao.insertExpense(Expense(cycleId = c.id, epochDay = Dates.todayEpoch(), title = title, amount = amount))
    }
    fun deleteExpense(e: Expense) = viewModelScope.launch { dao.deleteExpense(e) }
    fun setChickCost(c: Cycle, v: Double) = viewModelScope.launch { dao.updateCycle(c.copy(chickCost = v)) }

    fun startCycle(name: String, startEpochDay: Long, birds: Int, breed: Breed = Breed.ROSS_308) = viewModelScope.launch {
        val w = state.value.warehouse ?: return@launch
        dao.insertCycle(Cycle(warehouseId = w.id, name = name, startEpochDay = startEpochDay, initialBirds = birds,
            breedId = breed.ordinal, drinkerSwitchDay = breed.drinkerDays))
    }

    fun export(w: Warehouse) = viewModelScope.launch {
        runCatching { Exporter.exportWarehouse(getApplication(), w) }
    }

    fun addDelivery(kind: StockKind, name: String, qty: Double, unit: String, price: Double, note: String, photos: String? = null) = viewModelScope.launch {
        val w = state.value.warehouse ?: return@launch
        dao.insertDelivery(Delivery(warehouseId = w.id, epochDay = Dates.todayEpoch(), kind = kind,
            itemName = name, quantity = qty, unit = unit, price = price, note = note, confirmed = Role.isOwner, photoPath = photos))
    }
    fun deleteDelivery(d: Delivery) = viewModelScope.launch { dao.deleteDelivery(d) }
    /** تعديل توصيل (صاحب العمل) */
    fun updateDelivery(d: Delivery) = viewModelScope.launch { if (Role.isOwner) dao.updateDelivery(d) }

    /** صاحب العمل يؤكد توصيل العامل، ويصحّح الكمية إن كان أرسل غيرها */
    fun confirmDelivery(d: Delivery, realQty: Double) = viewModelScope.launch {
        val price = if (realQty != d.quantity) Prices.costOf(d.kind, d.itemName, realQty).takeIf { it > 0 }
            ?: if (d.quantity > 0) d.price * realQty / d.quantity else d.price else d.price
        dao.updateDelivery(d.copy(quantity = realQty, price = price, confirmed = true))
    }

    fun saveWarehouse(w: Warehouse) = viewModelScope.launch {
        if (w.id == 0L) selectedId.value = dao.insertWarehouse(w) else dao.updateWarehouse(w)
    }
    /** تسجيل توسعة اليوم (العامل أو صاحب العمل) */
    fun recordExpansion(c: Cycle, length: Double, gap: Double) = viewModelScope.launch {
        val rec = state.value.items.firstOrNull { it.dayNumber == c.age }?.record?.day
        if (rec != null) dao.updateDay(rec.copy(occupiedLength = length, curtainGap = gap))
        else dao.insertDay(DayRecord(cycleId = c.id, dayNumber = c.age, occupiedLength = length, curtainGap = gap))
    }
    fun setDrinkers(c: Cycle, day: Int, count: Int, liters: Double) = viewModelScope.launch {
        dao.updateCycle(c.copy(drinkerSwitchDay = day, drinkerCount = count, drinkerLiters = liters))
    }
    fun deleteWarehouse(w: Warehouse) = viewModelScope.launch {
        dao.deleteWarehouse(w); if (selectedId.value == w.id) selectedId.value = null
    }

    fun sell(c: Cycle, count: Int, amount: Double) = viewModelScope.launch {
        dao.updateCycle(c.copy(soldEpochDay = Dates.todayEpoch(), soldCount = count, soldAmount = amount))
    }

    fun deleteCycle(c: Cycle) = viewModelScope.launch { dao.deleteCycle(c) }

    fun saveDay(day: DayRecord, meds: List<Medicine>, notes: List<DayNote>) = viewModelScope.launch {
        val id = if (day.id == 0L) dao.insertDay(day) else { dao.updateDay(day); day.id }
        // حذف ملفات الصور التي لم تعد مستعملة
        val keep = (meds.flatMap { it.photos } + notes.flatMap { it.photos }).toSet()
        (dao.medPhotos(id) + dao.notePhotos(id)).flatMap { it.photoList() }.filter { it !in keep }.forEach { java.io.File(it).delete() }
        dao.clearMeds(id)
        dao.clearNotes(id)
        notes.forEach { dao.insertNote(it.copy(id = 0, dayId = id)) }
        meds.forEach { dao.insertMed(it.copy(id = 0, dayId = id)) }
    }
}
