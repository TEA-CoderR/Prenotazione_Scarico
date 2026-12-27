package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView

/** The view open on the VOLANTINO page. */
internal var volFilter = Volantino.Filter.TODO
/** The department chosen on the VOLANTINO page (null = all, grouped by department). */
internal var volCat: String? = null

private fun when2(v: VolantinoInfo): String {
    val d = Volantino.daysTo(v.start, java.time.LocalDate.now()) ?: return ""
    val end = Volantino.daysTo(v.end, java.time.LocalDate.now()) ?: 0
    return when {
        d > 1 -> "inizia tra $d gg"
        d == 1L -> "inizia domani"
        d == 0L -> "inizia oggi"
        end >= 0 -> "in corso · finisce tra $end gg"
        else -> "finito"
    }
}

internal fun MainActivity.volRows(): List<Volantino.Row> {
    val cat = catalog ?: return emptyList()
    return Volantino.rows(cat.volantinoItems(), { e -> list.line(e) }, { e -> packOf(e) })
}

/** Only items the DETERSIVO list takes (Griglia, substitutes, not-in-Griglia from the wholesaler). */
private fun MainActivity.canAdd(ean: String): Boolean = when (catalog?.judge(ean)?.kind) {
    Kind.ORDER, Kind.SUBSTITUTE, Kind.URGENT_ONLY -> true
    else -> false
}

private fun MainActivity.addVol(v: VolantinoInfo, r: Volantino.Row, boxes: Int, quiet: Boolean) {
    if (boxes <= 0) return
    val verdict = catalog?.judge(r.ean) ?: return
    val now = System.currentTimeMillis()
    val reason = Volantino.reason(v)
    val line = when (verdict.kind) {
        Kind.ORDER -> Line(verdict.item!!.ean, verdict.item.name.take(120), boxes, "griglia", reason = reason, updatedBy = api.deviceName, updatedAt = now)
        Kind.SUBSTITUTE -> verdict.substitute!!.let { s ->
            Line(s.ean, s.name.take(120), boxes, "sub", reason = reason, origEan = verdict.item?.ean, origName = verdict.item?.name?.take(120),
                updatedBy = api.deviceName, updatedAt = now)
        }
        Kind.URGENT_ONLY -> Line(verdict.item!!.ean, verdict.item.name.take(120), boxes, "urgent", reason = reason, updatedBy = api.deviceName, updatedAt = now)
        else -> return
    }
    val old = list.line(line.ean)
    change(if (old != null && old.boxes > 0) line.copy(boxes = maxOf(old.boxes, boxes)) else line)
    if (!quiet) toast("In lista: ${line.name.take(30)} · ${line.boxes} ${colli(line.boxes)}")
}

