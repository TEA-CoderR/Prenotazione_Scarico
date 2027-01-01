package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** The item being decided on the sheet: nothing goes in the list until its main button is pressed. */
internal class Pending(val scan: String, val verdict: Verdict, var boxes: Int, var remind: Boolean) {
    /** Reason picked on the card (when one is needed); "Altro" = `other`. */
    var reason: String? = null
    var other = ""
    /** 0 = the item · 1 = "stock wrong?" choices */
    var mode = 0
    /** The stock choices were opened from the reason "Giacenza sbagliata" (then the item also goes in the list). */
    var stockForWhy = false
    /** Where the sales chart is (month / week / day, and the way back): kept while the card is redrawn. */
    var chart: ChartState? = null
    /** First draw after the scan: the coloured header pops in. */
    var fresh = true
    /** The office's answer to a stock report (corrected / rejected) shown on this card: it stays while the card is redrawn. */
    var answerShown: Int? = null
    /** «Altri fornitori» (SuppliersPages.kt): the supplier whose list this item goes in, and the page under the card. */
    var supplier: String? = null
    var after: (() -> Unit)? = null
    /** An item in no Griglia: the store says whose it is (ProposalPage.kt). */
    var prop: Prop? = null
    /** It goes in another module's list: the name of the page under the card, where the store goes back (Route). */
    var from: String? = null
    /** This store's numbers of an item that is not in the catalog (asked to the server). */
    var info: StoreInfo? = null
    /** The head office orders it: the product and its numbers only. */
    var office = false
    val orderable get() = verdict.kind == Kind.ORDER || verdict.kind == Kind.SUBSTITUTE || verdict.kind == Kind.URGENT_ONLY
}

internal val WHY_REASONS = listOf("Promozione o volantino", "Più spazio a scaffale", "Richiesto da un cliente", "Giacenza sbagliata", "Altro")
internal val URGENT_REASONS = listOf("Scaffale vuoto", "Cliente in attesa", "Promozione in corso", "Il diretto arriva tardi", "Altro")

/** from = scanned in another module («La Briantina»): the card adds to DETERSIVI, then [after] brings back there. */
internal fun MainActivity.openItem(raw: String, from: String? = null, after: (() -> Unit)? = null) {
    val cat = catalog ?: return
    val v = cat.judge(raw)
    if (from == null && openElsewhere(raw, v)) return
    val target = targetEan(v, raw)
    val inList = list.line(target)
    val info = cat.info(target)
    val pack = info?.pack?.takeIf { it > 0 } ?: (if (v.kind == Kind.SUBSTITUTE) v.substitute else v.item)?.pack
    val start = when (v.kind) {
        Kind.URGENT_ONLY -> inList?.boxes?.takeIf { it > 0 } ?: 1
        else -> Catalog.startBoxes(inList?.boxes, info, pack)
    }
    val p = Pending(raw, v, start, remind = inList?.kind != "griglia")
    if (v.kind == Kind.URGENT_ONLY) inList?.reason?.let { r -> if (r in URGENT_REASONS) p.reason = r else { p.reason = "Altro"; p.other = r } }
    else if (inList != null && !inList.reason.isNullOrEmpty()) p.reason = inList.reason.takeIf { it in WHY_REASONS } ?: run { p.other = inList.reason; "Altro" }
    p.from = from
    p.after = after
    pending = p
    beep(v.kind)
    showItem()
    sheet.top()
    // not in the catalog: the office's data may know whose it is
    if (v.kind == Kind.UNKNOWN && ORDERS_LIVE) whoseIs(raw) { c ->
        if (pending === p && sheet.isOpen && p.mode == 0 && Route.dropped(c.supplier, cat.supplierNames, suppliers?.plans.orEmpty())) openOut(raw, c, from, after)
    }
}

/** The product of a scan from the server; nothing when it is not there or the scanner is offline. */
private fun MainActivity.whoseIs(raw: String, then: (ProductCard) -> Unit) {
    val ks = (listOfNotNull(catalog?.find(raw)?.ean) + Catalog.keys(raw)).distinct()
    io.execute {
        val c = runCatching { ks.firstNotNullOfOrNull { api.fetchProduct(it) } }.getOrNull() ?: return@execute
        main.post { if (!isDestroyed) then(c) }
    }
}

/** «Fuori assortimento», the same card from every module. [card] = an item that is not in the catalog. */
internal fun MainActivity.openOut(raw: String, card: ProductCard?, from: String?, after: (() -> Unit)?) {
    val item = catalog?.find(raw) ?: Item(Catalog.keys(raw).firstOrNull() ?: raw, card?.name.orEmpty(), 0, emptyList(), "", "", "", card?.pack)
    val p = Pending(raw, Verdict(Kind.OUT, item, null), 1, remind = false)
    p.info = card?.let { catalog?.info(item.ean) ?: Products.stockInfo(it) }
    p.from = from
    p.after = after
    pending = p
    beep(Kind.OUT)
    showItem()
    sheet.top()
    // an item of a supplier the store orders from: there it can be proposed for its list
    if (from != null && card == null) whoseIs(raw) { c ->
        if (pending === p && sheet.isOpen && p.mode == 0 && Proposals.plan(suppliers?.plans.orEmpty(), c.supplier) != null) openProposal(raw, after ?: { render() })
    }
}

/** The weekly supplier that has it in its list: key and the item's code there. */
private fun MainActivity.weeklyOf(raw: String): Pair<String, String>? {
    if (!ORDERS_LIVE) return null
    val names = Catalog.keys(raw) + listOfNotNull(catalog?.find(raw)?.ean)
    for (p in suppliers?.plans.orEmpty()) for (k in names) p.item(k)?.let { return p.key to it.ean }
    return null
}

/** Something about the item is going on: a request to the office not closed. */
private fun MainActivity.asked(ean: String) = list.request(ean)?.let { it.status != "cancelled" } == true

/** Where an item scanned in DETERSIVI goes (Route). */
internal fun MainActivity.routeDet(raw: String, v: Verdict): Route.To {
    val target = targetEan(v, raw)
    return Route.fromDet(v.kind, weeklyOf(raw) != null, ORDERS_LIVE && Route.office(v.item, suppliers?.plans.orEmpty()), list.line(target) != null || asked(target))
}

/** An item DETERSIVI cannot order, scanned there: on the card of its weekly supplier, or «Lo ordina l'ufficio». false = the DETERSIVI card. */
private fun MainActivity.openElsewhere(raw: String, v: Verdict): Boolean {
    when (routeDet(raw, v)) {
        Route.To.WEEKLY -> weeklyOf(raw)!!.let { (key, ean) -> openSupplierItem(key, ean, raw, "DETERSIVI") { render() } }
        Route.To.OFFICE -> openOffice(raw, v.item!!) { render() }
        else -> return false
    }
    return true
}

/** An item the head office orders: what it is and this store's numbers, nothing to order. */
internal fun MainActivity.openOffice(raw: String, item: Item, after: () -> Unit) {
    val p = Pending(raw, Verdict(Kind.DIRECT_ONLY, item, null), 0, remind = false)
    p.office = true
    p.after = after
    pending = p
    beep(Kind.DIRECT_ONLY)
    showItem()
    sheet.top()
}

internal fun MainActivity.targetEan(v: Verdict, raw: String): String =
    (if (v.kind == Kind.SUBSTITUTE) v.substitute?.ean else v.item?.ean) ?: (Catalog.keys(raw).firstOrNull() ?: raw)

