package it.casate.scanner

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * «Fornitori settimanali» and «Da contare» (2026-12-29, the user's design «扫码枪新界面», boards Altri*):
 *
 *   the day      suppliers of the day, what is left from the days before on top; one button changes the day
 *   a supplier   Lista (what is suggested and what the store added) · Più venduti · Tutti; the tick = in the list (what is suggested is ticked, what may have a wrong
 *                stock is on top without tick), a tap or a scan opens the item card (ItemSheet)
 *   sent         where the order is, step by step; it can be changed until the office has ordered
 *   Da contare   the items to count, the same list on every scanner of the store
 *
 * Below the minimum order a list is kept but cannot be sent (2026-12-30). Nothing here says anything about the other stores.
 */

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

// ---------------------------------------------------------------- data
internal fun MainActivity.supChanges(): LinkedHashMap<String, SChange> = supplierChanges ?: SupplierOrders.load(api.supplierChanges).also { supplierChanges = it }
/** Pieces counted by the store and not corrected by the office yet: the suggestions go by them. */
internal fun MainActivity.countedOf(ean: String): Int? = list.report(ean)?.takeIf { it.status == "open" }?.counted
internal fun MainActivity.supToday(): LocalDate = LocalDate.now(rome)
internal fun MainActivity.supCards(v: SView): List<SCard> = SupplierOrders.cards(v, supChanges(), ::countedOf, supToday())
internal fun MainActivity.supCard(key: String): SCard? = suppliers?.let { v -> v.plans.firstOrNull { it.key == key }?.let { SupplierOrders.card(it, v, supChanges(), ::countedOf, supToday()) } }

/** Sends what this scanner changed (lists, «Da contare»), then takes the store's lists. Quiet: the pages say when there is no Wi-Fi. */
internal fun MainActivity.syncSuppliers(then: ((Throwable?) -> Unit)? = null) {
    if (!ORDERS_LIVE || isBms || !api.paired || (isManager && api.store < 0)) return
    if (suppliersBusy) { main.postDelayed({ syncSuppliers(then) }, 400); return }
    suppliersBusy = true
    val at = api.store
    val sent = LinkedHashMap(supChanges())
    val base = api.countBase
    val had = toCount.all()
    val add = had.filter { it.ean !in base }
    val gone = CountSync.removed(base, had.map { it.ean })
    val old = suppliers
    val first = !suppliersRead
    io.execute {
        var v = old ?: if (first) api.cachedSuppliers(at) else null
        if (first && v != null) { val c = v; main.post { if (api.store == at && suppliers == null) { suppliers = c; suppliersRead = true; supRedraw() } } }
        val done = ArrayList<Pair<String, SChange>>()
        val bad = ArrayList<Pair<String, SChange>>()
        var said = ""
        val r = runCatching {
            var asked = false
            for ((s, c) in sent) {
                try { v = api.postSupplier(s, c, v, at); asked = true; done += s to c }
                catch (e: ApiError) { if (e.status == 400) { bad += s to c; said = e.message ?: "" } else if (e.status != 409) throw e }
            }
            if (add.isNotEmpty() || gone.isNotEmpty()) { v = api.postCount(add, gone, v, at); asked = true }
            if (!asked) v = api.fetchSuppliers(v, at)
            v!!
        }
        main.post {
            suppliersBusy = false
            if (api.store != at || isDestroyed) return@post
            suppliersAt = System.currentTimeMillis()
            suppliersRead = true
            val p = supChanges()
            for ((s, c) in done + bad) { val left = SupplierOrders.rest(p[s], c); if (left == null) p.remove(s) else p[s] = left }
            api.supplierChanges = SupplierOrders.save(p)
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            suppliersOff = e != null && e !is ApiError
            if (e == null) {
                val n = r.getOrThrow()
                suppliers = n
                suppliersErr = null
                main.post { placeApproved() }
                toCount.replace(CountSync.merge(n.toCount, had.map { it.ean }, toCount.all()))
                api.toCount = toCount.save()
                api.countBase = n.toCount.map { it.ean }
            } else {
                if (v != null && done.isNotEmpty()) suppliers = v
                suppliersErr = when {
                    e is ApiError && e.status == 404 -> "Il server non ha ancora «Fornitori settimanali»: va aggiornato"
                    e is ApiError -> e.message ?: e.code
                    else -> "Serve la connessione: riprova con il Wi-Fi"
                }
            }
            if (said.isNotEmpty()) toast(said)
            then?.invoke(e ?: if (bad.isNotEmpty()) ApiError(400, "VALIDATION", said) else null)
            supRedraw()
            if (toCount.all().any { it.ean !in api.countBase } && e == null) syncSuppliers()
        }
    }
}

private fun MainActivity.supRedraw() {
    if (pageMoving) { main.postDelayed({ supRedraw() }, 150); return }
    if (sheet.isOpen || typing) return
    // − / + in use: the rows must not move under the finger
    val quiet = supStepped + 1500 - System.currentTimeMillis()
    if (quiet > 0) { main.postDelayed({ supRedraw() }, quiet); return }
    suppliersHook?.invoke() ?: run { if ((tab == MainActivity.Tab.HOME || tab == MainActivity.Tab.SUPPLIERS) && !fullScreen) render() }
}

internal fun MainActivity.freshSuppliers() { if (System.currentTimeMillis() - suppliersAt > 60_000 && !suppliersBusy) syncSuppliers() }

/** A change of the store's list of this supplier: shown at once, sent in the background. */
internal fun MainActivity.supPut(key: String, ean: String, l: SLine?) {
    val p = supChanges()
    p[key] = SupplierOrders.put(p[key], l, ean, System.currentTimeMillis())
    api.supplierChanges = SupplierOrders.save(p)
    syncSuppliers()
}
/** − / + on the rows: shown and kept at once, sent when the finger rests. */
private var supStepped = 0L
private var supLater: Runnable? = null
private fun MainActivity.supStep(key: String, ean: String, l: SLine?) {
    val p = supChanges()
    p[key] = SupplierOrders.put(p[key], l, ean, System.currentTimeMillis())
    api.supplierChanges = SupplierOrders.save(p)
    supStepped = System.currentTimeMillis()
    supLater?.let { main.removeCallbacks(it) }
    supLater = Runnable { supLater = null; if (!isDestroyed) syncSuppliers() }.also { main.postDelayed(it, 900) }
}
private fun MainActivity.supAct(key: String, action: String, then: (Throwable?) -> Unit) {
    // what is ticked by itself is written down with it: the server sends the lines it has
    val auto = if (action == "send") supCard(key)?.let { SupplierOrders.written(it.rows) }.orEmpty() else emptyMap()
    val p = supChanges()
    p[key] = SChange(p[key]?.lines.orEmpty() + auto, action, System.currentTimeMillis())
    api.supplierChanges = SupplierOrders.save(p)
    syncSuppliers(then)
}
internal fun MainActivity.supLine(r: SRow, boxes: Int, ok: Boolean, reason: String?) =
    SLine(r.item.ean, r.item.name, boxes, ok, reason, api.deviceName, System.currentTimeMillis())

// ---------------------------------------------------------------- the day
internal fun MainActivity.suppliersPage(): View {
    freshSuppliers()
    val v = suppliers
    val today = supToday()
    val day = supplierDay ?: SupplierOrders.dayOf(today)
    val head = ui.row()
    head.addView(ui.text(if (day == 0) "Tutti i giorni" else SupplierOrders.DAYS[day - 1], 24f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    val ch = ui.row()
    ch.background = ui.bg(C.BLUE_SOFT, 999)
    ch.setPadding(ui.dp(14), 0, ui.dp(16), 0)
    ch.addView(ui.icon(Icons.CALENDAR, C.BLUE_INK, 18, 2.2f), ui.fixed(18, 18))
    ch.addView(ui.text("Cambia giorno", 15f, C.BLUE_INK, ui.bold).oneLine(), ui.lp(w = WRAP, start = 8))
    ch.contentDescription = "Cambia giorno"
    ui.tap(ch, 999) { leaveFields(); pickDay(day) }
    head.addView(ch, ui.lp(w = WRAP, h = ui.dp(44), start = 10))
    val page = FindPage(this, "Cerca tra tutti i fornitori", "supday", listOf(buyTabs(onDet = false), head), emptyList(), NAV_RAISE + 24) { q ->
        if (v == null || v.plans.isEmpty()) return@FindPage supWaiting(v)
        val all = supCards(v)
        if (q.isNotBlank()) return@FindPage SupplierOrders.find(all, q).let { l ->
            if (l.isEmpty()) listOf(supNote("Nessun fornitore trovato")) else l.mapIndexed { i, c -> PageRow(if (i == 0) 16 else 8) { supplierCard(c, true) } }
        }
        val out = ArrayList<PageRow>()
        val secs = SupplierOrders.sections(all, day, today)
        if (secs.none { it.title == "Da ordinare" }) out += PageRow(16) { nothingToday(secs.any { it.title == "Inviati" }) }
        for (s in secs) {
            out += PageRow(if (out.isEmpty()) 16 else 20) { secTitle(s.title, "${s.cards.size}") }
            for (c in s.cards) out += PageRow(8) { supplierCard(c, day == 0) }
        }
        val age = runCatching { java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(v.date), today) }.getOrDefault(0)
        if (age >= 2) out += supNote("Consigli del ${v.date.substring(8, 10)}/${v.date.substring(5, 7)}: l'ufficio non li ha ancora aggiornati", C.AMBER_INK)
        out
    }
    pageFieldNext = page.field
    return page.view
}

private fun MainActivity.supNote(s: String, fg: Int = C.MUTED) = PageRow(20) { ui.text(s, 15f, fg, ui.medium).apply { setPadding(ui.dp(4), 0, ui.dp(4), 0) } }
private fun MainActivity.supWaiting(v: SView?): List<PageRow> = listOfNotNull(
    supNote(suppliersErr ?: if (v != null) "L'ufficio non ha ancora pubblicato i fornitori di $store" else "Caricamento…"),
    if (suppliersErr != null || v != null) PageRow(12) { actButton("Riprova", Icons.REFRESH, line = true) { syncSuppliers() }.apply { minimumHeight = ui.dp(48) } } else null)

private fun MainActivity.nothingToday(sent: Boolean): View {
    val c = block()
    c.gravity = Gravity.CENTER_HORIZONTAL
    c.setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(24))
    c.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN_INK, 60, 30, 2.6f), ui.fixed(60, 60))
    c.addView(ui.text(if (sent) "Tutto fatto" else "Niente da ordinare", 20f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    c.addView(ui.text("Se ti manca qualcosa, scansiona l'articolo", 15f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 3))
    return c
}

internal fun MainActivity.pickDay(on: Int) {
    val all = suppliers?.plans.orEmpty()
    val now = SupplierOrders.dayOf(supToday())
    val s = Sheet(ui, "Scegli il giorno")
    for (d in 0..5) {
        val n = all.count { d == 0 || it.day == d }
        val r = ui.row()
        if (d == on) r.background = ui.bg(C.BLUE, 16)
        r.setPadding(ui.dp(16), 0, ui.dp(16), 0)
        r.addView(ui.text(if (d == 0) "Tutti" else SupplierOrders.DAYS[d - 1], 18f, if (d == on) Color.WHITE else C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
        r.addView(ui.text((if (d == now && supToday().dayOfWeek.value <= 5) "Oggi · " else "") + if (n == 1) "1 fornitore" else "$n fornitori", 14f, if (d == on) Color.WHITE else C.MUTED).oneLine(), ui.lp(w = WRAP))
        r.contentDescription = if (d == 0) "Tutti" else SupplierOrders.DAYS[d - 1]
        ui.tap(r, 16, d == on) { s.close(); supplierDay = d.takeIf { it != now }; Lists.query.remove("supday"); Lists.scroll.remove(Lists.TAG + "supday"); render() }
        s.body.addView(r, ui.lp(h = ui.dp(56), top = 2))
    }
    s.show()
}

private fun stateColor(s: SState) = when (s) {
    SState.SENT -> C.BLUE_INK
    SState.ORDERED -> C.GREEN_INK
    SState.WAITING, SState.OFFLINE -> C.AMBER_INK
    SState.REFUSED -> C.RED_INK
    else -> C.MUTED
}

private fun MainActivity.supplierCard(c: SCard, withDay: Boolean): View {
    val p = c.plan
    val look = c.toLook.size
    val sub = when {
        c.done -> c.state.label
        !c.toDo -> ""
        else -> SupplierOrders.articles(c.inList) + if (look > 0) " · $look da guardare" else ""
    }
    var right: View? = null
    if (c.toDo && c.state != SState.NONE && c.state != SState.REFUSED) {
        val rows = SupplierOrders.toSend(c.rows)
        val t = ui.col()
        t.gravity = Gravity.END
        t.addView(ui.text(SupplierOrders.euro(SupplierOrders.total(rows)), 17f, C.INK, ui.bold).oneLine(), ui.lp(w = WRAP))
        if (!c.done && p.min != null) {
            val ok = rows.isNotEmpty() && SupplierOrders.reached(p, rows)
            t.addView(ui.text(if (ok) "minimo ok" else "min " + SupplierOrders.minText(p.min), 13f, if (ok) C.GREEN_INK else C.MUTED).oneLine(), ui.lp(w = WRAP, top = 1))
        }
        right = t
    } else if (!c.done) right = ui.icon(Icons.NEXT, C.MUTED, 20, 2f)
    return orderRow(p.name, listOf(if (withDay) SupplierOrders.DAYS[p.day - 1] else "", sub).filter { it.isNotEmpty() }.joinToString(" · "),
        if (c.done) stateColor(c.state) else C.MUTED, right) {
        leaveFields(); slide = 1; supplierSeg = 0
        openSupplier(p.key)
    }
}

private fun MainActivity.supHome() { leaveFields(); slide = -1; tab = MainActivity.Tab.SUPPLIERS; render() }

/** The list, or where the order is once it was sent. */
internal fun MainActivity.openSupplier(key: String) {
    val c = supCard(key) ?: return supHome()
    if (c.done && c.state != SState.NONE) showSupplierState(key) else showSupplier(key)
}

// ---------------------------------------------------------------- one supplier
/** What was just done on the card, on top of the supplier's page: supplier, text, when. */
private var supFlash: Triple<String, String, Long>? = null

/** Approved by the office and put in the list meanwhile: said when the supplier's page opens. */
internal val supNews = HashMap<String, String>()

internal fun MainActivity.showSupplier(key: String) {
    val c = supCard(key) ?: return supHome()
    val p = c.plan
    val rows = c.rows
    val page0 = "sup:$key:$supplierSeg"
    val again = { showSupplier(key) }
    val above = ArrayList<View>()
    val top = FrameLayout(this)
    val foot = FrameLayout(this)
    val total = { x: SCard ->
        val (sub, good) = SupplierOrders.head(p, x.rows)
        top.removeAllViews()
        top.addView(pageHead(Orders.name(p.name), { supHome() }, logo(p.name, 72, 48), sub, if (good) C.GREEN_INK else C.MUTED))
        foot.removeAllViews()
        foot.addView(supplierFoot(x, again))
    }
    // «Lista n» = what is really in the order, like the line over the button (the store's own additions are in it too)
    val tabs = FrameLayout(this)
    val tabsOf = { x: SCard ->
        tabs.removeAllViews()
        tabs.addView(lineTabs(listOf("Lista ${x.inList}", "Più venduti", "Tutti"), supplierSeg) { leaveFields(); supplierSeg = it; again() })
    }
    tabsOf(c)
    // − / + changes its own row, the total and the button; the rest of the page stays where it is
    val changed: () -> Unit = { supCard(key)?.let { total(it); tabsOf(it) } }
    total(c)
    above += top
    // it stays a few seconds: the page is drawn again as soon as the server has the change
    supNews.remove(key)?.let { supFlash = Triple(key, it, System.currentTimeMillis()) }
    flash?.let { supFlash = Triple(key, it, System.currentTimeMillis()); flash = null }
    // over the buttons, not on top: seen wherever the list was left, and the rows do not move when it goes
    val band = supFlash?.takeIf { it.first == key && System.currentTimeMillis() - it.third < 4000 }?.let { (_, f, at) ->
        val b = ui.row()
        b.background = ui.bg(C.GREEN_SOFT, 16)
        b.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
        b.addView(ui.icon(Icons.CHECK, C.GREEN_INK, 18, 2.6f))
        b.addView(ui.text(f, 14f, C.GREEN_INK, ui.bold).lines(2), ui.lp(w = 0, weight = 1f, start = 10))
        main.postDelayed({ b.visibility = View.GONE }, (at + 4000 - System.currentTimeMillis()).coerceAtLeast(0))
        b
    }
    val open = { i: SItem -> leaveFields(); openSupplierItem(key, i.ean, i.ean) { showSupplier(key) } }
    val find = FindPage(this, "Cerca articolo o codice", page0, above, listOf(tabs), 24) { q ->
        fun card(l: List<SItem>, note: (SRow) -> Pair<String, Boolean> = SupplierOrders::stockNote): List<PageRow> =
            l.mapIndexed { i, x -> PageRow(if (i == 0) 8 else 0) { piece(i, l.size) { supplierRow(key, supRow(key, x.ean)!!, note, changed) { open(x) } } } }
        when {
            q.isNotBlank() -> SupplierOrders.items(p, q).let { l -> if (l.isEmpty()) listOf(supNote("Nessun articolo trovato")) else listOf(PageRow(16) { secTitle("Trovati", "${l.size}") }) + card(l) }
            supplierSeg == 1 -> p.items.filter { it.sold90 > 0 }.sortedByDescending { it.sold90 }.take(30).let { l ->
                if (l.isEmpty()) listOf(supNote("Nessuna vendita negli ultimi 90 giorni")) else listOf(PageRow(16) { secTitle("Ultimi 90 giorni", "${l.size}") }) + card(l)
            }
            supplierSeg == 2 -> {
                // the new items are proposed here only: nothing sold yet, so the store decides (RONALDO, 2026-12-30)
                val fresh = SupplierOrders.news(p)
                val l = (p.items - fresh.toSet()).sortedBy { it.name }
                (if (fresh.isEmpty()) emptyList() else group("Novità", "${fresh.size}", false, "Non hanno ancora vendite: scegli tu se provarle") +
                    card(fresh) { SupplierOrders.since(it.item) to false }) +
                    (if (l.isEmpty()) emptyList() else listOf(PageRow(if (fresh.isEmpty()) 16 else 20) { secTitle("Tutti gli articoli", "${l.size}") }) + card(l))
            }
            rows.isEmpty() -> listOf(supNote("Per ora il sistema non consiglia niente. Se ti manca qualcosa scansiona l'articolo o cercalo in «Tutti»."))
            else -> SupplierOrders.groups(rows).flatMap { g ->
                group(g.title, "${g.rows.size}", g.red, g.hint) + card(g.rows.map { it.item }) { SupplierOrders.note(it, supToday()) }
            }
        }
    }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(find.view, ui.lp(h = 0, weight = 1f))
    if (band != null) root.addView(band, ui.lp(top = 8, bottom = 8).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    root.addView(foot)
    showFull(root, dark = false) { supHome() }
    restoreScrolls(root)
    pageField = find.field
    scanHook = { raw -> leaveFields(); supplierScan(raw, key) }
    suppliersHook = again
    freshSuppliers()
}

private fun MainActivity.group(title: String, n: String, red: Boolean, hint: String): List<PageRow> = listOf(PageRow(20) {
    ui.col().apply {
        addView(secTitle(title, n, red))
        if (hint.isNotEmpty()) addView(ui.text(hint, 14f, C.MUTED).lines(2).apply { setPadding(ui.dp(2), 0, ui.dp(2), 0) }, ui.lp(top = 2))
    }
})

/** A piece of one long white card, so that hundreds of rows are made only when they are reached. */
private fun MainActivity.piece(i: Int, n: Int, make: () -> View): View {
    val r = ui.dpf(20f)
    val a = if (i == 0) r else 0f
    val b = if (i == n - 1) r else 0f
    val shape = { col: Int -> android.graphics.drawable.GradientDrawable().apply { setColor(col); cornerRadii = floatArrayOf(a, a, a, a, b, b, b, b) } }
    val one = ui.dp(1)
    val c = ui.col()
    c.background = android.graphics.drawable.LayerDrawable(arrayOf(shape(C.LINE), shape(C.CARD))).apply { setLayerInset(1, one, if (i == 0) one else 0, one, if (i == n - 1) one else 0) }
    if (i > 0) c.addView(hair(71))
    c.addView(make())
    return c
}

/** Photo · name, barcode, the note · − n + always there (0 = not in the list), under it the box size and what is suggested. */
private fun MainActivity.supplierRow(key: String, first: SRow, note: (SRow) -> Pair<String, Boolean>, changed: () -> Unit, onTap: () -> Unit): View {
    var r = first
    val i = r.item
    var n = if (r.inList) r.boxes else 0
    val v = ui.row()
    v.setPadding(ui.dp(14), ui.dp(12), ui.dp(10), ui.dp(12))
    v.addView(ui.photo(i.ean, i.name, 46), ui.fixed(46, 46))
    val c = ui.col()
    val name = ui.text(i.name.ifEmpty { i.ean }, 14f, C.INK, ui.bold).lines(2)
    val said = ui.text("", 12f, C.MUTED).lines(2)
    c.addView(name)
    c.addView(ui.text(i.ean, 12f, C.MUTED).oneLine(), ui.lp(top = 3))
    c.addView(said, ui.lp(top = 1))
    v.addView(c, ui.lp(w = 0, weight = 1f, start = 11))
    val right = ui.col()
    val pcs = ui.text("", 12f, C.MUTED).apply { gravity = Gravity.CENTER }.lines(2)
    val adv = ui.text("", 12f, C.BLUE_INK, ui.bold).apply { gravity = Gravity.CENTER }.oneLine()
    lateinit var st: Stepper
    fun small() {
        // «12 × 144 = 1.728 pz» does not fit on one line: it breaks before the =
        pcs.text = SupplierOrders.under(i, n).let { if (it.length > 17) it.replace(" = ", "\n= ") else it }
        adv.text = if (n == 0 && r.sugg > 0) "consigliato ${r.sugg}" else ""
        adv.visibility = if (adv.text.isEmpty()) View.GONE else View.VISIBLE
        st.view.contentDescription = (if (n > 0) "In lista: " else "Non in lista: ") + i.name
    }
    fun paint() {
        val (s, red) = note(r)
        val line = s.replace("vendi ", "vendi\u00a0").replace("/mese", "/\u2060mese")
        val marks = SupplierOrders.marks(line)
        said.text = SpannableString(line).apply {
            for ((from, to, zero) in marks) {
                setSpan(StyleSpan(Typeface.BOLD), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(if (zero) C.RED_INK else C.INK), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        said.setTextColor(if (red && marks.isEmpty()) C.RED_INK else if (s.startsWith("Novità")) C.BLUE_INK else C.MUTED)
        name.setTextColor(if (r.removed) C.MUTED else C.INK)
        small()
    }
    st = Stepper(ui, { n }, { n = it.coerceAtMost(SupplierOrders.MAX) }, 0, 38, 17f, i.name.ifEmpty { i.ean }, onChange = { supStepped = System.currentTimeMillis(); small() }, onDone = {
        val was = if (r.inList) r.boxes else 0
        if (n == was) return@Stepper
        val keep = {
            supStep(key, i.ean, SupplierOrders.set(r, n)?.let { l -> supLine(r, l.boxes, l.ok, l.reason) })
            supRow(key, i.ean)?.let { r = it }
            paint(); changed()
        }
        if (SupplierOrders.askBig(i, was, n)) bigLineCheck(i, n, { n = was; st.refresh(); small() }, keep) else keep()
    }, keyWide = 34, greyMin = true)
    st.stepBy = { now, d -> SupplierOrders.step(r, now, d) }
    right.addView(st.view, ui.lp(h = ui.dp(38)))
    right.addView(pcs, ui.lp(top = 3))
    right.addView(adv, ui.lp(top = 1))
    v.addView(right, LinearLayout.LayoutParams(ui.dp(100), WRAP).apply { marginStart = ui.dp(8) })
    paint()
    v.contentDescription = i.name
    ui.tap(v, 0) { onTap() }
    return v
}

private fun MainActivity.supplierItemView(i: SItem, note: String, noteFg: Int, right: Pair<String, String>?, pieces: String, fg: Int, onTap: () -> Unit): LinearLayout {
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
    r.addView(ui.photo(i.ean, i.name, 52), ui.fixed(52, 52))
    val c = ui.col()
    c.addView(ui.text(i.name.ifEmpty { i.ean }, 14f, C.INK, ui.bold).lines(3))
    c.addView(ui.text(listOf(i.ean, Arrivals.packText(if (i.pack > 1) i.pack else 0.0)).filter { it.isNotEmpty() }.joinToString(" · "), 12f, C.MUTED).lines(2), ui.lp(top = 3))
    if (note.isNotEmpty()) c.addView(ui.text(note.replace("consigliato ", "consigliato\u00a0"), 12f, noteFg, if (noteFg == C.MUTED) null else ui.medium).lines(2), ui.lp(top = 1))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    if (right != null) {
        val q = ui.col()
        q.gravity = Gravity.END
        q.addView(ui.text(right.first, 19f, fg, ui.bold).oneLine(), ui.lp(w = WRAP))
        q.addView(ui.text(right.second, 12f, C.MUTED).oneLine(), ui.lp(w = WRAP))
        if (pieces.isNotEmpty()) q.addView(ui.text(pieces, 12f, C.INK, ui.bold).oneLine(), ui.lp(w = WRAP, top = 3))
        r.addView(q, ui.lp(w = WRAP, start = 10))
    }
    r.contentDescription = i.name
    ui.tap(r, 0) { onTap() }
    return r
}

/** One line of €1.000 or more is asked about once more. */
internal fun MainActivity.bigLineCheck(i: SItem, boxes: Int, no: (() -> Unit)? = null, go: () -> Unit) {
    if (i.price * boxes < SupplierOrders.BIG_LINE) return go()
    ui.ask("Sono ${SupplierOrders.euro(i.price * boxes)}: è giusto?", "${i.name}\n$boxes ${colli(boxes)}" + Arrivals.piecesText(boxes.toDouble(), i.pack).let { if (it.isEmpty()) "" else " = $it" }, "Sì, è giusto", C.BLUE, Icons.CHECK, "Correggi", onCancel = no) { go() }
}

private fun MainActivity.supplierFoot(c: SCard, again: () -> Unit): View {
    val p = c.plan
    val send = SupplierOrders.toSend(c.rows)
    val boxes = send.sumOf { it.boxes }
    val sentBefore = c.state == SState.SENT || c.state == SState.WAITING || c.state == SState.REFUSED || (c.list?.sentAt ?: 0) > 0 && c.list?.status in setOf("sent", "waiting", "refused")
    val f = ui.col()
    f.setBackgroundColor(Color.WHITE)
    f.isClickable = true
    f.addView(hair())
    val miss = if (send.isEmpty()) null else SupplierOrders.missing(p, send)
    val same = send.isNotEmpty() && sentBefore && c.state != SState.REFUSED && !SupplierOrders.changed(c.rows, c.list?.sent.orEmpty())
    val (txt, warn) = when {
        same -> "Già inviato · puoi ancora cambiare" to false
        c.state == SState.NONE -> "Hai detto che non serve niente" to false
        c.rows.isEmpty() -> "Scansiona gli articoli che ti servono" to false
        else -> SupplierOrders.foot(p, c.rows)
    }
    f.addView(ui.text(txt, 13f, if (warn) C.AMBER_INK else C.MUTED, ui.bold).oneLine(), ui.lp(top = 10).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    val r = ui.row()
    r.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(10))
    val scan = FrameLayout(this)
    scan.background = ui.bg(C.CARD, 16, C.LINE2)
    scan.addView(ui.icon(Icons.SCAN, C.BLUE, 24, 2.2f), FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER))
    scan.contentDescription = "Scansiona"
    ui.tap(scan, 16) { leaveFields(); DataWedge.softScan(this); toast("Punta lo scanner sul codice a barre") }
    r.addView(scan, ui.fixed(56, 54))
    val main = when {
        same -> actButton("Già inviato", Icons.CHECK, line = true) { slide = 1; showSupplierState(p.key) }
        miss != null -> actButton("Invia · $boxes ${colli(boxes)}", Icons.SEND, enabled = false) { leaveFields(); belowMinimum(c, miss) }
        send.isNotEmpty() -> actButton((if (sentBefore) "Invia modifiche · " else "Invia · ") + "$boxes ${colli(boxes)}", Icons.SEND) { leaveFields(); confirmSupplier(c) }
        c.state == SState.NONE -> actButton("Fatto") { supHome() }
        c.rows.isNotEmpty() -> actButton("Invia: non serve niente", Icons.SEND) { leaveFields(); confirmNothing(c, again) }
        else -> actButton("Non serve niente", line = true) { leaveFields(); confirmNothing(c, again) }
    }
    r.addView(main, LinearLayout.LayoutParams(0, ui.dp(54), 1f).apply { marginStart = ui.dp(10) })
    f.addView(r)
    return f
}

private fun MainActivity.threeNumbers(cells: List<Pair<String, String>>): View {
    val r = ui.row()
    for ((a, b) in cells) {
        val k = ui.col()
        k.gravity = Gravity.CENTER_HORIZONTAL
        k.addView(ui.text(a, 23f, C.INK, ui.bold).oneLine(), ui.lp(w = WRAP))
        k.addView(ui.text(b, 13f, C.MUTED).oneLine(), ui.lp(w = WRAP, top = 1))
        r.addView(k, ui.lp(w = 0, weight = 1f))
    }
    r.setPadding(ui.dp(8), ui.dp(12), ui.dp(8), ui.dp(12))
    return r
}
private fun MainActivity.numbersOf(l: List<Pair<SItem?, Int>>): View {
    val b = l.sumOf { it.second }
    return threeNumbers(listOf("${l.count { it.second > 0 }}" to if (l.count { it.second > 0 } == 1) "articolo" else "articoli", "$b" to colli(b), SupplierOrders.euro(l.sumOf { (it.first?.price ?: 0.0) * it.second }) to "valore"))
}

/** Why «Invia» does nothing yet. The list stays as it is. */
private fun MainActivity.belowMinimum(c: SCard, miss: String) {
    val p = c.plan
    val look = c.toLook
    val s = Sheet(ui, "Mancano $miss al minimo")
    s.body.addView(ui.text("Il minimo di ${Orders.name(p.name)} è ${SupplierOrders.minText(p.min!!)}: sotto non si può inviare.", 16f, C.INK))
    s.body.addView(if (look.isEmpty()) ui.text("La lista resta salvata.", 15f, C.MUTED)
        else ui.text("Hai ancora ${SupplierOrders.articles(look.size)} da guardare, in tutto ${SupplierOrders.euro(SupplierOrders.total(look))}.", 15f, C.AMBER_INK, ui.medium), ui.lp(top = 8))
    // what is still to look at is on top of «Lista»; with nothing left, what sells most
    s.buttons(if (look.isEmpty()) "Aggiungi articoli" else if (look.size == 1) "Guarda l'articolo" else "Guarda i ${look.size} articoli", C.BLUE, cancel = "Chiudi") {
        s.close()
        supplierSeg = if (look.isEmpty()) 1 else 0
        val page = "sup:${p.key}:$supplierSeg"
        Lists.query.remove(page); Lists.scroll.remove(Lists.TAG + page)
        showSupplier(p.key)
    }
    s.show()
}

internal fun MainActivity.confirmSupplier(c: SCard) {
    val send = SupplierOrders.toSend(c.rows)
    SupplierOrders.missing(c.plan, send)?.let { return belowMinimum(c, it) }
    val look = c.toLook.size
    val out = c.rows.count { !it.inList && it.line != null }
    val again = (c.list?.sentAt ?: 0) > 0 && c.list?.status in setOf("sent", "waiting")
    val s = Sheet(ui, if (again) "Inviare le modifiche?" else "Inviare all'ufficio acquisti?")
    val box = block(18)
    box.addView(numbersOf(send.map { it.item to it.boxes }))
    s.body.addView(box)
    fun say(t: String, fg: Int) = s.body.addView(ui.text(t, 15f, fg, ui.medium), ui.lp(top = 8))
    if (c.plan.min != null) say("Minimo raggiunto", C.GREEN_INK)
    if (look > 0) say(if (look == 1) "1 articolo da guardare non è in lista." else "$look articoli da guardare non sono in lista.", C.AMBER_INK)
    if (out > 0) say("Hai tolto ${SupplierOrders.articles(out)}.", C.MUTED)
    s.buttons("Invia", C.BLUE, Icons.SEND) {
        s.close()
        val wait = ui.busy("Invio…")
        supAct(c.plan.key, "send") { e -> wait.close(); if (e == null) buzz(60) else if (e is ApiError) { ui.notice("Non inviato", orderFail(e)) }; slide = 1; openSupplier(c.plan.key) }
    }
    s.show()
}

internal fun MainActivity.confirmNothing(c: SCard, again: () -> Unit) {
    ui.ask("Non serve niente da ${Orders.name(c.plan.name)}?", "L'ufficio non aspetta la tua lista.\nPuoi cambiare idea finché l'ordine non è fatto.", "Conferma", C.BLUE) {
        supAct(c.plan.key, "none") { e -> if (e is ApiError) { ui.notice("Non salvato", orderFail(e)); again() } }
        supHome()
    }
}

// ---------------------------------------------------------------- where the order is
internal class Step(val title: String, val sub: String, val done: Boolean, val now: Boolean)

internal fun MainActivity.whenSaid(at: Long): String {
    if (at <= 0) return ""
    val t = Instant.ofEpochMilli(at).atZone(rome)
    val d = t.toLocalDate()
    return if (d == supToday()) "Oggi, " + t.format(DateTimeFormatter.ofPattern("HH:mm")) else Orders.cap(d.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)))
}

/** The order of the program for this list, once it is there (then it can be booked and registered). */
private fun MainActivity.orderFor(c: SCard): AOrder? {
    val av = arrivals ?: return null
    val since = Instant.ofEpochMilli(c.list?.sentAt ?: return null).atZone(rome).toLocalDate().toString()
    val k = Orders.logoKey(c.plan.name)
    return av.open.filter { Orders.logoKey(it.supplier) == k && (it.orderedOn ?: "") >= since }.maxByOrNull { it.orderedOn ?: "" }
}

internal fun MainActivity.showSupplierState(key: String) {
    loadArrivals()
    val c = supCard(key) ?: return supHome()
    if (!c.done || c.state == SState.NONE) return showSupplier(key)
    val p = c.plan
    val l = c.list
    val st = c.state
    val order = if (st == SState.ORDERED) orderFor(c) else null
    val edit = { slide = 1; showSupplier(key) }
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    body.addView(pageHead(Orders.name(p.name), { supHome() }, logo(p.name, 72, 48)))

    val top = block()
    val h = ui.col()
    h.gravity = Gravity.CENTER_HORIZONTAL
    h.setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(18))
    val (icon, fg, soft) = when (st) {
        SState.ORDERED -> Triple(Icons.CHECK, C.GREEN_INK, C.GREEN_SOFT)
        SState.REFUSED -> Triple(Icons.CLOSE, C.RED_INK, C.RED_SOFT)
        SState.SENT -> Triple(Icons.CHECK, C.BLUE_INK, C.BLUE_SOFT)
        else -> Triple(Icons.CLOCK, C.AMBER_INK, C.AMBER_SOFT)
    }
    h.addView(ui.iconBadge(icon, soft, fg, 60, 30, 2.6f), ui.fixed(60, 60))
    h.addView(ui.text(st.label, 24f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    val said = when (st) {
        SState.OFFLINE -> "La lista è salvata, non la perdi"
        SState.WAITING -> "L'ufficio ordina appena si può"
        SState.REFUSED -> l?.why.orEmpty()
        SState.ORDERED -> whenSaid(l?.officeAt ?: 0)
        else -> whenSaid(l?.sentAt ?: 0)
    }
    if (said.isNotEmpty()) h.addView(ui.text(said, 15f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 3))
    top.addView(h)
    // what was sent (what the office made of it, once it is ordered)
    val sent = if (st == SState.OFFLINE) SupplierOrders.toSend(c.rows).map { it.item to it.boxes }
        else l?.sent.orEmpty().map { p.item(it.ean) to (if (st == SState.ORDERED) l!!.changes[it.ean]?.first ?: it.boxes else it.boxes) } +
            (if (st == SState.ORDERED) l!!.changes.filter { (e, _) -> l.sent.none { it.ean == e } }.map { (e, x) -> p.item(e) to x.first } else emptyList())
    if (st != SState.REFUSED) { top.addView(hair()); top.addView(numbersOf(sent)) }
    body.addView(top, ui.lp(top = 16))

    if (st == SState.ORDERED && l!!.changes.isNotEmpty()) {
        body.addView(secTitle("Cambiati dall'ufficio", "${l.changes.size}"), ui.lp(top = 20))
        val b = block()
        l.changes.entries.forEachIndexed { k, (e, x) ->
            if (k > 0) b.addView(hair(78))
            val asked = l.sent.firstOrNull { it.ean == e }
            val i = p.item(e) ?: SItem(e, asked?.name ?: e, 1.0, 0.0, 0, 0.0, 0.0, 0.0, 0.0, null, 0.0)
            b.addView(supplierItemView(i, x.second, C.AMBER_INK, "${x.first}" to colli(x.first), "chiesti ${asked?.boxes ?: 0}", C.INK) { showProduct(e) })
        }
        body.addView(b, ui.lp(top = 8))
    }

    if (st != SState.REFUSED) {
        body.addView(secTitle("A che punto è"), ui.lp(top = 20))
        val bms = l?.bms == true && st == SState.ORDERED
        val steps = ArrayList<Step>()
        if (st == SState.OFFLINE) {
            steps += Step("Salvato nello scanner", whenSaid(supChanges()[key]?.at ?: 0), true, false)
            steps += Step("Inviato all'ufficio", "Appena torna la rete, da solo", false, true)
        } else steps += Step("Inviato all'ufficio", whenSaid(l?.sentAt ?: 0) + (l?.sentBy?.takeIf { it.isNotEmpty() && it != api.deviceName }?.let { " · $it" } ?: ""), true, false)
        if (st == SState.WAITING) steps += Step("In attesa del minimo", l?.missing?.takeIf { it.isNotEmpty() }?.let { "Mancano $it" } ?: "", false, true)
        steps += if (st == SState.ORDERED) Step("Ordine fatto", whenSaid(l!!.officeAt), true, false) else Step("L'ufficio fa l'ordine", "", false, st == SState.SENT)
        if (bms) steps += Step("Arriva dal BMS", "Lo ricevi in «Trasferimenti»", false, true)
        else if (st != SState.OFFLINE) {
            val booked = order != null && arrivals?.let { Orders.isBooked(order, it.today) } == true
            steps += Step("Prenota scarico", if (booked) "Prenotato per " + Dock.sayDay(order!!.booking!!.date).lowercase() else "", booked, st == SState.ORDERED && !booked)
            steps += Step("Merce arrivata", "", false, booked)
        }
        body.addView(stepsCard(steps), ui.lp(top = 8))
    }

    val left = c.rows.count { !it.inList }
    val sentNow = l?.sent.orEmpty()
    if (st == SState.REFUSED) body.addView(goCard("La tua lista resta salvata", "${SupplierOrders.articles(c.inList)} · la rimandi quando vuoi", edit), ui.lp(top = 16))
    else if ((st == SState.SENT || st == SState.WAITING) && SupplierOrders.changed(c.rows, sentNow)) body.addView(goCard("Modifiche non inviate", "L'ufficio vede ancora la lista di prima", edit), ui.lp(top = 16))
    else if (st != SState.ORDERED && left > 0) body.addView(goCard(if (left == 1) "1 articolo fuori dalla lista" else "$left articoli fuori dalla lista", "Puoi ancora aggiungerli", edit), ui.lp(top = 16))

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(ScrollView(this).keep("supstate:$key").apply { isVerticalScrollBarEnabled = false; addView(body) }, ui.lp(h = 0, weight = 1f))
    val ok = actButton("Fatto") { supHome() }
    root.addView(when {
        st == SState.OFFLINE -> footBar(actButton("Modifica", line = true) { edit() } to 1f, actButton("Riprova", Icons.REFRESH) {
            val w = ui.busy("Invio…"); syncSuppliers { e -> w.close(); if (e != null) toast(orderFail(e)); openSupplier(key) } } to 1.8f)
        st == SState.WAITING -> footBar(actButton("Aggiungi", line = true) { edit() } to 1f, ok to 1.8f)
        st == SState.REFUSED -> footBar(actButton("Scrivi all'ufficio", line = true) { reqFilter = null; go(MainActivity.Tab.REQUESTS) } to 1.4f, ok to 1.2f)
        st == SState.ORDERED && l?.bms == true -> footBar(actButton("Vedi trasferimenti", line = true) { showTransfers() } to 1.4f, ok to 1.2f)
        st == SState.ORDERED && order != null -> {
            val me = { slide = -1; showSupplierState(key) }
            val booked = Orders.isBooked(order, arrivals!!.today)
            footBar(actButton("Vedi ordine", line = true) { slide = 1; showOrder(order, me) } to 1f,
                (if (booked) actButton("Merce arrivata", Icons.CAMERA) { slide = 1; showReceive(order, back = me) } else actButton("Prenota scarico", Icons.CALENDAR) { slide = 1; showBook(order, me) }) to 1.5f)
        }
        st == SState.ORDERED -> footBar(actButton("Nuova lista", line = true) { edit() } to 1f, ok to 1.8f)
        else -> footBar(actButton("Modifica", line = true) { edit() } to 1f, ok to 1.8f)
    })
    showFull(root, dark = false) { supHome() }
    restoreScrolls(root)
    scanHook = { raw -> supplierScan(raw, key) }
    suppliersHook = { showSupplierState(key) }
    freshSuppliers()
}

private fun MainActivity.goCard(title: String, sub: String, onTap: () -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 20, C.LINE)
    r.setPadding(ui.dp(16), ui.dp(14), ui.dp(14), ui.dp(14))
    val t = ui.col()
    t.addView(ui.text(title, 16f, C.INK, ui.bold).lines(2))
    t.addView(ui.text(sub, 14f, C.MUTED).lines(2), ui.lp(top = 1))
    r.addView(t, ui.lp(w = 0, weight = 1f))
    r.addView(ui.icon(Icons.NEXT, C.MUTED, 20, 2f), ui.fixed(20, 20, 10))
    ui.tap(r, 20) { onTap() }
    return r
}

internal fun MainActivity.stepsCard(steps: List<Step>, c: LinearLayout = block().apply { setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(4)) }): View {
    steps.forEachIndexed { i, s ->
        val r = ui.row(Gravity.TOP)
        val rail = FrameLayout(this)
        if (i < steps.size - 1) rail.addView(View(this).apply { setBackgroundColor(C.LINE2) }, FrameLayout.LayoutParams(ui.dp(2), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.dp(24) })
        val dot = if (s.done) ui.iconBadge(Icons.CHECK, C.GREEN_INK, Color.WHITE, 24, 14, 3f) else View(this).apply { background = ui.bg(C.CARD, 999, if (s.now) C.BLUE else 0xFFC5CAD6.toInt(), 2) }
        rail.addView(dot, FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.TOP))
        r.addView(rail, LinearLayout.LayoutParams(ui.dp(24), LinearLayout.LayoutParams.MATCH_PARENT))
        val t = ui.col()
        t.addView(ui.text(s.title, 15f, if (s.done || s.now) C.INK else C.MUTED, if (s.now) ui.bold else ui.medium).lines(2), ui.lp(top = 1))
        if (s.sub.isNotEmpty()) t.addView(ui.text(s.sub, 13f, C.MUTED).lines(2), ui.lp(top = 1))
        t.setPadding(0, 0, 0, ui.dp(14))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 14))
        c.addView(r)
    }
    return c
}

