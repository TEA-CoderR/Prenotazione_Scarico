package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * «Trasferimenti» in the look of 2026-12-27 (data and rules in Transfers.kt, NewTransfer.kt; what they do is unchanged).
 *
 *   Home:    Da fare (prepare · DDT · arrived) · In corso (the drafts of this store, what is on its way) · I miei · Ultimi 7 giorni
 *   Prepare: scan an item = one piece in the box; tap a row for «tutti», a number or «non c'è»; «Pronto» asks boxes + who,
 *            then shows what to type in the DDT
 *   Receive: nothing to confirm; «Segnala» only for what is missing or broken
 *   New:     the draft (what each store gets, the products); a scan opens the product page (NewTransferScreen.showAlloc,
 *            unchanged); «Registra» writes one transfer per store
 */

// ---------------------------------------------------------------- pieces
/** A product in a card: photo · name · barcode (· stock) · more under it · something on the right. */
internal fun MainActivity.item5(ean: String, name: String, under: List<View> = emptyList(), trail: View? = null, photo: Int = 48, stock: Double? = null, faint: Boolean = false, onClick: (() -> Unit)? = null): LinearLayout {
    val r = ui.row()
    r.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    r.addView(v5.photo(ean, name, photo))
    val c = ui.col()
    c.addView(v5.text(name.ifEmpty { ean }, 14.5f, if (faint) K5.FAINT else K5.INK, 600, line = 1.1f).lines(3))
    if (ean.isNotEmpty() || stock != null) {
        val m = ui.row()
        if (ean.isNotEmpty()) m.addView(v5.mono(ean, 11.5f, 0xFFA0A6B1.toInt()))
        if (stock != null) m.addView(v5.text((if (ean.isNotEmpty()) " · " else "") + "Giacenza ${fmt(stock)}", 12f, if (stock <= 0) K5.RED else K5.GREY, 700).oneLine())
        c.addView(m, ui.lp(top = 2))
    }
    for (v in under) c.addView(v, (v.layoutParams as? LinearLayout.LayoutParams) ?: ui.lp(top = 2))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (trail != null) r.addView(trail, (trail.layoutParams as? LinearLayout.LayoutParams ?: ui.lp(w = ui.WRAP)).apply { marginStart = ui.dp(12) })
    if (onClick != null) ui.tap(r, 0) { onClick() }
    return r
}

/** «3 / 12»: the second number faint. */
private fun MainActivity.of5(a: Int, b: Int, color: Int): TextView {
    val s = android.text.SpannableString("$a / $b")
    s.setSpan(android.text.style.ForegroundColorSpan(0xFFA0A6B1.toInt()), "$a".length, s.length, 0)
    return v5.text(s, 17f, color, 800).oneLine()
}

/** A name to write: small capitals over a grey field. */
internal fun MainActivity.name5(box: LinearLayout, label: String?, value: String, hint: String, top: Int = 16): EditText {
    if (label != null) box.addView(v5.text(label.uppercase(), 12f, K5.GREY, 700, 0.04f), ui.lp(top = top, bottom = 6))
    val e = v5.edit(hint, value)
    e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    e.background = ui.bg(K5.CARD, 14)
    e.setPadding(ui.dp(16), 0, ui.dp(16), 0)
    box.addView(e, ui.lp(h = ui.dp(48)))
    return e
}

/** A grey button that cannot be used yet: a tap says why. */
internal fun MainActivity.notYet(label: String, why: String): View =
    v5.btn(label, K5.CARD) { toast(why) }.also { b -> for (k in 0 until b.childCount) (b.getChildAt(k) as? TextView)?.setTextColor(K5.FAINT) }

/** Small line under a dock button. */
internal fun MainActivity.dockNote(s: String): View = v5.text(s, 12f, K5.FAINT, 500).apply { gravity = Gravity.CENTER; layoutParams = ui.lp(top = 8) }

/** − [ n / of ] + as wide as the window; `put` changes it from outside. */
internal class Count5(private val a: MainActivity, var value: Int, private val min: Int, private val max: Int, of: Int? = null, h: Int = 56, private val onChange: (Int) -> Unit) {
    private val ui = a.ui
    private val num = a.v5.text("$value", if (h >= 56) 30f else 26f, K5.INK, 800)
    val view: LinearLayout = ui.row()
    init {
        fun key(d: Int): View = a.v5.text(if (d < 0) "−" else "+", 28f, K5.INK, 500).apply {
            gravity = Gravity.CENTER
            background = ui.bg(K5.CARD, 16)
            contentDescription = if (d < 0) "Meno" else "Più"
            ui.tap(this, 16) { put(value + d) }
        }
        view.addView(key(-1), ui.fixed(h, h))
        val mid = ui.row(Gravity.CENTER)
        mid.background = ui.bg(K5.CARD, 16)
        mid.addView(num)
        if (of != null) mid.addView(a.v5.text(" / $of", 18f, 0xFFA0A6B1.toInt(), 600))
        mid.contentDescription = "Quantità"
        mid.setOnClickListener { a.v5.askNumber("Quantità", null, value, min, max) { put(it) } }
        view.addView(mid, ui.lp(w = 0, h = ui.dp(h), weight = 1f, start = 10).apply { marginEnd = ui.dp(10) })
        view.addView(key(1), ui.fixed(h, h))
    }
    fun put(x: Int) { val y = x.coerceIn(min, max); if (y != value) { value = y; num.text = "$y"; num.haptic(); onChange(y) } }
}

/** Photo · name · a line: the top of the windows about one product. */
internal fun MainActivity.productHead(ean: String, name: String, sub: String, mono: Boolean = false): View {
    val h = ui.row()
    h.addView(v5.photo(ean, name, 48))
    val t = ui.col()
    t.addView(v5.text(name.ifEmpty { ean }, 16f, K5.INK, 700).lines(3))
    t.addView(if (mono) v5.mono(sub, 12f, 0xFFA0A6B1.toInt()) else v5.text(sub, 12.5f, K5.GREY, 500).lines(2), ui.lp(top = 1))
    h.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    return h
}

private fun MainActivity.shipText(t: Transfer): String = listOfNotNull(
    t.colli?.takeIf { it > 0 }?.let { "$it ${colli(it)}" },
    t.pallets?.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" },
).joinToString(" · ").ifEmpty { "0 colli" }

private fun dueText(t: Transfer) = t.due?.let {
    runCatching { "entro " + LocalDate.parse(it).format(DateTimeFormatter.ofPattern("EEE d/M", Locale.ITALY)) }.getOrNull()
}

/** Loading / no connection in a page. */
private fun MainActivity.failed5(body: LinearLayout, msg: String, again: () -> Unit) {
    body.addView(v5.empty(msg))
    body.addView(v5.pill("Riprova", K5.BLUE, K5.CARD, 38) { again() }, LinearLayout.LayoutParams(ui.WRAP, ui.dp(38)).apply { gravity = Gravity.CENTER_HORIZONTAL })
}