/** A department chip: name + number (selected = dark, like the filters of «Ordini passati»). */
internal fun MainActivity.catChip(label: String, n: Int, on: Boolean, onClick: () -> Unit): View {
    val r = ui.row()
    r.minimumHeight = ui.dp(36)
    r.background = if (on) ui.bg(C.INK, 999) else ui.bg(C.CARD, 999, C.LINE2)
    r.setPadding(ui.dp(12), 0, ui.dp(10), 0)
    r.addView(ui.text(label, 13f, if (on) Color.WHITE else C.INK, if (on) ui.bold else ui.medium).oneLine())
    r.addView(ui.num("$n", 12f, if (on) 0xFFC9D3E8.toInt() else C.FAINT), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
    return ui.tap(r, 999) { r.haptic(); onClick() }
}

/** The VOLANTINO page: what is still to prepare (suggested boxes, «Aggiungi»), what is covered, what is in the list. */
internal fun MainActivity.volantinoTab(): View {
    val v = catalog?.volantino
    if (v == null) return v5.page(v5.hdr("Volantino") { go(MainActivity.Tab.SCAN) }, v5.empty("L'ufficio non ha ancora caricato il volantino"))
    val rows = volRows()
    val counts = Volantino.counts(rows)
    val filters = Volantino.Filter.values()
    val head = ui.col()
    head.addView(v5.hdr("Volantino") { go(MainActivity.Tab.SCAN) })
    head.addView(v5.text(listOf("${Volantino.dm(v.start)} – ${Volantino.dm(v.end)}", "${rows.size} articoli", when2(v)).filter { it.isNotEmpty() }.joinToString(" · "), 14f, K5.MUT, 400).lines(2),
        ui.lp(start = 20).apply { marginEnd = ui.dp(20) })
    head.addView(v5.chips(filters.map { "${it.label} · ${counts[it] ?: 0}" }, filters.indexOf(volFilter), "vol:tabs") { volFilter = filters[it]; render() })

    val all = Volantino.page(rows, volFilter) { e -> catalog?.find(e)?.name ?: e }
    // departments of this view (tap = only that one, tap again = all)
    val cats = Volantino.cats(all)
    if (volCat != null && cats.none { it.first == volCat }) volCat = null
    val find = Finder(this, "vol").also { finder = it }
    val body = ui.col()
    if (all.isNotEmpty()) body.addView(find.topField("Cerca nel volantino"), ui.lp(h = ui.dp(46), top = 12, start = 16).apply { marginEnd = ui.dp(16) })
    if (cats.size > 1) {
        val r = ui.row()
        r.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), 0)
        fun chip(label: String, n: Int, on: Boolean, f: () -> Unit) = r.addView(v5.pill("$label $n", if (on) K5.BLUE else K5.MUT, K5.CARD, 32) { f() },
            LinearLayout.LayoutParams(ui.WRAP, ui.dp(32)).apply { if (r.childCount > 0) marginStart = ui.dp(6) })
        chip("Tutti", all.size, volCat == null) { volCat = null; render() }
        for ((c, n) in cats) chip(c.lowercase().replaceFirstChar { it.uppercase() }, n, c == volCat) { volCat = if (c == volCat) null else c; render() }
        body.addView(HorizontalScrollView(this).keep("vol:chips:$volFilter").apply { isHorizontalScrollBarEnabled = false; addView(r) })
    }
    val page = Volantino.inCat(all, volCat)
    val views = HashMap<Volantino.Row, View>()
    if (page.isEmpty()) {
        val (t, h) = when (volFilter) {
            Volantino.Filter.TODO -> "Niente da preparare" to "Con la giacenza e gli arrivi basta per tutto il volantino."
            Volantino.Filter.COVERED -> "Nessun articolo già coperto" to "Qui finiscono quelli per cui basta quello che hai."
            Volantino.Filter.DONE -> "Ancora niente in lista" to "Premi «Aggiungi» sugli articoli da preparare."
        }
        val e = ui.col()
        e.gravity = Gravity.CENTER_HORIZONTAL
        e.addView(v5.icon(I5.CHECK, 40, K5.GREEN, 2.4f))
        e.addView(v5.text(t, 17f, K5.INK, 700).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
        e.addView(v5.text(h, 13.5f, K5.GREY, 500, line = 1.35f).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
        body.addView(e, ui.lp(top = 42, start = 30).apply { marginEnd = ui.dp(30) })
    }
    // all departments: one titled group each (A→Z); one department: its items only
    val groups = if (volCat == null) Volantino.groups(page) else listOf(null to page)
    for ((cat, rs) in groups) {
        if (rs.isEmpty()) continue
        val sec = ui.col()
        if (cat != null && groups.size > 1) sec.addView(v5.sec(cat.lowercase().replaceFirstChar { it.uppercase() }, "${rs.size}")) else sec.addView(View(this), ui.fixed(1, 12))
        val card = v5.grp()
        sec.addView(card, v5.grpLp())
        body.addView(find.group(sec))
        for (r in rs) card.addView(find.row(volRow(v, r), catalog?.find(r.ean)?.name, r.ean, cat).also { views[r] = it })
    }
    body.addView(find.extra(v5.note("Solo gli articoli della lista Detersivi · stima dai volantini passati")))

    val bulk = page.filter { volFilter == Volantino.Filter.TODO && Volantino.bulk(it) && canAdd(it.ean) }
    var bar: LinearLayout? = null
    if (bulk.isNotEmpty()) {
        val b = ui.col()
        bar = b
        // while searching the button adds only the suggested items found (the ones on screen)
        fun fill() {
            val shown = page.filter { views[it]?.let(find::shown) ?: true }
            val add = bulk.filter { views[it]?.let(find::shown) ?: true }
            b.removeAllViews()
            b.visibility = if (add.isEmpty()) View.GONE else View.VISIBLE
            if (add.isEmpty()) return
            val boxes = add.sumOf { it.boxes ?: 0 }
            b.addView(v5.dock(v5.btn("Aggiungi i ${add.size} consigliati · $boxes colli", K5.BLUE, I5.PLUS) {
                val left = shown.size - add.size
                v5.ask("Aggiungere ${add.size} articoli alla lista?", "$boxes colli in tutto, con il motivo «VOLANTINO»." +
                        (if (find.query.isNotBlank()) "\nSolo quelli trovati con «${find.query.trim()}»." else "") +
                        (if (left > 0) "\n$left articoli da guardare uno per uno (quantità grandi o da controllare) restano qui." else ""),
                    "Aggiungi") { for (r in add) addVol(v, r, r.boxes ?: 0, quiet = true); toast("In lista: ${add.size} articoli"); render() }
            }))
        }
        fill()
        find.onFilter = { fill() }
    }
    return v5.page(head, body, bar, keep = "vol:$volFilter:${volCat.orEmpty()}", bottom = 30, wrap = { find.host(it) })
}

private fun MainActivity.volRow(v: VolantinoInfo, r: Volantino.Row): View {
    val name = catalog?.find(r.ean)?.name?.ifEmpty { null } ?: r.ean
    val row = ui.row(Gravity.TOP)
    row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    row.addView(v5.photo(r.ean, name, 52))
    val c = ui.col()
    c.addView(v5.text(name, 14.5f, K5.INK, 600, line = 1.1f).lines(3))
    val past = when (r.vol.basis) {
        0 -> (r.vol.lastName.ifEmpty { "ultimo volantino" }) + (r.vol.lastSold?.let { ": $it pz venduti" } ?: "")
        1 -> "Mai in volantino · stima"
        else -> "Mai venduto · stima"
    }
    c.addView(v5.text(past, 12f, if (r.vol.basis == 0) K5.GREY else ORANGE5, 500).lines(2), ui.lp(top = 2))
    val tb = r.info.transitBoxes ?: 0.0
    c.addView(v5.text("Servono ~${n(Math.round(r.vol.expected).toDouble())} · hai ${n((r.info.stock ?: 0.0).coerceAtLeast(0.0))}" +
        (if (tb > 0) " · in arrivo ${n(tb)} ${colli(tb.toInt())}" else "") + (if (r.vol.warn) " · da controllare" else ""), 12f, if (r.vol.warn) K5.AMBER else K5.GREY, 500).lines(2), ui.lp(top = 1))
    fun say(s: String, color: Int) = c.addView(v5.text(s, 12.5f, color, 600), ui.lp(top = 3))
    val boxes = r.boxes ?: 0
    when {
        r.inList != null && r.inList.boxes > 0 -> say("✓ In lista · ${r.inList.boxes} ${colli(r.inList.boxes)}", K5.GREEN)
        boxes > 0 && canAdd(r.ean) -> {
            val s = ui.row()
            s.addView(v5.text("+$boxes ${colli(boxes)} " + if (boxes == 1) "consigliato" else "consigliati", 13f, K5.BLUE, 700).oneLine())
            s.addView(v5.pill("Aggiungi", android.graphics.Color.WHITE, K5.BLUE, 28) { askVol(v, r, name) }, LinearLayout.LayoutParams(ui.WRAP, ui.dp(28)).apply { marginStart = ui.dp(8) })
            c.addView(s, ui.lp(top = 6))
        }
        boxes > 0 -> say("Non nella lista DETERSIVI", K5.GREY)
        r.boxes == null -> say("Senza pz/collo", K5.GREY)
        else -> say("Basta così", K5.GREEN)
    }
    row.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    r.vol.price?.let { row.addView(v5.text(eur(it), 16f, K5.INK, 800).oneLine(), ui.lp(w = ui.WRAP, start = 12)) }
    ui.tap(row, 0) { openItem(r.ean) }
    return row
}

/** «Aggiungi»: the boxes (suggestion already in), changeable, then in the list with the reason «VOLANTINO». */
private fun MainActivity.askVol(v: VolantinoInfo, r: Volantino.Row, name: String) {
    var n = r.boxes ?: 1
    v5.sheet(null) { b, s ->
        val h = ui.row()
        h.addView(v5.photo(r.ean, name, 48))
        val t = ui.col()
        t.addView(v5.text(name, 16f, K5.INK, 700).lines(2))
        t.addView(v5.text("Consigliati ${r.boxes} colli per il volantino" + (if (r.vol.warn) " · quantità da controllare" else ""), 12.5f, K5.GREY, 500).lines(2), ui.lp(top = 1))
        h.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        b.addView(h)
        b.addView(v5.wide(n, 1) { n = it }, ui.lp(top = 18))
        b.addView(v5.btn("Aggiungi", K5.BLUE, I5.PLUS) { s.close(); addVol(v, r, n, quiet = false); render() }, ui.lp(h = ui.dp(52), top = 18))
    }
}
