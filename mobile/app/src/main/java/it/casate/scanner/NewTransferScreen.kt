package it.casate.scanner

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * «Nuovo trasferimento» (NewTransfer.kt): the page with a draft — what each store gets, the scanned products —
 * scanning opens the product (stock and sales of every store) with a stepper per store; «Registra» writes the
 * transfers, which then wait in «Pronti · manca il DDT» like the ones from the office.
 * Every scanner makes its own drafts (2026-12-13): another scanner adds to one only after «Lavora insieme», and only
 * its owner throws it away. «I miei trasferimenti» lists the drafts and what was registered, store by store; a
 * registration not received yet can be changed («Modifica»): «Aggiorna» rewrites it in one go.
 */
private object NtState {
    /** the draft on screen (null = this scanner's newest: an old server) */
    var id: Int? = null
    var draft: NDraft? = null
    /** The barcode of the last scan: only its product is opened (older answers are dropped). */
    var want: String? = null
    /** The product page on screen: saves what is not saved yet (before a new scan or going back). */
    var leave: (() -> Unit)? = null
}

private fun MainActivity.who(): String = api.counter.trim()

private fun MainActivity.failText(e: Throwable?) = if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

/** The block on «Trasferimenti»: start one, the drafts being made in this store, «I miei trasferimenti». */
internal fun MainActivity.newTransferCard(v: NMadeView?): View {
    val box = ui.col()
    box.addView(ui.primary("Nuovo trasferimento", C.VIOLET, icon = Icons.PLUS) { askNewDraft() })
    for (d in v?.drafts.orEmpty().take(4)) box.addView(draftCard(d), ui.lp(top = 10))
    val made = v?.made.orEmpty()
    val open = made.count { m -> m.stores.any { it.step == "ddt" } }
    val stale = made.sumOf { m -> m.stores.count { it.stale } }
    val c = ui.card(18)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
    val r = ui.row()
    r.addView(ui.iconBadge(Icons.LIST, C.CANVAS, C.INK, 40, 20, 2.2f), ui.fixed(40, 40))
    val tc = ui.col()
    tc.addView(ui.text("I miei trasferimenti", 15f, C.INK, ui.bold).oneLine())
    tc.addView(ui.text(when {
        v == null -> "Fatti da questo negozio"
        stale > 0 -> "$stale ${if (stale == 1) "lista" else "liste"} da riscaricare per ITO"
        open > 0 -> "$open in attesa del DDT · ${made.size} negli ultimi 30 giorni"
        else -> "${made.size} negli ultimi 30 giorni"
    }, 12f, if (stale > 0) C.RED_INK else C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
    r.addView(ui.text("›", 22f, C.FAINT))
    c.addView(r)
    ui.tap(c, 18) { showMadeTransfers() }
    box.addView(c, ui.lp(top = 10))
    return box
}

/** A draft being made: mine (amber), another scanner's (white, «di Anna»), a change of a registration (violet). */
private fun MainActivity.draftCard(d: NDraftSum): View {
    val edit = d.edits != null
    val c = ui.card(22, C.CARD, if (edit) C.VIOLET else if (d.mine || d.joined) C.AMBER_LINE else C.LINE)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
    val r = ui.row()
    r.addView(ui.iconBadge(if (edit) Icons.EDIT else Icons.BOX, if (edit) C.VIOLET_SOFT else C.AMBER_SOFT, if (edit) C.VIOLET_INK else C.AMBER_INK, 46, 22, 2.2f), ui.fixed(46, 46))
    val tc = ui.col()
    val title = d.name.ifEmpty { if (edit) "Modifica" else "In corso" }
    tc.addView(ui.text(if (edit && d.name.isNotEmpty()) "Modifica · $title" else title, 16f, C.INK, ui.bold).oneLine())
    val whose = when { d.mine -> null; d.joined -> "con ${d.owner}"; else -> "di ${d.owner.ifEmpty { "un altro scanner" }}" }
    tc.addView(ui.text(listOfNotNull(whose, "${d.articles} articoli", "${d.pieces} pz", d.stores.joinToString(" ") { NewTransfer.short(it) }.ifEmpty { null })
        .joinToString(" · "), 13f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
    c.addView(r)
    ui.tap(c, 22) { openDraft(d) }
    return c
}

/** Mine or joined: open it. Another scanner's: «Lavora insieme» first (so nobody adds to somebody's list by mistake). */
private fun MainActivity.openDraft(d: NDraftSum) {
    if (d.mine || d.joined) { NtState.id = d.id; NtState.draft = null; return showNewTransfer() }
    val (t, m) = if (d.free) "Continua questo trasferimento?" to "L'ha iniziato ${d.owner.ifEmpty { "un altro scanner" }} prima dell'aggiornamento: diventa di questo scanner."
    else "È il trasferimento di ${d.owner}" to "Vuoi aggiungere articoli insieme a ${d.owner}? Quello che scansioni finisce nella sua lista. Se no, fai un «Nuovo trasferimento» tuo."
    ui.ask(t, m, if (d.free) "Continua" else "Lavora insieme", C.VIOLET, Icons.CHECK) {
        io.execute {
            val r = runCatching { api.joinDraft(d.id) }
            main.post {
                val e = r.exceptionOrNull()
                if (e == null) { NtState.id = d.id; NtState.draft = null; showNewTransfer() } else ui.notice("Non si può", failText(e))
            }
        }
    }
}

/** «Nuovo trasferimento»: who, and a name if they want one (else the list shows the date). */
private fun MainActivity.askNewDraft() {
    val s = Sheet(ui, "Nuovo trasferimento", "Da $store · un trasferimento tuo, gli altri scanner non ci scrivono")
    s.body.addView(ui.caption("Chi lo fa"))
    val who = field(api.counter, "Nome")
    s.body.addView(who, ui.lp(top = 6))
    s.body.addView(ui.caption("Nome (se vuoi)"), ui.lp(top = 14))
    val name = field("", "Es. Riordino Natale")
    s.body.addView(name, ui.lp(top = 6))
    s.buttons("Inizia", C.VIOLET, Icons.CHECK) {
        val by = who.text.toString().trim()
        if (by.length < 2) return@buttons toast("Scrivi chi lo fa")
        api.counter = by
        s.close()
        io.execute {
            val r = runCatching { api.newDraft(by, name.text.toString().trim().take(60)) }
            main.post {
                val e = r.exceptionOrNull()
                when {
                    e == null -> { NtState.id = r.getOrThrow(); NtState.draft = null; showNewTransfer() }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> ui.notice("Non iniziato", failText(e))
                }
            }
        }
    }
    s.show()
}

/** «I miei trasferimenti»: drafts being made, what was registered (each store's step), thrown away (restorable). */
internal fun MainActivity.showMadeTransfers() {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("I miei trasferimenti", "Da $store · ultimi 30 giorni", C.MUTED) { showTransfers() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
    body.addView(ui.text("Caricamento…", 14f, C.MUTED), ui.lp(top = 20))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    showFull(root, dark = false) { showTransfers() }
    io.execute {
        val r = runCatching { api.fetchMade() }
        main.post {
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            body.removeAllViews()
            if (e != null) {
                body.addView(ui.text(failText(e), 14f, C.RED_INK), ui.lp(top = 20))
                body.addView(ui.outline("Riprova", C.BLUE_INK) { showMadeTransfers() }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
                return@post
            }
            val v = r.getOrThrow()
            if (v.drafts.isNotEmpty()) {
                body.addView(ui.caption("In corso · ${v.drafts.size}"), ui.lp(top = 14))
                for (d in v.drafts) body.addView(draftCard(d), ui.lp(top = 8))
            }
            body.addView(ui.caption("Registrati · ${v.made.size}"), ui.lp(top = 18))
            if (v.made.isEmpty()) body.addView(ui.text("Niente negli ultimi 30 giorni", 14f, C.MUTED), ui.lp(top = 8))
            for (m in v.made) body.addView(madeCard(m), ui.lp(top = 8))
            if (v.deleted.isNotEmpty()) {
                body.addView(ui.caption("Buttati via · si possono ripristinare per 7 giorni"), ui.lp(top = 18))
                for (d in v.deleted) {
                    val c = ui.card(18)
                    c.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
                    val row = ui.row()
                    val tc = ui.col()
                    tc.addView(ui.text(d.name.ifEmpty { "Trasferimento" }, 15f, C.INK, ui.bold).oneLine())
                    tc.addView(ui.text("${d.articles} articoli · ${d.pieces} pz · ${dayTime(d.deletedAt ?: d.updatedAt)}", 12f, C.MUTED).oneLine())
                    row.addView(tc, ui.lp(w = 0, weight = 1f))
                    row.addView(ui.outline("Ripristina", C.BLUE_INK) {
                        io.execute {
                            val x = runCatching { api.restoreDraft(d.id) }
                            main.post { if (x.isSuccess) showMadeTransfers() else ui.notice("Non ripristinato", failText(x.exceptionOrNull())) }
                        }
                    }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
                    c.addView(row)
                    body.addView(c, ui.lp(top = 8))
                }
            }
        }
    }
}

/** One registration: name (or date), who, each store with its step; tap = what to do with it. */
private fun MainActivity.madeCard(m: NMade): View {
    val c = ui.card(20)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
    c.addView(ui.text(m.name.ifEmpty { "Trasferimento del ${dayTime(m.at)}" }, 16f, C.INK, ui.bold).oneLine())
    c.addView(ui.text(listOfNotNull(if (m.name.isNotEmpty()) dayTime(m.at) else null, m.by, "${m.pieces} pz",
        m.changedAt?.let { "modificato ${dayTime(it)}" }).joinToString(" · "), 12f, C.MUTED).oneLine(), ui.lp(top = 2))
    for (st in m.stores) {
        val (label, ink, soft) = NewTransfer.step(st)
        val row = ui.row()
        val (sInk, sSoft, _) = NewTransfer.colors(st.to)
        row.addView(ui.chip(NewTransfer.short(st.to), sInk, sSoft, 12f), LinearLayout.LayoutParams(ui.dp(44), LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(ui.text(Transfers.store(st.to) + if (st.step != "cancelled") " · ${st.pieces} pz" else "", 13f, C.INK).oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
        row.addView(ui.chip(label, ink, soft, 12f))
        c.addView(row, ui.lp(top = 8))
    }
    when {
        m.editing != null -> c.addView(ui.text(if (m.editing.mine) "La stai modificando" else "La sta modificando ${m.editing.owner}", 12f, C.VIOLET_INK, ui.bold), ui.lp(top = 8))
        m.locked != null -> c.addView(ui.text("Non si può più modificare: ${m.locked.substringBefore(":")}", 12f, C.MUTED), ui.lp(top = 8))
    }
    ui.tap(c, 20) { madeActions(m) }
    return c
}

private fun MainActivity.madeActions(m: NMade) {
    val ed = m.editing
    when {
        ed != null -> openDraft(NDraftSum(ed.draft, m.name, ed.owner, ed.mine, false, false, m.key, 0, 0, emptyList(), 0, null))
        m.locked != null -> ui.notice("Non si può modificare", m.locked)
        else -> {
            val s = Sheet(ui, "Modifica il trasferimento", m.name.ifEmpty { dayTime(m.at) } + " · ${m.pieces} pz")
            s.body.addView(ui.text("Si apre un trasferimento «Modifica» con gli stessi articoli: cambi i pezzi, aggiungi articoli o negozi. " +
                "Finché non tocchi «Aggiorna» vale quello registrato (liste, DDT); se lasci perdere non cambia niente.", 14f, C.INK))
            if (m.stores.any { it.step == "ddt" }) s.body.addView(ui.text("Se la lista è già in ITO: dopo «Aggiorna» scaricala di nuovo (te lo ricorda il sito).", 13f, C.RED_INK, ui.bold), ui.lp(top = 10))
            s.body.addView(ui.caption("Chi modifica"), ui.lp(top = 14))
            val who = field(api.counter, "Nome")
            s.body.addView(who, ui.lp(top = 6))
            s.buttons("Modifica", C.VIOLET, Icons.EDIT) {
                val by = who.text.toString().trim()
                if (by.length < 2) return@buttons toast("Scrivi chi modifica")
                api.counter = by
                s.close()
                io.execute {
                    val r = runCatching { api.editMade(m.key, by) }
                    main.post {
                        val e = r.exceptionOrNull()
                        if (e == null) { NtState.id = r.getOrThrow(); NtState.draft = null; showNewTransfer() } else ui.notice("Non si può modificare", failText(e))
                    }
                }
            }
            s.show()
        }
    }
}

internal fun MainActivity.showNewTransfer() {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val head = ui.col()
    head.setBackgroundColor(Color.WHITE)
    head.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    val hr = ui.row()
    hr.addView(roundBack { showTransfers() }, ui.fixed(40, 40))
    val hc = ui.col()
    val title = ui.text("Nuovo trasferimento", 18f, C.INK, ui.bold).oneLine()
    hc.addView(title)
    val sub = ui.text("Da $store · scansiona un articolo", 12f, C.MUTED).oneLine()
    hc.addView(sub, ui.lp(top = 1))
    hr.addView(hc, ui.lp(w = 0, weight = 1f, start = 12))
    head.addView(hr)
    root.addView(head)
    root.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))
    val body = ui.col()
    // a label that does not read (2026-12-23, the store): the round search button of the other pages, by name or code
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(16 + 64))
    val stage = FrameLayout(this)
    stage.addView(ScrollView(this).apply { addView(body) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    stage.addView(searchButton("Cerca un articolo da trasferire") { newTransferSearch() },
        FrameLayout.LayoutParams(ui.dp(Finder.SIZE), ui.dp(Finder.SIZE), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, ui.dp(Finder.MARGIN), ui.dp(Finder.MARGIN))
        })
    root.addView(stage, ui.lp(h = 0, weight = 1f))
    val bottom = dock()
    val bar = ui.row()
    bottom.addView(bar)
    root.addView(bottom)

    fun paint(d: NDraft?, err: String?) {
        body.removeAllViews()
        bar.removeAllViews()
        if (d == null) {
            body.addView(ui.text(err ?: "Caricamento…", 14f, if (err != null) C.RED_INK else C.MUTED), ui.lp(top = 20))
            if (err != null) body.addView(ui.outline("Riprova", C.BLUE_INK) { showNewTransfer() }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
            return
        }
        NtState.id = d.id ?: NtState.id
        title.text = when {
            d.editing != null -> "Modifica" + (if (d.name.isNotEmpty()) " · ${d.name}" else "")
            d.name.isNotEmpty() -> d.name
            else -> "Nuovo trasferimento"
        }
        sub.text = listOfNotNull(
            if (d.editing != null) "registrato ${dayTime(d.editing.at)}" else "Da $store",
            if (!d.mine) "con ${d.owner}" else null,
            if (d.lines.isEmpty()) "scansiona un articolo" else "${d.lines.size} articoli · ${d.pieces} pz",
            NtPending.count(d.id).takeIf { it > 0 }?.let { "$it da inviare" },
        ).joinToString(" · ")
        if (d.editing != null) {
            // a change of a registration: what is registered stays valid until «Aggiorna»
            val n = ui.card(16, C.VIOLET_SOFT, C.VIOLET_SOFT)
            n.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            n.addView(ui.text(d.editing.locked?.let { "Non si può più aggiornare: $it" }
                ?: ("Vale quello registrato (${d.editing.pieces} pz per ${d.editing.stores.joinToString(" ") { NewTransfer.short(it) }}) finché non tocchi «Aggiorna»." +
                    if (d.editing.listed) " La lista era già scaricata: dopo, riscaricala." else ""),
                13f, if (d.editing.locked != null) C.RED_INK else C.VIOLET_INK, ui.bold))
            body.addView(n, ui.lp(top = 12))
        }
        // what each store gets
        body.addView(ui.caption("Per negozio"), ui.lp(top = 14))
        val grid = ui.col()
        // the stores two by two, the BMS warehouse on a line of its own
        val (bms, others) = d.targets.partition { it == Bms.STORE }
        val per = d.perStore().associateBy { it.first }
        for (pair in others.chunked(2) + bms.map { listOf(it) }) {
            val r = ui.row(Gravity.TOP)
            for ((k, s) in pair.withIndex()) {
                val (ink, soft, strong) = NewTransfer.colors(s)
                val got = per[s]
                val c = ui.card(16, if (got != null) soft else C.CARD, if (got != null) strong else C.LINE)
                c.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                c.addView(ui.text(Transfers.store(s), 14f, ink, ui.bold).oneLine())
                c.addView(ui.text(if (got != null) "${got.second} articoli · ${got.third} pz" else "niente", 13f, if (got != null) C.INK else C.FAINT).oneLine(), ui.lp(top = 2))
                r.addView(c, ui.lp(w = 0, weight = 1f, start = if (k > 0) 8 else 0))
            }
            if (pair.size == 1 && pair[0] != Bms.STORE) r.addView(View(this), ui.lp(w = 0, weight = 1f, start = 8))
            grid.addView(r, ui.lp(top = if (grid.childCount > 0) 8 else 0))
        }
        body.addView(grid, ui.lp(top = 8))
        // the products
        if (d.lines.isEmpty()) {
            val e = ui.col(24)
            e.gravity = Gravity.CENTER_HORIZONTAL
            e.addView(ui.iconBadge(Icons.SCAN, C.VIOLET_SOFT, C.VIOLET, 72, 36, 2.4f), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            e.addView(ui.text("Scansiona un articolo", 18f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
            e.addView(ui.text("Poi scegli quanti pezzi dare a ogni negozio", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
            body.addView(e, ui.lp(top = 24))
        } else {
            val h = ui.row()
            h.addView(ui.caption("Articoli · ${d.lines.size}"), ui.lp(w = 0, weight = 1f))
            h.addView(ui.text("resta qui", 12f, C.MUTED))
            body.addView(h, ui.lp(top = 20))
            val card = ui.card(20)
            card.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(2))
            // the last scanned on top
            for ((k, l) in d.lines.asReversed().withIndex()) {
                if (k > 0) card.addView(ui.divider(64))
                card.addView(lineRow(d, l))
            }
            body.addView(card, ui.lp(top = 8))
        }
        // only the owner throws it away (kept 7 days); who joined only stops working on it
        val (label, q, m, b) = when {
            !d.mine -> listOf("Smetti di lavorarci", "Smettere di lavorarci?", "Il trasferimento resta a ${d.owner} con tutti gli articoli.", "Smetti")
            d.editing != null -> listOf("Lascia perdere la modifica", "Lasciare perdere la modifica?", "Resta valido quello registrato ${dayTime(d.editing.at)}: non cambia niente.", "Lascia perdere")
            else -> listOf("Butta via", "Buttare via questo trasferimento?", "Si può ripristinare per 7 giorni da «I miei trasferimenti».", "Butta via")
        }
        run {
            body.addView(ui.ghost(label, C.RED_INK) {
                ui.ask(q, m, b, C.RED, Icons.CLOSE) {
                    io.execute {
                        val r = runCatching { api.clearNewDraft(d.id) }
                        main.post { if (r.isSuccess) { NtState.id = null; NtState.draft = null; showTransfers() } else ui.notice("Non fatto", failText(r.exceptionOrNull())) }
                    }
                }
            }, ui.lp(top = 14))
        }
        bar.addView(ui.primary("${if (d.editing != null) "Aggiorna" else "Registra"} · ${NewTransfer.whoGets(d.perStore().map { it.first })}", C.VIOLET, d.lines.isNotEmpty() && NtPending.count(d.id) == 0,
            whyDisabled = { toast(if (NtPending.count(d.id) > 0) "Aspetta: ci sono pezzi non ancora inviati (Wi-Fi)" else "Scansiona almeno un articolo") }) { askRegister(d) }, ui.lp(w = 0, weight = 1f))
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
    scanHook = { raw -> newTransferScan(raw); true }
    showFull(root, dark = false) { showTransfers() }
    scanHook = { raw -> newTransferScan(raw); true }
}

/** The search page for this transfer: the product chosen opens like a scan (what each store gets). */
internal fun MainActivity.newTransferSearch() = showSearchPage(back = { showNewTransfer() }) { ean, failed -> newTransferScan(ean, failed) }

internal object NtPage {
    var reload: (() -> Unit)? = null
}

private fun MainActivity.lineRow(d: NDraft, l: NLine): View {
    val r = ui.row(Gravity.TOP)
    r.setPadding(0, ui.dp(10), 0, ui.dp(10))
    r.addView(ui.photo(l.ean, l.name, 52, C.MUTED), ui.fixed(52, 52))
    val c = ui.col()
    c.addView(ui.text(l.name.ifEmpty { l.ean }, 15f, C.INK, ui.bold).oneLine())
    c.addView(ui.codeText(l.ean), ui.lp(top = 2))
    val chips = ui.row()
    for (s in NewTransfer.SHOPS + Bms.STORE) {
        val n = l.alloc[s] ?: 0
        if (n <= 0) continue
        val (ink, soft, _) = NewTransfer.colors(s)
        chips.addView(ui.chip("${NewTransfer.short(s)} $n", ink, soft, 12f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(4) })
    }
    c.addView(chips, ui.lp(top = 6))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    val left = l.left
    val lc = ui.col()
    lc.gravity = Gravity.END
    lc.addView(ui.num(left?.let { "${fmt(it)} pz" } ?: "—", 16f, when {
        left == null -> C.FAINT
        left < 0 -> C.RED_INK
        else -> C.INK
    }))
    lc.addView(ui.text("su ${l.stock?.let { fmt(it) } ?: "?"}", 11f, C.MUTED))
    r.addView(lc, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    ui.tap(r, 12) { newTransferScan(l.ean) }
    return r
}

private fun fmt(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)

/**
 * A scan in «Nuovo trasferimento»: the product page (like «Scheda prodotto» of Oggi) with a stepper per store.
 * It is a page, not a window: every scan (also the second, third…) goes to the page and opens the next product,
 * whatever way the scanner sends the code. Scans that arrive while a product is still loading are not lost: the
 * last one wins. failed = nothing was opened (unknown, no connection).
 */
internal fun MainActivity.newTransferScan(raw: String, failed: () -> Unit = {}) {
    val ean = Catalog.keys(raw).firstOrNull() ?: raw.trim()
    if (ean.isEmpty()) return failed()
    NtState.leave?.invoke()          // what the page on screen has not saved yet goes first (same queue)
    NtState.want = ean
    io.execute {
        val card = runCatching { api.fetchProduct(ean) }
        NtPending.flush(this)
        val draft = runCatching { api.fetchNewDraft(NtState.id) }
        main.post {
            if (NtState.want != ean) return@post       // a newer scan is on its way
            val e = card.exceptionOrNull() ?: draft.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e != null) { failed(); beep(Kind.UNKNOWN); return@post ui.notice("Serve la connessione", "Per vedere le giacenze dei negozi serve il Wi-Fi.").let { } }
            val d = draft.getOrThrow()
            NtState.draft = d
            val c = card.getOrNull()
            val old = d.find(ean)
            if (c == null && old == null) {
                failed()
                beep(Kind.UNKNOWN)
                ui.notice("Articolo sconosciuto", "$ean non è nel catalogo pubblicato dall'ufficio: non si può trasferire da qui.")
                return@post
            }
            beep(Kind.ORDER)
            showAlloc(ean, c, old, d)
        }
    }
}

/** Pieces per box: the DETERSIVI catalog first (the same number as the list), then the published product table. */
internal fun MainActivity.boxSize(ean: String, card: ProductCard?): Double? =
    (packOf(ean) ?: card?.pack)?.takeIf { it > 0 && it <= 1000 }

private fun MainActivity.showAlloc(ean: String, card: ProductCard?, old: NLine?, d: NDraft) {
    val name = card?.name?.ifEmpty { null } ?: old?.name ?: ean
    val code = card?.code ?: old?.code ?: ""
    val dept = card?.dept ?: old?.dept ?: ""
    val mine = card?.stock?.firstOrNull { it.mine }?.qty ?: card?.stock?.firstOrNull { it.code == d.store }?.qty ?: old?.stock
    // this store's own sales (30 days): to decide how much to keep
    val mySold = (card?.sales?.firstOrNull { it.mine } ?: card?.sales?.firstOrNull { it.code == d.store })?.d30
    val pack = boxSize(ean, card)
    val vals = LinkedHashMap<Int, Int>()
    for (s in d.targets) vals[s] = old?.alloc?.get(s) ?: 0

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val back = { NtState.leave?.invoke(); NtState.leave = null; showNewTransfer() }
    root.addView(header("Nuovo trasferimento", "Da $store · leggi il prossimo articolo", C.MUTED) { back() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))

    // hero, as on «Scheda prodotto»: photo, department · supplier, name, barcode; the pieces per box under them
    val hero = ui.card(22)
    hero.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    val hr = ui.row(Gravity.TOP)
    hr.addView(ui.photo(ean, name, 80, C.MUTED), ui.fixed(80, 80))
    val ht = ui.col()
    listOfNotNull(card?.dept?.ifEmpty { null }, card?.supplier?.ifEmpty { null }?.let { shortSupplier(it) }).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
        ht.addView(ui.text(it.uppercase(), 11f, C.BLUE_INK, ui.bold).apply { letterSpacing = 0.06f }.oneLine())
    }
    ht.addView(ui.text(name, 18f, C.INK, ui.bold).lines(3), ui.lp(top = 2))
    ht.addView(ui.codeText(ean), ui.lp(top = 4))
    hr.addView(ht, ui.lp(w = 0, weight = 1f, start = 14))
    hero.addView(hr)
    // as on «Scheda prodotto»: the price on the left, the pieces per box on the right («—» = not written in the ERP)
    val pr = ui.row(Gravity.BOTTOM)
    val price = card?.promo?.takeIf { it > 0 } ?: card?.price
    pr.addView(ui.num(eur(price), 22f, if (card?.promo?.takeIf { it > 0 } != null) C.RED_INK else C.INK))
    pr.addView(View(this), ui.lp(w = 0, weight = 1f))
    // «Colli» (2026-12-19): with a whole box size the tag is also the switch pieces / boxes (violet = by the box)
    val boxPack = NewTransfer.wholePack(pack)
    val tagBox = FrameLayout(this)
    pr.addView(tagBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    hero.addView(pr, ui.lp(top = 8))
    body.addView(hero, ui.lp(top = 6))

    // what stays here
    // 5 stores (BMS gives to all of them; a store: the other four and BMS): a tighter list, so the last store stays above «Fatto» on a short screen
    val tight = vals.size >= 5
    val stay = ui.card(18)
    stay.setPadding(ui.dp(14), ui.dp(if (tight) 7 else 10), ui.dp(14), ui.dp(if (tight) 7 else 10))
    val sr = ui.row()
    val sc = ui.col()
    sc.addView(ui.text("Resta a $store", 14f, C.INK, ui.bold).oneLine())
    val sline = ui.text("", 12f, C.MUTED).oneLine()
    sc.addView(sline, ui.lp(top = 1))
    sr.addView(sc, ui.lp(w = 0, weight = 1f))
    val left = ui.num("", 26f, C.INK)
    sr.addView(left)
    stay.addView(sr)
    val warn = ui.text("", 13f, C.RED_INK, ui.bold)
    stay.addView(warn, ui.lp(top = 6))
    body.addView(stay, ui.lp(top = 10))
    fun boxes(q: Int) = pack?.takeIf { it > 1 && q > 0 }?.let { p -> val b = q / p; " · " + (if (b == Math.floor(b)) "${b.toLong()} ${colli(b.toInt())}" else "%.1f colli".format(b)) } ?: ""
    fun refresh() {
        val sum = vals.values.sum()
        sline.text = "ha ${mine?.let { n(it) } ?: "?"} · venduti ${mySold?.let { n(it) } ?: "0"} · da dare $sum${boxes(sum)}"
        val l = mine?.let { it - sum }
        left.text = l?.let { "${n(it)} pz" } ?: "$sum pz"
        left.setTextColor(if (l != null && l < 0) C.RED_INK else C.INK)
        val w = NewTransfer.check(mine, vals)
        warn.text = w ?: ""
        warn.visibility = if (w == null) View.GONE else View.VISIBLE
    }

    // every change is saved by itself (a moment after the last tap): no «Salva»
    val state = ui.text("", 12f, C.MUTED).apply { gravity = Gravity.CENTER }
    var saved = HashMap(vals)
    val saver = Runnable {
        if (vals == saved) return@Runnable
        saved = HashMap(vals)
        state.text = "Salvataggio…"
        saveLine(ean, code, name, dept, HashMap(vals)) { ok -> state.text = if (ok) "✓ Salvato" else "Non salvato: riprova" }
    }
    fun later() { state.text = ""; main.removeCallbacks(saver); main.postDelayed(saver, 700) }
    NtState.leave = { main.removeCallbacks(saver); saver.run() }

    val h = ui.row()
    h.addView(ui.caption("Dai ai negozi"), ui.lp(w = 0, weight = 1f))
    val segBox = FrameLayout(this)
    h.addView(segBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    body.addView(h, ui.lp(top = if (tight) 10 else 14))
    val rowsBox = ui.col()
    body.addView(rowsBox)
    // by the box: remembered on the scanner (the next product too), only where the box size is known
    var byBox = boxPack != null && transferByBox
    lateinit var drawRows: () -> Unit
    fun setMode(on: Boolean) {
        if (boxPack == null || on == byBox) return
        byBox = on
        transferByBox = on
        drawRows()
    }
    fun drawMode() {
        tagBox.removeAllViews()
        if (pack == null) {
            tagBox.addView(ui.col().apply {
                gravity = Gravity.END
                addView(ui.text("COLLO", 10f, C.MUTED, ui.bold).apply { letterSpacing = 0.06f; gravity = Gravity.END })
                addView(ui.num("—", 16f, C.FAINT).apply { gravity = Gravity.END })
            })
        } else if (boxPack == null || !byBox) {
            val t = packTag(pack)
            if (boxPack != null) { t.contentDescription = "Conta a colli"; ui.tap(t, 10) { setMode(true) } }
            tagBox.addView(t)
        } else {
            val c = ui.col()
            c.gravity = Gravity.END
            c.background = ui.bg(C.VIOLET, 10)
            c.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(4))
            c.addView(ui.text("COLLO ✓", 10f, Color.WHITE, ui.bold).apply { letterSpacing = 0.06f; gravity = Gravity.END })
            c.addView(ui.num("$boxPack pz", 16f, Color.WHITE).apply { gravity = Gravity.END })
            c.contentDescription = "Conta a pezzi"
            ui.tap(c, 10) { setMode(false) }
            tagBox.addView(c)
        }
        segBox.removeAllViews()
        if (boxPack == null) segBox.addView(ui.text("hanno · venduti 30 gg", 11f, C.MUTED))
        else segBox.addView(segSwitch(listOf("Pezzi", "Colli"), if (byBox) 1 else 0) { setMode(it == 1) })
    }
    drawRows = {
        drawMode()
        rowsBox.removeAllViews()
        for ((st, _) in vals) {
            val (ink, soft, strong) = NewTransfer.colors(st)
            val row = ui.row()
            row.setPadding(ui.dp(12), ui.dp(if (tight) 1 else 3), ui.dp(6), ui.dp(if (tight) 1 else 3))
            fun tint() { row.background = ui.bg(if ((vals[st] ?: 0) > 0) soft else C.CARD, 14, if ((vals[st] ?: 0) > 0) strong else C.LINE) }
            tint()
            val lc = ui.col()
            lc.addView(ui.text(Transfers.store(st), 15f, ink, ui.bold).oneLine())
            val has = card?.stock?.firstOrNull { it.code == st }?.qty
            val sold = card?.sales?.firstOrNull { it.code == st }?.d30
            val hasText = "ha ${has?.let { n(it) } ?: "?"}"
            val subText = if (st == Bms.STORE) "magazzino · $hasText" else "$hasText · venduti ${sold?.let { n(it) } ?: "0"}"
            val sub = ui.text(subText, 12f, C.MUTED).oneLine()
            lc.addView(sub)
            val bx = ui.text("", 11f, ink, ui.bold).oneLine()
            lc.addView(bx)
            // by the piece: «2 colli» under the store; by the box: the pieces they make («= 12 pz»)
            fun bxText() {
                val q = vals[st] ?: 0
                val t = if (byBox) (if (q > 0) "= $q pz" else "") else boxes(q).removePrefix(" · ")
                if (tight) {
                    // no third line: the boxes go on the same line («ha 4 · venduti 2 · 1 collo»)
                    sub.text = if (t.isEmpty()) subText else android.text.SpannableStringBuilder(subText + " · ").apply {
                        val a = length; append(t)
                        setSpan(android.text.style.ForegroundColorSpan(ink), a, length, 0)
                        setSpan(android.text.style.StyleSpan(Typeface.BOLD), a, length, 0)
                    }
                    bx.visibility = View.GONE
                } else { bx.text = t; bx.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }
            }
            bxText()
            row.addView(lc, ui.lp(w = 0, weight = 1f))
            val stp = Stepper(ui, { vals[st] ?: 0 }, { v -> vals[st] = v.coerceIn(0, NewTransfer.MAX) }, 0, if (tight) 42 else 44, 20f, "Pezzi per ${Transfers.store(st)}",
                { tint(); bxText(); refresh(); later() }, {})
            if (byBox && boxPack != null) {
                stp.stepBy = { v, k -> NewTransfer.boxStep(v, boxPack, k) }
                stp.show = { boxNumber(NewTransfer.boxLabel(vals[st] ?: 0, boxPack), vals[st] ?: 0, boxPack) }
                stp.typeIt = { askBoxes(Transfers.store(st), vals[st] ?: 0, boxPack) { v -> vals[st] = v; stp.refresh(); tint(); bxText(); refresh(); later() } }
                stp.refresh()
            }
            row.addView(stp.view, LinearLayout.LayoutParams(ui.dp(150), ui.dp(if (tight) 42 else 46)))
            rowsBox.addView(row, ui.lp(top = if (tight) 4 else 6))
        }
    }
    drawRows()
    refresh()
    if (old != null) body.addView(ui.ghost("Togli dal trasferimento", C.RED_INK) {
        main.removeCallbacks(saver)
        for (k in vals.keys) vals[k] = 0
        saved = HashMap(vals)
        NtState.leave = null
        saveLine(ean, code, name, dept, emptyMap())
        showNewTransfer()
    }, ui.lp(top = 12))
    body.addView(state, ui.lp(top = 10))

    // a low bar: the four stores must fit above it on the scanner's short screen (every number is saved by itself)
    val bottom = dock()
    bottom.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(10))
    bottom.addView(ui.primary("Fatto", C.VIOLET, icon = Icons.CHECK) { back() })
    root.addView(bottom)

    showFull(fitted(root), dark = false) { back() }     // every store on the screen, also on a shorter one (Fit.kt)
    scanHook = { raw -> newTransferScan(raw); true }
}

/** «Colli» of «Nuovo trasferimento» on or off: remembered on this scanner (the next product too). */
internal var MainActivity.transferByBox: Boolean
    get() = getSharedPreferences("scanner_ui", android.content.Context.MODE_PRIVATE).getBoolean("transferByBox", false)
    set(v) { getSharedPreferences("scanner_ui", android.content.Context.MODE_PRIVATE).edit().putBoolean("transferByBox", v).apply() }

/** The middle of a stepper by the box: the boxes big, «colli» / «collo» / «colli+pz» small under them. */
private fun MainActivity.boxNumber(label: String, pcs: Int, pack: Int): CharSequence {
    val unit = when { pcs % pack != 0 -> "colli+pz"; pcs / pack == 1 -> "collo"; else -> "colli" }
    val sb = android.text.SpannableStringBuilder(label).append("\n")
    val at = sb.length
    sb.append(unit)
    sb.setSpan(android.text.style.RelativeSizeSpan(0.5f), at, sb.length, 0)
    sb.setSpan(android.text.style.ForegroundColorSpan(C.MUTED), at, sb.length, 0)
    return sb
}

/** Typing the boxes of a store («Colli per MARLIA»): the pieces they make right under the number. */
private fun MainActivity.askBoxes(storeName: String, pcs: Int, pack: Int, then: (Int) -> Unit) {
    val s = Sheet(ui, "Colli per $storeName", "1 collo = $pack pz")
    val max = NewTransfer.MAX / pack
    val eq = ui.text("", 15f, C.MUTED, ui.bold).apply { gravity = Gravity.CENTER }
    fun eqText(k: Int) { eq.text = "= ${k * pack} pz" }
    val c = Counter(ui, pcs / pack, 0, max) { eqText(it) }
    eqText(c.value)
    s.body.addView(c.view)
    s.body.addView(eq, ui.lp(top = 10))
    c.field.setOnEditorActionListener { _, _, _ -> s.close(); then(c.value * pack); true }
    s.buttons("OK", C.NAVY, Icons.CHECK) { s.close(); then(c.value * pack) }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.show()
}

/** Small switch of two or three choices (grey track, the chosen one white). */
private fun MainActivity.segSwitch(labels: List<String>, on: Int, pick: (Int) -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.LINE, 10)
    r.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    for ((k, l) in labels.withIndex()) {
        val t = ui.text(l, 12f, if (k == on) C.INK else C.MUTED, ui.bold).apply {
            gravity = Gravity.CENTER
            minHeight = ui.dp(28)
            setPadding(ui.dp(12), 0, ui.dp(12), 0)
            if (k == on) { background = ui.bg(C.CARD, 8); elevation = ui.dpf(1f) }
            contentDescription = l
        }
        ui.tap(t, 8) { if (k != on) { t.haptic(); pick(k) } }
        r.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ui.dp(28)))
    }
    return r
}

/**
 * Changes not sent yet (no Wi-Fi, server updating): kept on the scanner and sent again by themselves before anything
 * else (next scan, the page loading, every 20 s); the newest change of a product wins, and the server keeps a newer
 * change made meanwhile by another scanner (`at`). «Registra» waits until they are all sent.
 */
internal object NtPending {
    private var items: MutableList<JSONObject>? = null
    private fun key(o: JSONObject) = "${o.optInt("draft", -1)}/${o.optString("ean")}/${o.optString("code")}"

    @Synchronized private fun all(a: MainActivity): MutableList<JSONObject> = items ?: runCatching {
        val arr = JSONArray(a.api.pendingLines)
        (0 until arr.length()).map { arr.getJSONObject(it) }.toMutableList()
    }.getOrDefault(mutableListOf()).also { items = it }

    @Synchronized private fun save(a: MainActivity) { a.api.pendingLines = JSONArray(all(a)).toString() }

    /** A manager scanner changed store: the unsent changes of the new store are read again (kept per store). */
    @Synchronized fun forget() { items = null }

    @Synchronized fun add(a: MainActivity, body: JSONObject) {
        val l = all(a)
        l.removeAll { key(it) == key(body) }
        l.add(body)
        save(a)
    }

    @Synchronized fun count(draft: Int?): Int = items?.count { it.optInt("draft", -1) == (draft ?: -1) } ?: 0

    /** On the io thread. false = still not sent (no connection). */
    fun flush(a: MainActivity): Boolean {
        val todo = synchronized(this) { all(a).toList() }
        for (b in todo) {
            val e = runCatching { a.api.putNewLine(b) }.exceptionOrNull()
            if (e != null && e !is ApiError) return false          // still no connection: keep them
            synchronized(this) { items?.removeAll { it === b }; save(a) }
        }
        return true
    }
}

private fun MainActivity.saveLine(ean: String, code: String, name: String, dept: String, alloc: Map<Int, Int>, done: ((Boolean) -> Unit)? = null) {
    val by = who().ifEmpty { api.deviceName }.ifEmpty { "Scanner" }.padEnd(2, '.')
    val body = NewTransfer.lineBody(ean, code, name, dept, alloc, by, NtState.id)
    if (io.isShutdown) { NtPending.add(this, body); return }      // a page of a closed activity: kept, sent by the next one
    io.execute {
        NtPending.flush(this)
        val r = runCatching { api.putNewLine(body) }
        val e = r.exceptionOrNull()
        if (e != null && e !is ApiError) NtPending.add(this, body)       // no Wi-Fi: kept here, sent again by itself
        main.post {
            done?.invoke(e == null || e !is ApiError)
            when {
                e == null -> NtPage.reload?.invoke()
                e is ApiError && e.status == 401 -> unpaired()
                e is ApiError -> ui.notice("Non salvato", e.message ?: e.code)
                else -> { toast("Senza Wi-Fi: salvato sullo scanner, lo invio appena c'è la connessione"); retryPending() }
            }
        }
    }
}

/** Every 20 s while something is not sent: send it again. */
private fun MainActivity.retryPending() {
    main.postDelayed({
        if (io.isShutdown) return@postDelayed
        io.execute {
            val ok = NtPending.flush(this)
            main.post { if (ok) NtPage.reload?.invoke() else retryPending() }
        }
    }, 20_000)
}

/** «Registra» / «Aggiorna»: one transfer per store; who prepared it; then they wait in «Pronti · manca il DDT». */
private fun MainActivity.askRegister(d: NDraft, asNew: Boolean = false) {
    val per = d.perStore()
    val edit = d.editing != null && !asNew
    val s = Sheet(ui, if (edit) "Aggiorna i trasferimenti" else "Registra i trasferimenti", "Da $store · ${d.lines.size} articoli · ${d.pieces} pz")
    val c = ui.card(18)
    c.setPadding(ui.dp(12), ui.dp(2), ui.dp(12), ui.dp(2))
    for ((k, p) in per.withIndex()) {
        if (k > 0) c.addView(ui.divider(56))
        val (ink, soft, _) = NewTransfer.colors(p.first)
        c.addView(ui.listRow(ui.initials(Transfers.store(p.first), ink, soft, 44).apply { layoutParams = LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)) },
            "Per ${Transfers.store(p.first)}", "${p.second} articoli · ${p.third} pz"))
    }
    s.body.addView(c)
    val gone = d.editing?.stores.orEmpty().filter { st -> per.none { it.first == st } }
    if (edit && gone.isNotEmpty()) s.body.addView(ui.text("Non ricevono più niente: ${gone.joinToString(", ") { Transfers.store(it) }} (il loro trasferimento si annulla).", 13f, C.RED_INK, ui.bold), ui.lp(top = 10))
    val low = d.lines.filter { (it.left ?: 0.0) < 0 }
    if (low.isNotEmpty()) s.body.addView(ui.text("${low.size} articoli: più pezzi della giacenza (dati di ieri). Controlla che ci siano davvero.", 13f, C.RED_INK, ui.bold), ui.lp(top = 10))
    s.body.addView(ui.caption("Chi ha preparato"), ui.lp(top = 14))
    val who = field(api.counter, "Nome")
    s.body.addView(who, ui.lp(top = 6))
    s.body.addView(ui.text(when {
        edit && d.editing?.listed == true -> "Stessi trasferimenti, pezzi nuovi. La lista era già scaricata per ITO: riscaricala (il sito lo segna)."
        edit -> "Stessi trasferimenti (stessi numeri), pezzi nuovi."
        else -> "Dopo: sul sito del negozio o dal programma si scarica la lista di ogni negozio per ITO (DDT)."
    }, 12f, if (edit && d.editing?.listed == true) C.RED_INK else C.MUTED), ui.lp(top = 10))
    s.buttons("${if (edit) "Aggiorna" else "Registra"} ${per.size}", C.VIOLET, Icons.CHECK) {
        val by = who.text.toString().trim()
        if (by.length < 2) return@buttons toast("Scrivi chi ha preparato")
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
                        ui.ask("Non si può aggiornare", (e.message ?: "") + "\nRegistrarlo come trasferimento nuovo?", "Registra nuovo", C.VIOLET, Icons.CHECK) { askRegister(d, asNew = true) }
                    }
                    else -> {
                        if (e is ApiError) api.newDraftKey = null      // refused (not a network error): a new try gets a new key
                        ui.notice("Non registrato", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: resta tutto salvato, riprova con il Wi-Fi.")
                    }
                }
            }
        }
    }
    s.show()
}

/** Only for the screenshot job (TestHook): a draft by its id. */
internal fun MainActivity.openDraftForTest(id: Int) { NtState.id = id; NtState.draft = null; showNewTransfer() }

/** Only for the screenshot job (TestHook): the «Registra» window of the loaded draft. */
internal fun MainActivity.testRegister() { NtState.draft?.let { askRegister(it) } }