/** The card of the item: one look = can I order it, how many, why. */
internal fun MainActivity.showItem() {
    val p = pending ?: return sheet.close()
    val v = p.verdict
    val target = targetEan(v, p.scan)
    val item = if (v.kind == Kind.SUBSTITUTE) v.substitute else v.item
    val sup = p.supplier?.let { supRow(it, target) }
    val sys = if (sup != null) supInfo(sup) else p.prop?.info ?: p.info ?: catalog?.info(target)
    val rep = list.report(target)
    // a stock the store reported (not handled yet): everything is computed with what was counted
    val info = if (rep?.status == "open") sys?.copy(stock = rep.counted.toDouble(), suspect = false) else sys
    val pack = info?.pack?.takeIf { it > 0 } ?: item?.pack
    // a suggested item is in the supplier's list by itself, before anybody touches it: it says so too (RONALDO, 2027-01-01)
    val inList = if (p.supplier != null) sup?.takeIf { it.inList }?.let { Line(it.item.ean, it.item.name, it.boxes, reason = it.line?.reason, updatedBy = it.line?.by, updatedAt = it.line?.at ?: 0) }
        else list.line(target)?.takeIf { it.boxes > 0 || it.kind == "remind" }
    val adv = Catalog.advise(info, pack)
    val name = item?.name?.ifEmpty { null } ?: p.prop?.noName() ?: "Articolo non in catalogo"

    sheet.onClose = { pending = null }
    // back: the stock choices → the item; then the card closes (the sales chart switches level only inside itself:
    // 2026-12-13 user — back / X stepping through the chart felt like many pages piled up)
    sheet.onBack = { if (p.mode == 1) { p.mode = 0; showItem(); true } else p.after?.let { sheet.close(); it(); true } ?: false }
    if (p.mode == 1 && sys != null) return stockChoices(p, target, name, sys)

    val body = ui.col()
    body.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(16))
    val strip = elsewhere(p, inList)
    val band = heroBand(v, adv, line = supHero(p), own = if (p.office) OFFICE else p.prop?.let { propHero(it) }, right = heroMark(p), short = strip != null)
    val hero = if (strip == null) band else ui.col().apply { addView(strip); addView(band) }
    val sub = v.kind == Kind.SUBSTITUTE

    // the product (for a substitute: the old one crossed out on top of the same card, then the new one)
    val pc = ui.col()
    pc.background = ui.bg(C.CARD, 18, if (sub) C.BLUE else C.LINE, if (sub) 2 else 1)
    pc.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
    pc.clipToOutline = true
    if (sub) {
        val old = ui.row()
        old.setBackgroundColor(0xFFF6F8FB.toInt())
        old.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
        old.addView(ui.photo(v.item!!.ean, v.item.name, 40, C.FAINT, faded = true))
        val oc = ui.col()
        oc.addView(ui.text("HAI SCANSIONATO · NON PIÙ IN VENDITA", 10f, C.MUTED, ui.bold).oneLine())
        oc.addView(ui.struck(ui.text(v.item.name, 12f, C.MUTED, ui.medium)).oneLine(), ui.lp(top = 2))
        // the old item's numbers too (stock still on the shelf, what it sold): no need to look the old code up
        val oi = catalog?.info(v.item.ean)
        val parts = if (oi == null) listOf(v.item.ean) else listOfNotNull("In negozio ${n(oi.stock ?: 0.0)} pz", "venduti 30g ${n(oi.sold30 ?: 0.0)}",
            oi.lastSaleDays?.let { when (it) { 0 -> "ultima vendita oggi"; 1 -> "ultima vendita ieri"; else -> "ultima vendita $it gg fa" } })
        oc.addView(ui.text(parts.joinToString(" · "), 12f, if ((oi?.stock ?: 0.0) > 0) C.INK else C.MUTED, ui.bold).oneLine(), ui.lp(top = 2))
        old.addView(oc, ui.lp(w = 0, weight = 1f, start = 10))
        if (oi != null) {
            old.addView(ui.icon(Icons.NEXT, C.MUTED, 16, 2.2f), LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)).apply { marginStart = ui.dp(6) })
            val oldPack = oi.pack?.takeIf { it > 0 } ?: v.item.pack
            ui.tap(old, 0) { inStoreFromSheet(p, v.item.ean, v.item.name, oi, oldPack) }
        }
        pc.addView(old)
        pc.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))
    }
    val pr = ui.row(Gravity.TOP)
    pr.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    pr.addView(ui.photo(item?.ean ?: p.scan, name, if (strip != null) 72 else 92, if (v.kind == Kind.NOT_AVAILABLE) C.AMBER_INK else kindColor(v.kind)))
    val tc = ui.col()
    if (sub) tc.addView(ui.text("ORDINA QUESTO AL SUO POSTO", 10f, C.BLUE, ui.bold).oneLine(), ui.lp(bottom = 2))
    tc.addView(ui.text(name, 16f, C.INK, ui.bold).lines(2))
    tc.addView(ui.num((item?.ean ?: p.scan) + (pack?.let { " · ${n(it)} pz/collo" } ?: ""), 12f, C.MUTED).oneLine(), ui.lp(top = 3))
    // the supplier («Altri fornitori»): bottom right, beside the price when there is one
    val who = if (p.office) v.item?.direct else p.supplier?.let { k -> suppliers?.plans?.firstOrNull { it.key == k } }?.name
    val mark = who?.takeIf { p.from == null || Logos.of(it) == 0 }?.let { supplierMark(it, 28) }
    val pl = priceLine(info, mark)
    if (pl != null) tc.addView(pl, ui.lp(top = 7))
    else if (mark != null) tc.addView(View(this), ui.lp(h = 29))          // its room when the name takes two lines
    pr.addView(tc, ui.lp(w = 0, weight = 1f, start = 12))
    val pf = FrameLayout(this)
    pf.addView(pr)
    if (pl == null && mark != null) pf.addView(mark, FrameLayout.LayoutParams(mark.layoutParams.width, mark.layoutParams.height, Gravity.BOTTOM or Gravity.END)
        .apply { setMargins(ui.dp(if (strip != null) 96 else 116), 0, ui.dp(12), ui.dp(12)) })
    pc.addView(pf)
    body.addView(pc)

    // this store's numbers: one card, four cells (tap = «In negozio»; «Venduti» switches 30 / 60 / 90 days)
    if (info != null && sys != null) {
        val cover = info.coverDays((info.transitBoxes ?: 0.0) * (pack ?: 0.0))
        val empty = (info.stock ?: 0.0) <= 0
        val open = { inStoreFromSheet(p, target, name, info, pack) }
        val mc = ui.col()
        mc.background = ui.bg(C.CARD, 18, C.LINE)
        mc.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        mc.clipToOutline = true
        val mr = ui.row()
        fun cell(label: String, value: String, unit: String, fg: Int = C.INK, labelFg: Int = C.MUTED, fill: Int = 0, onTap: () -> Unit) {
            val c = ui.col()
            if (fill != 0) c.setBackgroundColor(fill)
            c.setPadding(ui.dp(10), ui.dp(10), ui.dp(6), ui.dp(9))
            c.addView(ui.text(label, 11f, labelFg, ui.bold).oneLine())
            val r = ui.row(Gravity.BOTTOM)
            r.addView(ui.text(value, 21f, fg, ui.bold).apply { includeFontPadding = false })
            if (unit.isNotEmpty()) r.addView(ui.text(" $unit", 11f, labelFg, ui.medium))
            c.addView(r, ui.lp(top = 3))
            ui.tap(c, 0) { onTap() }
            if (mr.childCount > 0) mr.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(ui.dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
            mr.addView(c, ui.lp(w = 0, weight = 1f))
        }
        val stockLabel = if (rep?.status == "open") "Contati" else "In negozio"
        if (empty) cell(stockLabel, "0", "pz", C.RED_INK, C.RED_INK, C.RED_SOFT, open) else cell(stockLabel, n(info.stock), "pz", onTap = open)
        val days = soldDays
        val (sold, approx) = info.sold(days)
        cell("Venduti ${days}g ▾", (if (approx && sold != null) "~" else "") + (sold?.let { n(Math.round(it).toDouble()) } ?: "–"), "pz", labelFg = C.BLUE) {
            soldDays = when (days) { 30 -> 60; 60 -> 90; else -> 30 }; showItem()
        }
        val tb = info.transitBoxes ?: 0.0
        cell("In arrivo", n(tb), colli(tb.toInt()), if (tb > 0) C.BLUE else C.INK, onTap = open)
        when {
            cover == null -> cell("Basta per", "–", "", onTap = open)
            cover < 14 -> cell("Basta per", "$cover", "gg", C.AMBER_INK, C.AMBER_INK, C.AMBER_SOFT, open)
            else -> cell("Basta per", "$cover", "gg", onTap = open)
        }
        mc.addView(mr)
        mc.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1))
        // under the numbers: details · is the stock right? (a report / «to count» gets its own row below)
        val special = rep?.status in setOf<String?>("open", "fixed", "rejected") || toCount.has(target) || (sys.suspect && (sys.stock ?: 0.0) > 0)
        val ft = ui.row()
        val det = ui.row()
        det.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        det.addView(ui.icon(Icons.STORE, C.BLUE, 14, 2f))
        det.addView(ui.text("Arrivi e vendite", 12f, C.BLUE, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
        det.addView(ui.icon(Icons.NEXT, C.BLUE, 12, 2.4f), LinearLayout.LayoutParams(ui.dp(12), ui.dp(12)).apply { marginStart = ui.dp(4) })
        ui.tap(det, 0) { open() }
        ft.addView(det, ui.lp(w = 0, weight = 1f))
        if (!special) {
            ft.addView(View(this).apply { setBackgroundColor(C.LINE) }, LinearLayout.LayoutParams(ui.dp(1), LinearLayout.LayoutParams.MATCH_PARENT))
            val wrong = ui.text("Giacenza sbagliata?", 12f, C.BLUE, ui.bold).apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.END; setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            }
            ui.tap(wrong, 0) { p.mode = 1; p.stockForWhy = false; showItem() }
            ft.addView(wrong, ui.lp(w = 0, weight = 1f))
        }
        mc.addView(ft)
        body.addView(mc, ui.lp(top = 8))
        if (special) body.addView(stockRow(p, target, name, sys, rep), ui.lp(top = 8))
    } else if (v.kind != Kind.UNKNOWN) {
        val r = ui.row()
        r.background = ui.bg(0xFFEEF1F6.toInt(), 12)
        r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        r.addView(ui.icon(Icons.INFO, C.MUTED, 16, 2f))
        r.addView(ui.text("Giacenza e vendite di $store non ancora pubblicate", 12f, C.MUTED), ui.lp(w = 0, weight = 1f, start = 8))
        body.addView(r, ui.lp(top = 8))
    }

    // already in the list (someone else may have put it there)
    if (strip == null && (v.kind == Kind.ORDER || sub || v.kind == Kind.URGENT_ONLY) && inList != null && inList.boxes > 0) {
        val by = addedBy(inList)
        val r = ui.row()
        r.background = ui.bg(C.BLUE_SOFT, 14)
        r.setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9))
        r.addView(ui.icon(Icons.LIST, C.BLUE_INK, 14, 2.2f))
        r.addView(ui.text("Già in lista: ${inList.boxes} ${colli(inList.boxes)}$by", 12f, C.BLUE_INK, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
        body.addView(r, ui.lp(top = 8))
    }

    if (p.prop != null) body.addView(propCard(p, target), ui.lp(top = 8))
    else if (!p.office) when (v.kind) {
        Kind.DIRECT_ONLY, Kind.UNKNOWN -> {
            val d = v.item?.direct.orEmpty()
            body.addView(infoCard(if (d.isNotEmpty()) Icons.TRUCK else Icons.INFO, if (d.isNotEmpty()) C.GREEN_INK else C.MUTED,
                if (d.isNotEmpty()) C.GREEN_SOFT else 0xFFF1F4F8.toInt(),
                if (d.isNotEmpty()) "Dal fornitore diretto $d" else "Non si ordina nella lista DETERSIVI",
                if (d.isNotEmpty()) "Con l'ordine diretto del negozio"
                else if (Requests.eligible(v)) "Se serve, chiedilo all'ufficio da qui: ti rispondono sullo scanner"
                else "Se serve davvero, chiedi all'ufficio acquisti"), ui.lp(top = 8))
        }
        Kind.OUT -> body.addView(outCard(v.item!!, info), ui.lp(top = 8))
        else -> {}
    }
    if (p.prop == null && !p.office && Requests.eligible(v)) requestBlock(body, target)

    // sales month → week → day (SalesChart.kt; DETERSIVO opens on the weeks) + the last delivery (what used to be one tap away)
    val chart = if (info != null && p.prop == null) salesChart(info, p.chart, 102) { p.chart = it } else null
    if (info != null && chart != null) {
        val sc = ui.card(18)
        sc.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        val pk = pack
        val open = { inStoreFromSheet(p, target, name, info, pk) }
        sc.addView(chart.first)
        val a = info.arrivals.firstOrNull()
        if (a != null) {
            sc.addView(View(this).apply { setBackgroundColor(C.LINE) }, ui.lp(h = 1, top = 8))
            val r = ui.row()
            r.addView(ui.text("Ultimo arrivo", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
            r.addView(ui.text(listOf(a.dayText.take(5), "${n(a.qty)} pz", a.from).filter { it.isNotEmpty() }.joinToString(" · "), 12f, C.INK, ui.bold).oneLine(),
                ui.lp(w = 0, weight = 1f, start = 8))
            sc.addView(r, ui.lp(top = 8))
        }
        ui.tap(sc, 18) { open() }
        body.addView(sc, ui.lp(top = 8))
    }
    if (sup == null && p.prop == null) lastWeekLine(target)?.let { body.addView(it, ui.lp(top = 12)) }

    val hc = if (p.office) OFFICE.bg to false else p.prop?.let { propHero(it).bg to false } ?: heroColor(v.kind)
    sheet.show(hero, body, if (p.office) officeFoot(p) else if (p.prop != null) propActions(p, target, name, pack) else actions(p, v, target, item, info, sys, adv, inList, rep, pack), animate = p.fresh,
        color = if (strip != null) ELSEWHERE else hc.first, darkIcons = strip != null || hc.second, overlap = true)
    p.fresh = false
}

/**
 * The prices on the product card: sale price (struck through when on offer) with the OFFERTA chip, and the price
 * in the next VOLANTINO (violet) on the line below. The purchase price is never shown.
 * mark = the supplier at the right of the price; the offer then goes on the line below.
 */
private fun MainActivity.priceLine(info: StoreInfo?, mark: View? = null): View? {
    val price = info?.price?.takeIf { it > 0 }
    val promo = info?.promoPrice?.takeIf { it > 0 }
    val v = catalog?.volantino
    val next = if (v != null && info?.vol != null) Volantino.cardTag(v, promo != null, java.time.LocalDate.now()) else null
    if (price == null && promo == null && next == null) return null
    val box = ui.col()
    val pr = ui.row()
    if (price != null) {
        val sale = ui.text(eur(price), if (promo != null) 14f else 17f, C.INK, ui.bold)
        if (promo != null) ui.struck(sale).setTextColor(C.FAINT)
        pr.addView(sale, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, bottom = 0))
    }
    val offer = if (promo != null) ui.chip("OFFERTA " + eur(promo) + (if (info.promoEnd.isNotEmpty()) " · fino " + info.promoEnd else ""), Color.WHITE, C.RED, 11f) else null
    if (offer != null && mark == null) pr.addView(offer, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = if (price != null) 8 else 0))
    if (mark != null) {
        // the name of a supplier without a logo gives way («…»), the price never
        val f = FrameLayout(this)
        f.addView(mark, FrameLayout.LayoutParams(mark.layoutParams.width, mark.layoutParams.height, Gravity.END or Gravity.CENTER_VERTICAL))
        pr.addView(f, ui.lp(w = 0, weight = 1f, start = 8))
    }
    if (pr.childCount > 0) box.addView(pr)
    if (offer != null && mark != null) box.addView(offer, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
    if (next != null) {
        val vp = info!!.vol!!.price?.takeIf { it > 0 }
        val chip = ui.chip("VOLANTINO" + (if (vp != null) " " + eur(vp) else "") + " · " + next.first, Color.WHITE, C.VIOLET, 11f).apply {
            background = ui.bg(C.VIOLET, 999); setPadding(ui.dp(9), ui.dp(4), ui.dp(9), ui.dp(4))
        }
        box.addView(chip, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = if (pr.childCount > 0) 6 else 0))
    }
    return box
}

