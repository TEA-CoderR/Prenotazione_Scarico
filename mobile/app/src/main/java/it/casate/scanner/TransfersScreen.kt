package it.casate.scanner

import android.app.AlertDialog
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
 *   Home card → list: Da preparare · Pronti (DDT da fare) · In arrivo · Ultimi 7 giorni
 *   Prepare: scan an item = one piece in the box (the row turns green when complete); tap a row for
 *            «tutti», a number or «non c'è»; «Pronto» asks boxes + who, then shows what to type in the DDT
 *   Receive: one button «Tutto arrivato», or tap / scan the lines that differ and count them
 */

// ---------------------------------------------------------------- home card
internal fun MainActivity.transfersCard(): View? {
    val sv = list.server ?: return null
    if (sv.toPick <= 0 && sv.toReceive <= 0) return null
    val r = ui.row()
    val hot = sv.toPick > 0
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

// ---------------------------------------------------------------- list
internal fun MainActivity.showTransfers() {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("Trasferimenti", "Tra negozi · $store", C.ON_NAVY_MUTED) { render() })
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(20))
    body.addView(ui.text("Caricamento…", 14f, C.MUTED), ui.lp(top = 20))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    countBack = { render() }
    showFull(root, dark = true)
    countBack = { render() }
    io.execute {
        val r = runCatching { api.fetchTransfers() }
        main.post {
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            body.removeAllViews()
            if (e != null) {
                body.addView(ui.text(if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.", 14f, C.RED_INK), ui.lp(top = 20))
                body.addView(ui.outline("Riprova", C.BLUE_INK) { showTransfers() }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
                return@post
            }
            fillTransfers(body, r.getOrThrow())
        }
    }
}

private fun MainActivity.fillTransfers(body: LinearLayout, v: TransferView) {
    fun section(title: String, count: Int, color: Int, items: List<Transfer>, row: (Transfer) -> View) {
        if (items.isEmpty()) return
        val h = ui.row()
        h.addView(ui.caption(title, color), ui.lp(w = 0, weight = 1f))
        if (count > 0) h.addView(ui.num("$count", 13f, color))
        body.addView(h, ui.lp(top = if (body.childCount == 0) 4 else 20))
        val card = ui.card(20)
        card.setPadding(ui.dp(12), ui.dp(2), ui.dp(10), ui.dp(2))
        for ((i, t) in items.withIndex()) {
            if (i > 0) card.addView(ui.divider(52))
            card.addView(row(t))
        }
        body.addView(card, ui.lp(top = 8))
    }
    fun due(t: Transfer) = t.due?.let { runCatching { "entro " + java.time.LocalDate.parse(it).format(java.time.format.DateTimeFormatter.ofPattern("EEE d/M", java.util.Locale.ITALY)) }.getOrNull() }

    val toPick = v.out.filter { it.status == "approved" }
    val ready = v.out.filter { it.status == "picked" }
    section("Da preparare", toPick.size, C.BLUE_INK, toPick) { t ->
        val draft = PickDraft.load(api.pickDraft(t.id), t)
        val started = draft != null && draft.checked.any { it }
        ui.listRow(ui.iconBadge(Icons.BOX, C.BLUE_SOFT, C.BLUE_INK, 40, 20, 2.2f), "Per ${Transfers.store(t.to)}",
            listOfNotNull("${t.lines.size} articoli · ${t.pieces} pz", due(t), if (started) "iniziato" else null).joinToString(" · "),
            if (started) C.AMBER_INK else C.MUTED, ui.outline(if (started) "Continua" else "Prepara", C.BLUE_INK) { showPick(t) }) { showPick(t) }
    }
    section("Pronti · fai il DDT", ready.size, C.AMBER_INK, ready) { t ->
        ui.listRow(ui.iconBadge(Icons.LIST, C.AMBER_SOFT, C.AMBER_INK, 40, 20, 2.2f), "Per ${Transfers.store(t.to)}",
            "${t.shipped.size} articoli · ${t.colli ?: 0} ${colli(t.colli ?: 0)} · DDT non ancora visto dall'ufficio", C.AMBER_INK,
            ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f)) { showDdt(t) }
    }
    section("In arrivo", v.inc.size, C.GREEN_INK, v.inc) { t ->
        ui.listRow(ui.iconBadge(Icons.TRUCK, C.GREEN_SOFT, C.GREEN_INK, 40, 20, 2.2f), "Da ${Transfers.store(t.from)}",
            listOfNotNull("${t.shipped.size} articoli", "${t.colli ?: 0} ${colli(t.colli ?: 0)}", t.ddt?.let { "DDT $it" }).joinToString(" · "),
            C.MUTED, ui.outline("Ricevi", C.GREEN_INK) { showReceive(t) }) { showReceive(t) }
    }
    section("Ultimi 7 giorni", 0, C.MUTED, v.done) { t ->
        val out = t.from == v.store
        val (lbl, fg, fill) = when (t.status) {
            "received", "closed" -> Triple("RICEVUTO", C.GREEN_INK, C.GREEN_SOFT)
            "cancelled" -> Triple("ANNULLATO", C.MUTED, 0xFFF1F4F8.toInt())
            "shipped" -> Triple("IN VIAGGIO", C.BLUE_INK, C.BLUE_SOFT)
            else -> Triple("PREPARATO", C.AMBER_INK, C.AMBER_SOFT)
        }
        val who = if (out) "Per ${Transfers.store(t.to)}" else "Da ${Transfers.store(t.from)}"
        val sub = listOfNotNull(
            if (t.picked != null) "${t.pickedPieces} pz" else "${t.pieces} pz",
            t.ddt?.let { "DDT $it" },
            t.received?.let { g -> val d = g.count { x -> x.damaged > 0 || x.got != (t.picked?.getOrNull(x.i)?.qty ?: 0) }; if (d > 0) "$d differenze" else null },
        ).joinToString(" · ")
        ui.listRow(null, who, sub, C.MUTED, ui.chip(lbl, fg, fill, 10f)) { if (out && t.picked != null) showDdt(t) }
    }
    if (body.childCount == 0) {
        val e = ui.col(32)
        e.gravity = Gravity.CENTER_HORIZONTAL
        e.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN_INK, 72, 36, 2.6f), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        e.addView(ui.text("Nessun trasferimento", 20f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 14))
        e.addView(ui.text("Qui compaiono quelli approvati dall'ufficio acquisti", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
        body.addView(e, ui.lp(top = 40))
    }
}

// ---------------------------------------------------------------- prepare (sending store)
internal fun MainActivity.showPick(t: Transfer) {
    val d = PickDraft.load(api.pickDraft(t.id), t) ?: PickDraft(t, UUID.randomUUID().toString())
    fun save() = api.savePickDraft(t.id, d.save())
    val order = Transfers.route(t.lines)

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val head = header("Per ${Transfers.store(t.to)}", "", C.ON_NAVY_MUTED) { showTransfers() }
    root.addView(head)
    val sub = (head.getChildAt(0) as LinearLayout).let { (it.getChildAt(1) as LinearLayout) }
    val subText = ui.text("", 12f, C.ON_NAVY_MUTED, ui.medium).oneLine()
    sub.addView(subText, ui.lp(top = 2))
    val bar = View(this).apply { background = ui.bg(C.GREEN, 3) }
    val track = FrameLayout(this).apply { background = ui.bg(C.NAVY3, 3) }
    track.addView(bar, FrameLayout.LayoutParams(0, ui.dp(6)))
    head.addView(track, ui.lp(h = ui.dp(6), top = 10))

    val body = ui.col()
    body.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(16))
    body.addView(ui.text("Premi il tasto giallo su ogni articolo: ogni lettura è un pezzo nel collo", 13f, C.MUTED), ui.lp(bottom = 6))
    if (!t.note.isNullOrEmpty()) body.addView(ui.text("Nota dell'ufficio: ${t.note}", 13f, C.AMBER_INK), ui.lp(bottom = 6))
    val rows = HashMap<Int, FrameLayout>()
    var dept: String? = null
    var card: LinearLayout? = null
    for (i in order) {
        val l = t.lines[i]
        if (card == null || l.dept != dept) {
            dept = l.dept
            body.addView(ui.caption(l.dept.ifEmpty { "Altro" }), ui.lp(top = 14))
            card = ui.card(18).apply { setPadding(ui.dp(10), ui.dp(2), ui.dp(8), ui.dp(2)) }
            body.addView(card, ui.lp(top = 6))
        } else card.addView(ui.divider(52))
        val f = FrameLayout(this)
        rows[i] = f
        card.addView(f)
    }
    val scroll = ScrollView(this).apply { addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))

    val bottom = ui.col()
    bottom.setBackgroundColor(Color.WHITE)
    bottom.elevation = ui.dpf(8f)
    bottom.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(14))
    val btn = FrameLayout(this)
    bottom.addView(btn)
    root.addView(bottom)

    lateinit var paint: (Int) -> Unit
    fun summary() {
        val ok = t.lines.indices.count { d.ok(t, it) }
        subText.text = "$ok / ${t.lines.size} articoli · ${d.pieces()} / ${t.pieces} pz"
        bar.layoutParams = FrameLayout.LayoutParams(((track.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) * ok / maxOf(1, t.lines.size)), ui.dp(6))
        btn.removeAllViews()
        val left = d.left(t)
        btn.addView(ui.primary(if (left > 0) "Ancora $left articoli" else "Pronto · ${d.pieces()} pz", C.BLUE, left == 0,
            whyDisabled = { toast("Prepara tutti gli articoli o scegli perché mancano") }) { askPicked(t, d) })
    }
    paint = { i ->
        val l = t.lines[i]
        val f = rows[i]!!
        f.removeAllViews()
        val done = d.complete(t, i)
        val short = !done && d.ok(t, i)
        val fg = when { done -> C.GREEN_INK; short -> C.AMBER_INK; d.qty[i] > 0 -> C.BLUE_INK; else -> C.MUTED }
        val trail = ui.num("${d.qty[i]} / ${l.qty}", 16f, fg)
        val why = when {
            done -> "Completo"
            short -> (Transfers.REASONS[d.reason[i]] ?: "") + if (d.qty[i] > 0) " · trovati ${d.qty[i]}" else ""
            else -> listOfNotNull(l.code.ifEmpty { null }, l.ean.ifEmpty { null }).joinToString(" · ")
        }
        val r = ui.listRow(ui.photo(l.ean, l.name, 40, fg), (if (done) "✓ " else "") + l.name.ifEmpty { l.ean }, why, fg, trail) {
            lineMenu(t, d, i) { save(); paint(i); summary() }
        }
        if (done) r.alpha = 0.75f
        f.addView(r)
    }
    for (i in t.lines.indices) paint(i)
    summary()

    countBack = { showTransfers() }
    showFull(root, dark = true)
    countBack = { showTransfers() }
    track.post { summary() }
    scanHook = hook@{ raw ->
        val i = Transfers.lineOf(t.lines, raw)
        if (i < 0) {
            beep(Kind.UNKNOWN)
            toast("Non è in questo trasferimento")
            return@hook true
        }
        if (d.add(t, i)) beep(Kind.ORDER) else { beep(Kind.NOT_AVAILABLE); toast("${t.lines[i].name}: già tutti i ${t.lines[i].qty} pz. Rimetti a posto quello in più") }
        save()
        paint(i)
        summary()
        rows[i]?.let { v -> scroll.post { scroll.smoothScrollTo(0, maxOf(0, (v.parent as View).top + v.top - ui.dp(80))) } }
        true
    }
}

