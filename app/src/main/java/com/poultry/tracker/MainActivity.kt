package com.poultry.tracker

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

private val Amber = Color(0xFFF59E0B)
private val Green = Color(0xFF16A34A)
private val Red = Color(0xFFDC2626)
private val Blue = Color(0xFF2563EB)
private val Purple = Color(0xFF7C3AED)
private val Orange = Color(0xFFEA580C)
private val Brown = Color(0xFFB45309)

private val AppColors = lightColorScheme(
    primary = Brown, secondary = Green,
    background = Color(0xFFFFFBF2), surface = Color.White,
    primaryContainer = Color(0xFFFFEDD5)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFBBF24), onPrimary = Color(0xFF1C1917), secondary = Color(0xFF4ADE80),
    background = Color(0xFF14110F), surface = Color(0xFF221D1A), surfaceVariant = Color(0xFF2E2723),
    onBackground = Color(0xFFF5EFE6), onSurface = Color(0xFFF5EFE6),
    primaryContainer = Color(0xFF4A2A08), onPrimaryContainer = Color(0xFFFFEDD5)
)

/** وضع العرض: النظام، الفاتح، الداكن — يُحفظ ويتبدل من الشريط العلوي */
object AppTheme {
    enum class Mode { SYSTEM, LIGHT, DARK }
    var mode by mutableStateOf(Mode.SYSTEM)
        private set
    private var prefs: android.content.SharedPreferences? = null
    fun init(ctx: android.content.Context) {
        prefs = ctx.getSharedPreferences("theme", 0)
        mode = Mode.entries.getOrElse(prefs!!.getInt("mode", 0)) { Mode.SYSTEM }
    }
    fun next() {
        mode = Mode.entries[(mode.ordinal + 1) % Mode.entries.size]
        prefs?.edit()?.putInt("mode", mode.ordinal)?.apply()
    }
}

class MainActivity : ComponentActivity() {
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Role.init(this)
        Reminders.schedule(this)
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        AppTheme.init(this)
        setContent {
            val dark = when (AppTheme.mode) {
                AppTheme.Mode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
                AppTheme.Mode.LIGHT -> false
                AppTheme.Mode.DARK -> true
            }
            // لون أيقونات شريط الحالة حسب الوضع
            androidx.compose.runtime.DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark })
                onDispose {}
            }
            MaterialTheme(colorScheme = if (dark) DarkColors else AppColors) {
                CompositionLocalProvider(LocalLayoutDirection provides (if (Lang.en) LayoutDirection.Ltr else LayoutDirection.Rtl)) { HomeScreen() }
            }
        }
    }
}

@Composable
fun HomeScreen(vm: MainViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    val cycle = s.cycle
    var editing by remember { mutableStateOf<DayItem?>(null) }
    var selling by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var whDialog by remember { mutableStateOf<Warehouse?>(null) }   // id=0 → جديد
    var delivering by remember { mutableStateOf<StockKind?>(null) }
    var historyOpen by remember { mutableStateOf(false) }
    var shortMode by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("settings", 0) }
    var unit by remember { mutableStateOf(FeedUnit.from(prefs.getString("feedUnit", null))) }
    val setUnit: (FeedUnit) -> Unit = { unit = it; prefs.edit().putString("feedUnit", it.name).apply() }
    val importScope = rememberCoroutineScope()
    var importMsg by remember { mutableStateOf<String?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importScope.launch {
            importMsg = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DataTransfer.import(ctx, uri) } }.fold(
                { r -> tr("تم استيراد «${r.warehouse}»: ${r.days} يوم، ${r.cycles} دورة جديدة، ${r.deliveries} توصيل جديد", "Imported \"${r.warehouse}\": ${r.days} days, ${r.cycles} new cycles, ${r.deliveries} new deliveries") +
                    r.warnings.joinToString("") { tr("\n\nتنبيه: $it", "\n\nWarning: $it") } },
                { e -> tr("فشل الاستيراد: ${e.message}", "Failed to import: ${e.message}") })
        }
    }
    val pickFile = { importer.launch(arrayOf("*/*")) }
    var restoreAsk by remember { mutableStateOf(false) }
    val restorer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importScope.launch {
            importMsg = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DataTransfer.restore(ctx, uri) } }.fold(
                { r -> tr("تمت الاستعادة: ${r.warehouse}، ${r.cycles} دورة، ${r.days} يوم، ${r.deliveries} توصيل", "Restored: ${r.warehouse}, ${r.cycles} cycles, ${r.days} days, ${r.deliveries} deliveries") },
                { e -> tr("فشل الاستعادة: ${e.message}", "Failed to restore: ${e.message}") })
        }
    }
    val doBackup: () -> Unit = {
        importScope.launch {
            runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DataTransfer.backup(ctx) } }
                .onFailure { importMsg = tr("فشل النسخ الاحتياطي: ${it.message}", "Failed to back up: ${it.message}") }
        }
    }
    var pricesOpen by remember { mutableStateOf(false) }
    var pinOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var chickDialog by remember { mutableStateOf(false) }
    var drinkerOpen by remember { mutableStateOf(false) }
    var expansionOpen by remember { mutableStateOf(false) }
    var expenseDialog by remember { mutableStateOf(false) }

    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val showTabs = s.warehouse != null && cycle != null && !starting
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
      Box(Modifier.fillMaxSize().padding(pad)) {
        // حركة الانتقال بين الأقسام: تلاشٍ وانزلاق خفيف، والرجوع لأعلى القسم
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        // تُنشأ الحركة مع تغيّر القسم في نفس الإطار، فيبدأ المحتوى الجديد مخفياً دون ومضة
        var prevTab by remember { mutableIntStateOf(tab) }
        val slideDir = remember(tab) {
            (if (tab > prevTab) 1f else if (tab < prevTab) -1f else 0f) * (if (Lang.en) 1f else -1f)
        }
        val fade = remember(tab) { androidx.compose.animation.core.Animatable(if (tab == prevTab) 1f else 0f) }
        LaunchedEffect(tab) {
            if (tab != prevTab) {
                prevTab = tab
                listState.scrollToItem(0)
                fade.animateTo(1f, androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = fade.value
                translationX = (1f - fade.value) * slideDir * 80.dp.toPx()
            },
            state = listState,
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, if (showTabs) 110.dp else 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { RoleBar(onClick = { pinOpen = true }, onSettings = { settingsOpen = true }) }
            item { WarehouseBar(s, onSelect = { vm.select(it); starting = false },
                onAdd = { whDialog = Warehouse(name = "") }, onEdit = { whDialog = it }) }
            if (s.warehouse == null) {
                item { EmptyWarehouses { if (Role.isOwner) whDialog = Warehouse(name = "") else pinOpen = true } }
                if (Role.isOwner) item {
                    OutlinedButton(pickFile, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                        Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(8.dp)); Text(tr("استيراد بيانات من العامل", "Import data from worker"))
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton({ restoreAsk = true }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                        Icon(Icons.Rounded.SettingsBackupRestore, null, tint = Orange); Spacer(Modifier.width(8.dp)); Text(tr("استعادة نسخة احتياطية", "Restore backup"))
                    }
                }
            } else if (cycle == null || starting) {
                item { StockCard(s, unit, onDeliver = { delivering = it }, onHistory = { historyOpen = true }, onShortage = { shortMode = true; delivering = StockKind.FEED }, onPrices = { pricesOpen = true }) }
                if (!Role.isOwner) item { OwnerOnlyCard(tr("بدء تربية جديدة يكون من صاحب العمل", "Starting a new cycle is done by the owner")) { pinOpen = true } }
                else item { StartCycleCard(onStart = { n, age, birds, br ->
                    vm.startCycle(n, Dates.todayEpoch() - (age - 1), birds, br); starting = false
                }, onCancel = if (cycle != null) ({ starting = false }) else null) }
            } else {
                if (tab == 0) item { Header(s, unit) { drinkerOpen = true } }
                if (tab == 0 && cycle.isActive && (s.warehouse?.length ?: 0.0) > 0) item { BroodingCard(s) { expansionOpen = true } }
                if (tab == 1) item { UnitSelector(unit, setUnit) }
                if (tab == 1) item { StockCard(s, unit, onDeliver = { delivering = it }, onHistory = { historyOpen = true }, onShortage = { shortMode = true; delivering = StockKind.FEED }, onPrices = { pricesOpen = true }) }
                if (tab == 2 && Role.isOwner && s.result != null) item {
                    ResultCard(s, onChick = { chickDialog = true }, onAddExpense = { expenseDialog = true },
                        onDeleteExpense = { vm.deleteExpense(it) }, onPrices = { pricesOpen = true })
                }
                if (tab == 2) item {
                    if (cycle.isActive && !Role.isOwner) Row(
                        Modifier.fillMaxWidth().background(Green.copy(.1f), RoundedCornerShape(16.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Badge, null, tint = Green)
                        Text(tr("  نسخة العامل · البيع وإنهاء الدورة عند صاحب العمل", "  Worker version · selling and closing the cycle is done by the owner"), color = Green, fontSize = 13.sp)
                    } else if (cycle.isActive) Button({ selling = true }, Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                        Icon(Icons.Rounded.Sell, null); Spacer(Modifier.width(8.dp)); Text(tr("بيع الدجاج وإنهاء الدورة", "Sell chickens and close cycle"))
                    } else if (Role.isOwner) Button({ starting = true }, Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) {
                        Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text(tr("بدء تربية جديدة", "Start new cycle"))
                    }
                }
                if (tab == 3) item {
                    val scope = rememberCoroutineScope()
                    Text(if (Role.isOwner) tr("تصدير سيرورة عمل «${s.warehouse!!.name}»", "Export \"${s.warehouse!!.name}\" work log") else tr("إرسال سجل «${s.warehouse!!.name}» لصاحب العمل (ملف محمي برمزه)", "Send \"${s.warehouse!!.name}\" log to the owner (file protected by owner code)"),
                        fontSize = 13.sp, color = Color.Gray)
                    Spacer(Modifier.height(6.dp))
                    if (Role.isOwner) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ scope.launch { runCatching { PdfReport.print(ctx, s.warehouse!!) } } },
                            Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                            Icon(Icons.Rounded.PictureAsPdf, null); Spacer(Modifier.width(6.dp)); Text(tr("تقرير PDF", "PDF report"))
                        }
                        OutlinedButton({ vm.export(s.warehouse!!) }, Modifier.weight(1f).height(48.dp),
                            shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Rounded.TableChart, null, tint = Green); Spacer(Modifier.width(6.dp)); Text("Excel")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton({ scope.launch { runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { DataTransfer.export(ctx, s.warehouse!!) } }
                                .onFailure { importMsg = tr("فشل التصدير: ${it.message}", "Failed to export: ${it.message}") } } },
                            Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Rounded.Upload, null); Spacer(Modifier.width(6.dp))
                            Text(if (Role.isOwner) tr("تصدير البيانات", "Export data") else tr("إرسال البيانات لصاحب العمل", "Send data to owner"))
                        }
                        if (Role.isOwner) FilledTonalButton(pickFile, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp)) {
                            Icon(Icons.Rounded.Download, null); Spacer(Modifier.width(6.dp)); Text(tr("استيراد بيانات", "Import data"))
                        }
                    }
                    if (Role.isOwner) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(doBackup, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp)) {
                                Icon(Icons.Rounded.Backup, null, tint = Blue); Spacer(Modifier.width(6.dp)); Text(tr("نسخة احتياطية", "Backup"))
                            }
                            OutlinedButton({ restoreAsk = true }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp)) {
                                Icon(Icons.Rounded.SettingsBackupRestore, null, tint = Orange); Spacer(Modifier.width(6.dp)); Text(tr("استعادة", "Restore"))
                            }
                        }
                    }
                }
                if (tab == 0) items(s.items, key = { it.dayNumber }) { d ->
                    DayCard(d, unit, s.warehouse?.cityGas == true, isToday = cycle.isActive && d.dayNumber == cycle.age,
                        drinkerDay = cycle.drinkerSwitchDay, locked = !Role.canEditDay(d.dayNumber, cycle.age) || (!cycle.isActive && !Role.isOwner), onClick = { if (Role.isOwner || (cycle.isActive && Role.canEditDay(d.dayNumber, cycle.age))) editing = d })
                }
            }
        }
        if (showTabs) PillNavBar(tab, Modifier.align(Alignment.BottomCenter)) { tab = it }
      }
    }

    whDialog?.let { w ->
        WarehouseDialog(w, canDelete = w.id != 0L, onDismiss = { whDialog = null },
            onSave = { nw -> vm.saveWarehouse(nw); whDialog = null },
            onDelete = { vm.deleteWarehouse(w); whDialog = null })
    }
    delivering?.let { k ->
        DeliveryDialog(k, unit, s.medStock.map { tv(it.name) }, cityGas = s.warehouse?.cityGas == true,
            onDismiss = { delivering = null; shortMode = false },
            onSave = { kind, name, q, un, p, n, ph -> vm.addDelivery(kind, name, q, un, p, n, ph); delivering = null; shortMode = false },
            stock = s.stock, startShortage = shortMode)
    }
    if (pinOpen) PinDialog { pinOpen = false }
    if (settingsOpen) SettingsDialog { settingsOpen = false }
    if (expansionOpen && cycle != null && s.warehouse != null) ExpansionDialog(s.warehouse!!, s.occupied, s.currentGap, s.remaining, cycle.age, cycle.breed,
        onDismiss = { expansionOpen = false }) { l, g -> vm.recordExpansion(cycle, l, g); expansionOpen = false }
    if (drinkerOpen && cycle != null) DrinkerDialog(cycle, onDismiss = { drinkerOpen = false }) { d, n, l -> vm.setDrinkers(cycle, d, n, l); drinkerOpen = false }
    if (chickDialog && cycle != null) AmountDialog(tr("ثمن الكتاكيت الإجمالي (دج)", "Total chicks cost (DA)"), Icons.Rounded.EggAlt, cycle.chickCost,
        onDismiss = { chickDialog = false }) { _, v -> vm.setChickCost(cycle, v); chickDialog = false }
    if (expenseDialog) AmountDialog(tr("مصروف إضافي (دج)", "Extra expense (DA)"), Icons.Rounded.ReceiptLong, 0.0, withTitle = true,
        onDismiss = { expenseDialog = false }) { t, v -> vm.addExpense(t, v); expenseDialog = false }
    if (pricesOpen) PricesDialog((s.medStock.map { it.name } +
            s.items.flatMap { it.record?.meds ?: emptyList() }.map { it.name.trim() }).distinctBy { it.lowercase() }, onDismiss = { pricesOpen = false },
        onApply = { importScope.launch { val n = DataTransfer.applyPrices(ctx); importMsg = tr("تم تسعير $n توصيل بلا ثمن", "Priced $n deliveries without price") } })
    importMsg?.let { m ->
        AlertDialog(onDismissRequest = { importMsg = null },
            icon = { Icon(if (m.startsWith(tr("فشل", "Failed"))) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle, null,
                tint = if (m.startsWith(tr("فشل", "Failed"))) Red else Green) },
            title = { Text(tr("الاستيراد", "Import")) }, text = { Text(m) },
            confirmButton = { TextButton({ importMsg = null }) { Text(tr("حسناً", "OK")) } })
    }
    if (historyOpen) DeliveriesDialog(s.deliveries, unit, onDismiss = { historyOpen = false }, onDelete = { vm.deleteDelivery(it) },
        onConfirm = { d, q -> vm.confirmDelivery(d, q) }, onEdit = { vm.updateDelivery(it) })
    if (restoreAsk) AlertDialog(onDismissRequest = { restoreAsk = false },
        icon = { Icon(Icons.Rounded.Warning, null, tint = Orange) },
        title = { Text(tr("استعادة نسخة احتياطية", "Restore backup")) },
        text = { Text(tr("ستُستبدل كل البيانات الموجودة على هذا الهاتف بمحتوى النسخة الاحتياطية. يجب أن يكون الرمز هو نفس رمزك عند صنع النسخة.", "All data on this phone will be replaced by the backup content. The code must be the same as when the backup was made.")) },
        confirmButton = { Button({ restoreAsk = false; restorer.launch(arrayOf("*/*")) },
            colors = ButtonDefaults.buttonColors(containerColor = Orange)) { Text(tr("اختيار الملف", "Choose file")) } },
        dismissButton = { TextButton({ restoreAsk = false }) { Text(tr("إلغاء", "Cancel")) } })
    if (editing != null && cycle != null) EditSheet(cycle, editing!!, unit, s, onDismiss = { editing = null },
        onSave = { day, meds, notes -> vm.saveDay(day, meds, notes); editing = null })
    if (selling && cycle != null) SellDialog(cycle, s.items.firstOrNull()?.birdsRemaining ?: 0,
        onDismiss = { selling = false }, onSell = { c, a -> vm.sell(cycle, c, a); selling = false })
}

