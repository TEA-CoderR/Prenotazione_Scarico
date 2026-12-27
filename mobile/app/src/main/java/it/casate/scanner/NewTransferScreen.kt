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
internal object NtState {
    /** the draft on screen (null = this scanner's newest: an old server) */
    var id: Int? = null
    var draft: NDraft? = null
    /** The barcode of the last scan: only its product is opened (older answers are dropped). */
    var want: String? = null
    /** The product page on screen: saves what is not saved yet (before a new scan or going back). */
    var leave: (() -> Unit)? = null
}

private fun MainActivity.who(): String = api.counter.trim()

internal fun MainActivity.failText(e: Throwable?) = if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

/** The search page for this transfer: the product chosen opens like a scan (what each store gets). */
internal fun MainActivity.newTransferSearch() = showSearchPage(back = { showNewTransfer() }) { ean, failed -> newTransferScan(ean, failed) }

internal object NtPage {
    var reload: (() -> Unit)? = null
}

internal fun fmt(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else "%.1f".format(d)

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
    for (s in NewTransfer.SHOPS) if (s != d.store) vals[s] = old?.alloc?.get(s) ?: 0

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
    // 5 stores (BMS gives to all of them): a tighter list, so the last store stays above «Fatto» on a short screen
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
            val subText = "ha ${has?.let { n(it) } ?: "?"} · venduti ${sold?.let { n(it) } ?: "0"}"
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

/** Only for the screenshot job (TestHook): a draft by its id. */
internal fun MainActivity.openDraftForTest(id: Int) { NtState.id = id; NtState.draft = null; showNewTransfer() }

/** Only for the screenshot job (TestHook): the «Registra» window of the loaded draft. */
internal fun MainActivity.testRegister() { NtState.draft?.let { askRegister(it) } }

/** The white bar at the bottom of the product page of a transfer: rounded top, a shadow. */
private fun MainActivity.dock(): LinearLayout {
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
