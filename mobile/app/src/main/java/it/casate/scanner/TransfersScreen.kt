package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.UUID

/**
 * «Trasferimenti» screens (data and rules in Transfers.kt).
 *
 *   Home card → list: Da preparare · Pronti (DDT da fare) · In arrivo · Arrivati · Ultimi 7 giorni
 *   Prepare: scan an item = one piece in the box (the row turns green when complete); tap a row for
 *            «tutti», a number or «non c'è»; «Pronto» asks boxes + who, then shows what to type in the DDT
 *   Receive: not needed any more (2026-12-18: with the DDT the transfer is done, the ERP already moved the stock).
 *            «Segnala» = the same page, only for what is missing or broken: tap / scan the lines that differ
 */

// ---------------------------------------------------------------- home card
internal fun MainActivity.transfersCard(): View? {
    val sv = list.server ?: return null
    if (sv.toPick <= 0 && sv.toReceive <= 0) return null
    val r = ui.row()
    val hot = sv.toPick > 0                       // only preparing is a job; «in arrivo» is just news
    r.background = ui.bg(if (hot) C.BLUE_SOFT else C.CARD, 16, if (hot) 0xFFC6D5FF.toInt() else C.LINE)
    r.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
    r.addView(ui.iconBadge(Icons.TRUCK, if (hot) C.CARD else C.BLUE_SOFT, C.BLUE_INK, 34, 18, 2.2f))
    val t = ui.col()
    t.addView(ui.text("Trasferimenti tra negozi", 14f, C.INK, ui.bold).oneLine())
    t.addView(ui.text(listOfNotNull(
        if (sv.toPick > 0) "${sv.toPick} da preparare" else null,
        if (sv.toReceive > 0) "${sv.toReceive} in arrivo" else null,
    ).joinToString(" · "), 12f, C.BLUE_INK).oneLine(), ui.lp(top = 1))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
    r.addView(ui.num("${sv.toPick + sv.toReceive}", 15f, C.BLUE_INK))
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)).apply { marginStart = ui.dp(6) })
    ui.tap(r, 16) { showTransfers() }
    return r
}

// ---------------------------------------------------------------- pieces of the new look
private const val VIOLET_LINE = 0xFFD8C8F7.toInt()

/** One short line + ⓘ; the full explanation opens on tap (2026-12-10: long help text on the page is too much). */
private fun MainActivity.infoLine(line: String, title: String, full: String, size: Float = 13f, color: Int = C.MUTED): View {
    val r = ui.row()
    r.addView(ui.text(line, size, color).oneLine(), ui.lp(w = 0, weight = 1f))
    r.addView(ui.icon(Icons.INFO, C.BLUE_INK, 18, 2.2f), ui.fixed(18, 18, 6))
    r.contentDescription = title
    ui.tap(r, 10) { ui.notice(title, full) }
    return r
}

/** Compact rounded action (Ricevi, Fai il DDT). */
private fun MainActivity.pillBtn(label: String, fill: Int, fg: Int = Color.WHITE, line: Int = 0, onClick: () -> Unit): View {
    val t = ui.text(label, 14f, fg, ui.bold).apply {
        gravity = Gravity.CENTER
        minHeight = ui.dp(40)
        setPadding(ui.dp(16), 0, ui.dp(16), 0)
        background = ui.bg(fill, 999, line)
    }
    return ui.tap(t, 999) { t.haptic(); onClick() }
}

/** Thin bar: done of total (weights, no measuring). */
private fun MainActivity.bar(done: Int, total: Int, fg: Int, track: Int): View {
    val r = ui.row()
    r.background = ui.bg(track, 4)
    val k = done.coerceIn(0, maxOf(1, total))
    if (k > 0) r.addView(View(this).apply { background = ui.bg(fg, 4) }, ui.lp(w = 0, h = ui.dp(8), weight = k.toFloat()))
    if (total - k > 0) r.addView(View(this), ui.lp(w = 0, h = ui.dp(8), weight = (total - k).toFloat()))
    return r
}

private fun MainActivity.sectionHead(title: String, count: Int, color: Int): View {
    val h = ui.row()
    h.addView(ui.caption(title, color), ui.lp(w = 0, weight = 1f))
    if (count > 0) h.addView(ui.num("$count", 13f, color))
    return h
}

/** The white bar at the bottom of the work pages: rounded top, a shadow. */
internal fun MainActivity.dock(): LinearLayout {
    val d = ui.col()
    d.background = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.WHITE)
        val r = ui.dpf(24f)
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
    d.elevation = ui.dpf(12f)
    d.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(16))
    return d
}

/** Ring of the receive page: how much of what was sent is there. */
private class Ring(ctx: android.content.Context, private val px: Float) : View(ctx) {
    var frac = 1f
    var color = C.GREEN
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeCap = android.graphics.Paint.Cap.ROUND
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val w = 9 * px
        p.strokeWidth = w
        val r = android.graphics.RectF(w / 2, w / 2, width - w / 2, height - w / 2)
        p.color = C.NAVY_LINE
        c.drawArc(r, 0f, 360f, false, p)
        p.color = color
        if (frac > 0f) c.drawArc(r, -90f, 360f * frac.coerceIn(0f, 1f), false, p)
    }
}

/** Barcode, and on its right this store's stock (2026-12-10, the store while picking: «quanti ne ho in negozio?»). */
private fun MainActivity.codeAndStock(c: LinearLayout, l: TLine) {
    if (l.ean.isEmpty() && l.stock == null) return
    val r = ui.row()
    if (l.ean.isNotEmpty()) r.addView(ui.codeText(l.ean))
    l.stock?.let { q ->
        val n = if (q == Math.floor(q)) q.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", q)
        r.addView(ui.text("Giacenza $n", 13f, if (q <= 0) C.RED else C.MUTED, ui.bold).oneLine(),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(10) })
    }
    c.addView(r, ui.lp(top = 2))
}

