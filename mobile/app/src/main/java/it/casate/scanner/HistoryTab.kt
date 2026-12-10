package it.casate.scanner

import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * «Ordini passati»: the store's past DETERSIVO lists, week by week, and what the purchasing office did with each
 * item (History). Two levels: the weeks (one card each: state, four numbers, a coloured bar) → one week (numbers,
 * the wholesalers it comes from, a filter bar, one line per item; tap = the item's card).
 * Loaded from the server when the page opens (/api/scanner/history), kept until the app is closed.
 */
internal object HistoryState {
    var weeks: List<History.Week>? = null
    var loading = false
    var error: String? = null
    var loadedAt = 0L
    /** the week open (list week date), null = the list of weeks */
    var open: String? = null
    var filter: History.Filter? = null
    /** wholesaler tapped in the summary: only its items (null = all) */
    var supplier: String? = null
}

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ITALIAN)

/** «Sett. 47» → «16–22 nov»: the days the list collected (the week up to its deadline). */
private fun span(week: String): String = runCatching {
    val d = LocalDate.parse(week)
    val from = d.minusDays(6)
    if (from.month == d.month) "${from.dayOfMonth}–${d.format(DAY_MONTH)}" else "${from.format(DAY_MONTH)} – ${d.format(DAY_MONTH)}"
}.getOrDefault(week)

/** Opens «Ordini passati» (a week directly when given). */
internal fun MainActivity.openHistory(week: String? = null) {
    HistoryState.open = week
    HistoryState.filter = null
    HistoryState.supplier = null
    go(MainActivity.Tab.HISTORY)
    loadHistory(false)
}

internal fun MainActivity.loadHistory(force: Boolean) {
    val s = HistoryState
    if (s.loading || (!force && s.weeks != null && System.currentTimeMillis() - s.loadedAt < 5 * 60_000)) return
    s.loading = true
    s.error = null
    io.execute {
        val r = runCatching { api.fetchHistory() }
        main.post {
            s.loading = false
            r.onSuccess { l -> s.weeks = l.map { History.week(it) }; s.loadedAt = System.currentTimeMillis() }
            r.onFailure { e ->
                if (e is ApiError && e.status == 401) return@post unpaired()
                s.error = if (e is ApiError) e.message else "Nessuna connessione"
            }
            if (tab == MainActivity.Tab.HISTORY && !sheet.isOpen) render()
        }
    }
}

/** Back on «Ordini passati»: from a week to the weeks, from the weeks home. */
internal fun MainActivity.historyBack() {
    if (HistoryState.open != null) {
        HistoryState.open = null
        HistoryState.filter = null
        HistoryState.supplier = null
        render()
    } else go(MainActivity.Tab.SCAN)
}

/** Home card: the last week the office ordered, in one line. */
internal fun MainActivity.historyCard(): View {
    val prev = list.server?.previous
    val w = prev?.let { History.week(it) }
    val r = ui.row()
    r.background = ui.bg(C.CARD, 16, C.LINE)
    r.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
    r.addView(ui.iconBadge(Icons.TRUCK, 0xFFF1F4F8.toInt(), C.INK, 34, 18, 2f))
    val t = ui.col()
    t.addView(ui.text("Ordini passati", 14f, C.INK, ui.bold).oneLine())
    val sub = when {
        w == null || w.items.isEmpty() -> "Cosa ha ordinato l'ufficio, settimana per settimana"
        w.list.feedback == null -> weekNo(w.list.week) + " · " + w.state.lowercase()
        else -> listOfNotNull(weekNo(w.list.week), "${w.ordered} ordinati",
            w.substituted.takeIf { it > 0 }?.let { "$it sostituiti" },
            w.notOrdered.takeIf { it > 0 }?.let { "$it non ordinati" }).joinToString(" · ")
    }
    t.addView(ui.text(sub, 12f, if ((w?.notOrdered ?: 0) > 0) C.RED_INK else C.MUTED).oneLine(), ui.lp(top = 1))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)).apply { marginStart = ui.dp(6) })
    ui.tap(r, 16) { openHistory() }
    return r
}