/** Tap on a line: all of it · type how many · not on the shelf · broken. */
private fun MainActivity.lineMenu(t: Transfer, d: PickDraft, i: Int, after: () -> Unit) {
    val l = t.lines[i]
    val opts = arrayOf("Tutti · ${l.qty} pz", "Scrivi quanti ne hai messi", "Non c'è sullo scaffale", "Rotto / non vendibile")
    AlertDialog.Builder(this).setTitle(l.name.ifEmpty { l.ean }).setItems(opts) { _, w ->
        when (w) {
            0 -> { d.all(t, i); after() }
            1 -> askNumber("Quanti pezzi (su ${l.qty})?", d.qty[i]) { n ->
                d.set(t, i, n)
                if (!d.complete(t, i)) askReason(t, d, i, after) else after()
            }
            2 -> { d.short(t, i, "not_found"); after() }
            else -> { d.short(t, i, "damaged"); after() }
        }
    }.setNegativeButton("Annulla", null).show()
}

private fun MainActivity.askReason(t: Transfer, d: PickDraft, i: Int, after: () -> Unit) {
    val keys = Transfers.REASONS.keys.toList()
    AlertDialog.Builder(this).setTitle("Perché ne mancano ${t.lines[i].qty - d.qty[i]}?")
        .setItems(Transfers.REASONS.values.toTypedArray()) { _, w -> d.reason[i] = keys[w]; d.checked[i] = true; after() }
        .setOnCancelListener { after() }.show()
}

