package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The module shell of the new look (design «CASA&TE 门店 App · 新界面设计», 2026-12-07):
 *
 *   Oggi (home) = one tile per module + «Da fare» from every module
 *   Modules: DETERSIVI (the weekly list: the old home, ScanTab) · Ordini e arrivi · Trasferimenti ·
 *            Altri fornitori (later)
 *   Bottom bar on the top-level pages: Oggi · Scansiona · Ufficio
 *
 * A module's colour is only on its icon and name, never used for a state (green = ok, amber = look, red = bad).
 */
internal enum class Module(val title: String, val icon: Icons.Spec, val fg: Int, val bg: Int) {
    DET("DETERSIVI", Icons.BOTTLE, C.BLUE_INK, C.BLUE_SOFT),
    ORD("ORDINI E ARRIVI", Icons.TRUCK, C.TEAL, C.TEAL_SOFT),
    TRA("TRASFERIMENTI", Icons.SWAP, C.VIOLET_INK, C.VIOLET_SOFT),
    FOR("ALTRI FORNITORI", Icons.STORE, C.BROWN, C.BROWN_SOFT),
    UFF("UFFICIO ACQUISTI", Icons.CHAT, C.SLATE, C.SLATE_SOFT),
}

/** «Ordini e arrivi» is not ready for the stores yet (2026-12-10, the office; 2026-12-19 still off): shown as «In arrivo a breve»
 *  like «Altri fornitori», nothing is downloaded. Only the TEST app («CASA&TE Test», never in the stores) shows the module as built,
 *  so its screenshots can be checked (MainActivity.onCreate sets it from isTest). */
internal var ORDERS_LIVE = false

// ---------------------------------------------------------------- data of «Ordini e arrivi» (cached)
internal fun MainActivity.loadArrivals(force: Boolean = false) {
    if (!ORDERS_LIVE) return
    if (arrivalsBusy) return
    if (!force && System.currentTimeMillis() - arrivalsAt < 120_000) return
    arrivalsBusy = true
    io.execute {
        val r = runCatching { api.fetchArrivals() }
        main.post {
            arrivalsBusy = false
            arrivalsAt = System.currentTimeMillis()
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e == null) { arrivals = r.getOrNull(); arrivalsErr = null }
            else arrivalsErr = when {
                e is ApiError && e.status == 404 -> "Il server non ha ancora «Ordini e arrivi»: va aggiornato"
                e is ApiError -> e.message ?: e.code
                else -> "Serve la connessione: riprova con il Wi-Fi"
            }
            if ((tab == MainActivity.Tab.HOME || tab == MainActivity.Tab.ORDERS) && !fullScreen && !sheet.isOpen && !typing) render()
        }
    }
}

// ---------------------------------------------------------------- pieces
private fun MainActivity.moduleBadge(m: Module, size: Int = 40, icon: Int = 22): View =
    ui.iconBadge(m.icon, m.bg, m.fg, size, icon, 2.2f).also { (it.background as? android.graphics.drawable.GradientDrawable)?.apply { shape = android.graphics.drawable.GradientDrawable.RECTANGLE; cornerRadius = ui.dpf(size * 0.32f) } }

