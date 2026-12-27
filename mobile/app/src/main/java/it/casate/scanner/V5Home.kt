package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Oggi and the bottom bar in the look chosen on 2026-12-27: white page, the store big, one row of plain module icons with
 * their number, «Arrivano oggi» with the suppliers' logos, «Prenota scarico» · «Merce arrivata». What needs doing is behind
 * the bell («Avvisi»), with the scanner's menu.
 */

/** Room the floating bar takes at the bottom of a page. */
internal const val NAV_ROOM = K5.NAV_ROOM

/** Bottom bar: Oggi · Acquisti · [scan] · Ordini · Ufficio, white, floating over the page (BMS: Oggi · [scan] · Negozi). */
internal fun MainActivity.bottomNav(): View {
    val wrap = FrameLayout(this)
    wrap.clipChildren = false
    // the rows fade out under the bar: no cut lines between the bar and the edge of the screen
    wrap.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x00FFFFFF, 0xE6FFFFFF.toInt(), Color.WHITE, Color.WHITE))
    val bar = ui.row()
    bar.background = ui.bg(Color.WHITE, 24)
    bar.isClickable = true                                     // the bar takes the touches, not the page under it
    bar.softShadow(ui.dpf(8f), 0x40000000)
    fun item(icon: Icons.Spec, label: String, on: Boolean, dot: Boolean, onClick: () -> Unit): View {
        val c = ui.col()
        c.gravity = Gravity.CENTER
        val fg = if (on) K5.INK else K5.FAINT
        val i = FrameLayout(this)
        i.addView(v5.icon(icon, 24, fg, if (on) 2.3f else 1.8f), FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = ui.dp(2) })
        if (dot) i.addView(View(this).apply { background = ui.circle(K5.RED) },
            FrameLayout.LayoutParams(ui.dp(8), ui.dp(8), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { leftMargin = ui.dp(22) })
        c.addView(i, LinearLayout.LayoutParams(ui.dp(56), ui.dp(26)))
        if (on && tabChanged) Motion.pop(i, 0)
        c.addView(v5.text(label, 11f, fg, 600).oneLine(), ui.lp(w = ui.WRAP, top = 3))
        c.contentDescription = label
        c.layoutParams = ui.lp(w = 0, h = ui.MATCH, weight = 1f)
        return ui.tap(c, 24) { onClick() }
    }
    val scan = FrameLayout(this)
    scan.background = ui.bg(K5.BLUE, 18)
    scan.addView(v5.icon(I5.SCAN, 26, Color.WHITE, 2f), FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER))
    scan.contentDescription = "Scansiona"
    // the yellow key scans everywhere (each module its own result); the button opens the scan page
    ui.tap(scan, 18, true) { if (isBms) { DataWedge.softScan(this); toast("Punta lo scanner sul codice a barre") } else showScanPage() }
    val scanLp = LinearLayout.LayoutParams(ui.dp(52), ui.dp(52))
    val buying = tab == MainActivity.Tab.SCAN || tab == MainActivity.Tab.LIST || tab == MainActivity.Tab.TASKS ||
        tab == MainActivity.Tab.VOLANTINO || tab == MainActivity.Tab.HISTORY || tab == MainActivity.Tab.SUPPLIERS
    bar.addView(item(I5.HOME, "Oggi", tab == MainActivity.Tab.HOME && !fullScreen, false) { go(MainActivity.Tab.HOME) })
    if (isBms) {
        bar.addView(scan, scanLp)
        bar.addView(item(I5.STORE, "Negozi", tab == MainActivity.Tab.STORES, false) { go(MainActivity.Tab.STORES) })
    } else {
        bar.addView(item(I5.CART, "Acquisti", buying && !fullScreen, false) { go(MainActivity.Tab.SCAN) })
        bar.addView(scan, scanLp)
        bar.addView(item(I5.TRUCK, "Ordini", tab == MainActivity.Tab.ORDERS && !fullScreen, false) { go(MainActivity.Tab.ORDERS) })
        bar.addView(item(I5.CHAT, "Ufficio", tab == MainActivity.Tab.REQUESTS && !fullScreen, toRead() > 0) { reqFilter = null; go(MainActivity.Tab.REQUESTS) })
    }
    wrap.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(64), Gravity.BOTTOM).apply {
        leftMargin = ui.dp(12); rightMargin = ui.dp(12); bottomMargin = ui.dp(14)
    })
    wrap.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(64 + 14 + 14), Gravity.BOTTOM)
    return wrap
}

