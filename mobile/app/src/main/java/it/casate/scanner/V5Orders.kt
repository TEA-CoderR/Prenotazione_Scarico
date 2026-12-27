package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * «Ordini» in the look of 2026-12-27: search, the three lists, one row per order (logo, boxes, when, the products'
 * photos); an order opens its own page with its articles, «Prenota scarico» and «Merce arrivata».
 */

/** When an order comes, in one of the two ways the store reads: grey words, or red («In ritardo · 3 gg»). */
internal fun orderState(o: AOrder, today: String): Pair<String, Boolean> = when {
    !o.isOpen && o.lastResult == "full" -> "Tutto arrivato" to false
    o.lastResult == "refused" || o.status == "stuck" -> "Rifiutato" to true
    o.lastResult == "partial" || o.status == "partial" -> "Arrivato in parte" to false
    !o.isOpen -> "Chiuso" to false
    o.late -> {
        val n = runCatching { java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(o.expected), java.time.LocalDate.parse(today)) }.getOrDefault(0L)
        ("In ritardo" + if (n > 0) " · $n gg" else "") to true
    }
    (o.booking?.date ?: o.expected) == today -> "Arriva oggi" to false
    o.booking != null || o.expected != null -> "Arriva ${day5(o.booking?.date ?: o.expected)}" to false
    else -> "In arrivo" to false
}

/** «Scarico oggi · 9–18» · «Previsto oggi · da prenotare» · «Doveva arrivare gio 24». */
internal fun orderWhen(o: AOrder, today: String): String {
    val b = o.booking
    fun d(iso: String?) = if (iso == today) "oggi" else day5(iso)
    fun h(t: String) = t.removeSuffix(":00").trimStart('0').ifEmpty { "0" }
    return when {
        !o.isOpen -> listOfNotNull(if (o.lastAt > 0) "Registrato" else null, o.lastBy).joinToString(" · ")
        b != null -> "Scarico ${d(b.date)}" + (if (b.time.isNotEmpty()) " · ${h(b.time)}–${h(b.endTime)}" else "")
        o.late -> "Doveva arrivare ${day5(o.expected)} · da prenotare"
        o.expected != null -> "Previsto ${d(o.expected)} · da prenotare"
        else -> "Scarico da prenotare"
    }
}

internal var ordersQuery = ""