@Composable
private fun WarehouseBar(s: UiState, onSelect: (Warehouse) -> Unit, onAdd: () -> Unit, onEdit: (Warehouse) -> Unit) =
    FillFlow(perRow = 2, gap = 8.dp) {
        s.warehouses.forEach { w ->
            val sel = w.id == s.warehouse?.id
            val age = s.activeAges[w.id]
            Surface(
                onClick = { if (sel && Role.isOwner) onEdit(w) else onSelect(w) },
                shape = RoundedCornerShape(16.dp),
                color = if (sel) Brown else MaterialTheme.colorScheme.surface,
                shadowElevation = if (sel) 4.dp else 1.dp
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Warehouse, null, tint = if (sel) Color.White else Brown, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(w.name, fontWeight = FontWeight.Bold, color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface)
                        Text(if (age != null) tr("اليوم $age", "Day $age") else tr("فارغ", "Empty"), fontSize = 11.sp,
                            color = if (sel) Color.White.copy(.85f) else Color.Gray)
                    }
                    if (sel && Role.isOwner) { Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.Edit, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                }
            }
        }
        if (Role.isOwner) FilledTonalIconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, tr("مستودع جديد", "New warehouse")) }
    }

/** قائمة الأسعار: تُطبَّق تلقائياً على التوصيلات التي بلا ثمن */
@Composable
private fun PricesDialog(medNames: List<String>, onDismiss: () -> Unit, onApply: () -> Unit) {
    val rows = listOf(StockKind.FEED to "", StockKind.GAS to "", StockKind.LITTER to "", StockKind.STRAW to "") +
        medNames.map { StockKind.MEDICINE to it }
    val values = remember { mutableStateMapOf<String, String>().apply {
        rows.forEach { (k, n) -> Prices.get(k, n).takeIf { it > 0 }?.let { put("$k|$n", fmt(it)) } } } }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Sell, null, tint = Brown) },
        title = { Text(tr("قائمة الأسعار", "Price list")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("العامل لا يكتب الأثمان. ضع هنا ثمن الوحدة مرة واحدة، فيُحسب ثمن كل توصيل تلقائياً عند الاستيراد أو التسجيل.", "The worker does not enter prices. Set the unit price here once, and every delivery is priced automatically on import or entry."),
                    fontSize = 12.sp, color = Color.Gray)
                if (medNames.isEmpty()) Text(tr("الأدوية تظهر هنا بعد تسجيل توصيل دواء أو استعماله في يوم.", "Medicines appear here after a medicine delivery or use is recorded."),
                    fontSize = 12.sp, color = Purple)
                rows.forEach { (k, n) ->
                    if (k == StockKind.MEDICINE && n == medNames.first())
                        Text(tr("الأدوية واللقاحات (${medNames.size})", "Medicines & vaccines (${medNames.size})"), fontWeight = FontWeight.Bold, color = Purple)
                    val id = "$k|$n"
                    Field((if (k == StockKind.MEDICINE) n else k.label) + " — " + Prices.unitLabel(k), values[id] ?: "",
                        { values[id] = it }, k.icon(), Modifier.fillMaxWidth(), KeyboardType.Decimal)
                }
            }
        },
        confirmButton = {
            Button({
                rows.forEach { (k, n) -> Prices.set(k, n, values["$k|$n"]?.toDoubleOrNull() ?: 0.0) }
                onApply(); onDismiss()
            }) { Text(tr("حفظ وتسعير التوصيلات", "Save and price deliveries")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

/**
 * شبكة أزرار مرتبة بدل السحب الأفقي: عدد ثابت في كل سطر بعرض متساوٍ،
 * وما يبقى في السطر الأخير يتمدد ليملأ السطر كله.
 */
@Composable
private fun FillFlow(perRow: Int, gap: androidx.compose.ui.unit.Dp = 8.dp, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val g = gap.roundToPx()
        val total = constraints.maxWidth
        val rows = measurables.chunked(perRow.coerceAtLeast(1))
        val placed = rows.map { row ->
            val w = ((total - g * (row.size - 1)) / row.size).coerceAtLeast(0)
            row.map { it.measure(androidx.compose.ui.unit.Constraints(minWidth = w, maxWidth = w)) }
        }
        val height = placed.sumOf { r -> r.maxOf { it.height } } + g * (placed.size - 1).coerceAtLeast(0)
        layout(total, height) {
            var y = 0
            placed.forEach { r ->
                var x = 0
                val h = r.maxOf { it.height }
                r.forEach { pl -> pl.placeRelative(x, y + (h - pl.height) / 2); x += pl.width + g }
                y += h + g
            }
        }
    }
}

/** شريط التنقل السفلي البيضاوي: القسم المختار يتمدد بأيقونته واسمه، والباقي أيقونات */
@Composable
private fun PillNavBar(selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val tabs = listOf(
        Icons.Rounded.CalendarMonth to tr("الأيام", "Days"),
        Icons.Rounded.Inventory to tr("المخزون", "Stock"),
        Icons.Rounded.Analytics to tr("النتائج", "Results"),
        Icons.Rounded.IosShare to tr("التصدير", "Export"))
    Surface(modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(),
        shape = RoundedCornerShape(40.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = .96f),
        shadowElevation = 10.dp, tonalElevation = 3.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(.08f))) {
        Row(Modifier.padding(6.dp).height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            val spring = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.8f, stiffness = 380f)
            tabs.forEachIndexed { i, (icon, label) ->
                val sel = i == selected
                val w by androidx.compose.animation.core.animateFloatAsState(if (sel) 2.4f else 1f, spring, label = "w")
                val bg by androidx.compose.animation.animateColorAsState(
                    if (sel) MaterialTheme.colorScheme.primary else Color.Transparent, androidx.compose.animation.core.tween(280), label = "bg")
                val fg by androidx.compose.animation.animateColorAsState(
                    if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface.copy(.7f), androidx.compose.animation.core.tween(280), label = "fg")
                Box(Modifier.weight(w).fillMaxHeight().clip(RoundedCornerShape(32.dp)).background(bg)
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onSelect(i) },
                    contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, label, tint = fg, modifier = Modifier.size(26.dp))
                        androidx.compose.animation.AnimatedVisibility(sel,
                            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, 80)) + androidx.compose.animation.expandHorizontally(),
                            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) + androidx.compose.animation.shrinkHorizontally()) {
                            Text(" $label", color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/** شريط الوضع الحالي: العامل أو صاحب العمل */
@Composable
private fun RoleBar(onClick: () -> Unit, onSettings: () -> Unit) {
    val owner = Role.isOwner
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = if (owner) Brown.copy(.12f) else Green.copy(.12f)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (owner) Icons.Rounded.AdminPanelSettings else Icons.Rounded.Badge, null, tint = if (owner) Brown else Green)
            Text(if (owner) tr("  وضع صاحب العمل", "  Owner mode") else tr("  وضع العامل", "  Worker mode"), fontWeight = FontWeight.Bold,
                color = if (owner) Brown else Green, modifier = Modifier.weight(1f))
            Icon(if (owner) Icons.Rounded.LockOpen else Icons.Rounded.Lock, null, tint = Color.Gray, modifier = Modifier.size(18.dp))
            Text(if (owner) tr(" قفل", " Lock") else tr(" فتح", " Unlock"), color = Color.Gray, fontSize = 13.sp)
            if (owner) IconButton(onSettings, Modifier.size(36.dp)) { Icon(Icons.Rounded.Settings, tr("الإعدادات", "Settings"), tint = Brown) }
            IconButton({ Lang.toggle() }, Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Translate, if (Lang.en) "العربية" else "English", tint = if (owner) Brown else Green)
            }
            IconButton({ AppTheme.next() }, Modifier.size(36.dp)) {
                Icon(when (AppTheme.mode) {
                    AppTheme.Mode.SYSTEM -> Icons.Rounded.BrightnessAuto
                    AppTheme.Mode.LIGHT -> Icons.Rounded.LightMode
                    AppTheme.Mode.DARK -> Icons.Rounded.DarkMode
                }, when (AppTheme.mode) {
                    AppTheme.Mode.SYSTEM -> tr("وضع النظام", "System mode"); AppTheme.Mode.LIGHT -> tr("الوضع الفاتح", "Light mode"); AppTheme.Mode.DARK -> tr("الوضع الداكن", "Dark mode")
                }, tint = if (owner) Brown else Green)
            }
        }
    }
}

/** نتيجة الدورة: المداخيل والمصاريف والربح (صاحب العمل) */
@Composable
private fun ResultCard(s: UiState, onChick: () -> Unit, onAddExpense: () -> Unit, onDeleteExpense: (Expense) -> Unit, onPrices: () -> Unit) {
    val r = s.result ?: return
    val c = s.cycle ?: return
    ElevatedCard(shape = RoundedCornerShape(22.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Analytics, null, tint = Blue)
                Text(if (c.isActive) tr("  التكاليف حتى الآن", "  Costs so far") else tr("  نتيجة الدورة", "  Cycle result"), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                    modifier = Modifier.weight(1f))
                TextButton(onAddExpense) { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp)); Text(tr(" مصروف", " Expense")) }
            }
            @Composable fun line(icon: ImageVector, color: Color, label: String, v: Double, onClick: (() -> Unit)? = null) =
                Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
                    Text("  $label", Modifier.weight(1f), fontSize = 14.sp)
                    Text(tr("${fmt(Math.round(v).toDouble())} دج", "${fmt(Math.round(v).toDouble())} DA"), fontWeight = FontWeight.SemiBold)
                    if (onClick != null) Icon(Icons.Rounded.Edit, null, tint = Color.Gray, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                }
            line(Icons.Rounded.EggAlt, Amber, tr("الكتاكيت", "Chicks"), r.chicks, onChick)
            line(Icons.Rounded.Grass, Amber, tr("العلف المستهلك", "Feed used"), r.feed)
            if (s.warehouse?.cityGas != true) line(Icons.Rounded.LocalFireDepartment, Orange, tr("الغاز المستهلك", "Gas used"), r.gas)
            line(Icons.Rounded.Medication, Purple, tr("الأدوية المستعملة", "Medicines used"), r.meds)
            line(Icons.Rounded.Forest, Color(0xFF92400E), tr("النجارة والتبن", "Shavings & straw"), r.litter)
            if (r.kwh > 0) line(Icons.Rounded.Bolt, Color(0xFFCA8A04), tr("الكهرباء (${fmt(Math.round(r.kwh).toDouble())} ك.و.س)", "Electricity (${fmt(Math.round(r.kwh).toDouble())} kWh)"), r.electricity)
            line(Icons.Rounded.Badge, Green, tr("مصروف العامل", "Worker expense"), r.worker)
            s.expenses.forEach { e ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ReceiptLong, null, tint = Color.Gray, modifier = Modifier.size(18.dp))
                    Text("  ${e.title}", Modifier.weight(1f), fontSize = 14.sp)
                    Text(tr("${fmt(e.amount)} دج", "${fmt(e.amount)} DA"), fontWeight = FontWeight.SemiBold)
                    IconButton({ onDeleteExpense(e) }, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, null, tint = Red, modifier = Modifier.size(16.dp)) }
                }
            }
            HorizontalDivider()
            Row { Text(tr("مجموع التكاليف", "Total costs"), Modifier.weight(1f), fontWeight = FontWeight.Bold); Text(tr("${fmt(Math.round(r.costs).toDouble())} دج", "${fmt(Math.round(r.costs).toDouble())} DA"), fontWeight = FontWeight.Bold) }
            if (!c.isActive) {
                Row { Text(tr("مبلغ البيع", "Sale amount"), Modifier.weight(1f)); Text(tr("${fmt(r.income)} دج", "${fmt(r.income)} DA")) }
                Row(Modifier.fillMaxWidth().background((if (r.profit >= 0) Green else Red).copy(.1f), RoundedCornerShape(12.dp)).padding(10.dp)) {
                    Text(if (r.profit >= 0) tr("الربح الصافي", "Net profit") else tr("الخسارة", "Loss"), Modifier.weight(1f), fontWeight = FontWeight.Bold,
                        color = if (r.profit >= 0) Green else Red)
                    Text(tr("${fmt(Math.round(kotlin.math.abs(r.profit)).toDouble())} دج", "${fmt(Math.round(kotlin.math.abs(r.profit)).toDouble())} DA"), fontWeight = FontWeight.ExtraBold,
                        color = if (r.profit >= 0) Green else Red)
                }
                if (c.soldCount > 0) Text(tr("تكلفة الطائر الواحد: ${fmt(Math.round(r.costs / c.soldCount).toDouble())} دج", "Cost per bird: ${fmt(Math.round(r.costs / c.soldCount).toDouble())} DA"), fontSize = 12.sp, color = Color.Gray)
            }
            if (r.missingPrices.isNotEmpty()) Surface(onClick = onPrices, shape = RoundedCornerShape(10.dp), color = Orange.copy(.1f)) {
                Text(tr("أسعار ناقصة في قائمة الأسعار: ${r.missingPrices.joinToString("، ")} — اضغط لإضافتها", "Missing prices in price list: ${r.missingPrices.joinToString(", ")} — tap to add them"),
                    Modifier.padding(8.dp), fontSize = 12.sp, color = Orange)
            }
        }
    }
}