// ---------------------------------------------------------------- home
internal fun MainActivity.showTransfers() {
    val body = ui.col()
    val h = ui.row(Gravity.BOTTOM)
    h.setPadding(ui.dp(20), ui.dp(14), ui.dp(14), 0)
    h.addView(v5.big("Trasferimenti"), ui.lp(w = 0, weight = 1f))
    h.addView(v5.newPill { askNewDraft() }.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = 0 })
    body.addView(h)
    val box = ui.col()
    box.addView(v5.empty("Caricamento…"))
    body.addView(box)
    val f = v5.page(null, body, keep = "transfers", wrap = { PullFrame(this, it) { showTransfers() } })
    v5.open(f) { render() }
    f.addView(bottomNav())
    io.execute {
        val r = runCatching { api.fetchTransfers() }
        // the drafts being made here and «I miei trasferimenti» (an older server: none)
        val d = if (r.isSuccess) runCatching { api.fetchMade() }.getOrNull() else null
        main.post {
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            box.removeAllViews()
            if (e != null) return@post failed5(box, failText(e)) { showTransfers() }
            fillTransfers(box, r.getOrThrow(), d)
        }
    }
}

private fun MainActivity.fillTransfers(box: LinearLayout, v: TransferView, made: NMadeView?) {
    val toDo = v5.grp()
    fun add(g: Grp, icon: Icons.Spec, title: String, sub: String, color: Int = K5.MUT, trail: View? = null, tint: Int = K5.BLUE, on: () -> Unit) {
        val hot = color != K5.MUT
        g.addView(v5.row(v5.icon(icon, 24, tint), title, sub, trail, size = 15.5f, subColor = color, subWeight = if (hot) 600 else 400, titleLines = 2, onClick = on))
    }
    for (t in v.out.filter { it.status == "approved" }) {
        val d = PickDraft.load(api.pickDraft(t.id), t)
        val done = d?.let { x -> t.lines.indices.count { x.ok(t, it) } } ?: 0
        add(toDo, I5.BOX, "Prepara per ${Transfers.store(t.to)}", dueText(t) ?: "${t.lines.size} articoli · ${t.pieces} pz", if (t.due != null) K5.AMBER else K5.MUT,
            v5.text("$done/${t.lines.size}", 13f, K5.MUT, 700)) { showPick(t) }
    }
    for (t in v.out.filter { it.status == "picked" }) add(toDo, I5.EDIT, "DDT per ${Transfers.store(t.to)}", "Fai il DDT su ITO") { showDdt(t) }
    // nothing to confirm (2026-12-18): with the DDT it has arrived; only if something is missing or broken
    for (t in v.inc.filter { it.ddt != null }) add(toDo, I5.TRUCK, "Arrivato da ${Transfers.store(t.from)}", "Manca o è rotto qualcosa? Segnala") { showReceive(t) }
    if (toDo.childCount > 0) { box.addView(v5.sec("Da fare", "${toDo.childCount}")); box.addView(toDo, v5.grpLp()) }

    val now = v5.grp()
    for (d in made?.drafts.orEmpty().take(4)) add(now, if (d.mine || d.joined) I5.EDIT else I5.USER, draftTitle(d), draftLine(d), tint = if (d.mine || d.joined) K5.INK else K5.GREY) { openDraft(d) }
    for (t in v.inc.filter { it.ddt == null }) add(now, I5.TRUCK, "In arrivo da ${Transfers.store(t.from)}", "${t.shipped.size} articoli · aspetta il DDT", tint = K5.INK) { showReceive(t) }
    if (now.childCount > 0) { box.addView(v5.sec("In corso", "${now.childCount}")); box.addView(now, v5.grpLp()) }

    val more = v5.grp()
    val reg = made?.made.orEmpty()
    val open = reg.count { m -> m.stores.any { it.step == "ddt" } }
    val stale = reg.sumOf { m -> m.stores.count { it.stale } }
    add(more, I5.CLOCK, "I miei trasferimenti", when {
        made == null -> "Fatti da questo negozio"
        stale > 0 -> "$stale ${if (stale == 1) "lista" else "liste"} da riscaricare per ITO"
        open > 0 -> "$open in attesa del DDT"
        else -> "${reg.size} negli ultimi 30 giorni"
    }, if (stale > 0) K5.RED else K5.MUT, tint = K5.INK) { showMadeTransfers() }
    if (v.done.isNotEmpty()) add(more, I5.CAL, "Ultimi 7 giorni", "${v.done.size} " + if (v.done.size == 1) "trasferimento" else "trasferimenti", tint = K5.INK) { showLastWeek(v) }
    box.addView(more, v5.grpLp(22))
}

/** «Ultimi 7 giorni»: what left and what came, one line each. */
private fun MainActivity.showLastWeek(v: TransferView) {
    val g = v5.grp()
    for (t in v.done) {
        val out = t.from == v.store
        val state = when (t.status) { "received", "closed" -> "Ricevuto"; "cancelled" -> "Annullato"; "shipped" -> "In viaggio"; else -> "Preparato" }
        val sub = listOfNotNull(
            if (t.picked != null) "${t.pickedPieces} pz" else "${t.pieces} pz",
            t.ddt?.let { "DDT $it" },
            t.received?.let { g2 -> val d = g2.count { x -> x.damaged > 0 || x.got != (t.picked?.getOrNull(x.i)?.qty ?: 0) }; if (d > 0) "$d differenze" else null },
        ).joinToString(" · ")
        g.addView(v5.row(null, if (out) "Per ${Transfers.store(t.to)}" else "Da ${Transfers.store(t.from)}", sub, v5.state(state), size = 15f, chevron = out && t.picked != null,
            onClick = if (out && t.picked != null) ({ showDdt(t) }) else null))
    }
    val b = ui.col()
    b.addView(g, v5.grpLp(8))
    v5.open(v5.page(v5.hdr("Ultimi 7 giorni") { showTransfers() }, b, bottom = 30)) { showTransfers() }
}

// ---------------------------------------------------------------- the drafts
private fun draftTitle(d: NDraftSum): String = when {
    d.edits != null -> "Modifica" + if (d.name.isNotEmpty()) " · ${d.name}" else ""
    d.name.isNotEmpty() -> d.name
    d.mine || d.joined -> "Nuovo trasferimento"
    else -> "Di ${d.owner.ifEmpty { "un altro scanner" }}"
}

private fun draftLine(d: NDraftSum): String = listOfNotNull(
    when { d.mine -> null; d.joined -> "con ${d.owner}"; d.name.isNotEmpty() || d.edits != null -> "di ${d.owner.ifEmpty { "un altro scanner" }}"; else -> null },
    d.stores.joinToString(", ") { Transfers.store(it) }.ifEmpty { null } ?: "${d.articles} articoli", "${d.pieces} pz").joinToString(" · ")

/** Mine or joined: open it. Another scanner's: «Lavora insieme» first (so nobody adds to somebody's list by mistake). */
private fun MainActivity.openDraft(d: NDraftSum) {
    if (d.mine || d.joined) { NtState.id = d.id; NtState.draft = null; return showNewTransfer() }
    val (t, m) = if (d.free) "Continua questo trasferimento?" to "L'ha iniziato ${d.owner.ifEmpty { "un altro scanner" }} prima dell'aggiornamento: diventa di questo scanner."
    else "È il trasferimento di ${d.owner}" to "Vuoi aggiungere articoli insieme a ${d.owner}? Quello che scansioni finisce nella sua lista. Se no, fai un «Nuovo trasferimento» tuo."
    v5.ask(t, m, if (d.free) "Continua" else "Lavora insieme") {
        io.execute {
            val r = runCatching { api.joinDraft(d.id) }
            main.post {
                val e = r.exceptionOrNull()
                if (e == null) { NtState.id = d.id; NtState.draft = null; showNewTransfer() } else v5.notice("Non si può", failText(e))
            }
        }
    }
}