internal fun MainActivity.ordersTab(): View {
    val av = arrivals
    val head = ui.col()
    head.addView(v5.big("Ordini"), ui.lp(top = 6, bottom = 2, start = 20))
    if (!ORDERS_LIVE) {
        val b = ui.col()
        b.addView(v5.empty("In arrivo a breve\n\nQui vedrai gli ordini in arrivo, potrai prenotare lo scarico e registrare la merce arrivata."))
        return v5.page(head, b)
    }
    loadArrivals()
    val lists = ui.col()
    val (field, edit) = v5.search("Cerca fornitore, n. ordine, articolo", ordersQuery) { q -> ordersQuery = q; fillOrders(lists) }
    edit.id = R.id.orders_search
    head.addView(field, ui.lp(h = ui.dp(46), top = 12).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    head.addView(v5.chips(listOf("In corso" + (av?.let { " · ${it.open.size}" } ?: ""), "Arrivati",
        "Non arrivati" + (av?.notArrived?.takeIf { it.isNotEmpty() }?.let { " · ${it.size}" } ?: "")), ordersSeg) { ordersSeg = it; render() })
    fillOrders(lists)
    val f = v5.page(head, lists, keep = "orders", bottom = 160)
    if (ordersSeg == 0 && av != null) f.addView(v5.fab("Nuovo ordine") { showNewOrder(0) })
    return f
}

private fun MainActivity.fillOrders(box: LinearLayout) {
    box.removeAllViews()
    val av = arrivals
    if (av == null) {
        box.addView(v5.empty(arrivalsErr ?: "Caricamento…"))
        if (arrivalsErr != null) box.addView(v5.btn("Riprova", K5.CARD) { loadArrivals(force = true) }, v5.grpLp())
        return
    }
    val q = ordersQuery.trim().lowercase()
    fun hit(o: AOrder) = q.isEmpty() || (o.supplier + " " + o.orderNo.orEmpty() + " " + o.store).lowercase().contains(q) ||
        o.items.any { it.name.lowercase().contains(q) || it.ean.contains(q) }
    fun section(title: String, orders: List<AOrder>) {
        if (orders.isEmpty()) return
        box.addView(v5.sec(title, "${orders.size}"))
        val g = v5.grp()
        for (o in orders) g.addView(orderRow(o, av.today))
        box.addView(g, v5.grpLp())
    }
    when (ordersSeg) {
        0 -> {
            val open = av.open.filter(::hit)
            fun now(o: AOrder) = (o.booking?.date ?: o.expected) == av.today
            section("Oggi", open.filter { now(it) && !it.late })
            section("In ritardo", open.filter { it.late })
            section("Prossimi giorni", open.filter { !now(it) && !it.late })
            if (open.isEmpty()) box.addView(v5.empty(if (q.isEmpty()) "Nessun ordine in arrivo" else "Nessun ordine trovato"))
        }
        1 -> {
            val done = av.recent.filter(::hit)
            section("Ultimi 14 giorni", done)
            if (done.isEmpty()) box.addView(v5.empty(if (q.isEmpty()) "Niente arrivato negli ultimi 14 giorni" else "Nessun ordine trovato"))
        }
        else -> {
            val miss = av.notArrived.filter { n -> q.isEmpty() || (n.supplier + " " + n.orderNo.orEmpty()).lowercase().contains(q) || n.lines.any { it.name.lowercase().contains(q) || it.ean.contains(q) } }
            for ((sup, orders) in miss.groupBy { it.supplier }) {
                box.addView(v5.sec(sup, "${orders.sumOf { it.lines.size }}"))
                val g = v5.grp()
                for (o in orders) {
                    val c = ui.col()
                    c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
                    c.addView(v5.text(Arrivals.loadedText(o.on, o.invoices) + (o.orderNo?.let { " · Ordine $it" } ?: ""), 12.5f, K5.GREY, 500).oneLine())
                    for (l in o.lines.take(4)) {
                        val r = ui.row()
                        r.addView(v5.photo(l.ean, l.name, 40))
                        r.addView(v5.text(l.name.ifEmpty { l.ean }, 14.5f, K5.INK, 600).lines(2), ui.lp(w = 0, weight = 1f, start = 12))
                        r.addView(missing(l), ui.lp(w = ui.WRAP, start = 10))
                        c.addView(r, ui.lp(top = 10))
                    }
                    if (o.lines.size > 4) c.addView(v5.text("e altri ${o.lines.size - 4}", 12.5f, K5.GREY, 500), ui.lp(top = 8))
                    g.addView(ui.tap(c, 0) { showGoodsIn(o.supplier, o.orderNo, o.on, o.invoices, o.lines) })
                }
                box.addView(g, v5.grpLp())
            }
            if (miss.isEmpty()) box.addView(v5.empty(if (q.isEmpty()) "Negli ultimi 14 giorni è arrivato tutto quello che è stato caricato nel gestionale" else "Niente trovato"))
            else box.addView(v5.note("Articoli caricati nel gestionale con meno colli di quelli ordinati, ultimi 14 giorni"))
        }
    }
}

/** «−2 colli» over «2 su 4». */
private fun MainActivity.missing(l: AGoodsLine): View {
    fun n(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", v)
    val c = ui.col()
    c.gravity = Gravity.END
    if (l.missing > 0) c.addView(v5.text("−${n(l.missing)} ${if (l.missing == 1.0) "collo" else "colli"}", 14f, K5.AMBER, 700).oneLine(), ui.lp(w = ui.WRAP))
    c.addView(v5.text("${n(l.got)} su ${n(l.ordered)}", 12.5f, K5.GREY, 500).oneLine(), ui.lp(w = ui.WRAP, top = 1))
    return c
}

private fun MainActivity.orderRow(o: AOrder, today: String): View {
    val c = ui.col()
    c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    val a = ui.row()
    if (V5.logoRes(o.supplier) != 0) {
        a.addView(v5.logo(o.supplier, 34))
        a.addView(View(this), ui.lp(w = 0, h = 1, weight = 1f))
    } else a.addView(v5.text(o.supplier, 16f, K5.INK, 700).lines(2), ui.lp(w = 0, weight = 1f).apply { marginEnd = ui.dp(12) })
    if (o.boxes > 0) {
        a.addView(v5.text("${o.boxes}", 16f, K5.INK, 700))
        a.addView(v5.text(" " + colli(o.boxes), 12f, K5.MUT, 500))
    }
    c.addView(a)
    val b = ui.row()
    val (s, bad) = orderState(o, today)
    b.addView(v5.state(s, bad))
    b.addView(v5.text(orderName(o), 13.5f, K5.MUT, 400).oneLine().apply { gravity = Gravity.END }, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(b, ui.lp(top = if (V5.logoRes(o.supplier) != 0) 10 else 4))
    if (o.items.isNotEmpty() || o.lines > 0) {
        val p = ui.row()
        // only the photos we really have, five at most: no squares with letters between them
        var shown = 0
        val n = maxOf(o.lines, o.items.size)
        val count = v5.text("$n " + if (n == 1) "articolo" else "articoli", 13.5f, K5.MUT, 400)
        count.layoutParams = ui.lp(w = ui.WRAP)
        for (i in o.items.filter { it.ean.isNotEmpty() }.take(10)) {
            val f = FrameLayout(this)
            f.background = ui.bg(K5.CARD, 14)
            f.visibility = View.GONE
            f.addView(v5.photo(i.ean, i.name, 40) { ok -> if (ok && f.visibility != View.VISIBLE && shown < 5) { shown++; f.visibility = View.VISIBLE; (count.layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(18) } },
                FrameLayout.LayoutParams(ui.dp(40), ui.dp(40), Gravity.CENTER))
            p.addView(f, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)).apply { marginEnd = -ui.dp(8) })
        }
        p.addView(count)
        c.addView(p, ui.lp(top = 10))
    }
    if (o.missing.isNotEmpty()) c.addView(v5.text(mancano(o.missing.size), 13f, K5.AMBER, 600), ui.lp(top = 8))
    c.contentDescription = o.supplier
    return ui.tap(c, 0) { showOrder(o) }
}

/** «Manca 1 articolo» · «Mancano 3 articoli» */
internal fun mancano(n: Int) = if (n == 1) "Manca 1 articolo" else "Mancano $n articoli"

/** Blue button floating over the bar. */
internal fun V5.fab(label: String, bottom: Int = 96, onClick: () -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(K5.BLUE, 18)
    r.setPadding(ui.dp(16), 0, ui.dp(20), 0)
    r.addView(icon(I5.PLUS, 22, Color.WHITE, 2.4f))
    r.addView(text(label, 15f, Color.WHITE, 700), ui.lp(w = ui.WRAP, start = 8))
    r.contentDescription = label
    r.softShadow(ui.dpf(10f), 0xFF2F5BFF.toInt())
    r.layoutParams = FrameLayout.LayoutParams(ui.WRAP, ui.dp(56), Gravity.BOTTOM or Gravity.END).apply { rightMargin = ui.dp(16); bottomMargin = ui.dp(bottom) }
    return ui.tap(r, 18, true) { onClick() }
}

// ---------------------------------------------------------------- one order
internal fun MainActivity.showOrder(o: AOrder, back: () -> Unit = { render() }) {
    val today = arrivals?.today ?: java.time.LocalDate.now().toString()
    val again: () -> Unit = { showOrder(arrivals?.open?.firstOrNull { it.id == o.id } ?: o, back) }
    val b = ui.col()
    val t = ui.col()
    t.setPadding(ui.dp(20), 0, ui.dp(20), 0)
    t.addView(v5.logo(o.supplier, 56).apply { background = ui.bg(K5.CARD, 10).takeIf { V5.logoRes(o.supplier) == 0 } ?: background })
    t.addView(v5.text(o.supplier, 22f, K5.INK, 800, -0.01f).lines(2), ui.lp(top = 12))
    t.addView(v5.text(orderName(o) + (o.orderedOn?.takeIf { o.orderNo != null }?.let { (if (o.manual) " · aggiunto " else " · ordinato ") + Arrivals.day(it) } ?: ""),
        13.5f, K5.MUT, 400).lines(2), ui.lp(top = 2))
    val (s, bad) = orderState(o, today)
    t.addView(v5.state(s, bad), ui.lp(w = ui.WRAP, top = 16))
    t.addView(v5.text(orderWhen(o, today), 13.5f, K5.MUT, 400).lines(2), ui.lp(top = 4))
    o.note?.takeIf { it.isNotBlank() }?.let { t.addView(v5.text(it, 13.5f, K5.MUT, 400).lines(4), ui.lp(top = 4)) }
    b.addView(t)

    val n = maxOf(o.lines, o.items.size)
    val nums = ui.row(Gravity.TOP)
    listOf("Articoli" to n, "Colli" to o.boxes, "Bancali" to (o.booking?.pallets ?: 0)).forEachIndexed { k, (l, x) ->
        if (k > 0) nums.addView(View(this).apply { setBackgroundColor(K5.LINE) }, LinearLayout.LayoutParams(ui.dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
        val c = ui.col()
        c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
        c.addView(v5.text(l, 12.5f, K5.MUT, 500))
        c.addView(v5.text(if (x > 0) "$x" else "—", 24f, K5.INK, 700), ui.lp(top = 2))
        nums.addView(c, ui.lp(w = 0, weight = 1f))
    }
    b.addView(nums, v5.grpLp(18))
    if (o.isOpen) {
        val act = ui.row()
        act.addView(v5.btn((if (o.booking != null) "Sposta" else "Prenota") + " scarico", K5.CARD, I5.CAL, size = 15f) {
            showBookDay(o.supplier, listOf(o) + arrivals?.open.orEmpty().filter { it.id != o.id && o.booking != null && it.booking?.id == o.booking.id })
        }, ui.lp(w = 0, h = ui.dp(52), weight = 1f))
        act.addView(v5.btn("Merce arrivata", K5.BLUE, I5.CAM, size = 15f) { showReceive(o, autoCamera = true) }, ui.lp(w = 0, h = ui.dp(52), weight = 1f, start = 10))
        b.addView(act, v5.grpLp(12))
    }
    o.goodsIn?.let { g ->                      // what the gestionale loaded for this order
        val gr = v5.grp()
        gr.addView(v5.row(v5.icon(I5.CHECK, 22, if (o.missing.isEmpty()) K5.GREEN else K5.AMBER), if (o.missing.isEmpty()) "Caricato nel gestionale" else mancano(o.missing.size),
            Arrivals.loadedText(g.on, g.invoices).ifEmpty { "Non ancora caricato" }, size = 15f) { showGoodsIn(o.supplier, o.orderNo, g.on, g.invoices, g.lines, again) })
        b.addView(gr, v5.grpLp(12))
    }
    if (o.items.isNotEmpty()) {
        b.addView(v5.sec("Articoli", listOfNotNull("$n articoli", o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }).joinToString(" · ")))
        val g = v5.grp()
        for (i in o.items) {
            val r = ui.row()
            r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
            r.addView(v5.photo(i.ean, i.name, 56))
            val w = ui.col()
            w.addView(v5.text(i.name.ifEmpty { i.ean }, 15f, K5.INK, 600).lines(2))
            if (i.ean.isNotEmpty()) w.addView(v5.mono(i.ean), ui.lp(top = 2))
            r.addView(w, ui.lp(w = 0, weight = 1f, start = 14))
            if (i.boxes > 0) {
                val q = ui.col()
                q.gravity = Gravity.END
                q.addView(v5.text(if (i.boxes == Math.floor(i.boxes)) "${i.boxes.toLong()}" else "${i.boxes}", 17f, K5.INK, 700), ui.lp(w = ui.WRAP))
                q.addView(v5.text(colli(i.boxes.toInt()), 11.5f, K5.MUT, 500), ui.lp(w = ui.WRAP))
                r.addView(q, ui.lp(w = ui.WRAP, start = 14))
            }
            r.contentDescription = i.name
            if (i.ean.isNotEmpty()) ui.tap(r, 0) { showProduct(i.ean) }
            g.addView(r)
        }
        b.addView(g, v5.grpLp())
    }
    val dots = if (o.isOpen && o.booking != null) v5.ib(I5.DOTS, "Altro") { arrivalActions(o) } else null
    v5.open(v5.page(v5.hdr("", right = dots) { back() }, b, bottom = 30)) { back() }
}

/** One order's goods-in, item by item, the short ones first. */
internal fun MainActivity.showGoodsIn(supplier: String, orderNo: String?, on: String?, invoices: List<String>, lines: List<AGoodsLine>, back: () -> Unit = { render() }) {
    val b = ui.col()
    val miss = lines.count { it.missing > 0 }
    val h = ui.col()
    h.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), 0)
    h.addView(v5.text(if (miss > 0) mancano(miss) else "Arrivato tutto", 22f, if (miss > 0) K5.AMBER else K5.GREEN, 800, -0.01f))
    h.addView(v5.text(listOfNotNull(if (miss > 0) "su ${lines.size}" else "${lines.size} articoli", Arrivals.loadedText(on, invoices).ifEmpty { null }).joinToString(" · "), 13.5f, K5.MUT, 400).lines(2), ui.lp(top = 3))
    b.addView(h)
    val g = v5.grp()
    for (l in lines.sortedWith(compareBy({ it.missing <= 0 }, { it.name }))) {
        val r = ui.row()
        r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
        r.addView(v5.photo(l.ean, l.name, 48))
        val w = ui.col()
        w.addView(v5.text(l.name.ifEmpty { l.ean }, 15f, K5.INK, 600).lines(2))
        w.addView(v5.mono(l.ean), ui.lp(top = 2))
        r.addView(w, ui.lp(w = 0, weight = 1f, start = 14))
        r.addView(missing(l), ui.lp(w = ui.WRAP, start = 12))
        g.addView(r)
    }
    b.addView(g, v5.grpLp(18))
    b.addView(v5.note("Dal gestionale: quello che è stato caricato per questo ordine. Le differenze le segue l'ufficio acquisti con il fornitore."))
    v5.open(v5.page(v5.hdr(supplier, orderNo?.let { "Ordine $it" }) { back() }, b, bottom = 30)) { back() }
}

// ---------------------------------------------------------------- an order the program does not know
/** What is being written on «Nuovo ordine» (kept while the supplier is chosen on its page). */
internal class NewOrder(var supplier: String = "", var no: String = "", var boxes: Int = 0, var pallets: Int = 0, var note: String = "")

/** `then`: 0 = only add it · 1 = then book the day · 2 = then «Merce arrivata». */
internal fun MainActivity.showNewOrder(then: Int, d: NewOrder = NewOrder(), back: () -> Unit = { render() }) {
    val b = ui.col()
    b.addView(v5.text("L'ordine non è in elenco? Aggiungilo qui.", 14f, K5.MUT, 500), ui.lp(top = 4, bottom = 16).apply { marginStart = ui.dp(20); marginEnd = ui.dp(20) })
    val sup = ui.row()
    sup.background = ui.bg(K5.CARD, 14)
    sup.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
    sup.minimumHeight = ui.dp(64)
    val st = ui.col()
    st.addView(v5.text("Fornitore *", 12.5f, K5.MUT, 500))
    st.addView(v5.text(d.supplier.ifEmpty { "Scegli il fornitore" }, 18f, if (d.supplier.isEmpty()) 0xFFA0A6B1.toInt() else K5.INK, 600).oneLine(), ui.lp(top = 4))
    sup.addView(st, ui.lp(w = 0, weight = 1f))
    if (d.supplier.isNotEmpty() && V5.logoRes(d.supplier) != 0) sup.addView(v5.logo(d.supplier, 34), (ui.fixed(65, 34, 12)))
    sup.addView(v5.icon(I5.CHEV, 18, K5.FAINT, 2f), ui.fixed(18, 18, 12))
    sup.contentDescription = "Fornitore"
    b.addView(ui.tap(sup, 14) { showSuppliers({ showNewOrder(then, d, back) }) { d.supplier = it; showNewOrder(then, d, back) } }, v5.grpLp())
    fun words(e: android.widget.EditText, set: (String) -> Unit) = e.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) { set(s?.toString().orEmpty().trim()) }
    })
    val no = v5.edit("—", d.no, 18f, 600)
    no.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
    words(no) { d.no = it }
    b.addView(v5.field("Numero ordine (facoltativo)", no), v5.grpLp(10))
    fun count(label: String, value: Int, set: (Int) -> Unit) {
        val r = ui.row()
        r.background = ui.bg(K5.CARD, 14)
        r.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
        r.addView(v5.text(label, 15f, K5.INK, 600), ui.lp(w = 0, weight = 1f))
        r.addView(v5.stepper(value, big = true, max = 999) { set(it) })
        b.addView(r, v5.grpLp(10))
    }
    count("Colli previsti", d.boxes) { d.boxes = it }
    count("Bancali", d.pallets) { d.pallets = it }
    val note = v5.edit("—", d.note, 18f, 600)
    note.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    words(note) { d.note = it }
    b.addView(v5.field("Nota (facoltativa)", note), v5.grpLp(10))
    val go = v5.btn(when (then) { 1 -> "Avanti · scegli il giorno"; 2 -> "Avanti · merce arrivata"; else -> "Aggiungi ordine" }) { addOrder(then, d, back) }
    v5.open(v5.page(v5.hdr(if (then == 1) "Prenota un ordine nuovo" else "Nuovo ordine") { back() }, b, v5.dock(go))) { back() }
}