private fun MainActivity.askNumber(title: String, start: Int, then: (Int) -> Unit) {
    val e = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(if (start > 0) "$start" else "")
        selectAll()
        textSize = 24f
        gravity = Gravity.CENTER
    }
    val dlg = AlertDialog.Builder(this).setTitle(title).setView(e)
        .setPositiveButton("OK") { _, _ -> e.text.toString().toIntOrNull()?.let(then) }
        .setNegativeButton("Annulla", null).create()
    dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dlg.show()
    e.requestFocus()
}

/** «Pronto»: boxes and who, then send. */
private fun MainActivity.askPicked(t: Transfer, d: PickDraft) {
    val box = ui.col(20)
    val colliIn = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        hint = "Colli"
        textSize = 20f
        gravity = Gravity.CENTER
    }
    val who = EditText(this).apply {
        setText(api.counter)
        hint = "Chi ha preparato"
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    }
    if (d.pieces() > 0) {
        box.addView(ui.text("Quanti colli (scatole, buste) hai preparato?", 14f, C.INK))
        box.addView(colliIn, ui.lp(top = 6))
    } else box.addView(ui.text("Non hai trovato niente: l'ufficio acquisti lo vedrà e annullerà il trasferimento.", 14f, C.AMBER_INK))
    box.addView(ui.text("Chi ha preparato", 14f, C.INK), ui.lp(top = 14))
    box.addView(who, ui.lp(top = 6))
    AlertDialog.Builder(this).setTitle("Per ${Transfers.store(t.to)} · ${d.pieces()} pz").setView(box)
        .setPositiveButton("Invia") { _, _ ->
            val colli = colliIn.text.toString().toIntOrNull() ?: 0
            val by = who.text.toString()
            val miss = d.missing(t, colli, by)
            if (miss != null) { toast(miss); return@setPositiveButton }
            api.counter = by.trim()
            val body = d.body(by, colli)
            io.execute {
                val r = runCatching { api.pickTransfer(t.id, body); api.fetchTransfers() }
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
                        else -> AlertDialog.Builder(this).setTitle("Non inviato")
                            .setMessage(if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: quello che hai preparato resta salvato, riprova con il Wi-Fi.")
                            .setPositiveButton("OK", null).show()
                    }
                }
            }
        }.setNegativeButton("Annulla", null).show()
}

