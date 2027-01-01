package it.casate.scanner

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * «Arrivi e vendite» (redone 2027-01-01, boards ArriviVendite / ArriviInArrivo): what helps to decide how much to order.
 *  · the item: stock in the system, how long it lasts
 *  · In arrivo: each order on its way, the day (booked / expected), boxes and pieces
 *  · Arrivi: every delivery with what was sold after it, and how often it comes
 *  · Controlla la giacenza: since the last delivery (arrived · sold since · the system says) → count and report
 *  · BMS e altri negozi: pieces they have
 * The sales chart is on the item's card; [chart] = the page it comes from has none (Scheda prodotto). [salesOnly] = a product of which only
 * the sales are published.
 */
internal fun MainActivity.showInStore(ean: String, name: String, info: StoreInfo, pack: Double?, salesOnly: Boolean = false, chart: Boolean = true,
                                      supplier: String = "", back: () -> Unit) {
    var allArrivals = false
    var chartState: ChartState? = null
    val again = { showInStore(ean, name, info, pack, salesOnly, chart, supplier, back) }
    val pk = (info.pack ?: pack)?.takeIf { it > 0 }
    val who = supplier.ifEmpty { catalog?.find(ean)?.direct.orEmpty() }
    val stock = info.stock ?: 0.0
    lateinit var draw: () -> Unit
    draw = {
        val today = java.time.LocalDate.now()
        val root = ui.col()
        root.setBackgroundColor(C.CANVAS)
        val head = header(if (salesOnly) "Vendite" else "Arrivi e vendite", store, C.ON_NAVY_MUTED) { pageBack = null; back() }
        if (who.isNotEmpty()) (head.getChildAt(0) as LinearLayout).let { r ->
            val m = supplierMark(who)
            if (Logos.of(who) != 0) r.addView(m, LinearLayout.LayoutParams(m.layoutParams.width, m.layoutParams.height).apply { marginStart = ui.dp(10) })
        }
        root.addView(head)
        val body = ui.col()
        body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(20))

        // the item and its stock
        val it0 = ui.row()
        it0.background = ui.bg(C.CARD, 20, C.LINE)
        it0.setPadding(ui.dp(10), ui.dp(10), ui.dp(14), ui.dp(10))
        it0.addView(ui.photo(ean, name, 52), ui.fixed(52, 52))
        val nc = ui.col()
        nc.addView(ui.text(name.ifEmpty { ean }, 14f, C.INK, ui.bold).lines(2))
        nc.addView(ui.text(ean + (pk?.takeIf { it > 1 }?.let { "\n${n(it)} pz/collo" } ?: ""), 12f, C.MUTED).lines(2), ui.lp(top = 2))
        it0.addView(nc, ui.lp(w = 0, weight = 1f, start = 12))
        val sc = ui.col()
        sc.gravity = Gravity.END
        sc.addView(unit(n(stock), " pz", 20f, if (stock <= 0) C.RED_INK else C.INK), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        val cover = info.coverDays()
        val lasts = if (stock <= 0) "finito" else cover?.let { if (it < 100) "bastano $it gg" else "bastano ${Catalog.months(it)}" }
        if (lasts != null) sc.addView(ui.text(lasts, 11f, C.MUTED).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        it0.addView(sc, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 10))
        body.addView(it0)

        if (!salesOnly) {
            // goods on the way
            val due = InStore.due(info, arrivals, ean, pk, today.toString())
            if (due.isEmpty()) {
                val none = ui.text("Niente in arrivo in questo momento", 13f, C.MUTED)
                none.background = ui.bg(C.CARD, 16, C.LINE)
                none.setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
                body.addView(none, ui.lp(top = 10))
            } else {
                fun much(b: Double?, p: Double?) = listOfNotNull(b?.takeIf { it > 0 }?.let { "${n(it)} ${colli(if (it == 1.0) 1 else 2)}" }, p?.takeIf { it > 0 }?.let { "${n(it)} pz" }).joinToString(" · ")
                val c = card("IN ARRIVO", if (due.size == 1) much(due[0].boxes, due[0].pcs)
                    else much(due.mapNotNull { it.boxes }.sum(), due.sumOf { it.pcs ?: 0.0 }.takeIf { due.all { d -> d.pcs != null } }))
                for ((i, d) in due.withIndex()) {
                    if (i > 0) c.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1, top = 10, bottom = 10))
                    val r = ui.row()
                    r.addView(ui.text(d.day?.let { Orders.cap(dayShort(it, today)) } ?: "Giorno non noto", 18f, C.INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
                    when {
                        d.booked -> r.addView(ui.chip("Scarico prenotato", C.GREEN_INK, C.GREEN_SOFT))
                        d.late -> r.addView(ui.chip("In ritardo", C.AMBER_INK, C.AMBER_SOFT))
                        d.day != null -> r.addView(ui.chip("Previsto", C.MUTED, 0xFFEEF1F6.toInt()))
                    }
                    c.addView(r)
                    val sub = listOfNotNull(d.ordered?.takeIf { it.length >= 10 }?.let { "Ordinato il ${it.substring(8, 10)}/${it.substring(5, 7)}" },
                        d.from.ifEmpty { null }?.let { Orders.name(it) }, if (due.size > 1) much(d.boxes, d.pcs).ifEmpty { null } else null).joinToString(" · ")
                    if (sub.isNotEmpty()) c.addView(ui.text(sub, 12f, C.MUTED).lines(2), ui.lp(top = 3))
                }
                body.addView(c, ui.lp(top = 10))
            }

            // deliveries
            val shown = if (allArrivals) info.arrivals else info.arrivals.take(5)
            val arr = card("ARRIVI", InStore.rhythm(shown)?.let { (d, q) -> "ogni $d giorni · circa $q pz" })
            if (shown.isEmpty()) arr.addView(ui.text("Nessun arrivo negli ultimi 12 mesi", 13f, C.MUTED))
            else {
                val h = ui.row()
                h.addView(ui.text("Arrivo", 11f, C.MUTED), ui.lp(w = ui.dp(62)))
                h.addView(ui.text("Quanti", 11f, C.MUTED), ui.lp(w = 0, weight = 1f))
                h.addView(ui.text("Venduti dopo l'arrivo", 11f, C.MUTED))
                arr.addView(h, ui.lp(bottom = 4))
            }
            for ((i, a) in shown.withIndex()) {
                arr.addView(ui.divider())
                val r = ui.row()
                r.minimumHeight = ui.dp(38)
                r.addView(ui.text(a.dayText.take(5), 14f, C.INK, ui.bold), ui.lp(w = ui.dp(62)))
                val q = ui.col()
                val boxes = pk?.takeIf { it > 1 && a.qty >= it && a.qty % it == 0.0 }?.let { a.qty / it }
                q.addView(unit(n(a.qty) + " pz", boxes?.let { " · ${n(it)} ${colli(it.toInt())}" } ?: "", 14f).oneLine())
                if (a.transfer) q.addView(ui.text("da ${a.from}", 11f, C.MUTED).oneLine())
                r.addView(q, ui.lp(w = 0, weight = 1f))
                val (sold, days) = InStore.after(info.arrivals, i, today)
                r.addView(when {
                    i == 0 && days <= 1 -> ui.text(if (days == 0) "arrivato oggi" else "arrivato ieri", 12f, C.MUTED)
                    sold == null -> ui.text("–", 12f, C.FAINT)
                    else -> unit(n(sold) + " pz", if (days == 1) " in 1 giorno" else " in $days giorni", 14f)
                })
                arr.addView(r)
            }
            if (info.arrivals.size > 5) {
                arr.addView(ui.divider())
                val more = ui.text(if (allArrivals) "Mostra meno" else "Tutti gli arrivi (${info.arrivals.size})", 13f, C.BLUE_INK, ui.bold)
                more.setPadding(0, ui.dp(10), 0, ui.dp(4))
                ui.tap(more, 8) { allArrivals = !allArrivals; draw() }
                arr.addView(more)
            }
            body.addView(arr, ui.lp(top = 10))

            // stock check from the last delivery
            val chk = card("CONTROLLA LA GIACENZA", null)
            val since = InStore.since(info)
            val rep = list.report(ean)
            if (since != null) {
                fun line(l: String, v: String, bold: Boolean = false, fg: Int = C.INK) {
                    val r = ui.row()
                    r.setPadding(0, ui.dp(4), 0, ui.dp(4))
                    r.addView(ui.text(l, 14f, if (bold) C.INK else C.MUTED, if (bold) ui.bold else ui.medium), ui.lp(w = 0, weight = 1f))
                    r.addView(ui.text(v, 15f, fg, ui.bold))
                    chk.addView(r)
                }
                line("Arrivati il ${since.day.take(5)}", "+" + n(since.arrived), fg = C.GREEN_INK)
                line("Venduti da allora", "−" + n(since.sold))
                chk.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1, top = 4, bottom = 4))
                line("A sistema adesso", n(since.system) + " pz", bold = true, fg = if (since.system < 0) C.RED_INK else C.INK)
                val gap = InStore.gap(since)
                val amber = since.system < 0 || gap < 0
                val t = when {
                    since.system < 0 -> "Sotto zero. Se sullo scaffale ne vedi ancora, contali."
                    gap < 0 -> (if (gap == -1) "Manca 1 pezzo" else "Mancano ${-gap} pezzi") + ": il conto non torna. Se sullo scaffale ne vedi di più, contali."
                    gap > 0 -> "Prima dell'arrivo ne avevi già $gap. Sullo scaffale ne vedi di meno? Contali."
                    else -> "Il conto torna. Se sullo scaffale vedi un altro numero, contali."
                }
                val note = ui.text(t, 12f, if (amber) C.AMBER_INK else C.MUTED, if (amber) ui.medium else null).lines(3)
                if (amber) { note.background = ui.bg(C.AMBER_SOFT, 12); note.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8)) }
                chk.addView(note, ui.lp(top = 6))
            } else {
                chk.addView(ui.text("Nessun arrivo negli ultimi 12 mesi: a sistema ${n(stock)} pz.", 13f, C.MUTED).lines(2))
            }
            if (rep != null) {
                val t = when (rep.status) {
                    "open" -> "Hai segnalato ${rep.counted} pz il ${dayTime(rep.createdAt)} · l'ufficio deve correggere"
                    "fixed" -> "Corretto dall'ufficio: ${rep.counted} pz (contati il ${dayTime(rep.createdAt)})"
                    else -> "Segnalazione del ${dayTime(rep.createdAt)} non accettata" + (if (rep.answer.isNotEmpty()) ": ${rep.answer}" else "")
                }
                chk.addView(ui.text(t, 12f, if (rep.status == "rejected") C.RED_INK else C.BLUE_INK, ui.bold).lines(3), ui.lp(top = 8))
            }
            if (rep?.status != "open") chk.addView(ui.outline("Conta e segnala", C.BLUE_INK, 0xFFC6D5FF.toInt()) {
                showCount(ean, name, info, after = { c -> toast("Giacenza segnalata: $c pz"); again() }, back = { again() })
            }, ui.lp(top = 10, h = ui.dp(44)))
            body.addView(chk, ui.lp(top = 10))
        }

        // sales month → week → day (SalesChart.kt), where the page before has no chart
        if (chart) salesChart(info, chartState, 114) { chartState = it }?.let { (v, _) ->
            val mc = ui.card(16)
            mc.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(12))
            mc.addView(v)
            body.addView(mc, ui.lp(top = 10))
        }

        // BMS and the other stores (only to look: transfers are still worked out by the office)
        val others = InStore.ordered(info.others)
        if (others.isNotEmpty()) {
            val oc = card(if (others.first().first.uppercase().startsWith("BMS")) "BMS E ALTRI NEGOZI" else "ALTRI NEGOZI", "pezzi in giacenza")
            val r = ui.row()
            for ((i, o) in others.withIndex()) {
                if (i > 0) r.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(ui.dp(1), ui.dp(38)))
                val c = ui.col()
                c.gravity = Gravity.CENTER_HORIZONTAL
                c.addView(ui.text(InStore.shortStore(o.first), 11f, C.MUTED).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
                c.addView(ui.text(n(o.second), 16f, if (o.second > 0) C.INK else C.FAINT, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
                r.addView(c, ui.lp(w = 0, weight = 1f))
            }
            oc.addView(r)
            body.addView(oc, ui.lp(top = 10))
        }
        root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
        // the back key goes to the page before, like the ← arrow (the chart switches level only inside itself)
        showFull(root, dark = false, back = back)
        arrivalsHook = { draw() }
    }
    draw()
    if (!salesOnly) loadArrivals()
}