// ---------------------------------------------------------------- a scan
/**
 * Opens the item on the card of its supplier. key = the supplier on screen (looked at first). In no list: the page where the store
 * says whose it is ([openProposal]). false = this scanner has no lists yet.
 */
internal fun MainActivity.supplierScan(raw: String, key: String?): Boolean {
    val ks = Catalog.keys(raw).ifEmpty { return false }
    val p0 = pending
    if (sheet.isOpen && p0 != null && (p0.supplier != null || p0.prop != null) && Catalog.keys(p0.scan).firstOrNull() == ks.first()) {
        p0.boxes = (p0.boxes + 1).coerceAtMost(SupplierOrders.MAX); beep(Kind.ORDER); showItem(); return true
    }
    val names = ks + listOfNotNull(catalog?.find(raw)?.ean)            // another barcode of the same item
    val plans = suppliers?.plans.orEmpty().let { l -> l.filter { it.key == key } + l.filter { it.key != key } }
    for (p in plans) for (k in names) p.item(k)?.let { i ->
        val to = p.key
        openSupplierItem(to, i.ean, raw) { showSupplier(to) }
        return true
    }
    if (sheet.isOpen) sheet.close()
    if (key == null && plans.isEmpty()) return false
    // an item of the DETERSIVI list opens there
    val v = catalog?.judge(raw)
    if (v != null && v.kind in setOf(Kind.ORDER, Kind.SUBSTITUTE, Kind.NOT_AVAILABLE)) { toast("È nella lista DETERSIVI"); tab = MainActivity.Tab.SCAN; render(); openItem(raw) }
    else openProposal(raw) { if (key != null) showSupplier(key) else render() }
    return true
}