/** «Nuovo trasferimento»: who, and a name if they want one (else the list shows the date). */
private fun MainActivity.askNewDraft() {
    v5.sheet(null) { b, s ->
        b.addView(v5.text("Nuovo trasferimento", 20f, K5.INK, 800))
        b.addView(v5.text("Da $store · un trasferimento tuo, gli altri scanner non ci scrivono", 13f, K5.GREY, 500, line = 1.3f), ui.lp(top = 2))
        val who = name5(b, "Chi lo fa", api.counter, "Nome")
        val name = name5(b, "Nome (se vuoi)", "", "Es. Riordino Natale", 14)
        b.addView(v5.twoButtons("Annulla", { s.close() }, "Inizia", icon = I5.CHECK) {
            val by = who.text.toString().trim()
            if (by.length < 2) return@twoButtons toast("Scrivi chi lo fa")
            api.counter = by
            s.close()
            io.execute {
                val r = runCatching { api.newDraft(by, name.text.toString().trim().take(60)) }
                main.post {
                    val e = r.exceptionOrNull()
                    when {
                        e == null -> { NtState.id = r.getOrThrow(); NtState.draft = null; showNewTransfer() }
                        e is ApiError && e.status == 401 -> unpaired()
                        else -> v5.notice("Non iniziato", failText(e))
                    }
                }
            }
        }, ui.lp(top = 18))
    }
}