/** Answers of the office not read yet. */
internal fun MainActivity.toRead(): Int = Requests.counts(list.server?.requests.orEmpty())[Requests.Filter.TODO] ?: 0

/** «1g 21h» · «5h 10m»: how long until the weekly list closes, short enough for a badge. */
internal fun shortLeft(ms: Long): String {
    val m = ms / 60_000
    return when {
        m <= 0 -> "chiusa"
        m >= 1440 -> "${m / 1440}g ${m % 1440 / 60}h"
        m >= 60 -> "${m / 60}h ${m % 60}m"
        else -> "${m}m"
    }
}

/** «Nuova versione» at the top of Oggi; null = the app is up to date. */
internal fun MainActivity.updateBanner(): View? {
    val u = update ?: return null
    val g = v5.grp()
    g.addView(v5.row(v5.icon(I5.DROP_IN, 24, K5.BLUE, 2f), "Nuova versione", "Un minuto, la lista resta", size = 15f,
        trail = v5.pill("Aggiorna", Color.WHITE, K5.BLUE) { startUpdate(u) }, chevron = false) { startUpdate(u) })
    return g
}

internal fun MainActivity.homeTab(): View {
    loadArrivals()
    val av = arrivals
    val sv = list.server
    val body = ui.col()

    // date · store (tap: another store on a manager scanner, else the scanner's menu) · bell
    val top = ui.row(Gravity.TOP)
    top.setPadding(ui.dp(22), ui.dp(14), ui.dp(12), 0)
    val who = ui.col()
    val now = Instant.now().atZone(rome)
    val day = now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)).replaceFirstChar { it.uppercase() }
    val under = when {
        offline -> "Offline · $day"
        isManager -> managerSubtitle(now.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.ITALIAN)))
        else -> day
    }
    who.addView(v5.text(under, 14f, if (offline) K5.AMBER else K5.GREY, 500).oneLine())
    val name = ui.row()
    name.addView(v5.text(storeTitle(store), 32f, K5.INK, 800, -0.03f).oneLine(), LinearLayout.LayoutParams(ui.WRAP, ui.WRAP, 0f))
    name.addView(v5.icon(I5.DOWN, 20, K5.FAINT, 2.4f), ui.fixed(20, 20, 6))
    who.addView(name)
    who.contentDescription = "Menu dello scanner"
    ui.tap(who, 12) { if (isManager) switchSheet() else menu() }
    top.addView(who, ui.lp(w = 0, weight = 1f))
    val news = todos().isNotEmpty() || update != null
    top.addView(v5.ib(I5.BELL, "Avvisi", 24, dot = news) { showAvvisi() }, ui.fixed(44, 44).apply { topMargin = ui.dp(2) })
    body.addView(top)
    updateBanner()?.let { body.addView(it, v5.grpLp(16)) }

    // the modules: plain icons, a number only when there is one
    val toPick = (sv?.toPick ?: 0) + (sv?.toReceive ?: 0)
    val mods = ui.row(Gravity.TOP)
    mods.setPadding(ui.dp(14), ui.dp(26), ui.dp(14), 0)
    mods.clipChildren = false
    mods.clipToPadding = false
    fun mod(icon: Icons.Spec, label: String, badge: String, color: Int = K5.BLUE, onClick: () -> Unit) {
        val c = ui.col()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.clipChildren = false
        val f = FrameLayout(this)
        f.clipChildren = false
        f.addView(v5.icon(icon, 30, K5.INK, 1.6f), FrameLayout.LayoutParams(ui.dp(30), ui.dp(30), Gravity.BOTTOM or Gravity.START).apply { leftMargin = ui.dp(28) })
        if (badge.isNotEmpty()) {
            val t = v5.text(badge, 11f, Color.WHITE, 700).apply { maxLines = 1; background = ui.bg(color, 99); setPadding(ui.dp(6), ui.dp(1), ui.dp(6), ui.dp(1)) }
            // its own width: a long one («1g 21h») may stick out of the module's column
            f.addView(t, FrameLayout.LayoutParams(Math.ceil(t.paint.measureText(badge).toDouble()).toInt() + ui.dp(12) + 1, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply { leftMargin = ui.dp(50) })
        }
        c.addView(f, ui.lp(h = ui.dp(36)))
        c.addView(v5.text(label, 12.5f, K5.INK, 600).oneLine(), ui.lp(w = ui.WRAP, top = 8))
        c.contentDescription = label
        ui.tap(c, 14) { onClick() }
        mods.addView(c, ui.lp(w = 0, weight = 1f))
    }
    val left = (sv?.deadline ?: 0L) - System.currentTimeMillis()
    val det = when {
        sv == null || sv.deadline <= 0 -> ""
        list.submitted && !list.changedSinceSubmit -> "✓"
        else -> shortLeft(left)
    }
    mod(I5.DROP, "Detersivi", det, if (det == "✓") K5.GREEN else K5.DOT) { go(MainActivity.Tab.SCAN) }
    mod(I5.SWAP, "Trasferim.", if (toPick > 0) "$toPick" else "") { showTransfers() }
    mod(I5.STORE, "Fornitori", "") { go(MainActivity.Tab.SUPPLIERS) }
    mod(I5.TRUCK, "Ordini", av?.open?.size?.takeIf { it > 0 }?.toString() ?: "") { go(MainActivity.Tab.ORDERS) }
    body.addView(mods)

    if (ORDERS_LIVE) {
        // «Arrivano oggi»: the trucks of today
        val c = ui.col()
        c.background = ui.bg(K5.CARD, 24)
        c.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(6))
        val h = ui.row()
        h.addView(v5.text("Arrivano oggi", 17f, K5.INK, 700), ui.lp(w = 0, weight = 1f))
        h.addView(ui.tap(v5.text("Tutti", 14f, K5.BLUE, 600), 8) { go(MainActivity.Tab.ORDERS) })
        c.addView(h)
        val today = av?.arrivingToday.orEmpty()
        today.forEachIndexed { k, o ->
            if (k > 0) c.addView(View(this).apply { setBackgroundColor(K5.DIV) }, ui.lp(h = ui.dp(1)))
            val r = ui.row()
            r.setPadding(0, ui.dp(14), 0, ui.dp(14))
            val logo = v5.mark(o.supplier, 40)
            if (logo != null) r.addView(logo)
            val t = ui.col()
            // without a logo the supplier's name is written in full
            val named = V5.logoRes(o.supplier) != 0 && o.boxes > 0
            t.addView(v5.text(if (named) "${o.boxes} ${colli(o.boxes)}" else o.supplier, 15f, K5.INK, 600).oneLine())
            t.addView(v5.text(if (named || o.boxes == 0) orderName(o) else "${o.boxes} ${colli(o.boxes)} · ${orderName(o)}", 12.5f, K5.GREY, 500).oneLine())
            r.addView(t, ui.lp(w = 0, weight = 1f, start = if (logo != null) 14 else 0))
            r.addView(v5.icon(I5.CHEV, 18, K5.FAINT, 2f), ui.fixed(18, 18, 14))
            r.contentDescription = o.supplier
            c.addView(ui.tap(r, 12) { showOrder(o) }, ui.lp(top = if (k == 0) 6 else 0))
        }
        if (today.isEmpty()) c.addView(v5.text(when {
            av != null -> "Nessun arrivo previsto"
            arrivalsErr != null -> arrivalsErr ?: ""
            else -> "Caricamento…"
        }, 13.5f, if (av == null && arrivalsErr != null) K5.RED else K5.GREY, 500), ui.lp(top = 10, bottom = 14))
        body.addView(c, ui.lp(top = 30).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })

        val two = ui.row()
        fun card(icon: Icons.Spec, title: String, sub: String, color: Int, start: Int, onClick: () -> Unit) {
            val b = ui.col()
            b.background = ui.bg(K5.CARD, 24)
            b.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
            b.addView(v5.icon(icon, 26, color, 2f))
            b.addView(v5.text(title, 16f, color, 700).oneLine(), ui.lp(top = 18))
            b.addView(v5.text(sub, 12.5f, K5.GREY, 500).oneLine(), ui.lp(top = 2))
            b.contentDescription = title
            two.addView(ui.tap(b, 24) { onClick() }, ui.lp(w = 0, weight = 1f, start = start))
        }
        val toBook = av?.open?.count { it.booking == null } ?: 0
        card(I5.CAL, "Prenota scarico", if (toBook > 0) "$toBook da prenotare" else "Scegli il giorno", K5.BLUE, 0) { showBookSearch() }
        card(I5.CAM, "Merce arrivata", "Foto della bolla", K5.GREEN, 10) { showReceivePick() }
        body.addView(two, ui.lp(top = 14).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    } else {
        // the orders module is not in the stores yet: what to do stays on the page
        val g = todoCard()
        body.addView(v5.sec("Da fare", top = 28))
        body.addView(g, v5.grpLp())
    }
    return v5.page(null, body, keep = "home")
}