internal fun MainActivity.openSupplierItem(key: String, ean: String, raw: String, after: () -> Unit) {
    val p = suppliers?.plans?.firstOrNull { it.key == key } ?: return
    val i = p.item(ean) ?: return
    val r = supRow(key, ean) ?: return
    val known = catalog?.find(ean)
    val item = Item(i.ean, i.name.ifEmpty { known?.name ?: i.ean }, 1, emptyList(), "", "", p.name, i.pack)
    val x = Pending(raw, Verdict(Kind.ORDER, item, null), if (r.boxes > 0) r.boxes else 1, remind = false)
    x.supplier = key
    x.after = after
    r.line?.reason?.let { w -> x.reason = if (w in WHY_REASONS || w == SupplierOrders.WHY_MIN) w else { x.other = w; "Altro" } }
    pending = x
    beep(Kind.ORDER)
    showItem()
    sheet.top()
}

internal fun MainActivity.supRow(key: String, ean: String): SRow? {
    val v = suppliers ?: return null
    val p = v.plans.firstOrNull { it.key == key } ?: return null
    val c = supChanges()[key]
    return SupplierOrders.row(p, ean, SupplierOrders.lines(v.lists.firstOrNull { it.supplier == key && it.status != "ordered" }, c), ::countedOf, SupplierOrders.auto(p, v, c, supToday()))
}