// ---------------------------------------------------------------- what to type in the ERP DDT
internal fun MainActivity.showDdt(t: Transfer) {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("DDT per ${Transfers.store(t.to)}", "${t.shipped.size} articoli · ${t.pickedPieces} pz · ${t.colli ?: 0} ${colli(t.colli ?: 0)}", C.ON_NAVY_MUTED) { showTransfers() })
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(20))
    body.addView(ui.text(if (t.ddt != null) "L'ufficio ha visto il DDT ${t.ddt}" else
        "Nel gestionale: trasferimento da ${Transfers.store(t.from)} a ${Transfers.store(t.to)}, con questi articoli e pezzi. L'ufficio vede il DDT da solo il giorno dopo.",
        14f, if (t.ddt != null) C.GREEN_INK else C.INK))
    val card = ui.card(18).apply { setPadding(ui.dp(12), ui.dp(2), ui.dp(10), ui.dp(2)) }
    for ((k, x) in Transfers.ddtRows(t).withIndex()) {
        if (k > 0) card.addView(ui.divider())
        val r = ui.row()
        r.setPadding(0, ui.dp(10), 0, ui.dp(10))
        r.addView(ui.num(x.first.code.ifEmpty { x.first.ean }, 15f, C.INK), ui.lp(w = ui.dp(96)))
        r.addView(ui.text(x.first.name, 13f, C.MUTED).lines(2), ui.lp(w = 0, weight = 1f, start = 8))
        r.addView(ui.num("${x.second}", 17f, C.BLUE_INK), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        card.addView(r)
    }
    body.addView(card, ui.lp(top = 12))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    countBack = { showTransfers() }
    showFull(root, dark = true)
    countBack = { showTransfers() }
}