/** نافذة مبلغ (مع عنوان اختياري) */
@Composable
private fun AmountDialog(title: String, icon: ImageVector, initial: Double, withTitle: Boolean = false,
                         onDismiss: () -> Unit, onOk: (String, Double) -> Unit) {
    var t by remember { mutableStateOf("") }
    var v by remember { mutableStateOf(if (initial > 0) fmt(initial) else "") }
    AlertDialog(onDismissRequest = onDismiss, icon = { Icon(icon, null, tint = Brown) }, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (withTitle) {
                    Field(tr("البيان (كهرباء، نقل، ...)", "Description (electricity, transport, ...)"), t, { t = it }, Icons.Rounded.Label, Modifier.fillMaxWidth(), KeyboardType.Text)
                    FillFlow(perRow = 3, gap = 6.dp) {
                        listOf(tr("كهرباء", "Electricity"), tr("نقل", "Transport"), tr("ماء", "Water"), tr("طبيب بيطري", "Veterinarian"), tr("صيانة", "Maintenance"), tr("كراء", "Rent")).forEach { x -> SuggestionChip({ t = x }, { Text(x) }) }
                    }
                }
                Field(tr("المبلغ (دج)", "Amount (DA)"), v, { v = it }, Icons.Rounded.Payments, Modifier.fillMaxWidth(), KeyboardType.Decimal)
            }
        },
        confirmButton = { Button({ val a = v.toDoubleOrNull() ?: 0.0; if (!withTitle || (t.isNotBlank() && a > 0)) onOk(t.trim(), a) }) { Text(tr("حفظ", "Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

/** إعدادات صاحب العمل */
@Composable
private fun SettingsDialog(onDismiss: () -> Unit) {
    var vac by remember { mutableStateOf(Settings.vaccineDays.joinToString(tr("، ", ", "))) }
    var mort by remember { mutableStateOf(fmt(Settings.mortalityAlert)) }
    var byCount by remember { mutableStateOf(Settings.mortalityByCount) }
    var mortN by remember { mutableStateOf("${Settings.mortalityCount}") }
    var low by remember { mutableStateOf(fmt(Settings.lowStockDays)) }
    var hour by remember { mutableStateOf("${Settings.reminderHour}") }
    var kwhP by remember { mutableStateOf(if (Settings.kwhPrice > 0) fmt(Settings.kwhPrice) else "") }
    var notif by remember { mutableStateOf(Settings.notifications) }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Settings, null, tint = Brown) },
        title = { Text(tr("الإعدادات", "Settings")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(tr("أيام التلقيح (مثال: 7، 14، 21)", "Vaccination days (e.g. 7, 14, 21)"), vac, { vac = it }, Icons.Rounded.Vaccines, Modifier.fillMaxWidth(), KeyboardType.Text)
                Text(tr("تنبيه النفوق المرتفع", "High mortality alert"), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!byCount, { byCount = false }, { Text(tr("نسبة مئوية", "Percentage")) })
                    FilterChip(byCount, { byCount = true }, { Text(tr("عدد", "Count")) })
                }
                if (byCount) Field(tr("عندما يتجاوز الميت في اليوم (طائر)", "When dead per day exceeds (birds)"), mortN, { mortN = it }, Icons.Rounded.Warning, Modifier.fillMaxWidth())
                else Field(tr("عندما يتجاوز النفوق في اليوم (%)", "When daily mortality exceeds (%)"), mort, { mort = it }, Icons.Rounded.Warning, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Field(tr("تنبيه المخزون عندما يكفي (أيام)", "Stock alert when it lasts (days)"), low, { low = it }, Icons.Rounded.Inventory2, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Field(tr("ثمن الكيلوواط ساعي (دج)", "Price per kWh (DA)"), kwhP, { kwhP = it }, Icons.Rounded.Bolt, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Field(tr("ساعة التذكير بالتسجيل (0-23)", "Recording reminder hour (0-23)"), hour, { hour = it }, Icons.Rounded.Alarm, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Notifications, null, tint = Brown)
                    Text(tr("  الإشعارات", "  Notifications"), Modifier.weight(1f))
                    Switch(notif, { notif = it })
                }
                Text(tr("الإشعارات: موعد الفكسين، نفاد المخزون، نفوق مرتفع، ويوم لم يُسجَّل.", "Notifications: vaccine dates, stock running out, high mortality, and unrecorded days."), fontSize = 12.sp, color = Color.Gray)
            }
        },
        confirmButton = {
            Button({
                vac.split(Regex("[،,\\s]+")).mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..90 }
                    .takeIf { it.isNotEmpty() }?.let { Settings.vaccineDays = it }
                mort.toDoubleOrNull()?.takeIf { it > 0 }?.let { Settings.mortalityAlert = it }
                mortN.toIntOrNull()?.takeIf { it > 0 }?.let { Settings.mortalityCount = it }
                Settings.mortalityByCount = byCount
                low.toDoubleOrNull()?.takeIf { it >= 0 }?.let { Settings.lowStockDays = it }
                hour.toIntOrNull()?.takeIf { it in 0..23 }?.let { Settings.reminderHour = it }
                Settings.kwhPrice = kwhP.toDoubleOrNull() ?: 0.0
                Settings.notifications = notif
                onDismiss()
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

/** بطاقة لما يحتاج صاحب العمل */
@Composable
private fun OwnerOnlyCard(text: String, onUnlock: () -> Unit) =
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(22.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.Rounded.Lock, null, tint = Brown, modifier = Modifier.size(40.dp))
        Text(text, fontWeight = FontWeight.SemiBold)
        Button(onUnlock, shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Rounded.AdminPanelSettings, null); Text(tr(" فتح وضع صاحب العمل", " Unlock owner mode"))
        }
    }

/** إنشاء الرمز، أو فتح وضع صاحب العمل، أو القفل وتغيير الرمز */
@Composable
private fun PinDialog(onDismiss: () -> Unit) {
    val creating = !Role.hasPin()
    var changing by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val newPin = creating || changing

    if (Role.isOwner && !changing) {
        AlertDialog(onDismissRequest = onDismiss,
            icon = { Icon(Icons.Rounded.AdminPanelSettings, null, tint = Brown) },
            title = { Text(tr("وضع صاحب العمل", "Owner mode")) },
            text = { Text(tr("اقفل التطبيق قبل تسليم الهاتف للعامل. في وضع العامل تختفي المبالغ والبيع والناقص والحذف، ولا تُعدَّل إلا الأيام الأخيرة.", "Lock the app before handing the phone to the worker. In worker mode amounts, sales, shortages and deletion are hidden, and only recent days can be edited.")) },
            confirmButton = { Button({ Role.lock(); onDismiss() }) { Icon(Icons.Rounded.Lock, null); Text(tr(" قفل (وضع العامل)", " Lock (worker mode)")) } },
            dismissButton = { TextButton({ changing = true }) { Text(tr("تغيير الرمز", "Change code")) } })
        return
    }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Password, null, tint = Brown) },
        title = { Text(if (newPin) tr("إنشاء رمز صاحب العمل", "Create owner code") else tr("فتح وضع صاحب العمل", "Unlock owner mode")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (creating) Text(tr("أنشئ رمزاً سرياً (4 أرقام أو أكثر) ولا تعطه للعامل.", "Create a secret code (4 digits or more) and do not give it to the worker."), fontSize = 13.sp, color = Color.Gray)
                OutlinedTextField(pin, { if (it.all(Char::isDigit) && it.length <= 8) pin = it }, Modifier.fillMaxWidth(),
                    label = { Text(tr("الرمز", "Code")) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                if (newPin) OutlinedTextField(pin2, { if (it.all(Char::isDigit) && it.length <= 8) pin2 = it }, Modifier.fillMaxWidth(),
                    label = { Text(tr("أعد كتابة الرمز", "Re-enter code")) }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(remember, { remember = it })
                    Text(tr("هذا هاتفي: يبقى مفتوحاً بوضع صاحب العمل", "This is my phone: stay in owner mode"), fontSize = 13.sp)
                }
                error?.let { Text(it, color = Red, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            Button({
                when {
                    pin.length < 4 -> error = tr("الرمز 4 أرقام على الأقل", "Code must be at least 4 digits")
                    newPin && pin != pin2 -> error = tr("الرمزان غير متطابقين", "Codes do not match")
                    newPin -> { Role.setPin(pin, remember); onDismiss() }
                    Role.unlock(pin, remember) -> onDismiss()
                    else -> { error = tr("رمز خاطئ", "Wrong code"); pin = "" }
                }
            }) { Text(if (newPin) tr("حفظ الرمز", "Save code") else tr("فتح", "Unlock")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

@Composable
private fun EmptyWarehouses(onAdd: () -> Unit) =
    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Amber, Brown)), RoundedCornerShape(28.dp)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Rounded.Warehouse, null, tint = Color.White, modifier = Modifier.size(56.dp))
        Text(tr("أضف أول مستودع", "Add your first warehouse"), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(tr("لكل مستودع دوراته وإحصائياته الخاصة", "Each warehouse has its own cycles and statistics"), color = Color.White.copy(.9f))
        Button(onAdd, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brown),
            shape = RoundedCornerShape(14.dp)) { Icon(Icons.Rounded.Add, null); Text(tr(" مستودع جديد", " New warehouse")) }
    }

@Composable
private fun WarehouseDialog(w: Warehouse, canDelete: Boolean, onDismiss: () -> Unit, onSave: (Warehouse) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(w.name) }
    var cityGas by remember { mutableStateOf(w.cityGas) }
    var arched by remember { mutableStateOf(w.isArched) }
    fun t(x: Double) = if (x > 0) fmt(x) else ""
    fun t(x: Int) = if (x > 0) "$x" else ""
    var len by remember { mutableStateOf(t(w.length)) }
    var wid by remember { mutableStateOf(t(w.width)) }
    var hei by remember { mutableStateOf(t(w.height)) }
    var coolers by remember { mutableStateOf(t(w.coolers)) }
    var coolerW by remember { mutableStateOf(t(w.coolerWatts)) }
    var fans by remember { mutableStateOf(t(w.fans)) }
    var fanW by remember { mutableStateOf(t(w.fanWatts)) }
    var leds by remember { mutableStateOf(t(w.leds)) }
    var ledW by remember { mutableStateOf(t(w.ledWatts)) }
    var stages by remember { mutableStateOf("${w.stages}") }
    var gap by remember { mutableStateOf(fmt(w.gap)) }
    var confirm by remember { mutableStateOf(false) }
    val draft = w.copy(name = name.trim(), cityGas = cityGas, buildType = if (arched) 1 else 0,
        length = len.toDoubleOrNull() ?: 0.0, width = wid.toDoubleOrNull() ?: 0.0, height = hei.toDoubleOrNull() ?: 0.0,
        coolers = coolers.toIntOrNull() ?: 0, coolerWatts = coolerW.toDoubleOrNull() ?: 0.0,
        fans = fans.toIntOrNull() ?: 0, fanWatts = fanW.toDoubleOrNull() ?: 0.0,
        leds = leds.toIntOrNull() ?: 0, ledWatts = ledW.toDoubleOrNull() ?: 0.0,
        expansionStages = stages.toIntOrNull()?.coerceIn(1, 10) ?: 4, curtainGap = gap.toDoubleOrNull()?.coerceIn(0.5, 5.0) ?: 2.0)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Warehouse, null, tint = Brown) },
        title = { Text(if (canDelete) tr("تعديل المستودع", "Edit warehouse") else tr("مستودع جديد", "New warehouse")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(tr("اسم المستودع", "Warehouse name"), name, { name = it }, Icons.Rounded.Label, Modifier.fillMaxWidth(), KeyboardType.Text)

                Text(tr("نوع المستودع", "Warehouse type"), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!arched, { arched = false }, { Text(tr("مستودع مبني", "Building")) },
                        leadingIcon = { Icon(Icons.Rounded.Warehouse, null, modifier = Modifier.size(18.dp)) })
                    FilterChip(arched, { arched = true }, { Text(tr("بيت بلاستيكي مقوس", "Arched plastic house")) },
                        leadingIcon = { Icon(Icons.Rounded.Roofing, null, modifier = Modifier.size(18.dp)) })
                }
                Text(tr("الأبعاد (متر)", "Dimensions (meters)"), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(tr("الطول", "Length"), len, { len = it }, Icons.Rounded.Straighten, Modifier.weight(1f), KeyboardType.Decimal)
                    Field(tr("العرض", "Width"), wid, { wid = it }, Icons.Rounded.Straighten, Modifier.weight(1f), KeyboardType.Decimal)
                }
                Field(if (arched) tr("الارتفاع في الوسط", "Height at center") else tr("الارتفاع", "Height"), hei, { hei = it }, Icons.Rounded.Height, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                if (draft.area > 0) Text(tr("المساحة ${fmt(Math.round(draft.area).toDouble())} م²", "Area ${fmt(Math.round(draft.area).toDouble())} m²") +
                    (if (draft.volume > 0) tr(" · الحجم ${fmt(Math.round(draft.volume).toDouble())} م³", " · Volume ${fmt(Math.round(draft.volume).toDouble())} m³") else ""), color = Green, fontWeight = FontWeight.SemiBold)

                Text(tr("التدفئة", "Heating"), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!cityGas, { cityGas = false }, { Text(tr("اسطوانات غاز", "Gas cylinders")) },
                        leadingIcon = { Icon(Icons.Rounded.LocalFireDepartment, null, modifier = Modifier.size(18.dp)) })
                    FilterChip(cityGas, { cityGas = true }, { Text(tr("غاز المدينة", "City gas")) },
                        leadingIcon = { Icon(Icons.Rounded.GasMeter, null, modifier = Modifier.size(18.dp)) })
                }

                Text(tr("التجهيزات الكهربائية", "Electrical equipment"), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(tr("مبردات", "Coolers"), coolers, { coolers = it }, Icons.Rounded.AcUnit, Modifier.weight(1f))
                    Field(tr("واط للواحد", "Watts each"), coolerW, { coolerW = it }, Icons.Rounded.Bolt, Modifier.weight(1f), KeyboardType.Decimal)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(tr("مراوح", "Fans"), fans, { fans = it }, Icons.Rounded.Air, Modifier.weight(1f))
                    Field(tr("واط للواحدة", "Watts each"), fanW, { fanW = it }, Icons.Rounded.Bolt, Modifier.weight(1f), KeyboardType.Decimal)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(tr("لمبات LED", "LED bulbs"), leds, { leds = it }, Icons.Rounded.Lightbulb, Modifier.weight(1f))
                    Field(tr("واط للواحدة", "Watts each"), ledW, { ledW = it }, Icons.Rounded.Bolt, Modifier.weight(1f), KeyboardType.Decimal)
                }
                Text(tr("المراوح تُحسب مع ساعات تشغيل المبردات.", "Fans are counted with cooler running hours."), fontSize = 12.sp, color = Color.Gray)

                Text(tr("التوسعة والحجابين", "Expansion and curtains"), fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(tr("مراحل التوسعة", "Expansion stages"), stages, { stages = it }, Icons.Rounded.ViewWeek, Modifier.weight(1f))
                    Field(tr("بين الحجابين (م)", "Curtain gap (m)"), gap, { gap = it }, Icons.Rounded.SwapHoriz, Modifier.weight(1f), KeyboardType.Decimal)
                }
                if (draft.length > 0) Text(tr("كل مرحلة ${fmt(Math.round(draft.length / draft.stages * 10) / 10.0)} م. ", "Each stage ${fmt(Math.round(draft.length / draft.stages * 10) / 10.0)} m. ") +
                    tr("الحجاب الثاني خلف الأول بـ ${fmt(draft.gap)} م ليحفظ الحرارة.", "The second curtain is ${fmt(draft.gap)} m behind the first to keep the heat."), fontSize = 12.sp, color = Color.Gray)

                if (canDelete && Role.isOwner) {
                    if (!confirm) TextButton({ confirm = true }) {
                        Icon(Icons.Rounded.Delete, null, tint = Red); Text(tr(" حذف المستودع", " Delete warehouse"), color = Red)
                    } else Button(onDelete, colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                        Icon(Icons.Rounded.Warning, null); Text(tr(" تأكيد: حذف المستودع وكل بياناته", " Confirm: delete warehouse and all its data"))
                    }
                }
            }
        },
        confirmButton = { Button({ if (name.isNotBlank()) onSave(draft) }) { Text(tr("حفظ", "Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

/** مجسّم المستودع من الأعلى: المساحة المشغولة، الحجاب الأول، الحجاب الثاني، والجزء الفارغ */
@Composable
private fun WarehouseSketch(w: Warehouse, occupied: Double?, gap: Double = w.gap, modifier: Modifier = Modifier) {
    val surface = MaterialTheme.colorScheme.surfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val curtain1 = Color(0xFFB91C1C); val curtain2 = Color(0xFF92400E)
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth().height(110.dp)) {
        val pad = 8.dp.toPx()
        val ratio = (w.width / w.length).coerceIn(0.12, 0.6).toFloat()
        val wpx = size.width - pad * 2
        val hpx = (wpx * ratio).coerceAtMost(size.height - pad * 2)
        val top = (size.height - hpx) / 2
        val left = pad
        val r = if (w.isArched) hpx / 2.2f else 6.dp.toPx()
        // المستودع كاملاً
        drawRoundRect(surface, androidx.compose.ui.geometry.Offset(left, top), androidx.compose.ui.geometry.Size(wpx, hpx),
            androidx.compose.ui.geometry.CornerRadius(r, r))
        drawRoundRect(onSurface.copy(.35f), androidx.compose.ui.geometry.Offset(left, top), androidx.compose.ui.geometry.Size(wpx, hpx),
            androidx.compose.ui.geometry.CornerRadius(r, r), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        // خطوط مراحل التوسعة
        for (k in 1 until w.stages) {
            val x = left + wpx - (wpx * k / w.stages)
            drawLine(onSurface.copy(.18f), androidx.compose.ui.geometry.Offset(x, top), androidx.compose.ui.geometry.Offset(x, top + hpx),
                strokeWidth = 1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        val occ = (occupied ?: 0.0).coerceIn(0.0, w.length)
        if (occ > 0) {
            val occPx = (wpx * occ / w.length).toFloat()
            // المساحة المشغولة (من جهة البداية، يمين الشاشة)
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFFDE68A), Color(0xFFF59E0B))),
                androidx.compose.ui.geometry.Offset(left + wpx - occPx, top), androidx.compose.ui.geometry.Size(occPx, hpx),
                androidx.compose.ui.geometry.CornerRadius(r, r))
            // الحجاب الأول
            val x1 = left + wpx - occPx
            if (occ < w.length) drawLine(curtain1, androidx.compose.ui.geometry.Offset(x1, top - 4), androidx.compose.ui.geometry.Offset(x1, top + hpx + 4), strokeWidth = 4.dp.toPx())
            // الحجاب الثاني (خلف الأول لحفظ الحرارة)
            val gapPx = (wpx * gap / w.length).toFloat()
            val x2 = x1 - gapPx
            if (occ + gap < w.length) drawLine(curtain2, androidx.compose.ui.geometry.Offset(x2, top - 4), androidx.compose.ui.geometry.Offset(x2, top + hpx + 4),
                strokeWidth = 3.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
        }
    }
}

/** بطاقة التوسعة: المجسّم، الطول المشغول، الكثافة، وسجل التوسعات */
@Composable
private fun BroodingCard(s: UiState, onRecord: () -> Unit) {
    val w = s.warehouse ?: return
    val occ = s.occupied
    ElevatedCard(shape = RoundedCornerShape(22.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.OpenInFull, null, tint = Brown)
                Text(tr("  مساحة التربية", "  Brooding area"), fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                FilledTonalButton(onRecord, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.OpenInFull, null, modifier = Modifier.size(16.dp)); Text(tr(" توسعة", " Expand"))
                }
            }
            WarehouseSketch(w, occ, s.currentGap)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(Amber, CircleShape)); Text(tr("مشغول", "Occupied"), fontSize = 11.sp)
                Box(Modifier.size(width = 14.dp, height = 3.dp).background(Color(0xFFB91C1C))); Text(tr("الحجاب 1", "Curtain 1"), fontSize = 11.sp)
                Box(Modifier.size(width = 14.dp, height = 3.dp).background(Color(0xFF92400E))); Text(tr("الحجاب 2 (+${fmt(s.currentGap)} م)", "Curtain 2 (+${fmt(s.currentGap)} m)"), fontSize = 11.sp)
            }
            if (occ != null) {
                val area = occ * w.width
                Text(tr("المشغول ${fmt(occ)} م من ${fmt(w.length)} م", "Occupied ${fmt(occ)} m of ${fmt(w.length)} m") + if (area > 0) tr(" · ${fmt(Math.round(area).toDouble())} م²", " · ${fmt(Math.round(area).toDouble())} m²") else "", fontWeight = FontWeight.SemiBold)
                if (area > 0) DensityInfo(s, area)
                Text(s.expansions.joinToString("  ←  ") { tr("يوم ${it.first}: ${fmt(it.second)} م", "Day ${it.first}: ${fmt(it.second)} m") }, fontSize = 12.sp, color = Color.Gray)
            } else Text(tr("لم تُسجَّل مساحة التربية بعد. اضغط «توسعة» لتحديد الجزء المشغول.", "Brooding area not recorded yet. Tap \"Expand\" to set the occupied part."), fontSize = 13.sp, color = Color.Gray)
        }
    }
}

/** الكثافة التقديرية: طائر/م² و كغ/م² مقارنة بالمقترح لعمر اليوم */
@Composable
private fun DensityInfo(s: UiState, area: Double) {
    val c = s.cycle ?: return
    val birdsM2 = s.remaining / area
    val kgM2 = s.remaining * s.estGrams / 1000.0 / area
    val rec = recDensity(c.age, c.breed)
    val over = birdsM2 > rec * 1.1
    Column(Modifier.fillMaxWidth().background((if (over) Red else Green).copy(.08f), RoundedCornerShape(12.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(tr("≈ ${fmt(Math.round(birdsM2 * 10) / 10.0)} طائر/م² · ≈ ${fmt(Math.round(kgM2 * 10) / 10.0)} كغ/م²",
            "≈ ${fmt(Math.round(birdsM2 * 10) / 10.0)} birds/m² · ≈ ${fmt(Math.round(kgM2 * 10) / 10.0)} kg/m²"),
            fontWeight = FontWeight.Bold, color = if (over) Red else Green)
        Text(tr("المقترح لعمر اليوم ${c.age}: ≈ ${fmt(rec)} طائر/م² · مساحة ≈ ${fmt(Math.round(s.recArea).toDouble())} م²",
            "Suggested for day ${c.age}: ≈ ${fmt(rec)} birds/m² · area ≈ ${fmt(Math.round(s.recArea).toDouble())} m²"), fontSize = 12.sp)
        Text(tr("الوزن التقديري للطائر: ${s.estGrams} غ" + (if (s.weight != null) " (من آخر وزن)" else " (من المعيار)"),
            "Estimated bird weight: ${s.estGrams} g" + (if (s.weight != null) " (from last weighing)" else " (from reference)")), fontSize = 12.sp, color = Color.Gray)
        if (over) Text(tr("الطيور كبرت: حان وقت التوسعة", "Birds have grown: time to expand"), color = Red, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
    }
}

/** تسجيل توسعة: الطول المشغول بعد التوسعة */
@Composable
private fun ExpansionDialog(w: Warehouse, current: Double?, currentGap: Double, birds: Int, age: Int = 0, breed: Breed = Breed.ROSS_308, onDismiss: () -> Unit, onSave: (Double, Double) -> Unit) {
    var len by remember { mutableStateOf(current?.let { fmt(it) } ?: "") }
    var gapTxt by remember { mutableStateOf(fmt(currentGap)) }
    val g = gapTxt.toDoubleOrNull()?.coerceIn(0.5, 5.0) ?: currentGap
    val l = len.toDoubleOrNull()?.coerceIn(0.0, w.length) ?: 0.0
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.OpenInFull, null, tint = Brown) },
        title = { Text(tr("تسجيل توسعة", "Record expansion")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("اختر مرحلة أو اكتب الطول المشغول بعد نقل الحجاب.", "Choose a stage or enter the occupied length after moving the curtain."), fontSize = 13.sp, color = Color.Gray)
                FillFlow(perRow = 2, gap = 6.dp) {
                    (1..w.stages).forEach { k ->
                        val v = Math.round(w.stageLength(k) * 10) / 10.0
                        FilterChip(l == v, { len = fmt(v) }, { Text(if (k == w.stages) tr("كامل ${fmt(v)} م", "Full ${fmt(v)} m") else tr("مرحلة $k: ${fmt(v)} م", "Stage $k: ${fmt(v)} m")) })
                    }
                }
                Field(tr("الطول المشغول (م)", "Occupied length (m)"), len, { len = it }, Icons.Rounded.Straighten, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                if (w.width > 0 && age > 0) {
                    val sug = minOf(w.length, Math.ceil(birds / recDensity(age, breed) / w.width * 2) / 2)
                    AssistChip({ len = fmt(sug) }, { Text(tr("المقترح لعمر اليوم $age: ${fmt(sug)} م (≈ ${fmt(recDensity(age, breed))} طائر/م²)",
                        "Suggested for day $age: ${fmt(sug)} m (≈ ${fmt(recDensity(age, breed))} birds/m²)")) },
                        leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, tint = Brown, modifier = Modifier.size(18.dp)) })
                }
                Text(tr("المسافة بين الحجاب 1 والحجاب 2", "Gap between curtain 1 and curtain 2"), fontWeight = FontWeight.SemiBold)
                FillFlow(perRow = 3, gap = 6.dp) {
                    listOf(1.0, 1.5, 2.0, 2.5, 3.0).forEach { v ->
                        FilterChip(g == v, { gapTxt = fmt(v) }, { Text(tr("${fmt(v)} م", "${fmt(v)} m")) })
                    }
                }
                Field(tr("المسافة بين الحجابين (م)", "Curtain gap (m)"), gapTxt, { gapTxt = it }, Icons.Rounded.SwapHoriz, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                if (l > 0) {
                    WarehouseSketch(w, l, g)
                    val area = l * w.width
                    if (area > 0) Text(tr("${fmt(Math.round(area).toDouble())} م² · ≈ ${fmt(Math.round(birds / area * 10) / 10.0)} طائر/م² (تقديري)", "${fmt(Math.round(area).toDouble())} m² · ≈ ${fmt(Math.round(birds / area * 10) / 10.0)} birds/m² (estimate)"), fontWeight = FontWeight.SemiBold)
                    if (l < w.length) Text(tr("الحجاب الأول عند ${fmt(l)} م، والثاني عند ${fmt(minOf(l + g, w.length))} م", "First curtain at ${fmt(l)} m, second at ${fmt(minOf(l + g, w.length))} m"), fontSize = 12.sp, color = Color.Gray)
                }
            }
        },
        confirmButton = { Button({ if (l > 0) onSave(l, g) }) { Text(tr("حفظ التوسعة", "Save expansion")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

/** يوم الانتقال من الشربات المحمولة إلى الأوتوماتيكية (العامل أو صاحب العمل) */
@Composable
private fun DrinkerDialog(c: Cycle, onDismiss: () -> Unit, onSave: (Int, Int, Double) -> Unit) {
    var day by remember { mutableIntStateOf(c.drinkerSwitchDay) }
    var count by remember { mutableIntStateOf(c.manualDrinkers) }
    var liters by remember { mutableStateOf(fmt(c.litersPerDrinker)) }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.WaterDrop, null, tint = Blue) },
        title = { Text(tr("الشربات", "Drinkers")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("شربات محمولة في الأيام الأولى، ثم الأوتوماتيكية.", "Portable drinkers in the first days, then automatic."))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("المحمولة حتى اليوم", "Portable until day"), Modifier.weight(1f))
                    FilledTonalIconButton({ if (day > 1) day-- }) { Icon(Icons.Rounded.Remove, null) }
                    Text("$day", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp))
                    FilledIconButton({ if (day < 30) day++ }) { Icon(Icons.Rounded.Add, null) }
                }
                Text(tr("الأوتوماتيكية من اليوم ${day + 1}", "Automatic from day ${day + 1}"), color = Blue, fontWeight = FontWeight.SemiBold)
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("عدد الشربات المحمولة", "Portable drinkers"), Modifier.weight(1f))
                    FilledTonalIconButton({ if (count > 1) count-- }) { Icon(Icons.Rounded.Remove, null) }
                    Text("$count", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp))
                    FilledIconButton({ count++ }) { Icon(Icons.Rounded.Add, null) }
                }
                Text(tr("المقترح: ${c.suggestedDrinkers} (شربة لكل 80 كتكوت تقريباً)", "Suggested: ${c.suggestedDrinkers} (one per ~80 chicks)"), fontSize = 12.sp, color = Color.Gray)
                Field(tr("سعة الشربة الواحدة (لتر)", "Capacity per drinker (liters)"), liters, { liters = it }, Icons.Rounded.WaterDrop, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Text(tr("مجموع الماء عند ملء كل الشربات: ${fmt(count * (liters.toDoubleOrNull() ?: 0.0))} لتر",
                    "Total water when all drinkers are full: ${fmt(count * (liters.toDoubleOrNull() ?: 0.0))} liters"), color = Blue, fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = { Button({ onSave(day, count, liters.toDoubleOrNull()?.takeIf { it > 0 } ?: 4.0) }) { Text(tr("حفظ", "Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

@Composable
private fun StartCycleCard(onStart: (String, Int, Int, Breed) -> Unit, onCancel: (() -> Unit)?) {
    var breed by remember { mutableStateOf(Breed.ROSS_308) }
    var name by remember { mutableStateOf(tr("دورة ${Dates.format(Dates.todayEpoch())}", "Cycle ${Dates.format(Dates.todayEpoch())}")) }
    var age by remember { mutableStateOf("1") }
    var birds by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Amber, Brown)), RoundedCornerShape(28.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Image(androidx.compose.ui.res.painterResource(R.drawable.ic_logo), null, Modifier.size(56.dp))
        Text(tr("بداية تربية جديدة", "Start a new cycle"), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(tr("سجّل مرة واحدة فقط، وبعدها الأيام تتحرك تلقائياً حتى البيع", "Record once, then days advance automatically until the sale"), color = Color.White.copy(.9f))
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(tr("اسم الدورة", "Cycle name"), name, { name = it }, Icons.Rounded.Label, Modifier.fillMaxWidth(), KeyboardType.Text)
                Text(tr("السلالة", "Breed"), fontWeight = FontWeight.Bold)
                FillFlow(perRow = 2, gap = 6.dp) {
                    Breed.entries.forEach { b ->
                        FilterChip(breed == b, { breed = b }, { Text(b.label) },
                            leadingIcon = { Icon(if (b.isTurkey) Icons.Rounded.Egg else Icons.Rounded.EggAlt, null, modifier = Modifier.size(18.dp)) })
                    }
                }
                Text(tr("مدة التربية المتوقعة: ≈ ${breed.expectedDays} يوم", "Expected rearing period: ≈ ${breed.expectedDays} days") +
                    if (breed.isTurkey) tr(" (الذكور حتى 5-6 أشهر)", " (toms up to 5-6 months)") else "", fontSize = 12.sp, color = Color.Gray)
                Field(tr("عدد الكتاكيت", "Chicks count"), birds, { birds = it }, Icons.Rounded.Pets, Modifier.fillMaxWidth())
                Field(tr("عمر الكتاكيت اليوم (1 = دخلت اليوم)", "Chicks age today (1 = arrived today)"), age, { age = it }, Icons.Rounded.CalendarToday, Modifier.fillMaxWidth())
                Button(onClick = { onStart(name, (age.toIntOrNull() ?: 1).coerceAtLeast(1), birds.toIntOrNull() ?: 0, breed) },
                    enabled = (birds.toIntOrNull() ?: 0) > 0, modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp)) { Icon(Icons.Rounded.PlayArrow, null); Text(tr(" ابدأ", " Start")) }
                if (onCancel != null) TextButton(onCancel, Modifier.fillMaxWidth()) { Text(tr("إلغاء", "Cancel")) }
            }
        }
    }
}

@Composable
private fun Header(s: UiState, u: FeedUnit, onDrinker: () -> Unit) {
    val c = s.cycle!!
    val remaining = s.items.firstOrNull()?.birdsRemaining ?: c.initialBirds
    val label = birdLabel(c.age, c.breed)
    Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Amber, Brown)), RoundedCornerShape(28.dp)).padding(20.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(androidx.compose.ui.res.painterResource(R.drawable.ic_logo), null, Modifier.size(30.dp))
                Spacer(Modifier.width(8.dp))
                Text(c.name, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(50), color = Color.White.copy(.25f)) {
                    Text(if (c.isActive) tr("جارية", "Active") else tr("مُباعة", "Sold"), color = Color.White, fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(tr("العمر: اليوم ${c.age} — $label · ${c.breed.label}", "Age: day ${c.age} — $label · ${c.breed.label}"), color = Color.White.copy(.9f))
            if (c.isActive) {
                val left = c.expectedDays - c.age
                IconLine(Icons.Rounded.Flag, if (left > 0) tr("البيع المتوقع: اليوم ≈ ${c.expectedDays} (بعد ${left} يوم)", "Expected sale: day ≈ ${c.expectedDays} (in $left days)")
                    else tr("بلغت مدة التربية المتوقعة (≈ ${c.expectedDays} يوم)", "Expected rearing period reached (≈ ${c.expectedDays} days)"), Color.White)
                LinearProgressIndicator(progress = { (c.age.toFloat() / c.expectedDays).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp), color = Color.White, trackColor = Color.White.copy(.25f))
            }
            Text(tr("$remaining $label حيّة", "$remaining $label alive"), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            s.items.firstOrNull()?.takeIf { it.highMortality }?.let { t -> t.mortality?.let { m ->
                IconLine(Icons.Rounded.Warning, tr("نفوق مرتفع اليوم: ${t.record?.day?.dead} (${fmt(Math.round(m * 10) / 10.0)}%)", "High mortality today: ${t.record?.day?.dead} (${fmt(Math.round(m * 10) / 10.0)}%)"), Color.White)
            } }
            s.warehouse?.takeIf { it.area > 0 }?.let { w ->
                val density = s.remaining / s.usedArea
                IconLine(if (w.isArched) Icons.Rounded.Roofing else Icons.Rounded.Warehouse,
                    tr("${w.typeLabel} · ${fmt(Math.round(w.area).toDouble())} م² · ≈ ${fmt(Math.round(density * 10) / 10.0)} طائر/م²", "${w.typeLabel} · ${fmt(Math.round(w.area).toDouble())} m² · ≈ ${fmt(Math.round(density * 10) / 10.0)} birds/m²"), Color.White)
                if (s.needsExpansion) IconLine(Icons.Rounded.OpenInFull, tr("الطيور كبرت: حان وقت التوسعة", "Birds have grown: time to expand"), Color.White)
            }
            if (c.isActive) Row(Modifier.clickable(onClick = onDrinker), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.WaterDrop, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text(" " + when {
                    c.age <= c.drinkerSwitchDay -> tr("شربات محمولة حتى اليوم ${c.drinkerSwitchDay} (${c.manualDrinkers} شربة)", "Portable drinkers until day ${c.drinkerSwitchDay} (${c.manualDrinkers} drinkers)")
                    c.age == c.drinkerSwitchDay + 1 -> tr("اليوم: الانتقال إلى الشربات الأوتوماتيكية", "Today: switch to automatic drinkers")
                    else -> tr("شربات أوتوماتيكية منذ اليوم ${c.drinkerSwitchDay + 1}", "Automatic drinkers since day ${c.drinkerSwitchDay + 1}")
                }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Icon(Icons.Rounded.Edit, null, tint = Color.White.copy(.7f), modifier = Modifier.padding(start = 4.dp).size(14.dp))
            }
            s.weight?.let { w ->
                IconLine(Icons.Rounded.Scale, tr("الوزن ${w.grams} غ (يوم ${w.day}) · المعيار ${w.ref} غ", "Weight ${w.grams} g (day ${w.day}) · reference ${w.ref} g") +
                    (w.fcr?.let { " · FCR ${fmt(Math.round(it * 100) / 100.0)}" } ?: ""), Color.White)
            }
            if (c.isActive) VACCINE_DAYS.firstOrNull { it >= c.age }?.let { v ->
                IconLine(Icons.Rounded.Vaccines, if (v == c.age) tr("اليوم موعد الفكسين", "Vaccine due today") else tr("الفكسين القادم: اليوم $v (بعد ${v - c.age} أيام)", "Next vaccine: day $v (in ${v - c.age} days)"), Color.White)
            } else {
                IconLine(Icons.Rounded.Payments, if (Role.isOwner) tr("بيع ${c.soldCount} بمبلغ ${fmt(c.soldAmount)} دج — ${Dates.format(c.soldEpochDay!!)}", "Sold ${c.soldCount} for ${fmt(c.soldAmount)} DA — ${Dates.format(c.soldEpochDay!!)}")
                    else tr("مُباعة في ${Dates.format(c.soldEpochDay!!)}", "Sold on ${Dates.format(c.soldEpochDay!!)}"), Color.White)
                val gap = c.saleGap(s.remaining)
                if (gap != 0 && Role.isOwner) IconLine(Icons.Rounded.SearchOff, if (gap > 0) tr("مفقود عند البيع: $gap طائر", "Missing at sale: $gap birds") else tr("زيادة عند البيع: ${-gap}", "Surplus at sale: ${-gap}"), Color.White)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniStat(tr("البداية", "Start"), "${c.initialBirds}", Modifier.weight(1f))
                MiniStat(tr("الميت", "Dead"), "${s.totalDead}", Modifier.weight(1f))
                MiniStat(tr("أكل (${u.short})", "Feed (${u.short})"), fmt(u.fromKg(s.totalFeed)), Modifier.weight(1f))
                MiniStat(tr("مصروف", "Expense"), fmt(s.totalExpense), Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniStat(tr("حالات مرض", "Disease cases"), "${s.diseaseCases}", Modifier.weight(1f))
                MiniStat(tr("آخر تنظيف", "Last cleaning"), s.lastCleaningDay?.let { tr("يوم $it", "Day $it") } ?: "—", Modifier.weight(1f))
                MiniStat(tr("نجارة (كيس)", "Shavings (bags)"), "${s.litterBags}", Modifier.weight(1f))
                if (s.warehouse?.cityGas != true) MiniStat(tr("غاز منتهٍ", "Gas used"), "${s.totalGas}", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, m: Modifier) =
    Column(m.background(Color.White.copy(.18f), RoundedCornerShape(12.dp)).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color.White, fontWeight = FontWeight.Bold)
        Text(label, color = Color.White.copy(.85f), fontSize = 11.sp)
    }

@Composable
private fun DayCard(d: DayItem, u: FeedUnit, cityGas: Boolean, isToday: Boolean, locked: Boolean = false, drinkerDay: Int = 7, onClick: () -> Unit) {
    val r = d.record?.day
    ElevatedCard(onClick = onClick, shape = RoundedCornerShape(22.dp),
        modifier = when {
            d.highMortality -> Modifier.border(2.dp, Red, RoundedCornerShape(22.dp))
            isToday -> Modifier.border(2.dp, Amber, RoundedCornerShape(22.dp))
            else -> Modifier
        },
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Text("${d.dayNumber}", fontWeight = FontWeight.Bold, color = Brown)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text((if (isToday) tr("اليوم · ", "Today · ") else "") + tr("اليوم ${d.dayNumber} · ${d.label}", "Day ${d.dayNumber} · ${d.label}"), fontWeight = FontWeight.Bold)
                    Text(d.date, color = Color.Gray, fontSize = 12.sp)
                }
                if (d.highMortality) Icon(Icons.Rounded.Warning, tr("نفوق مرتفع", "High mortality"), tint = Red)
                if ((r?.avgWeight ?: 0) > 0) Icon(Icons.Rounded.Scale, tr("وزن", "Weight"), tint = Blue)
                if (d.isVaccineDay) Icon(Icons.Rounded.Vaccines, tr("فكسين", "Vaccine"), tint = Purple)
                if ((r?.occupiedLength ?: 0.0) > 0) Icon(Icons.Rounded.OpenInFull, tr("توسعة", "Expansion"), tint = Brown)
                if (d.dayNumber == drinkerDay + 1) Icon(Icons.Rounded.WaterDrop, tr("الشربات الأوتوماتيكية", "Automatic drinkers"), tint = Blue)
                if (r == null) Icon(Icons.Rounded.EditNote, tr("لم يُسجّل", "Not recorded"), tint = Color.Gray)
                if (locked) Icon(Icons.Rounded.Lock, tr("مقفل", "Locked"), tint = Color.Gray)
            }
            if (r == null) {
                Text(if (d.isVaccineDay) tr("يوم الفكسين — اضغط لتسجيله", "Vaccine day — tap to record") else tr("لم يُسجّل بعد — اضغط للتسجيل", "Not recorded yet — tap to record"),
                    color = if (d.isVaccineDay) Purple else Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                return@Column
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Stat(Icons.Rounded.Pets, tr("المتبقي", "Remaining"), "${d.birdsRemaining}", Green, Modifier.weight(1f))
                Stat(Icons.Rounded.HeartBroken, tr("الميت", "Dead"), "${r.dead}", Red, Modifier.weight(1f))
                Stat(Icons.Rounded.Grass, tr("أكل (${u.short})", "Feed (${u.short})"), fmt(u.fromKg(r.feedConsumed)), Amber, Modifier.weight(1f))
                if (!cityGas) Stat(Icons.Rounded.LocalFireDepartment, tr("غاز انتهى", "Gas used"), "${r.gasCylinders}", Orange, Modifier.weight(1f))
            }
            d.record.meds.forEach { m ->
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (m.type == MedType.VACCINE) Icons.Rounded.Vaccines else Icons.Rounded.Medication,
                        null, tint = Purple, modifier = Modifier.size(18.dp))
                    Text("  " + medText(m), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    PhotoStrip(m.photos, 40.dp)
                }
            }
            d.record.notes.forEach { n ->
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(n.kind.icon(), null, tint = n.kind.color(), modifier = Modifier.size(18.dp))
                    Text("  " + noteText(n), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    PhotoStrip(n.photos, 40.dp)
                }
            }
            if (r.expense > 0) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Payments, null, tint = Green, modifier = Modifier.size(18.dp))
                Text(tr("  مصروف العامل: ${fmt(r.expense)} دج", "  Worker expense: ${fmt(r.expense)} DA") + if (r.expenseNote.isNotBlank()) " (${r.expenseNote})" else "",
                    fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun Stat(icon: ImageVector, label: String, value: String, color: Color, modifier: Modifier) {
    Column(modifier.background(color.copy(.08f), RoundedCornerShape(14.dp)).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        Text(value, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(label, fontSize = 11.sp, color = Color.Gray)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditSheet(cycle: Cycle, item: DayItem, startUnit: FeedUnit, s: UiState, onDismiss: () -> Unit, onSave: (DayRecord, List<Medicine>, List<DayNote>) -> Unit) {
    val d = item.record?.day ?: DayRecord(cycleId = cycle.id, dayNumber = item.dayNumber)
    val cityGas = s.warehouse?.cityGas == true
    var u by remember { mutableStateOf(startUnit) }
    var feedUsed by remember { mutableStateOf(fmt(u.fromKg(d.feedConsumed))) }
    /** تغيير الوحدة يحوّل القيمة المكتوبة تلقائياً */
    val switchUnit: (FeedUnit) -> Unit = { nu ->
        feedUsed.toDoubleOrNull()?.let { feedUsed = fmt(nu.fromKg(u.toKg(it))) }
        u = nu
    }
    var gas by remember { mutableIntStateOf(d.gasCylinders) }
    var dead by remember { mutableStateOf("${d.dead}") }
    var missing by remember { mutableStateOf(if (d.missing > 0) "${d.missing}" else "") }
    var weight by remember { mutableStateOf(if (d.avgWeight > 0) "${d.avgWeight}" else "") }
    // الساعات: تُملأ من اليوم السابق إن لم تُسجَّل
    val prev = s.items.firstOrNull { it.dayNumber == item.dayNumber - 1 }?.record?.day
    var lightH by remember { mutableStateOf(fmt(if (item.record != null) d.lightHours else prev?.lightHours ?: 0.0).takeIf { it != "0" } ?: "") }
    var coolH by remember { mutableStateOf(fmt(if (item.record != null) d.coolerHours else prev?.coolerHours ?: 0.0).takeIf { it != "0" } ?: "") }
    var expense by remember { mutableStateOf(fmt(d.expense)) }
    var note by remember { mutableStateOf(d.expenseNote) }
    val meds = remember { mutableStateListOf<Medicine>().apply { item.record?.meds?.let { addAll(it) } } }
    var medName by remember { mutableStateOf("") }
    var medDose by remember { mutableStateOf("") }
    val medPhotos = remember { mutableStateListOf<String>() }
    val autoPhotos = remember { mutableStateListOf<String>() }  // صور منسوخة من المخزون
    var editingMed by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var pendingFile by remember { mutableStateOf<File?>(null) }
    var photoForNote by remember { mutableStateOf(false) }
    val notes = remember { mutableStateListOf<DayNote>().apply { item.record?.notes?.let { addAll(it) } } }
    var noteKind by remember { mutableStateOf(NoteKind.OBSERVATION) }
    var noteTitle by remember { mutableStateOf("") }
    var noteCount by remember { mutableStateOf("") }
    var noteAmount by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    val notePhotos = remember { mutableStateListOf<String>() }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingFile
        if (ok && f != null && f.length() > 0) {
            if (photoForNote) notePhotos.add(f.absolutePath) else medPhotos.add(f.absolutePath)
        } else f?.delete()
        pendingFile = null
    }
    val takePhotoFor: (Boolean) -> Unit = { forNote ->
        photoForNote = forNote
        val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
        val f = File(dir, "img_${System.currentTimeMillis()}.jpg")
        pendingFile = f
        val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        camera.launch(uri)
    }
    val takePhoto = { takePhotoFor(false) }
    var medAmount by remember { mutableStateOf("") }
    var medUnit by remember { mutableStateOf("غ") }
    var medPer by remember { mutableStateOf("100") }
    var medWater by remember { mutableStateOf("") }
    var medType by remember { mutableStateOf(if (item.isVaccineDay) MedType.VACCINE else MedType.TREATMENT) }

    val label = item.label
    // المخزون بعد هذا التعديل (نطرح القيمة القديمة ونضيف الجديدة)
    val feedAfter = (s.feedStock?.stock ?: 0.0) + d.feedConsumed - u.toKg(feedUsed.toDoubleOrNull() ?: 0.0)
    val gasAfter = (s.gasStock?.stock ?: 0.0) + d.gasCylinders - gas
    val remainingBirds = item.birdsStart - (dead.toIntOrNull() ?: 0) - (missing.toIntOrNull() ?: 0)

    Dialog(onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        CompositionLocalProvider(LocalLayoutDirection provides (if (Lang.en) LayoutDirection.Ltr else LayoutDirection.Rtl)) {
            Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Amber, Brown))).padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onDismiss) { Icon(Icons.Rounded.Close, tr("إغلاق", "Close"), tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(tr("اليوم ${item.dayNumber} · ${item.label}", "Day ${item.dayNumber} · ${item.label}"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(item.date, fontSize = 12.sp, color = Color.White.copy(.85f))
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp, 12.dp, 20.dp, 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (item.isVaccineDay) IconLine(Icons.Rounded.Vaccines, tr("اليوم ${item.dayNumber} هو يوم الفكسين", "Day ${item.dayNumber} is a vaccine day"), Purple)
                if (item.dayNumber == cycle.drinkerSwitchDay + 1) IconLine(Icons.Rounded.WaterDrop, tr("اليوم: الانتقال إلى الشربات الأوتوماتيكية", "Today: switch to automatic drinkers"), Blue)
                else if (item.dayNumber <= cycle.drinkerSwitchDay) IconLine(Icons.Rounded.WaterDrop, tr("شربات محمولة (${cycle.manualDrinkers} شربة مقترحة)", "Portable drinkers (${cycle.manualDrinkers} suggested)"), Blue)

                Section(Icons.Rounded.Pets, tr("القطيع ($label)", "Flock ($label)"), Green)
                Text(tr("العدد في بداية اليوم: ${item.birdsStart}", "Count at start of day: ${item.birdsStart}"), color = Color.Gray)
                Field(tr("الميت اليوم", "Dead today"), dead, { dead = it }, Icons.Rounded.HeartBroken, Modifier.fillMaxWidth())
                Text(tr("المتبقي الكلي: $remainingBirds $label", "Total remaining: $remainingBirds $label"), color = Green, fontWeight = FontWeight.Bold)
                Field(tr("متوسط وزن العيّنة (غ) — اختياري", "Average sample weight (g) — optional"), weight, { weight = it }, Icons.Rounded.Scale, Modifier.fillMaxWidth())
                Text(tr("زن 10 طيور أو أكثر واقسم على عددها. المعيار التقريبي لليوم ${item.dayNumber}: ${refWeight(item.dayNumber, cycle.breed)} غ", "Weigh 10 or more birds and divide by their number. Approx. reference for day ${item.dayNumber}: ${refWeight(item.dayNumber, cycle.breed)} g"),
                    fontSize = 12.sp, color = Color.Gray)

                Section(Icons.Rounded.Grass, tr("الأكل (${u.label})", "Feed (${u.label})"), Amber)
                UnitSelector(u, switchUnit)
                Field(tr("الأكل الذي انتهى اليوم", "Feed used today"), feedUsed, { feedUsed = it }, Icons.Rounded.RestaurantMenu, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                BagButtons(u, feedUsed) { feedUsed = it }
                IconLine(Icons.Rounded.Inventory2, tr("المخزون بعد اليوم: ${fmt(u.fromKg(feedAfter))} ${u.short}", "Stock after today: ${fmt(u.fromKg(feedAfter))} ${u.short}"),
                    if (feedAfter <= 0) Red else Green)

                if (!cityGas) {
                    Section(Icons.Rounded.LocalFireDepartment, tr("الغاز", "Gas"), Orange)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("اسطوانات انتهت اليوم", "Cylinders emptied today"), Modifier.weight(1f))
                        FilledTonalIconButton({ if (gas > 0) gas-- }) { Icon(Icons.Rounded.Remove, null) }
                        Text("$gas", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp))
                        FilledIconButton({ gas++ }) { Icon(Icons.Rounded.Add, null) }
                    }
                    IconLine(Icons.Rounded.Inventory2, tr("اسطوانات ممتلئة متبقية: ${fmt(gasAfter)}", "Full cylinders left: ${fmt(gasAfter)}"), if (gasAfter <= 0) Red else Green)
                }

                Section(Icons.Rounded.Medication, tr("الأدوية", "Medicines"), Purple)
                // نسخ أدوية الأمس: كل المعطيات (الاسم، النوع، المقدار، الماء، الملاحظة، الصور)
                val yMeds = s.items.firstOrNull { it.dayNumber == item.dayNumber - 1 }?.record?.meds ?: emptyList()
                if (yMeds.isNotEmpty()) OutlinedButton({
                    yMeds.forEach { ym ->
                        if (meds.none { it.name.trim().equals(ym.name.trim(), true) }) {
                            val copied = ym.photos.mapIndexedNotNull { i, src ->
                                runCatching {
                                    val dst = File(File(ctx.filesDir, "photos").apply { mkdirs() }, "day_${System.currentTimeMillis()}_${ym.id}_$i.jpg")
                                    File(src).copyTo(dst, overwrite = true); dst.absolutePath
                                }.getOrNull()
                            }
                            meds.add(ym.copy(id = 0, dayId = d.id, photoPath = copied.joinPhotos()))
                        }
                    }
                }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.ContentCopy, null, tint = Purple); Spacer(Modifier.width(6.dp))
                    Text(tr("نسخ أدوية الأمس (${yMeds.size})", "Copy yesterday's medicines (${yMeds.size})"), color = Purple)
                }
                meds.toList().forEach { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (m.type == MedType.VACCINE) Icons.Rounded.Vaccines else Icons.Rounded.Medication, null, tint = Purple)
                        Text(" " + medText(m) + " (${m.type.label})", Modifier.weight(1f), fontSize = 13.sp)
                        PhotoStrip(m.photos, 44.dp)
                        // تعديل: يُنقل الدواء إلى الخانات، ثم «حفظ التعديل»
                        IconButton({
                            meds.remove(m); editingMed = true
                            medName = m.name; medDose = m.dose; medType = m.type; medUnit = m.unit
                            medAmount = if (m.amount > 0) fmt(m.amount) else ""; medPer = fmt(m.perLiters)
                            medWater = if (m.waterLiters > 0) fmt(m.waterLiters) else ""
                            medPhotos.clear(); medPhotos.addAll(m.photos)
                        }) { Icon(Icons.Rounded.Edit, tr("تعديل", "Edit"), tint = Blue) }
                        IconButton({ meds.remove(m) }) { Icon(Icons.Rounded.Close, null, tint = Red) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MedType.entries.forEach { t -> FilterChip(medType == t, { medType = t }, { Text(t.label) }) }
                }
                Field(tr("اسم الدواء", "Medicine name"), medName, { medName = it }, Icons.Rounded.Medication, Modifier.fillMaxWidth(), KeyboardType.Text)
                if (s.medStock.isNotEmpty()) {
                    Text(tr("اختر من مخزون المستودع", "Pick from warehouse stock"), fontSize = 13.sp, color = Purple, fontWeight = FontWeight.SemiBold)
                    FillFlow(perRow = 3, gap = 8.dp) {
                        s.medStock.forEach { m ->
                            val sel = medName.trim().equals(m.name, true)
                            Surface(onClick = {
                                medName = m.name; medUnit = m.unit
                                // نسخ صور الدواء من المخزون إلى صور دواء اليوم (نسخة مستقلة حتى لا تُحذف صور المخزون)
                                autoPhotos.forEach { File(it).delete(); medPhotos.remove(it) }
                                autoPhotos.clear()
                                m.photos.forEachIndexed { i, src ->
                                    runCatching {
                                        val dst = File(File(ctx.filesDir, "photos").apply { mkdirs() }, "day_${System.currentTimeMillis()}_$i.jpg")
                                        File(src).copyTo(dst, overwrite = true); medPhotos.add(dst.absolutePath); autoPhotos.add(dst.absolutePath)
                                    }
                                }
                            }, shape = RoundedCornerShape(14.dp),
                                color = if (sel) Purple.copy(.18f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = if (sel) androidx.compose.foundation.BorderStroke(2.dp, Purple) else null) {
                                Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (m.photos.isNotEmpty()) PhotoThumb(m.photos.first(), 56.dp)
                                    else Box(Modifier.size(56.dp).background(Purple.copy(.12f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Medication, null, tint = Purple)
                                    }
                                    Text(m.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text("${fmt(m.stock)} ${tv(m.unit)}", fontSize = 11.sp, color = if (m.stock <= 0) Red else Color.Gray)
                                }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(tr("المقدار", "Amount"), medAmount, { medAmount = it }, Icons.Rounded.Science, Modifier.weight(1f), KeyboardType.Decimal)
                    listOf("غ", "مل").forEach { u -> FilterChip(medUnit == u, { medUnit = u }, { Text(tv(u)) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(tr("لكل (لتر ماء)", "Per (liters of water)"), medPer, { medPer = it }, Icons.Rounded.WaterDrop, Modifier.weight(1f), KeyboardType.Decimal)
                    Field(tr("ماء اليوم (لتر)", "Water today (liters)"), medWater, { medWater = it }, Icons.Rounded.WaterDrop, Modifier.weight(1f), KeyboardType.Decimal)
                }
                // الدواء والفكسين في الشربات المحمولة: ماء كل الشربات، ومقدار كل شربة
                val portable = item.dayNumber <= cycle.drinkerSwitchDay
                if (portable) {
                    val totalW = cycle.manualDrinkers * cycle.litersPerDrinker
                    AssistChip({ medWater = fmt(totalW) },
                        { Text(tr("في ${cycle.manualDrinkers} شربة × ${fmt(cycle.litersPerDrinker)} ل = ${fmt(totalW)} لتر",
                            "In ${cycle.manualDrinkers} drinkers × ${fmt(cycle.litersPerDrinker)} L = ${fmt(totalW)} liters")) },
                        leadingIcon = { Icon(Icons.Rounded.WaterDrop, null, tint = Blue, modifier = Modifier.size(18.dp)) })
                }
                val preview = Medicine(dayId = 0, name = "", dose = "", type = medType,
                    amount = medAmount.toDoubleOrNull() ?: 0.0, perLiters = medPer.toDoubleOrNull() ?: 100.0,
                    waterLiters = medWater.toDoubleOrNull() ?: 0.0)
                if (portable && preview.amount > 0 && preview.perLiters > 0)
                    IconLine(Icons.Rounded.WaterDrop, tr("في كل شربة (${fmt(cycle.litersPerDrinker)} لتر): ${fmt(Math.round(preview.amount * cycle.litersPerDrinker / preview.perLiters * 100) / 100.0)} ${tv(medUnit)}",
                        "Per drinker (${fmt(cycle.litersPerDrinker)} L): ${fmt(Math.round(preview.amount * cycle.litersPerDrinker / preview.perLiters * 100) / 100.0)} ${tv(medUnit)}"), Blue)
                if (preview.amount > 0 && preview.waterLiters > 0)
                    IconLine(Icons.Rounded.Calculate, tr("الكمية المطلوبة: ${fmt(preview.required)} ${tv(medUnit)} لـ ${fmt(preview.waterLiters)} لتر", "Required amount: ${fmt(preview.required)} ${tv(medUnit)} for ${fmt(preview.waterLiters)} liters"), Blue)
                OutlinedTextField(medDose, { medDose = it }, Modifier.fillMaxWidth(), label = { Text(tr("ملاحظة على الدواء", "Note about the medicine")) },
                    leadingIcon = { Icon(Icons.Rounded.Notes, null) }, minLines = 2, maxLines = 5,
                    shape = RoundedCornerShape(14.dp))
                PhotoPicker(medPhotos, if (medPhotos.isEmpty()) tr("التقاط صورة للدواء", "Take a photo of the medicine") else tr("صورة أخرى", "Another photo")) { takePhoto() }
                OutlinedButton(onClick = {
                    if (medName.isNotBlank()) {
                        meds.add(preview.copy(dayId = d.id, name = medName.trim(), dose = medDose.trim(), unit = medUnit, photoPath = medPhotos.toList().joinPhotos()))
                        medName = ""; medDose = ""; medAmount = ""; medWater = ""; medPhotos.clear(); autoPhotos.clear(); editingMed = false
                    }
                }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text(if (editingMed) tr("حفظ تعديل الدواء", "Save medicine changes") else tr("إضافة الدواء", "Add medicine"))
                }

                Section(Icons.Rounded.EditNote, tr("ملاحظات اليوم", "Day notes"), Blue)
                notes.toList().forEach { n ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(n.kind.icon(), null, tint = n.kind.color())
                        Text(" " + noteText(n), Modifier.weight(1f), fontSize = 13.sp)
                        PhotoStrip(n.photos, 44.dp)
                        IconButton({
                            notes.remove(n); editingNote = true
                            noteKind = n.kind; noteTitle = n.title; noteText = n.note
                            noteCount = if (n.count > 0) "${n.count}" else ""; noteAmount = if (n.amount > 0) fmt(n.amount) else ""
                            notePhotos.clear(); notePhotos.addAll(n.photos)
                        }) { Icon(Icons.Rounded.Edit, tr("تعديل", "Edit"), tint = Blue) }
                        IconButton({ notes.remove(n) }) { Icon(Icons.Rounded.Close, null, tint = Red) }
                    }
                }
                FillFlow(perRow = 2, gap = 6.dp) {
                    NoteKind.entries.forEach { k ->
                        val on = noteKind == k
                        FilterChip(on, { noteKind = k; noteTitle = "" }, { Text(k.label) },
                            leadingIcon = { Icon(k.icon(), null, tint = k.color(), modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = k.color().copy(.18f)),
                            border = FilterChipDefaults.filterChipBorder(true, on,
                                borderColor = k.color().copy(.55f), selectedBorderColor = k.color(),
                                borderWidth = 1.dp, selectedBorderWidth = 1.5.dp))
                    }
                }
                val presets = when (noteKind) { NoteKind.DISEASE -> DISEASES; NoteKind.CLEANING -> CLEANING_TYPES; else -> emptyList() }
                if (presets.isNotEmpty()) {
                    val pc = noteKind.color()
                    Column(Modifier.fillMaxWidth().background(pc.copy(.06f), RoundedCornerShape(18.dp)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lightbulb, null, tint = pc, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("اقتراحات", "Suggestions"), style = MaterialTheme.typography.labelLarge, color = pc)
                        }
                        FillFlow(perRow = 2, gap = 6.dp) {
                            presets.forEach { p ->
                                val on = noteTitle == p
                                Surface(onClick = { noteTitle = p }, shape = RoundedCornerShape(50),
                                    color = if (on) pc.copy(.2f) else Color.Transparent,
                                    border = androidx.compose.foundation.BorderStroke(if (on) 1.5.dp else 1.dp, pc.copy(if (on) 1f else .45f))) {
                                    Text(p, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
                when (noteKind) {
                    NoteKind.DISEASE -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(tr("اسم المرض", "Disease name"), noteTitle, { noteTitle = it }, Icons.Rounded.Coronavirus, Modifier.weight(1.4f), KeyboardType.Text)
                        Field(tr("المصابة", "Affected"), noteCount, { noteCount = it }, Icons.Rounded.Pets, Modifier.weight(1f))
                    }
                        diseaseInfo(noteTitle)?.let { info ->
                            Column(Modifier.fillMaxWidth().background(Red.copy(.07f), RoundedCornerShape(14.dp)).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Info, null, tint = Red, modifier = Modifier.size(18.dp))
                                    Text("  " + info.name, fontWeight = FontWeight.Bold, color = Red)
                                }
                                Text(tr("الأعراض", "Symptoms"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(info.symptoms, fontSize = 13.sp)
                                if (info.colors.isNotEmpty()) {
                                    Text(tr("لون الفضلات ودلالته المحتملة", "Dropping color and possible meaning"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    info.colors.forEach { dc ->
                                        Row(verticalAlignment = Alignment.Top) {
                                            Box(Modifier.padding(top = 3.dp).size(14.dp).background(Color(dc.argb), CircleShape)
                                                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(.25f), CircleShape))
                                            Column(Modifier.padding(start = 8.dp)) {
                                                Text(dc.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                Text(dc.meaning, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }
                                Text(tr("العلاج (فصيلة الدواء)", "Treatment (drug class)"), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(info.treatment, fontSize = 13.sp)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.MedicalServices, null, tint = Orange, modifier = Modifier.size(16.dp))
                                    Text(tr("  معلومة عامة فقط: التشخيص والدواء والجرعة عند الطبيب البيطري.",
                                        "  General information only: diagnosis, medicine and dose are for the vet to decide."),
                                        fontSize = 12.sp, color = Orange, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                    NoteKind.CLEANING -> Field(tr("نوع التنظيف", "Cleaning type"), noteTitle, { noteTitle = it }, Icons.Rounded.CleaningServices, Modifier.fillMaxWidth(), KeyboardType.Text)
                    NoteKind.LITTER, NoteKind.STRAW -> {
                        val sk = if (noteKind == NoteKind.LITTER) StockKind.LITTER else StockKind.STRAW
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (sk == StockKind.LITTER) tr("أكياس فُرشت اليوم", "Bags spread today") else tr("قطع تبن فُرشت اليوم", "Straw pieces spread today"), Modifier.weight(1f))
                            FilledTonalIconButton({ noteCount = ((noteCount.toIntOrNull() ?: 0) - 1).coerceAtLeast(0).toString() }) { Icon(Icons.Rounded.Remove, null) }
                            Text(noteCount.ifEmpty { "0" }, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 14.dp))
                            FilledIconButton({ noteCount = ((noteCount.toIntOrNull() ?: 0) + 1).toString() }) { Icon(Icons.Rounded.Add, null) }
                        }
                        val left = (s.stockOf(sk)?.stock ?: 0.0) - (noteCount.toIntOrNull() ?: 0) -
                            notes.filter { it.kind == noteKind }.sumOf { it.count } + (item.record?.notes?.filter { it.kind == noteKind }?.sumOf { it.count } ?: 0)
                        IconLine(Icons.Rounded.Inventory2, tr("المتبقي في المخزون: ${fmt(left)} ${tv(sk.unit)}", "Left in stock: ${fmt(left)} ${tv(sk.unit)}"), if (left <= 0) Red else Green)
                    }
                    NoteKind.OBSERVATION -> {}
                }
                OutlinedTextField(noteText, { noteText = it }, Modifier.fillMaxWidth(), label = { Text(tr("الملاحظة", "Note")) },
                    leadingIcon = { Icon(Icons.Rounded.Notes, null) }, minLines = 2, maxLines = 5, shape = RoundedCornerShape(14.dp))
                PhotoPicker(notePhotos, if (notePhotos.isEmpty()) tr("صورة", "Photo") else tr("صورة أخرى", "Another photo")) { takePhotoFor(true) }
                OutlinedButton(onClick = {
                    val valid = when (noteKind) {
                        NoteKind.DISEASE, NoteKind.CLEANING -> noteTitle.isNotBlank()
                        NoteKind.LITTER, NoteKind.STRAW -> (noteCount.toIntOrNull() ?: 0) > 0
                        NoteKind.OBSERVATION -> noteText.isNotBlank() || notePhotos.isNotEmpty()
                    }
                    if (valid) {
                        notes.add(DayNote(dayId = d.id, kind = noteKind, title = noteTitle.trim(),
                            count = noteCount.toIntOrNull() ?: 0, amount = noteAmount.toDoubleOrNull() ?: 0.0,
                            note = noteText.trim(), photoPath = notePhotos.toList().joinPhotos()))
                        noteTitle = ""; noteCount = ""; noteAmount = ""; noteText = ""; notePhotos.clear(); editingNote = false
                    }
                }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text(if (editingNote) tr("حفظ تعديل الملاحظة", "Save note changes") else tr("إضافة ${noteKind.label}", "Add ${noteKind.label}"))
                }

                s.warehouse?.takeIf { it.hasElectric }?.let { w ->
                    Section(Icons.Rounded.Bolt, tr("الكهرباء", "Electricity"), Color(0xFFCA8A04))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (w.leds > 0) Field(tr("ساعات الإضاءة", "Lighting hours"), lightH, { lightH = it }, Icons.Rounded.Lightbulb, Modifier.weight(1f), KeyboardType.Decimal)
                        if (w.coolers > 0 || w.fans > 0) Field(tr("ساعات التبريد", "Cooling hours"), coolH, { coolH = it }, Icons.Rounded.AcUnit, Modifier.weight(1f), KeyboardType.Decimal)
                    }
                    val k = w.kwh(lightH.toDoubleOrNull() ?: 0.0, coolH.toDoubleOrNull() ?: 0.0)
                    if (k > 0) IconLine(Icons.Rounded.Bolt, tr("الاستهلاك التقديري: ${fmt(Math.round(k * 10) / 10.0)} ك.و.س", "Estimated consumption: ${fmt(Math.round(k * 10) / 10.0)} kWh") +
                        (if (Role.isOwner && Settings.kwhPrice > 0) tr(" ≈ ${fmt(Math.round(k * Settings.kwhPrice).toDouble())} دج", " ≈ ${fmt(Math.round(k * Settings.kwhPrice).toDouble())} DA") else ""), Color(0xFFCA8A04))
                }

                Section(Icons.Rounded.Payments, tr("مصروف العامل (دج)", "Worker expense (DA)"), Green)
                Field(tr("المبلغ", "Amount"), expense, { expense = it }, Icons.Rounded.Payments, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Field(tr("ملاحظة (فيما صُرف)", "Note (what it was spent on)"), note, { note = it }, Icons.Rounded.Notes, Modifier.fillMaxWidth(), KeyboardType.Text)

                Button(onClick = {
                    onSave(d.copy(
                        feedConsumed = u.toKg(feedUsed.toDoubleOrNull() ?: 0.0),
                        gasCylinders = if (cityGas) 0 else gas, dead = dead.toIntOrNull() ?: 0, missing = missing.toIntOrNull() ?: 0, avgWeight = weight.toIntOrNull() ?: 0,
                        lightHours = lightH.toDoubleOrNull() ?: 0.0, coolerHours = coolH.toDoubleOrNull() ?: 0.0,
                        expense = expense.toDoubleOrNull() ?: 0.0, expenseNote = note
                    ), meds.toList(), notes.toList())
                }, Modifier.fillMaxWidth().height(52.dp).padding(top = 4.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(8.dp)); Text(tr("حفظ", "Save"), fontSize = 16.sp)
                }
            }
            }
        }
    }}
}

/** أزرار سريعة للأكياس: كيس كامل أو نصف كيس، تُضاف للقيمة بالوحدة المختارة */
@Composable
private fun BagButtons(u: FeedUnit, value: String, onChange: (String) -> Unit) {
    val bag = FeedUnit.BAG.kg
    fun add(kg: Double) = onChange(fmt(((value.toDoubleOrNull() ?: 0.0) + u.fromKg(kg)).coerceAtLeast(0.0)))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        AssistChip({ add(bag / 2) }, { Text(tr("+ ½ كيس", "+ ½ bag")) }, Modifier.weight(1f),
            leadingIcon = { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp)) })
        AssistChip({ add(bag) }, { Text(tr("+ 1 كيس", "+ 1 bag")) }, Modifier.weight(1f),
            leadingIcon = { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp)) })
        AssistChip({ add(-bag / 2) }, { Text("− ½") }, Modifier.weight(0.7f))
        IconButton({ onChange("0") }) { Icon(Icons.Rounded.Backspace, tr("مسح", "Clear"), tint = Red) }
    }
    value.toDoubleOrNull()?.takeIf { it > 0 }?.let { v ->
        val bags = u.toKg(v) / bag
        Text(tr("= ${fmt(Math.round(bags * 100) / 100.0)} كيس (${fmt(u.toKg(v))} كغ)", "= ${fmt(Math.round(bags * 100) / 100.0)} bags (${fmt(u.toKg(v))} kg)"), fontSize = 12.sp, color = Color.Gray)
    }
}

/** بطاقة المخزون: العلف، الغاز، والأدوية — مع تقدير النفاد */
@Composable
private fun StockCard(s: UiState, u: FeedUnit, onDeliver: (StockKind) -> Unit, onHistory: () -> Unit, onShortage: () -> Unit, onPrices: () -> Unit = {}) {
    ElevatedCard(shape = RoundedCornerShape(22.dp), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Inventory, null, tint = Brown)
                Text(tr("  مخزون المستودع", "  Warehouse stock"), fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
            }
            // الأزرار في سطر مستقل حتى لا تتداخل مع العنوان
            FillFlow(perRow = 3, gap = 8.dp) {
                if (Role.isOwner) TextButton(onPrices) { Icon(Icons.Rounded.Sell, null, modifier = Modifier.size(18.dp)); Text(tr(" الأسعار", " Prices")) }
                if (Role.isOwner) TextButton(onShortage) { Icon(Icons.Rounded.RemoveCircle, null, tint = Red, modifier = Modifier.size(18.dp)); Text(tr(" ناقص", " Shortage"), color = Red) }
                TextButton(onHistory) { Icon(Icons.Rounded.History, null, modifier = Modifier.size(18.dp)); Text(tr(" السجل", " Log")) }
            }
            val pending = s.deliveries.count { !it.confirmed }
            if (pending > 0 && Role.isOwner) Surface(onClick = onHistory, shape = RoundedCornerShape(12.dp), color = Orange.copy(.12f)) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PendingActions, null, tint = Orange)
                    Text(tr("  $pending توصيل سجّله العامل بانتظار تأكيدك", "  $pending deliveries recorded by the worker awaiting your confirmation"), color = Orange, fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.ChevronLeft, null, tint = Orange)
                }
            }
            if (s.lowStock.isNotEmpty()) Row(
                Modifier.fillMaxWidth().background(Red.copy(.1f), RoundedCornerShape(12.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.NotificationsActive, null, tint = Red)
                Text(tr("  اطلب التوصيل من صاحب المستودع: ", "  Request delivery from the warehouse owner: ") + s.lowStock.joinToString(tr("، ", ", ")) { tv(it.name) },
                    color = Red, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
            s.stock.forEach { line ->
                if (line.kind == StockKind.MEDICINE && line == s.medStock.first())
                    Text(tr("الأدوية واللقاحات في المخزون (${s.medStock.size})", "Medicines & vaccines in stock (${s.medStock.size})"),
                        fontWeight = FontWeight.Bold, color = Purple, modifier = Modifier.padding(top = 4.dp))
                val icon = line.kind.icon(); val color = line.kind.color()
                val qty = if (line.kind == StockKind.FEED) "${fmt(u.fromKg(line.stock))} ${u.short}" else "${fmt(line.stock)} ${tv(line.unit)}"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (line.photos.isNotEmpty()) PhotoThumb(line.photos.first(), 44.dp)
                    else Box(Modifier.size(36.dp).background(color.copy(.12f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(tv(line.name), fontWeight = FontWeight.SemiBold)
                        Text(line.daysLeft?.let { tr("يكفي حوالي ${fmt(Math.floor(it * 10) / 10)} يوم", "Lasts about ${fmt(Math.floor(it * 10) / 10)} days") }
                            ?: if (line.received == 0.0) tr("لم يُسجَّل أي توصيل", "No delivery recorded") else tr("لا يوجد معدّل استهلاك بعد", "No consumption rate yet"),
                            fontSize = 12.sp, color = if (line.isLow && line.received > 0) Red else Color.Gray)
                    }
                    Text(qty, fontWeight = FontWeight.Bold, color = if (line.isLow && line.received > 0) Red else MaterialTheme.colorScheme.onSurface)
                }
            }
            Text(tr("تسجيل توصيل", "Record delivery"), fontSize = 13.sp, color = Color.Gray)
            FillFlow(perRow = 3, gap = 8.dp) {
                StockKind.entries.filter { it != StockKind.GAS || s.warehouse?.cityGas != true }.forEach { k ->
                    val icon = k.icon(); val color = k.color()
                    Surface(onClick = { onDeliver(k) }, shape = RoundedCornerShape(16.dp),
                        color = color.copy(.12f)) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(icon, null, tint = color, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Add, null, tint = color, modifier = Modifier.size(16.dp))
                                Text(k.short, fontWeight = FontWeight.Bold, color = color)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** سطر دواء في توصيل متعدد */
data class MedLine(val name: String, val qty: Double, val unit: String, val price: Double, val photos: String? = null)

/** تسجيل دفعة جديدة جلبها صاحب المستودع */
@Composable
private fun DeliveryDialog(
    startKind: StockKind, startUnit: FeedUnit, medNames: List<String>, cityGas: Boolean, onDismiss: () -> Unit,
    onSave: (StockKind, String, Double, String, Double, String, String?) -> Unit,
    stock: List<StockLine> = emptyList(), startShortage: Boolean = false
) {
    // صور الدواء الجديد في التوصيل
    val ctx = LocalContext.current
    val dPhotos = remember { mutableStateListOf<String>() }
    var pending by remember { mutableStateOf<File?>(null) }
    val cam = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pending
        if (ok && f != null && f.length() > 0) dPhotos.add(f.absolutePath) else f?.delete()
        pending = null
    }
    val takeDeliveryPhoto = {
        val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
        val f = File(dir, "med_${System.currentTimeMillis()}.jpg"); pending = f
        cam.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f))
    }
    var kind by remember { mutableStateOf(startKind) }
    var shortage by remember { mutableStateOf(startShortage) }
    // توصيل عدة أدوية أو لقاحات دفعة واحدة: (الاسم، الكمية، الوحدة، الثمن)
    val medItems = remember { mutableStateListOf<MedLine>() }
    var actual by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("") }
    var fu by remember { mutableStateOf(startUnit) }
    var medName by remember { mutableStateOf("") }
    var medUnit by remember { mutableStateOf("غ") }
    var price by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(if (shortage) Icons.Rounded.RemoveCircle else Icons.Rounded.LocalShipping, null, tint = if (shortage) Red else Brown) },
        title = { Text(if (shortage) tr("تسجيل ناقص", "Record shortage") else tr("توصيل جديد", "New delivery")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (Role.isOwner) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!shortage, { shortage = false }, { Text(tr("توصيل", "Delivery")) },
                        leadingIcon = { Icon(Icons.Rounded.LocalShipping, null, modifier = Modifier.size(18.dp)) })
                    FilterChip(shortage, { shortage = true }, { Text(tr("ناقص", "Shortage")) },
                        leadingIcon = { Icon(Icons.Rounded.RemoveCircle, null, tint = Red, modifier = Modifier.size(18.dp)) })
                }
                if (shortage) Text(tr("علف أو دواء أو اسطوانات أو تبن أو نجارة ناقصة عن الحساب. يُخصم من المخزون ويظهر عند المراجعة.", "Feed, medicine, cylinders, straw or shavings short of the records. Deducted from stock and shown at review."),
                    fontSize = 12.sp, color = Color.Gray)
                FillFlow(perRow = 3, gap = 6.dp) {
                    StockKind.entries.filter { it != StockKind.GAS || !cityGas }.forEach { k ->
                        FilterChip(kind == k, { kind = k }, { Text(k.label) })
                    }
                }
                when (kind) {
                    StockKind.FEED -> {
                        UnitSelector(fu) { nu -> qty.toDoubleOrNull()?.let { qty = fmt(nu.fromKg(fu.toKg(it))) }; fu = nu }
                        Field(tr("الكمية (${fu.label})", "Quantity (${fu.label})"), qty, { qty = it }, Icons.Rounded.Grass, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                        BagButtons(fu, qty) { qty = it }
                        qty.toDoubleOrNull()?.takeIf { fu != FeedUnit.KG }?.let { Text(tr("= ${fmt(fu.toKg(it))} كغ", "= ${fmt(fu.toKg(it))} kg"), color = Color.Gray, fontSize = 12.sp) }
                    }
                    StockKind.GAS -> Field(tr("عدد الاسطوانات الممتلئة", "Number of full cylinders"), qty, { qty = it }, Icons.Rounded.LocalFireDepartment, Modifier.fillMaxWidth())
                    StockKind.LITTER -> Field(tr("عدد أكياس النجارة", "Number of shavings bags"), qty, { qty = it }, Icons.Rounded.Forest, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                    StockKind.STRAW -> Field(tr("عدد قطع التبن", "Number of straw pieces"), qty, { qty = it }, Icons.Rounded.Agriculture, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                    StockKind.MEDICINE -> {
                        medItems.forEach { it2 ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Medication, null, tint = Purple, modifier = Modifier.size(18.dp))
                                Text("  ${it2.name}: ${fmt(it2.qty)} ${tv(it2.unit)}" + (if (it2.price > 0 && Role.isOwner) " · ${fmt(it2.price)} " + tr("دج", "DA") else ""),
                                    Modifier.weight(1f), fontSize = 14.sp)
                                PhotoStrip(it2.photos.photoList(), 32.dp)
                                IconButton({ medItems.remove(it2) }, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, null, tint = Red, modifier = Modifier.size(16.dp)) }
                            }
                        }
                        Field(tr("اسم الدواء", "Medicine name"), medName, { medName = it }, Icons.Rounded.Medication, Modifier.fillMaxWidth(), KeyboardType.Text)
                        if (medNames.isNotEmpty()) FillFlow(perRow = 2, gap = 6.dp) {
                            medNames.forEach { n -> SuggestionChip({ medName = n }, { Text(n) }) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Field(tr("الكمية", "Quantity"), qty, { qty = it }, Icons.Rounded.Science, Modifier.weight(1f), KeyboardType.Decimal)
                            listOf("غ", "مل").forEach { un -> FilterChip(medUnit == un, { medUnit = un }, { Text(tv(un)) }) }
                        }
                        Text(tr("مثال: علبة 500 غ أو قارورة 1000 مل", "e.g. 500 g box or 1000 ml bottle"), color = Color.Gray, fontSize = 12.sp)
                        if (!shortage) PhotoPicker(dPhotos, if (dPhotos.isEmpty()) tr("صورة الدواء", "Medicine photo") else tr("صورة أخرى", "Another photo")) { takeDeliveryPhoto() }
                        if (!shortage) OutlinedButton({
                            val q = qty.toDoubleOrNull() ?: 0.0
                            if (medName.isNotBlank() && q > 0) {
                                medItems.add(MedLine(medName.trim(), q, medUnit, price.toDoubleOrNull() ?: 0.0, dPhotos.toList().joinPhotos()))
                                medName = ""; qty = ""; price = ""; dPhotos.clear()
                            }
                        }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp))
                            Text(tr("إضافة دواء آخر لنفس التوصيل", "Add another medicine to this delivery"))
                        }
                    }
                }
                if (shortage) {
                    val line = stock.firstOrNull { it.kind == kind && (kind != StockKind.MEDICINE || it.name.equals(medName.trim(), true)) }
                    if (line != null) {
                        val sys = if (kind == StockKind.FEED) fu.fromKg(line.stock) else line.stock
                        val un = if (kind == StockKind.FEED) fu.short else line.unit
                        Text(tr("حسب الحساب: ${fmt(sys)} ${tv(un)}", "Per records: ${fmt(sys)} ${tv(un)}"), fontWeight = FontWeight.SemiBold)
                        Field(tr("أو أدخل الموجود فعلاً (جرد)", "Or enter what is actually there (inventory)"), actual, { v ->
                            actual = v; v.toDoubleOrNull()?.let { qty = fmt((sys - it).coerceAtLeast(0.0)) }
                        }, Icons.Rounded.Inventory, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                    }
                } else if (Role.isOwner)
                Field(tr("الثمن (دج، اختياري)", "Price (DA, optional)"), price, { price = it }, Icons.Rounded.Payments, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Field(tr("ملاحظة (اختياري)", "Note (optional)"), note, { note = it }, Icons.Rounded.Notes, Modifier.fillMaxWidth(), KeyboardType.Text)
            }
        },
        confirmButton = {
            Button({
                val q0 = qty.toDoubleOrNull() ?: 0.0
                val q = if (shortage) -q0 else q0
                if (shortage) { price = ""; if (!note.startsWith(tr("ناقص", "Shortage"))) note = (tr("ناقص ", "Shortage ") + note).trim() }
                if (kind == StockKind.MEDICINE && !shortage && medItems.isNotEmpty()) {
                    // حفظ القائمة + الدواء المكتوب حالياً إن وُجد
                    if (medName.isNotBlank() && q0 > 0) medItems.add(MedLine(medName.trim(), q0, medUnit, price.toDoubleOrNull() ?: 0.0, dPhotos.toList().joinPhotos()))
                    medItems.forEach { m ->
                        onSave(kind, m.name, m.qty, m.unit, m.price.takeIf { it > 0 } ?: Prices.costOf(kind, m.name, m.qty), note.trim(), m.photos)
                    }
                    return@Button
                }
                if (q0 <= 0 || (kind == StockKind.MEDICINE && medName.isBlank())) return@Button
                when (kind) {
                    StockKind.FEED -> onSave(kind, "العلف", fu.toKg(q), "كغ", price.toDoubleOrNull() ?: Prices.costOf(kind, "", fu.toKg(q)).takeIf { !shortage } ?: 0.0, note.trim(), null)
                    StockKind.GAS -> onSave(kind, "اسطوانة غاز", q, "اسطوانة", price.toDoubleOrNull() ?: Prices.costOf(kind, "", q).takeIf { !shortage } ?: 0.0, note.trim(), null)
                    StockKind.LITTER, StockKind.STRAW -> onSave(kind, kind.arLabel, q, kind.unit, price.toDoubleOrNull() ?: Prices.costOf(kind, "", q).takeIf { !shortage } ?: 0.0, note.trim(), null)
                    StockKind.MEDICINE -> onSave(kind, medName.trim(), q, medUnit, price.toDoubleOrNull() ?: Prices.costOf(kind, medName, q).takeIf { !shortage } ?: 0.0, note.trim(), dPhotos.toList().joinPhotos().takeIf { !shortage })
                }
            }, colors = if (shortage) ButtonDefaults.buttonColors(containerColor = Red) else ButtonDefaults.buttonColors()) {
                Text(if (shortage) tr("حفظ الناقص", "Save shortage") else tr("حفظ التوصيل", "Save delivery"))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

/** سجل كل التوصيلات */
@Composable
private fun DeliveriesDialog(list: List<Delivery>, u: FeedUnit, onDismiss: () -> Unit, onDelete: (Delivery) -> Unit,
                             onConfirm: (Delivery, Double) -> Unit, onEdit: (Delivery) -> Unit = {}) {
    var editing by remember { mutableStateOf<Delivery?>(null) }
    var confirm by remember { mutableStateOf<Delivery?>(null) }
    var checking by remember { mutableStateOf<Delivery?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.History, null, tint = Brown) },
        title = { Text(tr("سجل التوصيلات", "Deliveries log")) },
        text = {
            if (list.isEmpty()) Text(tr("لا توجد توصيلات بعد", "No deliveries yet"))
            else LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list, key = { it.id }) { dl ->
                    val qty = (if (dl.quantity < 0) tr("ناقص ", "Shortage ") else "") +
                        (if (dl.kind == StockKind.FEED) "${fmt(u.fromKg(kotlin.math.abs(dl.quantity)))} ${u.short}" else "${fmt(kotlin.math.abs(dl.quantity))} ${tv(dl.unit)}")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(dl.kind.icon(), null, tint = dl.kind.color())
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text("${tv(dl.itemName)}: $qty", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(Dates.format(dl.epochDay) + (if (dl.price > 0 && Role.isOwner) tr(" · ${fmt(dl.price)} دج", " · ${fmt(dl.price)} DA") else "") +
                                (if (dl.note.isNotBlank()) " · ${dl.note}" else ""), fontSize = 12.sp, color = Color.Gray)
                            if (!dl.confirmed) Text(if (Role.isOwner) tr("سجّله العامل · بانتظار تأكيدك", "Recorded by worker · awaiting your confirmation") else tr("بانتظار تأكيد صاحب العمل", "Awaiting owner confirmation"),
                                fontSize = 11.sp, color = Orange, fontWeight = FontWeight.SemiBold)
                        }
                        if (Role.isOwner) IconButton({ editing = dl }) { Icon(Icons.Rounded.Edit, tr("تعديل", "Edit"), tint = Blue) }
                        if (!dl.confirmed && Role.isOwner) IconButton({ checking = dl }) { Icon(Icons.Rounded.FactCheck, tr("تأكيد", "Confirm"), tint = Orange) }
                        if (!Role.isOwner) Unit
                        else if (confirm == dl) TextButton({ onDelete(dl); confirm = null }) { Text(tr("تأكيد", "Confirm"), color = Red) }
                        else IconButton({ confirm = dl }) { Icon(Icons.Rounded.Delete, null, tint = Red) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("إغلاق", "Close")) } }
    )
    editing?.let { dl -> EditDeliveryDialog(dl, u, onDismiss = { editing = null }) { onEdit(it); editing = null } }
    checking?.let { dl -> ConfirmDeliveryDialog(dl, u, onDismiss = { checking = null }) { q -> onConfirm(dl, q); checking = null } }
}

/** تعديل توصيل أو ناقص (صاحب العمل فقط): الكمية، الاسم، الثمن، الملاحظة، والصور */
@Composable
private fun EditDeliveryDialog(dl: Delivery, u: FeedUnit, onDismiss: () -> Unit, onSave: (Delivery) -> Unit) {
    val isFeed = dl.kind == StockKind.FEED
    val isMed = dl.kind == StockKind.MEDICINE
    val negative = dl.quantity < 0
    val abs = kotlin.math.abs(dl.quantity)
    var qty by remember { mutableStateOf(fmt(if (isFeed) u.fromKg(abs) else abs)) }
    var name by remember { mutableStateOf(dl.itemName) }
    var unit by remember { mutableStateOf(dl.unit) }
    var price by remember { mutableStateOf(if (dl.price > 0) fmt(dl.price) else "") }
    var note by remember { mutableStateOf(dl.note) }
    val photos = remember { mutableStateListOf<String>().apply { addAll(dl.photos) } }
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<File?>(null) }
    val cam = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pending
        if (ok && f != null && f.length() > 0) photos.add(f.absolutePath) else f?.delete()
        pending = null
    }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Edit, null, tint = Blue) },
        title = { Text(if (negative) tr("تعديل الناقص", "Edit shortage") else tr("تعديل التوصيل", "Edit delivery")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${dl.kind.label} · ${Dates.format(dl.epochDay)}", fontWeight = FontWeight.Bold)
                if (isMed) Field(tr("اسم الدواء", "Medicine name"), name, { name = it }, Icons.Rounded.Medication, Modifier.fillMaxWidth(), KeyboardType.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(tr("الكمية", "Quantity") + " (${if (isFeed) u.short else tv(unit)})", qty, { qty = it }, dl.kind.icon(), Modifier.weight(1f), KeyboardType.Decimal)
                    if (isMed) listOf("غ", "مل").forEach { un -> FilterChip(unit == un, { unit = un }, { Text(tv(un)) }) }
                }
                if (isFeed) BagButtons(u, qty) { qty = it }
                if (!negative) Field(tr("الثمن (دج)", "Price (DA)"), price, { price = it }, Icons.Rounded.Payments, Modifier.fillMaxWidth(), KeyboardType.Decimal)
                Field(tr("ملاحظة", "Note"), note, { note = it }, Icons.Rounded.Notes, Modifier.fillMaxWidth(), KeyboardType.Text)
                if (isMed) PhotoPicker(photos, if (photos.isEmpty()) tr("صورة الدواء", "Medicine photo") else tr("صورة أخرى", "Another photo")) {
                    val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
                    val f = File(dir, "med_${System.currentTimeMillis()}.jpg"); pending = f
                    cam.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f))
                }
            }
        },
        confirmButton = {
            Button({
                val q = qty.toDoubleOrNull() ?: return@Button
                if (q <= 0 || (isMed && name.isBlank())) return@Button
                val stored = if (isFeed) u.toKg(q) else q
                onSave(dl.copy(itemName = if (isMed) name.trim() else dl.itemName, unit = if (isMed) unit else dl.unit,
                    quantity = if (negative) -stored else stored, price = if (negative) 0.0 else price.toDoubleOrNull() ?: 0.0,
                    note = note.trim(), photoPath = if (isMed) photos.toList().joinPhotos() else dl.photoPath))
            }) { Text(tr("حفظ", "Save")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

/** تأكيد توصيل العامل: يطابق صاحب العمل الكمية بما أرسله فعلاً */
@Composable
private fun ConfirmDeliveryDialog(dl: Delivery, u: FeedUnit, onDismiss: () -> Unit, onOk: (Double) -> Unit) {
    val isFeed = dl.kind == StockKind.FEED
    val shown = if (isFeed) u.fromKg(dl.quantity) else dl.quantity
    val unitTxt = if (isFeed) u.short else dl.unit
    var real by remember { mutableStateOf(fmt(shown)) }
    val realStored = (real.toDoubleOrNull() ?: shown).let { if (isFeed) u.toKg(it) else it }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.FactCheck, null, tint = Orange) },
        title = { Text(tr("تأكيد التوصيل", "Confirm delivery")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${tv(dl.itemName)} · ${Dates.format(dl.epochDay)}", fontWeight = FontWeight.Bold)
                Text(tr("سجّل العامل: ${fmt(shown)} ${tv(unitTxt)}", "Worker recorded: ${fmt(shown)} ${tv(unitTxt)}"))
                Field(tr("الكمية التي أرسلتها فعلاً (${tv(unitTxt)})", "Quantity you actually sent (${tv(unitTxt)})"), real, { real = it }, dl.kind.icon(), Modifier.fillMaxWidth(), KeyboardType.Decimal)
                val diff = realStored - dl.quantity
                if (kotlin.math.abs(diff) > 1e-6) IconLine(Icons.Rounded.Warning,
                    if (diff > 0) tr("سجّل العامل أقل بـ ${fmt(if (isFeed) u.fromKg(diff) else diff)} ${tv(unitTxt)} — سيظهر كنقص في الجرد", "Worker recorded ${fmt(if (isFeed) u.fromKg(diff) else diff)} ${tv(unitTxt)} less — will show as an inventory shortage")
                    else tr("سجّل العامل أكثر بـ ${fmt(if (isFeed) u.fromKg(-diff) else -diff)} ${tv(unitTxt)}", "Worker recorded ${fmt(if (isFeed) u.fromKg(-diff) else -diff)} ${tv(unitTxt)} more"), Red)
            }
        },
        confirmButton = { Button({ onOk(realStored) }) { Text(tr("تأكيد", "Confirm")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } })
}

@Composable
private fun SellDialog(c: Cycle, remaining: Int, onDismiss: () -> Unit, onSell: (Int, Double) -> Unit) {
    var count by remember { mutableStateOf("$remaining") }
    var amount by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Sell, null, tint = Green) },
        title = { Text(tr("بيع الدجاج", "Sell chickens")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("ستنتهي الدورة عند اليوم ${c.age} وتتوقف الأيام عن التحرك.", "The cycle will end at day ${c.age} and days will stop advancing."))
                Text(tr("المتبقي حسب السجل: $remaining", "Remaining per records: $remaining"), fontWeight = FontWeight.SemiBold)
                Text(tr("اكتب العدد المُباع فعلاً، والفرق يُحسب كمفقود (اختفى أو أكلته حيوانات)", "Enter the number actually sold; the difference is counted as missing (disappeared or eaten by animals)"), fontSize = 12.sp, color = Color.Gray)
                val gap = remaining - (count.toIntOrNull() ?: remaining)
                if (gap != 0) IconLine(Icons.Rounded.SearchOff,
                    if (gap > 0) tr("مفقود عند البيع: $gap طائر", "Missing at sale: $gap birds") else tr("زيادة عند البيع: ${-gap} طائر", "Surplus at sale: ${-gap} birds"), if (gap > 0) Red else Blue)
                Field(tr("عدد المُباع", "Number sold"), count, { count = it }, Icons.Rounded.Pets, Modifier.fillMaxWidth())
                Field(tr("المبلغ الإجمالي (دج)", "Total amount (DA)"), amount, { amount = it }, Icons.Rounded.Payments, Modifier.fillMaxWidth(), KeyboardType.Decimal)
            }
        },
        confirmButton = { Button({ onSell(count.toIntOrNull() ?: 0, amount.toDoubleOrNull() ?: 0.0) }) { Text(tr("تأكيد البيع", "Confirm sale")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("إلغاء", "Cancel")) } }
    )
}

@Composable
private fun Section(icon: ImageVector, t: String, color: Color) =
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(color.copy(.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(t, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }

@Composable
private fun IconLine(icon: ImageVector, t: String, color: Color) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(t, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }

@Composable
private fun Field(
    label: String, value: String, onChange: (String) -> Unit, icon: ImageVector,
    modifier: Modifier, kb: KeyboardType = KeyboardType.Number
) = OutlinedTextField(
    value, onChange, modifier, label = { Text(label) }, singleLine = true,
    leadingIcon = { Icon(icon, null) }, shape = RoundedCornerShape(14.dp),
    keyboardOptions = KeyboardOptions(keyboardType = kb)
)

/** عدة صور مصغّرة: أول صورتين ثم «+N» */
@Composable
private fun PhotoStrip(photos: List<String>, size: androidx.compose.ui.unit.Dp) {
    if (photos.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        photos.take(2).forEach { PhotoThumb(it, size) }
        if (photos.size > 2) Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Purple.copy(.15f)),
            contentAlignment = Alignment.Center) { Text("+${photos.size - 2}", fontWeight = FontWeight.Bold, color = Purple) }
    }
}

/** التقاط عدة صور مع إمكانية حذف كل صورة */
@Composable
private fun PhotoPicker(photos: androidx.compose.runtime.snapshots.SnapshotStateList<String>, label: String, onTake: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledTonalButton(onClick = onTake, shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Rounded.AddAPhoto, null); Spacer(Modifier.width(6.dp)); Text(label)
            if (photos.isNotEmpty()) Text("  (${photos.size})", fontWeight = FontWeight.Bold)
        }
        if (photos.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            photos.toList().forEach { p ->
                Box {
                    PhotoThumb(p, 64.dp)
                    Box(Modifier.align(Alignment.TopEnd).padding(2.dp).size(22.dp).background(Red, CircleShape)
                        .clickable { File(p).delete(); photos.remove(p) }, contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Close, tr("حذف", "Delete"), tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

/** صورة مصغّرة، الضغط عليها يفتحها بالحجم الكامل */
@Composable
private fun PhotoThumb(path: String, size: androidx.compose.ui.unit.Dp) {
    var open by remember { mutableStateOf(false) }
    val bmp = rememberBitmap(path, 256)
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(Color(0xFFEDE9FE)).clickable { open = true },
        contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, tr("صورة الدواء", "Medicine photo"), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Rounded.BrokenImage, null, tint = Purple)
    }
    if (open) PhotoViewer(path) { open = false }
}

/** عارض الصورة: تكبير بإصبعين أو بضغطتين، سحب، وحفظ على الجهاز */
@Composable
private fun PhotoViewer(path: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var msg by remember { mutableStateOf<String?>(null) }
    val doSave: () -> Unit = {
        scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { saveToGallery(ctx, path) }
            msg = if (ok) tr("حُفظت الصورة في المعرض (Pictures/PoultryTracker)", "Saved to gallery (Pictures/PoultryTracker)")
                else tr("تعذّر حفظ الصورة", "Could not save the photo")
        }
    }
    // أندرويد 9 وما قبله يحتاج إذن التخزين
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) doSave() else msg = tr("يلزم إذن التخزين لحفظ الصورة", "Storage permission is needed to save the photo")
    }
    Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val big = rememberBitmap(path, 2400)
            big?.let {
                Image(it, tr("صورة", "Photo"), Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            if (scale > 1.05f) { scale = 1f; offset = androidx.compose.ui.geometry.Offset.Zero } else scale = 2.5f
                        })
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                        }
                    }
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                    contentScale = ContentScale.Fit)
            }
            Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton({
                    if (android.os.Build.VERSION.SDK_INT < 29 && ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) perm.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else doSave()
                }) { Icon(Icons.Rounded.Download, tr("حفظ على الجهاز", "Save to device")) }
                FilledTonalIconButton(onClose) { Icon(Icons.Rounded.Close, tr("إغلاق", "Close")) }
            }
            if (scale > 1.05f) Text("${fmt(Math.round(scale * 10) / 10.0)}×", color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)
                    .background(Color.Black.copy(.5f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
            msg?.let { m ->
                LaunchedEffect(m) { kotlinx.coroutines.delay(2500); msg = null }
                Text(m, color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 48.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
}

/** حفظ نسخة من الصورة في معرض الهاتف (Pictures/PoultryTracker) */
private fun saveToGallery(ctx: android.content.Context, path: String): Boolean = runCatching {
    val src = File(path); if (!src.exists()) return false
    val name = "PoultryTracker_${System.currentTimeMillis()}.jpg"
    if (android.os.Build.VERSION.SDK_INT >= 29) {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PoultryTracker")
        }
        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        ctx.contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } } ?: return false
    } else {
        @Suppress("DEPRECATION")
        val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "PoultryTracker").apply { mkdirs() }
        val dst = File(dir, name); src.copyTo(dst)
        android.media.MediaScannerConnection.scanFile(ctx, arrayOf(dst.absolutePath), arrayOf("image/jpeg"), null)
    }
    true
}.getOrDefault(false)