/** This store's numbers of a supplier's item for the card: the plan's, with the catalog's history when it has it. */
internal fun MainActivity.supInfo(r: SRow): StoreInfo {
    val i = r.item
    val c = catalog?.info(i.ean) ?: StoreInfo()
    return c.copy(stock = i.stock, sold30 = c.sold30 ?: i.daily * 30, sold90 = c.sold90 ?: i.sold90, transitBoxes = i.transit / i.pack, suggestBoxes = r.sugg, pack = i.pack,
        lastSaleDays = c.lastSaleDays ?: i.lastDays, suspect = i.stock < 0 || SupplierOrders.still(i))
}

/** «La Briantina €673 · minimo ok» with the boxes on the card counted in. */
internal fun MainActivity.supTotalLine(key: String, ean: String, boxes: Int): String {
    val c = supCard(key) ?: return ""
    val m = c.plan.min
    val mine = c.plan.item(ean) ?: return ""
    fun sum(eur: Boolean) = c.rows.filter { it.item.ean != ean && it.inList }.let { SupplierOrders.total(it, eur) } + boxes * (if (eur) mine.price else 1.0)
    val v = if (m != null && !m.eur) sum(false).toInt().let { "$it ${colli(it)}" } else SupplierOrders.euro(sum(true))
    return Orders.name(c.plan.name) + " " + v + (if (m == null) "" else if (sum(m.eur) >= m.value - 0.005) " · minimo ok" else " · minimo ${SupplierOrders.minText(m)}")
}