private fun MainActivity.addOrder(then: Int, d: NewOrder, back: () -> Unit) {
    if (d.supplier.length < 2) return toast("Scegli il fornitore")
    val note = listOfNotNull(d.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)} previsti" }, d.pallets.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" },
        d.note.ifEmpty { null }).joinToString(" · ")
    val wait = v5.busy("Aggiungo l'ordine…")
    io.execute {
        // the new order is the one of this supplier that was not there before
        val before = arrivals?.open.orEmpty().map { it.id }.toSet()
        val r = runCatching { api.addManualOrder(d.supplier, d.no, note) }
        val v = if (r.isSuccess) runCatching { api.fetchArrivals() }.getOrNull() else null
        main.post {
            wait.close()
            val e = r.exceptionOrNull()
            if (e != null) {
                v5.notice("Non aggiunto", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                return@post
            }
            if (v != null) { arrivals = v; arrivalsAt = System.currentTimeMillis(); arrivalsErr = null }
            val o = v?.open?.filter { it.id !in before && it.supplier.equals(d.supplier, true) }?.maxByOrNull { it.id }
            if (then == 1 && o != null) showBookDay(o.supplier, listOf(o))
            else if (then == 2 && o != null) showReceive(o, autoCamera = true)
            else { toast("${d.supplier} aggiunto: ora puoi prenotare lo scarico"); back(); loadArrivals(force = true) }
        }
    }
}