/** Whose item it is and the day it is ordered (instead of the DETERSIVI wholesalers). */
private fun MainActivity.supHero(p: Pending): String? = p.supplier?.let { k -> suppliers?.plans?.firstOrNull { it.key == k } }
    ?.let { s -> s.item(targetEan(p.verdict, p.scan))?.takeIf { it.newSince != null && it.sold90 <= 0 && it.lastDays == null }?.let { i -> return SupplierOrders.newBand(s, i) }; s }
    ?.let { (if (p.from != null) "Fornitore settimanale · " else "In Griglia · ${Orders.name(it.name)}, ") + SupplierOrders.DAYS[it.day - 1].lowercase() }
    ?: if (p.from != null && p.verdict.kind == Kind.ORDER) "In Griglia DETERSIVI" + (list.server?.week?.let { " · " + weekNo(it).lowercase() } ?: "") else null

private fun MainActivity.addedBy(l: Line) = if (!l.updatedBy.isNullOrEmpty() && l.updatedBy != api.deviceName) " · aggiunto da ${l.updatedBy}" else ""

private val ELSEWHERE = 0xFFFFC93C.toInt()

/**
 * The yellow strip on top of an item that goes in another list than the one on screen (RONALDO, 2027-01-01: the store thought it had
 * ordered it in DETERSIVI): whose it is, and where it is added. null = it is of the page under the card.
 */
