package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout

/**
 * An item that is in no Griglia (2026-12-30, boards AltriNonInGriglia … AltriSenzaGrigliaInviata): the store says whose it is and
 * how many boxes it wants, the office checks. The page is the item card (ItemSheet.showItem) with these pieces instead of the
 * verdict's: header, supplier card, buttons. What is sent and read: [Proposals].
 */
internal class Prop(val ean: String) {
    var card: ProductCard? = null
    var info: StoreInfo? = null
    var loading = true
    var failed = false
    /** Whose it is (the name in the store's lists, or the gestionale's when that supplier has no list). */
    var supplier = ""
    var grid = true
    var photo: ByteArray? = null
    /** «Proponi un altro»: the form again although the office said no. */
    var again = false
    /** The store's request of now (read again at every draw). */
    var request: ProductRequest? = null

    val erp get() = card?.supplier.orEmpty()
    fun noName() = if (loading) "Caricamento…" else "Articolo sconosciuto"
    /** What the page shows: the request sent, or the form. */
    val sent get() = request?.takeIf { it.status == "open" || it.status == "info" || !again && (Proposals.approved(it) || Proposals.refused(it)) }
}

private fun say(name: String) = Orders.name(shortSupplier(name))

/** [from] = the page under the card, when it was scanned there. */
internal fun MainActivity.openProposal(raw: String, after: () -> Unit, from: String? = null) {
    val ks = Catalog.keys(raw).ifEmpty { return }
    val known = catalog?.find(raw)
    val q = Prop(known?.ean ?: ks.first())
    fun item(name: String, pack: Double?) = Item(q.ean, name, 0, emptyList(), "", "", "", pack)
    fun pend(x: Pending?, i: Item?) = Pending(raw, Verdict(Kind.UNKNOWN, i, null), x?.boxes ?: 1, remind = false).also { it.prop = q; it.after = after; it.fresh = x == null }
    val first = pend(null, known?.let { item(it.name, it.pack) })
    pending = first
    beep(Kind.UNKNOWN)
    showItem()
    sheet.top()
    propLoad(q, ks) { c ->
        val cur = pending
        if (cur?.prop !== q) return@propLoad
        if (from != null && c != null && q.request == null && sheet.isOpen && Route.dropped(c.supplier, catalog?.supplierNames.orEmpty(), suppliers?.plans.orEmpty()))
            return@propLoad openOut(raw, c, from, after)
        val name = c?.name?.ifEmpty { null } ?: known?.name
        if (name != null) pending = pend(cur, item(name, c?.pack ?: known?.pack)).also { it.mode = cur.mode }
        if (sheet.isOpen) showItem()
    }
}

/** The product (name, supplier, this store's stock and sales) from the server. */
private fun MainActivity.propLoad(q: Prop, ks: List<String>, then: (ProductCard?) -> Unit) {
    q.loading = true; q.failed = false
    io.execute {
        val r = runCatching { (listOf(q.ean) + ks).distinct().firstNotNullOfOrNull { api.fetchProduct(it) } }
        main.post {
            if (isDestroyed) return@post
            q.loading = false
            q.failed = r.isFailure
            val c = r.getOrNull()
            q.card = c
            if (c != null) {
                q.info = catalog?.info(q.ean) ?: Products.stockInfo(c)
                if (q.supplier.isEmpty() && c.supplier.isNotBlank()) {
                    val p = Proposals.plan(suppliers?.plans.orEmpty(), c.supplier)
                    q.supplier = p?.name ?: shortSupplier(c.supplier)
                    q.grid = p != null
                }
            }
            then(c)
        }
    }
}

// ---------------------------------------------------------------- the header
private const val SLATE = 0xFF475569.toInt()
private const val WAIT = 0xFFB45309.toInt()

