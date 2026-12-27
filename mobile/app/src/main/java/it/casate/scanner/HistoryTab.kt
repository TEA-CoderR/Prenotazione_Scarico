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

/** «Ordinato», «Inviata»…: green once ordered, blue while the office works on it, grey while waiting. */
private fun tone(w: History.Week): Int = if (w.placed) K5.GREEN else if (w.list.feedback != null || w.list.receivedAt > 0) K5.BLUE else K5.GREY

private fun MainActivity.whenDone(w: History.Week): String = when {
    w.placed -> "Ordinato " + shortDay(w.list.feedback!!.orderedAt)
    w.list.submittedAt > 0 -> "Inviata " + shortDay(w.list.submittedAt)
    else -> w.state
}

/** Four numbers and a thin bar: ordinati · sostituiti · ridotti · non ordinati (zero = faint). */
private fun MainActivity.outcome5(w: History.Week, box: LinearLayout, top: Int) {
    box.addView(numbers5(listOf(Triple(w.ordered - w.reduced, "ordinati", K5.GREEN), Triple(w.substituted, "sostituiti", K5.BLUE),
        Triple(w.reduced, "ridotti", K5.AMBER), Triple(w.notOrdered, "non ordinati", K5.RED)).map { (n, t, c) -> Triple("$n", t, if (n == 0) K5.CHEV else c) }, 20f, 12f, 12), ui.lp(top = top))
    val bar = ui.row()
    bar.background = ui.bg(0xFFE3E6EB.toInt(), 9)
    bar.outlineProvider = ViewOutlineProvider.BACKGROUND
    bar.clipToOutline = true
    for ((n, c) in listOf(w.ordered - w.reduced to K5.GREEN, w.reduced to 0xFFF59F00.toInt(), w.substituted to K5.BLUE, w.notOrdered to K5.RED, w.waiting to 0xFFC9D0DC.toInt()))
        if (n > 0) bar.addView(View(this).apply { setBackgroundColor(c) }, LinearLayout.LayoutParams(0, ui.dp(5), n.toFloat()))
    box.addView(bar, ui.lp(h = ui.dp(5), top = 12))
}

internal fun MainActivity.historyTab(): View {
    val s = HistoryState
    val week = s.open?.let { k -> s.weeks?.firstOrNull { it.list.week == k } }
    if (week != null) return historyWeek(week)
    if (s.weeks != null && !s.loading) s.open = null     // that week is not there (any more)
    val weeks = s.weeks
    val body = ui.col()
    val sub = when {
        weeks == null && s.loading -> "Carico…"
        weeks == null -> s.error ?: ""
        weeks.isEmpty() -> "Nessuna lista nelle ultime 12 settimane"
        else -> "Ultime ${weeks.size} ${if (weeks.size == 1) "settimana" else "settimane"} · tocca una settimana"
    }
    body.addView(v5.text(sub, 14f, K5.MUT, 400), ui.lp(start = 20, bottom = 14))
    when {
        weeks == null -> body.addView(v5.empty(if (s.loading) "Carico gli ordini…" else "Non riesco a scaricare gli ordini\n" + (s.error ?: "") + " · tocca per riprovare").also { e ->
            if (!s.loading) ui.tap(e, 16) { loadHistory(true); render() }
        })
        weeks.isEmpty() -> body.addView(v5.empty("Ancora nessun ordine\nQuando l'ufficio ordina la lista del negozio, qui vedi cosa è stato ordinato"))
        else -> for (w in weeks) {
            val c = box5(22, 16)
            val top = ui.row()
            top.addView(v5.text(weekNo(w.list.week), 16f, K5.INK, 700).oneLine())
            top.addView(v5.text(" · " + span(w.list.week), 13f, K5.GREY, 500).oneLine(), ui.lp(w = 0, weight = 1f))
            top.addView(v5.text(w.state, 12.5f, tone(w), 600).oneLine(), ui.lp(w = ui.WRAP, start = 8))
            top.addView(v5.icon(I5.CHEV, 18, K5.FAINT, 2f), ui.fixed(18, 18, 4))
            c.addView(top)
            c.addView(v5.text(listOf(whenDone(w), "${w.items.size} articoli").filter { it.isNotEmpty() }.joinToString(" · "), 12.5f, K5.GREY, 500).oneLine(), ui.lp(top = 2))
            if (w.list.feedback != null) outcome5(w, c, 14)
            else c.addView(v5.text(if (w.list.receivedAt > 0) "L'ufficio acquisti la sta ordinando" else "In attesa dell'ufficio acquisti", 13f, K5.GREY, 500), ui.lp(top = 12))
            c.contentDescription = weekNo(w.list.week)
            ui.tap(c, 22) { s.open = w.list.week; s.filter = null; s.supplier = null; render() }
            body.addView(c, v5.grpLp().apply { bottomMargin = ui.dp(10) })
        }
    }
    if (weeks != null && s.error != null) body.addView(v5.note("Non aggiornato: ${s.error}"))
    return v5.page(v5.hdr("Ordini passati") { historyBack() }, body, keep = "hist", bottom = 40, wrap = { PullFrame(this, it) { pullRefresh() } })
}

