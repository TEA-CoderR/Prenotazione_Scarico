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
    bg.background = android.graphics.drawable.GradientDrawable().apply {
        setColor(C.NAVY); val r = ui.dpf(22f); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
    // no elevation here: it would draw the bar over its own tabs (only the scan button is raised)
    bg.isClickable = true      // the bar itself takes the touches (not the page under it)
    wrap.addView(bg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(NAV_BAR), Gravity.BOTTOM))
    val bar = ui.row(Gravity.TOP)
    bar.setPadding(ui.dp(4), ui.dp(9), ui.dp(4), 0)
    fun item(icon: Icons.Spec, label: String, on: Boolean, badge: Int, onClick: () -> Unit): View {
        val c = ui.col()
        c.gravity = Gravity.CENTER_HORIZONTAL
        val pill = FrameLayout(this)
        if (on) pill.background = ui.bg(0x2EFFFFFF, 999)
        pill.addView(ui.icon(icon, if (on) Color.WHITE else C.ON_NAVY_MUTED, 22, 2f), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
        if (badge > 0) pill.addView(ui.text("$badge", 10f, Color.WHITE, ui.bold).apply {
            gravity = Gravity.CENTER; background = ui.bg(0xFFE5484D.toInt(), 999); setPadding(ui.dp(4), 0, ui.dp(4), 0); minWidth = ui.dp(16)
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, ui.dp(16), Gravity.TOP or Gravity.END).apply { marginEnd = ui.dp(10) })
        c.addView(pill, LinearLayout.LayoutParams(ui.dp(56), ui.dp(30)))
        if (on && tabChanged) Motion.pop(pill, 0)
        c.addView(ui.text(label, 11f, if (on) Color.WHITE else C.ON_NAVY_MUTED, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
        c.contentDescription = label
        ui.tap(c, 16, onDark = true) { onClick() }
        return c
    }
    // Oggi · Acquisti · [Scansiona] · Ordini · Ufficio: the same words as the desktop program («采购», «订单»), 2026-12-10
    // the store; transfers are reached from Oggi
    val buying = tab == MainActivity.Tab.SCAN || tab == MainActivity.Tab.LIST || tab == MainActivity.Tab.TASKS ||
        tab == MainActivity.Tab.VOLANTINO || tab == MainActivity.Tab.HISTORY || tab == MainActivity.Tab.SUPPLIERS
    // under the raised button: only its label
    val mid = ui.col()
    mid.gravity = Gravity.CENTER_HORIZONTAL
    mid.addView(ui.text("Scansiona", 11f, C.ON_NAVY_MUTED, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 30 + 4))     // same line as the other labels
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
    b.background = ui.bg(C.BLUE, 18, C.NAVY, 3)
    b.elevation = ui.dpf(14f)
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

internal fun MainActivity.homeTab(): View {
    loadArrivals()
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(NAV_RAISE + 24))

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
    // «Prenota scarico» · «Merce arrivata» first: the cash desk finds them at once (2026-12-20, DockScreen.kt)
    if (ORDERS_LIVE) { loadArrivals(); body.addView(dockButtons(), ui.lp(top = 14)) }

    // one tile per module
    val sv = list.server
    val av = arrivals
    fun tile(m: Module, big: String, unit: String, line: String, lineFg: Int, soon: Boolean = false, onClick: () -> Unit): View {
        val c = ui.col()
        c.background = if (soon) ui.dashed(0xFFD5C3A8.toInt(), C.CARD, 22) else ui.bg(C.CARD, 22, C.LINE)
        c.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        c.minimumHeight = ui.dp(132)
        val h = ui.row()
        h.addView(moduleBadge(m), ui.fixed(40, 40))
        h.addView(View(this), ui.lp(w = 0, h = 1, weight = 1f))
        if (soon) h.addView(ui.chip("PRESTO", C.BROWN, C.BROWN_SOFT, 10f)) else h.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f))
        c.addView(h)
        c.addView(ui.text(m.title, 11f, m.fg, ui.bold).apply { letterSpacing = 0.07f }.oneLine(), ui.lp(top = 12))
        if (big.isNotEmpty() || unit.isNotEmpty()) {
            val n = ui.row(Gravity.BOTTOM)
            if (big.isNotEmpty()) n.addView(ui.text(big, 26f, C.INK, ui.bold).apply { letterSpacing = -0.02f; includeFontPadding = false })
            if (unit.isNotEmpty()) n.addView(ui.text(unit, 13f, C.MUTED).oneLine(), ui.lp(w = 0, weight = 1f, start = if (big.isEmpty()) 0 else 6))
            c.addView(n, ui.lp(top = 4))
        }
        if (line.isNotEmpty()) c.addView(ui.text(line, 12f, lineFg, ui.bold).oneLine(), ui.lp(top = 2))
        ui.tap(c, 22) { onClick() }
        return c
    }
    val det = when {
        sv == null -> tile(Module.DET, "—", "", "", C.MUTED) { go(MainActivity.Tab.SCAN) }
        list.submitted && !list.changedSinceSubmit -> tile(Module.DET, "${list.boxes}", colli(list.boxes), "Lista inviata", C.GREEN_INK) { go(MainActivity.Tab.SCAN) }
        else -> tile(Module.DET, leftShort(sv.deadline), "", "Chiude " + shortDay(sv.deadline), C.AMBER_INK) { go(MainActivity.Tab.SCAN) }
    }
    val ord = when {
        !ORDERS_LIVE -> tile(Module.ORD, "", "In arrivo a breve", "", C.MUTED, soon = true) { go(MainActivity.Tab.ORDERS) }
        av == null -> tile(Module.ORD, "–", "", "", C.MUTED) { go(MainActivity.Tab.ORDERS) }
        else -> tile(Module.ORD, "${av.todayCount}", "oggi",
            if (av.lateCount > 0) "${av.lateCount} in ritardo" else "", C.RED_INK) { go(MainActivity.Tab.ORDERS) }
    }
    val toPick = sv?.toPick ?: 0
    val toRecv = sv?.toReceive ?: 0
    val tra = tile(Module.TRA, "$toPick", "da preparare", if (toRecv > 0) "$toRecv in arrivo" else "", C.MUTED) { showTransfers() }
    // «Ordini e arrivi» and «Altri fornitori» live in the bottom bar now (Ordini, Acquisti): only the tiles with
    // something to do here, transfers are reached only from Oggi (2026-12-10)
    val tiles = mutableListOf(det to tra)
    if (ORDERS_LIVE) tiles += ord to View(this)
    for ((a, b) in tiles) {
        val r = ui.row(Gravity.TOP)
        r.addView(a, ui.lp(w = 0, weight = 1f))
        r.addView(b, ui.lp(w = 0, weight = 1f, start = 10))
        body.addView(r, ui.lp(top = 10))
    }

    // «Arrivano oggi»: the trucks booked for today (tap: register the delivery)
    if (ORDERS_LIVE && av != null) arrivingToday(body, av) { t, n -> sectionTitle(t, n) }

    // «Da fare»: only what needs doing (the icon says the module)
    body.addView(sectionTitle("Da fare"), ui.lp(top = 24))
    val todo = ui.col()
    fun row(m: Module, title: String, sub: String, onClick: () -> Unit) {
        val r = ui.row()
        r.background = ui.bg(C.CARD, 18, C.LINE)
        r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
        r.addView(moduleBadge(m, 40, 20), ui.fixed(40, 40))
        val t = ui.col()
        t.addView(ui.text(title, 15f, C.INK, ui.bold).oneLine())
        if (sub.isNotEmpty()) t.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f))
        ui.tap(r, 18) { onClick() }
        todo.addView(r, ui.lp(top = 8))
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
    val toRead = Requests.counts(list.server?.requests.orEmpty())[Requests.Filter.TODO] ?: 0
    if (toRead > 0) row(Module.UFF, if (toRead == 1) "Una risposta dell'ufficio" else "$toRead risposte dell'ufficio",
        list.requestsToShow().firstOrNull()?.name ?: "") { reqFilter = null; go(MainActivity.Tab.REQUESTS) }
    if (todo.childCount == 0) todo.addView(ui.text("Niente da fare", 14f, C.MUTED).apply {
        gravity = Gravity.CENTER; background = ui.bg(C.CARD, 18, C.LINE); setPadding(0, ui.dp(18), 0, ui.dp(18))
    }, ui.lp(top = 8))
    body.addView(todo)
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
    root.addView(moduleHead(Module.ORD, "Ordini e arrivi", "Quello che arriva a $store" + if (toBook > 0) " · $toBook da prenotare" else "", onBack = null))
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(NAV_RAISE + 24))
    // segmented: In corso · Arrivati
    val seg = ui.row()
    seg.background = ui.bg(0xFFE6E8EE.toInt(), 12)
    seg.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    listOf("In corso" + (av?.let { " · ${it.open.size}" } ?: ""), "Arrivati",
        "Non arrivati" + (av?.notArrived?.takeIf { it.isNotEmpty() }?.let { " · ${it.size}" } ?: "")).forEachIndexed { i, label ->
        val on = ordersSeg == i
        val t = ui.text(label, 13f, if (on) C.INK else C.MUTED, ui.bold).apply {
            gravity = Gravity.CENTER; minHeight = ui.dp(36)
            if (on) background = ui.bg(C.CARD, 10)
        }
        ui.tap(t, 10) { ordersSeg = i; render() }
        seg.addView(t, ui.lp(w = 0, weight = 1f))
    }
    body.addView(dockButtons(), ui.lp(bottom = 14).apply { topMargin = 0 })
    body.addView(seg)
    if (av != null) {
        val add = ui.row()
        add.background = ui.bg(C.CARD, 16, C.LINE)
        add.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
        add.addView(ui.iconBadge(Icons.PLUS, C.TEAL_SOFT, C.TEAL, 34, 18, 2.4f), ui.fixed(34, 34))
        val at = ui.col()
        at.addView(ui.text("Aggiungi ordine", 15f, C.INK, ui.bold).oneLine())
        at.addView(ui.text("Non è in elenco? Aggiungilo per prenotarlo e registrarlo", 12f, C.MUTED).oneLine(), ui.lp(top = 1))
        add.addView(at, ui.lp(w = 0, weight = 1f, start = 12))
        ui.tap(add, 16) { addArrivalOrder() }
        body.addView(add, ui.lp(top = 12))
    }
    if (av == null) {
        body.addView(ui.text(arrivalsErr ?: "Caricamento…", 14f, if (arrivalsErr != null) C.RED_INK else C.MUTED), ui.lp(top = 20))
        if (arrivalsErr != null) body.addView(ui.outline("Riprova", C.BLUE_INK) { loadArrivals(force = true) }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
    } else {
        fun section(title: String, color: Int, items: List<AOrder>) {
            if (items.isEmpty()) return
            val h = ui.row()
            h.addView(ui.caption(title, color), ui.lp(w = 0, weight = 1f))
            h.addView(ui.num("${items.size}", 13f, color))
            body.addView(h, ui.lp(top = 20))
            for (o in items) body.addView(orderCard(o, av.today), ui.lp(top = 8))
        }
        if (ordersSeg == 0) {
            section("Oggi", C.MUTED, av.open.filter { it.expected == av.today && !it.late })
            section("In ritardo", C.RED_INK, av.open.filter { it.late })
            section("Prossimi giorni", C.MUTED, av.open.filter { it.expected != av.today && !it.late })
            if (av.open.isEmpty()) body.addView(ui.text("Nessun ordine in arrivo", 14f, C.MUTED), ui.lp(top = 20))
        } else if (ordersSeg == 1) {
            section("Ultimi 14 giorni", C.MUTED, av.recent)
            if (av.recent.isEmpty()) body.addView(ui.text("Niente arrivato negli ultimi 14 giorni", 14f, C.MUTED), ui.lp(top = 20))
        } else {
            notArrivedPage(body, av)
        }
        if (ordersSeg != 2)                     // «Non arrivati» lists items, not orders to book
            body.addView(ui.text("Tocca un ordine per prenotare lo scarico o registrare l'arrivo", 12f, C.FAINT).apply { gravity = Gravity.CENTER }, ui.lp(top = 24))
    }
    root.addView(ScrollView(this).keep("orders").apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    return root
}

private fun MainActivity.orderCard(o: AOrder, today: String): View {
    val c = ui.card(20, line = if (o.late) 0xFFF3B8B2.toInt() else C.LINE)
    c.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
    val r = ui.row()
    r.addView(ui.initials(o.supplier, C.SLATE, 0xFFEEF2F8.toInt(), 46))
    val t = ui.col()
    val nr = ui.row()
    nr.addView(ui.text(o.supplier, 16f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    if (o.manual) nr.addView(ui.chip("AGGIUNTO", C.VIOLET_INK, C.VIOLET_SOFT, 10f))
    t.addView(nr)
    val meta = listOfNotNull(
        if (o.lines > 0) "${o.lines} " + (if (o.lines == 1) "articolo" else "articoli") else null,
        if (o.boxes > 0) "${o.boxes} ${colli(o.boxes)}" else null,
        o.orderedOn?.let { (if (o.manual) "aggiunto " else "ordinato ") + Arrivals.day(it) },
    ).joinToString(" · ")
    t.addView(ui.text(meta, 13f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(r)
    // progress line: Ordinato · Confermato · In viaggio · Arrivato
    val line = ui.row()
    val on = if (o.late) C.RED else C.TEAL
    for (i in 1..4) {
        line.addView(View(this).apply { background = ui.circle(if (i <= o.step) on else C.LINE2) }, ui.fixed(10, 10))
        if (i < 4) line.addView(View(this).apply { setBackgroundColor(if (i < o.step) on else C.LINE2) }, ui.lp(w = 0, h = ui.dp(2), weight = 1f))
    }
    c.addView(line, ui.lp(top = 14))
    val labels = ui.row()
    listOf("Ordinato", "Confermato", "In viaggio", "Arrivato").forEachIndexed { i, s ->
        labels.addView(ui.text(s, 11f, C.MUTED).apply { gravity = when (i) { 0 -> Gravity.START; 3 -> Gravity.END; else -> Gravity.CENTER } }, ui.lp(w = 0, weight = 1f))
    }
    c.addView(labels, ui.lp(top = 6))
    val (chip, level) = Arrivals.chip(o, today)
    val cr = ui.row()
    cr.addView(when (level) {
        1 -> ui.chip(chip, C.GREEN_INK, C.GREEN_SOFT)
        2 -> ui.chip(chip, C.AMBER_INK, C.AMBER_SOFT)
        3 -> ui.chip(chip, C.RED_INK, C.RED_SOFT)
        else -> ui.chip(chip, 0xFF3D4556.toInt(), 0xFFEEF0F4.toInt())
    })
    val who = if (o.lastBy != null && o.lastAt > 0) o.lastBy + " · " + dayTime(o.lastAt) else o.note.orEmpty()
    if (who.isNotEmpty()) cr.addView(ui.text(who, 12f, C.MUTED).oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
    c.addView(cr, ui.lp(top = 10))
    bookingChip(o)?.let { c.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(10) }) }
    o.goodsIn?.let { g ->                    // what the gestionale loaded (2026-12-19): «Caricato 30/11 · Fattura …» · «Mancano 2 articoli»
        val gr = ui.row()
        gr.addView(ui.icon(Icons.CHECK, C.MUTED, 14, 2.2f), ui.fixed(14, 14))
        gr.addView(ui.text(Arrivals.loadedText(g.on, g.invoices).ifEmpty { "Non ancora caricato" }, 12f, C.MUTED).oneLine(),
            ui.lp(w = 0, weight = 1f, start = 6))
        val miss = o.missing.size
        if (miss > 0) gr.addView(ui.chip(mancano(miss), C.AMBER_INK, C.AMBER_SOFT, 11f))
        c.addView(gr, ui.lp(top = 10))
    }
    if (o.isOpen) ui.tap(c, 20) { arrivalActions(o) }
    else if (o.goodsIn != null) ui.tap(c, 20) { showGoodsIn(o.supplier, o.orderNo, o.goodsIn.on, o.goodsIn.invoices, o.goodsIn.lines) }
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