/** The draft: what each store gets · scan the next one / search · the products. */
internal fun MainActivity.showNewTransfer() {
    val headBox = FrameLayout(this)
    val body = ui.col()
    val bar = ui.col()
    fun paint(d: NDraft?, err: String?) {
        body.removeAllViews()
        bar.removeAllViews()
        headBox.removeAllViews()
        if (d == null) {
            headBox.addView(v5.hdr("Nuovo trasferimento", "Da $store") { showTransfers() })
            if (err != null) failed5(body, err) { showNewTransfer() } else body.addView(v5.empty("Caricamento…"))
            return
        }
        NtState.id = d.id ?: NtState.id
        // only the owner throws it away (kept 7 days); who joined only stops working on it
        val (label, q, m, b) = when {
            !d.mine -> listOf("Smetti di lavorarci", "Smettere di lavorarci?", "Il trasferimento resta a ${d.owner} con tutti gli articoli.", "Smetti")
            d.editing != null -> listOf("Lascia perdere la modifica", "Lasciare perdere la modifica?", "Resta valido quello registrato ${dayTime(d.editing.at)}: non cambia niente.", "Lascia perdere")
            else -> listOf("Butta via", "Buttare via questo trasferimento?", "Si può ripristinare per 7 giorni da «I miei trasferimenti».", "Butta via")
        }
        val dots = v5.ib(I5.DOTS, "Altro") {
            v5.choose(d.name.ifEmpty { "Nuovo trasferimento" }, null, listOf(Opt(label, icon = I5.X, danger = true) {
                v5.ask(q, m, b, K5.RED) {
                    io.execute {
                        val r = runCatching { api.clearNewDraft(d.id) }
                        main.post { if (r.isSuccess) { NtState.id = null; NtState.draft = null; showTransfers() } else v5.notice("Non fatto", failText(r.exceptionOrNull())) }
                    }
                }
            }))
        }
        val waiting = NtPending.count(d.id)
        headBox.addView(v5.hdr(when {
            d.editing != null -> "Modifica" + (if (d.name.isNotEmpty()) " · ${d.name}" else "")
            d.name.isNotEmpty() -> d.name
            else -> "Nuovo trasferimento"
        }, listOfNotNull(if (d.editing != null) "registrato ${dayTime(d.editing.at)}" else "Da $store",
            if (!d.mine) "con ${d.owner}" else api.counter.trim().ifEmpty { null }, waiting.takeIf { it > 0 }?.let { "$it da inviare" }).joinToString(" · "), dots) { showTransfers() })
        if (d.editing != null) {
            // a change of a registration: what is registered stays valid until «Aggiorna»
            val n = box5(18, 14)
            n.addView(v5.text(d.editing.locked?.let { "Non si può più aggiornare: $it" }
                ?: ("Vale quello registrato (${d.editing.pieces} pz per ${d.editing.stores.joinToString(" ") { NewTransfer.short(it) }}) finché non tocchi «Aggiorna»." +
                    if (d.editing.listed) " La lista era già scaricata: dopo, riscaricala." else ""), 13f, if (d.editing.locked != null) K5.RED else K5.BLUE, 600, line = 1.3f))
            body.addView(n, v5.grpLp(6))
        }
        // what each store gets, in one line
        val shops = ui.row()
        shops.background = ui.bg(K5.CARD, 22)
        shops.setPadding(ui.dp(6), ui.dp(14), ui.dp(6), ui.dp(14))
        val per = d.perStore().associateBy { it.first }
        NewTransfer.SHOPS.filter { it != d.store }.forEachIndexed { k, s ->
            if (k > 0) shops.addView(View(this).apply { setBackgroundColor(K5.DIV) }, LinearLayout.LayoutParams(ui.dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
            val got = per[s]
            val c = ui.col()
            c.gravity = Gravity.CENTER_HORIZONTAL
            c.addView(v5.text(Transfers.store(s), if (NewTransfer.SHOPS.size - 1 > 4 || resources.configuration.screenWidthDp < 380) 10f else 11.5f, if (got != null) v5.storeColor(NewTransfer.short(s)).first else 0xFFA0A6B1.toInt(), 800).oneLine(), ui.lp(w = ui.WRAP))
            c.addView(v5.text(got?.third?.toString() ?: "—", 22f, if (got != null) K5.INK else K5.CHEV, 800), ui.lp(w = ui.WRAP, top = 4))
            c.addView(v5.text(if (got != null) "pz · ${got.second} art." else "niente", 11.5f, K5.GREY, 500).oneLine(), ui.lp(w = ui.WRAP))
            shops.addView(c, ui.lp(w = 0, weight = 1f))
        }
        body.addView(shops, v5.grpLp(6))
        // scan the next one, or search it (a label that does not read)
        val none = d.lines.isEmpty()
        val scan = if (none) ui.col() else ui.row()
        scan.gravity = if (none) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        scan.background = ui.bg(0xFFEEF2FF.toInt(), 22)
        if (none) scan.setPadding(ui.dp(16), ui.dp(26), ui.dp(16), ui.dp(26)) else scan.setPadding(ui.dp(16), ui.dp(14), ui.dp(14), ui.dp(14))
        scan.addView(v5.icon(I5.SCAN, if (none) 44 else 26, K5.BLUE, 2f))
        val sc = ui.col()
        sc.addView(v5.text(if (none) "Scansiona un articolo" else "Scansiona il prossimo articolo", if (none) 18f else 15f, K5.INK, 700).apply { if (none) gravity = Gravity.CENTER })
        sc.addView(v5.text(if (none) "Poi scegli quanti pezzi dare a ogni negozio" else "Poi i pezzi per negozio", 12.5f, K5.MUT, 500).apply { if (none) gravity = Gravity.CENTER }, ui.lp(top = 2))
        scan.addView(sc, if (none) ui.lp(top = 12) else ui.lp(w = 0, weight = 1f, start = 12))
        val find = ui.row(Gravity.CENTER)
        find.background = ui.bg(Color.WHITE, 99)
        find.setPadding(ui.dp(14), 0, ui.dp(14), 0)
        find.addView(v5.icon(I5.SEARCH, 18, K5.BLUE, 2.2f))
        find.addView(v5.text("Cerca", 14f, K5.BLUE, 700), ui.lp(w = ui.WRAP, start = 6))
        find.contentDescription = "Cerca un articolo da trasferire"
        ui.tap(find, 99) { newTransferSearch() }
        scan.addView(find, LinearLayout.LayoutParams(ui.WRAP, ui.dp(38)).apply { if (none) topMargin = ui.dp(12) else marginStart = ui.dp(12) })
        body.addView(scan, v5.grpLp(10))
        // the products, the last scanned on top
        if (!none) {
            body.addView(v5.sec("Articoli · ${d.lines.size}", "resta qui"))
            val g = v5.grp()
            for (l in d.lines.asReversed()) {
                val left = l.left
                val tags = FlowLayout(this, ui.dp(6), ui.dp(6))
                for (s in NewTransfer.SHOPS) (l.alloc[s] ?: 0).let { n -> if (n > 0) tags.addView(v5.storeTag(NewTransfer.short(s), "$n")) }
                tags.layoutParams = ui.lp(top = 6)
                val under = arrayListOf<View>(tags)
                if (left != null && left < 0) under += v5.text("${fmt(-left)} pz più della giacenza (dati di ieri)", 12f, K5.RED, 600).apply { layoutParams = ui.lp(top = 5) }
                val r = ui.col()
                r.gravity = Gravity.END
                r.addView(v5.text(left?.let { "${fmt(it)} pz" } ?: "—", 17f, if (left == null) K5.CHEV else if (left < 0) K5.RED else K5.INK, 800), ui.lp(w = ui.WRAP))
                r.addView(v5.text("su ${l.stock?.let { fmt(it) } ?: "?"}", 11.5f, K5.GREY, 500), ui.lp(w = ui.WRAP))
                g.addView(item5(l.ean, l.name, under, r) { newTransferScan(l.ean) }.apply { gravity = Gravity.TOP })
            }
            body.addView(g, v5.grpLp())
        }
        val verb = if (d.editing != null) "Aggiorna" else "Registra"
        val ns = d.perStore().size
        bar.addView(v5.dock(when {
            none -> notYet(verb, "Scansiona almeno un articolo")
            waiting > 0 -> notYet("$verb · $ns negozi · ${d.pieces} pz", "Aspetta: ci sono pezzi non ancora inviati (Wi-Fi)")
            else -> v5.btn("$verb · $ns ${if (ns == 1) "negozio" else "negozi"} · ${d.pieces} pz") { askRegister(d) }
        }))
    }
    fun load() {
        // NtPage.reload outlives the page: after the activity was recreated (screen size, language…) the old one's
        // threads are gone — nothing to load there (2026-12-19, the screenshots: RejectedExecutionException)
        if (io.isShutdown) return
        io.execute {
            NtPending.flush(this)
            val r = runCatching { api.fetchNewDraft(NtState.id) }
            main.post {
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                NtState.draft = r.getOrNull()
                paint(r.getOrNull(), e?.let { failText(it) })
            }
        }
    }
    paint(NtState.draft, null)
    load()
    NtPage.reload = { load() }
    v5.open(v5.page(headBox, body, bar, keep = "newtr")) { showTransfers() }
    scanHook = { raw -> newTransferScan(raw); true }
}

/** «Registra» / «Aggiorna»: one transfer per store; who prepared it; then the DDT. */
internal fun MainActivity.askRegister(d: NDraft, asNew: Boolean = false) {
    val per = d.perStore()
    val edit = d.editing != null && !asNew
    v5.sheet(null) { b, s ->
        b.addView(v5.text(if (edit) "Aggiorna i trasferimenti" else "Registra i trasferimenti", 20f, K5.INK, 800))
        b.addView(v5.text("Da $store · ${d.lines.size} articoli · ${d.pieces} pz", 13f, K5.GREY, 500), ui.lp(top = 2))
        val c = v5.grp()
        for (p in per) {
            val (fg, bg) = v5.storeColor(NewTransfer.short(p.first))
            val lead = v5.text(NewTransfer.short(p.first), 14f, fg, 800).apply { gravity = Gravity.CENTER; background = ui.circle(bg); layoutParams = LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)) }
            c.addView(v5.row(lead, "Per ${Transfers.store(p.first)}", "${p.second} articoli · ${p.third} pz", size = 15f))
        }
        b.addView(c, ui.lp(top = 14))
        fun red(t: String) = b.addView(v5.text(t, 13f, K5.RED, 600, line = 1.35f), ui.lp(top = 12))
        val gone = d.editing?.stores.orEmpty().filter { st -> per.none { it.first == st } }
        if (edit && gone.isNotEmpty()) red("Non ricevono più niente: ${gone.joinToString(", ") { Transfers.store(it) }} (il loro trasferimento si annulla).")
        val low = d.lines.filter { (it.left ?: 0.0) < 0 }
        if (low.isNotEmpty()) red("${low.size} articoli: più pezzi della giacenza (dati di ieri). Controlla che ci siano davvero.")
        val who = name5(b, "Chi ha preparato", api.counter, "Nome", 14)
        b.addView(v5.text(when {
            edit && d.editing?.listed == true -> "Stessi trasferimenti, pezzi nuovi. La lista era già scaricata per ITO: riscaricala (il sito lo segna)."
            edit -> "Stessi trasferimenti (stessi numeri), pezzi nuovi."
            else -> "Dopo: sul sito del negozio o dal programma si scarica la lista di ogni negozio per ITO (DDT)."
        }, 12f, if (edit && d.editing?.listed == true) K5.RED else K5.GREY, 500, line = 1.35f), ui.lp(top = 8))
        b.addView(v5.twoButtons("Annulla", { s.close() }, "${if (edit) "Aggiorna" else "Registra"} ${per.size}", icon = I5.CHECK) {
            val by = who.text.toString().trim()
            if (by.length < 2) return@twoButtons toast("Scrivi chi ha preparato")
            api.counter = by
            val key = api.newDraftKey ?: UUID.randomUUID().toString().also { api.newDraftKey = it }
            s.close()
            io.execute {
                val r = runCatching { api.submitNewDraft(key, by, d.id, asNew) }
                main.post {
                    val e = r.exceptionOrNull()
                    when {
                        e == null -> {
                            api.newDraftKey = null
                            NtState.draft = null
                            NtState.id = null
                            beep(Kind.ORDER)
                            toast("${if (edit) "Aggiornati" else "Registrati"} ${r.getOrThrow()} trasferimenti")
                            showMadeTransfers()
                        }
                        e is ApiError && e.status == 401 -> unpaired()
                        e is ApiError && edit && e.code == "CONFLICT" -> {
                            api.newDraftKey = null
                            // the registration can no longer change (a store got the goods / the DDT): save it as a new one
                            v5.ask("Non si può aggiornare", (e.message ?: "") + "\nRegistrarlo come trasferimento nuovo?", "Registra nuovo") { askRegister(d, asNew = true) }
                        }
                        else -> {
                            if (e is ApiError) api.newDraftKey = null      // refused (not a network error): a new try gets a new key
                            v5.notice("Non registrato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: resta tutto salvato, riprova con il Wi-Fi.")
                        }
                    }
                }
            }
        }, ui.lp(top = 14))
    }
}