private fun MainActivity.elsewhere(p: Pending, inList: Line?): View? {
    val from = p.from ?: return null
    if (p.office || p.prop != null || p.verdict.kind == Kind.OUT || p.verdict.kind == Kind.UNKNOWN) return null
    val (title, sub) = Route.strip(listName(p), from, inList?.boxes ?: 0)
    val r = ui.row()
    r.setBackgroundColor(ELSEWHERE)
    r.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9))
    r.addView(ui.iconBadge(Icons.SWAP, C.NAVY, ELSEWHERE, 34, 20, 2.4f), ui.fixed(34, 34))
    val t = ui.col()
    t.addView(ui.text(title, 18f, C.INK, ui.bold).lines(2))
    t.addView(ui.text(sub + (inList?.takeIf { it.boxes > 0 }?.let { addedBy(it) } ?: ""), 14f, C.INK).lines(2))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 11))
    r.contentDescription = "$title. $sub"
    return r
}

/** Whose list the item goes in when it is not the page's: its logo, or «DETERSIVI», in place of the week. */
private fun MainActivity.heroMark(p: Pending): View? {
    if (p.from == null || p.verdict.kind == Kind.OUT) return null      // the same card in both modules
    if (p.supplier == null) return ui.text("DETERSIVI", 13f, heroColor(p.verdict.kind).first.let { if (it == C.AMBER) C.AMBER_INK else it }, ui.bold).apply {
        background = ui.bg(Color.WHITE, 999); setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
    }
    val name = suppliers?.plans?.firstOrNull { it.key == p.supplier }?.name ?: return null
    if (Logos.of(name) == 0) return null
    return FrameLayout(this).apply {
        background = ui.bg(Color.WHITE, 12)
        addView(supplierMark(name, 26).also { (it as? android.widget.ImageView)?.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(ui.dp(76), ui.dp(26), Gravity.CENTER).apply { setMargins(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4)) })
    }
}

private val OFFICE = Hero(0xFF475569.toInt(), Color.WHITE, 0xFFE2E8F0.toInt(), Icons.STORE, "Lo ordina l'ufficio", "Non serve ordinarlo dal negozio")