/** «S.FILIPPO» → «S. Filippo», «MARLIA» → «Marlia», «BMS» stays. */
internal fun storeTitle(s: String): String = if (s.isEmpty()) "Negozio" else if (s.length <= 3) s else
    s.replace(Regex("\\.(?=\\S)"), ". ").split(' ').joinToString(" ") { w -> if (w.length <= 2) w else w.take(1) + w.drop(1).lowercase() }

/** «Ordine 1715» (the store too when it is not this one: BMS orders at SAN FILIPPO). */
internal fun MainActivity.orderName(o: AOrder): String = listOfNotNull("Ordine " + (o.orderNo ?: o.orderedOn?.let { "del " + Arrivals.day(it) } ?: ""),
    // «Ordine BMS-0212-363F» already says BMS
    if (o.entityCode >= 0 && arrivals?.home?.let { it != o.entityCode } == true && o.orderNo?.startsWith(o.store + "-") != true) o.store.ifEmpty { null } else null).joinToString(" · ")

// ---------------------------------------------------------------- Avvisi
internal class Todo(val icon: Icons.Spec, val color: Int, val title: String, val sub: String, val go: () -> Unit)

/** What needs doing, from every module. */
internal fun MainActivity.todos(): List<Todo> {
    val r = ArrayList<Todo>()
    val av = arrivals
    if (ORDERS_LIVE && av != null) {
        for (o in av.open.filter { it.late }) r += Todo(I5.CLOCK, K5.RED, "${o.supplier} è in ritardo",
            orderName(o) + (o.expected?.let { " · doveva arrivare " + day5(it) } ?: "")) { showOrder(o) }
    }
    val read = toRead()
    if (read > 0) r += Todo(I5.CHAT, K5.INK, if (read == 1) "L'ufficio ha risposto" else "$read risposte dell'ufficio",
        list.requestsToShow().firstOrNull()?.name ?: "") { reqFilter = null; go(MainActivity.Tab.REQUESTS) }
    if (ORDERS_LIVE && av != null) {
        val b = av.open.filter { it.booking == null }
        if (b.isNotEmpty()) r += Todo(I5.CAL, K5.INK, if (b.size == 1) "1 ordine da prenotare" else "${b.size} ordini da prenotare",
            b.map { it.supplier }.distinct().joinToString(", ")) { showBookSearch() }
    }
    val pick = list.server?.toPick ?: 0
    val recv = list.server?.toReceive ?: 0
    if (pick > 0) r += Todo(I5.BOX, K5.INK, "Prepara $pick " + (if (pick == 1) "trasferimento" else "trasferimenti"), "") { showTransfers() }
    if (recv > 0) r += Todo(I5.SWAP, K5.INK, "Ricevi $recv " + (if (recv == 1) "trasferimento" else "trasferimenti"), "") { showTransfers() }
    if (toCount.size > 0) r += Todo(I5.EDIT, K5.INK, "Conta ${toCount.size} " + (if (toCount.size == 1) "articolo" else "articoli"), "") { go(MainActivity.Tab.TASKS) }
    val nCheck = checks().size
    if (nCheck > 0) r += Todo(I5.SEARCH, K5.INK, "$nCheck da controllare", "Nella lista DETERSIVI") { go(MainActivity.Tab.TASKS) }
    return r
}

private fun MainActivity.todoCard(): View {
    val g = v5.grp()
    val t = todos()
    for (x in t) g.addView(v5.row(v5.icon(x.icon, 24, x.color), x.title, x.sub) { x.go() })
    if (t.isEmpty()) g.addView(v5.empty("Niente da fare").apply { setPadding(ui.dp(16), ui.dp(22), ui.dp(16), ui.dp(22)) })
    return g
}

/** The bell: what needs doing, and the scanner's menu (⋯). */
internal fun MainActivity.showAvvisi() {
    val body = ui.col()
    updateBanner()?.let { body.addView(it, v5.grpLp(6)) }
    body.addView(todoCard(), v5.grpLp(if (update != null) 12 else 6))
    v5.open(v5.page(v5.hdr("Avvisi", right = v5.ib(I5.DOTS, "Menu dello scanner") { menu() }) { render() }, body)) { render() }
}

/** «lun 28», with the month only when it is another one («lun 5/1»). */
internal fun day5(iso: String?): String {
    val d = runCatching { java.time.LocalDate.parse(iso) }.getOrNull() ?: return "—"
    val s = Arrivals.day(iso)
    return if (d.month == java.time.LocalDate.now().month) s.substringBefore('/') else s
}
