package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * DETERSIVI in the look of 2026-12-27: the module page (time left, numbers, what to look at), this week's list, «Invia la
 * lista», «Da fare» and the product search. What they do is unchanged.
 */
internal const val VIOLET5 = 0xFF6D28D9.toInt()
internal const val ORANGE5 = 0xFFC2410C.toInt()

/** «Lista sett. 52» */
private fun MainActivity.listTitle(): String = "Lista " + (list.server?.week?.let { weekNo(it).lowercase() } ?: "")

/** Numbers side by side in a card, a thin line between them. */
internal fun MainActivity.numbers5(items: List<Triple<String, String, Int>>, size: Float = 22f, label: Float = 12.5f, gap: Int = 14): LinearLayout {
    val r = ui.row()
    items.forEachIndexed { k, (n, t, color) ->
        if (k > 0) r.addView(View(this).apply { setBackgroundColor(K5.DIV) }, LinearLayout.LayoutParams(ui.dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
        val c = ui.col()
        c.addView(v5.text(n, size, color, 800).oneLine())
        c.addView(v5.text(t, label, K5.GREY, 500).oneLine())
        r.addView(c, ui.lp(w = 0, weight = 1f, start = if (k > 0) gap else 0))
    }
    return r
}

/** Grey card, 24 round. */
internal fun MainActivity.box5(radius: Int = 24, pad: Int = 18): LinearLayout = ui.col().apply { background = ui.bg(K5.CARD, radius); setPadding(ui.dp(pad), ui.dp(pad), ui.dp(pad), ui.dp(pad)) }

/** «Acquisti» + the big title of its two pages + Detersivi | Altri fornitori. */
internal fun MainActivity.buyHead(onDet: Boolean): View {
    val c = ui.col()
    val h = ui.row(Gravity.BOTTOM)
    h.setPadding(ui.dp(20), ui.dp(14), ui.dp(10), 0)
    val t = ui.col()
    t.addView(v5.text("Acquisti", 14f, K5.GREY, 500))
    t.addView(v5.big(if (onDet) "Detersivi" else "Altri fornitori"))
    h.addView(t, ui.lp(w = 0, weight = 1f))
    if (onDet) h.addView(v5.ib(I5.SEARCH, "Cerca nei DETERSIVI", 24) { showSearchPage(detOnly = true) })
    c.addView(h)
    c.addView(v5.seg(listOf("Detersivi", "Altri fornitori"), if (onDet) 0 else 1) { go(if (it == 0) MainActivity.Tab.SCAN else MainActivity.Tab.SUPPLIERS) },
        ui.lp(top = 16, start = 16).apply { marginEnd = ui.dp(16) })
    return c
}

// ---------------------------------------------------------------- the module page
/** This week's list (time left, articles, boxes, to count), what to look at before sending, the VOLANTINO, the past orders. */
internal fun MainActivity.detHome(): View {
    searchExit = null
    val body = ui.col()
    body.addView(buyHead(onDet = true))
    val waiting = list.pending.size
    if (offline || catalog == null) body.addView(v5.text(when {
        offline && waiting > 0 -> "Offline · $waiting da inviare"
        offline -> "Offline"
        else -> "Senza catalogo"
    }, 13f, K5.AMBER, 600), ui.lp(top = 12, start = 20))
    flash?.let { msg ->
        flash = null
        val b = v5.grp()
        b.addView(v5.row(v5.icon(I5.CHECK, 22, K5.GREEN, 2.6f), msg, size = 15f, titleLines = 2) { go(MainActivity.Tab.LIST) })
        body.addView(b, v5.grpLp(12))
    }

    val v = list.server
    val sent = list.submitted && !list.changedSinceSubmit
    val card = box5()
    val r1 = ui.row()
    r1.addView(v5.text(listTitle(), 17f, K5.INK, 700).oneLine(), ui.lp(w = 0, weight = 1f))
    if (v != null) r1.addView(v5.text("chiude " + shortDay(v.deadline), 13f, K5.AMBER, 600))
    card.addView(r1)
    val big = ui.row(Gravity.BOTTOM)
    fun line(a: String, b: String?, color: Int = K5.INK) {
        big.isBaselineAligned = true
        big.gravity = Gravity.NO_GRAVITY
        big.addView(v5.text(a, 44f, color, 800, -0.03f).apply { includeFontPadding = false }.oneLine())
        if (b != null) big.addView(v5.text(b, 14f, K5.GREY, 500), ui.lp(w = ui.WRAP, start = 8))
    }
    when {
        v == null -> big.addView(v5.text("Lista non ancora scaricata", 22f, K5.INK, 800))
        sent -> line("Inviata", dayTime(v.list!!.submittedAt), K5.GREEN)
        else -> shortLeft((v.deadline - System.currentTimeMillis())).let { line(it, if (it == "chiusa") null else "alla chiusura") }
    }
    card.addView(big, ui.lp(top = 8))
    val nCount = toCount.size
    card.addView(numbers5(listOf(Triple("${list.ordered.size}", "articoli", K5.INK), Triple("${list.boxes}", "colli", K5.INK),
        Triple("$nCount", "da contare", if (nCount > 0) K5.AMBER else K5.INK))), ui.lp(top = 14))
    val cta = v5.btn(when { sent -> "Vedi la lista inviata"; list.submitted -> "Rivedi e invia di nuovo"; list.ordered.isEmpty() -> "Apri la lista"; else -> "Continua la lista" }) { go(MainActivity.Tab.LIST) }
    cta.addView(v5.icon(I5.CHEV, 18, Color.WHITE, 2.4f), ui.fixed(18, 18, 8))
    card.addView(cta, ui.lp(h = ui.dp(52), top = 18))
    if (list.ordered.isEmpty() && !sent && catalog != null) card.addView(v5.text("Premi il tasto giallo e inquadra un codice per iniziare", 12.5f, K5.GREY, 500).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
    if (catalog == null) {
        card.addView(v5.text("Catalogo non ancora scaricato · collegati al Wi-Fi", 12.5f, K5.AMBER, 600).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
        ui.tap(card, 24, true) { refreshCatalog(true) }
    }
    body.addView(card, v5.grpLp(16))

    // before sending
    val todo = v5.grp()
    fun add(icon: Icons.Spec, color: Int, title: String, sub: String, to: MainActivity.Tab = MainActivity.Tab.TASKS) =
        todo.addView(v5.row(v5.icon(icon, 24, color), title, sub, size = 15f) { go(to) })
    val cks = checks()
    fun names(c: List<MainActivity.Check>) = c.take(2).joinToString(" · ") { it.line.name } + (if (c.size > 2) " · …" else "")
    fun many(n: Int, one: String, more: String) = if (n == 1) "1 $one" else "$n $more"
    cks.filter { it.level == 2 }.let { if (it.isNotEmpty()) add(I5.X, K5.RED, many(it.size, "non più ordinabile", "non più ordinabili"), names(it)) }
    cks.filter { it.level == 0 }.let { if (it.isNotEmpty()) add(I5.BOX, K5.RED, "${it.size} con tanta scorta", it.first().line.name + " · " + it.first().text) }
    cks.filter { it.level == 1 }.let { if (it.isNotEmpty()) add(I5.TRUCK, K5.AMBER, "${it.size} già in arrivo", names(it)) }
    if (nCount > 0) add(I5.EDIT, K5.AMBER, "Conta $nCount " + (if (nCount == 1) "articolo" else "articoli"), "Giacenza da verificare")
    backInStock().let { if (it.isNotEmpty()) add(I5.CHECK, K5.GREEN, many(it.size, "di nuovo disponibile", "di nuovo disponibili"), "Li avevi chiesti: ora si possono ordinare") }
    val vol = catalog?.volantino
    if (vol != null && !sent) {
        val n = Volantino.counts(volRows())[Volantino.Filter.TODO] ?: 0
        if (n > 0) add(I5.CAL, VIOLET5, "Volantino ${Volantino.dm(vol.start)}: $n da preparare", "Aggiungili con un tocco", MainActivity.Tab.VOLANTINO)
    }
    if (todo.childCount > 0) {
        body.addView(v5.sec("Prima di inviare", "${todo.childCount}"))
        body.addView(todo, v5.grpLp())
    }

    body.addView(v5.sec("Anche qui"))
    val more = v5.grp()
    if (vol != null) {
        val d = Volantino.daysTo(vol.start, LocalDate.now())
        val e = Volantino.daysTo(vol.end, LocalDate.now())
        val whenTxt = when { d == null -> ""; d > 1L -> "parte tra $d giorni"; d == 1L -> "parte domani"; d == 0L -> "parte oggi"; e != null && e >= 0L -> "fino al ${Volantino.dm(vol.end)}"; else -> "finito" }
        more.addView(v5.row(v5.icon(I5.CAL, 24), "Volantino ${Volantino.dm(vol.start)} – ${Volantino.dm(vol.end)}",
            listOf("${vol.items} articoli", whenTxt).filter { it.isNotEmpty() }.joinToString(" · "), size = 15f) { go(MainActivity.Tab.VOLANTINO) })
    } else more.addView(v5.row(v5.icon(I5.CAL, 24, K5.FAINT), "Prossimo volantino", "L'ufficio non l'ha ancora caricato", size = 15f) { go(MainActivity.Tab.VOLANTINO) })
    val w = list.server?.previous?.let { History.week(it) }
    val hsub = when {
        w == null || w.items.isEmpty() -> "Cosa ha ordinato l'ufficio, settimana per settimana"
        w.list.feedback == null -> weekNo(w.list.week) + " · " + w.state.lowercase()
        else -> listOfNotNull(weekNo(w.list.week), "${w.ordered} su ${w.items.size} ordinati", w.notOrdered.takeIf { it > 0 }?.let { "$it non ordinati" }).joinToString(" · ")
    }
    more.addView(v5.row(v5.icon(I5.CLOCK, 24), "Ordini passati", hsub, size = 15f) { openHistory() })
    body.addView(more, v5.grpLp())
    return v5.page(null, body, keep = "det", wrap = { PullFrame(this, it) { pullRefresh() } })
}

// ---------------------------------------------------------------- the list
private val folded = HashSet<Sections.Kind>()
private var foldLoaded = false

/** «Lista»: search on top, «Da controllare» first, then Griglia, Non in Griglia, Sostituti, Avvisi (tap a title = fold). */
internal fun MainActivity.listTab(): View {
    if (!foldLoaded) {
        foldLoaded = true
        api.listFolded.split(',').mapNotNull { k -> Sections.Kind.values().firstOrNull { it.name == k } }.let(folded::addAll)
        if (api.listFolded.isEmpty()) folded.add(Sections.Kind.REMIND)
    }
    val v = list.server
    val sent = list.submitted && !list.changedSinceSubmit
    val find = Finder(this, "list").also { finder = it }
    val head = ui.col()
    head.addView(v5.hdr(listTitle()) { go(MainActivity.Tab.SCAN) })
    val sub = listOfNotNull(v?.let { "chiude " + shortDay(it.deadline) }, "${list.ordered.size} articoli", "${list.boxes} colli",
        if (list.urgent > 0) "${list.urgent} non in Griglia" else null).joinToString(" · ")
    head.addView(v5.text(sub, 14f, K5.MUT, 400).lines(2), ui.lp(start = 20).apply { marginEnd = ui.dp(20) })
    if (toCount.size > 0 && !sent) head.addView(v5.pill("${toCount.size} da contare", K5.AMBER, K5.CARD, 32) { go(MainActivity.Tab.TASKS) },
        LinearLayout.LayoutParams(ui.WRAP, ui.dp(32)).apply { marginStart = ui.dp(16); topMargin = ui.dp(10) })
    head.addView(v5.chips(listOf("Lista", "Volantino", "Storico"), 0) { if (it == 1) go(MainActivity.Tab.VOLANTINO) else if (it == 2) openHistory() })
    head.addView(find.topField("Cerca nella lista"), ui.lp(h = ui.dp(46), top = 12, start = 16).apply { marginEnd = ui.dp(16) })

    val body = ui.col()
    val warn = checks().associateBy { it.line.ean }
    val groups = Sections.group(list.lines(), warn.keys)
    if (groups.isEmpty()) {
        val e = v5.empty("La lista è vuota\n" + if (v == null) "Lista non ancora scaricata · serve il Wi-Fi" else "Premi il tasto giallo e inquadra gli articoli da ordinare")
        body.addView(e)
    }
    for ((k, lines) in groups) {
        val check = k == Sections.Kind.CHECK
        val sec = ui.col()
        val boxes = lines.sumOf { it.boxes }
        val closed = k in folded
        val h = v5.sec(k.title, "${lines.size}" + (if (boxes > 0) " · $boxes ${colli(boxes)}" else "") + (if (closed) "  ›" else "")) as LinearLayout
        if (check) (h.getChildAt(0) as android.widget.TextView).setTextColor(K5.AMBER)
        h.contentDescription = k.title
        ui.tap(h, 8) {
            if (!folded.remove(k)) folded.add(k)
            api.listFolded = folded.joinToString(",") { it.name }.ifEmpty { "-" }
            render()
        }
        sec.addView(h)
        val card = v5.grp()
        sec.addView(card, v5.grpLp())
        body.addView(find.group(sec))
        // a closed section is still searched: its lines show up only while searching
        for (l in lines) card.addView(find.row(lineRow(l, warn[l.ean]), l.name, l.ean, l.origName, l.origEan, l.reason, k.title, folded = closed))
        if (closed && find.query.isBlank()) card.visibility = View.GONE
        find.onFilter.let { old -> find.onFilter = { old?.invoke(); if (closed) card.visibility = if (find.query.isBlank()) View.GONE else View.VISIBLE } }
    }
    return v5.page(head, body, sendBar(sent), keep = "list", bottom = 30, wrap = { find.host(it) })
}

/** «Invia la lista (56 colli)»; orange in the last 3 hours; green once sent. null = nothing to send. */
private fun MainActivity.sendBar(sent: Boolean): View? {
    val v = list.server
    if (!sent && list.ordered.isEmpty()) return null
    val soon = v != null && Deadline.closingSoon(v.deadline, System.currentTimeMillis(), sent)
    val b = v5.btn(when {
        sent && v?.list?.status == "ordered" -> "Ordinata"
        sent -> "Inviata"
        list.submitted -> "Invia modifiche"
        else -> "Invia la lista"
    }, when { sent -> K5.GREEN; soon -> ORANGE5; else -> K5.BLUE }, if (sent) I5.CHECK else I5.SEND) {
        if (sent) toast(if (v?.list?.status == "ordered") "L'ufficio ha già ordinato questa lista" else "Lista inviata " + dayTime(v!!.list!!.submittedAt))
        else showSend()
    }
    if (!sent) b.addView(v5.text(if (soon) "chiude tra " + Deadline.left(v!!.deadline, System.currentTimeMillis()) else "${list.boxes} ${colli(list.boxes)}", 13f, Color.WHITE, 700).oneLine().apply {
        background = ui.bg(0x38FFFFFF, 99); setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
    }, ui.lp(w = ui.WRAP, start = 8))
    return v5.dock(b)
}

/** One line: photo, name, barcode, what is special, − n + in place. Tap = its card. */
private fun MainActivity.lineRow(l: Line, warn: MainActivity.Check?): View {
    val r = ui.row()
    r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    r.addView(v5.photo(l.ean, l.name, 52))
    val c = ui.col()
    c.addView(v5.text(l.name.ifEmpty { l.ean }, 14.5f, K5.INK, 600, line = 1.1f).lines(3))
    val adv = if (l.kind == "griglia" || l.kind == "sub") Catalog.advise(catalog?.info(l.ean), packOf(l.ean)).boxes else null
    val big = adv != null && Feedbacks.overOrder(adv, l.boxes) && l.reason.isNullOrEmpty()
    val vol = catalog?.info(l.ean)?.vol
    val pk = packOf(l.ean)
    val (sub, color) = when {
        big -> "Insolito: consigliati $adv ${colli(adv!!)}" to K5.RED
        warn != null -> warn.text to K5.AMBER
        l.kind == "sub" -> ("Al posto di " + (l.origName ?: l.origEan ?: "")) to K5.BLUE
        l.kind == "urgent" -> ("Non in Griglia · " + (l.reason ?: "")) to ORANGE5
        l.kind == "remind" -> "Avvisami quando torna" to K5.AMBER
        !l.reason.isNullOrEmpty() -> ("Motivo · " + l.reason) to K5.GREY
        vol?.price != null && catalog?.volantino != null -> ("Volantino " + eur(vol.price) + " · dal " + Volantino.dm(catalog!!.volantino!!.start)) to VIOLET5
        else -> null to K5.GREY
    }
    if (l.ean.isNotEmpty()) c.addView(v5.mono(l.ean, 11.5f, 0xFFA0A6B1.toInt()), ui.lp(top = 2))
    if (sub != null) c.addView(v5.text(sub, 12f, color, 500).lines(2), ui.lp(top = 2))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    ui.tap(r, 0) { openItem(l.origEan ?: l.ean) }
    if (l.kind == "remind") {
        r.addView(v5.ib(I5.X, "Togli", 18, K5.FAINT) { removeLine(l.ean); render() })
        return r
    }
    var nb = l.boxes
    val pcs = v5.text("", 11f, K5.GREY, 500).apply { gravity = Gravity.CENTER }.oneLine()
    fun pieces() { pcs.text = pk?.let { "${n(it)} pz/collo · ${n(it * nb)} pz" } ?: "$nb ${colli(nb)}" }
    pieces()
    val st = v5.stepper(nb, onDone = {
        if (nb == l.boxes) return@stepper
        if (nb <= 0) v5.ask("Togliere dalla lista?", l.name, "Togli", K5.RED, onCancel = { render() }) { removeLine(l.ean); render() }
        else change(l.copy(boxes = nb, updatedBy = api.deviceName, updatedAt = System.currentTimeMillis()))
    }) { nb = it; pieces() }
    val right = ui.col()
    right.gravity = Gravity.CENTER_HORIZONTAL
    right.addView(st, ui.lp(w = ui.WRAP))
    right.addView(pcs, ui.lp(w = ui.WRAP, top = 4))
    r.addView(right, ui.lp(w = ui.WRAP, start = 10))
    return r
}

// ---------------------------------------------------------------- send
/** Lines whose unusual quantity the store confirmed on «Pronta da inviare?» (this week, this scanner). */
private val confirmedBig = HashSet<String>()

/** «Pronta da inviare?»: numbers, unusual quantities to answer first (they block), the rest only shown, then send. */
internal fun MainActivity.showSend() {
    val v = list.server
    val body = ui.col()
    body.addView(v5.text(if (list.submitted) "Inviare le modifiche?" else "Pronta da inviare?", 28f, K5.INK, 800, -0.02f), ui.lp(top = 2, start = 20))
    val lines = list.ordered
    val vol = catalog?.let { c -> lines.count { c.info(it.ean)?.vol != null } } ?: 0
    val card = box5(24, 16)
    card.addView(numbers5(listOfNotNull(Triple("${lines.size}", "articoli", K5.INK), Triple("${list.boxes}", "colli", K5.INK), if (vol > 0) Triple("$vol", "in volantino", K5.INK) else null), 24f))
    body.addView(card, v5.grpLp(14))

    val big = lines.filter { l ->
        (l.kind == "griglia" || l.kind == "sub") && l.reason.isNullOrEmpty() && l.ean !in confirmedBig &&
            Feedbacks.overOrder(Catalog.advise(catalog?.info(l.ean), packOf(l.ean)).boxes, l.boxes)
    }
    val items = ui.col()
    for (l in big) {
        val adv = Catalog.advise(catalog?.info(l.ean), packOf(l.ean))
        val b = adv.boxes ?: 0
        val c = box5(24, 16)
        val r = ui.row(Gravity.TOP)
        r.addView(v5.photo(l.ean, l.name, 48))
        val t = ui.col()
        t.addView(v5.text(l.name, 15f, K5.INK, 700).lines(2))
        t.addView(v5.text("${l.boxes} ${colli(l.boxes)} · molto più del solito", 15f, K5.RED, 700).lines(2), ui.lp(top = 2))
        t.addView(v5.text("Il sistema ne consiglia $b · " + adv.reason, 13.5f, K5.MUT, 400).lines(3), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        c.addView(r)
        val bt = ui.row()
        bt.addView(v5.btn("Metti $b ${colli(b)}", h = 46, size = 15f) {
            change(l.copy(boxes = b, updatedBy = api.deviceName, updatedAt = System.currentTimeMillis())); showSend()
        }, ui.lp(w = 0, h = ui.dp(46), weight = 1f))
        bt.addView(v5.btn("Sì, servono ${l.boxes}", Color.WHITE, h = 46, size = 15f) { confirmedBig.add(l.ean); showSend() }, ui.lp(w = 0, h = ui.dp(46), weight = 1f, start = 8))
        c.addView(bt, ui.lp(top = 14))
        items.addView(c, v5.grpLp(if (items.childCount == 0) 0 else 10))
    }
    val g = v5.grp()
    fun add(icon: Icons.Spec, color: Int, t: String, s: String, on: () -> Unit) = g.addView(v5.row(v5.icon(icon, 24, color), t, s, size = 15f, onClick = on))
    if (toCount.size > 0) add(I5.EDIT, K5.AMBER, "${toCount.size} " + (if (toCount.size == 1) "articolo" else "articoli") + " da contare", "Si può inviare lo stesso") { go(MainActivity.Tab.TASKS) }
    val urgent = lines.filter { it.kind == "urgent" }
    if (urgent.isNotEmpty()) add(I5.DROP, K5.AMBER, if (urgent.size == 1) "1 urgenza fuori Griglia" else "${urgent.size} urgenze fuori Griglia",
        urgent.take(2).joinToString(" · ") { it.name } + " · decide l'ufficio") { go(MainActivity.Tab.LIST) }
    for (k in checks().filter { it.level != 0 || it.line.ean !in big.map { b -> b.ean } })
        add(if (k.level == 1) I5.TRUCK else if (k.level == 2) I5.X else I5.BOX, if (k.level == 2) K5.RED else K5.AMBER, k.line.name, k.text) { openItem(k.line.origEan ?: k.line.ean) }
    if (g.childCount > 0) items.addView(g, v5.grpLp(if (items.childCount == 0) 0 else 10))
    if (items.childCount > 0) {
        val h = v5.sec("Da guardare prima", if (big.isNotEmpty()) "${big.size} da decidere" else null) as LinearLayout
        (h.getChildAt(1) as? android.widget.TextView)?.setTextColor(K5.RED)
        body.addView(h)
        body.addView(items)
    } else body.addView(v5.text("Niente da guardare: puoi inviare", 14.5f, K5.GREEN, 600), ui.lp(top = 22, start = 20))

    val blocked = big.isNotEmpty()
    val label = when {
        blocked -> "Prima decidi ${big.size} quantità"
        list.submitted -> "Invia le modifiche"
        else -> "Invia all'ufficio"
    }
    val send = v5.btn(label, if (blocked || lines.isEmpty()) K5.KEY else K5.BLUE, if (blocked) null else I5.SEND, enabled = !blocked && lines.isNotEmpty()) { confirmSend { showSent() } }
    v5.open(v5.page(v5.hdr("Invia la lista") { go(MainActivity.Tab.LIST) }, body, v5.dock(send, v5.text(
        if (v != null && !blocked) "Potrai cambiarla fino a " + shortDay(v.deadline) else "", 12.5f, K5.GREY, 500).apply { gravity = Gravity.CENTER; if (text.isEmpty()) visibility = View.GONE; layoutParams = ui.lp(top = 8) }))) { go(MainActivity.Tab.LIST) }
}

/** The big green check of a finished thing: title, a line, optional numbers, one button. */
internal fun MainActivity.done5(title: String, sub: String, button: String, extra: View? = null, foot: String? = null, back: () -> Unit) {
    val b = ui.col()
    b.gravity = Gravity.CENTER
    b.setPadding(ui.dp(30), 0, ui.dp(30), 0)
    val mark = FrameLayout(this)
    mark.background = ui.circle(K5.GREEN)
    mark.addView(v5.icon(I5.CHECK, 52, Color.WHITE, 2.8f), FrameLayout.LayoutParams(ui.dp(52), ui.dp(52), Gravity.CENTER))
    Motion.pop(mark, 120)
    b.addView(mark, LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)))
    b.addView(v5.text(title, 28f, K5.INK, 800).apply { gravity = Gravity.CENTER }, ui.lp(top = 20))
    b.addView(v5.text(sub, 16f, K5.MUT, 500, line = 1.3f).apply { gravity = Gravity.CENTER }, ui.lp(top = 6))
    if (extra != null) b.addView(extra, ui.lp(top = 24))
    if (foot != null) b.addView(v5.text(foot, 13f, K5.GREY, 500).apply { gravity = Gravity.CENTER }, ui.lp(top = 16))
    v5.open(v5.page(null, b, v5.dock(v5.btn(button) { back() }))) { back() }
}

/** «Lista inviata»: when the office got it and the numbers. */
internal fun MainActivity.showSent() {
    val v = list.server
    val at = v?.list?.submittedAt?.takeIf { it > 0 } ?: System.currentTimeMillis()
    val card = box5(24, 16)
    card.addView(numbers5(listOf(Triple("${list.ordered.size}", "articoli", K5.INK), Triple("${list.boxes}", "colli", K5.INK),
        Triple(api.counter.ifEmpty { api.deviceName.substringBefore(' ').ifEmpty { "—" } }, "inviata da", K5.INK)), 22f))
    beep(Kind.ORDER)
    done5("Lista inviata", "L'ufficio l'ha ricevuta alle " + Instant.ofEpochMilli(at).atZone(rome).format(DateTimeFormatter.ofPattern("HH:mm")) + ".\nLe risposte arrivano in «Ufficio».",
        "Torna a Oggi", card, v?.let { "Puoi ancora cambiarla fino a " + shortDay(it.deadline) }) { go(MainActivity.Tab.HOME) }
}

// ---------------------------------------------------------------- Da fare
/** Only what needs the store's hands: stock to count, lines to check, items back in stock, answers, reports, last week. */
internal fun MainActivity.tasksTab(): View {
    val n = todoCount()
    val body = ui.col()
    fun section(title: String, count: Int, color: Int, fill: (Grp) -> Unit) {
        body.addView(v5.sec(title, if (count > 0) "$count" else null, color, top = if (body.childCount == 0) 10 else 22))
        body.addView(v5.grp().also(fill), v5.grpLp())
    }
    fun item(c: Grp, ean: String, name: String, sub: String, color: Int, trail: View? = null, on: (() -> Unit)?) {
        val r = ui.row()
        r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        r.addView(v5.photo(ean, name, 44))
        val t = ui.col()
        t.addView(v5.text(name.ifEmpty { ean }, 14.5f, K5.INK, 600).lines(2))
        if (ean.isNotEmpty()) t.addView(v5.mono(ean, 11.5f, 0xFFA0A6B1.toInt()), ui.lp(top = 2))
        if (sub.isNotEmpty()) t.addView(v5.text(sub, 12.5f, color, 500).lines(3), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        if (trail != null) r.addView(trail, (trail.layoutParams as? LinearLayout.LayoutParams ?: ui.lp(w = ui.WRAP)).apply { marginStart = ui.dp(10) })
        if (on != null) ui.tap(r, 0) { on() }
        c.addView(r)
    }

    update?.let { u ->
        section("Aggiornamento app", 0, K5.MUT) { c ->
            c.addView(v5.row(v5.icon(I5.DROP_IN, 24, K5.BLUE), "Versione ${u.versionName}", "Un minuto · lista e collegamento restano",
                v5.pill("Aggiorna", Color.WHITE, K5.BLUE) { startUpdate(u) }, size = 15f))
        }
    }
    val items = toCount.all()
    if (items.isNotEmpty()) section("Da contare", items.size, K5.AMBER) { c ->
        for (it in items) {
            val sys = catalog?.info(it.ean)
            val trail = ui.row()
            trail.addView(v5.ib(I5.X, "Togli", 18, K5.FAINT) { toCount.remove(it.ean); saveToCount(); render() })
            if (sys != null) trail.addView(v5.pill("Conta", K5.BLUE) {
                showCount(it.ean, it.name, sys, after = { counted -> render(); toast("Segnalato: $counted pz") }, back = { render() })
            })
            item(c, it.ean, it.name, if (sys != null) "A sistema ${n(sys.stock)} pz" else "Dati del negozio non pubblicati", K5.GREY, trail, null)
        }
    }
    val chk = checks()
    if (chk.isNotEmpty()) section("Da controllare prima di inviare", chk.size, K5.AMBER) { c ->
        for (k in chk) item(c, k.line.ean, k.line.name, k.text, if (k.level == 2) K5.RED else K5.AMBER,
            v5.text("${k.line.boxes}", 16f, K5.INK, 800)) { openItem(k.line.origEan ?: k.line.ean) }
    }
    val back = backInStock()
    if (back.isNotEmpty()) section("Di nuovo disponibili", back.size, K5.GREEN) { c ->
        for (l in back) item(c, l.ean, l.name, "L'avevi chiesto: ora si può ordinare", K5.GREEN, v5.chev()) { openItem(l.ean) }
    }
    // requests: only what needs the store (to answer / to read)
    val allReqs = list.server?.requests.orEmpty()
    val reqs = Requests.page(allReqs, Requests.Filter.TODO).take(10)
    val nAll = Requests.counts(allReqs)[Requests.Filter.ALL] ?: 0
    if (nAll > 0) section("Richieste all'ufficio", reqs.size, K5.MUT) { c ->
        for (r in reqs) {
            val fg = if (r.status == "info" || r.answerKind == "use") K5.AMBER else if (r.answerKind == "no") K5.RED else K5.GREEN
            item(c, r.ean, r.name, if (r.answer.isNotEmpty()) r.answer else Requests.title(r), K5.INK, v5.text(Requests.chip(r).lowercase().replaceFirstChar { it.uppercase() }, 12.5f, fg, 600)) { openItem(r.ean) }
        }
        val waiting = Requests.counts(allReqs)[Requests.Filter.WAITING] ?: 0
        c.addView(v5.row(v5.icon(I5.CHAT, 24), "Tutte le richieste", "$nAll negli ultimi 90 giorni" + (if (waiting > 0) " · $waiting in attesa" else ""), size = 15f) {
            reqFilter = null; go(MainActivity.Tab.REQUESTS)
        })
    }
    val reps = list.server?.stockReports.orEmpty().sortedByDescending { it.createdAt }.take(12)
    if (reps.isNotEmpty()) section("Giacenze segnalate", reps.count { it.status == "open" }, K5.MUT) { c ->
        for (r in reps) {
            val (lbl, fg) = when (r.status) { "fixed" -> "Corretta" to K5.GREEN; "rejected" -> "Respinta" to K5.RED; else -> "In attesa" to K5.GREY }
            item(c, r.ean, r.name, "${n(r.systemQty)} → ${r.counted} pz · " + dayTime(r.createdAt) + (if (r.answer.isNotEmpty()) " · ${r.answer}" else ""), K5.GREY,
                v5.text(lbl, 12.5f, fg, 600)) { openItem(r.ean) }
        }
    }
    val prev = list.server?.previous
    if (prev != null && prev.lines.any { it.boxes > 0 }) section("Settimana scorsa · " + weekNo(prev.week), 0, K5.MUT) { c ->
        val s = Feedbacks.summary(prev)
        if (s == null) c.addView(v5.row(null, if (prev.receivedAt > 0) "L'ufficio acquisti la sta ordinando" else "In attesa dell'ufficio acquisti", size = 14.5f))
        else {
            c.addView(numbers5(listOf(Triple("${s.ordered}", "ordinati", K5.GREEN), Triple("${s.reduced}", "ridotti", K5.AMBER),
                Triple("${s.notOrdered}", "non ordinati", K5.RED), Triple("${s.substituted}", "sostituiti", K5.BLUE)), 20f, 12f, 8).apply { setPadding(ui.dp(16), ui.dp(14), ui.dp(10), ui.dp(14)) })
            val fb = prev.feedback!!
            for (l in prev.lines.filter { it.boxes > 0 }.filter { l -> (fb.boxes[l.ean] ?: l.boxes) < l.boxes || fb.notes.containsKey(l.ean) }.take(15)) {
                val got = fb.boxes[l.ean]
                item(c, l.ean, l.name, fb.notes[l.ean] ?: "Chiesti ${l.boxes}", K5.GREY,
                    v5.text("${l.boxes} → ${got ?: l.boxes}", 15f, if (got != null && got <= 0) K5.RED else K5.AMBER, 800)) { openItem(l.ean) }
            }
            for (d in fb.deliveries) c.addView(v5.row(v5.logo(d.first, 34), d.first, "Scarico ${d.second}", size = 14.5f))
        }
        c.addView(v5.row(null, "Tutti gli articoli della settimana", "Ordinati, sostituiti, non ordinati e perché", size = 15f) { openHistory(prev.week) })
    }
    if (body.childCount == 0) body.addView(v5.empty("Tutto fatto\nQui compare quello che serve contare o controllare"))
    return v5.page(v5.hdr("Da fare", if (n == 0) "Niente in sospeso" else "$n da fare") { go(MainActivity.Tab.SCAN) }, body, keep = "tasks", bottom = 30,
        wrap = { PullFrame(this, it) { pullRefresh() } })
}

// ---------------------------------------------------------------- search a product
/**
 * Search: the words looked for before and the products opened before; then the DETERSIVI (with «Ordinabile»…) and every
 * other product. The yellow key still scans from here.
 * detOnly = opened from DETERSIVI. pick = a page that wants the product itself («Nuovo trasferimento»): the product goes to
 * pick(ean, failed) instead of opening its card. back = the page underneath.
 */
internal fun MainActivity.showSearchPage(detOnly: Boolean = false, back: () -> Unit = { render() }, pick: ((String, () -> Unit) -> Unit)? = null) {
    val recent = RecentSearches(api.recentSearches)
    var typed: (String) -> Unit = {}
    val (box, field) = v5.search("Nome o codice a barre") { typed(it) }
    field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    field.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    fun leave() { hideKeyboard(field); back() }
    val head = ui.col()
    val top = ui.row()
    top.setPadding(ui.dp(8), ui.dp(4), ui.dp(12), ui.dp(4))
    top.addView(v5.ib(I5.BACK, "Indietro", 24) { leave() })
    top.addView(box, ui.lp(w = 0, h = ui.dp(46), weight = 1f, start = 4))
    head.addView(top)
    val chipBox = FrameLayout(this)
    head.addView(chipBox)
    val opening = v5.text("Apro l'articolo…", 13f, K5.GREY, 500).apply { gravity = Gravity.CENTER; visibility = View.GONE }
    head.addView(opening, ui.lp(top = 8))
    val body = ui.col()

    var scope = if (detOnly) 1 else 0            // 0 all · 1 DETERSIVI · 2 other products
    var det: List<Item> = emptyList()
    var other: List<ProductHit> = emptyList()
    var note: String? = null
    var asked = 0
    var foundFor = ""                            // the words the products on screen answer to (all of them arrived)

    fun words(): List<String> = api.searchWords.split('\n').filter { it.isNotBlank() }
    fun remember() {
        val q = field.text.toString().trim().lowercase()
        if (q.length >= 2 && !q.all { it.isDigit() }) api.searchWords = (listOf(q) + words().filter { it != q }).take(8).joinToString("\n")
    }
    fun choose(code: String) {
        hideKeyboard(field)
        opening.visibility = View.VISIBLE
        pick?.invoke(code) { opening.visibility = View.GONE }
    }
    fun open(ean: String, name: String, isDet: Boolean) {
        remember()
        recent.add(ean, name, isDet, System.currentTimeMillis())
        api.recentSearches = recent.save()
        if (pick != null) return choose(ean)
        hideKeyboard(field)
        if (isDet) { if (!inDetersivi()) tab = MainActivity.Tab.SCAN; render(); openItem(ean) } else showProduct(ean)
    }
    fun seen(at: Long): String {
        val d = Instant.ofEpochMilli(at).atZone(rome)
        val today = LocalDate.now(rome)
        return when (d.toLocalDate()) {
            today -> "Oggi " + d.format(DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> "Ieri"
            else -> d.format(DateTimeFormatter.ofPattern("dd/MM"))
        }
    }
    fun product(ean: String, name: String, sub: String, trail: View?, on: () -> Unit): View {
        val r = ui.row()
        r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        r.addView(v5.photo(ean, name, 44))
        val c = ui.col()
        c.addView(v5.text(name.ifEmpty { ean }, 14.5f, K5.INK, 600).lines(2))
        c.addView(v5.text(sub, 13.5f, K5.MUT, 400).lines(2), ui.lp(top = 2))
        r.addView(c, ui.lp(w = 0, weight = 1f, start = 14))
        r.addView(trail ?: v5.chev(), if (trail == null) ui.fixed(18, 18, 10) else ui.lp(w = ui.WRAP, start = 10))
        return ui.tap(r, 0) { on() }
    }

    fun paint() {
        body.removeAllViews()
        chipBox.removeAllViews()
        val q = field.text.toString().trim()
        if (q.length < 2) {
            val ws = words()
            if (ws.isNotEmpty()) {
                body.addView(v5.sec("Ricerche recenti", "Cancella") { api.searchWords = ""; paint() })
                val g = v5.grp()
                for (w in ws) {
                    val r = ui.row()
                    r.setPadding(ui.dp(16), ui.dp(4), ui.dp(8), ui.dp(4))
                    r.addView(v5.icon(I5.CLOCK, 20, K5.FAINT))
                    r.addView(v5.text(w, 15.5f, K5.INK, 500).oneLine(), ui.lp(w = 0, weight = 1f, start = 14))
                    r.addView(v5.ib(I5.X, "Togli", 16, 0xFFA0A6B1.toInt(), 2f) { api.searchWords = words().filter { it != w }.joinToString("\n"); paint() })
                    g.addView(ui.tap(r, 0) { field.setText(w); field.setSelection(field.text.length) })
                }
                body.addView(g, v5.grpLp())
            }
            val hits = recent.list().filter { !detOnly || it.det }
            if (hits.isNotEmpty()) {
                body.addView(v5.sec("Articoli visti di recente"))
                val g = v5.grp()
                for (h in hits) g.addView(product(h.ean, h.name, seen(h.at), null) { open(h.ean, h.name, h.det) })
                body.addView(g, v5.grpLp())
            }
            body.addView(v5.note("Oppure premi il tasto giallo per leggere il codice a barre"))
            return
        }
        chipBox.addView(v5.chips(listOf("Tutti ${det.size + other.size}", "Detersivi ${det.size}", "Altri ${other.size}"), scope, top = 6) { scope = it; paint() })
        val g = v5.grp()
        if (scope != 2) for (it in det) {
            val stock = catalog?.info(it.ean)?.stock
            val (label, fg) = when (Catalog.judgeItem(it).kind) {
                Kind.ORDER -> "Ordinabile" to K5.GREEN
                Kind.SUBSTITUTE -> "Sostituito" to K5.BLUE
                Kind.NOT_AVAILABLE -> "Non disponibile" to K5.AMBER
                Kind.URGENT_ONLY -> "Solo urgenze" to ORANGE5
                Kind.DIRECT_ONLY -> "Non ordinabile" to K5.GREY
                Kind.OUT -> "Fuori assortimento" to K5.GREY
                Kind.UNKNOWN -> "" to K5.GREY
            }
            // for a transfer it does not matter whether it can be ordered
            g.addView(product(it.ean, it.name, it.ean + (if (stock != null) " · In negozio ${n(stock)}" else ""),
                if (pick != null || label.isEmpty()) null else v5.text(label, 13f, fg, 600).oneLine()) { open(it.ean, it.name, true) })
        }
        if (scope != 1) for (h in other) g.addView(product(h.ean, h.name, listOf(h.ean, h.dept.lowercase().replaceFirstChar { x -> x.uppercase() }).filter { it.isNotEmpty() }.joinToString(" · "), null) { open(h.ean, h.name, false) })
        val k = g.childCount
        if (note != "Cerco…" || k > 0) body.addView(v5.sec(when (k) { 0 -> "Nessun articolo trovato"; 1 -> "1 articolo"; else -> "$k articoli" }))
        if (k > 0) body.addView(g, v5.grpLp())
        val tip = note ?: if (k == 0)
            (if (if (pick != null) NewTransfer.fullCode(q) else q.all { it.isDigit() }) "Premi Cerca per aprire questo codice" else "Prova con un'altra parola o con il codice a barre") else null
        if (tip != null) body.addView(v5.note(tip))
    }

    // the DETERSIVI catalog at once, then every other product the office publishes (server)
    val lookup = Runnable {
        val q = field.text.toString().trim()
        val n = ++asked
        if (q.length < 2) { det = emptyList(); other = emptyList(); note = null; paint(); return@Runnable }
        val local = catalog?.search(q, 30).orEmpty()
        det = local; other = emptyList(); note = "Cerco…"
        paint()
        io.execute {
            val r = runCatching { api.searchProducts(q) }
            main.post {
                if (n != asked || !fullScreen) return@post
                other = r.getOrNull().orEmpty().filter { h -> local.none { Catalog.keys(it.ean).contains(h.ean) || it.ean.trimStart('0') == h.ean } }
                foundFor = if (r.isSuccess) q else ""
                note = if (r.isFailure && local.isEmpty()) "Senza connessione: si cerca solo nel catalogo DETERSIVI" else null
                paint()
            }
        }
    }
    typed = { main.removeCallbacks(lookup); main.postDelayed(lookup, 300) }
    // a barcode typed (or written by a scanner into the field) + Cerca = open it
    field.setOnEditorActionListener { _, actionId, event ->
        val enter = actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE ||
            (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
        if (!enter) return@setOnEditorActionListener false
        remember()
        val q = field.text.toString().trim()
        if (pick != null) {
            // the last digits of a code are not a barcode: open only what is certain, else the list stays
            val hits = if (foundFor == q) det.map { it.ean to it.name } + other.map { it.ean to it.name } else emptyList()
            val code = NewTransfer.typedCode(q, hits.map { it.first })
            val name = hits.firstOrNull { it.first == code }?.second
            when {
                code == null -> { hideKeyboard(field); main.removeCallbacks(lookup); main.post(lookup) }
                name != null -> open(code, name, det.any { it.ean == code })
                else -> choose(code)
            }
        } else if (q.length >= 4 && q.all { it.isDigit() }) {
            val item = catalog?.find(q)
            if (item != null) open(item.ean, item.name, true) else open(q, "", false)
        } else { hideKeyboard(field); main.removeCallbacks(lookup); main.post(lookup) }
        true
    }
    v5.open(v5.page(head, body, bottom = 30)) { leave() }          // the back key: the page underneath
    paint()
    // the yellow key: the same result as on the page underneath (DETERSIVI card inside DETERSIVI, product card elsewhere)
    scanHook = { raw ->
        hideKeyboard(field)
        if (pick != null) choose(raw) else if (inDetersivi()) { render(); onScan(raw) } else showProduct(raw)
        true
    }
    field.requestFocus()
    field.post { showKeyboard(field) }
}
