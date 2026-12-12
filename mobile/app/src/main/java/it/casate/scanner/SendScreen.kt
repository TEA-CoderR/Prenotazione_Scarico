package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

/** Lines whose unusual quantity the store confirmed on «Pronta da inviare?» (this week, this scanner). */
private val confirmedBig = HashSet<String>()

/**
 * «Pronta da inviare?» (design «Invia»): the numbers of the list, what to look at first (unusual quantities with
 * «Metti n colli» / «Sì, servono n», items to count, not in Griglia, other checks) and the send button.
 * An unusual quantity must be answered before sending; the rest is only shown.
 */
internal fun MainActivity.showSend() {
    val v = list.server
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(20))
    val top = ui.row()
    top.addView(roundBack("Lista") { go(MainActivity.Tab.LIST) }, ui.fixed(40, 40))
    top.addView(ui.text("Lista " + (v?.week?.let { weekNo(it).lowercase() } ?: ""), 14f, C.MUTED).oneLine(), ui.lp(w = 0, weight = 1f, start = 10))
    storeChip()?.let { top.addView(it) }
    body.addView(top)
    body.addView(ui.text(if (list.submitted) "Inviare le modifiche?" else "Pronta da inviare?", 28f, C.INK, ui.bold).apply { letterSpacing = -0.02f }, ui.lp(top = 16))

    // numbers + bar by kind of line
    val lines = list.ordered
    val vol = catalog?.let { c -> lines.count { c.info(it.ean)?.vol != null } } ?: 0
    val card = ui.card(20)
    card.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    val nums = ui.row(Gravity.BOTTOM)
    fun num(value: String, label: String) {
        val c = ui.col()
        c.addView(ui.text(value, 28f, C.INK, ui.bold).apply { includeFontPadding = false })
        c.addView(ui.text(label, 13f, C.MUTED), ui.lp(top = 2))
        nums.addView(c, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = if (nums.childCount == 0) 0 else 24))
    }
    num("${lines.size}", "articoli"); num("${list.boxes}", "colli"); if (vol > 0) num("$vol", "in volantino")
    card.addView(nums)
    val kinds = listOf(
        Triple("Griglia", lines.filter { it.kind == "griglia" }.sumOf { it.boxes }, C.BLUE),
        Triple("Sostituti", lines.filter { it.kind == "sub" }.sumOf { it.boxes }, 0xFF7C9BFF.toInt()),
        Triple("Non in Griglia", lines.filter { it.kind == "urgent" }.sumOf { it.boxes }, 0xFFB9C8FF.toInt()),
    ).filter { it.second > 0 }
    if (kinds.isNotEmpty()) {
        val bar = ui.row()
        for ((i, k) in kinds.withIndex()) bar.addView(View(this).apply { background = ui.bg(k.third, 3) }, ui.lp(w = 0, h = ui.dp(6), weight = k.second.toFloat(), start = if (i == 0) 0 else 3))
        card.addView(bar, ui.lp(h = ui.dp(6), top = 12))
        val leg = ui.row()
        for (k in kinds) {
            leg.addView(ui.dot(C.MUTED, 7))
            leg.addView(ui.text("${k.first} ${k.second}", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 5))
            leg.addView(View(this), ui.fixed(12, 1))
        }
        card.addView(leg, ui.lp(top = 8))
    }
    body.addView(card, ui.lp(top = 14))

    // what to look at first
    val big = lines.filter { l ->
        (l.kind == "griglia" || l.kind == "sub") && l.reason.isNullOrEmpty() && l.ean !in confirmedBig &&
            Feedbacks.overOrder(Catalog.advise(catalog?.info(l.ean), packOf(l.ean)).boxes, l.boxes)
    }
    val cks = checks()
    val items = ui.col()
    fun add(v: View) = items.addView(v, ui.lp(top = if (items.childCount == 0) 0 else 8))
    for (l in big) {
        val adv = Catalog.advise(catalog?.info(l.ean), packOf(l.ean))
        val b = adv.boxes ?: 0
        val c = ui.col()
        c.background = ui.bg(C.CARD, 18, 0xFFF3B8B2.toInt(), 2)
        c.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(14))
        val r = ui.row(Gravity.TOP)
        r.addView(ui.iconBadge(Icons.EXCL, C.RED_SOFT, C.RED_INK, 32, 18, 2.6f), ui.fixed(32, 32))
        val t = ui.col()
        t.addView(ui.text("${l.name}: ${l.boxes} ${colli(l.boxes)}", 15f, C.INK, ui.bold).lines(2))
        t.addView(ui.text("Il sistema ne consiglia $b · " + adv.reason, 13f, C.MUTED).lines(2), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        c.addView(r)
        val bt = ui.row()
        bt.addView(ui.button("Metti $b ${colli(b)}", C.NAVY, size = 15f) {
            change(l.copy(boxes = b, updatedBy = api.deviceName, updatedAt = System.currentTimeMillis())); showSend()
        }, ui.lp(w = 0, h = ui.dp(46), weight = 1f))
        bt.addView(ui.button("Sì, servono ${l.boxes}", 0, C.INK, size = 15f) { confirmedBig.add(l.ean); showSend() },
            ui.lp(w = 0, h = ui.dp(46), weight = 1f, start = 8))
        c.addView(bt, ui.lp(top = 12))
        add(c)
    }
    if (toCount.size > 0) add(navRow(Icons.HASH, C.AMBER_INK, 0xFFFFF3D6.toInt(), "${toCount.size} " + (if (toCount.size == 1) "articolo" else "articoli") + " da contare",
        "Si può inviare lo stesso") { go(MainActivity.Tab.TASKS) })
    val urgent = lines.filter { it.kind == "urgent" }
    if (urgent.isNotEmpty()) add(navRow(Icons.EXCL, C.ORANGE, C.ORANGE_SOFT,
        if (urgent.size == 1) "1 urgenza fuori Griglia" else "${urgent.size} urgenze fuori Griglia",
        urgent.take(2).joinToString(" · ") { it.name } + " · l'ufficio decide") { go(MainActivity.Tab.LIST) })
    for (k in cks.filter { it.level != 0 || it.line.ean !in big.map { b -> b.ean } }) add(navRow(
        if (k.level == 1) Icons.TRUCK else Icons.EXCL, if (k.level == 2) C.RED_INK else C.BLUE_INK, if (k.level == 2) C.RED_SOFT else C.BLUE_SOFT,
        k.line.name, k.text) { openItem(k.line.origEan ?: k.line.ean) })
    if (items.childCount > 0) {
        val h = ui.row()
        h.setPadding(ui.dp(2), 0, ui.dp(2), 0)
        h.addView(ui.text("DA GUARDARE PRIMA", 12f, C.MUTED, ui.bold).apply { letterSpacing = 0.06f }, ui.lp(w = 0, weight = 1f))
        if (big.isNotEmpty()) h.addView(ui.text("${big.size} da decidere", 12f, C.RED_INK, ui.bold))
        body.addView(h, ui.lp(top = 22))
        body.addView(items, ui.lp(top = 10))
    } else body.addView(ui.text("Niente da guardare: puoi inviare", 14f, C.GREEN_INK, ui.bold), ui.lp(top = 22))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))

    val foot = ui.col()
    foot.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(16))
    val blocked = big.isNotEmpty()
    val label = when {
        blocked -> if (big.size == 1) "Prima controlla 1 quantità" else "Prima controlla ${big.size} quantità"
        list.submitted -> "Invia le modifiche · ${list.boxes} ${colli(list.boxes)}"
        else -> "Invia la lista · ${list.boxes} ${colli(list.boxes)}"
    }
    foot.addView(ui.primary(label, C.BLUE, !blocked && lines.isNotEmpty(), if (blocked) null else Icons.SEND,
        whyDisabled = { toast(if (blocked) "Rispondi prima alle quantità insolite" else "La lista è vuota") }) {
        confirmSend { showSent() }
    }, ui.lp(h = ui.dp(60)))
    foot.addView(ui.text(when {
        blocked -> if (big.size == 1) "Una quantità è molto più alta del solito" else "Alcune quantità sono molto più alte del solito"
        v != null -> "Potrai cambiarla fino a " + shortDay(v.deadline)
        else -> ""
    }, 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
    root.addView(foot)
    showFull(root, dark = false)
    countBack = { go(MainActivity.Tab.LIST) }
}

/** «Lista inviata» (design): big check, when the office got it, the numbers, «Torna a Oggi». */
internal fun MainActivity.showSent() {
    val v = list.server
    val root = ui.col()
    root.setBackgroundColor(C.NAVY)
    root.gravity = Gravity.CENTER_HORIZONTAL
    root.setPadding(ui.dp(24), ui.dp(60), ui.dp(24), ui.dp(24))
    val ring = android.widget.FrameLayout(this)
    ring.background = ui.circle(0xFF10302A.toInt())
    val inner = android.widget.FrameLayout(this)
    inner.background = ui.circle(0xFF12B47A.toInt())
    inner.addView(ui.icon(Icons.CHECK, Color.WHITE, 56, 3f), android.widget.FrameLayout.LayoutParams(ui.dp(56), ui.dp(56), Gravity.CENTER))
    ring.addView(inner, android.widget.FrameLayout.LayoutParams(ui.dp(112), ui.dp(112), Gravity.CENTER))
    root.addView(ring, LinearLayout.LayoutParams(ui.dp(150), ui.dp(150)))
    root.addView(ui.text("Lista inviata", 30f, Color.WHITE, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 18))
    val at = v?.list?.submittedAt?.takeIf { it > 0 } ?: System.currentTimeMillis()
    root.addView(ui.text("L'ufficio l'ha ricevuta alle " + java.time.Instant.ofEpochMilli(at).atZone(rome).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) +
        ".\nLe risposte arrivano in «Ufficio».", 15f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
    val nums = ui.row()
    fun num(value: String, label: String) {
        val c = ui.col()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.addView(ui.text(value, 26f, Color.WHITE, ui.bold))
        c.addView(ui.text(label, 12f, C.ON_NAVY_MUTED))
        nums.addView(c, ui.lp(w = 0, weight = 1f))
    }
    num("${list.ordered.size}", "articoli"); num("${list.boxes}", "colli"); num(api.counter.ifEmpty { api.deviceName.substringBefore(' ').ifEmpty { "—" } }, "inviata da")
    root.addView(nums, ui.lp(top = 28))
    root.addView(View(this), ui.lp(h = 0, weight = 1f))
    root.addView(ui.button("Torna a Oggi", Color.WHITE, C.INK, size = 16f) { go(MainActivity.Tab.HOME) }, ui.lp(h = ui.dp(56)))
    if (v != null) root.addView(ui.text("Puoi ancora cambiarla fino a " + shortDay(v.deadline), 13f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 14))
    beep(Kind.ORDER)
    showFull(root, dark = true)
    countBack = { go(MainActivity.Tab.HOME) }
}