/** One line of a work page as its own rounded card: photo · name + state · number. */
private fun MainActivity.workRow(l: TLine, state: String, chip: View?, sub: String, number: CharSequence, numColor: Int, onClick: () -> Unit): View {
    val (fill, line) = when (state) {
        "now" -> 0xFFEEF3FF.toInt() to 0xFFBFD0FF.toInt()
        "short" -> 0xFFFFF8EB.toInt() to C.AMBER_LINE
        "bad" -> C.RED_BG to 0xFFF7C1BB.toInt()
        else -> C.CARD to C.LINE
    }
    val r = ui.row()
    r.background = ui.bg(fill, 16, line, 2)
    r.setPadding(ui.dp(10), ui.dp(8), ui.dp(12), ui.dp(8))
    r.minimumHeight = ui.dp(76)
    r.addView(ui.photo(l.ean, l.name, 60, C.MUTED), ui.fixed(60, 60))
    val c = ui.col()
    c.addView(ui.text(l.name.ifEmpty { l.ean }, 15f, C.INK, ui.bold).lines(2))
    codeAndStock(c, l)
    if (chip != null) c.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(4) })
    else if (sub.isNotEmpty()) c.addView(ui.text(sub, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (state == "done") r.addView(ui.icon(Icons.CHECK, C.GREEN, 18, 2.6f), ui.fixed(18, 18, 8))
    r.addView(ui.text(number, 17f, numColor, ui.bold), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) })
    ui.tap(r, 16) { onClick() }
    return r
}

/** «2 colli · 1 bancale» (what the sending store said). */
private fun MainActivity.shipText(t: Transfer): String = listOfNotNull(
    t.colli?.takeIf { it > 0 }?.let { "$it ${colli(it)}" },
    t.pallets?.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" },
).joinToString(" · ").ifEmpty { "0 colli" }

/** «12 / 24»: the first number in colour, the second grey. */
private fun MainActivity.ofText(a: Int, b: Int, color: Int): CharSequence {
    val s = android.text.SpannableString("$a / $b")
    s.setSpan(android.text.style.ForegroundColorSpan(color), 0, "$a".length, 0)
    s.setSpan(android.text.style.ForegroundColorSpan(C.FAINT), "$a".length, s.length, 0)
    return s
}

private fun dueText(t: Transfer) = t.due?.let {
    runCatching { "entro " + java.time.LocalDate.parse(it).format(java.time.format.DateTimeFormatter.ofPattern("EEE d/M", java.util.Locale.ITALY)) }.getOrNull()
}