internal fun MainActivity.historyTab(): View {
    val s = HistoryState
    val week = s.open?.let { k -> s.weeks?.firstOrNull { it.list.week == k } }
    if (week != null) return historyWeek(week)
    if (s.weeks != null && !s.loading) s.open = null     // that week is not there (any more)
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val weeks = s.weeks
    val sub = when {
        weeks == null && s.loading -> "Carico…"
        weeks == null -> s.error ?: ""
        weeks.isEmpty() -> "Nessuna lista nelle ultime 12 settimane"
        else -> "Ultime ${weeks.size} ${if (weeks.size == 1) "settimana" else "settimane"} · tocca una settimana"
    }
    root.addView(header("Ordini passati", sub, C.ON_NAVY_MUTED) { historyBack() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(24))
    when {
        weeks == null -> body.addView(historyMessage(if (s.loading) "Carico gli ordini…" else "Non riesco a scaricare gli ordini",
            if (s.loading) "Un attimo" else (s.error ?: "") + " · tocca per riprovare", !s.loading), ui.lp(top = 40))
        weeks.isEmpty() -> body.addView(historyMessage("Ancora nessun ordine",
            "Quando l'ufficio ordina la lista del negozio, qui vedi cosa è stato ordinato", false), ui.lp(top = 40))
        else -> for ((i, w) in weeks.withIndex()) body.addView(weekCard(w), ui.lp(top = if (i == 0) 0 else 12))
    }
    if (weeks != null && s.error != null) body.addView(ui.text("Non aggiornato: ${s.error}", 12f, C.FAINT)
        .apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    val sv = ScrollView(this).keep("hist")
    sv.isFillViewport = true
    sv.addView(body)
    root.addView(PullFrame(this, sv) { pullRefresh() }, ui.lp(h = 0, weight = 1f))
    return root
}

private fun MainActivity.historyMessage(title: String, hint: String, retry: Boolean): View {
    val e = ui.col(24)
    e.gravity = Gravity.CENTER_HORIZONTAL
    e.addView(ui.iconBadge(if (retry) Icons.REFRESH else Icons.TRUCK, 0xFFE8ECF3.toInt(), C.MUTED, 64, 30, 2.2f),
        LinearLayout.LayoutParams(ui.dp(64), ui.dp(64)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    e.addView(ui.text(title, 18f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    e.addView(ui.text(hint, 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
    if (retry) ui.tap(e, 16) { loadHistory(true); render() }
    return e
}

/** State chip of a week: green = ordered, blue = decided / being ordered, grey = waiting. */
private fun tone(w: History.Week): Pair<Int, Int> = when {
    w.placed -> C.GREEN_INK to C.GREEN_SOFT
    w.list.feedback != null || w.list.receivedAt > 0 -> C.BLUE_INK to C.BLUE_SOFT
    else -> C.MUTED to 0xFFF1F4F8.toInt()
}

/** Thin bar split by outcome (green ordered · amber reduced · blue substituted · red not ordered · grey waiting). */
private fun MainActivity.outcomeBar(w: History.Week, h: Int = 6): View {
    val bar = ui.row()
    bar.background = ui.bg(0xFFE8ECF3.toInt(), 999)
    bar.outlineProvider = ViewOutlineProvider.BACKGROUND
    bar.clipToOutline = true
    for ((n, c) in listOf(w.ordered - w.reduced to C.GREEN, w.reduced to C.AMBER, w.substituted to C.BLUE,
        w.notOrdered to C.RED, w.waiting to 0xFFC9D0DC.toInt())) {
        if (n <= 0) continue
        bar.addView(View(this).apply { setBackgroundColor(c) }, LinearLayout.LayoutParams(0, ui.dp(h), n.toFloat()))
    }
    bar.layoutParams = ui.lp(h = ui.dp(h))
    return bar
}

/** Four numbers side by side: ordinati · sostituiti · ridotti · non ordinati (zero = faint). */
private fun MainActivity.outcomeNumbers(w: History.Week): View {
    val r = ui.row()
    for ((i, x) in listOf(Triple(w.ordered - w.reduced, "ordinati", C.GREEN_INK), Triple(w.substituted, "sostituiti", C.BLUE_INK),
        Triple(w.reduced, "ridotti", C.AMBER_INK), Triple(w.notOrdered, "non ordinati", C.RED_INK)).withIndex()) {
        val t = ui.col()
        t.addView(ui.num("${x.first}", 20f, if (x.first == 0) C.FAINT else x.third))
        t.addView(ui.text(x.second, 11f, C.MUTED).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 1))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = if (i == 0) 0 else 6))
    }
    return r
}

private fun MainActivity.weekCard(w: History.Week): View {
    val (fg, fill) = tone(w)
    val c = ui.card(18)
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(12), ui.dp(14))
    val top = ui.row()
    val tt = ui.col()
    tt.addView(ui.text(weekNo(w.list.week), 17f, C.INK, ui.bold).oneLine())
    val when_ = when {
        w.placed -> "ordinato " + shortDay(w.list.feedback!!.orderedAt)
        w.list.submittedAt > 0 -> "inviata " + shortDay(w.list.submittedAt)
        else -> ""
    }
    tt.addView(ui.text(listOf(span(w.list.week), "${w.items.size} articoli", when_).filter { it.isNotEmpty() }.joinToString(" · "),
        12f, C.MUTED).oneLine(), ui.lp(top = 2))
    top.addView(tt, ui.lp(w = 0, weight = 1f))
    top.addView(ui.pill(w.state.uppercase(), fg, fill), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
        LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) })
    top.addView(ui.icon(Icons.NEXT, C.FAINT, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)).apply { marginStart = ui.dp(4) })
    c.addView(top)
    if (w.list.feedback != null) {
        c.addView(outcomeNumbers(w), ui.lp(top = 12))
        c.addView(outcomeBar(w), ui.lp(top = 10, h = ui.dp(6)))
    } else {
        c.addView(ui.text(if (w.list.receivedAt > 0) "L'ufficio acquisti la sta ordinando" else "In attesa dell'ufficio acquisti",
            13f, C.MUTED), ui.lp(top = 10))
    }
    ui.tap(c, 18) { HistoryState.open = w.list.week; HistoryState.filter = null; HistoryState.supplier = null; render() }
    return c
}

private fun MainActivity.historyWeek(w: History.Week): View {
    val s = HistoryState
    val f = s.filter ?: History.firstFilter(w).also { s.filter = it }
    val sups = w.suppliers
    if (s.supplier != null && sups.none { it.first == s.supplier }) s.supplier = null
    val sup = s.supplier
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val sub = listOf(span(w.list.week), when {
        w.placed -> "ordinato " + shortDay(w.list.feedback!!.orderedAt)
        else -> w.state.lowercase()
    }).joinToString(" · ")
    root.addView(header("Ordini · " + weekNo(w.list.week), sub, C.ON_NAVY_MUTED) { historyBack() })
    val find = Finder(this, "hist:" + w.list.week).also { finder = it }
    root.addView(searchBar(find, "Cerca in questo ordine", top = 0))
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(24))

    // summary: four numbers + bar, then where it comes from
    val sum = ui.card(18)
    sum.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    sum.addView(ui.caption("${w.items.size} articoli chiesti"))
    sum.addView(outcomeNumbers(w), ui.lp(top = 10))
    sum.addView(outcomeBar(w), ui.lp(top = 10, h = ui.dp(6)))
    if (sups.isNotEmpty()) {
        // the wholesalers it comes from: tap one = only what was ordered from it (tap again = all)
        sum.addView(ui.divider(), ui.lp(top = 14, h = ui.dp(1)))
        // one row: truck · «Tutti» · the wholesalers (slides sideways when they do not fit)
        val line = ui.row()
        line.addView(ui.icon(Icons.TRUCK, C.MUTED, 18, 1.8f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginEnd = ui.dp(8) })
        line.addView(supplierChip("Tutti", w.items.size, sup == null) { s.supplier = null; render() })
        for ((name, n) in sups) line.addView(supplierChip(name, n, name == sup) {
            s.supplier = if (name == sup) null else name
            s.filter = History.Filter.ALL
            render()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
        sum.addView(HorizontalScrollView(this).keep("hist:chips:${w.list.week}").apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(line)
        }, ui.lp(top = 12))
    }
    for (d in w.list.feedback?.deliveries.orEmpty())
        sum.addView(ui.text("${d.first} · scarico ${d.second}", 12f, C.MUTED).oneLine(), ui.lp(top = 4))
    body.addView(sum)

    // filter bar: as wide as the screen, number on top
    val seg = ui.row()
    seg.background = ui.bg(0xFFE8ECF3.toInt(), 14)
    seg.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    for (x in History.Filter.values()) {
        val n = w.count(x, sup)
        val on = x == f
        val c = ui.col()
        c.gravity = Gravity.CENTER
        c.setPadding(ui.dp(2), ui.dp(7), ui.dp(2), ui.dp(7))
        if (on) c.background = ui.bg(C.CARD, 11)
        val col = when {
            n == 0 -> C.FAINT
            x == History.Filter.NOT -> C.RED_INK
            x == History.Filter.SUB -> C.BLUE_INK
            else -> C.INK
        }
        c.addView(ui.num(n.toString(), 16f, col).apply { gravity = Gravity.CENTER })
        c.addView(ui.text(x.label, 11f, if (on) C.INK else C.MUTED, if (on) ui.bold else ui.medium).oneLine()
            .apply { gravity = Gravity.CENTER }, ui.lp(top = 1))
        ui.tap(c, 11) { s.filter = x; render() }
        seg.addView(c, ui.lp(w = 0, weight = 1f))
    }
    body.addView(seg, ui.lp(top = 14))

    val rows = w.page(f, sup)
    if (sup != null) body.addView(ui.text("Ordinati da $sup · ${rows.size} ${if (rows.size == 1) "articolo" else "articoli"}",
        13f, C.INK, ui.bold).oneLine(), ui.lp(top = 14))
    if (rows.isEmpty()) {
        body.addView(ui.text(when (f) {
            History.Filter.NOT -> "Tutto ordinato"
            History.Filter.SUB -> "Nessun articolo sostituito"
            else -> "Nessun articolo"
        }, 14f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 28))
    } else {
        val card = find.group(ui.card(18))
        card.setPadding(ui.dp(12), ui.dp(2), ui.dp(10), ui.dp(2))
        for ((i, item) in rows.withIndex()) {
            if (i > 0) card.addView(find.sep(ui.divider(56)))
            card.addView(find.row(historyRow(item), item.name, item.ean, item.detail))
        }
        body.addView(card, ui.lp(top = if (sup != null) 8 else 12))
    }
    body.addView(find.extra(ui.text("Colli come nella lista del negozio · tocca un grossista per vedere solo i suoi articoli", 12f, C.FAINT)
        .apply { gravity = Gravity.CENTER }), ui.lp(top = 12))
    val sv = ScrollView(this).keep("hist:${w.list.week}:$f:${sup.orEmpty()}")
    sv.isFillViewport = true
    sv.addView(body)
    root.addView(find.host(sv), ui.lp(h = 0, weight = 1f))
    return root
}

private fun outcomeColor(o: History.Outcome) = when (o) {
    History.Outcome.OK -> C.GREEN_INK
    History.Outcome.LESS -> C.AMBER_INK
    History.Outcome.SUB -> C.BLUE_INK
    History.Outcome.NOT -> C.RED_INK
    History.Outcome.WAIT -> C.MUTED
}

/** One item: photo · name · what happened (coloured, 2 lines) · asked → ordered boxes. */
private fun MainActivity.historyRow(item: History.Item): View {
    val fg = outcomeColor(item.outcome)
    val row = ui.row(Gravity.TOP)
    row.setPadding(ui.dp(2), ui.dp(12), ui.dp(2), ui.dp(12))
    row.addView(ui.photo(item.ean, item.name, 44, fg))
    val c = ui.col()
    c.addView(ui.text(item.name.ifEmpty { item.ean }, 15f, C.INK, ui.medium).oneLine())
    if (item.ean.isNotEmpty()) c.addView(ui.codeText(item.ean), ui.lp(top = 2))
    c.addView(ui.text(item.detail, 12f, fg, if (item.outcome == History.Outcome.OK) null else ui.bold).lines(2), ui.lp(top = 3))
    row.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    val q = ui.col()
    q.gravity = Gravity.END
    val got = if (item.outcome == History.Outcome.NOT) 0 else item.got
    val changed = got != null && got != item.asked
    q.addView(ui.num(if (changed) "${item.asked} → $got" else "${got ?: item.asked}", 15f,
        if (item.outcome == History.Outcome.NOT) C.RED_INK else if (changed) C.AMBER_INK else C.INK).apply { gravity = Gravity.END })
    q.addView(ui.text(colli(got ?: item.asked), 11f, C.MUTED).apply { gravity = Gravity.END }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 1))
    row.addView(q, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) })
    ui.tap(row, 12) { openItem(item.ean) }
    return row
}

/** A wholesaler in the summary: name + how many items (selected = filled, the list shows only its items). */
private fun MainActivity.supplierChip(name: String, n: Int, on: Boolean, onClick: () -> Unit): View {
    val r = ui.row()
    r.minimumHeight = ui.dp(32)
    r.background = if (on) ui.bg(C.INK, 999) else ui.bg(C.CARD, 999, C.LINE2)
    r.setPadding(ui.dp(11), 0, ui.dp(5), 0)
    r.addView(ui.text(name, 12f, if (on) android.graphics.Color.WHITE else C.INK, ui.bold).oneLine())
    val k = ui.num("$n", 11f, if (on) C.INK else C.MUTED).apply {
        gravity = Gravity.CENTER
        minWidth = ui.dp(24)
        background = ui.bg(if (on) android.graphics.Color.WHITE else 0xFFF1F4F8.toInt(), 999)
        setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2))
    }
    r.addView(k, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
    return ui.tap(r, 999) { r.haptic(); onClick() }
}