/** Light header of a module page: back to Oggi · module icon and name · big title · a line. */
internal fun MainActivity.moduleHead(m: Module, title: String, sub: String?, onBack: (() -> Unit)? = { go(MainActivity.Tab.HOME) }): View {
    val c = ui.col()
    c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(6))
    val r = ui.row()
    val back = FrameLayout(this)
    back.background = ui.bg(C.CARD, 999, C.LINE)
    back.addView(ui.icon(Icons.BACK, C.INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
    back.contentDescription = "Indietro"
    ui.tap(back, 999) { onBack?.invoke() }
    if (onBack != null) r.addView(back, ui.fixed(40, 40))
    r.addView(moduleBadge(m, 28, 16), ui.fixed(28, 28, if (onBack != null) 10 else 0))
    r.addView(ui.text(m.title, 12f, m.fg, ui.bold).apply { letterSpacing = 0.08f }.oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
    c.addView(r)
    c.addView(ui.text(title, 28f, C.INK, ui.bold).oneLine(), ui.lp(top = 14))
    if (!sub.isNullOrEmpty()) c.addView(ui.text(sub, 14f, C.MUTED).lines(2), ui.lp(top = 4))
    return c
}

/** Height of the white bar of [bottomNav] (the page above leaves this much room). */
internal const val NAV_BAR = 64      // 2026-12-10: was 77, the store saw an empty strip under the labels
/** Size of the raised scan button. */
internal const val SCAN_BTN = 52
/** How far the raised scan button sticks out above the bar. */
internal const val NAV_RAISE = 18      // 2026-12-10: smaller scan button (64 → 52), the list's bottom row sits lower

/**
 * Bottom bar of the top-level pages: Oggi · Scansiona (raised, out of the bar over the page) · Ufficio.
 * It is laid over the bottom of the page (see MainActivity.render): the strip above the bar is see-through.
 */
internal fun MainActivity.bottomNav(): View {
    val wrap = FrameLayout(this)
    val bg = ui.col()
    // 2026-12-26 «原生设计感»: the bar in navy with round top corners, the chosen tab lit up
    // 2026-12-27: white again (the design the store chose), a thin line on top, the chosen tab in a light-blue pill
    bg.setBackgroundColor(C.CARD)
    bg.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
    // no elevation here: it would draw the bar over its own tabs (only the scan button is raised)
    bg.isClickable = true      // the bar itself takes the touches (not the page under it)
    wrap.addView(bg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(NAV_BAR), Gravity.BOTTOM))
    val bar = ui.row(Gravity.TOP)
    bar.setPadding(ui.dp(4), ui.dp(9), ui.dp(4), 0)
    fun item(icon: Icons.Spec, label: String, on: Boolean, badge: Int, onClick: () -> Unit): View {
        val c = ui.col()
        c.gravity = Gravity.CENTER_HORIZONTAL
        val pill = FrameLayout(this)
        if (on) pill.background = ui.bg(C.BLUE_SOFT, 999)
        pill.addView(ui.icon(icon, if (on) C.BLUE else C.FAINT, 22, 2f), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
        if (badge > 0) pill.addView(ui.text("$badge", 10f, Color.WHITE, ui.bold).apply {
            gravity = Gravity.CENTER; background = ui.bg(0xFFE5484D.toInt(), 999); setPadding(ui.dp(4), 0, ui.dp(4), 0); minWidth = ui.dp(16)
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, ui.dp(16), Gravity.TOP or Gravity.END).apply { marginEnd = ui.dp(10) })
        c.addView(pill, LinearLayout.LayoutParams(ui.dp(56), ui.dp(30)))
        if (on && tabChanged) Motion.pop(pill, 0)
        c.addView(ui.text(label, 11f, if (on) C.BLUE else C.FAINT, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
        c.contentDescription = label
        ui.tap(c, 16) { onClick() }
        return c
    }
    // Oggi · Acquisti · [Scansiona] · Ordini · Ufficio: the same words as the desktop program («采购», «订单»), 2026-12-10
    // the store; transfers are reached from Oggi
    val buying = tab == MainActivity.Tab.SCAN || tab == MainActivity.Tab.LIST || tab == MainActivity.Tab.TASKS ||
        tab == MainActivity.Tab.VOLANTINO || tab == MainActivity.Tab.HISTORY || tab == MainActivity.Tab.SUPPLIERS
    // under the raised button: only its label
    val mid = ui.col()
    mid.gravity = Gravity.CENTER_HORIZONTAL
    mid.addView(ui.text("Scansiona", 11f, C.FAINT, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 30 + 4))     // same line as the other labels
    bar.addView(item(Icons.HOME, "Oggi", tab == MainActivity.Tab.HOME, 0) { go(MainActivity.Tab.HOME) }, ui.lp(w = 0, weight = 1f))
    if (isBms) {
        // the BMS warehouse (2026-12-11): Oggi · [Scansiona] · Negozi
        bar.addView(mid, ui.lp(w = 0, weight = 1.1f))
        bar.addView(item(Icons.LIST, "Negozi", tab == MainActivity.Tab.STORES, 0) { go(MainActivity.Tab.STORES) }, ui.lp(w = 0, weight = 1f))
    } else {
        bar.addView(item(Icons.CART, "Acquisti", buying, 0) { go(MainActivity.Tab.SCAN) }, ui.lp(w = 0, weight = 1f))
        bar.addView(mid, ui.lp(w = 0, weight = 1.1f))
        bar.addView(item(Icons.TRUCK, "Ordini", tab == MainActivity.Tab.ORDERS, 0) { go(MainActivity.Tab.ORDERS) }, ui.lp(w = 0, weight = 1f))
        val toRead = Requests.counts(list.server?.requests.orEmpty())[Requests.Filter.TODO] ?: 0
        bar.addView(item(Icons.CHAT, "Ufficio", tab == MainActivity.Tab.REQUESTS, toRead) { reqFilter = null; go(MainActivity.Tab.REQUESTS) }, ui.lp(w = 0, weight = 1f))
    }
    wrap.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(NAV_BAR - 1), Gravity.BOTTOM))
    // the yellow key scans everywhere (each module its own result); the button opens the scan page
    val b = FrameLayout(this)
    b.background = ui.bg(C.INK, 16)
    b.elevation = ui.dpf(6f)
    b.addView(ui.icon(Icons.SCAN, Color.WHITE, 26, 2.2f), FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER))
    b.contentDescription = "Scansiona"
    ui.tap(b, 22, true) { if (isBms) { DataWedge.softScan(this); toast("Punta lo scanner sul codice a barre") } else showScanPage() }
    wrap.addView(b, FrameLayout.LayoutParams(ui.dp(SCAN_BTN), ui.dp(SCAN_BTN), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    wrap.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(NAV_BAR + NAV_RAISE), Gravity.BOTTOM)
    return wrap
}

/**
 * Top of «Acquisti» (2026-12-10): the store's order lists, DETERSIVI and (later) the other suppliers, like «采购» on
 * the desktop program.
 */
internal fun MainActivity.buyTabs(onDet: Boolean): View {
    val seg = ui.row()
    seg.background = ui.bg(0xFFE6E8EE.toInt(), 14)
    seg.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    fun half(on: Boolean, label: String, soon: Boolean, onClick: () -> Unit) {
        val c = ui.row(Gravity.CENTER)
        c.minimumHeight = ui.dp(40)
        if (on) { c.background = ui.bg(C.CARD, 11); c.elevation = ui.dpf(1f) }
        if (on && !soon) c.addView(ui.iconBadge(Icons.BOTTLE, C.BLUE_SOFT, C.BLUE_INK, 22, 13, 2.2f), ui.fixed(22, 22))
        c.addView(ui.text(label, 14f, if (on) C.INK else C.MUTED, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = if (on && !soon) 7 else 0))
        if (soon) c.addView(ui.chip("PRESTO", C.BROWN, C.BROWN_SOFT, 9f), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
        c.contentDescription = label
        if (!on) ui.tap(c, 11) { onClick() }
        seg.addView(c, ui.lp(w = 0, weight = 1f))
    }
    half(onDet, "DETERSIVI", false) { go(MainActivity.Tab.SCAN) }
    half(!onDet, "Altri fornitori", true) { go(MainActivity.Tab.SUPPLIERS) }
    return seg
}

private fun MainActivity.sectionTitle(title: String, right: String = ""): View {
    val r = ui.row(Gravity.BOTTOM)
    r.addView(ui.text(title, 18f, C.INK, ui.bold), ui.lp(w = 0, weight = 1f))
    if (right.isNotEmpty()) r.addView(ui.text(right, 13f, C.MUTED))
    return r
}

// ---------------------------------------------------------------- Oggi
/**
 * Home (2026-12-10, the office: «no extra words, simple but easy to understand»): the store and the date, one tile per
 * module (a number and one short line), «Da fare» (only what needs doing), a round search button at the bottom right.
 */
/** «Nuova versione dell'app» with «Aggiorna», at the top of Oggi (2026-12-19, the office: it was only on DETERSIVI,
 *  where nobody saw it on the days without the list). null = the app is up to date. */
internal fun MainActivity.updateBanner(): View? {
    val u = update ?: return null
    val b = ui.row()
    b.background = ui.bg(C.BLUE_SOFT, 18, 0xFFC6D5FF.toInt())
    b.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
    b.addView(ui.icon(Icons.REFRESH, C.BLUE_INK, 20, 2.2f))
    val t = ui.col()
    t.addView(ui.text("Nuova versione dell'app · ${u.versionName}", 14f, C.BLUE_INK, ui.bold).oneLine())
    t.addView(ui.text("Un minuto · lista e collegamento restano", 12f, C.BLUE_INK).lines(2), ui.lp(top = 1))
    b.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
    b.addView(ui.button("Aggiorna", C.BLUE, size = 14f) { startUpdate(u) }.apply { setPadding(ui.dp(16), 0, ui.dp(16), 0) },
        ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, h = ui.dp(40), start = 8))
    ui.tap(b, 18) { startUpdate(u) }
    return b
}

/**
 * The dark «Oggi» card at the top of Oggi (2026-12-27, «B»): arrivals today · late · to book, big, and the two
 * buttons «Prenota scarico» (white) · «Merce arrivata».
 */
private fun MainActivity.todayCard(av: ArrivalsView?): View {
    val c = ui.col()
    c.background = ui.bg(C.NAVY, 16)
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(16))
    c.addView(ui.text("OGGI", 11.5f, C.ON_NAVY_MUTED, ui.bold).apply { letterSpacing = 0.1f })
    val n = ui.row(Gravity.TOP)
    val toBook = av?.open?.count { it.booking == null } ?: 0
    listOf(Triple(av?.arrivingToday?.let { Dock.groups(it).size }, "arrivi", Color.WHITE), Triple(av?.lateCount, "in ritardo", C.CORAL),
        Triple(av?.let { toBook }, "da prenotare", Color.WHITE)).forEachIndexed { k, (v, label, fg) ->
        if (k > 0) n.addView(View(this).apply { setBackgroundColor(0x26FFFFFF) }, LinearLayout.LayoutParams(ui.dp(1), ui.dp(44)).apply { topMargin = ui.dp(4) })
        val t = ui.col()
        t.setPadding(if (k > 0) ui.dp(14) else 0, 0, 0, 0)
        t.addView(ui.text(v?.toString() ?: "–", 32f, if (v == null || v == 0) Color.WHITE else fg, ui.bold).apply { includeFontPadding = false })
        t.addView(ui.text(label, 12.5f, C.ON_NAVY).oneLine(), ui.lp(top = 4))
        n.addView(t, ui.lp(w = 0, weight = 1f))
    }
    c.addView(n, ui.lp(top = 8))
    val b = ui.row()
    b.addView(ui.iconButton("Prenota scarico", Icons.CALENDAR, Color.WHITE, C.INK, size = 14.5f) { showBookSearch() }, ui.lp(w = 0, h = ui.dp(46), weight = 1f))
    b.addView(ui.iconButton("Merce arrivata", Icons.CAMERA, 0x1FFFFFFF, Color.WHITE, size = 14.5f) { showReceivePick() }, ui.lp(w = 0, h = ui.dp(46), weight = 1f, start = 8))
    c.addView(b, ui.lp(top = 16))
    if (av == null && arrivalsErr != null) c.addView(ui.text(arrivalsErr ?: "", 12f, C.CORAL).lines(2), ui.lp(top = 10))
    return c
}

internal fun MainActivity.homeTab(): View {
    loadArrivals()
    val body = ui.col()
    body.setPadding(ui.dp(12), ui.dp(14), ui.dp(12), ui.dp(NAV_RAISE + 24))

    // store · date (offline / test only when it is so) · search; the store's name opens the scanner's menu
    val top = ui.row()
    // a manager scanner (2026-12-12, «方案 A»): violet badge with ⇄, «MARLIA ▾» switches store, «Gestione · Luca · date»
    top.addView(if (isManager) managerBadge() else ui.initials(api.counter.ifEmpty { store }, C.BLUE_INK, C.BLUE_SOFT, 44))
    val who = ui.col()
    val today = Instant.now().atZone(rome).format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN))
    who.addView(ui.text(store.ifEmpty { "Negozio" } + (if (isManager) " ▾" else ""), 22f, C.INK, ui.bold).oneLine())
    if (isManager) who.addView(ui.text(managerSubtitle(Instant.now().atZone(rome).format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN))), 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    else who.addView(ui.text(today.replaceFirstChar { it.uppercase() }, 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    top.addView(who, ui.lp(w = 0, weight = 1f, start = 12))
    // search any product by name or code (2026-12-10, the store): next to the name, it no longer covers the last row
    val find = FrameLayout(this)
    find.background = ui.bg(C.CARD, 999, C.LINE2)
    find.contentDescription = "Cerca un prodotto"
    find.addView(ui.icon(Icons.SEARCH, C.INK, 20, 2.2f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
    ui.tap(find, 999) { showSearchPage() }
    top.addView(find, ui.fixed(44, 44, 6))
    if (isTest) top.addView(ui.chip("PROVA", C.BROWN, C.BROWN_SOFT, 11f), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
    if (offline) top.addView(ui.pill("Offline", C.AMBER_INK, C.CARD), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
    top.getChildAt(0).contentDescription = "Menu dello scanner"
    ui.tap(top.getChildAt(0), 999) { menu() }
    ui.tap(who, 8) { if (isManager) switchSheet() else menu() }
    body.addView(top)
    updateBanner()?.let { body.addView(it, ui.lp(top = 14)) }
    // 2026-12-27 (the store chose «B»): a dark «Oggi» card with today's numbers and the two dock buttons, the modules as
    // four small tiles, then «Arrivano oggi» and «Da fare»
    val sv = list.server
    val av = arrivals
    if (ORDERS_LIVE) body.addView(todayCard(av), ui.lp(top = 14))

    // the modules: four small tiles (icon · name · one line)
    fun tile(m: Module, name: String, line: String, lineFg: Int = C.MUTED, soon: Boolean = false, onClick: () -> Unit): View {
        val c = ui.row()
        c.background = if (soon) ui.dashed(0xFFD5C3A8.toInt(), C.CARD, 14) else ui.bg(C.CARD, 14, C.LINE)
        c.setPadding(ui.dp(12), ui.dp(12), ui.dp(10), ui.dp(12))
        c.minimumHeight = ui.dp(66)
        c.addView(moduleBadge(m, 38, 20), ui.fixed(38, 38))
        val t = ui.col()
        t.addView(ui.text(name, 15f, C.INK, ui.bold).oneLine())
        if (line.isNotEmpty()) t.addView(ui.text(line, 12f, lineFg, if (lineFg != C.MUTED) ui.bold else null).oneLine(), ui.lp(top = 2))
        c.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
        c.contentDescription = name
        ui.tap(c, 14) { onClick() }
        return c
    }
    val toPick = sv?.toPick ?: 0
    val toRecv = sv?.toReceive ?: 0
    val toRead = Requests.counts(list.server?.requests.orEmpty())[Requests.Filter.TODO] ?: 0
    val det = when {
        sv == null -> tile(Module.DET, "Detersivi", "") { go(MainActivity.Tab.SCAN) }
        list.submitted && !list.changedSinceSubmit -> tile(Module.DET, "Detersivi", "Lista inviata · ${list.boxes} ${colli(list.boxes)}", C.GREEN_INK) { go(MainActivity.Tab.SCAN) }
        else -> tile(Module.DET, "Detersivi", "chiude " + shortDay(sv.deadline) + " · " + leftShort(sv.deadline), C.AMBER_INK) { go(MainActivity.Tab.SCAN) }
    }
    val ord = when {
        !ORDERS_LIVE -> tile(Module.ORD, "Ordini", "In arrivo a breve", soon = true) { go(MainActivity.Tab.ORDERS) }
        av == null -> tile(Module.ORD, "Ordini", "") { go(MainActivity.Tab.ORDERS) }
        else -> tile(Module.ORD, "Ordini", "${av.open.size} in corso") { go(MainActivity.Tab.ORDERS) }
    }
    val tra = tile(Module.TRA, "Trasferimenti", listOfNotNull(toPick.takeIf { it > 0 }?.let { "$it da preparare" }, toRecv.takeIf { it > 0 }?.let { "$it in arrivo" })
        .joinToString(" · ").ifEmpty { "niente da fare" }) { showTransfers() }
    val uff = tile(Module.UFF, "Ufficio", when (toRead) { 0 -> "richieste e risposte"; 1 -> "1 risposta nuova"; else -> "$toRead risposte nuove" },
        if (toRead > 0) C.RED_INK else C.MUTED) { reqFilter = null; go(MainActivity.Tab.REQUESTS) }
    body.addView(ui.caption("Moduli").apply { textSize = 11.5f; setPadding(ui.dp(4), 0, 0, 0) }, ui.lp(top = 18))
    val grid = if (ORDERS_LIVE) listOf(ord to det, tra to uff) else listOf(det to tra, uff to ord)
    for ((k, pair) in grid.withIndex()) {
        val r = ui.row(Gravity.TOP)
        r.addView(pair.first, ui.lp(w = 0, weight = 1f))
        r.addView(pair.second, ui.lp(w = 0, weight = 1f, start = 8))
        body.addView(r, ui.lp(top = if (k == 0) 8 else 8))
    }

    // «Arrivano oggi»: the trucks booked for today (tap: register the delivery)
    if (ORDERS_LIVE && av != null) arrivingToday(body, av)

    // «Da fare»: only what needs doing (the icon says the module)
    val todo = ui.box(14)
    fun row(m: Module, title: String, sub: String, onClick: () -> Unit) {
        val r = ui.row()
        if (todo.childCount > 0) todo.addView(ui.divider(64))
        r.setPadding(ui.dp(12), ui.dp(11), ui.dp(12), ui.dp(11))
        r.addView(moduleBadge(m, 38, 20), ui.fixed(38, 38))
        val t = ui.col()
        t.addView(ui.text(title, 15f, C.INK, ui.bold).oneLine())
        if (sub.isNotEmpty()) t.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f))
        ui.tap(r, 0) { onClick() }
        todo.addView(r)
    }
    if (ORDERS_LIVE && av != null) {
        // today's deliveries are in «Arrivano oggi» above
        if (av.lateCount > 0) row(Module.ORD, if (av.lateCount == 1) "1 ordine in ritardo" else "${av.lateCount} ordini in ritardo",
            av.open.filter { it.late }.joinToString(" · ") { it.supplier }) { go(MainActivity.Tab.ORDERS) }
    }
    if (toCount.size > 0) row(Module.DET, "Conta ${toCount.size} " + (if (toCount.size == 1) "articolo" else "articoli"), "") { go(MainActivity.Tab.TASKS) }
    val nCheck = checks().size
    if (nCheck > 0) row(Module.DET, "$nCheck da controllare", "") { go(MainActivity.Tab.TASKS) }
    if (toPick > 0) row(Module.TRA, "Prepara $toPick " + (if (toPick == 1) "trasferimento" else "trasferimenti"), "") { showTransfers() }
    if (toRecv > 0) row(Module.TRA, "Ricevi $toRecv " + (if (toRecv == 1) "trasferimento" else "trasferimenti"), "") { showTransfers() }
    if (toRead > 0) row(Module.UFF, if (toRead == 1) "Una risposta dell'ufficio" else "$toRead risposte dell'ufficio",
        list.requestsToShow().firstOrNull()?.name ?: "") { reqFilter = null; go(MainActivity.Tab.REQUESTS) }
    if (todo.childCount == 0) todo.addView(ui.text("Niente da fare", 14f, C.MUTED).apply {
        gravity = Gravity.CENTER; setPadding(0, ui.dp(16), 0, ui.dp(16))
    })
    body.addView(ui.caption("Da fare").apply { textSize = 11.5f; setPadding(ui.dp(4), 0, 0, 0) }, ui.lp(top = 18))
    body.addView(todo, ui.lp(top = 8))
    return ScrollView(this).keep("home").apply { isFillViewport = true; addView(body) }
}

// ---------------------------------------------------------------- Ordini e arrivi
internal fun MainActivity.ordersTab(): View {
    if (!ORDERS_LIVE) return soonPage(Module.ORD, "Ordini e arrivi",
        "Qui vedrai gli ordini in arrivo, potrai prenotare lo scarico e registrare la merce arrivata.")
    loadArrivals()
    val root = ui.col()
    val av = arrivals
    val toBook = av?.open?.count { it.booking == null } ?: 0
    // 2026-12-27 (the store chose the design): plain title like «Scheda prodotto», the order cards with the number row of
    // the scan results; «Prenota scarico» · «Merce arrivata» are on Oggi (a tap on an order does both)
    val head = ui.col()
    head.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10))
    head.addView(ui.text("Ordini e arrivi", 26f, C.INK, ui.bold).apply { letterSpacing = -0.01f }.oneLine())
    head.addView(ui.text(listOfNotNull(store.ifEmpty { null }, av?.let { "${it.open.size} in corso" }, toBook.takeIf { it > 0 }?.let { "$it da prenotare" })
        .joinToString(" · "), 13.5f, C.MUTED).oneLine(), ui.lp(top = 2))
    root.addView(head)
    val body = ui.col()
    body.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(NAV_RAISE + 24))
    // segmented: In corso · Arrivati · Non arrivati (grey track, the chosen one white with blue text, as on the scan results)
    val seg = ui.row()
    seg.background = ui.bg(0xFFE9ECF1.toInt(), 11)
    seg.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    listOf("In corso" + (av?.let { " · ${it.open.size}" } ?: ""), "Arrivati",
        "Non arrivati" + (av?.notArrived?.takeIf { it.isNotEmpty() }?.let { " · ${it.size}" } ?: "")).forEachIndexed { i, label ->
        val on = ordersSeg == i
        val t = ui.text(label, 13f, if (on) C.BLUE_INK else C.MUTED, ui.bold).apply {
            gravity = Gravity.CENTER; minHeight = ui.dp(34)
            if (on) { background = ui.bg(C.CARD, 9); elevation = ui.dpf(1f) }
        }
        ui.tap(t, 9) { ordersSeg = i; render() }
        seg.addView(t, ui.lp(w = 0, weight = 1f))
    }
    body.addView(seg)
    fun addRow() {
        val add = ui.row()
        add.background = ui.bg(C.CARD, 14, C.LINE)
        add.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
        add.addView(ui.iconBadge(Icons.PLUS, C.TEAL_SOFT, C.TEAL, 34, 18, 2.4f), ui.fixed(34, 34))
        val at = ui.col()
        at.addView(ui.text("Aggiungi ordine", 15f, C.INK, ui.bold).oneLine())
        at.addView(ui.text("Non è in elenco? Aggiungilo per prenotarlo e registrarlo", 12f, C.MUTED).oneLine(), ui.lp(top = 1))
        add.addView(at, ui.lp(w = 0, weight = 1f, start = 12))
        ui.tap(add, 14) { addArrivalOrder() }
        body.addView(add, ui.lp(top = 18))
    }
    if (av == null) {
        body.addView(ui.text(arrivalsErr ?: "Caricamento…", 14f, if (arrivalsErr != null) C.RED_INK else C.MUTED), ui.lp(top = 20))
        if (arrivalsErr != null) body.addView(ui.outline("Riprova", C.BLUE_INK) { loadArrivals(force = true) }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
    } else {
        fun section(title: String, color: Int, items: List<AOrder>) {
            if (items.isEmpty()) return
            val h = ui.row()
            h.setPadding(ui.dp(4), 0, ui.dp(4), 0)
            h.addView(ui.caption(title, color).apply { textSize = 11.5f }, ui.lp(w = 0, weight = 1f))
            h.addView(ui.text("${items.size}", 12.5f, color, ui.bold))
            body.addView(h, ui.lp(top = 18))
            for (o in items) body.addView(orderCard(o, av.today), ui.lp(top = 8))
        }
        if (ordersSeg == 0) {
            section("Oggi · " + Arrivals.day(av.today).substringBefore('/'), C.MUTED, av.open.filter { it.expected == av.today && !it.late })
            section("In ritardo", C.RED_INK, av.open.filter { it.late })
            section("Prossimi giorni", C.MUTED, av.open.filter { it.expected != av.today && !it.late })
            if (av.open.isEmpty()) body.addView(ui.text("Nessun ordine in arrivo", 14f, C.MUTED), ui.lp(top = 20))
        } else if (ordersSeg == 1) {
            section("Ultimi 14 giorni", C.MUTED, av.recent)
            if (av.recent.isEmpty()) body.addView(ui.text("Niente arrivato negli ultimi 14 giorni", 14f, C.MUTED), ui.lp(top = 20))
        } else {
            notArrivedPage(body, av)
        }
        if (ordersSeg == 0) addRow()
        if (ordersSeg != 2)                     // «Non arrivati» lists items, not orders to book
            body.addView(ui.text("Tocca un ordine per prenotare lo scarico o registrare l'arrivo", 12f, C.FAINT).apply { gravity = Gravity.CENTER }, ui.lp(top = 18))
    }
    root.addView(ScrollView(this).keep("orders").apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    return root
}

/**
 * One order (2026-12-27, the design the store chose): letters · supplier · order number · state on the right, then
 * the number row Articoli · Colli · Scarico (amber «—» = to book). No progress line («进度条感觉没有什么必要»).
 */
private fun MainActivity.orderCard(o: AOrder, today: String): View {
    val c = ui.box(14)
    if (o.late) c.background = ui.bg(C.CARD, 14, 0xFFF3B8B2.toInt())
    val r = ui.row(Gravity.TOP)
    r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(10))
    r.addView(ui.initials(o.supplier, C.GREEN, C.CARD, 48).apply { (this as android.widget.TextView).textSize = 15f })
    val t = ui.col()
    val nr = ui.row()
    nr.addView(ui.text(o.supplier, 16f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    val (chip, level) = Arrivals.chip(o, today)
    nr.addView(ui.status(chip.substringBefore(" · "), when (level) { 1 -> 1; 2 -> 2; 3 -> 3; else -> 0 }), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    t.addView(nr)
    val meta = listOfNotNull(o.orderNo?.let { "Ordine $it" }, if (o.entityCode >= 0 && arrivals?.home?.let { it != o.entityCode } == true) o.store.ifEmpty { null } else null,
        o.orderedOn?.let { (if (o.manual) "aggiunto " else "ord. ") + Arrivals.day(it) }).joinToString(" · ")
    t.addView(ui.text(meta.ifEmpty { "Ordine" }, 12.5f, C.MUTED).oneLine(), ui.lp(top = 3))
    if (o.manual) t.addView(ui.chip("AGGIUNTO", C.VIOLET_INK, C.VIOLET_SOFT, 10f), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 6))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(r)
    c.addView(ui.divider())
    val b = o.booking
    val scarico = when {
        !o.isOpen -> Cell("Arrivato", if (o.lastAt > 0) dayTime(o.lastAt).substringBefore(' ') else "—")
        b != null && b.date == today -> Cell("Scarico", "oggi", "", C.GREEN_INK)
        b != null -> Cell("Scarico", Arrivals.day(b.date))
        else -> Cell("Da prenotare", "—", "", C.AMBER_INK, C.AMBER_SOFT)
    }
    c.addView(ui.strip(listOf(Cell("Articoli", if (o.lines > 0) "${o.lines}" else "—"), Cell("Colli", if (o.boxes > 0) "${o.boxes}" else "—"), scarico)))
    val who = if (o.lastBy != null && o.lastAt > 0) o.lastBy + " · " + dayTime(o.lastAt) else o.note.orEmpty()
    val foot = ui.col()
    if (who.isNotEmpty()) foot.addView(ui.text(who, 12f, C.MUTED).oneLine())
    o.goodsIn?.let { g ->                    // what the gestionale loaded (2026-12-19): «Caricato 30/11 · Fattura …» · «Mancano 2 articoli»
        val gr = ui.row()
        gr.addView(ui.icon(Icons.CHECK, C.MUTED, 14, 2.2f), ui.fixed(14, 14))
        gr.addView(ui.text(Arrivals.loadedText(g.on, g.invoices).ifEmpty { "Non ancora caricato" }, 12f, C.MUTED).oneLine(),
            ui.lp(w = 0, weight = 1f, start = 6))
        val miss = o.missing.size
        if (miss > 0) gr.addView(ui.chip(mancano(miss), C.AMBER_INK, C.AMBER_SOFT, 11f))
        foot.addView(gr, ui.lp(top = if (who.isNotEmpty()) 6 else 0))
    }
    if (foot.childCount > 0) {
        c.addView(ui.divider())
        foot.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(9))
        c.addView(foot)
    }
    if (o.isOpen) {
        // the two ways in, on every open order (2026-12-27: «订单页的每个订单也要有预约卸货和确认收货的入口»)
        c.addView(ui.divider())
        val act = ui.row()
        act.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(10))
        act.addView(ui.iconButton(if (b != null) "Sposta scarico" else "Prenota scarico", Icons.CALENDAR, if (b != null) 0 else C.BLUE,
            if (b != null) C.INK else Color.WHITE, size = 14f) { showBookDay(o.supplier, listOf(o)) }, ui.lp(w = 0, h = ui.dp(42), weight = 1f))
        act.addView(ui.iconButton("Merce arrivata", Icons.CAMERA, C.INK, Color.WHITE, size = 14f) { showReceive(o, autoCamera = true) },
            ui.lp(w = 0, h = ui.dp(42), weight = 1f, start = 8))
        c.addView(act)
        ui.tap(c, 14) { arrivalActions(o) }
    }
    else if (o.goodsIn != null) ui.tap(c, 14) { showGoodsIn(o.supplier, o.orderNo, o.goodsIn.on, o.goodsIn.invoices, o.goodsIn.lines) }
    return c
}

// ---------------------------------------------------------------- Non arrivati (2026-12-19)
/**
 * What the gestionale loaded with fewer boxes than ordered, in the last 14 days, by supplier: the office reads the
 * goods-in of every order (ERP) and compares it with the order, item by item. Read only: a difference is the
 * office's to solve with the supplier.
 */
private fun MainActivity.notArrivedPage(body: LinearLayout, av: ArrivalsView) {
    if (av.notArrived.isEmpty()) {
        body.addView(ui.text("Negli ultimi 14 giorni è arrivato tutto quello che è stato caricato nel gestionale", 14f, C.MUTED), ui.lp(top = 20))
        return
    }
    body.addView(ui.text("Articoli caricati nel gestionale con meno colli di quelli ordinati, ultimi 14 giorni", 12f, C.MUTED), ui.lp(top = 14))
    for ((sup, orders) in av.notArrived.groupBy { it.supplier }) {
        val h = ui.row()
        h.addView(ui.caption(sup), ui.lp(w = 0, weight = 1f))
        h.addView(ui.num("${orders.sumOf { it.lines.size }}", 13f, C.AMBER_INK))
        body.addView(h, ui.lp(top = 20))
        for (o in orders) {
            val c = ui.card(18)
            c.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            c.addView(ui.text(Arrivals.loadedText(o.on, o.invoices) + (o.orderNo?.let { " · Ordine $it" } ?: ""), 12f, C.MUTED).oneLine())
            for (l in o.lines.take(4)) {
                val r = ui.row()
                r.addView(ui.text(l.name.ifEmpty { l.ean }, 14f, C.INK, ui.medium).oneLine(), ui.lp(w = 0, weight = 1f))
                r.addView(ui.text(Arrivals.lineText(l), 12f, C.AMBER_INK, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
                c.addView(r, ui.lp(top = 6))
            }
            if (o.lines.size > 4) c.addView(ui.text("e altri ${o.lines.size - 4}…", 12f, C.FAINT), ui.lp(top = 4))
            ui.tap(c, 18) { showGoodsIn(o.supplier, o.orderNo, o.on, o.invoices, o.lines) }
            body.addView(c, ui.lp(top = 8))
        }
    }
}

/** «Manca 1 articolo» · «Mancano 3 articoli» */
private fun mancano(n: Int) = if (n == 1) "Manca 1 articolo" else "Mancano $n articoli"

/** One order's goods-in, item by item: «Arrivati 2/4 · Mancano 2» (boxes), the short ones first. */
internal fun MainActivity.showGoodsIn(supplier: String, orderNo: String?, on: String?, invoices: List<String>, lines: List<AGoodsLine>) {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    // the order number on its own line under the header (on one line with the invoices it was cut, 2026-12-19 screenshot)
    root.addView(header(supplier, Arrivals.loadedText(on, invoices), C.MUTED) { render() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
    orderNo?.let { body.addView(ui.text("Ordine $it", 13f, C.MUTED), ui.lp(top = 2)) }
    val miss = lines.count { it.missing > 0 }
    body.addView(ui.text(if (miss > 0) mancano(miss) + " su ${lines.size}" else "Arrivato tutto (${lines.size} articoli)",
        15f, if (miss > 0) C.AMBER_INK else C.GREEN_INK, ui.bold), ui.lp(top = 8))
    val card = ui.card(18)
    card.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(10))
    for (l in lines.sortedWith(compareBy({ it.missing <= 0 }, { it.name }))) {
        val r = ui.col()
        r.addView(ui.text(l.name.ifEmpty { l.ean }, 14f, C.INK, ui.medium))
        r.addView(ui.text(l.ean + " · " + Arrivals.lineText(l), 12f, if (l.missing > 0) C.AMBER_INK else C.MUTED, if (l.missing > 0) ui.bold else null), ui.lp(top = 2))
        card.addView(r, ui.lp(top = 8))
    }
    body.addView(card, ui.lp(top = 10))
    body.addView(ui.text("Dal gestionale: quello che è stato caricato per questo ordine. Le differenze le segue l'ufficio acquisti con il fornitore.", 12f, C.FAINT), ui.lp(top = 14))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    showFull(root, dark = false) { render() }
}

// ---------------------------------------------------------------- Altri fornitori (later)
internal fun MainActivity.suppliersTab(): View {
    val root = ui.col()
    root.addView(buyTabs(onDet = false), ui.lp(top = 12, bottom = 4).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    root.addView(moduleHead(Module.FOR, "Altri fornitori", "Fornitori che ordina il negozio, ognuno con la sua lista come DETERSIVI", onBack = null))
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(NAV_RAISE + 24))
    val how = ui.card(20, 0xFFFFF8EE.toInt(), 0xFFF3DDBD.toInt())
    how.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
    val steps = ui.row(Gravity.TOP)
    listOf("Scansiona", "Lista del fornitore", "Invia").forEachIndexed { i, s ->
        val c = ui.col()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.addView(ui.text("${i + 1}", 14f, C.BROWN, ui.bold).apply { gravity = Gravity.CENTER; background = ui.bg(C.CARD, 999, 0xFFE9C99A.toInt(), 2) }, ui.fixed(32, 32))
        c.addView(ui.text(s, 12f, 0xFF3D4556.toInt(), ui.medium).apply { gravity = Gravity.CENTER }, ui.lp(top = 6))
        steps.addView(c, ui.lp(w = 0, weight = 1f))
    }
    how.addView(steps)
    how.addView(ui.text("Stesse schermate di DETERSIVI: niente di nuovo da imparare", 13f, 0xFF7A4A10.toInt()).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    body.addView(how)
    body.addView(soonCard("Stiamo preparando le liste degli altri fornitori: appena è pronto lo trovi qui, con un aggiornamento dell'app."), ui.lp(top = 12))
    if (ORDERS_LIVE) body.addView(ui.text("Gli arrivi di tutti i fornitori sono già in «Ordini e arrivi».", 13f, C.MUTED), ui.lp(top = 14))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    return root
}

/** «In arrivo a breve» card (a module that is not ready yet). */
private fun MainActivity.soonCard(text: String): View {
    val soon = ui.card(20)
    soon.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
    val sr = ui.row()
    sr.addView(ui.iconBadge(Icons.SPARK, C.BROWN_SOFT, C.BROWN, 44, 22, 2.2f), ui.fixed(44, 44))
    val sc = ui.col()
    sc.addView(ui.text("In arrivo a breve", 17f, C.INK, ui.bold).oneLine())
    sc.addView(ui.text(text, 13f, C.MUTED).lines(3), ui.lp(top = 2))
    sr.addView(sc, ui.lp(w = 0, weight = 1f, start = 12))
    soon.addView(sr)
    return soon
}

/** A module page that is not ready yet: its header and the «In arrivo a breve» card. */
private fun MainActivity.soonPage(m: Module, title: String, text: String): View {
    val root = ui.col()
    root.addView(moduleHead(m, title, null, onBack = null))     // «Ordini» is an entry of the bottom bar
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(NAV_RAISE + 24))
    body.addView(soonCard(text))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    return root
}