// ---------------------------------------------------------------- list
internal fun MainActivity.showTransfers() {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(moduleHead(Module.TRA, "Trasferimenti", "Merce tra i negozi · $store") { render() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(24))
    body.addView(ui.text("Caricamento…", 14f, C.MUTED), ui.lp(top = 20))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    showFull(root, dark = false) { render() }
    io.execute {
        val r = runCatching { api.fetchTransfers() }
        // «Nuovo trasferimento»: the drafts being made here and «I miei trasferimenti» (an older server: just the button)
        val d = if (r.isSuccess) runCatching { api.fetchMade() }.getOrNull() else null
        main.post {
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            body.removeAllViews()
            if (e != null) {
                body.addView(ui.text(if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.", 14f, C.RED_INK), ui.lp(top = 20))
                body.addView(ui.outline("Riprova", C.BLUE_INK) { showTransfers() }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
                return@post
            }
            body.addView(newTransferCard(d), ui.lp(top = 12))
            fillTransfers(body, r.getOrThrow())
        }
    }
}

private fun MainActivity.fillTransfers(body: LinearLayout, v: TransferView) {
    fun head(title: String, n: Int, color: Int) = body.addView(sectionHead(title, n, color), ui.lp(top = if (body.childCount <= 1) 16 else 22))

    val toPick = v.out.filter { it.status == "approved" }
    val ready = v.out.filter { it.status == "picked" }
    if (toPick.isNotEmpty()) head("Da preparare", toPick.size, C.VIOLET_INK)
    for (t in toPick) body.addView(pickCard(t), ui.lp(top = 8))

    fun small(lead: View, title: String, sub: String, trail: View, onClick: () -> Unit): View {
        val c = ui.card(22)
        c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
        val r = ui.row()
        r.addView(lead, ui.fixed(46, 46))
        val tc = ui.col()
        tc.addView(ui.text(title, 16f, C.INK, ui.bold).oneLine())
        tc.addView(ui.text(sub, 13f, C.MUTED).lines(2), ui.lp(top = 2))
        r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(trail, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) })
        c.addView(r)
        ui.tap(c, 22) { onClick() }
        return c
    }
    if (ready.isNotEmpty()) head("Pronti · manca il DDT", ready.size, C.AMBER_INK)
    for (t in ready) body.addView(small(ui.initials(Transfers.store(t.to), C.AMBER_INK, C.AMBER_SOFT, 46), "Per ${Transfers.store(t.to)}",
        listOfNotNull("${t.shipped.size} articoli", shipText(t), t.pickedBy?.let { "preparato da $it" }).joinToString(" · "),
        pillBtn("Fai il DDT", C.CARD, C.INK, C.LINE2) { showDdt(t) }) { showDdt(t) }, ui.lp(top = 8))

    // nothing to confirm (2026-12-18): with the DDT it has arrived; «Segnala» only if something is missing or broken
    val coming = v.inc.filter { it.ddt == null }
    val arrived = v.inc.filter { it.ddt != null }
    fun segnala(t: Transfer) = pillBtn("Segnala", C.CARD, C.INK, C.LINE2) { showReceive(t) }
    if (coming.isNotEmpty()) head("In arrivo", coming.size, C.GREEN_INK)
    for (t in coming) body.addView(small(ui.initials(Transfers.store(t.from), C.GREEN_INK, C.GREEN_SOFT, 46), "Da ${Transfers.store(t.from)}",
        listOfNotNull("${t.shipped.size} articoli", shipText(t), "aspetta il DDT").joinToString(" · "),
        segnala(t)) { showReceive(t) }, ui.lp(top = 8))
    if (arrived.isNotEmpty()) {
        head("Arrivati", arrived.size, C.GREEN_INK)
        body.addView(infoLine("Tutto a posto? Non serve fare niente.", "Arrivati",
            "Con il DDT il trasferimento è chiuso: il gestionale ha già caricato la merce nel tuo negozio. " +
                "Se manca qualcosa o è rotto, tocca «Segnala» entro $REPORT_DAYS giorni dal DDT."), ui.lp(top = 6))
    }
    for (t in arrived) body.addView(small(ui.initials(Transfers.store(t.from), C.GREEN_INK, C.GREEN_SOFT, 46), "Da ${Transfers.store(t.from)}",
        listOfNotNull("${t.shipped.size} articoli", "DDT ${t.ddt}").joinToString(" · "),
        segnala(t)) { showReceive(t) }, ui.lp(top = 8))

    if (v.done.isNotEmpty()) {
        head("Ultimi 7 giorni", 0, C.MUTED)
        val card = ui.card(20)
        card.setPadding(ui.dp(12), ui.dp(2), ui.dp(10), ui.dp(2))
        for ((k, t) in v.done.withIndex()) {
            if (k > 0) card.addView(ui.divider())
            val out = t.from == v.store
            val (lbl, fg, fill) = when (t.status) {
                "received", "closed" -> Triple("Ricevuto", C.GREEN_INK, C.GREEN_SOFT)
                "cancelled" -> Triple("Annullato", C.MUTED, 0xFFF1F4F8.toInt())
                "shipped" -> Triple("In viaggio", C.BLUE_INK, C.BLUE_SOFT)
                else -> Triple("Preparato", C.AMBER_INK, C.AMBER_SOFT)
            }
            val who = if (out) "Per ${Transfers.store(t.to)}" else "Da ${Transfers.store(t.from)}"
            val sub = listOfNotNull(
                if (t.picked != null) "${t.pickedPieces} pz" else "${t.pieces} pz",
                t.ddt?.let { "DDT $it" },
                t.received?.let { g -> val d = g.count { x -> x.damaged > 0 || x.got != (t.picked?.getOrNull(x.i)?.qty ?: 0) }; if (d > 0) "$d differenze" else null },
            ).joinToString(" · ")
            card.addView(ui.listRow(null, who, sub, C.MUTED, ui.chip(lbl, fg, fill, 11f)) { if (out && t.picked != null) showDdt(t) })
        }
        body.addView(card, ui.lp(top = 8))
    }
    if (body.childCount <= 1) {
        val e = ui.col(32)
        e.gravity = Gravity.CENTER_HORIZONTAL
        e.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN_INK, 72, 36, 2.6f), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        e.addView(ui.text("Nessun trasferimento", 20f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 14))
        e.addView(ui.text("Qui compaiono quelli decisi dall'ufficio acquisti", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
        body.addView(e, ui.lp(top = 40))
    }
}

/** «Da preparare»: the big card — where, how much, how far, the first articles, the button. */
private fun MainActivity.pickCard(t: Transfer): View {
    val d = PickDraft.load(api.pickDraft(t.id), t)
    val done = d?.let { x -> t.lines.indices.count { x.ok(t, it) } } ?: 0
    val c = ui.card(22, line = VIOLET_LINE)
    c.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
    val r = ui.row()
    r.addView(ui.iconBadge(Icons.SWAP, C.VIOLET_SOFT, C.VIOLET_INK, 46, 22, 2.2f).also {
        (it.background as? android.graphics.drawable.GradientDrawable)?.apply { shape = android.graphics.drawable.GradientDrawable.RECTANGLE; cornerRadius = ui.dpf(14f) }
    }, ui.fixed(46, 46))
    val tc = ui.col()
    tc.addView(ui.text("Per ${Transfers.store(t.to)}", 17f, C.INK, ui.bold).oneLine())
    tc.addView(ui.text(listOfNotNull("${t.lines.size} articoli", "${t.pieces} pz", dueText(t)).joinToString(" · "), 13f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(r)
    val pr = ui.row()
    pr.addView(bar(done, t.lines.size, C.VIOLET, C.VIOLET_SOFT), ui.lp(w = 0, weight = 1f))
    pr.addView(ui.text("$done / ${t.lines.size}", 13f, C.INK, ui.bold), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(10) })
    c.addView(pr, ui.lp(top = 14))
    val order = Transfers.route(t.lines).filter { d == null || !d.ok(t, it) }.take(3)
    for ((k, i) in order.withIndex()) {
        val l = t.lines[i]
        if (k > 0) c.addView(ui.divider(64))
        val lr = ui.row()
        lr.setPadding(0, ui.dp(10), 0, ui.dp(10))
        lr.addView(ui.photo(l.ean, l.name, 52, C.MUTED), ui.fixed(52, 52))
        val lc = ui.col()
        lc.addView(ui.text(l.name.ifEmpty { l.ean }, 14f, C.INK, ui.bold).oneLine())
        codeAndStock(lc, l)
        if (l.dept.isNotEmpty()) lc.addView(ui.text(l.dept.lowercase().replaceFirstChar { it.uppercase() }, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
        lr.addView(lc, ui.lp(w = 0, weight = 1f, start = 12))
        lr.addView(ui.text("${l.qty} pz", 16f, C.INK, ui.bold))
        c.addView(lr, ui.lp(top = if (k == 0) 8 else 0))
    }
    val left = t.lines.size - done - order.size
    if (left > 0) c.addView(ui.text("e altri $left articoli", 13f, C.MUTED), ui.lp(top = 2, bottom = 4))
    c.addView(ui.primary(if (done > 0) "Continua a preparare" else "Inizia a preparare", C.VIOLET) { showPick(t) }, ui.lp(top = 12))
    ui.tap(c, 22) { showPick(t) }
    return c
}

// ---------------------------------------------------------------- prepare (sending store)
internal fun MainActivity.showPick(t: Transfer) {
    val d = PickDraft.load(api.pickDraft(t.id), t) ?: PickDraft(t, UUID.randomUUID().toString())
    fun save() = api.savePickDraft(t.id, d.save())
    val order = Transfers.route(t.lines)
    var cur = -1

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val head = ui.col()
    head.setBackgroundColor(Color.WHITE)
    head.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(14))
    val hr = ui.row()
    hr.addView(roundBack { showTransfers() }, ui.fixed(40, 40))
    val hc = ui.col()
    hc.addView(ui.text("Prepara per ${Transfers.store(t.to)}", 18f, C.INK, ui.bold).oneLine())
    hc.addView(ui.text(listOfNotNull(dueText(t), "${t.lines.size} articoli", "${t.pieces} pz").joinToString(" · "), 12f, C.MUTED).oneLine(), ui.lp(top = 1))
    hr.addView(hc, ui.lp(w = 0, weight = 1f, start = 12))
    head.addView(hr)
    val prog = FrameLayout(this)
    head.addView(prog, ui.lp(top = 12))
    root.addView(head)
    root.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))

    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16))
    body.addView(infoLine("Leggi un pezzo = 1 pz nella scatola", "Come preparare",
        "Leggi un pezzo = 1 pz nella scatola.\nTocca la riga per «tutti», un numero o «non c'è»."))
    if (!t.note.isNullOrEmpty()) body.addView(ui.text("Nota dell'ufficio: ${t.note}", 13f, C.AMBER_INK), ui.lp(top = 6))
    val rows = HashMap<Int, FrameLayout>()
    val titles = LinkedHashMap<View, List<Int>>()
    var dept: String? = null
    for (i in order) {
        val l = t.lines[i]
        if (dept == null || l.dept != dept) {
            dept = l.dept
            val n = t.lines.count { it.dept == l.dept }
            val cap = ui.caption(l.dept.ifEmpty { "Altro" } + " · $n")
            titles[cap] = order.filter { t.lines[it].dept == l.dept }
            body.addView(cap, ui.lp(top = 14, bottom = 2))
        }
        val f = FrameLayout(this)
        rows[i] = f
        body.addView(f, ui.lp(top = 6))
    }
    // a long list: the round search button; a tap = the search field on top (2026-12-10, the store)
    var searchBtn: View? = null
    if (t.lines.size > PICK_SEARCH_FROM) {
        val hay = t.lines.map { ListSearch.hay(it.name, it.ean, it.code, it.dept) }
        val none = ui.text("", 14f, C.MUTED).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        body.addView(none, if (t.note.isNullOrEmpty()) 1 else 2, ui.lp(top = 18))
        lateinit var sb: View
        val (strip, field) = pickSearch(onClose = { sb.visibility = View.VISIBLE }) { q ->
            var found = 0
            for ((i, f) in rows) {
                val on = q.isBlank() || ListSearch.matches(hay[i], q)
                f.visibility = if (on) View.VISIBLE else View.GONE
                if (on) found++
            }
            for ((cap, idx) in titles) cap.visibility = if (idx.any { rows[it]?.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
            none.text = "Nessun articolo con «${q.trim()}»"
            none.visibility = if (found == 0) View.VISIBLE else View.GONE
        }
        strip.visibility = View.GONE
        root.addView(strip)
        sb = searchButton("Cerca un articolo da preparare") {
            sb.visibility = View.GONE
            strip.visibility = View.VISIBLE
            field.requestFocus()
            field.post { showKeyboard(field) }
        }
        searchBtn = sb
    }
    val scroll = ScrollView(this).apply { addView(body) }
    val stage = FrameLayout(this)
    stage.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    searchBtn?.let {
        body.setPadding(body.paddingLeft, body.paddingTop, body.paddingRight, ui.dp(16 + 64))
        stage.addView(it, FrameLayout.LayoutParams(ui.dp(Finder.SIZE), ui.dp(Finder.SIZE), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, ui.dp(Finder.MARGIN), ui.dp(Finder.MARGIN))
        })
    }
    root.addView(stage, ui.lp(h = 0, weight = 1f))

    val bottom = dock()
    val btn = FrameLayout(this)
    bottom.addView(btn)
    bottom.addView(ui.text("Si può finire anche più tardi: resta salvato", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
    root.addView(bottom)

    lateinit var paint: (Int) -> Unit
    fun summary() {
        val ok = t.lines.indices.count { d.ok(t, it) }
        prog.removeAllViews()
        val pr = ui.row()
        pr.addView(bar(ok, t.lines.size, C.VIOLET, C.VIOLET_SOFT), ui.lp(w = 0, weight = 1f))
        pr.addView(ui.text("$ok / ${t.lines.size} articoli", 13f, C.INK, ui.bold), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(10) })
        prog.addView(pr)
        btn.removeAllViews()
        val left = d.left(t)
        btn.addView(ui.primary(if (left > 0) "Ancora $left articoli" else "Pronto · chiudi le scatole", C.VIOLET, left == 0,
            whyDisabled = { toast("Prepara tutti gli articoli o scegli perché mancano") }) { showReady(t, d) })
    }
    paint = { i ->
        val l = t.lines[i]
        val f = rows[i]!!
        f.removeAllViews()
        val done = d.complete(t, i)
        val short = !done && d.ok(t, i)
        val state = when { done -> "done"; short -> "short"; i == cur -> "now"; else -> "todo" }
        val fg = when { done -> C.GREEN_INK; short -> C.AMBER_INK; d.qty[i] > 0 -> C.BLUE; else -> C.FAINT }
        val chip = if (short) ui.chip((Transfers.REASONS[d.reason[i]] ?: "Manca") + if (d.qty[i] > 0) " · trovati ${d.qty[i]}" else "", C.AMBER_INK, 0xFFFDEFC8.toInt(), 11f) else null
        f.addView(workRow(l, state, chip, "", ofText(d.qty[i], l.qty, fg), fg) { lineMenu(t, d, i) { save(); paint(i); summary() } })
    }
    for (i in t.lines.indices) paint(i)
    summary()

    showFull(root, dark = false) { showTransfers() }
    scanHook = hook@{ raw ->
        val i = Transfers.lineOf(t.lines, raw)
        if (i < 0) {
            beep(Kind.UNKNOWN)
            toast("Non è in questo trasferimento")
            return@hook true
        }
        if (d.add(t, i)) beep(Kind.ORDER) else { beep(Kind.NOT_AVAILABLE); toast("${t.lines[i].name}: già tutti i ${t.lines[i].qty} pz. Rimetti a posto quello in più") }
        save()
        val was = cur
        cur = i
        if (was >= 0 && was != i) paint(was)
        paint(i)
        summary()
        rows[i]?.let { v -> scroll.post { scroll.smoothScrollTo(0, maxOf(0, v.top - ui.dp(80))) } }
        true
    }
    // automatic screenshots: open the window of the first line
    val first = order.firstOrNull()
    when (TestHook.open.also { TestHook.open = null }) {
        "menu" -> if (first != null) main.postDelayed({ lineMenu(t, d, first) { save(); paint(first); summary() } }, 600)
        "short" -> if (first != null) { d.set(t, first, 2); main.postDelayed({ lineMenu(t, d, first) {} }, 600) }
    }
}

/**
 * Tap on a line: one window with everything (2026-12-08, the store: the list of choices was not direct).
 * − n + already on «all» (the usual case) · fewer → «why are they missing?» appears under it · Conferma.
 */
private fun MainActivity.lineMenu(t: Transfer, d: PickDraft, i: Int, after: () -> Unit) {
    val l = t.lines[i]
    val s = Sheet(ui, l.name.ifEmpty { l.ean }, l.ean, ui.leadPhoto(l.ean, l.name))
    val keys = Transfers.REASONS.keys.toList()
    var why: String? = d.reason[i]
    val whyBox = ui.col()
    val btn = ui.col()
    lateinit var c: Counter
    fun paint() {
        val n = c.value
        val short = n < l.qty
        whyBox.visibility = if (short) View.VISIBLE else View.GONE
        btn.removeAllViews()
        val ok = !short || why != null
        val label = when {
            !short -> "Conferma · tutti ${l.qty} pz"
            n == 0 -> "Conferma · nessuno"
            else -> "Conferma · $n su ${l.qty}"
        }
        btn.addView(ui.primary(label, if (short) C.AMBER_INK else C.VIOLET, ok, Icons.CHECK,
            whyDisabled = { toast("Scegli perché ne mancano") }) {
            s.close()
            if (short) { d.set(t, i, n); d.reason[i] = why; d.checked[i] = true } else d.all(t, i)
            after()
        }, ui.lp(h = ui.dp(56)))
    }
    c = Counter(ui, if (d.checked[i] || d.qty[i] > 0) d.qty[i] else l.qty, 0, l.qty, l.qty) { paint() }
    s.body.addView(ui.text("Quanti ne hai messi nella scatola?", 13f, C.MUTED, ui.medium))
    s.body.addView(c.view, ui.lp(top = 8))
    val quick = ui.row()
    quick.addView(ui.choice("Nessuno", false) { c.put(0) }, ui.lp(w = 0, weight = 1f))
    quick.addView(ui.choice("Tutti · ${l.qty}", false) { c.put(l.qty) }, ui.lp(w = 0, weight = 1f, start = 8))
    s.body.addView(quick, ui.lp(top = 10))
    whyBox.addView(ui.text("Perché ne mancano?", 13f, C.AMBER_INK, ui.bold))
    whyBox.addView(ui.seg(keys.map { (Transfers.REASONS[it] ?: it) to (if (it == "damaged") Icons.ALERT else Icons.SEARCH) },
        keys.indexOf(why), C.AMBER_INK) { k -> why = keys[k]; paint() }, ui.lp(top = 8))
    s.body.addView(whyBox, ui.lp(top = 16))
    s.foot.addView(btn, ui.lp(top = 14))
    paint()
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.show()
}

/** Receiving one line: how many arrived and how many of them are broken, in one window. */
private fun MainActivity.receiveEdit(t: Transfer, d: ReceiveDraft, i: Int, after: () -> Unit) {
    val l = t.lines[i]
    val sent = t.picked?.getOrNull(i)?.qty ?: 0
    val s = Sheet(ui, l.name.ifEmpty { l.ean }, l.ean + " · spediti $sent pz", ui.leadPhoto(l.ean, l.name))
    lateinit var bad: Counter
    val got = Counter(ui, d.gotOf(t, i), 0, 9999, sent) { n -> if (bad.value > n) bad.put(n) }
    bad = Counter(ui, d.damagedOf(i), 0, 9999) { n -> if (n > got.value) bad.put(got.value) }
    s.body.addView(ui.text("Arrivati", 13f, C.MUTED, ui.medium))
    s.body.addView(got.view, ui.lp(top = 8))
    s.body.addView(ui.text("Di cui rotti / non vendibili", 13f, C.MUTED, ui.medium), ui.lp(top = 16))
    s.body.addView(bad.view, ui.lp(top = 8))
    s.buttons("Conferma", C.NAVY, Icons.CHECK) {
        s.close()
        d.got[i] = got.value
        if (bad.value > 0) d.damaged[i] = bad.value.coerceAtMost(got.value) else d.damaged.remove(i)
        after()
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.show()
}

/** A text field of the new look (name of who prepared / received). */
internal fun MainActivity.field(value: String, hint: String): EditText = EditText(this).apply {
    setText(value)
    this.hint = hint
    setSingleLine()
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    textSize = 16f
    setTextColor(C.INK)
    background = ui.bg(C.CARD, 14, C.LINE2)
    setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
}

/** «Pronto da spedire»: how many boxes, who, what goes in the DDT; then send. */
internal fun MainActivity.showReadyTest(t: Transfer, d: PickDraft) = showReady(t, d)

private fun MainActivity.showReady(t: Transfer, d: PickDraft) {
    var colli = if (d.pieces() > 0) maxOf(if ((t.pallets ?: 0) > 0) 0 else 1, t.colli ?: 1) else 0
    var pallets = t.pallets ?: 0
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val shorts = t.lines.indices.filter { !d.complete(t, it) }
    val found = t.lines.indices.count { d.qty[it] > 0 }
    root.addView(header("Pronto da spedire", "Per ${Transfers.store(t.to)} · $found articoli · ${d.pieces()} pz" +
        (if (shorts.isNotEmpty()) " · ${shorts.size} non trovati" else ""), C.MUTED) { showPick(t) })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(20))
    val who = field(api.counter, "Nome")
    if (d.pieces() > 0) {
        body.addView(ui.caption("Come lo spedisci?"), ui.lp(top = 10))
        val c = ui.card(20)
        c.setPadding(ui.dp(16), ui.dp(6), ui.dp(12), ui.dp(6))
        fun line(label: String, sub: String, get: () -> Int, set: (Int) -> Unit, title: String): View {
            val r = ui.row()
            r.minimumHeight = ui.dp(64)
            val w = ui.col()
            w.addView(ui.text(label, 16f, C.INK, ui.bold).oneLine())
            w.addView(ui.text(sub, 12f, C.MUTED).oneLine(), ui.lp(top = 1))
            r.addView(w, ui.lp(w = 0, weight = 1f))
            r.addView(Stepper(ui, get, set, 0, 52, 24f, title, onChange = {}, onDone = {}, pill = true).view, ui.lp(w = ui.dp(170)))
            return r
        }
        c.addView(line("Bancali", "Se va su bancale", { pallets }, { pallets = it }, "Quanti bancali?"))
        c.addView(ui.divider())
        c.addView(line("Colli", "Scatole", { colli }, { colli = it }, "Quanti colli?"))
        body.addView(c, ui.lp(top = 8))
    } else body.addView(ui.text("Non hai trovato niente: l'ufficio acquisti lo vedrà e annullerà il trasferimento.", 14f, C.AMBER_INK), ui.lp(top = 12))
    body.addView(ui.caption("Chi ha preparato"), ui.lp(top = 18))
    body.addView(who, ui.lp(top = 8))
    if (shorts.isNotEmpty()) {
        body.addView(ui.caption("Mancano · l'ufficio acquisti lo vede", C.AMBER_INK), ui.lp(top = 18))
        val c = ui.card(18)
        c.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(2))
        for ((k, i) in shorts.withIndex()) {
            if (k > 0) c.addView(ui.divider(64))
            val l = t.lines[i]
            c.addView(ui.listRow(ui.photo(l.ean, l.name, 52, C.MUTED), l.name.ifEmpty { l.ean },
                (Transfers.REASONS[d.reason[i]] ?: "Manca") + " · " + (if (d.qty[i] > 0) "nel DDT ${d.qty[i]} su ${l.qty}" else "nessuno nel DDT"),
                C.AMBER_INK, null, code = l.ean))
        }
        body.addView(c, ui.lp(top = 8))
    }
    val info = ui.card(18)
    info.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    val ir = ui.row()
    ir.addView(ui.iconBadge(Icons.LIST, C.BLUE_SOFT, C.BLUE_INK, 40, 20, 2.2f), ui.fixed(40, 40))
    val ic = ui.col()
    ic.addView(ui.text("Dopo: il DDT su ITO", 15f, C.INK, ui.bold).oneLine())
    ic.addView(infoLine("Sito del negozio → ITO", "Come fare il DDT",
        "Sul sito del negozio, «Trasferimenti»: scarica la lista e importala in ITO per fare il DDT. Il DDT va con la merce.", 12f), ui.lp(top = 2))
    ir.addView(ic, ui.lp(w = 0, weight = 1f, start = 12))
    info.addView(ir)
    body.addView(info, ui.lp(top = 18))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val bottom = dock()
    bottom.addView(ui.primary(if (d.pieces() > 0) "Spedisci" else "Invia all'ufficio", C.VIOLET) {
        val by = who.text.toString()
        val miss = d.missing(t, colli, by, pallets)
        if (miss != null) return@primary toast(miss)
        api.counter = by.trim()
        val body2 = d.body(by, colli, pallets)
        io.execute {
            val r = runCatching { api.pickTransfer(t.id, body2); api.fetchTransfers() }
            main.post {
                val e = r.exceptionOrNull()
                when {
                    e == null -> {
                        api.savePickDraft(t.id, null)
                        beep(Kind.ORDER)
                        sync(quiet = true)
                        val sent = r.getOrThrow().out.firstOrNull { it.id == t.id } ?: r.getOrThrow().done.firstOrNull { it.id == t.id }
                        if (sent != null && sent.pickedPieces > 0) showDdt(sent) else showTransfers()
                    }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> ui.notice("Non inviato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: quello che hai preparato resta salvato, riprova con il Wi-Fi.")
                }
            }
        }
    })
    root.addView(bottom)
    showFull(root, dark = false) { showPick(t) }
}

// ---------------------------------------------------------------- what to type in the ERP DDT
internal fun MainActivity.showDdt(t: Transfer) {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("DDT per ${Transfers.store(t.to)}", "${t.shipped.size} articoli · ${t.pickedPieces} pz · ${t.colli ?: 0} ${colli(t.colli ?: 0)}", C.MUTED) { showTransfers() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(20))
    val st = ui.card(18, fill = if (t.ddt != null) C.GREEN_SOFT else C.CARD, line = if (t.ddt != null) 0 else C.LINE)
    st.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    if (t.ddt != null) st.addView(ui.text("L'ufficio ha visto il DDT ${t.ddt}", 14f, C.GREEN_INK))
    else st.addView(infoLine("Fai il DDT su ITO · sito del negozio", "Come fare il DDT",
        "Sul sito del negozio, «Trasferimenti»: scarica la lista e importala in ITO per fare il DDT da ${Transfers.store(t.from)} a ${Transfers.store(t.to)}. Il DDT va con la merce.",
        14f, C.INK))
    body.addView(st, ui.lp(top = 8))
    val rows = Transfers.ddtRows(t)
    body.addView(sectionHead("Da scrivere nel DDT", rows.size, C.MUTED), ui.lp(top = 18))
    val card = ui.card(18).apply { setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(2)) }
    for ((k, x) in rows.withIndex()) {
        if (k > 0) card.addView(ui.divider(64))
        card.addView(ui.listRow(ui.photo(x.first.ean, x.first.name, 52, C.MUTED), x.first.name.ifEmpty { x.first.ean },
            null, C.MUTED, ui.num("${x.second} pz", 16f, C.INK), code = x.first.ean))
    }
    body.addView(card, ui.lp(top = 8))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    showFull(root, dark = false) { showTransfers() }
}

// ---------------------------------------------------------------- receive (receiving store)
internal fun MainActivity.showReceive(t: Transfer) {
    val d = ReceiveDraft(t.id, UUID.randomUUID().toString())
    val sentAll = t.pickedPieces
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    statusBar(true)
    val hero = ui.col()
    hero.background = android.graphics.drawable.GradientDrawable().apply {
        setColor(C.NAVY)
        val r = ui.dpf(26f)
        cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
    }
    hero.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(20))
    val hr = ui.row()
    val back = FrameLayout(this)
    back.background = ui.bg(0xFF1B2740.toInt(), 999)
    back.addView(ui.icon(Icons.BACK, Color.WHITE, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
    back.contentDescription = "Indietro"
    // what was counted is only sent with «Conferma»: leaving with counts asks first (2026-12-12)
    fun leave() {
        if (d.got.isEmpty() && d.damaged.isEmpty()) return showTransfers()
        ui.ask("Uscire senza confermare?", "I pezzi contati non sono ancora stati inviati: uscendo si perdono.", "Esci", C.RED, cancel = "Resta") { showTransfers() }
    }
    ui.tap(back, 999, true) { leave() }
    hr.addView(back, ui.fixed(40, 40))
    val hc = ui.col()
    hc.addView(ui.text("Segnala · da ${Transfers.store(t.from)}", 17f, Color.WHITE, ui.bold).oneLine())
    hc.addView(ui.text(listOfNotNull(t.ddt?.let { "DDT $it" }, "${t.shipped.size} articoli", shipText(t)).joinToString(" · "), 12f, C.ON_NAVY_MUTED).oneLine(), ui.lp(top = 1))
    hr.addView(hc, ui.lp(w = 0, weight = 1f, start = 12))
    hero.addView(hr)
    val mid = ui.row()
    val ringBox = FrameLayout(this)
    val ring = Ring(this, ui.dpf(1f))
    ringBox.addView(ring, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    val rc = ui.col()
    rc.gravity = Gravity.CENTER
    val big = ui.text("$sentAll", 32f, Color.WHITE, ui.bold).apply { gravity = Gravity.CENTER; includeFontPadding = false }
    rc.addView(big, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
    rc.addView(ui.text("di $sentAll pz", 11f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
    ringBox.addView(rc, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    mid.addView(ringBox, ui.fixed(112, 112))
    val mc = ui.col()
    val headline = ui.text("", 17f, Color.WHITE, ui.bold).lines(2)
    mc.addView(headline)
    mc.addView(ui.text("Non è obbligatorio. Se qualcosa manca o è rotto, tocca o leggi l'articolo e invia.", 13f, C.ON_NAVY_MUTED).lines(4), ui.lp(top = 6))
    mid.addView(mc, ui.lp(w = 0, weight = 1f, start = 16))
    hero.addView(mid, ui.lp(top = 16))
    root.addView(hero)

    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16))
    val rows = HashMap<Int, FrameLayout>()
    for (p in t.shipped) {
        val f = FrameLayout(this)
        rows[p.i] = f
        body.addView(f, ui.lp(top = if (rows.size == 1) 0 else 8))
    }
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val bottom = dock()
    val btn = FrameLayout(this)
    bottom.addView(btn)
    bottom.addView(ui.text("Tocca un articolo per scrivere quanti ne sono arrivati e se ce ne sono di rotti", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
    root.addView(bottom)

    lateinit var paint: (Int) -> Unit
    fun summary() {
        btn.removeAllViews()
        val n = d.differs(t)
        val got = t.shipped.sumOf { d.gotOf(t, it.i) - d.damagedOf(it.i) }
        big.text = "$got"
        ring.frac = if (sentAll > 0) got.toFloat() / sentAll else 1f
        ring.color = if (n == 0) C.GREEN else C.AMBER
        ring.invalidate()
        headline.text = if (n == 0) "Tutto come spedito" else "$n " + (if (n == 1) "differenza" else "differenze")
        btn.addView(ui.primary(if (n == 0) "Tutto arrivato" else "Segnala · $n " + (if (n == 1) "differenza" else "differenze"),
            if (n == 0) C.GREEN else C.AMBER_INK, icon = Icons.CHECK) { askReceived(t, d) })
    }
    fun edit(i: Int) = receiveEdit(t, d, i) { paint(i); summary() }
    paint = { i ->
        val l = t.lines[i]
        val sent = t.picked?.getOrNull(i)?.qty ?: 0
        val got = d.gotOf(t, i)
        val dmg = d.damagedOf(i)
        val chip = when {
            dmg > 0 -> ui.chip("$dmg rotti" + if (got != sent) " · arrivati $got" else "", C.RED_INK, C.RED_SOFT, 11f)
            got < sent -> ui.chip("Mancano ${sent - got}", C.AMBER_INK, 0xFFFDEFC8.toInt(), 11f)
            got > sent -> ui.chip("${got - sent} in più", C.VIOLET_INK, C.VIOLET_SOFT, 11f)
            else -> null
        }
        val state = when { dmg > 0 -> "bad"; got != sent -> "short"; else -> "todo" }
        val fg = when (state) { "bad" -> C.RED_INK; "short" -> C.AMBER_INK; else -> C.INK }
        rows[i]?.let { f ->
            f.removeAllViews()
            f.addView(workRow(l, state, chip, "", ofText(got, sent, fg), fg) { edit(i) })
        }
    }
    for (p in t.shipped) paint(p.i)
    summary()
    showFull(root, dark = true) { leave() }
    scanHook = hook@{ raw ->
        val i = Transfers.lineOf(t.lines, raw)
        if (i < 0 || rows[i] == null) { beep(Kind.UNKNOWN); toast("Non è in questo trasferimento"); return@hook true }
        beep(Kind.ORDER)
        edit(i)
        true
    }
    if (TestHook.open.also { TestHook.open = null } == "got") t.shipped.firstOrNull()?.let { x -> main.postDelayed({ edit(x.i) }, 600) }
}

private fun MainActivity.askReceived(t: Transfer, d: ReceiveDraft) {
    val who = field(api.counter, "Chi ha ricevuto")
    val box = ui.col()
    val n = d.differs(t)
    box.addView(ui.text(if (n == 0) "Tutti i ${t.pickedPieces} pz sono arrivati." else "$n articoli diversi da quelli spediti: l'ufficio acquisti sistema il gestionale.", 14f, C.INK))
    box.addView(ui.text("Chi ha ricevuto", 13f, C.MUTED), ui.lp(top = 14))
    box.addView(who, ui.lp(top = 6))
    ui.form(if (n == 0) "Tutto arrivato da ${Transfers.store(t.from)}?" else "Segnalare $n " + (if (n == 1) "differenza" else "differenze") + "?",
        t.ddt?.let { "DDT $it" }, null, box, if (n == 0) "Conferma" else "Invia all'ufficio",
        if (n == 0) C.GREEN else C.AMBER_INK, Icons.CHECK, "Indietro") {
            val by = who.text.toString().trim()
            if (by.length < 2) { toast("Scrivi chi ha ricevuto"); return@form false }
            api.counter = by
            val body = d.body(t, by)
            io.execute {
                val r = runCatching { api.receiveTransfer(t.id, body) }
                main.post {
                    val e = r.exceptionOrNull()
                    when {
                        e == null -> { beep(Kind.ORDER); toast(if (n == 0) "Grazie" else "Inviato all'ufficio acquisti"); sync(quiet = true); showTransfers() }
                        e is ApiError && e.status == 401 -> unpaired()
                        else -> ui.notice("Non inviato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                    }
                }
            }
            true
        }
}

/** From how many lines the «Prepara» page has a search field on top. */
private const val PICK_SEARCH_FROM = 8

/** The search field of the «Prepara» page: strip under the header, × clears it and closes it (back to the round button). */
private fun MainActivity.pickSearch(onClose: () -> Unit, onChange: (String) -> Unit): Pair<View, EditText> {
    val strip = ui.col()
    strip.setBackgroundColor(C.CANVAS)
    strip.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), 0)
    val box = FrameLayout(this)
    box.background = ui.bg(C.CARD, 14, C.LINE)
    box.addView(ui.icon(Icons.SEARCH, C.MUTED, 20, 2.2f),
        FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
    val field = EditText(this).apply {
        hint = "Cerca un articolo da preparare"
        setHintTextColor(C.FAINT); setTextColor(C.INK); textSize = 15f; background = null; setSingleLine()
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(0, 0, 0, 0)
    }
    val clear = ui.icon(Icons.CLOSE, C.MUTED, 36, 2.2f).apply {
        setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)); contentDescription = "Chiudi la ricerca"
    }
    field.setOnFocusChangeListener { _, has -> box.background = if (has) ui.bg(C.CARD, 14, C.BLUE, 2) else ui.bg(C.CARD, 14, C.LINE) }
    field.setOnEditorActionListener { v, _, _ -> hideKeyboard(v); v.clearFocus(); focusSink(); true }
    field.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(e: android.text.Editable?) {
            onChange(e?.toString().orEmpty())
        }
    })
    ui.tap(clear, 999) { field.setText(""); hideKeyboard(field); field.clearFocus(); focusSink(); strip.visibility = View.GONE; onClose() }
    box.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
        marginStart = ui.dp(44); marginEnd = ui.dp(44)
    })
    box.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
    box.setOnClickListener { field.requestFocus(); showKeyboard(field) }
    strip.addView(box, ui.lp(h = ui.dp(48)))
    return strip to field
}
