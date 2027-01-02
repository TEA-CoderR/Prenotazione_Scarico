package it.casate.scanner

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

/** Where the store was in the results: the card of an item brings back to the same place. tab: 0 «Ordinabili» · 1 «Da chiedere» · null = not chosen. */
internal class SearchState(var q: String = "", var tab: Int? = null, var chip: String? = null, var more: Boolean = false, var y: Int = 0)

/**
 * The results of the search (RONALDO, 2027-01-02): «Ordinabili n» · «Da chiedere n», the categories as chips, one card per category; each
 * row adds to the list it belongs to (DETERSIVI or its weekly supplier) without leaving the page. New for this store = blue corner.
 * [leaving] = an item is opened (remembered for «Articoli aperti»); [reopen] = the page is not there any more: show it again, true = done.
 */
internal class SearchList(private val a: MainActivity, private val detOnly: Boolean, private val st: SearchState, private val body: LinearLayout, private val scroll: ScrollView,
                          private val leaving: (String, String, Boolean) -> Unit, private val reopen: () -> Boolean) {
    private val ui = a.ui
    private var found = SearchResults.Found(emptyList(), emptyList(), emptyList())
    private var others: List<ProductHit> = emptyList()
    private var searching = false
    private var wait: List<PageRow> = emptyList()
    private var made = 0
    private var list: LinearLayout? = null
    private val tail = ui.col()

    init {
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> if (list != null) st.y = y; more() }
    }

    fun find(q: String) {
        if (q != st.q) { st.q = q; st.tab = null; st.chip = null; st.more = false; st.y = 0 }
        others = emptyList()
        searching = true
        // no suppliers' lists on a scanner that cannot order from them
        val plans = if (ORDERS_LIVE) a.suppliers?.plans.orEmpty() else emptyList()
        found = SearchResults.find(q, a.catalog, plans) { key, ean -> a.supRow(key, ean)?.inList == true }
    }

    /** What the office publishes besides the lists: nothing above it moves. */
    fun others(q: String, l: List<ProductHit>) {
        if (q != st.q) return
        searching = false
        val have = (found.order + found.ask + found.no).mapTo(HashSet()) { it.ean.trimStart('0') }
        others = l.filter { it.ean.trimStart('0') !in have }
        if (list == null) return
        fillTail()
    }

    private val tab get() = st.tab ?: if (found.order.isEmpty() && found.ask.isNotEmpty()) 1 else 0

    fun show(q: String) {
        list = null
        body.removeAllViews()
        if (q != st.q) return                       // still typing: the new results come in a moment
        val y = st.y
        body.addView(a.lineTabs(listOf("Ordinabili ${found.order.size}", "Da chiedere ${found.ask.size}"), tab) { st.tab = it; st.chip = null; st.y = 0; show(q) })
        val rows = if (tab == 0) found.order else found.ask
        val all = SearchResults.sections(rows, detOnly)
        if (all.none { it.title == st.chip }) st.chip = null
        if (all.size > 1) {
            val chips = ui.row()
            fun chip(label: String, key: String?) {
                val on = st.chip == key
                val t = ui.text(label, 14f, if (on) Color.WHITE else C.INK, ui.bold).oneLine()
                t.gravity = Gravity.CENTER
                t.background = if (on) ui.bg(C.INK, 999) else ui.bg(C.CARD, 999, C.LINE2)
                t.setPadding(ui.dp(14), 0, ui.dp(14), 0)
                t.isSelected = on
                ui.tap(t, 999) { t.haptic(); st.chip = key; st.y = 0; show(q) }
                chips.addView(t, LinearLayout.LayoutParams(WRAP, ui.dp(36)).apply { if (chips.childCount > 0) marginStart = ui.dp(8) })
            }
            chip("Tutti", null)
            for (s in all) chip(s.title, s.title)
            body.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; setPadding(0, 0, ui.dp(16), 0); addView(chips) }
                .also { h -> h.post { chips.children().firstOrNull { it.isSelected }?.let { v -> if (v.right > h.width) h.scrollTo(v.left - ui.dp(16), 0) } } },
                ui.lp(top = 12).apply { marginEnd = -ui.dp(16) })
        }
        if (tab == 1 && rows.isNotEmpty()) body.addView(ui.text("I grossisti li hanno, noi non ancora. Se ti servono, chiedili: l'ufficio ti risponde qui.", 13f, C.MUTED).lines(3), ui.lp(top = 12))
        wait = all.filter { st.chip == null || it.title == st.chip }.flatMap { s ->
            listOf(PageRow(18) { a.secTitle(s.title, "${s.rows.size}") }) +
                s.rows.mapIndexed { i, r -> PageRow(if (i == 0) 8 else 0) { a.piece(i, s.rows.size) { row(r) } } }
        } + (if (tab == 0 && st.chip == null) listOf(PageRow(18) { tail }) else emptyList())
        (tail.parent as? LinearLayout)?.removeView(tail)
        fillTail()
        made = 0
        val l = ui.col()
        body.addView(l)
        list = l
        make(10 + y / ui.dp(80))
        scroll.scrollTo(0, y)
    }

    private fun LinearLayout.children(): List<View> = (0 until childCount).map { getChildAt(it) }
    private fun make(n: Int) {
        val l = list ?: return
        val to = minOf(wait.size, made + n)
        while (made < to) { val i = wait[made++]; l.addView(i.make(), ui.lp(top = i.top)) }
    }
    private fun more() {
        if (list != null && made < wait.size && scroll.scrollY + scroll.height > body.height - ui.dp(700)) scroll.post { make(12) }
    }

    // ------------------------------------------------------------ a row
    private fun row(r: SearchResults.Row): View {
        val f = FrameLayout(a)
        val v = ui.row(Gravity.TOP)
        v.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
        v.addView(ui.photo(r.ean, r.name, 48, C.MUTED, zoomable = false))
        val c = ui.col()
        c.addView(ui.text(r.name.ifEmpty { r.ean }, 15f, C.INK, ui.bold).lines(3).apply { setPadding(0, 0, if (r.fresh) ui.dp(30) else 0, 0) })
        val low = ui.row(Gravity.BOTTOM)
        val t = ui.col()
        t.addView(ui.text(r.ean, 13f, C.MUTED).oneLine())
        val line = stockLine(r)
        if (line.isNotEmpty()) t.addView(ui.text("", 13f, C.MUTED).apply { text = line }.oneLine(), ui.lp(top = 2))
        low.addView(t, ui.lp(w = 0, weight = 1f))
        low.addView(if (r.group == SearchResults.Group.ASK) ask(r) else add(r), ui.lp(w = WRAP, start = 8))
        c.addView(low, ui.lp(top = 4))
        v.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
        ui.tap(v, 0) { open(r) }
        v.contentDescription = r.name + if (r.fresh) " · novità" else ""
        f.addView(v)
        if (r.fresh) f.addView(Ribbon(a), FrameLayout.LayoutParams(ui.dp(46), ui.dp(46), Gravity.TOP or Gravity.END))
        return f
    }

    /** «Hai 7 · 12 pz/collo»; an item the store never had: only the box. */
    private fun stockLine(r: SearchResults.Row): CharSequence {
        val s = r.stock?.takeIf { !r.fresh && r.group == SearchResults.Group.ORDER }
        val p = r.pack?.takeIf { it > 0 }?.let { "${SupplierOrders.num(it)} pz/collo" }
        if (s == null) return p.orEmpty()
        val num = SupplierOrders.num(s)
        return SpannableString(listOfNotNull("Hai $num", p).joinToString(" · ")).apply {
            setSpan(StyleSpan(Typeface.BOLD), 4, 4 + num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(if (s <= 0) C.RED_INK else C.INK), 4, 4 + num.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun boxes(r: SearchResults.Row): Int =
        if (r.supplier != null) a.supRow(r.supplier, r.ean)?.let { if (it.inList) it.boxes else 0 } ?: 0 else a.list.line(r.ean)?.boxes ?: 0

    /** «Aggiungi» = what is suggested, at least a box; then − n +. */
    private fun add(r: SearchResults.Row): View {
        var was = boxes(r)
        var n = was
        val f = FrameLayout(a)
        lateinit var st: Stepper
        val press = ui.text("Aggiungi", 15f, C.BLUE_INK, ui.bold).oneLine().apply { gravity = Gravity.CENTER; background = ui.bg(C.BLUE_SOFT, 12); contentDescription = "Aggiungi: " + r.name }
        fun paint() {
            press.visibility = if (n > 0) View.INVISIBLE else View.VISIBLE
            st.view.visibility = if (n > 0) View.VISIBLE else View.INVISIBLE
            st.view.contentDescription = "In lista: " + r.name
        }
        fun decided() {
            if (n == was) return
            val keep = {
                val had = was
                save(r, n); was = n; paint()
                if (had == 0 || n == 0) a.notice.show(Said.put(r.list, r.name, n, had))
            }
            val i = r.supplier?.let { a.supRow(it, r.ean) }?.item
            if (i != null && SupplierOrders.askBig(i, was, n)) a.bigLineCheck(i, n, { n = was; st.refresh(); paint() }, keep) else keep()
        }
        st = Stepper(ui, { n }, { n = it.coerceAtMost(SupplierOrders.MAX) }, 0, 38, 17f, r.name.ifEmpty { r.ean }, onChange = { supStepped = System.currentTimeMillis() }, onDone = { decided() }, keyWide = 34)
        ui.tap(press, 12) {
            val sugg = r.supplier?.let { a.supRow(it, r.ean)?.sugg } ?: Catalog.startBoxes(null, a.catalog?.info(r.ean), r.pack)
            n = sugg.coerceIn(1, SupplierOrders.MAX); st.refresh(); a.buzz(30); decided()
        }
        f.addView(press, FrameLayout.LayoutParams(ui.dp(92), ui.dp(38), Gravity.END))
        f.addView(st.view, FrameLayout.LayoutParams(ui.dp(106), ui.dp(38), Gravity.END))
        paint()
        return f
    }

    private fun save(r: SearchResults.Row, n: Int) {
        if (r.supplier != null) {
            val x = a.supRow(r.supplier, r.ean) ?: return
            return a.supStep(r.supplier, r.ean, SupplierOrders.set(x, n)?.let { l -> a.supLine(x, l.boxes, l.ok, l.reason) })
        }
        if (n <= 0) return a.removeLine(r.ean)
        val old = a.list.line(r.ean)
        a.change(Line(r.ean, r.name.take(120), n, "griglia", reason = old?.reason, updatedBy = a.api.deviceName, updatedAt = System.currentTimeMillis()))
    }

    /** «Chiedi»: asked to the office with one tap; «Chiesto» opens the conversation (there it can be taken back). */
    private fun ask(r: SearchResults.Row): View {
        val box = FrameLayout(a)
        fun paint(busy: Boolean = false) {
            box.removeAllViews()
            val q = a.list.request(r.ean)?.takeIf { it.status != "cancelled" }
            val lp = FrameLayout.LayoutParams(WRAP, ui.dp(38), Gravity.END)
            if (q != null) {
                val t = ui.text(if (q.status == "open") "Chiesto" else "Risposta", 15f, if (q.status == "open") C.GREEN_INK else C.BLUE_INK, ui.bold).oneLine().apply { gravity = Gravity.CENTER; setPadding(ui.dp(8), 0, ui.dp(4), 0) }
                ui.tap(t, 12) { a.openThread(q) }
                box.addView(t, lp)
                return
            }
            val t = ui.text(if (busy) "Invio…" else "Chiedi", 15f, if (busy) C.MUTED else C.INK, ui.bold).oneLine().apply {
                gravity = Gravity.CENTER; background = ui.bg(C.CARD, 12, C.LINE2); setPadding(ui.dp(16), 0, ui.dp(16), 0); contentDescription = "Chiedi: " + r.name
            }
            if (!busy) ui.tap(t, 12) {
                t.haptic()
                paint(true)
                val at = a.api.store
                a.io.execute {
                    val res = runCatching { a.api.askOffice(r.ean, r.name, Requests.itemKind(Verdict(Kind.OUT, r.item, null)), "other", null, "Vorrei ordinarlo: lo ha un grossista", null); a.api.fetchList() }
                    a.main.post {
                        if (a.isDestroyed) return@post
                        val e = res.exceptionOrNull()
                        if (e is ApiError && e.status == 401) return@post a.unpaired()
                        if (e == null && a.api.store == at) a.list.applied(res.getOrThrow(), emptyList())
                        paint()
                        if (e == null) a.notice.show(Said("Chiesto all'ufficio", r.name))
                        else ui.notice("Non inviata", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                    }
                }
            }
            box.addView(t, lp)
        }
        paint()
        return box
    }

    /** The card of the item; afterwards the same place in the results, with what was decided there. */
    private fun open(r: SearchResults.Row) {
        leaving(r.ean, r.name, r.supplier == null)
        val after = { if (!reopen()) show(st.q) }
        if (r.supplier != null) return a.openSupplierItem(r.supplier, r.ean, r.ean, null, after)
        val v = a.catalog?.judge(r.ean) ?: return
        if (v.item != null && a.routeDet(r.ean, v) == Route.To.OFFICE) a.openOffice(r.ean, v.item, after) else a.openItem(r.ean, null, after)
    }

    // ------------------------------------------------------------ what cannot be ordered now
    private fun fillTail() {
        tail.removeAllViews()
        val n = found.no.size + others.size
        val empty = found.order.isEmpty() && found.ask.isEmpty()
        if (n == 0) {
            if (empty) tail.addView(ui.text(if (searching) "Cerco…" else if (st.q.all { it.isDigit() }) "Premi Cerca per aprire questo codice" else "Nessun articolo. Prova con un'altra parola o con il codice a barre", 14f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
            return
        }
        val open = st.more || empty
        val head = ui.row()
        head.minimumHeight = ui.dp(44)
        head.addView(ui.text("Non ordinabili adesso", 15f, C.MUTED, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f, start = 2))
        head.addView(ui.text(if (others.size >= 30) "$n+" else "$n", 14f, C.MUTED, ui.bold))
        if (!empty) {
            head.addView(ui.icon(Icons.NEXT, C.MUTED, 16, 2.2f).apply { rotation = if (open) -90f else 90f }, ui.fixed(16, 16, 8))
            ui.tap(head, 10) { st.more = !st.more; fillTail() }
        }
        head.contentDescription = "Non ordinabili adesso $n"
        tail.addView(head)
        if (!open) return
        val rows: List<() -> View> = found.no.map { r -> { noRow(r.ean, r.name, why(r)) { open(r) } } } +
            others.map { h -> { noRow(h.ean, h.name, h.dept.lowercase().replaceFirstChar { it.uppercase() }) { leaving(h.ean, h.name, false); a.showProduct(h.ean) } } }
        for ((i, m) in rows.take(MAX_NO).withIndex()) tail.addView(a.piece(i, minOf(rows.size, MAX_NO), m), ui.lp(top = if (i == 0) 4 else 0))
        if (rows.size > MAX_NO) tail.addView(ui.text("Altri ${rows.size - MAX_NO}: scrivi una parola in più", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    }

    private fun why(r: SearchResults.Row): String {
        val it = r.item ?: return ""
        val v = a.catalog?.judge(r.ean) ?: return ""
        if (a.routeDet(r.ean, v) == Route.To.OFFICE) return "Lo ordina l'ufficio"
        return when (Catalog.judgeItem(it).kind) {
            Kind.SUBSTITUTE -> "Sostituito"
            Kind.NOT_AVAILABLE -> "Nessun grossista lo ha"
            Kind.URGENT_ONLY -> "Solo urgenze"
            Kind.OUT -> "Fuori assortimento"
            else -> "Non ordinabile"
        }
    }

    private fun noRow(ean: String, name: String, note: String, onTap: () -> Unit): View {
        val v = ui.row()
        v.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        v.addView(ui.photo(ean, name, 48, C.MUTED, zoomable = false))
        val c = ui.col()
        c.addView(ui.text(name.ifEmpty { ean }, 15f, C.INK, ui.bold).lines(2))
        c.addView(ui.text(listOf(ean, note).filter { it.isNotEmpty() }.joinToString(" · "), 13f, C.MUTED).lines(2), ui.lp(top = 3))
        v.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
        v.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), ui.fixed(18, 18, 6))
        return ui.tap(v, 0) { onTap() }
    }

    private companion object { const val MAX_NO = 60 }
}

/** «NOVITÀ» across the top right corner of a row. */
private class Ribbon(c: Context) : View(c) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.BLUE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; letterSpacing = 0.04f }
    private val band = Path()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(g: Canvas) {
        val w = width.toFloat()
        val b = w * 0.43f                                  // how much of the edge the band takes
        band.rewind()
        band.moveTo(0f, 0f); band.lineTo(b, 0f); band.lineTo(w, w - b); band.lineTo(w, w); band.close()
        g.drawPath(band, fill)
        g.save()
        g.rotate(45f, w / 2, w / 2)
        ink.textSize = w * 0.205f
        // the middle of the band: (w + b/2) / 2 from the left, (w − b/2) / 2 from the top, seen along the diagonal
        g.drawText("NOVITÀ", w / 2, w / 2 - b / 2 * 0.7071f - (ink.ascent() + ink.descent()) / 2, ink)
        g.restore()
    }
}