/** تحميل الصورة مصغّرة لتوفير الذاكرة */
@Composable
private fun rememberBitmap(path: String, maxPx: Int) = produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, path, maxPx) {
    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, o)
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }
}.value

private fun NoteKind.icon(): ImageVector = when (this) {
    NoteKind.DISEASE -> Icons.Rounded.Coronavirus
    NoteKind.OBSERVATION -> Icons.Rounded.Visibility
    NoteKind.CLEANING -> Icons.Rounded.CleaningServices
    NoteKind.LITTER -> Icons.Rounded.Forest
    NoteKind.STRAW -> Icons.Rounded.Agriculture
}

private fun StockKind.icon(): ImageVector = when (this) {
    StockKind.FEED -> Icons.Rounded.Grass
    StockKind.GAS -> Icons.Rounded.LocalFireDepartment
    StockKind.MEDICINE -> Icons.Rounded.Medication
    StockKind.LITTER -> Icons.Rounded.Forest
    StockKind.STRAW -> Icons.Rounded.Agriculture
}

private fun StockKind.color(): Color = when (this) {
    StockKind.FEED -> Amber
    StockKind.GAS -> Orange
    StockKind.MEDICINE -> Purple
    StockKind.LITTER -> Color(0xFF92400E)
    StockKind.STRAW -> Color(0xFFCA8A04)
}

