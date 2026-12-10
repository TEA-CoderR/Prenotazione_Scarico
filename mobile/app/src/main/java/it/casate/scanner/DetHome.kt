package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** «1g 22h» / «5h 10m» / «12m»: the time left, short (design: big number on the cards). */
internal fun MainActivity.leftShort(deadline: Long): String {
    val left = (deadline - System.currentTimeMillis()) / 60_000
    if (left <= 0) return "chiusa"
    val d = left / (60 * 24)
    val h = (left / 60) % 24
    val m = left % 60
    return when { d > 0 -> "${d}g ${h}h"; h > 0 -> "${h}h ${m}m"; else -> "${m}m" }
}

/** One tappable row of the new look: coloured square icon, title, line under it, chevron. */
internal fun MainActivity.navRow(icon: Icons.Spec, fg: Int, fill: Int, title: String, sub: String, subFg: Int = C.MUTED,
                                 line: Int = C.LINE, onClick: () -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 18, line)
    r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    r.addView(ui.iconBadge(icon, fill, fg, 44, 22, 2.2f), ui.fixed(44, 44))
    val t = ui.col()
    t.addView(ui.text(title, 15f, C.INK, ui.bold).lines(2))
    if (sub.isNotEmpty()) t.addView(ui.text(sub, 13f, subFg).lines(2), ui.lp(top = 2))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
    ui.tap(r, 18) { onClick() }
    return r
}

/** Round white back button of the module pages. */
internal fun MainActivity.roundBack(desc: String = "Indietro", onClick: () -> Unit): View {
    val b = ui.icon(Icons.BACK, C.INK, 40, 2.2f).apply {
        setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
        background = ui.bg(C.CARD, 20, C.LINE)
        contentDescription = desc
    }
    ui.tap(b, 20) { onClick() }
    return b
}

/**
 * DETERSIVI module home (design «DETERSIVI»): this week's list on the dark card (time left, articles, boxes,
 * to count, «Continua la lista»), what to look at before sending, the VOLANTINO and the past orders.
 * The yellow key scans from here as everywhere (the item card opens over the page).
 */