// ---------------------------------------------------------------- I miei trasferimenti
/** The drafts being made, what was registered (each store's step), what was thrown away (restorable). */
internal fun MainActivity.showMadeTransfers() {
    val body = ui.col()
    body.addView(v5.empty("Caricamento…"))
    v5.open(v5.page(v5.hdr("I miei trasferimenti", "Da $store · ultimi 30 giorni") { showTransfers() }, body, keep = "made", bottom = 40)) { showTransfers() }
    io.execute {
        val r = runCatching { api.fetchMade() }
        main.post {
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            body.removeAllViews()
            if (e != null) return@post failed5(body, failText(e)) { showMadeTransfers() }
            val v = r.getOrThrow()
            if (v.drafts.isNotEmpty()) {
                body.addView(v5.sec("In corso · ${v.drafts.size}"))
                val g = v5.grp()
                for (d in v.drafts) g.addView(v5.row(v5.icon(I5.BOX, 24, if (d.mine || d.joined) K5.AMBER else K5.GREY),
                    d.name.ifEmpty { if (d.edits != null) "Modifica" else "In corso" }.let { if (d.edits != null && d.name.isNotEmpty()) "Modifica · $it" else it },
                    listOfNotNull(when { d.mine -> null; d.joined -> "con ${d.owner}"; else -> "di ${d.owner.ifEmpty { "un altro scanner" }}" }, "${d.articles} articoli", "${d.pieces} pz",
                        d.stores.joinToString(" ") { NewTransfer.short(it) }.ifEmpty { null }).joinToString(" · "), size = 15f, chevron = false) { openDraft(d) })
                body.addView(g, v5.grpLp())
            }
            body.addView(v5.sec("Registrati · ${v.made.size}"))
            if (v.made.isEmpty()) body.addView(v5.note("Niente negli ultimi 30 giorni"))
            for (m in v.made) body.addView(madeCard(m), v5.grpLp().apply { bottomMargin = ui.dp(10) })
            if (v.deleted.isNotEmpty()) {
                body.addView(v5.sec("Buttati via · si possono ripristinare per 7 giorni", top = 12))
                val g = v5.grp()
                for (d in v.deleted) g.addView(v5.row(null, d.name.ifEmpty { "Trasferimento" }, "${d.articles} articoli · ${d.pieces} pz · ${dayTime(d.deletedAt ?: d.updatedAt)}",
                    v5.pill("Ripristina", K5.BLUE) {
                        io.execute {
                            val x = runCatching { api.restoreDraft(d.id) }
                            main.post { if (x.isSuccess) showMadeTransfers() else v5.notice("Non ripristinato", failText(x.exceptionOrNull())) }
                        }
                    }, size = 15f))
                body.addView(g, v5.grpLp())
            }
        }
    }
}

/** One registration: name (or date), who, each store with its step; tap = change it. */
private fun MainActivity.madeCard(m: NMade): View {
    val c = ui.col()
    c.background = ui.bg(K5.CARD, 22)
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    c.addView(v5.text(m.name.ifEmpty { "Trasferimento del ${dayTime(m.at)}" }, 15.5f, K5.INK, 700).oneLine())
    c.addView(v5.text(listOfNotNull(if (m.name.isNotEmpty()) dayTime(m.at) else null, m.by, "${m.pieces} pz",
        m.changedAt?.let { "modificato ${dayTime(it)}" }).joinToString(" · "), 12.5f, K5.GREY, 500).lines(2), ui.lp(top = 2))
    for (st in m.stores) {
        c.addView(View(this).apply { setBackgroundColor(K5.DIV) }, ui.lp(h = ui.dp(1), top = 10))
        val color = when { st.stale -> K5.RED; st.step == "ddt" -> K5.AMBER; st.step == "shipped" -> K5.BLUE; st.step == "received" -> K5.GREEN; else -> K5.GREY }
        val row = ui.row()
        row.addView(v5.storeTag(NewTransfer.short(st.to)))
        row.addView(v5.text(Transfers.store(st.to), 14f, K5.INK, 600).oneLine(), ui.lp(w = ui.WRAP, start = 10))
        row.addView(v5.text(if (st.step != "cancelled") " · ${st.pieces} pz" else "", 14f, K5.GREY, 500).oneLine(), ui.lp(w = 0, weight = 1f))
        row.addView(v5.text(NewTransfer.step(st).first, 12.5f, color, 600).oneLine(), ui.lp(w = ui.WRAP, start = 8))
        c.addView(row, ui.lp(top = 10))
    }
    when {
        m.editing != null -> c.addView(v5.text(if (m.editing.mine) "La stai modificando" else "La sta modificando ${m.editing.owner}", 12f, K5.BLUE, 600), ui.lp(top = 10))
        m.locked != null -> c.addView(v5.text("Non si può più modificare: ${m.locked.substringBefore(":")}", 12f, K5.FAINT, 500, line = 1.3f), ui.lp(top = 10))
    }
    ui.tap(c, 22) { madeActions(m) }
    return c
}

private fun MainActivity.madeActions(m: NMade) {
    val ed = m.editing
    when {
        ed != null -> openDraft(NDraftSum(ed.draft, m.name, ed.owner, ed.mine, false, false, m.key, 0, 0, emptyList(), 0, null))
        m.locked != null -> v5.notice("Non si può modificare", m.locked)
        else -> v5.sheet("Modifica il trasferimento", m.name.ifEmpty { dayTime(m.at) } + " · ${m.pieces} pz") { b, s ->
            b.addView(v5.text("Si apre un trasferimento «Modifica» con gli stessi articoli: cambi i pezzi, aggiungi articoli o negozi. " +
                "Finché non tocchi «Aggiorna» vale quello registrato (liste, DDT); se lasci perdere non cambia niente.", 14f, K5.MUT, 500, line = 1.4f), ui.lp(top = 10))
            if (m.stores.any { it.step == "ddt" }) b.addView(v5.text("Se la lista è già in ITO: dopo «Aggiorna» scaricala di nuovo (te lo ricorda il sito).", 13f, K5.RED, 600, line = 1.35f), ui.lp(top = 10))
            val who = name5(b, "Chi modifica", api.counter, "Nome", 14)
            b.addView(v5.twoButtons("Annulla", { s.close() }, "Modifica", icon = I5.CHECK) {
                val by = who.text.toString().trim()
                if (by.length < 2) return@twoButtons toast("Scrivi chi modifica")
                api.counter = by
                s.close()
                io.execute {
                    val r = runCatching { api.editMade(m.key, by) }
                    main.post {
                        val e = r.exceptionOrNull()
                        if (e == null) { NtState.id = r.getOrThrow(); NtState.draft = null; showNewTransfer() } else v5.notice("Non si può modificare", failText(e))
                    }
                }
            }, ui.lp(top = 18))
        }
    }
}

// ---------------------------------------------------------------- prepare (sending store)
/** From how many lines the «Prepara» page has the search. */
private const val PICK_SEARCH_FROM = 8