internal fun MainActivity.propHero(q: Prop): Hero {
    q.request = list.request(q.ean)?.takeIf { it.status != "cancelled" }
    val r = q.sent
    fun h(bg: Int, sub: Int, icon: Icons.Spec, title: String, line: String) = Hero(bg, Color.WHITE, sub, icon, title, line)
    if (r != null) {
        val t = Proposals.of(r)
        return when {
            r.status == "info" -> h(WAIT, 0xFFFFEDD5.toInt(), Icons.CHAT, "L'ufficio ti chiede", "Rispondi per andare avanti")
            Proposals.approved(r) -> h(C.GREEN, 0xFFD5F5E8.toInt(), Icons.CHECK, "In Griglia", "Aggiunto dall'ufficio · ${say(t!!.supplier)}")
            Proposals.refused(r) -> h(C.STONE, 0xFFE7E5E4.toInt(), Icons.CLOSE, "Non aggiunto", "L'ufficio ha controllato")
            t?.grid == true -> h(WAIT, 0xFFFFEDD5.toInt(), Icons.CLOCK, "In verifica", "Lo controlla l'ufficio")
            else -> h(WAIT, 0xFFFFEDD5.toInt(), Icons.CLOCK, "Richiesta inviata", "Ti risponde l'ufficio")
        }
    }
    return when {
        q.loading -> h(C.BLUE, 0xFFDCE6FF.toInt(), Icons.QUESTION, "Non in Griglia", "Cerco di chi è…")
        q.supplier.isNotEmpty() && !q.grid -> h(SLATE, 0xFFE2E8F0.toInt(), Icons.INFO, "Non ordinabile", "${say(q.supplier)} non è nelle liste del negozio")
        q.card == null && !q.failed && catalog?.find(q.ean) == null -> h(SLATE, 0xFFE2E8F0.toInt(), Icons.INFO, "Sconosciuto", "Se sai di chi è, proponilo")
        else -> h(C.BLUE, 0xFFDCE6FF.toInt(), Icons.QUESTION, "Non in Griglia", "Se sai di chi è, proponilo")
    }
}

// ---------------------------------------------------------------- the card
private fun MainActivity.card18(title: String? = null): LinearLayout = block(18).apply {
    setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    if (title != null) addView(ui.caption(title).apply { textSize = 12f })
}
private fun MainActivity.whose(name: String, sub: String = "", right: View? = null): View {
    val r = ui.row()
    r.addView(logo(name))
    val c = ui.col()
    c.addView(ui.text(say(name), 17f, C.INK, ui.bold).lines(2))
    if (sub.isNotEmpty()) c.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (right != null) r.addView(right, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, h = ui.dp(44), start = 10))
    return r
}
private fun MainActivity.boxesText(n: Int) = "$n ${colli(n)}"

/** The last delivery of the item, when this scanner knows it. */
private fun Prop.lastArrival(): String = info?.arrivals?.firstOrNull { !it.transfer }?.let { "ultimo arrivo ${it.dayText.take(5)}, ${SupplierOrders.num(it.qty)} pz" }.orEmpty()