internal fun MainActivity.detHome(): View {
    searchExit = null
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(NAV_RAISE + 24 + 48))     // the last row clear of the search button

    // back · module name · catalog / menu
    val top = ui.row()
    top.addView(roundBack("Oggi") { go(MainActivity.Tab.HOME) }, ui.fixed(40, 40))
    top.addView(ui.iconBadge(Icons.BOTTLE, C.BLUE_SOFT, C.BLUE_INK, 28, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)).apply { marginStart = ui.dp(10) })
    top.addView(ui.text("DETERSIVI", 12f, C.BLUE_INK, ui.bold).apply { letterSpacing = 0.08f }.oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
    val waiting = list.pending.size
    val pill = ui.pill(when {
        offline && waiting > 0 -> "Offline · $waiting da inviare"
        offline -> "Offline"
        catalog != null -> "Catalogo " + catalogDate()
        else -> "Senza catalogo"
    }, if (offline || catalog == null) C.AMBER_INK else C.MUTED, C.CARD)
    pill.contentDescription = "Menu dello scanner"
    ui.tap(pill, 999) { menu() }
    top.addView(pill, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
    body.addView(top)
    body.addView(ui.text("DETERSIVI", 30f, C.INK, ui.bold).apply { letterSpacing = -0.02f }, ui.lp(top = 16))

    flash?.let { msg ->
        flash = null
        val b = ui.row()
        b.background = ui.bg(C.GREEN_SOFT, 14)
        b.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
        b.addView(ui.icon(Icons.CHECK, C.GREEN_INK, 18, 2.6f))
        b.addView(ui.text(msg, 14f, C.GREEN_INK, ui.bold).lines(2), ui.lp(w = 0, weight = 1f, start = 10))
        ui.tap(b, 14) { go(MainActivity.Tab.LIST) }
        body.addView(b, ui.lp(top = 12))
    }
    update?.let { u ->
        body.addView(navRow(Icons.REFRESH, C.BLUE_INK, C.BLUE_SOFT, "Nuova versione dell'app · ${u.versionName}",
            "Un minuto · lista e collegamento restano", line = 0xFFC6D5FF.toInt()) { startUpdate(u) }, ui.lp(top = 12))
    }

    // the dark card: this week's list
    val v = list.server
    val card = ui.col()
    card.background = ui.bg(C.NAVY, 24)
    card.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18))
    val r1 = ui.row()
    r1.addView(ui.text("LISTA" + (v?.week?.let { " " + weekNo(it).uppercase() } ?: ""), 11f, C.ON_NAVY_MUTED, ui.bold).apply { letterSpacing = 0.08f }.oneLine(),
        ui.lp(w = 0, weight = 1f))
    if (v != null) r1.addView(ui.text("chiude " + shortDay(v.deadline), 12f, C.YELLOW, ui.medium).apply {
        background = ui.bg(0xFF2A2410.toInt(), 999); setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
    })
    card.addView(r1)
    val sent = list.submitted && !list.changedSinceSubmit
    val big = ui.row(Gravity.BOTTOM)
    when {
        v == null -> big.addView(ui.text("Lista non ancora scaricata", 22f, Color.WHITE, ui.bold))
        sent -> {
            big.addView(ui.text("Inviata", 40f, Color.WHITE, ui.bold).apply { letterSpacing = -0.03f; includeFontPadding = false })
            big.addView(ui.text(dayTime(v.list!!.submittedAt), 13f, C.ON_NAVY_MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8, bottom = 4))
        }
        else -> {
            big.addView(ui.text(leftShort(v.deadline), 44f, Color.WHITE, ui.bold).apply { letterSpacing = -0.03f; includeFontPadding = false })
            big.addView(ui.text("alla chiusura", 13f, C.ON_NAVY_MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8, bottom = 5))
        }
    }
    card.addView(big, ui.lp(top = 14))
    // bar: in the list / to look at / not in Griglia (urgent)
    val nCheck = checks().size
    val nCount = toCount.size
    val urgent = list.urgent
    val ok = (list.ordered.size - urgent).coerceAtLeast(0)
    val bar = ui.row()
    fun seg(n: Int, color: Int) { if (n > 0) bar.addView(View(this).apply { background = ui.bg(color, 3) }, ui.lp(w = 0, h = ui.dp(6), weight = n.toFloat(), start = if (bar.childCount == 0) 0 else 4)) }
    seg(ok, C.GREEN); seg(nCheck + nCount, C.YELLOW); seg(urgent, C.BLUE)
    if (bar.childCount == 0) bar.addView(View(this).apply { background = ui.bg(C.NAVY_LINE, 3) }, ui.lp(w = 0, h = ui.dp(6), weight = 1f))
    card.addView(bar, ui.lp(h = ui.dp(6), top = 16))
    val stats = ui.row()
    fun stat(value: String, label: String, color: Int = Color.WHITE) {
        val c = ui.col()
        c.addView(ui.text(value, 20f, color, ui.bold))
        c.addView(ui.text(label, 12f, C.ON_NAVY_MUTED).oneLine(), ui.lp(top = 1))
        stats.addView(c, ui.lp(w = 0, weight = 1f))
    }
    stat("${list.ordered.size}", "articoli")
    stat("${list.boxes}", "colli")
    stat("$nCount", "da contare", if (nCount > 0) C.YELLOW else Color.WHITE)
    card.addView(stats, ui.lp(top = 12))
    val cta = ui.row(Gravity.CENTER)
    cta.background = ui.bg(Color.WHITE, 14)
    cta.addView(ui.text(when { sent -> "Vedi la lista inviata"; list.submitted -> "Rivedi e invia di nuovo"; list.ordered.isEmpty() -> "Apri la lista"; else -> "Continua la lista" },
        15f, C.INK, ui.bold).oneLine())
    cta.addView(ui.icon(Icons.ARROW, C.INK, 18, 2.4f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(8) })
    ui.tap(cta, 14) { go(MainActivity.Tab.LIST) }
    card.addView(cta, ui.lp(h = ui.dp(48), top = 16))
    if (list.ordered.isEmpty() && !sent && catalog != null) card.addView(ui.text("Premi il tasto giallo e inquadra un codice per iniziare", 12f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
    if (catalog == null) {
        card.addView(ui.text("Catalogo non ancora scaricato · collegati al Wi-Fi", 12f, C.YELLOW).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
        ui.tap(card, 24, true) { refreshCatalog(true) }
    }
    body.addView(card, ui.lp(top = 14))

    // before sending
    val todo = ui.col()
    val cks = checks()
    val notOrderable = cks.filter { it.level == 2 }
    val much = cks.filter { it.level == 0 }
    val coming = cks.filter { it.level == 1 }
    fun names(c: List<MainActivity.Check>) = c.take(2).joinToString(" · ") { it.line.name } + (if (c.size > 2) " · …" else "")
    fun add(v: View) = todo.addView(v, ui.lp(top = if (todo.childCount == 0) 0 else 8))
    if (notOrderable.isNotEmpty()) add(navRow(Icons.EXCL, C.RED_INK, C.RED_SOFT,
        if (notOrderable.size == 1) "1 non più ordinabile" else "${notOrderable.size} non più ordinabili", names(notOrderable)) { go(MainActivity.Tab.TASKS) })
    if (much.isNotEmpty()) add(navRow(Icons.EXCL, C.RED_INK, C.RED_SOFT,
        if (much.size == 1) "1 con tanta scorta" else "${much.size} con tanta scorta", much.first().line.name + " · " + much.first().text) { go(MainActivity.Tab.TASKS) })
    if (coming.isNotEmpty()) add(navRow(Icons.TRUCK, C.BLUE_INK, C.BLUE_SOFT,
        if (coming.size == 1) "1 già in arrivo" else "${coming.size} già in arrivo", names(coming)) { go(MainActivity.Tab.TASKS) })
    if (nCount > 0) add(navRow(Icons.HASH, C.AMBER_INK, 0xFFFFF3D6.toInt(),
        "Conta $nCount " + (if (nCount == 1) "articolo" else "articoli"), "Giacenza da verificare") { go(MainActivity.Tab.TASKS) })
    val back = backInStock()
    if (back.isNotEmpty()) add(navRow(Icons.REFRESH, C.GREEN_INK, C.GREEN_SOFT,
        if (back.size == 1) "1 di nuovo disponibile" else "${back.size} di nuovo disponibili", "Li avevi chiesti: ora si possono ordinare") { go(MainActivity.Tab.TASKS) })
    val vol = catalog?.volantino
    if (vol != null && !sent) {
        val c = Volantino.counts(volRows())
        val n = c[Volantino.Filter.TODO] ?: 0
        if (n > 0) add(navRow(Icons.TAG, C.VIOLET_INK, 0xFFF1E8FD.toInt(), "Volantino ${Volantino.dm(vol.start)}: $n da preparare", "Aggiungili con un tocco") { go(MainActivity.Tab.VOLANTINO) })
    }
    if (todo.childCount > 0) {
        body.addView(sectionHead("Prima di inviare", if (todo.childCount == 1) "1 cosa" else "${todo.childCount} cose"), ui.lp(top = 24))
        body.addView(todo, ui.lp(top = 10))
    }

    // also here
    body.addView(sectionHead("Anche qui", ""), ui.lp(top = 24))
    val more = ui.col()
    if (vol != null) {
        val d = Volantino.daysTo(vol.start, java.time.LocalDate.now())
        val e = Volantino.daysTo(vol.end, java.time.LocalDate.now())
        val whenTxt = when { d == null -> ""; d > 1L -> "parte tra $d giorni"; d == 1L -> "parte domani"; d == 0L -> "parte oggi"; e != null && e >= 0L -> "in corso · fino al ${Volantino.dm(vol.end)}"; else -> "finito" }
        more.addView(navRow(Icons.LEAFLET, C.BLUE_INK, C.BLUE_SOFT, "Volantino ${Volantino.dm(vol.start)} – ${Volantino.dm(vol.end)}",
            listOf("${vol.items} articoli", whenTxt).filter { it.isNotEmpty() }.joinToString(" · ")) { go(MainActivity.Tab.VOLANTINO) })
    } else more.addView(navRow(Icons.LEAFLET, C.MUTED, 0xFFF1F4F8.toInt(), "Prossimo volantino", "L'ufficio non l'ha ancora caricato") { go(MainActivity.Tab.VOLANTINO) })
    val prev = list.server?.previous
    val w = prev?.let { History.week(it) }
    val hsub = when {
        w == null || w.items.isEmpty() -> "Cosa ha ordinato l'ufficio, settimana per settimana"
        w.list.feedback == null -> weekNo(w.list.week) + " · " + w.state.lowercase()
        else -> listOfNotNull(weekNo(w.list.week), "${w.ordered} su ${w.items.size} ordinati",
            w.notOrdered.takeIf { it > 0 }?.let { "$it non ordinati" }).joinToString(" · ")
    }
    more.addView(navRow(Icons.CLOCK, C.BLUE_INK, C.BLUE_SOFT, "Ordini passati", hsub) { openHistory() }, ui.lp(top = 8))
    body.addView(more, ui.lp(top = 10))
    // search the DETERSIVI catalog (2026-12-10, the store: a round button like on the lists, a field takes too much room)
    val stage = FrameLayout(this)
    stage.addView(ScrollView(this).keep("det").apply { isFillViewport = true; addView(body) },
        FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    stage.addView(searchButton("Cerca nei DETERSIVI") { showSearchPage(detOnly = true) },
        FrameLayout.LayoutParams(ui.dp(Finder.SIZE), ui.dp(Finder.SIZE), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, ui.dp(Finder.MARGIN), ui.dp(Finder.MARGIN))
        })
    return stage
}

/** The round search button of the pages (white, magnifier), like the one of the lists. */
internal fun MainActivity.searchButton(desc: String, onClick: () -> Unit): View {
    val f = FrameLayout(this)
    f.background = ui.bg(C.CARD, 999, C.LINE2)
    f.elevation = ui.dpf(6f)
    f.contentDescription = desc
    f.addView(ui.icon(Icons.SEARCH, C.INK, 20, 2.2f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
    return ui.tap(f, 999) { onClick() }
}

/** Section title with a muted count on the right (design: «Prima di inviare · 3 cose»). */
internal fun MainActivity.sectionHead(title: String, right: String): View {
    val r = ui.row(Gravity.BOTTOM)
    r.setPadding(ui.dp(2), 0, ui.dp(2), 0)
    r.addView(ui.text(title, 18f, C.INK, ui.bold), ui.lp(w = 0, weight = 1f))
    if (right.isNotEmpty()) r.addView(ui.text(right, 13f, C.MUTED))
    return r
}

/** Top of the DETERSIVI pages: back · DETERSIVI, then Lista / Volantino / Storico (0 · 1 · 2). */
internal fun MainActivity.detTabs(on: Int): View {
    val c = ui.col()
    c.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), 0)
    val top = ui.row()
    top.addView(roundBack("DETERSIVI") { go(MainActivity.Tab.SCAN) }, ui.fixed(40, 40))
    top.addView(ui.iconBadge(Icons.BOTTLE, C.BLUE_SOFT, C.BLUE_INK, 28, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)).apply { marginStart = ui.dp(10) })
    top.addView(ui.text("DETERSIVI", 12f, C.BLUE_INK, ui.bold).apply { letterSpacing = 0.08f }.oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
    c.addView(top)
    val seg = ui.row()
    seg.background = ui.bg(0xFFE9ECF2.toInt(), 14)
    seg.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
    for ((i, label) in listOf("Lista", "Volantino", "Storico").withIndex()) {
        val t = ui.text(label, 14f, if (i == on) C.INK else C.MUTED, if (i == on) ui.bold else ui.medium).apply {
            gravity = Gravity.CENTER
            if (i == on) { background = ui.bg(C.CARD, 11); elevation = ui.dpf(1f) }
        }
        if (i != on) ui.tap(t, 11) { when (i) { 0 -> go(MainActivity.Tab.LIST); 1 -> go(MainActivity.Tab.VOLANTINO); else -> openHistory() } }
        seg.addView(t, ui.lp(w = 0, h = ui.dp(38), weight = 1f))
    }
    c.addView(seg, ui.lp(top = 14))
    return c
}