private fun NoteKind.color(): Color = when (this) {
    NoteKind.DISEASE -> Red
    NoteKind.OBSERVATION -> Blue
    NoteKind.CLEANING -> Color(0xFF0891B2)
    NoteKind.LITTER -> Color(0xFF92400E)
    NoteKind.STRAW -> Color(0xFFCA8A04)
}

fun noteText(n: DayNote): String = buildString {
    when (n.kind) {
        NoteKind.DISEASE -> { append(tr("مرض: ${n.title}", "Disease: ${n.title}")); if (n.count > 0) append(tr(" — ${n.count} مصابة", " — ${n.count} affected")) }
        NoteKind.CLEANING -> append(tr("تنظيف: ${n.title}", "Cleaning: ${n.title}"))
        NoteKind.LITTER -> { append(tr("نجارة: ${n.count} كيس", "Shavings: ${n.count} bags")); if (n.amount > 0) append(tr(" — ${fmt(n.amount)} دج", " — ${fmt(n.amount)} DA")) }
        NoteKind.STRAW -> append(tr("تبن: ${n.count} قطعة", "Straw: ${n.count} pieces"))
        NoteKind.OBSERVATION -> append(tr("ملاحظة", "Note"))
    }
    if (n.note.isNotBlank()) append(if (n.kind == NoteKind.OBSERVATION) ": ${n.note}" else " · ${n.note}")
}