internal fun MainActivity.propCard(p: Pending, target: String): View {
    val q = p.prop!!
    val r = q.sent
    if (r != null) return sentCard(q, r)
    val box = ui.col()
    if (q.failed) {
        val c = card18()
        c.addView(ui.text("Serve la connessione per vedere di chi è", 15f, C.AMBER_INK, ui.bold).lines(2))
        c.addView(actButton("Riprova", Icons.REFRESH, line = true) { openProposal(p.scan, p.after ?: { render() }) }.apply { minimumHeight = ui.dp(48) }, ui.lp(top = 10))
        box.addView(c, ui.lp(bottom = 8))
    }
    // an older plain request about this item (answered)
    q.request?.takeIf { Proposals.of(it) == null }?.let { requestBlock(box, target); box.addView(ui.spacer(8)) }
    val pick = { pickProposal(p) }
    val change = { ui.outline("Cambia", C.INK, C.LINE2) { pick() }.apply { contentDescription = "Cambia fornitore"; minimumWidth = ui.dp(88) } }
    if (q.supplier.isEmpty()) {
        val c = card18("Di quale fornitore è?")
        c.addView(actButton(if (q.loading) "Caricamento…" else "Scegli il fornitore", Icons.SEARCH, line = true) { pick() }, ui.lp(h = ui.dp(54), top = 10))
        c.addView(ui.text("Lo controlla l'ufficio, poi va nella tua lista.", 14f, C.MUTED).lines(2), ui.lp(top = 10))
        box.addView(c)
        return box
    }
    if (!q.grid) {
        val c = card18("Fornitore")
        c.addView(whose(q.supplier, q.lastArrival().replaceFirstChar { it.uppercase() }, change()), ui.lp(top = 10))
        c.addView(ui.text("Se ti serve, chiedilo all'ufficio.", 14f, C.INK).lines(2), ui.lp(top = 12))
        box.addView(c)
        return box
    }
    val c = card18("Di quale fornitore è?")
    c.addView(whose(q.supplier, right = change()), ui.lp(top = 10))
    val proof = propProof(q)
    fun said(t: String, icon: Icons.Spec, fg: Int, bg: Int) {
        val s = ui.row(Gravity.TOP)
        s.background = ui.bg(bg, 14)
        s.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        s.addView(ui.icon(icon, fg, 18, 2.4f))
        s.addView(ui.text(t, 14f, fg, ui.medium).lines(3), ui.lp(w = 0, weight = 1f, start = 10))
        c.addView(s, ui.lp(top = 12))
    }
    when (proof) {
        Proposals.Proof.SAME -> said("Risulta anche nel gestionale" + q.lastArrival().let { if (it.isEmpty()) "" else ": $it" }, Icons.CHECK, C.GREEN_INK, C.GREEN_SOFT)
        Proposals.Proof.OTHER -> said("Nel gestionale risulta ${say(q.erp)}. Serve una foto dell'etichetta.", Icons.ALERT, C.AMBER_INK, C.AMBER_SOFT)
        Proposals.Proof.NONE -> said("Nel gestionale non risulta di chi è. Serve una foto dell'etichetta.", Icons.ALERT, C.AMBER_INK, C.AMBER_SOFT)
    }
    if (proof != Proposals.Proof.SAME) {
        val done = q.photo != null
        val b = ui.row()
        b.background = ui.bg(if (done) C.GREEN_SOFT else C.CARD, 14, if (done) C.GREEN_SOFT else C.LINE2)
        b.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
        b.addView(ui.icon(if (done) Icons.CHECK else Icons.CAMERA, if (done) C.GREEN_INK else C.BLUE, 22, 2.2f))
        val t = ui.col()
        t.addView(ui.text(if (done) "Foto fatta" else "Fotografa l'etichetta", 15f, if (done) C.GREEN_INK else C.INK, ui.bold).oneLine())
        t.addView(ui.text(if (done) "Tocca per rifarla" else "Con il nome del fornitore o del produttore", 13f, if (done) C.GREEN_INK else C.MUTED).oneLine(), ui.lp(top = 1))
        b.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        b.contentDescription = if (done) "Rifai la foto" else "Fotografa l'etichetta"
        ui.tap(b, 14) {
            onPhoto = { x -> if (x != null) { q.photo = x; if (pending?.prop === q && sheet.isOpen) showItem() } }
            if (!Photos.take(this)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
        }
        c.addView(b, ui.lp(top = 10))
    }
    c.addView(ui.text("Lo controlla l'ufficio, poi va nella tua lista.", 14f, C.MUTED).lines(2), ui.lp(top = 12))
    box.addView(c)
    return box
}

private fun MainActivity.propProof(q: Prop) = Proposals.proof(suppliers?.plans.orEmpty(), q.supplier, q.erp)

/** Where the proposal is. */
private fun MainActivity.sentCard(q: Prop, r: ProductRequest): View {
    val t = Proposals.of(r)
    val n = r.boxes ?: 0
    if (t == null || r.status == "info") return ui.col().also { requestBlock(it, r.ean) }
    if (Proposals.refused(r)) {
        val c = card18("Risposta dell'ufficio")
        c.addView(ui.text(r.answer.ifEmpty { "Non si può aggiungere." }, 17f, C.INK, ui.bold), ui.lp(top = 8))
        c.addView(ui.text(listOf(whenSaid(r.handledAt), "proposto per ${say(t.supplier)}").filter { it.isNotEmpty() }.joinToString(" · "), 13f, C.MUTED).lines(2), ui.lp(top = 4))
        if (r.unseen) markRequestSeen(r)
        return c
    }
    val c = card18()
    c.addView(whose(t.supplier))
    val s = ui.col()
    s.setPadding(0, ui.dp(16), 0, 0)
    val ok = Proposals.approved(r)
    val steps = ArrayList<Step>()
    steps += Step(if (t.grid) "Proposto" else "Richiesta inviata", listOf(whenSaid(r.createdAt), if (n > 0) boxesText(n) else "").filter { it.isNotEmpty() }.joinToString(" · "), true, false)
    steps += Step("L'ufficio controlla", if (ok) whenSaid(r.handledAt) else "", ok, !ok)
    if (!t.grid) steps += Step("Risposta", "La trovi in «Ufficio»", false, false)
    else {
        val list = if (n > 0) "${boxesText(n)} ${if (n == 1) "va" else "vanno"} nella lista di ${say(t.supplier)}" else ""
        steps += Step("In Griglia", if (ok && n > 0 && Proposals.waiting(r)) "$list appena si aggiorna" else if (ok) "" else list, ok, false)
    }
    stepsCard(steps, s)
    c.addView(s)
    if (r.unseen) markRequestSeen(r)
    return c
}

// ---------------------------------------------------------------- the buttons
internal fun MainActivity.propActions(p: Pending, target: String, name: String, pack: Double?): View {
    val q = p.prop!!
    val c = ui.col()
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(12))
    val r = q.sent
    val row = ui.row()
    if (r != null) {
        val two: View? = when {
            r.status == "info" -> actButton("Rispondi all'ufficio", Icons.SEND) { replyOffice(r, name) }
            Proposals.refused(r) -> actButton("Proponi un altro") { q.again = true; q.photo = null; showItem(); if (Proposals.of(r)?.supplier == q.supplier) pickProposal(p) }
            else -> null
        }
        row.addView(actButton("OK", line = true) { done(null) }, ui.lp(w = 0, h = ui.dp(56), weight = 1f))
        if (two != null) row.addView(two, ui.lp(w = 0, h = ui.dp(56), weight = 2.2f, start = 10))
        c.addView(row)
        return c
    }
    val h = ui.row()
    h.addView(ui.caption("Quanti colli?").apply { textSize = 12f }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
    val note = ui.text("", 13f, C.INK, ui.bold).apply { gravity = Gravity.END }.oneLine()
    h.addView(note, ui.lp(w = 0, weight = 1f, start = 10))
    c.addView(h)
    fun paint() {
        note.text = when {
            p.boxes == 0 -> if (q.grid) "Solo il fornitore, senza ordine" else "Solo una richiesta"
            pack == null || pack <= 0 -> "Pezzi per collo: li conferma l'ufficio"
            else -> "${boxesText(p.boxes)} = ${SupplierOrders.num(pack * p.boxes)} pz"
        }
    }
    paint()
    val st = Stepper(ui, { p.boxes }, { p.boxes = it }, 0, 56, 26f, "Quanti colli?", onChange = { paint() }, onDone = { showItem() }, pill = true)
    row.addView(st.view, ui.fixed(156, 56))
    val why = when {
        q.loading -> "Un momento: cerco di chi è"
        q.supplier.isEmpty() -> "Scegli prima il fornitore"
        q.grid && q.photo == null && propProof(q) != Proposals.Proof.SAME -> "Serve una foto dell'etichetta"
        else -> null
    }
    row.addView(actButton(if (q.supplier.isEmpty() || q.grid) "Proponi" else "Chiedi", Icons.SEND, enabled = why == null) {
        if (why != null) return@actButton toast(why)
        val tag = Proposals.Tag(if (q.grid) q.supplier else say(q.supplier), q.grid)
        val v = catalog?.judge(p.scan)
        val kind = if (q.card == null && v?.item == null) "unknown" else "off"
        val b = p.boxes.takeIf { it > 0 }?.coerceAtMost(SupplierOrders.MAX)
        val shot = q.photo
        val said = if (q.card != null || v?.item != null) name else ""
        q.again = false
        sendRequest({ api.askOffice(target, said, kind, "other", b, Proposals.note(tag), shot) }, if (q.grid) "Proposto: lo controlla l'ufficio" else "Richiesta inviata")
    }, ui.lp(w = 0, h = ui.dp(56), weight = 1f, start = 10))
    c.addView(row, ui.lp(top = 12))
    return c
}

// ---------------------------------------------------------------- the choice
/** The store's suppliers, the gestionale's one first; while typing also the ones without a list (then it is only a request). */
private fun MainActivity.pickProposal(p: Pending) {
    val q = p.prop!!
    loadArrivals()
    val plans = suppliers?.plans.orEmpty().sortedBy { say(it.name) }
    val likely = Proposals.plan(plans, q.erp)
    val rest = Suppliers.list((arrivals?.suppliers.orEmpty() + arrivals?.open.orEmpty().map { it.supplier }).filter { it.isNotBlank() })
    val s = Sheet(ui, "Scegli il fornitore")
    val rows = ui.col()
    fun row(name: String, grid: Boolean, sub: String, last: Boolean) {
        val r = whose(name)
        r.setPadding(ui.dp(12), ui.dp(8), ui.dp(14), ui.dp(8))
        val c = (r as LinearLayout).getChildAt(1) as LinearLayout
        if (sub.isNotEmpty()) c.addView(ui.text(sub, 13f, if (grid) C.GREEN_INK else C.MUTED).oneLine(), ui.lp(top = 1))
        if (q.supplier == name) r.addView(ui.icon(Icons.CHECK, C.BLUE, 20, 2.6f), ui.fixed(20, 20, 8))
        r.contentDescription = say(name)
        ui.tap(r, 0) { r.haptic(); s.close(); if (q.supplier != name) q.photo = null; q.supplier = name; q.grid = grid; q.again = q.request != null; if (pending?.prop === q) showItem() }
        rows.addView(r)
        if (!last) rows.addView(hair(88))
    }
    fun fill(text: String) {
        rows.removeAllViews()
        val k = Dock.norm(text).replace(" ", "")
        val a = (listOfNotNull(likely) + plans.filter { it !== likely }).filter { k.isEmpty() || Dock.norm(it.name).replace(" ", "").contains(k) }
        val b = if (k.length < 2) emptyList() else Suppliers.find(rest, text).filter { Proposals.plan(plans, it.name) == null }.take(20)
        a.forEachIndexed { i, x -> row(x.name, true, if (x === likely) q.lastArrival().replaceFirstChar { it.uppercase() }.ifEmpty { "Risulta nel gestionale" } else "", i == a.size + b.size - 1) }
        b.forEachIndexed { i, x -> row(x.name, false, "Senza lista: chiedi all'ufficio", i == b.size - 1) }
        if (a.isEmpty() && b.isEmpty()) rows.addView(ui.text("Nessun fornitore trovato", 15f, C.MUTED).apply { setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(18)) })
    }
    val (box, field) = searchBox("Cerca fornitore", "") { fill(it) }
    (field as EditText).imeOptions = EditorInfo.IME_ACTION_DONE
    s.body.addView(box, ui.lp(h = ui.dp(48)))
    val card = block(18)
    card.addView(rows)
    s.body.addView(card, ui.lp(top = 12))
    fill("")
    // the keyboard comes only when the search is touched
    s.body.isFocusableInTouchMode = true
    s.body.requestFocus()
    s.show()
}