/** What was decided on the card goes in the supplier's list. Returns what to flash. */
internal fun MainActivity.supCommit(p: Pending, ean: String, why: String?): String? {
    val key = p.supplier ?: return null
    val r = supRow(key, ean) ?: return null
    if (p.boxes == 0 && r.sugg <= 0) { if (r.line != null) { supPut(key, ean, null); return "Tolto: ${r.item.name.take(36)}" }; return null }
    supPut(key, ean, supLine(r, p.boxes, p.boxes > 0, why))
    return when {
        p.boxes == 0 -> "Tolto dalla lista: ${r.item.name.take(36)}"
        else -> "In lista: ${r.item.name.take(36)} · ${p.boxes} ${colli(p.boxes)}"
    }
}

// ---------------------------------------------------------------- Da contare
internal fun MainActivity.showToCount() {
    val back = { leaveFields(); home() }
    val again = { showToCount() }
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    val add = ui.row()
    add.background = ui.bg(C.BLUE_SOFT, 999)
    add.setPadding(ui.dp(14), 0, ui.dp(16), 0)
    add.addView(ui.icon(Icons.PLUS, C.BLUE_INK, 18, 2.4f), ui.fixed(18, 18))
    add.addView(ui.text("Aggiungi", 15f, C.BLUE_INK, ui.bold).oneLine(), ui.lp(w = WRAP, start = 6))
    add.contentDescription = "Aggiungi un articolo da contare"
    add.layoutParams = LinearLayout.LayoutParams(WRAP, ui.dp(44))
    ui.tap(add, 999) { showSearchPage(back = again) { ean, _ -> countAdd(ean) { again() } } }
    body.addView(pageHead("Da contare", back, add))
    val items = toCount.all()
    if (items.isEmpty()) {
        val c = block()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(24))
        c.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN_INK, 60, 30, 2.6f), ui.fixed(60, 60))
        c.addView(ui.text("Niente da contare", 20f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
        c.addView(ui.text("Scansiona un articolo per aggiungerlo", 15f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 3))
        body.addView(c, ui.lp(top = 16))
    } else {
        val c = block()
        items.forEachIndexed { k, it ->
            if (k > 0) c.addView(hair(78))
            val sys = stockOf(it.ean)
            val right = ui.row()
            val b = ui.text("Conta", 15f, C.BLUE_INK, ui.bold).apply { gravity = Gravity.CENTER; background = ui.bg(C.BLUE_SOFT, 999); setPadding(ui.dp(18), 0, ui.dp(18), 0); contentDescription = "Conta ${it.name}" }
            ui.tap(b, 999) { countNow(it.ean, it.name, again) }
            right.addView(b, LinearLayout.LayoutParams(WRAP, ui.dp(44)))
            val x = ui.icon(Icons.CLOSE, C.MUTED, 44, 2.2f).apply { val q = ui.dp(13); setPadding(q, q, q, q); contentDescription = "Togli ${it.name}" }
            ui.tap(x, 999) { toCount.remove(it.ean); saveToCount(); again() }
            right.addView(x, ui.fixed(44, 44, 2))
            c.addView(countRow(it.ean, it.name, if (sys == null) "" else "A sistema ${SupplierOrders.num(sys)} pz", (sys ?: 0.0) < 0, right))
        }
        body.addView(c, ui.lp(top = 16))
    }
    val reps = this.list.server?.stockReports.orEmpty().sortedByDescending { it.createdAt }.take(20)
    if (reps.isNotEmpty()) {
        body.addView(secTitle("Segnalate all'ufficio", "${reps.size}"), ui.lp(top = 20))
        val c = block()
        reps.forEachIndexed { k, r ->
            if (k > 0) c.addView(hair(78))
            val (t, fg, soft) = when (r.status) {
                "fixed" -> Triple("Corretta", C.GREEN_INK, C.GREEN_SOFT)
                "rejected" -> Triple("Respinta", C.RED_INK, C.RED_SOFT)
                else -> Triple("In attesa", C.BLUE_INK, C.BLUE_SOFT)
            }
            val chip = ui.text(t, 13f, fg, ui.bold).apply { background = ui.bg(soft, 999); setPadding(ui.dp(11), ui.dp(5), ui.dp(11), ui.dp(5)) }
            c.addView(countRow(r.ean, r.name, "Sistema ${r.systemQty?.let { q -> SupplierOrders.num(q) } ?: "–"}, contati ${r.counted}" + (if (r.status == "rejected" && r.answer.isNotEmpty()) "\n${r.answer}" else ""), false, chip))
        }
        body.addView(c, ui.lp(top = 8))
    }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(ScrollView(this).keep("tocount").apply { isVerticalScrollBarEnabled = false; addView(body) }, ui.lp(h = 0, weight = 1f))
    showFull(root, dark = false, back = back)
    restoreScrolls(root)
    scanHook = { raw -> countAdd(raw) { again() }; true }
    suppliersHook = again
    freshSuppliers()
}