private fun medText(m: Medicine): String {
    val base = if (m.amount > 0) tr("${m.name}: ${fmt(m.amount)} ${tv(m.unit)} لكل ${fmt(m.perLiters)} لتر", "${m.name}: ${fmt(m.amount)} ${tv(m.unit)} per ${fmt(m.perLiters)} L") else m.name
    val req = if (m.amount > 0 && m.waterLiters > 0) tr(" — ماء ${fmt(m.waterLiters)} ل ← ${fmt(m.required)} ${tv(m.unit)}", " — water ${fmt(m.waterLiters)} L → ${fmt(m.required)} ${tv(m.unit)}") else ""
    val note = if (m.dose.isNotBlank()) " · ${m.dose}" else ""
    return base + req + note
}

/** وحدات قياس الأكل — التخزين دائماً بالكيلوغرام */
enum class FeedUnit(private val ar: String, private val en: String, private val arShort: String, private val enShort: String, val kg: Double) {
    GRAM("غرام", "Gram", "غ", "g", 0.001),
    KG("كيلوغرام", "Kilogram", "كغ", "kg", 1.0),
    BAG("كيس 50 كغ", "50 kg bag", "كيس", "bag", 50.0),
    QUINTAL("قنطار", "Quintal", "ق", "q", 100.0),
    TON("طن", "Ton", "طن", "t", 1000.0);
    val label get() = tr(ar, en)
    val short get() = tr(arShort, enShort)
    fun toKg(v: Double) = v * kg
    fun fromKg(v: Double) = v / kg
    companion object { fun from(n: String?) = entries.firstOrNull { it.name == n } ?: KG }
}

@Composable
private fun UnitSelector(selected: FeedUnit, onSelect: (FeedUnit) -> Unit) =
    FillFlow(perRow = 3, gap = 6.dp) {
        FeedUnit.entries.forEach { fu ->
            FilterChip(selected == fu, { onSelect(fu) }, { Text(fu.label) })
        }
    }

fun fmt(x: Double): String {
    if (x % 1.0 == 0.0) return x.toLong().toString()
    return "%.3f".format(java.util.Locale.US, x).trimEnd('0').trimEnd('.')
}