private fun MainActivity.officeFoot(p: Pending): View {
    val c = ui.col()
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(12))
    c.addView(ui.button("Chiudi", C.CARD, C.INK, outline = C.LINE2, size = 16f) { done(null) }, ui.lp(h = ui.dp(56)))
    c.addView(ui.text("Oppure scansiona un altro articolo", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
    return c
}

internal class Hero(val bg: Int, val fg: Int, val sub: Int, val icon: Icons.Spec, val title: String, val line: String)

/** The coloured band of the verdict (v4: one line · close, badge, verdict, week; the reason under it). */
private fun MainActivity.heroBand(v: Verdict, adv: Advice?, overlap: Boolean = true, line: String? = null, own: Hero? = null, right: View? = null, short: Boolean = false): View {
    val h = own ?: when (v.kind) {
        // green = can be ordered (a fact about the item); whether the system advises it is said in the card below
        Kind.ORDER -> Hero(C.GREEN, Color.WHITE, 0xFFD5F5E8.toInt(), Icons.CHECK, "Ordinabile",
            if (adv?.boxes == 0) "In Griglia · per ora il sistema non lo consiglia"
            else "In Griglia · " + v.item!!.wholesalers.size + (if (v.item.wholesalers.size == 1) " grossista lo ha" else " grossisti lo hanno"))
        Kind.SUBSTITUTE -> Hero(C.BLUE, Color.WHITE, 0xFFDCE6FF.toInt(), Icons.SWAP, "Sostituito", "Questo codice non c'è più · ordina il nuovo")
        Kind.NOT_AVAILABLE -> Hero(C.AMBER, 0xFF2B1A00.toInt(), 0xFF4A3300.toInt(), Icons.CLOCK, "Non disponibile", "In Griglia, ma questa settimana nessun grossista lo ha")
        Kind.URGENT_ONLY -> {
            val d = v.item!!.direct
            Hero(C.ORANGE, Color.WHITE, 0xFFFFE2CC.toInt(), Icons.INFO, if (v.item.griglia == 2) "Tolto dalla Griglia" else "Solo urgenze",
                if (d.isNotEmpty()) "Si ordina dal fornitore diretto $d"
                else (if (v.item.griglia == 2) "" else "Non in Griglia · ") + "dai grossisti DETERSIVI solo se urgente")
        }
        Kind.DIRECT_ONLY -> Hero(C.RED, Color.WHITE, 0xFFFFD9D4.toInt(), Icons.BAN, "Non in Griglia", "Nessun grossista DETERSIVI lo ha")
        Kind.OUT -> Hero(C.STONE, Color.WHITE, 0xFFE7E5E4.toInt(), Icons.ARCHIVE, "Fuori assortimento",
            if (v.item!!.griglia == 2) "Tolto dalla Griglia DETERSIVI · nessun fornitore diretto" else "Non è in Griglia né nelle liste dei fornitori")
        Kind.UNKNOWN -> Hero(0xFF475569.toInt(), Color.WHITE, 0xFFE2E8F0.toInt(), Icons.INFO, "Sconosciuto", "Non è in Griglia né nei listini dei grossisti")
    }
    val c = ui.col()
    c.setBackgroundColor(h.bg)
    c.setPadding(ui.dp(14), ui.dp(if (short) 14 else 18), ui.dp(14), ui.dp(if (overlap) 42 else 32))
    val light = h.fg != Color.WHITE
    val top = ui.row()
    val x = ui.icon(Icons.CLOSE, h.fg, 34, 2.4f).apply {
        setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)); background = ui.circle(if (light) 0x1A000000 else 0x33FFFFFF); contentDescription = "Chiudi"
    }
    ui.tap(x, 17, !light) { sheet.back() }
    top.addView(x, ui.fixed(34, 34))
    top.addView(ui.iconBadge(h.icon, if (light) 0xE62B1A00.toInt() else Color.WHITE, h.bg, 30, 17, 2.8f),
        LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)).apply { marginStart = ui.dp(10) })
    top.addView(ui.text(h.title, if (h.title.length > 16) 20f else 22f, h.fg, ui.bold).apply { letterSpacing = -0.01f; includeFontPadding = false }.oneLine(),
        ui.lp(w = 0, weight = 1f, start = 10))
    val wk = list.server?.week?.let { weekNo(it).lowercase() }.orEmpty()
    if (right != null) top.addView(right, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    else if (wk.isNotEmpty() && own !== OFFICE) top.addView(ui.text(wk, 11f, h.fg, ui.bold).apply {
        background = ui.bg(if (light) 0x1F000000 else 0x29000000, 999); setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
    }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    c.addView(top)
    if (!short || v.kind != Kind.ORDER) c.addView(ui.text(line ?: h.line, 13f, h.sub).lines(2), ui.lp(top = 6, start = 44))
    return c
}

/** Status bar colour of the verdict band (and whether its icons are dark). */
internal fun heroColor(k: Kind): Pair<Int, Boolean> = when (k) {
    Kind.ORDER -> C.GREEN to false
    Kind.SUBSTITUTE -> C.BLUE to false
    Kind.NOT_AVAILABLE -> C.AMBER to true
    Kind.URGENT_ONLY -> C.ORANGE to false
    Kind.DIRECT_ONLY -> C.RED to false
    Kind.OUT -> C.STONE to false
    Kind.UNKNOWN -> 0xFF475569.toInt() to false
}

/**
 * «Fuori assortimento» (2026-12-17): what to do with an item the company dropped. Shelf empty → take the label away (red:
 * the store has to do something); still in the shop → sell it, no reorder; a wholesaler still has it → it says who.
 * Under it the last delivery and the last sale (when the office published this store's numbers).
 */
private fun MainActivity.outCard(item: Item, info: StoreInfo?): View {
    val stock = info?.stock
    val empty = info != null && (stock ?: 0.0) <= 0
    val w = item.wholesalers
    val icon = if (empty) Icons.TAG else Icons.ARCHIVE
    val fg = if (empty) C.RED_INK else C.STONE_INK
    val fill = if (empty) C.RED_BG else C.STONE_SOFT
    val line = if (empty) 0xFFF7C6C0.toInt() else C.STONE_LINE
    val (title, sub) = when {
        empty -> "Togli il cartellino dallo scaffale" to "Finito e non si riordina più: libera il posto per gli articoli in Griglia."
        w.isNotEmpty() -> "Non si riordina più" to ("Un grossista lo ha ancora (" + w.first() + (if (w.size > 1) " e altri" else "") +
            "), ma non è più nel nostro assortimento. Se si vende bene, chiedi all'ufficio di riprenderlo.")
        info != null -> "Non si riordina più" to "Vendi i ${n(stock)} pz che hai. Quando finiscono, togli il cartellino dallo scaffale."
        else -> "Non si riordina più" to "Non è più nel nostro assortimento. Se serve, chiedi all'ufficio di riprenderlo."
    }
    val c = ui.col()
    c.background = ui.bg(fill, 18, line)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    val h = ui.row()
    h.addView(ui.icon(icon, fg, 18, 2.2f))
    h.addView(ui.text(title, 16f, fg, ui.bold).lines(2), ui.lp(w = 0, weight = 1f, start = 8))
    c.addView(h)
    c.addView(ui.text(sub, 14f, C.INK).lines(4), ui.lp(top = 4))
    val facts = ArrayList<Pair<String, String>>()
    val a = info?.arrivals?.firstOrNull { !it.transfer } ?: info?.arrivals?.firstOrNull()
    if (a != null) facts.add((if (a.transfer) "Ultimo arrivo" else "Ultimo acquisto") to
        listOf(a.dayText, "${n(a.qty)} pz", a.from).filter { it.isNotEmpty() }.joinToString(" · "))
    info?.lastSaleDays?.let { d ->
        facts.add("Ultima vendita" to when { d <= 0 -> "oggi"; d == 1 -> "ieri"; d < 45 -> "$d giorni fa"; else -> "${d / 30} mesi fa" })
    }
    if (facts.isNotEmpty()) {
        c.addView(View(this).apply { setBackgroundColor((fg and 0x00FFFFFF) or 0x22000000) }, ui.lp(h = 1, top = 10))
        for ((k, v) in facts) {
            val r = ui.row()
            r.addView(ui.text(k, 12f, fg), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
            r.addView(ui.text(v, 12f, fg, ui.bold).apply { gravity = Gravity.END }.oneLine(), ui.lp(w = 0, weight = 1f, start = 10))
            c.addView(r, ui.lp(top = 6))
        }
    }
    return c
}

private fun MainActivity.infoCard(icon: Icons.Spec, fg: Int, fill: Int, title: String, sub: String, extra: View? = null): View {
    val c = ui.col()
    c.background = ui.bg(fill, 18, (fg and 0x00FFFFFF) or 0x40000000)
    c.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(14))
    val r = ui.row()
    r.addView(ui.icon(icon, fg, 18, 2.2f))
    r.addView(ui.text(title, 16f, fg, ui.bold).lines(2), ui.lp(w = 0, weight = 1f, start = 8))
    c.addView(r)
    if (sub.isNotEmpty()) c.addView(ui.text(sub, 14f, C.INK).lines(3), ui.lp(top = 4))
    if (extra != null) c.addView(extra, ui.lp(top = 12, h = ui.dp(46)))
    return c
}

/** One line under the numbers: is the stock right? (state of a report / "to count", or a button). */
private fun MainActivity.stockRow(p: Pending, ean: String, name: String, sys: StoreInfo, rep: StockReport?): View {
    val r = ui.row()
    r.setPadding(ui.dp(14), ui.dp(4), ui.dp(4), ui.dp(4))
    r.minimumHeight = ui.dp(52)
    fun set(fill: Int, line: Int, icon: Icons.Spec, fg: Int, title: String, sub: String?, action: View?) {
        r.background = ui.bg(fill, 14, line)
        r.addView(ui.icon(icon, fg, 18, 2.2f))
        val t = ui.col()
        t.addView(ui.text(title, 13f, fg, ui.bold).oneLine())
        if (!sub.isNullOrEmpty()) t.addView(ui.text(sub, 12f, fg).oneLine(), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
        if (action != null) r.addView(action, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ui.dp(40)).apply { marginEnd = ui.dp(4) })
    }
    val recount = { countFromSheet(p, ean, name, sys, forWhy = false) }
    when {
        rep?.status == "open" -> set(C.BLUE_SOFT, 0xFFC6D5FF.toInt(), Icons.CLOCK, C.BLUE_INK, "Giacenza segnalata · ${rep.counted} pz",
            "In attesa dell'ufficio · conto con i pezzi contati", ui.outline("Riconta", C.BLUE_INK, 0xFFC6D5FF.toInt()) { recount() })
        // the office's answer (corrected / rejected) is said once (2026-12-13, the user): scanned again later,
        // the row is back to normal
        rep?.status == "fixed" && (p.answerShown == rep.id || api.firstStockAnswer(rep.id)) -> {
            p.answerShown = rep.id
            set(C.GREEN_SOFT, C.GREEN_SOFT, Icons.CHECK, C.GREEN_INK, "Giacenza corretta dall'ufficio",
                "Era ${n(rep.systemQty)} pz · contati ${rep.counted}", null)
        }
        rep?.status == "rejected" && (p.answerShown == rep.id || api.firstStockAnswer(rep.id)) -> {
            p.answerShown = rep.id
            set(C.RED_BG, 0xFFF7C6C0.toInt(), Icons.ALERT, C.RED_INK, "Segnalazione respinta",
                rep.answer.ifEmpty { "Chiedi all'ufficio acquisti" }, ui.outline("Riconta", C.RED_INK, 0xFFF7C6C0.toInt()) { recount() })
        }
        toCount.has(ean) -> set(C.AMBER_SOFT, C.AMBER_LINE, Icons.LIST, C.AMBER_INK, "In «Da contare»", if (p.supplier != null) "Lo conti quando vuoi" else "Contalo prima di inviare la lista",
            ui.outline("Conta ora", C.AMBER_INK, C.AMBER) { recount() })
        sys.suspect && (sys.stock ?: 0.0) > 0 -> set(C.AMBER_SOFT, C.AMBER_LINE, Icons.ALERT, C.AMBER_INK, "Giacenza da verificare",
            sys.lastSaleDays?.let { "Nessuna vendita da $it giorni" } ?: "Non si vende da molto",
            ui.outline("Segnala", C.AMBER_INK, C.AMBER) { p.mode = 1; p.stockForWhy = false; showItem() })
        else -> set(0xFFF6F8FB.toInt(), C.LINE, Icons.BOX, C.MUTED, "La giacenza è giusta?", null,
            ui.outline("Segnala", C.INK) { p.mode = 1; p.stockForWhy = false; showItem() })
    }
    return r
}

/**
 * Pop-up that comes up after pressing Aggiungi / Ordina urgenza: says why the system would not
 * order it, then one tap on a reason submits. «Altro» asks for a sentence; «Giacenza sbagliata»
 * goes to the stock choices instead.
 */
private fun MainActivity.askReason(title: String, why: String, sub: String, accent: Int, soft: Int, ink: Int,
                                   reasons: List<String>, onStock: (() -> Unit)?, onPick: (String) -> Unit) {
    val s = Sheet(ui, title)
    // why the system would not order it: one short line, the detail under it
    val info = ui.row(Gravity.TOP)
    info.background = ui.bg(soft, 14)
    info.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
    info.addView(ui.icon(Icons.ALERT, ink, 18, 2.2f))
    val t = ui.col()
    t.addView(ui.text(why, 14f, ink, ui.bold).lines(2))
    if (sub.isNotEmpty()) t.addView(ui.text(sub, 12f, ink).lines(3), ui.lp(top = 1))
    info.addView(t, ui.lp(w = 0, weight = 1f, start = 10))
    s.body.addView(info)
    val grid = ui.col()
    fun other() {
        grid.removeAllViews()
        val e = EditText(this).apply {
            hint = "Scrivi il motivo"
            setSingleLine(); textSize = 16f
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = ui.bg(C.CARD, 14, C.LINE2)
            setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        }
        grid.addView(e)
        val ok = ui.primary("Aggiungi", C.GREEN, true, Icons.CHECK) {
            val txt = e.text.toString().trim()
            if (txt.length < 3) toast("Scrivi almeno 3 lettere") else { s.close(); onPick(txt) }
        }
        grid.addView(ok, ui.lp(top = 10, h = ui.dp(56)))
        e.requestFocus()
        s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    val tiles = reasons.mapNotNull { r ->
        when {
            r == "Giacenza sbagliata" && onStock != null -> ui.tile("La giacenza è sbagliata", Icons.HASH, C.SLATE, C.SLATE_SOFT) { s.close(); onStock() }
            r == "Giacenza sbagliata" -> null
            r == "Altro" -> ui.tile("Altro · scrivo io", Icons.CHAT, C.SLATE, C.SLATE_SOFT) { other() }
            else -> ui.tile(r, REASON_ICONS[r] ?: Icons.CHECK, ink, soft) { s.close(); onPick(r) }
        }
    }
    grid.addView(ui.tileGrid(tiles))
    s.body.addView(ui.text("Scegli il motivo · lo vede l'ufficio acquisti", 12f, C.MUTED), ui.lp(top = 14))
    s.body.addView(grid, ui.lp(top = 8))
    s.foot.addView(ui.spacer(6))
    s.show()
}

/** One picture per reason: they are told apart without reading. */
private val REASON_ICONS = mapOf(
    "Scaffale vuoto" to Icons.BOX, "Cliente in attesa" to Icons.STORE, "Promozione in corso" to Icons.TAG,
    "Il diretto arriva tardi" to Icons.TRUCK, "Promozione o volantino" to Icons.LEAFLET, "Più spazio a scaffale" to Icons.PLUS,
    "Richiesto da un cliente" to Icons.STORE, SupplierOrders.WHY_MIN to Icons.CART,
)

/** A reason is needed when the system would not order it, or far fewer boxes (stock being corrected: no). */
internal fun MainActivity.needsWhy(p: Pending, info: StoreInfo?, adv: Advice): Boolean {
    val k = p.verdict.kind
    if (k != Kind.ORDER && k != Kind.SUBSTITUTE) return false
    info ?: return false
    if (list.report(targetEan(p.verdict, p.scan))?.status == "open") return false
    val b = adv.boxes ?: return false
    return b == 0 || Feedbacks.overOrder(b, p.boxes)
}

private fun Pending.reasonText(): String? = when (reason) {
    null -> null
    "Altro" -> other.trim().takeIf { it.length >= 3 }
    else -> reason
}

/** What the purchasing office did with this item last week, in one line. */
private fun MainActivity.lastWeekLine(ean: String): View? {
    val l = Feedbacks.last(list.server?.previous, ean) ?: return null
    val got = l.got
    val (fg, txt) = when {
        got == null -> C.MUTED to "chiesti ${l.asked} · in attesa"
        got >= l.asked -> C.GREEN_INK to "chiesti ${l.asked} · ordinati $got"
        got <= 0 -> C.RED_INK to "chiesti ${l.asked} → non ordinato"
        else -> C.AMBER_INK to "chiesti ${l.asked} → ordinati $got"
    }
    val c = ui.col()
    val r = ui.row()
    r.addView(ui.icon(Icons.REFRESH, fg, 14, 2.2f))
    r.addView(ui.text("Settimana scorsa: ", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
    r.addView(ui.text(txt, 12f, fg, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    c.addView(r)
    if (l.note.isNotEmpty()) c.addView(ui.text("Ufficio: " + l.note, 12f, C.INK).lines(2), ui.lp(top = 3))
    return c
}

/**
 * The dock fixed at the bottom of the card (v4): how many boxes (suggestion · − n + · main button) or what can be
 * done instead, always on screen whatever the card above holds.
 */
private fun MainActivity.actions(p: Pending, v: Verdict, target: String, item: Item?, info: StoreInfo?, sys: StoreInfo?,
                                 adv: Advice, inList: Line?, rep: StockReport?, pack: Double?): View {
    val c = ui.col()
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(12))
    val name = item?.name ?: target
    fun head(title: String, chip: View?) {
        val h = ui.row()
        h.addView(ui.caption(title).apply { textSize = 12f }, ui.lp(w = 0, weight = 1f))
        if (chip != null) h.addView(chip)
        c.addView(h)
    }
    fun line(text: String, fg: Int = C.MUTED, size: Float = 12f, bold: Boolean = false): TextView =
        ui.text(text, size, fg, if (bold) ui.bold else ui.medium).lines(2).also { c.addView(it, ui.lp(top = 4)) }
    /** − n + · main button, side by side */
    fun stepRow(min: Int, onChange: () -> Unit, main: View) {
        val r = ui.row()
        val st = Stepper(ui, { p.boxes }, { p.boxes = it }, min, 56, 26f, "Quanti colli?", onChange = onChange, onDone = { showItem() }, pill = true)
        r.addView(st.view, ui.fixed(if (p.from != null) 136 else 156, 56))
        r.addView(main, ui.lp(w = 0, h = ui.dp(56), weight = 1f, start = 10))
        c.addView(r, ui.lp(top = 12))
    }
    /** small line under the buttons: hint · «Togli dalla lista» */
    fun foot(hint: String?, remove: (() -> Unit)?) {
        if (hint == null && remove == null) return
        val r = ui.row(Gravity.CENTER)
        if (hint != null && p.from != null) {
            r.addView(ui.text("Poi torni a ", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
            r.addView(ui.text(p.from!!, 12f, C.INK, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        } else if (hint != null) {
            r.addView(ui.icon(Icons.BARCODE, C.FAINT, 13, 2f))
            r.addView(ui.text(hint, 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 5))
        }
        if (remove != null) {
            if (hint != null) r.addView(ui.text("  ·  ", 12f, C.FAINT), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
            val t = ui.text("Togli dalla lista", 12f, C.RED_INK, ui.bold).apply { setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(6)) }
            ui.tap(t, 8) { remove() }
            r.addView(t, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        c.addView(r, ui.lp(top = 6))
    }
    when (v.kind) {
        Kind.ORDER, Kind.SUBSTITUTE -> {
            val b = adv.boxes
            val inIt = inList != null && inList.boxes > 0
            // «Altri fornitori»: the reason given for these boxes stands
            val told = p.supplier != null && inIt && inList!!.boxes == p.boxes && !inList.reason.isNullOrEmpty()
            // a new item: the system has no sales to go by, so there is nothing to explain
            val fresh = p.supplier?.let { k -> supRow(k, target)?.item }?.takeIf { it.newSince != null && it.sold90 <= 0 && it.lastDays == null }
            val need = p.boxes > 0 && !told && fresh == null && needsWhy(p, info, adv)
            var chip: View? = null
            if (b != null) {
                val ch = ui.row()
                ch.background = ui.bg(if (b > 0) C.GREEN_SOFT else C.AMBER_SOFT, 999)
                ch.setPadding(ui.dp(10), ui.dp(5), ui.dp(12), ui.dp(5))
                ch.addView(ui.icon(Icons.SPARK, if (b > 0) C.GREEN_INK else C.AMBER_INK, 13, 2.4f))
                ch.addView(ui.text((if (adv.estimated) "Stima " else "Consigliato ") + b, 12f, if (b > 0) C.GREEN_INK else C.AMBER_INK, ui.bold),
                    ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 5))
                ch.contentDescription = "Usa il consigliato: $b"
                if (b > 0) ui.tap(ch, 999) { p.boxes = b; showItem() }
                chip = ch
            }
            head(if (v.kind == Kind.SUBSTITUTE) "Quanti colli del nuovo?" else "Quanti colli?", chip)
            if (fresh != null && (b ?: 0) == 0) line("Novità: il sistema non ha ancora vendite")
            else line(if (b == 0) "Il sistema non lo ordinerebbe · " + adv.reason else adv.reason, if (b == 0) C.AMBER_INK else C.MUTED)
            if (p.supplier == null) dataAge()?.let { line(it, C.AMBER_INK, 11f) }
            // what the number means, updated while it changes
            val note = line("", C.INK, 12f, bold = true)
            val total = p.supplier?.let { line("") }
            fun noteText() {
                total?.text = supTotalLine(p.supplier!!, target, p.boxes)
                val pcs = pack?.let { " = ${n(it * p.boxes)} pz" } ?: ""
                val withPack = info?.copy(pack = pack) ?: pack?.let { StoreInfo(pack = it) }
                val cover = Catalog.coverAfter(withPack, p.boxes)?.let { " · arrivi a ~${Catalog.months(it)}" } ?: ""
                note.text = if (p.boxes == 0) "0 colli · " + (if (inIt) "lo togli dalla lista" else "non lo ordini")
                    else "${p.boxes} ${colli(p.boxes)}$pcs$cover" + (if (need) " · ti chiediamo il motivo" else "")
                note.setTextColor(if (need) C.AMBER_INK else C.INK)
            }
            noteText()
            val same = inIt && inList!!.boxes == p.boxes
            val label = when {
                p.from != null && !inIt -> Route.button(listName(p))
                same && (!need || p.supplier != null) -> "Va bene così"
                inIt -> "Cambia in ${p.boxes}"
                v.kind == Kind.SUBSTITUTE -> "Ordina il nuovo"
                else -> "Aggiungi in lista"
            }
            // 0 = take it out of the list (red) / don't order it
            val saveIt = { go: () -> Unit -> val si = p.supplier?.let { k -> supRow(k, target)?.item }; if (si == null) go() else bigLineCheck(si, p.boxes, go = go) }
            val added = p.supplier != null && inIt
            val put = {
                // ask again only if the decision changed since the saved reason
                val saved = inList?.reason
                val askAgain = need && (saved.isNullOrEmpty() || !inIt || (adv.boxes ?: 0) > 0 && Feedbacks.overOrder(adv.boxes!!, p.boxes) && !Feedbacks.overOrder(adv.boxes, inList!!.boxes))
                if (!askAgain) { if (need && p.reason == null) p.reason = saved; saveIt { done(commit(p, target, name)) } }
                else {
                    val bb = adv.boxes ?: 0
                    val why = if (bb == 0) "Il sistema non lo ordinerebbe" else "Ne metti ${p.boxes}, il sistema ne consiglia $bb"
                    val sub = if (bb == 0) adv.reason else "Scorta già sufficiente per il consigliato"
                    askReason("Perché lo ordini?", why, sub, C.AMBER, C.AMBER_SOFT, C.AMBER_INK,
                        (if (p.supplier != null) listOf(SupplierOrders.WHY_MIN) else emptyList()) + Feedbacks.byUse(WHY_REASONS.dropLast(1), api.whyUse) + "Altro",
                        onStock = { p.mode = 1; p.stockForWhy = true; showItem() }) { r ->
                        p.reason = r; p.other = ""
                        saveIt { done(commit(p, target, name)) }
                    }
                }
            }
            val main = if (p.boxes == 0 && p.supplier != null) zeroButton(added) { done(commit(p, target, name)) }
            else if (p.boxes == 0) zeroButton(inIt) { if (inIt) confirmRemove(name, inList!!.boxes) { removeLine(target); done(Said.put(listName(p), name, 0, 1)) } else done(null) }
            else if (label.startsWith("Aggiungi a ")) ui.primaryFit(label, if (need) 0xFFB45309.toInt() else C.NAVY, put)
            else ui.primary(label, if (need) 0xFFB45309.toInt() else if (v.kind == Kind.SUBSTITUTE) C.BLUE else C.NAVY, true,
                if (same || label == "Va bene così") Icons.CHECK else Icons.PLUS, onClick = put)
            stepRow(0, { noteText() }, main)
            foot("Riscansiona: +1 collo", if (added) ({ p.boxes = 0; done(commit(p, target, name)) }) else if (inIt && p.supplier == null) ({ confirmRemove(name, inList!!.boxes) { removeLine(target); done(Said.put(listName(p), name, 0, 1)) } }) else null)
        }
        Kind.URGENT_ONLY -> {
            if (Requests.eligible(v)) {
                val r = list.request(target)
                val b = when (r?.status) {
                    "info" -> ui.outline("Rispondi all'ufficio", C.AMBER_INK, C.AMBER) { replyOffice(r, name) }
                    "open" -> requestEdit(target, name, v)
                    else -> ui.outline(if (r == null) "Chiedi all'ufficio di rimetterlo in Griglia" else "Chiedi di nuovo all'ufficio", C.BLUE_INK, 0xFFC6D5FF.toInt()) {
                        askOffice(target, name, v, null)
                    }
                }
                b?.let { c.addView(it, ui.lp(bottom = 12)) }
            }
            val d = v.item!!.direct
            val inIt = inList != null && inList.boxes > 0 && inList.kind == "urgent"
            head("Colli urgenti dai grossisti", null)
            line("Solo se non arriva in tempo " + (if (d.isNotEmpty()) "da $d" else "dal fornitore diretto"))
            val note = line("", C.INK, 12f, bold = true)
            val upd = { note.text = if (p.boxes == 0) "0 colli · " + (if (inIt) "lo togli dalla lista" else "non serve") else
                "${p.boxes} ${colli(p.boxes)}" + (pack?.let { " = ${n(it * p.boxes)} pz" } ?: "") +
                (if (info != null && (info.stock ?: 0.0) <= 0) " · lo scaffale è vuoto" else "") }
            upd()
            val main = if (p.boxes == 0) zeroButton(inIt) { if (inIt) confirmRemove(name, inList!!.boxes) { removeLine(target); done(Said.put(listName(p), name, 0, 1)) } else done(null) }
            else ui.primary(if (inIt) "Salva urgenza" else "Ordina urgenza", C.ORANGE, true, Icons.BOLT) {
                val it = v.item!!
                fun save(why: String) {
                    change(Line(it.ean, it.name.take(120), p.boxes, "urgent", reason = why.take(120), updatedBy = api.deviceName, updatedAt = System.currentTimeMillis()))
                    done(Said.put("DETERSIVI", it.name, p.boxes, if (inIt) inList!!.boxes else 0, "non in Griglia"))
                }
                val saved = inList?.reason
                if (inIt && !saved.isNullOrEmpty()) save(saved)
                else askReason("Perché è urgente?", if (it.griglia == 2) "Tolto dalla Griglia" else "Non è in Griglia",
                    "Si ordina dal fornitore diretto" + (if (d.isNotEmpty()) " $d" else "") + " · dai grossisti DETERSIVI solo se urgente",
                    C.ORANGE, C.ORANGE_SOFT, C.ORANGE, URGENT_REASONS, onStock = null) { r -> save(r) }
            }
            stepRow(0, upd, main)
            foot(null, if (inIt) ({ confirmRemove(name, inList!!.boxes) { removeLine(target); done(Said.put(listName(p), name, 0, 1)) } }) else null)
        }
        Kind.NOT_AVAILABLE -> {
            requestEdit(target, name, v)?.let { c.addView(it, ui.lp(bottom = 12)) }
            val cover = info?.coverDays()
            val d = v.item?.direct.orEmpty()
            head("Non si può ordinare ora", null)
            val first = when {
                info == null -> ""
                (info.stock ?: 0.0) <= 0 -> "Scaffale vuoto: l'ufficio cerca un'alternativa."
                cover != null -> "Hai scorta per $cover giorni."
                else -> ""
            } + (if (d.isNotEmpty()) " C'è anche dal diretto $d." else "")
            line((first + (if (p.remind) " Quando torna da un grossista ti avvisiamo in «Da fare»." else "")).trim().ifEmpty { "Questa settimana nessun grossista lo ha" },
                C.INK, 14f, bold = true)
            val remind = ui.button(if (p.remind) "✓ Avvisami" else "Avvisami", C.CARD, if (p.remind) C.GREEN_INK else C.INK,
                outline = if (p.remind) C.GREEN else C.LINE2, size = 15f) { p.remind = !p.remind; showItem() }
            val ok = { done(commit(p, target, name)) }
            val ask = requestButton(target, name, v)
            if (ask != null) {
                val r = ui.row()
                r.addView(remind, ui.lp(w = 0, h = ui.dp(56), weight = 1f))
                r.addView(ask, ui.lp(w = 0, h = ui.dp(56), weight = 1.6f, start = 10))
                c.addView(r, ui.lp(top = 12))
                c.addView(ui.button("OK · prossimo articolo", 0, C.INK, size = 15f) { ok() }, ui.lp(top = 8, h = ui.dp(48)))
            } else {
                val r = ui.row()
                r.addView(remind, ui.lp(w = 0, h = ui.dp(56), weight = 1f))
                r.addView(ui.primary("OK · prossimo", C.NAVY, true, Icons.CHECK) { ok() }, ui.lp(w = 0, h = ui.dp(56), weight = 1.6f, start = 10))
                c.addView(r, ui.lp(top = 12))
            }
        }
        Kind.UNKNOWN, Kind.DIRECT_ONLY, Kind.OUT -> {
            val ok = { done(null) }
            requestEdit(target, name, v)?.let { c.addView(it, ui.lp(bottom = 10)) }
            val ask = requestButton(target, name, v, if (v.kind == Kind.OUT) "Chiedi di riprenderlo" else null)
            if (ask != null) {
                val r = ui.row()
                r.addView(ui.button("OK", 0, C.INK, size = 15f) { ok() }, ui.fixed(100, 56))
                r.addView(ask, ui.lp(w = 0, h = ui.dp(56), weight = 1f, start = 10))
                c.addView(r)
            } else c.addView(ui.primary("OK · prossimo articolo", C.NAVY, true, Icons.CHECK) { ok() }, ui.lp(h = ui.dp(56)))
        }
    }
    return c
}

/** «Togli dalla lista» changes the shared list (the other scanners see it): asked once more. */
private fun MainActivity.confirmRemove(name: String, boxes: Int, go: () -> Unit) {
    ui.ask("Togliere dalla lista?", "${name.take(60)}\n$boxes ${colli(boxes)} · lo togli dalla lista del negozio di questa settimana: sparisce anche dagli altri scanner.",
        "Togli", C.RED, Icons.CLOSE) { go() }
}

/** The main button at 0 boxes: red «Togli dalla lista» when it is in the list, otherwise just close. */
private fun MainActivity.zeroButton(inList: Boolean, onClick: () -> Unit): View =
    if (inList) ui.primary("Togli dalla lista", C.RED, true, Icons.CLOSE) { onClick() }
    else ui.button("Non ordinare", C.CARD, C.INK, outline = C.LINE2, size = 16f) { onClick() }

/** The list the card writes in, as the store calls it. */
private fun MainActivity.listName(p: Pending): String =
    p.supplier?.let { k -> suppliers?.plans?.firstOrNull { it.key == k } }?.let { Orders.name(it.name) } ?: "DETERSIVI"

/** Puts the item in the list as decided on the card. Returns what to say, or null. */
private fun MainActivity.commit(p: Pending, target: String, name: String): Said? {
    val v = p.verdict
    val now = System.currentTimeMillis()
    val me = api.deviceName
    val why = p.reasonText()
    if (p.supplier != null) return supCommit(p, target, why?.take(120))
    why?.let { if (it in WHY_REASONS) api.whyUse = Feedbacks.countUse(api.whyUse, it) }
    val line = when (v.kind) {
        Kind.ORDER -> Line(v.item!!.ean, v.item.name.take(120), p.boxes, "griglia", reason = why?.take(120), updatedBy = me, updatedAt = now)
        Kind.SUBSTITUTE -> {
            val s = v.substitute!!
            Line(s.ean, s.name.take(120), p.boxes, "sub", reason = why?.take(120), origEan = v.item?.ean, origName = v.item?.name?.take(120), updatedBy = me, updatedAt = now)
        }
        Kind.NOT_AVAILABLE -> if (p.remind) Line(v.item!!.ean, v.item.name.take(120), 0, "remind", updatedBy = me, updatedAt = now) else {
            val old = list.line(v.item!!.ean)
            if (old != null && old.kind == "remind") change(old.copy(boxes = 0, kind = "griglia", updatedAt = now))
            return null
        }
        else -> return null
    }
    val old = list.line(line.ean)
    if (old != null && old.boxes == line.boxes && old.kind == line.kind && old.reason == line.reason) return null
    change(line)
    return if (line.kind == "remind") Said("Ti avvisiamo quando torna", name) else Said.put("DETERSIVI", name, line.boxes, old?.boxes ?: 0)
}

/** Closes the card and goes back to where it was opened, with the short message at the bottom. */
internal fun MainActivity.done(said: Said?) {
    if (said != null) beep(Kind.ORDER)
    val after = pending?.after
    sheet.close()
    if (after != null) after() else render()
    if (said != null) notice.show(said)
}

/** "Is the stock wrong?" on the same card: two clear ways. */
private fun MainActivity.stockChoices(p: Pending, ean: String, name: String, sys: StoreInfo) {
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(16))
    body.addView(ui.text("La giacenza è sbagliata?", 22f, C.INK, ui.bold).oneLine())
    body.addView(ui.text("A sistema ${n(sys.stock)} pz · ${name.take(40)}", 13f, C.MUTED).oneLine(), ui.lp(top = 4))
    fun option(pic: Pics.Pic, fg: Int, fill: Int, line: Int, title: String, sub: String, onClick: () -> Unit) {
        val r = ui.row()
        r.background = ui.bg(fill, 18, line, 2)
        r.setPadding(ui.dp(16), ui.dp(16), ui.dp(14), ui.dp(16))
        r.addView(ui.pic(pic, 44))
        val t = ui.col()
        t.addView(ui.text(title, 17f, C.INK, ui.bold))
        t.addView(ui.text(sub, 13f, C.MUTED).lines(2), ui.lp(top = 3))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 14))
        r.addView(ui.icon(Icons.NEXT, fg, 20, 2.4f))
        ui.tap(r, 18) { r.haptic(); onClick() }
        body.addView(r, ui.lp(top = 14))
    }
    if (p.stockForWhy) {
        option(Pics.COUNT, C.RED_INK, C.RED_BG, 0xFFF7C6C0.toInt(), "Conta adesso e aggiungi", "Lo conti ora, lo segnali e va in lista") {
            countFromSheet(p, ean, name, sys, forWhy = true)
        }
        option(Pics.CLOCK, C.AMBER_INK, C.AMBER_SOFT, C.AMBER_LINE, "Aggiungi e contalo dopo", "Va in lista ora e in «Da contare»") {
            toCount.add(ean, name, System.currentTimeMillis()); saveToCount()
            p.reason = "Giacenza da verificare · da contare"
            p.mode = 0
            done(commitWithReason(p, ean, name, "Giacenza da verificare · da contare"))
        }
    } else {
        option(Pics.COUNT, C.RED_INK, C.RED_BG, 0xFFF7C6C0.toInt(), "Conta adesso", "Scaffale e magazzino, poi lo segnali all'ufficio") {
            countFromSheet(p, ean, name, sys, forWhy = false)
        }
        option(Pics.CLOCK, C.AMBER_INK, C.AMBER_SOFT, C.AMBER_LINE, "Metti in «Da contare»", "Lo conti dopo con gli altri · intanto continui") {
            toCount.add(ean, name, System.currentTimeMillis()); saveToCount()
            p.mode = 0
            toast("In «Da contare» · ${toCount.size}")
            showItem()
        }
    }
    val foot = ui.col()
    foot.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(16))
    foot.addView(ui.button("Annulla", 0, C.INK, size = 15f) { p.mode = 0; showItem() }, ui.lp(h = ui.dp(52)))
    val hc = heroColor(p.verdict.kind)
    sheet.show(heroBand(p.verdict, null, overlap = false, line = supHero(p)), body, foot, color = hc.first, darkIcons = hc.second)
}

private fun MainActivity.commitWithReason(p: Pending, ean: String, name: String, reason: String): Said? {
    p.reason = "Altro"
    p.other = reason
    return commit(p, ean, name)
}

/** Opens «In negozio» from the card; Back = the card again. */
private fun MainActivity.inStoreFromSheet(p: Pending, ean: String, name: String, info: StoreInfo, pack: Double?) {
    val keep = p
    sheet.onClose = null
    sheet.close(false)
    val who = p.supplier?.let { k -> suppliers?.plans?.firstOrNull { it.key == k }?.name }.orEmpty()
    showInStore(ean, name, info, pack, chart = false, supplier = who) { backToCard(keep) }
}

/** The page the card was opened from, with the card on it again. */
private fun MainActivity.backToCard(p: Pending) {
    p.after?.invoke() ?: render()
    pending = p
    showItem()
}

/** Opens the count screen from the card; afterwards back to the card (or straight in the list). */
private fun MainActivity.countFromSheet(p: Pending, ean: String, name: String, sys: StoreInfo, forWhy: Boolean) {
    val keep = p
    sheet.onClose = null
    sheet.close(false)
    showCount(ean, name, sys,
        after = { counted ->
            pending = keep
            keep.mode = 0
            if (forWhy) {
                done(commitWithReason(keep, ean, name, "Giacenza sbagliata · contati $counted pz"))
            } else {
                keep.supplier?.let { k -> supRow(k, ean)?.let { if (it.line == null && it.sugg > 0) keep.boxes = it.sugg } }
                backToCard(keep)
                toast("Giacenza segnalata: $counted pz")
            }
        },
        back = { keep.mode = 0; backToCard(keep) })
}

/** "Dati del 20/11" when the store numbers are more than 2 days old (the advice is computed from them). */
internal fun MainActivity.dataAge(): String? {
    val d = catalog?.dataDate?.takeIf { it.length == 10 } ?: return null
    val day = runCatching { java.time.LocalDate.parse(d) }.getOrNull() ?: return null
    if (java.time.temporal.ChronoUnit.DAYS.between(day, java.time.LocalDate.now()) <= 2) return null
    return "Dati del ${d.substring(8, 10)}/${d.substring(5, 7)}: il consiglio può non essere aggiornato"
}