internal fun MainActivity.showPick(t: Transfer) {
    val d = PickDraft.load(api.pickDraft(t.id), t) ?: PickDraft(t, UUID.randomUUID().toString())
    fun save() = api.savePickDraft(t.id, d.save())
    val order = Transfers.route(t.lines)
    var cur = -1
    val rows = HashMap<Int, FrameLayout>()
    val sections = ArrayList<Pair<View, List<Int>>>()
    val body = ui.col()
    body.addView(v5.info("Leggi un pezzo = 1 pz nella scatola", "Leggi un pezzo = 1 pz nella scatola.\nTocca la riga per «tutti», un numero o «non c'è».", K5.MUT, 13.5f), ui.lp(top = 4, start = 20))
    if (!t.note.isNullOrEmpty()) body.addView(v5.text("Nota dell'ufficio: ${t.note}", 13.5f, K5.AMBER, 600, line = 1.3f), ui.lp(top = 8, start = 20).apply { marginEnd = ui.dp(20) })
    for ((dept, idx) in order.groupBy { t.lines[it].dept }) {
        val sec = ui.col()
        sec.addView(v5.sec(dept.ifEmpty { "Altro" }.lowercase().replaceFirstChar { it.uppercase() } + " · ${idx.size}"))
        val g = v5.grp()
        for (i in idx) FrameLayout(this).let { rows[i] = it; g.addView(it) }
        sec.addView(g, v5.grpLp())
        sections += sec to idx
        body.addView(sec)
    }

    // a long list: the magnifier of the header opens a field under it
    val head = ui.col()
    var find: View? = null
    if (t.lines.size > PICK_SEARCH_FROM) {
        val hay = t.lines.map { ListSearch.hay(it.name, it.ean, it.code, it.dept) }
        val none = v5.note("").apply { visibility = View.GONE }
        body.addView(none, 1)
        val (strip, field) = v5.search("Cerca un articolo da preparare") { q ->
            var found = 0
            for ((i, f) in rows) {
                val on = q.isBlank() || ListSearch.matches(hay[i], q)
                f.visibility = if (on) View.VISIBLE else View.GONE
                if (on) found++
            }
            for ((sec, idx) in sections) sec.visibility = if (idx.any { rows[it]?.visibility == View.VISIBLE }) View.VISIBLE else View.GONE
            none.text = "Nessun articolo con «${q.trim()}»"
            none.visibility = if (found == 0) View.VISIBLE else View.GONE
        }
        strip.visibility = View.GONE
        find = v5.ib(I5.SEARCH, "Cerca un articolo da preparare") {
            if (strip.visibility == View.GONE) { strip.visibility = View.VISIBLE; field.requestFocus(); field.post { showKeyboard(field) } }
            else { field.setText(""); hideKeyboard(field); focusSink(); strip.visibility = View.GONE }
        }
        head.addView(strip, ui.lp(h = ui.dp(46), start = 16, bottom = 6).apply { marginEnd = ui.dp(16) })
    }
    head.addView(v5.hdr("Prepara per ${Transfers.store(t.to)}", listOfNotNull(dueText(t), "${t.lines.size} articoli", "${t.pieces} pz").joinToString(" · "), find) { showTransfers() }, 0)

    val bar = ui.col()
    lateinit var paint: (Int) -> Unit
    fun summary() {
        val ok = t.lines.indices.count { d.ok(t, it) }
        bar.removeAllViews()
        val pr = ui.row()
        pr.addView(v5.bar(ok, t.lines.size), ui.lp(w = 0, h = ui.dp(6), weight = 1f))
        pr.addView(v5.text("$ok / ${t.lines.size} articoli", 13f, K5.INK, 700), ui.lp(w = ui.WRAP, start = 10))
        pr.layoutParams = ui.lp(bottom = 10)
        val left = d.left(t)
        bar.addView(v5.dock(pr, if (left > 0) notYet("Ancora $left " + if (left == 1) "articolo" else "articoli", "Prepara tutti gli articoli o scegli perché mancano")
            else v5.btn("Pronto · chiudi le scatole") { showReady(t, d) }, dockNote("Si può finire anche più tardi: resta salvato")))
    }
    paint = { i ->
        val l = t.lines[i]
        val f = rows[i]!!
        f.removeAllViews()
        val done = d.complete(t, i)
        val short = !done && d.ok(t, i)
        val under = if (short) listOf(v5.text((Transfers.REASONS[d.reason[i]] ?: "Manca") + (if (d.qty[i] > 0) " · nel DDT ${d.qty[i]} su ${l.qty}" else " · nessuno nel DDT"), 12f, K5.AMBER, 600)) else emptyList()
        val r = item5(l.ean, l.name, under, if (done) v5.icon(I5.CHECK, 24, K5.GREEN, 2.6f) else of5(d.qty[i], l.qty, if (short) K5.AMBER else if (d.qty[i] > 0) K5.BLUE else K5.CHEV),
            stock = l.stock, faint = done) { lineMenu(t, d, i) { save(); paint(i); summary() } }
        if (i == cur && !done) r.setBackgroundColor(0xFFEEF2FF.toInt())
        f.addView(r)
    }
    for (i in t.lines.indices) paint(i)
    summary()

    var scroll: android.widget.ScrollView? = null
    v5.open(v5.page(head, body, bar, keep = "pick:${t.id}", wrap = { scroll = it; it })) { showTransfers() }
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
        rows[i]?.let { v ->
            scroll?.post {
                val r = android.graphics.Rect(0, 0, v.width, v.height)
                scroll?.offsetDescendantRectToMyCoords(v, r)
                scroll?.smoothScrollTo(0, maxOf(0, r.top - ui.dp(120)))
            }
        }
        true
    }
    // automatic screenshots: open the window of the first line
    val first = order.firstOrNull()
    when (TestHook.open.also { TestHook.open = null }) {
        "menu" -> if (first != null) main.postDelayed({ lineMenu(t, d, first) { save(); paint(first); summary() } }, 600)
        "short" -> if (first != null) { d.set(t, first, 2); main.postDelayed({ lineMenu(t, d, first) {} }, 600) }
    }
}

/** Tap on a line: − n + already on «all» · fewer → «why are they missing?» appears under it · Conferma. */
private fun MainActivity.lineMenu(t: Transfer, d: PickDraft, i: Int, after: () -> Unit) {
    val l = t.lines[i]
    val keys = Transfers.REASONS.keys.toList()
    var why: String? = d.reason[i]
    v5.sheet(null) { b, s ->
        b.addView(productHead(l.ean, l.name, l.ean, mono = true))
        b.addView(v5.text("Quanti ne hai messi nella scatola?", 13.5f, K5.MUT, 500), ui.lp(top = 18, bottom = 10))
        val whyBox = ui.col()
        val btn = FrameLayout(this)
        lateinit var c: Count5
        fun chip(label: String, on: Boolean, f: () -> Unit): View = v5.text(label, 13.5f, if (on) Color.WHITE else K5.MUT, 600).lines(2).apply {
            gravity = Gravity.CENTER
            setPadding(ui.dp(8), 0, ui.dp(8), 0)
            background = ui.bg(if (on) K5.BLUE else K5.CARD, 99)
            contentDescription = label
            ui.tap(this, 99, on) { f() }
        }
        fun paint() {
            val n = c.value
            val short = n < l.qty
            whyBox.removeAllViews()
            whyBox.visibility = if (short) View.VISIBLE else View.GONE
            if (short) {
                whyBox.addView(v5.text("Perché ne mancano?", 13.5f, K5.AMBER, 700), ui.lp(top = 16, bottom = 8))
                val r = ui.row()
                keys.forEachIndexed { k, key -> r.addView(chip(Transfers.REASONS[key] ?: key, why == key) { why = key; paint() }, ui.lp(w = 0, h = ui.dp(40), weight = 1f, start = if (k > 0) 8 else 0)) }
                whyBox.addView(r)
            }
            val label = when { !short -> "Conferma · tutti ${l.qty} pz"; n == 0 -> "Conferma · nessuno"; else -> "Conferma · $n su ${l.qty}" }
            btn.removeAllViews()
            btn.addView(if (short && why == null) notYet(label, "Scegli perché ne mancano") else v5.btn(label, if (short) K5.AMBER else K5.BLUE, I5.CHECK) {
                s.close()
                if (short) { d.set(t, i, n); d.reason[i] = why; d.checked[i] = true } else d.all(t, i)
                after()
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(52)))
        }
        c = Count5(this, if (d.checked[i] || d.qty[i] > 0) d.qty[i] else l.qty, 0, l.qty, l.qty) { paint() }
        b.addView(c.view)
        val quick = ui.row()
        quick.addView(chip("Nessuno", false) { c.put(0) }, ui.lp(w = 0, h = ui.dp(34), weight = 1f))
        quick.addView(chip("Tutti · ${l.qty}", false) { c.put(l.qty) }, ui.lp(w = 0, h = ui.dp(34), weight = 1f, start = 8))
        b.addView(quick, ui.lp(top = 10))
        b.addView(whyBox)
        b.addView(btn, ui.lp(top = 18))
        paint()
    }
}