private fun MainActivity.countRow(ean: String, name: String, sub: String, red: Boolean, right: View): View {
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(11), ui.dp(8), ui.dp(11))
    r.addView(ui.photo(ean, name, 52), ui.fixed(52, 52))
    val c = ui.col()
    c.addView(ui.text(name.ifEmpty { ean }, 14f, C.INK, ui.bold).lines(4))
    c.addView(ui.text(ean, 12f, C.MUTED).oneLine(), ui.lp(top = 3))
    if (sub.isNotEmpty()) c.addView(ui.text(sub, 12f, if (red) C.RED_INK else C.MUTED).lines(3), ui.lp(top = 1))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    r.addView(right, (right.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(WRAP, WRAP)).apply { marginStart = ui.dp(8) })
    return r
}

/** The stock in the system: from the suppliers' numbers of the day or the catalog (null = this scanner does not know it). */
private fun MainActivity.stockOf(ean: String): Double? =
    suppliers?.plans?.firstNotNullOfOrNull { it.item(ean) }?.stock ?: catalog?.info(ean)?.stock

private fun MainActivity.countAdd(raw: String, then: () -> Unit) {
    val ks = Catalog.keys(raw).ifEmpty { return }
    val known = catalog?.find(raw)
    val i = (ks + listOfNotNull(known?.ean)).firstNotNullOfOrNull { k -> suppliers?.plans?.firstNotNullOfOrNull { it.item(k) } }
    fun put(ean: String, name: String) {
        if (toCount.has(ean)) toast("È già in «Da contare»") else { toCount.add(ean, name, System.currentTimeMillis()); saveToCount(); beep(Kind.ORDER) }
        then()
    }
    if (i != null) return put(i.ean, i.name)
    if (known != null) return put(known.ean, known.name)
    val w = ui.busy("Cerco l'articolo…")
    io.execute {
        val r = runCatching { api.fetchProduct(ks.first()) }
        main.post {
            w.close()
            val c = r.getOrNull()
            if (c != null) put(ks.first(), c.name) else { beep(Kind.UNKNOWN); toast(if (r.isFailure) "Serve la connessione: riprova con il Wi-Fi" else "Codice non trovato"); then() }
        }
    }
}

private fun MainActivity.countNow(ean: String, name: String, again: () -> Unit) {
    fun go(s: StoreInfo) { slide = 1; showCount(ean, name, s, after = { n -> slide = -1; again(); toast("Segnalato: $n pz") }, back = { slide = -1; again() }) }
    val i = suppliers?.plans?.firstNotNullOfOrNull { it.item(ean) }
    val c = catalog?.info(ean)
    if (i != null) return go((c ?: StoreInfo()).copy(stock = i.stock, pack = i.pack))
    if (c != null) return go(c)
    val w = ui.busy("Leggo la giacenza…")
    io.execute {
        val r = runCatching { api.fetchProduct(ean) }
        main.post {
            w.close()
            val s = r.getOrNull()?.let { Products.stockInfo(it) }
            if (s != null) go(s) else toast(if (r.isFailure) "Serve la connessione: riprova con il Wi-Fi" else "Giacenza non disponibile per questo articolo")
        }
    }
}