/** «mer 30 dic» («oggi», «domani»). */
private fun dayShort(iso: String, today: java.time.LocalDate): String {
    val d = runCatching { java.time.LocalDate.parse(iso.take(10)) }.getOrNull() ?: return iso
    return when (java.time.temporal.ChronoUnit.DAYS.between(today, d)) {
        0L -> "oggi"
        1L -> "domani"
        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ITALIAN)).replace(".", "")
    }
}

/** «45 pz» in bold, what follows small and grey. */
private fun MainActivity.unit(strong: String, rest: String, size: Float, fg: Int = C.INK): android.widget.TextView {
    val s = android.text.SpannableString(strong + rest)
    s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, strong.length, 0)
    s.setSpan(android.text.style.ForegroundColorSpan(fg), 0, strong.length, 0)
    s.setSpan(android.text.style.AbsoluteSizeSpan(12, true), strong.length, s.length, 0)
    return ui.text(s, size, C.MUTED)
}

private fun MainActivity.card(title: String, right: String?): LinearLayout {
    val c = ui.col()
    c.background = ui.bg(C.CARD, 20, C.LINE)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    val h = ui.row()
    h.addView(ui.caption(title), ui.lp(w = 0, weight = 1f))
    if (!right.isNullOrEmpty()) h.addView(ui.text(right, 12f, C.MUTED))
    c.addView(h, ui.lp(bottom = 8))
    return c
}