// ---------------------------------------------------------------- receive (receiving store)
internal fun MainActivity.showReceive(t: Transfer) {
    val d = ReceiveDraft(t.id, UUID.randomUUID().toString())
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("Da ${Transfers.store(t.from)}",
        listOfNotNull("${t.shipped.size} articoli", "${t.colli ?: 0} ${colli(t.colli ?: 0)}", t.ddt?.let { "DDT $it" }).joinToString(" · "), C.ON_NAVY_MUTED) { showTransfers() })
    val body = ui.col()
    body.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(16))
    body.addView(ui.text("Se è tutto a posto basta un tocco. Se qualcosa manca o è rotto, tocca (o leggi) quell'articolo.", 13f, C.MUTED), ui.lp(bottom = 8))
    val card = ui.card(18).apply { setPadding(ui.dp(10), ui.dp(2), ui.dp(8), ui.dp(2)) }
    val rows = HashMap<Int, FrameLayout>()
    for ((k, p) in t.shipped.withIndex()) {
        if (k > 0) card.addView(ui.divider(52))
        val f = FrameLayout(this)
        rows[p.i] = f
        card.addView(f)
    }
    body.addView(card)
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val bottom = ui.col()
    bottom.setBackgroundColor(Color.WHITE)
    bottom.elevation = ui.dpf(8f)
    bottom.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(14))
    val btn = FrameLayout(this)
    bottom.addView(btn)
    root.addView(bottom)

    lateinit var paint: (Int) -> Unit
    fun summary() {
        btn.removeAllViews()
        val n = d.differs(t)
        btn.addView(ui.primary(if (n == 0) "Tutto arrivato" else "Conferma · $n differenze", if (n == 0) C.GREEN else C.AMBER_INK, icon = Icons.CHECK) { askReceived(t, d) })
    }
    fun edit(i: Int) {
        val l = t.lines[i]
        val sent = t.picked?.getOrNull(i)?.qty ?: 0
        askNumber("${l.name.ifEmpty { l.ean }} · arrivati (spediti $sent)", d.gotOf(t, i)) { got ->
            d.got[i] = got
            if (got > 0) AlertDialog.Builder(this).setTitle("Ce ne sono di rotti?")
                .setItems(arrayOf("No", "Sì, scrivo quanti")) { _, w ->
                    if (w == 1) askNumber("Quanti rotti (su $got)?", d.damagedOf(i)) { x -> d.damaged[i] = x.coerceIn(0, got); paint(i); summary() }
                    else { d.damaged.remove(i); paint(i); summary() }
                }.setOnCancelListener { paint(i); summary() }.show()
            else { d.damaged.remove(i); paint(i); summary() }
        }
    }
    paint = { i ->
        val l = t.lines[i]
        val sent = t.picked?.getOrNull(i)?.qty ?: 0
        val got = d.gotOf(t, i)
        val dmg = d.damagedOf(i)
        val diff = got != sent || dmg > 0
        val fg = if (diff) C.AMBER_INK else C.INK
        val sub = if (diff) "Arrivati $got su $sent" + (if (dmg > 0) " · $dmg rotti" else "") else listOfNotNull(l.code.ifEmpty { null }, l.ean.ifEmpty { null }).joinToString(" · ")
        rows[i]?.let { f ->
            f.removeAllViews()
            f.addView(ui.listRow(ui.photo(l.ean, l.name, 40, fg), l.name.ifEmpty { l.ean }, sub, if (diff) C.AMBER_INK else C.MUTED, ui.num("$got", 16f, fg)) { edit(i) })
        }
    }
    for (p in t.shipped) paint(p.i)
    summary()
    countBack = { showTransfers() }
    showFull(root, dark = true)
    countBack = { showTransfers() }
    scanHook = hook@{ raw ->
        val i = Transfers.lineOf(t.lines, raw)
        if (i < 0 || rows[i] == null) { beep(Kind.UNKNOWN); toast("Non è in questo trasferimento"); return@hook true }
        beep(Kind.ORDER)
        edit(i)
        true
    }
}

private fun MainActivity.askReceived(t: Transfer, d: ReceiveDraft) {
    val who = EditText(this).apply {
        setText(api.counter)
        hint = "Chi ha ricevuto"
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    }
    val box = ui.col(20)
    val n = d.differs(t)
    box.addView(ui.text(if (n == 0) "Tutti i ${t.pickedPieces} pz sono arrivati." else "$n articoli diversi da quelli spediti: l'ufficio acquisti sistema il gestionale.", 14f, C.INK))
    box.addView(who, ui.lp(top = 12))
    AlertDialog.Builder(this).setTitle("Ricevuto da ${Transfers.store(t.from)}").setView(box)
        .setPositiveButton("Conferma") { _, _ ->
            val by = who.text.toString().trim()
            if (by.length < 2) { toast("Scrivi chi ha ricevuto"); return@setPositiveButton }
            api.counter = by
            val body = d.body(t, by)
            io.execute {
                val r = runCatching { api.receiveTransfer(t.id, body) }
                main.post {
                    val e = r.exceptionOrNull()
                    when {
                        e == null -> { beep(Kind.ORDER); toast("Ricevuto"); sync(quiet = true); showTransfers() }
                        e is ApiError && e.status == 401 -> unpaired()
                        else -> AlertDialog.Builder(this).setTitle("Non inviato")
                            .setMessage(if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                            .setPositiveButton("OK", null).show()
                    }
                }
            }
        }.setNegativeButton("Annulla", null).show()
}