private fun MainActivity.historyWeek(w: History.Week): View {
    val s = HistoryState
    val f = s.filter ?: History.firstFilter(w).also { s.filter = it }
    val sups = w.suppliers
    if (s.supplier != null && sups.none { it.first == s.supplier }) s.supplier = null
    val sup = s.supplier
    val find = Finder(this, "hist:" + w.list.week).also { finder = it }
    val body = ui.col()
    body.addView(v5.text(listOf(whenDone(w), "${w.items.size} articoli chiesti").filter { it.isNotEmpty() }.joinToString(" · "), 14f, K5.MUT, 400).lines(2), ui.lp(start = 20, bottom = 12))
    if (w.list.feedback != null) body.addView(box5(22, 16).also { outcome5(w, it, 0) }, v5.grpLp())
    val deliveries = w.list.feedback?.deliveries.orEmpty()
    // the wholesalers it comes from: tap one = only what was ordered from it (tap again = all)
    if (sups.isNotEmpty() || deliveries.isNotEmpty()) {
        val g = v5.grp()
        for ((name, n) in sups) {
            val on = name == sup
            val day = deliveries.firstOrNull { Dock.norm(it.first) == Dock.norm(name) }?.second
            val r = v5.row(v5.logo(name, 34), name, listOfNotNull(day?.let { "Scarico $it" }, "$n " + if (n == 1) "articolo" else "articoli").joinToString(" · "),
                if (on) v5.icon(I5.CHECK, 20, K5.BLUE, 2.6f) else v5.text("Solo questi", 13f, K5.BLUE, 600), size = 14.5f, chevron = false) {
                s.supplier = if (on) null else name
                s.filter = History.Filter.ALL
                render()
            }
            if (on) r.setBackgroundColor(0xFFEEF2FF.toInt())
            g.addView(r)
        }
        for (d in deliveries.filter { d -> sups.none { Dock.norm(it.first) == Dock.norm(d.first) } }) g.addView(v5.row(v5.logo(d.first, 34), d.first, "Scarico ${d.second}", size = 14.5f))
        body.addView(g, v5.grpLp(10))
    }
    val filters = History.Filter.values()
    body.addView(v5.chips(filters.map { "${it.label} · ${w.count(it, sup)}" }, filters.indexOf(f), "hist:chips:${w.list.week}") { s.filter = filters[it]; render() })
    body.addView(find.topField("Cerca in questa settimana"), ui.lp(h = ui.dp(46), top = 12, start = 16).apply { marginEnd = ui.dp(16) })
    val rows = w.page(f, sup)
    if (sup != null) body.addView(v5.text("Ordinati da $sup · ${rows.size} ${if (rows.size == 1) "articolo" else "articoli"}", 14f, K5.INK, 600).lines(2), ui.lp(top = 12, start = 20))
    if (rows.isEmpty()) body.addView(v5.note(when (f) {
        History.Filter.NOT -> "Tutto ordinato"
        History.Filter.SUB -> "Nessun articolo sostituito"
        else -> "Nessun articolo"
    }))
    // «Tutti»: what went wrong first, each outcome with its title
    val order = listOf(History.Outcome.NOT, History.Outcome.SUB, History.Outcome.OK, History.Outcome.WAIT)
    val parts = if (f != History.Filter.ALL) listOf(Triple(f.label, K5.MUT, rows)) else order.map { o ->
        Triple(when (o) { History.Outcome.NOT -> "Non ordinati"; History.Outcome.SUB -> "Sostituiti"; History.Outcome.WAIT -> "In attesa"; else -> "Ordinati" },
            when (o) { History.Outcome.NOT -> K5.RED; History.Outcome.SUB -> K5.BLUE; else -> K5.MUT },
            rows.filter { it.outcome == o || (o == History.Outcome.OK && it.outcome == History.Outcome.LESS) })
    }
    for ((t, c, rs) in parts) {
        if (rs.isEmpty()) continue
        val sec = ui.col()
        val h = v5.sec(t, "${rs.size}") as LinearLayout
        (h.getChildAt(0) as android.widget.TextView).setTextColor(c)
        sec.addView(h)
        val card = v5.grp()
        sec.addView(card, v5.grpLp())
        body.addView(find.group(sec))
        for (item in rs) card.addView(find.row(historyRow(item), item.name, item.ean, item.detail))
    }
    body.addView(find.extra(v5.note("Colli come nella lista del negozio · tocca un grossista per vedere solo i suoi articoli")))
    return v5.page(v5.hdr(weekNo(w.list.week) + " · " + span(w.list.week)) { historyBack() }, body, keep = "hist:${w.list.week}:$f:${sup.orEmpty()}", bottom = 30, wrap = { find.host(it) })
}