/** «Pronto da spedire»: how many boxes, who, what is missing; then send. */
internal fun MainActivity.showReadyTest(t: Transfer, d: PickDraft) = showReady(t, d)

private fun MainActivity.showReady(t: Transfer, d: PickDraft) {
    var colli = if (d.pieces() > 0) maxOf(if ((t.pallets ?: 0) > 0) 0 else 1, t.colli ?: 1) else 0
    var pallets = t.pallets ?: 0
    val shorts = t.lines.indices.filter { !d.complete(t, it) }
    val found = t.lines.indices.count { d.qty[it] > 0 }
    val body = ui.col()
    if (d.pieces() > 0) {
        body.addView(v5.sec("Come lo spedisci?"))
        val g = v5.grp()
        g.addView(v5.row(null, "Bancali", "Se va su bancale", v5.stepper(pallets) { pallets = it }))
        g.addView(v5.row(null, "Colli", "Scatole", v5.stepper(colli) { colli = it }))
        body.addView(g, v5.grpLp())
    } else body.addView(v5.text("Non hai trovato niente: l'ufficio acquisti lo vedrà e annullerà il trasferimento.", 14f, K5.AMBER, 600, line = 1.35f), ui.lp(top = 12, start = 20).apply { marginEnd = ui.dp(20) })
    body.addView(v5.sec("Chi ha preparato"))
    val whoBox = ui.col()
    val who = name5(whoBox, null, api.counter, "Nome")
    body.addView(whoBox, v5.grpLp())
    if (shorts.isNotEmpty()) {
        body.addView(v5.sec("Mancano · l'ufficio acquisti lo vede", "${shorts.size}", K5.AMBER))
        val g = v5.grp()
        for (i in shorts) {
            val l = t.lines[i]
            g.addView(item5(l.ean, l.name, listOf(v5.text((Transfers.REASONS[d.reason[i]] ?: "Manca") + " · " + (if (d.qty[i] > 0) "nel DDT ${d.qty[i]} su ${l.qty}" else "nessuno nel DDT"), 12.5f, K5.AMBER, 600)), photo = 44))
        }
        body.addView(g, v5.grpLp())
    }
    val g = v5.grp()
    val r = v5.row(v5.icon(I5.EDIT, 22, K5.INK, 1.8f), "Dopo: il DDT su ITO", size = 15f)
    (r.getChildAt(1) as LinearLayout).addView(v5.info("Sito del negozio → ITO", "Sul sito del negozio, «Trasferimenti»: scarica la lista e importala in ITO per fare il DDT. Il DDT va con la merce.", K5.MUT, 13.5f), ui.lp(top = 2))
    g.addView(r)
    body.addView(g, v5.grpLp(18))

    val send = v5.btn(if (d.pieces() > 0) "Spedisci" else "Invia all'ufficio") {
        val by = who.text.toString()
        val miss = d.missing(t, colli, by, pallets)
        if (miss != null) return@btn toast(miss)
        api.counter = by.trim()
        val b = d.body(by, colli, pallets)
        io.execute {
            val x = runCatching { api.pickTransfer(t.id, b); api.fetchTransfers() }
            main.post {
                val e = x.exceptionOrNull()
                when {
                    e == null -> {
                        api.savePickDraft(t.id, null)
                        beep(Kind.ORDER)
                        sync(quiet = true)
                        val sent = x.getOrThrow().out.firstOrNull { it.id == t.id } ?: x.getOrThrow().done.firstOrNull { it.id == t.id }
                        if (sent != null && sent.pickedPieces > 0) showDdt(sent) else showTransfers()
                    }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> v5.notice("Non inviato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: quello che hai preparato resta salvato, riprova con il Wi-Fi.")
                }
            }
        }
    }
    v5.open(v5.page(v5.hdr("Pronto da spedire", "Per ${Transfers.store(t.to)} · $found articoli · ${d.pieces()} pz" + (if (shorts.isNotEmpty()) " · ${shorts.size} non trovati" else "")) { showPick(t) },
        body, v5.dock(send))) { showPick(t) }
}

// ---------------------------------------------------------------- what to type in the ERP DDT
internal fun MainActivity.showDdt(t: Transfer) {
    val body = ui.col()
    val st = box5(18, 16)
    if (t.ddt != null) st.addView(v5.text("L'ufficio ha visto il DDT ${t.ddt}", 14f, K5.GREEN, 600))
    else st.addView(v5.info("Fai il DDT su ITO · sito del negozio",
        "Sul sito del negozio, «Trasferimenti»: scarica la lista e importala in ITO per fare il DDT da ${Transfers.store(t.from)} a ${Transfers.store(t.to)}. Il DDT va con la merce.", K5.INK, 14f))
    body.addView(st, v5.grpLp(6))
    val rows = Transfers.ddtRows(t)
    body.addView(v5.sec("Da scrivere nel DDT", "${rows.size}"))
    val g = v5.grp()
    for (x in rows) g.addView(item5(x.first.ean, x.first.name, trail = v5.text("${x.second} pz", 16f, K5.INK, 800).oneLine()))
    body.addView(g, v5.grpLp())
    v5.open(v5.page(v5.hdr("DDT per ${Transfers.store(t.to)}", "${t.shipped.size} articoli · ${t.pickedPieces} pz · ${t.colli ?: 0} ${colli(t.colli ?: 0)}") { showTransfers() }, body, bottom = 40)) { showTransfers() }
}