/** For the screenshots (TestHook.kt): the supplier as if picked, or the choice open. */
internal fun MainActivity.testProposal(name: String, choice: Boolean) {
    val p = pending ?: return
    val q = p.prop ?: return
    if (choice) return pickProposal(p)
    Proposals.plan(suppliers?.plans.orEmpty(), name)?.let { q.supplier = it.name; q.grid = true; showItem() }
}

// ---------------------------------------------------------------- the office said yes
/** The boxes of the approved items go in their supplier's list, once for all the scanners of the store. */
private val propPlaced = HashSet<Int>()
internal fun MainActivity.placeApproved() {
    if (!ORDERS_LIVE || isBms) return
    val v = suppliers ?: return
    val go = Proposals.toPlace(list.server?.requests.orEmpty().filter { it.id !in propPlaced }, v, { supCard(it)?.done != false }, System.currentTimeMillis())
    for (x in go) {
        propPlaced += x.request.id
        val n = x.request.boxes ?: continue
        if (supRow(x.key, x.item.ean)?.line == null) {
            supPut(x.key, x.item.ean, SLine(x.item.ean, x.item.name, n, true, "Proposto dal negozio", api.deviceName, System.currentTimeMillis()))
            supNews[x.key] = Said("Aggiunto alla lista ${Orders.name(v.plans.firstOrNull { it.key == x.key }?.name.orEmpty())}", "Ora è in Griglia · ${boxesText(n)} · ${x.item.name}")
        }
        markRequestSeen(x.request)
    }
}
