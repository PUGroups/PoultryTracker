package com.poultry.tracker

import android.annotation.SuppressLint
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * تقرير PDF: نبني صفحة HTML بتصميم التطبيق (أيقونات SVG ملونة ورسوم بيانية)
 * ثم نحوّلها إلى PDF عبر أداة الطباعة في أندرويد (اختر "حفظ كـ PDF").
 */
object PdfReport {
    private var webView: WebView? = null   // نحتفظ به حتى تنتهي الطباعة

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun print(activity: Context, w: Warehouse) {
        val html = withContext(Dispatchers.IO) { buildHtml(activity, w) }
        val wv = WebView(activity)
        webView = wv
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                val pm = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
                val name = tr("تقرير ${w.name} ${Dates.format(Dates.todayEpoch())}", "Report ${w.name} ${Dates.format(Dates.todayEpoch())}")
                pm.print(name, view.createPrintDocumentAdapter(name),
                    PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build())
            }
        }
        wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    // ---------- أيقونات SVG (نفس ألوان التطبيق) ----------
    private const val AMBER = "#F59E0B"; private const val BROWN = "#B45309"; private const val GREEN = "#16A34A"
    private const val RED = "#DC2626"; private const val BLUE = "#2563EB"; private const val PURPLE = "#7C3AED"
    private const val ORANGE = "#EA580C"; private const val CYAN = "#0891B2"; private const val WOOD = "#92400E"
    private const val STRAW = "#CA8A04"
    private fun sk(k: StockKind) = when (k) {
        StockKind.FEED -> I_GRASS to AMBER; StockKind.GAS -> I_FIRE to ORANGE; StockKind.MEDICINE -> I_PILL to PURPLE
        StockKind.LITTER -> I_TREE to WOOD; StockKind.STRAW -> I_GRASS to STRAW
    }

    private fun icon(path: String, color: String, size: Int = 22) =
        """<svg width="$size" height="$size" viewBox="0 0 24 24"><path fill="$color" d="$path"/></svg>"""

    private fun badge(path: String, color: String) =
        """<span class="badge" style="background:${color}1F">${icon(path, color, 20)}</span>"""

    // مسارات أيقونات Material (Rounded)
    private const val I_BIRD = "M12 2a5 5 0 0 0-5 5c0 1.3.5 2.5 1.3 3.4C5.8 11.6 4 14.1 4 17c0 2.8 3.6 5 8 5s8-2.2 8-5c0-2.9-1.8-5.4-4.3-6.6.8-.9 1.3-2.1 1.3-3.4a5 5 0 0 0-5-5zm-2 4.5a1 1 0 1 1 0 2 1 1 0 0 1 0-2zm4 0a1 1 0 1 1 0 2 1 1 0 0 1 0-2z"
    private const val I_HEART = "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"
    private const val I_GRASS = "M12 20H2v-2h5.75A8.1 8.1 0 0 0 3 12.29c.95-.19 1.92-.29 2.92-.29 2.4 0 4.67.58 6.08 1.62V20zm10-2h-5.75c.29-.65.49-1.32.6-2H22v2zm-6.25-4c.34-2.36 2.6-4.82 6.25-5.6-3.2-.27-5.82.94-7.2 2.47-.4.4.94 3.13.95 3.13zM12 4c-1.66 1.66-1.66 4.97 0 6.63 1.66-1.66 1.66-4.97 0-6.63z"
    private const val I_FIRE = "M13.5.67s.74 2.65.74 4.8c0 2.06-1.35 3.73-3.41 3.73-2.07 0-3.63-1.67-3.63-3.73l.03-.36C5.21 7.51 4 10.62 4 14c0 4.42 3.58 8 8 8s8-3.58 8-8C20 8.61 17.41 3.8 13.5.67zM11.71 19c-1.78 0-3.22-1.4-3.22-3.14 0-1.62 1.05-2.76 2.81-3.12 1.77-.36 3.6-1.21 4.62-2.58.39 1.29.59 2.65.59 4.04 0 2.65-2.15 4.8-4.8 4.8z"
    private const val I_PILL = "M4.22 11.29l7.07-7.07a5 5 0 0 1 7.07 7.07l-7.07 7.07a5 5 0 0 1-7.07-7.07zm1.42 1.42a3 3 0 0 0 4.24 4.24l3.54-3.54-4.24-4.24-3.54 3.54z"
    private const val I_VACCINE = "M11.15 15.18L9.73 13.77l1.41-1.41 1.41 1.41 1.42-1.41-1.42-1.42 1.42-1.41 1.41 1.41 1.41-1.41-4.24-4.24-6.36 6.36 4.24 4.24 1.41-1.41zM3.08 19L6.2 15.89l-1.41-1.42c-.39-.39-.39-1.02 0-1.41L11.15 6.7l-.71-.71 1.42-1.42 6.36 6.37-1.41 1.41-.71-.71-6.36 6.36c-.39.39-1.02.39-1.41 0l-1.42-1.41-3.12 3.11L3.08 19zM20.29 6.12L17.88 3.71l1.42-1.41 2.41 2.41-1.42 1.41z"
    private const val I_MONEY = "M19 14V6c0-1.1-.9-2-2-2H3c-1.1 0-2 .9-2 2v8c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zm-9-1c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm13-6v11c0 1.1-.9 2-2 2H4v-2h17V7h2z"
    private const val I_TREE = "M16 12h2L12 2 6 12h2l-3 6h6v4h2v-4h6z"
    private const val I_VIRUS = "M12 2a1 1 0 0 1 1 1v1.07A7 7 0 0 1 16.24 5.4l.76-.76a1 1 0 1 1 1.41 1.41l-.76.76A7 7 0 0 1 19.93 11H21a1 1 0 1 1 0 2h-1.07a7 7 0 0 1-1.33 3.24l.76.76a1 1 0 1 1-1.41 1.41l-.76-.76A7 7 0 0 1 13 19.93V21a1 1 0 1 1-2 0v-1.07a7 7 0 0 1-3.24-1.33l-.76.76a1 1 0 1 1-1.41-1.41l.76-.76A7 7 0 0 1 4.07 13H3a1 1 0 1 1 0-2h1.07A7 7 0 0 1 5.4 7.76l-.76-.76a1 1 0 0 1 1.41-1.41l.76.76A7 7 0 0 1 11 4.07V3a1 1 0 0 1 1-1zm-2 7a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3zm4 3a1 1 0 1 0 0 2 1 1 0 0 0 0-2z"
    private const val I_CLEAN = "M16 11h-1V3c0-1.1-.9-2-2-2h-2c-1.1 0-2 .9-2 2v8H8c-2.76 0-5 2.24-5 5v7h18v-7c0-2.76-2.24-5-5-5zm3 10h-2v-3c0-.55-.45-1-1-1s-1 .45-1 1v3h-2v-3c0-.55-.45-1-1-1s-1 .45-1 1v3H9v-3c0-.55-.45-1-1-1s-1 .45-1 1v3H5v-5c0-1.65 1.35-3 3-3h8c1.65 0 3 1.35 3 3v5z"
    private const val I_EYE = "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 17a5 5 0 1 1 0-10 5 5 0 0 1 0 10zm0-8a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"
    private const val I_TRUCK = "M20 8h-3V4H3c-1.1 0-2 .9-2 2v11h2c0 1.66 1.34 3 3 3s3-1.34 3-3h6c0 1.66 1.34 3 3 3s3-1.34 3-3h2v-5l-3-4zM6 18.5c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5zm13.5-9l1.96 2.5H17V9.5h2.5zm-1.5 9c-.83 0-1.5-.67-1.5-1.5s.67-1.5 1.5-1.5 1.5.67 1.5 1.5-.67 1.5-1.5 1.5z"
    private const val I_BOX = "M20 2H4c-1 0-2 .9-2 2v3.01c0 .72.43 1.34 1 1.69V20c0 1.1 1.1 2 2 2h14c.9 0 2-.9 2-2V8.7c.57-.35 1-.97 1-1.69V4c0-1.1-1-2-2-2zm-5 12H9v-2h6v2zm5-7H4V4h16v3z"

    private val LOGO = """<svg width="64" height="76" viewBox="29 22 50 60">
        <path fill="#FFF7E6" d="M54,24C66,24 75,40 75,55C75,68 66,78 54,78C42,78 33,68 33,55C33,40 42,24 54,24Z"/>
        <ellipse cx="54" cy="62" rx="14" ry="12" fill="#FFC928"/><circle cx="54" cy="46" r="10" fill="#FFC928"/>
        <path fill="#E53935" d="M51,36Q53,31 55,35Q57,30 58,36Z"/>
        <circle cx="50.5" cy="45" r="1.8" fill="#3E2723"/><circle cx="57.5" cy="45" r="1.8" fill="#3E2723"/>
        <path fill="#F57C00" d="M51.5,49L56.5,49L54,53Z"/>
        <path fill="#F2B200" d="M43,60Q46,55 51,60Q47,66 43,60Z"/><path fill="#F2B200" d="M65,60Q62,55 57,60Q61,66 65,60Z"/>
        <path fill="#FFFFFF" d="M33,62L39,57L45,63L51,57L57,63L63,57L69,63L75,58C75,70 66,80 54,80C42,80 33,72 33,62Z"/>
        <path fill="none" stroke="#E0C9A6" stroke-width="1.2" stroke-linejoin="round" d="M33,62L39,57L45,63L51,57L57,63L63,57L69,63L75,58"/></svg>"""

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun n(x: Double) = if (x % 1.0 == 0.0) x.toLong().toString() else "%.2f".format(java.util.Locale.US, x).trimEnd('0').trimEnd('.')

    /** رسم أعمدة بسيط بـ SVG */
    private fun barChart(values: List<Double>, color: String, title: String, iconPath: String): String {
        if (values.isEmpty() || values.all { it == 0.0 }) return ""
        val wTot = 700.0; val h = 150.0; val pad = 24.0
        val max = values.max().coerceAtLeast(1.0)
        val bw = (wTot - pad * 2) / values.size
        val bars = values.mapIndexed { i, v ->
            val bh = v / max * (h - pad * 2)
            val x = pad + i * bw
            val label = if (values.size <= 31 || (i + 1) % 5 == 0) """<text x="${x + bw / 2}" y="${h - 6}" font-size="9" text-anchor="middle" fill="#9CA3AF">${i + 1}</text>""" else ""
            """<rect x="${x + bw * .15}" y="${h - pad - bh}" width="${bw * .7}" height="$bh" rx="${(bw * .2).coerceAtMost(4.0)}" fill="$color"/>$label"""
        }.joinToString("")
        return """<div class="chart"><div class="ch-title">${icon(iconPath, color, 18)}<span>$title</span>
            <span class="muted">${tr("الأقصى: ", "Max: ")}${n(max)}</span></div>
            <svg viewBox="0 0 $wTot $h" width="100%"><line x1="$pad" y1="${h - pad}" x2="${wTot - pad}" y2="${h - pad}" stroke="#E5E7EB"/>$bars</svg></div>"""
    }

    private fun kpi(path: String, color: String, label: String, value: String, sub: String = "") =
        """<div class="kpi">${badge(path, color)}<div><div class="kv">$value</div><div class="kl">$label</div>
           ${if (sub.isNotEmpty()) "<div class=\"ks\" style=\"color:$color\">$sub</div>" else ""}</div></div>"""

    private suspend fun buildHtml(ctx: Context, w: Warehouse): String {
        val dao = PoultryDb.get(ctx).dao()
        val cycles = dao.cyclesOf(w.id).sortedByDescending { it.startEpochDay }
        val dels = dao.deliveriesOnce(w.id)
        val allDays = cycles.flatMap { dao.daysOnce(it.id) }
        val sb = StringBuilder()

        sb.append("""<!DOCTYPE html><html dir="${if (Lang.en) "ltr" else "rtl"}" lang="${if (Lang.en) "en" else "ar"}"><head><meta charset="utf-8">
<style>
@page { size: A4; margin: 14mm 12mm; }
* { box-sizing: border-box; }
body { font-family: 'Noto Naskh Arabic','Noto Sans Arabic',sans-serif; color:#1F2937; margin:0; font-size:12px; }
.hero { background: linear-gradient(135deg,$AMBER,$BROWN); color:#fff; border-radius:22px; padding:18px 22px;
        display:flex; align-items:center; gap:16px; -webkit-print-color-adjust:exact; print-color-adjust:exact; }
.hero h1 { margin:0; font-size:24px; } .hero .sub { opacity:.9; margin-top:4px; }
.hero .pill { margin-inline-start:auto; background:rgba(255,255,255,.22); padding:6px 14px; border-radius:99px; font-weight:bold; }
h2 { display:flex; align-items:center; gap:8px; font-size:17px; margin:22px 0 10px; color:$BROWN; }
.cycle { break-before: page; } .cycle:first-of-type { break-before: auto; }
.cyc-head { display:flex; justify-content:space-between; align-items:center; background:#FFF7E6; border-radius:16px;
            padding:12px 16px; -webkit-print-color-adjust:exact; print-color-adjust:exact; }
.tag { padding:4px 12px; border-radius:99px; font-weight:bold; font-size:11px; color:#fff; }
.grid { display:grid; grid-template-columns:repeat(4,1fr); gap:10px; margin-top:12px; }
.kpi { display:flex; gap:10px; align-items:center; background:#fff; border:1px solid #F1E7D6; border-radius:16px; padding:10px; break-inside:avoid; }
.badge { width:38px; height:38px; border-radius:50%; display:inline-flex; align-items:center; justify-content:center; flex:none;
         -webkit-print-color-adjust:exact; print-color-adjust:exact; }
.kv { font-size:17px; font-weight:bold; } .kl { color:#6B7280; font-size:11px; } .ks { font-size:10.5px; font-weight:bold; }
.chart { border:1px solid #F1E7D6; border-radius:16px; padding:10px 12px; margin-top:12px; break-inside:avoid; }
.ch-title { display:flex; align-items:center; gap:6px; font-weight:bold; margin-bottom:4px; }
.muted { color:#9CA3AF; font-weight:normal; margin-inline-start:auto; font-size:11px; }
table { width:100%; border-collapse:separate; border-spacing:0; margin-top:10px; font-size:10.5px; }
th { background:$BROWN; color:#fff; padding:7px 5px; font-weight:bold; -webkit-print-color-adjust:exact; print-color-adjust:exact; }
th:first-child { border-start-start-radius:10px; } th:last-child { border-start-end-radius:10px; }
td { padding:6px 5px; border-bottom:1px solid #F3EDE2; text-align:center; vertical-align:top; }
tr:nth-child(even) td { background:#FFFBF2; -webkit-print-color-adjust:exact; print-color-adjust:exact; }
tr { break-inside:avoid; }
td.txt { text-align:start; }
.vac td { background:#F5F3FF !important; }
.chip { display:inline-flex; align-items:center; gap:3px; padding:2px 7px; border-radius:99px; margin:1px; font-size:10px;
        -webkit-print-color-adjust:exact; print-color-adjust:exact; }
.low { color:$RED; font-weight:bold; }
.footer { margin-top:24px; text-align:center; color:#9CA3AF; font-size:10px; }
</style></head><body>""")

        // ---- الغلاف ----
        sb.append("""<div class="hero">$LOGO<div><h1>${esc(w.name)}</h1>
            <div class="sub">${tr("تقرير سيرورة العمل", "Work log report")} · ${Dates.format(Dates.todayEpoch())} · ${if (w.cityGas) tr("غاز المدينة", "City gas") else tr("اسطوانات غاز", "Gas cylinders")}</div>
            ${if (w.area > 0) tr("<div class=\"sub\">${w.typeLabel} · ${n(w.length)}×${n(w.width)}×${n(w.height)} م · ${n(Math.round(w.area).toDouble())} م²", "<div class=\"sub\">${w.typeLabel} · ${n(w.length)}×${n(w.width)}×${n(w.height)} m · ${n(Math.round(w.area).toDouble())} m²") +
                (if (w.coolers > 0) tr(" · ${w.coolers} مبرد", " · ${w.coolers} coolers") else "") + (if (w.fans > 0) tr(" · ${w.fans} مروحة", " · ${w.fans} fans") else "") +
                (if (w.leds > 0) tr(" · ${w.leds} لمبة LED", " · ${w.leds} LED bulbs") else "") + "</div>" else ""}</div>
            <div class="pill">${cycles.size} ${tr("دورة", "cycles")}</div></div>""")

        // ---- المخزون الحالي ----
        sb.append("""<h2>${icon(I_BOX, BROWN)} ${tr("المخزون الحالي", "Current stock")}</h2><div class="grid">""")
        val feedStock = dels.filter { it.kind == StockKind.FEED }.sumOf { it.quantity } - allDays.sumOf { it.day.feedConsumed }
        sb.append(kpi(I_GRASS, AMBER, "العلف", tr("${n(feedStock / FeedUnit.BAG.kg)} كيس", "${n(feedStock / FeedUnit.BAG.kg)} bags"), tr("${n(feedStock)} كغ", "${n(feedStock)} kg")))
        if (!w.cityGas) {
            val g = dels.filter { it.kind == StockKind.GAS }.sumOf { it.quantity } - allDays.sumOf { it.day.gasCylinders }
            sb.append(kpi(I_FIRE, ORANGE, tr("اسطوانات ممتلئة", "Full cylinders"), n(g)))
        }
        listOf(StockKind.LITTER to NoteKind.LITTER, StockKind.STRAW to NoteKind.STRAW).forEach { (k, nk) ->
            val got = dels.filter { it.kind == k }.sumOf { it.quantity }
            if (got > 0) {
                val left = got - allDays.flatMap { it.notes }.filter { it.kind == nk }.sumOf { it.count }
                val (p, col) = sk(k)
                sb.append(kpi(p, col, k.label, "${n(left)} ${tv(k.unit)}", if (left <= 0) tr("نفد", "Out") else ""))
            }
        }
        dels.filter { it.kind == StockKind.MEDICINE }.groupBy { tv(it.itemName).trim().lowercase() }.forEach { (k, ds) ->
            val used = allDays.flatMap { it.meds }.filter { it.name.trim().lowercase() == k }.sumOf { it.consumed }
            val left = ds.sumOf { it.quantity } - used
            sb.append(kpi(I_PILL, PURPLE, esc(tv(ds.first().itemName)), "${n(left)} ${tv(ds.first().unit)}",
                if (left <= 0) tr("نفد", "Out") else ""))
        }
        sb.append("</div>")

        // ---- الدورات ----
        for (c in cycles) {
            val days = dao.daysOnce(c.id).associateBy { it.day.dayNumber }
            val recs = days.values
            val dead = recs.sumOf { it.day.dead }
            val missing = recs.sumOf { it.day.missing }
            val alive = c.initialBirds - dead - missing
            val feed = recs.sumOf { it.day.feedConsumed }
            val gas = recs.sumOf { it.day.gasCylinders }
            val expense = recs.sumOf { it.day.expense }
            val notes = recs.flatMap { it.notes }
            val litter = notes.filter { it.kind == NoteKind.LITTER }
            val sick = notes.filter { it.kind == NoteKind.DISEASE }.sumOf { it.count }
            val mort = if (c.initialBirds > 0) dead * 100.0 / c.initialBirds else 0.0

            sb.append("""<div class="cycle"><h2>${icon(I_BIRD, AMBER)} ${esc(c.name)}</h2>
              <div class="cyc-head"><div><b>${tr("البداية:", "Start:")}</b> ${Dates.format(c.startEpochDay)} &nbsp;·&nbsp; <b>${tr("العمر:", "Age:")}</b> ${c.age} ${tr("يوم", "days")}
              &nbsp;·&nbsp; <b>${birdLabel(c.age, c.breed)}</b> · ${c.breed.label}</div>
              <span class="tag" style="background:${if (c.isActive) GREEN else BLUE}">${if (c.isActive) tr("جارية", "Active") else tr("مُباعة ${Dates.format(c.soldEpochDay!!)}", "Sold ${Dates.format(c.soldEpochDay!!)}")}</span></div>
              <div class="grid">""")
            sb.append(kpi(I_BIRD, GREEN, tr("حيّة من ${c.initialBirds}", "Alive of ${c.initialBirds}"), "$alive"))
            sb.append(kpi(I_HEART, RED, tr("الميت", "Dead"), "$dead", tr("نفوق ${n(Math.round(mort * 10) / 10.0)}%", "Mortality ${n(Math.round(mort * 10) / 10.0)}%")))
            if (!c.isActive && Role.isOwner && alive != c.soldCount) sb.append(kpi(I_BIRD, RED, tr("المفقود عند البيع", "Missing at sale"),
                if (alive > c.soldCount) tr("${alive - c.soldCount} طائر", "${alive - c.soldCount} birds") else tr("زيادة ${c.soldCount - alive}", "Surplus ${c.soldCount - alive}"), tr("المتبقي حسب السجل $alive", "Remaining per records $alive")))
            sb.append(kpi(I_GRASS, AMBER, tr("علف مستهلك", "Feed used"), tr("${n(Math.round(feed / FeedUnit.BAG.kg * 10) / 10.0)} كيس", "${n(Math.round(feed / FeedUnit.BAG.kg * 10) / 10.0)} bags"),
                if (alive > 0) tr("${n(Math.round(feed / alive * 100) / 100.0)} كغ/طائر", "${n(Math.round(feed / alive * 100) / 100.0)} kg/bird") else ""))
            if (!w.cityGas) sb.append(kpi(I_FIRE, ORANGE, tr("اسطوانات غاز", "Gas cylinders"), "$gas"))
            sb.append(kpi(I_MONEY, GREEN, tr("مصروف العامل", "Worker expense"), tr("${n(expense)} دج", "${n(expense)} DA")))
            sb.append(kpi(I_TREE, WOOD, tr("نجارة الحطب", "Wood shavings"), tr("${litter.sumOf { it.count }} كيس", "${litter.sumOf { it.count }} bags"),
                if (litter.sumOf { it.amount } > 0 && Role.isOwner) tr("${n(litter.sumOf { it.amount })} دج", "${n(litter.sumOf { it.amount })} DA") else ""))
            val straw = notes.filter { it.kind == NoteKind.STRAW }.sumOf { it.count }
            if (straw > 0) sb.append(kpi(I_GRASS, STRAW, tr("التبن", "Straw"), tr("$straw قطعة", "$straw pieces")))
            sb.append(kpi(I_VIRUS, RED, tr("حالات مرض", "Disease cases"), "$sick"))
            recs.filter { it.day.avgWeight > 0 }.maxByOrNull { it.day.dayNumber }?.let { wr ->
                val dN = wr.day.dayNumber
                val aliveAt = c.initialBirds - recs.filter { it.day.dayNumber <= dN }.sumOf { it.day.dead + it.day.missing }
                val feedAt = recs.filter { it.day.dayNumber <= dN }.sumOf { it.day.feedConsumed }
                val meat = aliveAt * wr.day.avgWeight / 1000.0
                sb.append(kpi(I_BIRD, BLUE, tr("الوزن (يوم $dN) · المعيار ${refWeight(dN, c.breed)} غ", "Weight (day $dN) · reference ${refWeight(dN, c.breed)} g"), tr("${wr.day.avgWeight} غ", "${wr.day.avgWeight} g"),
                    if (meat > 0 && feedAt > 0) "FCR ${n(Math.round(feedAt / meat * 100) / 100.0)}" else ""))
            }
            if (!c.isActive && Role.isOwner) sb.append(kpi(I_MONEY, BLUE, tr("بيع ${c.soldCount}", "Sold ${c.soldCount}"), tr("${n(c.soldAmount)} دج", "${n(c.soldAmount)} DA"),
                tr("الصافي ${n(c.soldAmount - expense - litter.sumOf { it.amount })} دج", "Net ${n(c.soldAmount - expense - litter.sumOf { it.amount })} DA")))
            sb.append("</div>")

            // نتيجة الدورة (صاحب العمل)
            if (Role.isOwner) {
                val res = cycleResult(c, recs, dao.expensesOnce(c.id), w)
                sb.append("""<div class="chart"><div class="ch-title">${icon(I_MONEY, BLUE, 18)}<span>${if (c.isActive) tr("التكاليف حتى الآن", "Costs so far") else tr("نتيجة الدورة", "Cycle result")}</span></div><table>""")
                fun r(l: String, v: Double) = sb.append(tr("<tr><td class=\"txt\">$l</td><td>${n(Math.round(v).toDouble())} دج</td></tr>", "<tr><td class=\"txt\">$l</td><td>${n(Math.round(v).toDouble())} DA</td></tr>"))
                r(tr("الكتاكيت", "Chicks"), res.chicks); r("العلف", res.feed); if (!w.cityGas) r(tr("الغاز", "Gas"), res.gas); r(tr("الأدوية", "Medicines"), res.meds)
                r(tr("النجارة والتبن", "Shavings & straw"), res.litter)
                if (res.kwh > 0) r(tr("الكهرباء (${n(Math.round(res.kwh).toDouble())} ك.و.س)", "Electricity (${n(Math.round(res.kwh).toDouble())} kWh)"), res.electricity)
                r(tr("مصروف العامل", "Worker expense"), res.worker)
                dao.expensesOnce(c.id).forEach { r(esc(it.title), it.amount) }
                sb.append(tr("<tr><td class=\"txt\"><b>مجموع التكاليف</b></td><td><b>${n(Math.round(res.costs).toDouble())} دج</b></td></tr>", "<tr><td class=\"txt\"><b>Total costs</b></td><td><b>${n(Math.round(res.costs).toDouble())} DA</b></td></tr>"))
                if (!c.isActive) {
                    r(tr("مبلغ البيع", "Sale amount"), res.income)
                    val col = if (res.profit >= 0) GREEN else RED
                    sb.append(tr("<tr><td class=\"txt\" style=\"color:$col\"><b>${if (res.profit >= 0) "الربح الصافي" else "الخسارة"}</b></td><td style=\"color:$col\"><b>${n(Math.round(kotlin.math.abs(res.profit)).toDouble())} دج</b></td></tr>", "<tr><td class=\"txt\" style=\"color:$col\"><b>${if (res.profit >= 0) "Net profit" else "Loss"}</b></td><td style=\"color:$col\"><b>${n(Math.round(kotlin.math.abs(res.profit)).toDouble())} DA</b></td></tr>"))
                }
                sb.append("</table></div>")
            }

            // رسوم بيانية
            val range = 1..c.age
            sb.append(barChart(range.map { (days[it]?.day?.dead ?: 0).toDouble() }, RED, tr("الوفيات اليومية", "Daily deaths"), I_HEART))
            sb.append(barChart(range.map { days[it]?.day?.feedConsumed ?: 0.0 }, AMBER, tr("استهلاك العلف اليومي (كغ)", "Daily feed consumption (kg)"), I_GRASS))

            // جدول يومي
            sb.append("""<table><tr><th>${tr("اليوم", "Day")}</th><th>${tr("التاريخ", "Date")}</th><th>${tr("العدد", "Count")}</th><th>${tr("الميت", "Dead")}</th><th>${tr("المتبقي", "Remaining")}</th>
                <th>${tr("علف (كغ)", "Feed (kg)")}</th>${if (!w.cityGas) tr("<th>غاز</th>", "<th>Gas</th>") else ""}<th>${tr("مصروف", "Expense")}</th><th>${tr("الأدوية والملاحظات", "Medicines & notes")}</th></tr>""")
            var birds = c.initialBirds
            for (d in range) {
                val r = days[d]
                val start = birds
                birds -= (r?.day?.dead ?: 0) + (r?.day?.missing ?: 0)
                if (r == null) {
                    sb.append("""<tr${if (d in VACCINE_DAYS) " class=\"vac\"" else ""}><td><b>$d</b></td><td>${Dates.format(c.startEpochDay + d - 1)}</td>
                        <td>$start</td><td colspan="${if (w.cityGas) 5 else 6}" class="txt" style="color:#9CA3AF">${tr("لم يُسجّل", "Not recorded")}${if (d in VACCINE_DAYS) tr(" — يوم الفكسين", " — vaccine day") else ""}</td></tr>""")
                    continue
                }
                val chips = StringBuilder()
                r.meds.forEach { m ->
                    val col = PURPLE
                    chips.append("""<span class="chip" style="background:${col}1A;color:$col">${icon(if (m.type == MedType.VACCINE) I_VACCINE else I_PILL, col, 11)}${esc(m.name)}""")
                    if (m.amount > 0) chips.append(tr(" ${n(m.amount)}${tv(m.unit)}/${n(m.perLiters)}ل", " ${n(m.amount)}${tv(m.unit)}/${n(m.perLiters)}L"))
                    if (m.waterLiters > 0) chips.append(" ← ${n(m.required)}${tv(m.unit)}")
                    chips.append("</span>")
                }
                r.notes.forEach { nt ->
                    val (p, col) = when (nt.kind) {
                        NoteKind.DISEASE -> I_VIRUS to RED; NoteKind.OBSERVATION -> I_EYE to BLUE
                        NoteKind.CLEANING -> I_CLEAN to CYAN; NoteKind.LITTER -> I_TREE to WOOD; NoteKind.STRAW -> I_GRASS to STRAW
                    }
                    chips.append("""<span class="chip" style="background:${col}1A;color:$col">${icon(p, col, 11)}${esc(noteText(nt))}</span>""")
                }
                if (r.day.occupiedLength > 0) chips.append("""<span class="chip" style="background:${BROWN}1A;color:$BROWN">${icon(I_BOX, BROWN, 11)}${tr("توسعة إلى", "Expansion to")} ${n(r.day.occupiedLength)} ${tr("م", "m")}</span>""")
                if (r.day.expenseNote.isNotBlank()) chips.append("""<span class="chip" style="background:${GREEN}1A;color:$GREEN">${icon(I_MONEY, GREEN, 11)}${esc(r.day.expenseNote)}</span>""")
                sb.append("""<tr${if (d in VACCINE_DAYS) " class=\"vac\"" else ""}><td><b>$d</b></td><td>${Dates.format(c.startEpochDay + d - 1)}</td>
                    <td>$start</td><td style="color:${if (r.day.dead > 0) RED else "inherit"}">${r.day.dead}</td><td>$birds</td>
                    <td>${n(r.day.feedConsumed)}</td>${if (!w.cityGas) "<td>${r.day.gasCylinders}</td>" else ""}
                    <td>${if (r.day.expense > 0) n(r.day.expense) else ""}</td><td class="txt">$chips</td></tr>""")
            }
            sb.append("</table></div>")
        }

        // ---- التوصيلات ----
        if (dels.isNotEmpty()) {
            sb.append("""<div class="cycle"><h2>${icon(I_TRUCK, BROWN)} ${tr("سجل التوصيلات", "Deliveries log")}</h2><div class="grid">""")
            dels.groupBy { it.kind to tv(it.itemName).trim().lowercase() }.forEach { (key, all) ->
                val ds = all.filter { it.quantity > 0 }
                val sh = all.filter { it.quantity < 0 }.sumOf { -it.quantity }
                val (p, col) = sk(key.first)
                val q = ds.sumOf { it.quantity }
                fun fmtQ(x: Double) = if (key.first == StockKind.FEED) tr("${n(x / FeedUnit.BAG.kg)} كيس", "${n(x / FeedUnit.BAG.kg)} bags") else "${n(x)} ${tv(all.first().unit)}"
                val sub = listOfNotNull(
                    if (ds.sumOf { it.price } > 0 && Role.isOwner) tr("${n(ds.sumOf { it.price })} دج", "${n(ds.sumOf { it.price })} DA") else null,
                    if (sh > 0) tr("ناقص ${fmtQ(sh)}", "Shortage ${fmtQ(sh)}") else null).joinToString(" · ")
                sb.append(kpi(p, if (sh > 0) RED else col, esc(tv(all.first().itemName)) + tr(" · ${ds.size} دفعة", " · ${ds.size} batches"), fmtQ(q), sub))
            }
            sb.append("""</div><table><tr><th>${tr("التاريخ", "Date")}</th><th>${tr("الصنف", "Item")}</th><th>${tr("الكمية", "Quantity")}</th><th>${tr("الثمن", "Price")}</th><th>${tr("ملاحظة", "Note")}</th></tr>""")
            dels.sortedByDescending { it.epochDay }.forEach { dl ->
                val aq = kotlin.math.abs(dl.quantity)
                val q = (if (dl.quantity < 0) tr("<b style=\"color:$RED\">ناقص</b> ", "<b style=\"color:$RED\">Shortage</b> ") else "") +
                    (if (dl.kind == StockKind.FEED) tr("${n(aq / FeedUnit.BAG.kg)} كيس (${n(aq)} كغ)", "${n(aq / FeedUnit.BAG.kg)} bags (${n(aq)} kg)") else "${n(aq)} ${tv(dl.unit)}")
                sb.append("""<tr><td>${Dates.format(dl.epochDay)}</td><td>${esc(tv(dl.itemName))}</td><td>$q</td>
                    <td>${if (dl.price > 0 && Role.isOwner) n(dl.price) + tr(" دج", " DA") else ""}</td><td class="txt">${esc(dl.note)}</td></tr>""")
            }
            sb.append("</table></div>")
        }

        sb.append("""<div class="footer">${tr("متابعة الدواجن", "Poultry Tracker")} · ${esc(w.name)} · ${Dates.format(Dates.todayEpoch())}</div></body></html>""")
        return sb.toString()
    }
}