// ---------------------------------------------------------------- receive (receiving store)
internal fun MainActivity.showReceive(t: Transfer) {
    val d = ReceiveDraft(t.id, UUID.randomUUID().toString())
    val sentAll = t.pickedPieces
    // what was counted is only sent with «Conferma»: leaving with counts asks first (2026-12-12)
    fun leave() {
        if (d.got.isEmpty() && d.damaged.isEmpty()) return showTransfers()
        v5.ask("Uscire senza confermare?", "I pezzi contati non sono ancora stati inviati: uscendo si perdono.", "Esci", K5.RED, "Resta") { showTransfers() }
    }
    val body = ui.col()
    val top = ui.row()
    top.background = ui.bg(K5.CARD, 24)
    top.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(18))
    val nc = ui.col()
    nc.gravity = Gravity.CENTER_HORIZONTAL
    nc.minimumWidth = ui.dp(70)
    val big = v5.text("$sentAll", 40f, K5.GREEN, 800, -0.03f).apply { includeFontPadding = false }
    nc.addView(big, ui.lp(w = ui.WRAP))
    nc.addView(v5.text("di $sentAll pz", 12f, K5.GREY, 500), ui.lp(w = ui.WRAP, top = 4))
    top.addView(nc, ui.lp(w = ui.WRAP))
    top.addView(View(this).apply { setBackgroundColor(K5.DIV) }, LinearLayout.LayoutParams(ui.dp(1), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    val mc = ui.col()
    val headline = v5.text("", 16f, K5.INK, 700)
    mc.addView(headline)
    mc.addView(v5.text("Non è obbligatorio. Se qualcosa manca o è rotto, tocca o leggi l'articolo e invia.", 12.5f, K5.GREY, 500, line = 1.3f), ui.lp(top = 3))
    top.addView(mc, ui.lp(w = 0, weight = 1f))
    body.addView(top, v5.grpLp(8))
    body.addView(v5.sec("Articoli", "${t.shipped.size}"))
    val g = v5.grp()
    val rows = HashMap<Int, FrameLayout>()
    for (p in t.shipped) FrameLayout(this).let { rows[p.i] = it; g.addView(it) }
    body.addView(g, v5.grpLp())
    val bar = ui.col()
    lateinit var paint: (Int) -> Unit
    fun summary() {
        val n = d.differs(t)
        big.text = "${t.shipped.sumOf { d.gotOf(t, it.i) - d.damagedOf(it.i) }}"
        big.setTextColor(if (n == 0) K5.GREEN else K5.AMBER)
        headline.text = if (n == 0) "Tutto come spedito" else "$n " + (if (n == 1) "differenza" else "differenze")
        bar.removeAllViews()
        bar.addView(v5.dock(v5.btn(if (n == 0) "Tutto arrivato" else "Segnala · $n " + (if (n == 1) "differenza" else "differenze"), if (n == 0) K5.GREEN else K5.AMBER, I5.CHECK) { askReceived(t, d) },
            dockNote("Tocca un articolo per scrivere quanti ne sono arrivati e se ce ne sono di rotti")))
    }
    fun edit(i: Int) = receiveEdit(t, d, i) { paint(i); summary() }
    paint = { i ->
        val l = t.lines[i]
        val sent = t.picked?.getOrNull(i)?.qty ?: 0
        val got = d.gotOf(t, i)
        val dmg = d.damagedOf(i)
        val under = listOfNotNull(
            if (got < sent) v5.text("Mancano ${sent - got}", 12f, K5.AMBER, 600) else if (got > sent) v5.text("${got - sent} in più", 12f, K5.BLUE, 600) else null,
            if (dmg > 0) v5.text("$dmg rotti / non vendibili", 12f, K5.RED, 600) else null)
        rows[i]?.let { f ->
            f.removeAllViews()
            f.addView(item5(l.ean, l.name, under, of5(got, sent, if (got != sent) K5.AMBER else K5.INK), stock = l.stock) { edit(i) })
        }
    }
    for (p in t.shipped) paint(p.i)
    summary()
    v5.open(v5.page(v5.hdr("Segnala · da ${Transfers.store(t.from)}", listOfNotNull(t.ddt?.let { "DDT $it" }, "${t.shipped.size} articoli", shipText(t)).joinToString(" · ")) { leave() }, body, bar)) { leave() }
    scanHook = hook@{ raw ->
        val i = Transfers.lineOf(t.lines, raw)
        if (i < 0 || rows[i] == null) { beep(Kind.UNKNOWN); toast("Non è in questo trasferimento"); return@hook true }
        beep(Kind.ORDER)
        edit(i)
        true
    }
    if (TestHook.open.also { TestHook.open = null } == "got") t.shipped.firstOrNull()?.let { x -> main.postDelayed({ edit(x.i) }, 600) }
}

/** Receiving one line: how many arrived and how many of them are broken, in one window. */
private fun MainActivity.receiveEdit(t: Transfer, d: ReceiveDraft, i: Int, after: () -> Unit) {
    val l = t.lines[i]
    val sent = t.picked?.getOrNull(i)?.qty ?: 0
    v5.sheet(null) { b, s ->
        b.addView(productHead(l.ean, l.name, l.ean + " · spediti $sent pz"))
        lateinit var bad: Count5
        val got = Count5(this, d.gotOf(t, i), 0, 9999, h = 52) { n -> if (bad.value > n) bad.put(n) }
        bad = Count5(this, d.damagedOf(i), 0, 9999, h = 52) { n -> if (n > got.value) bad.put(got.value) }
        b.addView(v5.text("Arrivati", 13.5f, K5.MUT, 500), ui.lp(top = 18, bottom = 8))
        b.addView(got.view)
        b.addView(v5.text("Di cui rotti / non vendibili", 13.5f, K5.MUT, 500), ui.lp(top = 16, bottom = 8))
        b.addView(bad.view)
        b.addView(v5.btn("Conferma", K5.BLUE, I5.CHECK) {
            s.close()
            d.got[i] = got.value
            if (bad.value > 0) d.damaged[i] = bad.value.coerceAtMost(got.value) else d.damaged.remove(i)
            after()
        }, ui.lp(h = ui.dp(52), top = 18))
    }
}

private fun MainActivity.askReceived(t: Transfer, d: ReceiveDraft) {
    val n = d.differs(t)
    v5.sheet(null) { b, s ->
        b.addView(v5.text(if (n == 0) "Tutto arrivato da ${Transfers.store(t.from)}?" else "Segnalare $n " + (if (n == 1) "differenza" else "differenze") + "?", 20f, K5.INK, 800))
        t.ddt?.let { b.addView(v5.text("DDT $it", 13f, K5.GREY, 500), ui.lp(top = 2)) }
        b.addView(v5.text(if (n == 0) "Tutti i ${t.pickedPieces} pz sono arrivati." else "$n articoli diversi da quelli spediti: l'ufficio acquisti sistema il gestionale.", 14.5f, K5.INK, 500, line = 1.35f), ui.lp(top = 12))
        val who = name5(b, "Chi ha ricevuto", api.counter, "Nome", 14)
        b.addView(v5.twoButtons("Indietro", { s.close() }, if (n == 0) "Conferma" else "Invia all'ufficio", if (n == 0) K5.GREEN else K5.AMBER, icon = I5.CHECK) {
            val by = who.text.toString().trim()
            if (by.length < 2) return@twoButtons toast("Scrivi chi ha ricevuto")
            api.counter = by
            s.close()
            val send = d.body(t, by)
            io.execute {
                val r = runCatching { api.receiveTransfer(t.id, send) }
                main.post {
                    val e = r.exceptionOrNull()
                    when {
                        e == null -> { beep(Kind.ORDER); toast(if (n == 0) "Grazie" else "Inviato all'ufficio acquisti"); sync(quiet = true); showTransfers() }
                        e is ApiError && e.status == 401 -> unpaired()
                        else -> v5.notice("Non inviato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                    }
                }
            }
        }, ui.lp(top = 16))
    }
}