/** Choose a supplier: search, the list with the logos, or its name written by hand. */
internal fun MainActivity.showSuppliers(back: () -> Unit, pick: (String) -> Unit) {
    val all = arrivals?.suppliers.orEmpty()
    val list = ui.col()
    fun draw(q: String) {
        list.removeAllViews()
        val k = Dock.norm(q)
        val hit = all.filter { k.isEmpty() || Dock.norm(it).contains(k) }.sortedWith(compareBy({ !Dock.norm(it).startsWith(k) }, { it })).take(80)
        if (hit.isNotEmpty()) {
            val g = v5.grp()
            for (s in hit) g.addView(v5.row(v5.mark(s, 34), s, size = 15f, chevron = false) { pick(s) })
            list.addView(g, v5.grpLp(12))
        }
        val w = q.trim().uppercase()
        if (w.length >= 2 && all.none { it.equals(w, true) }) {
            val g = v5.grp()
            g.addView(v5.row(v5.icon(I5.PLUS, 22, K5.BLUE, 2.2f), "Usa «$w»", "Non è in elenco", size = 15f, chevron = false) { pick(w) })
            list.addView(g, v5.grpLp(12))
        } else if (w.isEmpty()) list.addView(v5.note("Non lo trovi? Scrivi il nome sopra"))
    }
    val head = ui.col()
    head.addView(v5.hdr("Fornitore") { back() })
    val (f, e) = v5.search("Cerca fornitore") { draw(it) }
    e.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
    head.addView(f, ui.lp(h = ui.dp(46)).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    draw("")
    v5.open(v5.page(head, list, bottom = 30)) { back() }
}

/** «Un momento…»: can't be closed, goes away with the answer. */
internal fun V5.busy(title: String): Sheet5 = sheet(title, null, cancelable = false) { b, _ ->
    b.addView(android.widget.ProgressBar(ui.ctx(), null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }, ui.lp(top = 12))
}
