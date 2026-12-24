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
    val feedCarried: Double    // الأكل المتبقي من اليوم السابق
) {
    val label get() = birdLabel(dayNumber)
    val isVaccineDay get() = dayNumber in VACCINE_DAYS
}

data class UiState(
    val warehouses: List<Warehouse> = emptyList(),
    val warehouse: Warehouse? = null,
    val activeAges: Map<Long, Int> = emptyMap(),   // عمر الدورة الجارية لكل مستودع
    val cycle: Cycle? = null,
    val items: List<DayItem> = emptyList(),
    val pastCycles: List<Cycle> = emptyList(),
    val totalDead: Int = 0,
    val totalExpense: Double = 0.0,
    val totalFeed: Double = 0.0,
    val totalGas: Int = 0,
    val litterBags: Int = 0,
    val litterCost: Double = 0.0,
    val lastCleaningDay: Int? = null,
    val diseaseCases: Int = 0

)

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
        if (c == null) flowOf(base.copy(pastCycles = mine))
        else dao.days(c.id).map { build(base, c, it, mine) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, UiState())

    private fun build(base: UiState, c: Cycle, recs: List<DayWithMeds>, all: List<Cycle>): UiState {
        val byDay = recs.associateBy { it.day.dayNumber }
        var birds = c.initialBirds
        var feed = 0.0
        val items = (1..c.age).map { n ->
            val r = byDay[n]
            val start = birds
            birds -= r?.day?.dead ?: 0
            val carried = feed
            if (r != null) feed = r.day.feedRemaining
            DayItem(n, Dates.format(c.startEpochDay + n - 1), r, start, birds, carried)
        }.reversed()
        return base.copy(
            cycle = c, items = items, pastCycles = all.filter { it.id != c.id },
            totalDead = recs.sumOf { it.day.dead },
            totalExpense = recs.sumOf { it.day.expense },
            totalFeed = recs.sumOf { it.day.feedConsumed },
            totalGas = recs.sumOf { it.day.gasCylinders },
            litterBags = recs.sumOf { r -> r.notes.filter { it.kind == NoteKind.LITTER }.sumOf { it.count } },
            litterCost = recs.sumOf { r -> r.notes.filter { it.kind == NoteKind.LITTER }.sumOf { it.amount } },
            lastCleaningDay = recs.filter { r -> r.notes.any { it.kind == NoteKind.CLEANING } }.maxOfOrNull { it.day.dayNumber },
            diseaseCases = recs.sumOf { r -> r.notes.filter { it.kind == NoteKind.DISEASE }.sumOf { it.count } }
        )
    }

    fun startCycle(name: String, startEpochDay: Long, birds: Int) = viewModelScope.launch {
        val w = state.value.warehouse ?: return@launch
        dao.insertCycle(Cycle(warehouseId = w.id, name = name, startEpochDay = startEpochDay, initialBirds = birds))
    }

    fun export(w: Warehouse) = viewModelScope.launch {
        runCatching { Exporter.exportWarehouse(getApplication(), w) }
    }

    fun addWarehouse(name: String) = viewModelScope.launch {
        selectedId.value = dao.insertWarehouse(Warehouse(name = name))
    }
    fun renameWarehouse(w: Warehouse, name: String) = viewModelScope.launch { dao.updateWarehouse(w.copy(name = name)) }
    fun deleteWarehouse(w: Warehouse) = viewModelScope.launch {
        dao.deleteWarehouse(w); if (selectedId.value == w.id) selectedId.value = null
    }

    fun sell(c: Cycle, count: Int, amount: Double) = viewModelScope.launch {
        dao.updateCycle(c.copy(soldEpochDay = Dates.todayEpoch(), soldCount = count, soldAmount = amount))
    }

    fun deleteCycle(c: Cycle) = viewModelScope.launch { dao.deleteCycle(c) }

    fun saveDay(day: DayRecord, meds: List<Medicine>, notes: List<DayNote>) = viewModelScope.launch {
        val id = if (day.id == 0L) dao.insertDay(day) else { dao.updateDay(day); day.id }
        dao.clearMeds(id)
        dao.clearNotes(id)
        notes.forEach { dao.insertNote(it.copy(id = 0, dayId = id)) }
        meds.forEach { dao.insertMed(it.copy(id = 0, dayId = id)) }
    }
}