/** One item: photo · name · barcode · what happened · asked → ordered boxes. */
private fun MainActivity.historyRow(item: History.Item): View {
    val row = ui.row(Gravity.TOP)
    row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    row.addView(v5.photo(item.ean, item.name, 48))
    val c = ui.col()
    c.addView(v5.text(item.name.ifEmpty { item.ean }, 14.5f, K5.INK, 600).lines(2))
    if (item.ean.isNotEmpty()) c.addView(v5.mono(item.ean, 11.5f, 0xFFA0A6B1.toInt()), ui.lp(top = 2))
    c.addView(v5.text(item.detail, 12.5f, when (item.outcome) {
        History.Outcome.OK -> K5.GREEN; History.Outcome.LESS -> K5.AMBER; History.Outcome.SUB -> K5.BLUE; History.Outcome.NOT -> K5.RED; else -> K5.GREY
    }, if (item.outcome == History.Outcome.OK) 500 else 600).lines(3), ui.lp(top = 2))
    row.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    val q = ui.col()
    q.gravity = Gravity.END
    val got = if (item.outcome == History.Outcome.NOT) 0 else item.got
    val changed = got != null && got != item.asked
    q.addView(v5.text(if (changed) "${item.asked} → $got" else "${got ?: item.asked}", 15f,
        if (item.outcome == History.Outcome.NOT) K5.RED else if (changed) K5.AMBER else K5.INK, 800), ui.lp(w = ui.WRAP))
    q.addView(v5.text(colli(got ?: item.asked), 11f, K5.GREY, 500), ui.lp(w = ui.WRAP))
    row.addView(q, ui.lp(w = ui.WRAP, start = 12))
    ui.tap(row, 0) { openItem(item.ean) }
    return row
}
