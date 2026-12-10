package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Sections folded on this scanner (tap a section title to fold / unfold it). */
private val folded = HashSet<Sections.Kind>()
private var foldLoaded = false

/**
 * Tab 2 · Lista (plan A, 2026-11-27): one long list, edge to edge, grouped by what each line is —
 * «Da controllare» always on top, then Griglia, Non in Griglia, Sostituti, Avvisi (each foldable).
 * Header: title + «Invia», search field; the end of the list: the numbers + «Rivedi e invia» (2026-12-10).
 */
internal fun MainActivity.listTab(): View {
    if (!foldLoaded) {
        foldLoaded = true
        api.listFolded.split(',').mapNotNull { k -> Sections.Kind.values().firstOrNull { it.name == k } }.let(folded::addAll)
        if (api.listFolded.isEmpty()) folded.add(Sections.Kind.REMIND)
    }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val v = list.server
    val sent = list.submitted && !list.changedSinceSubmit

    // header (new look): back · DETERSIVI, Lista / Volantino / Storico, title and the numbers of the list
    val find = Finder(this, "list").also { finder = it }
    val head = ui.col()
    head.addView(detTabs(0))
    val hd = ui.col()
    hd.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(6))
    hd.addView(ui.text("Lista " + (v?.week?.let { weekNo(it).lowercase() } ?: ""), 28f, C.INK, ui.bold).apply { letterSpacing = -0.02f }.oneLine())
    val sub = listOfNotNull(v?.let { "chiude " + shortDay(it.deadline) }, "${list.ordered.size} articoli", "${list.boxes} colli",
        if (list.urgent > 0) "${list.urgent} non in Griglia" else null).joinToString(" · ")
    hd.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(top = 2))
    if (toCount.size > 0 && !sent) {
        val pill = ui.text("${toCount.size} da contare", 12f, C.AMBER_INK, ui.bold).apply {
            background = ui.bg(0xFFFFF3D6.toInt(), 999); setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
        }
        ui.tap(pill, 999) { go(MainActivity.Tab.TASKS) }
        hd.addView(pill, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8))
    }
    head.addView(hd)

    val body = ui.col()
    // the header scrolls away with the list (more lines on the screen)
    body.addView(head)
    val chk = checks()
    val warn = chk.associateBy { it.line.ean }
    val groups = Sections.group(list.lines(), warn.keys)
    if (groups.isEmpty()) {
        val e = ui.col(28)
        e.gravity = Gravity.CENTER_HORIZONTAL
        e.addView(ui.icon(Icons.BARCODE, C.FAINT, 36, 1.6f), LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        e.addView(ui.text("La lista è vuota", 17f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
        e.addView(ui.text(if (v == null) "Lista non ancora scaricata · serve il Wi-Fi" else "Scansiona gli articoli da ordinare", 13f, C.MUTED)
            .apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
        ui.tap(e, 18) { go(MainActivity.Tab.SCAN) }
        body.addView(e, ui.lp(top = 30))
    }
    for ((k, lines) in groups) {
        val check = k == Sections.Kind.CHECK
        val sec = ui.col()
        sec.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), 0)
        val h = ui.row()
        h.setPadding(ui.dp(8), ui.dp(6), ui.dp(6), ui.dp(8))
        val boxes = lines.sumOf { it.boxes }
        h.addView(ui.text(k.title.uppercase(), 12f, if (check) C.AMBER_INK else C.MUTED, ui.bold)
            .apply { letterSpacing = 0.06f }, ui.lp(w = 0, weight = 1f))
        h.addView(ui.text("${lines.size}" + (if (boxes > 0) " · $boxes ${colli(boxes)}" else ""), 12f, C.MUTED, ui.bold))
        val closed = k in folded
        h.addView(ui.icon(if (closed) Icons.NEXT else Icons.DOWN, C.MUTED, 16, 2.2f), ui.fixed(16, 16, 8))
        ui.tap(h, 8) {
            if (!folded.remove(k)) folded.add(k)
            api.listFolded = folded.joinToString(",") { it.name }.ifEmpty { "-" }
            render()
        }
        sec.addView(h)
        val card = ui.col()
        card.background = ui.bg(C.CARD, 18, if (check) C.AMBER_LINE else C.LINE)
        card.clipToOutline = true
        card.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        sec.addView(card)
        body.addView(find.group(sec))
        // a closed section is still searched: its lines show up only while searching
        for ((i, l) in lines.withIndex()) {
            if (i > 0) card.addView(find.sep(ui.divider(68)))
            card.addView(find.row(lineRow(l, warn[l.ean]), l.name, l.ean, l.origName, l.origEan, l.reason, k.title, folded = closed))
        }
        if (closed && find.query.isBlank()) card.visibility = View.GONE
    }
    val last = list.fromLastWeek()
    if (last.isNotEmpty() && !sent) {
        val r = ui.row(Gravity.CENTER)
        r.setPadding(0, ui.dp(14), 0, ui.dp(14))
        r.addView(ui.icon(Icons.REFRESH, C.BLUE, 16, 2f))
        r.addView(ui.text("Riprendi la settimana scorsa · ${last.size}", 14f, C.BLUE, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        ui.tap(r, 0) {
            ui.ask("Aggiungere ${last.size} articoli?", "Con gli stessi colli della settimana scorsa (esclusi i non in Griglia).", "Aggiungi", C.BLUE, Icons.PLUS) {
                val now = System.currentTimeMillis()
                for (l in last) list.set(l.copy(updatedBy = api.deviceName, updatedAt = now))
                api.savePending(list); sync(quiet = true); render()
            }
        }
        body.addView(find.extra(r))
    }
    // the end of the list: the numbers and the big «Rivedi e invia»
    if (list.ordered.isNotEmpty() || sent) body.addView(find.extra(endCard(sent)), ui.lp(top = 14).apply {
        marginStart = ui.dp(12); marginEnd = ui.dp(12)
    })
    body.addView(View(this), LinearLayout.LayoutParams(1, ui.dp(NAV_RAISE + 24)))
    val sv = ScrollView(this).keep("list").apply { addView(body) }
    // «Invia» always at hand (2026-12-10, the store chose «A»: a small pill at the bottom right, next to the search
    // button, wherever the list is scrolled); it opens «Pronta da inviare?», which asks once more before sending
    val stage = FrameLayout(this)
    val pill = sendPill(sent)
    find.lift = ui.dp(NAV_RAISE + 6)          // clear of the raised scan button
    if (pill != null) {
        pill.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        find.gap = pill.measuredWidth + ui.dp(8)
        // searching: the field takes the whole width, the pill steps aside
        find.onOpen = { on -> pill.animate().cancel(); if (on) pill.visibility = View.GONE else { pill.alpha = 0f; pill.visibility = View.VISIBLE; pill.animate().alpha(1f).setDuration(160).start() } }
    }
    stage.addView(find.host(sv), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    if (pill != null) stage.addView(pill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, ui.dp(Finder.SIZE), Gravity.BOTTOM or Gravity.END).apply {
        setMargins(0, 0, ui.dp(Finder.MARGIN), ui.dp(Finder.MARGIN) + find.lift)
    })
    if (pill != null && find.query.isNotEmpty()) pill.visibility = View.GONE
    root.addView(stage, ui.lp(h = 0, weight = 1f))
    return root
}

/**
 * The «Invia» pill of the list: blue «Invia · 56 colli»; orange «Invia · chiude tra 2h 10m» in the last 3 hours if not
 * sent; green «Inviata» once sent. null = nothing to send (empty list).
 */
private fun MainActivity.sendPill(sent: Boolean): View? {
    val v = list.server
    if (!sent && list.ordered.isEmpty()) return null
    val soon = v != null && Deadline.closingSoon(v.deadline, System.currentTimeMillis(), sent)
    val fill = when { sent -> C.GREEN; soon -> C.ORANGE; else -> C.BLUE }
    val label = when {
        sent && v?.list?.status == "ordered" -> "Ordinata"
        sent -> "Inviata"
        list.submitted -> "Invia modifiche"
        else -> "Invia"
    }
    val tag = when {
        sent -> null
        soon -> "chiude tra " + Deadline.left(v!!.deadline, System.currentTimeMillis())
        else -> "${list.boxes} ${colli(list.boxes)}"
    }
    val b = ui.row(Gravity.CENTER_VERTICAL)
    b.background = ui.bg(fill, 999)
    b.elevation = ui.dpf(6f)
    b.setPadding(ui.dp(16), 0, ui.dp(if (tag != null) 7 else 18), 0)
    b.addView(ui.icon(if (sent) Icons.CHECK else Icons.SEND, Color.WHITE, 17, 2.4f), ui.fixed(17, 17))
    b.addView(ui.text(label, 15f, Color.WHITE, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    if (tag != null) b.addView(ui.text(tag, 12f, Color.WHITE, ui.bold).oneLine().apply {
        background = ui.bg(0x38FFFFFF, 999); setPadding(ui.dp(9), ui.dp(5), ui.dp(9), ui.dp(5))
    }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    b.contentDescription = listOfNotNull(label, tag).joinToString(" · ")
    return ui.tap(b, 999, true) {
        b.haptic()
        if (sent) toast(if (v?.list?.status == "ordered") "L'ufficio ha già ordinato questa lista" else "Lista inviata " + dayTime(v!!.list!!.submittedAt))
        else showSend()
    }
}

/** Last card of the list: articles · boxes · not in Griglia, «Rivedi e invia» (or when it was sent). */
private fun MainActivity.endCard(sent: Boolean): View {
    val v = list.server
    val c = ui.card(20)
    c.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    c.addView(ui.caption("Fine lista"))
    val nums = ui.row(Gravity.BOTTOM)
    fun num(value: Int, label: String) {
        val x = ui.col()
        x.addView(ui.text("$value", 24f, C.INK, ui.bold))
        x.addView(ui.text(label, 12f, C.MUTED).oneLine(), ui.lp(top = 1))
        nums.addView(x, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = ui.dp(28) })
    }
    num(list.ordered.size, "articoli"); num(list.boxes, "colli")
    if (list.urgent > 0) num(list.urgent, "non in Griglia")
    c.addView(nums, ui.lp(top = 8))
    if (sent) {
        val ordered = v?.list?.status == "ordered"
        val r = ui.row(Gravity.CENTER)
        r.background = ui.bg(C.GREEN_SOFT, 16)
        r.minimumHeight = ui.dp(52)
        r.addView(ui.icon(Icons.CHECK, C.GREEN_INK, 18, 2.6f), ui.fixed(18, 18))
        r.addView(ui.text(if (ordered) "Ordinata dall'ufficio" else "Inviata " + dayTime(v!!.list!!.submittedAt), 15f, C.GREEN_INK, ui.bold).oneLine(),
            ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        c.addView(r, ui.lp(top = 14))
    } else {
        c.addView(ui.primary(if (list.submitted) "Invia le modifiche" else "Rivedi e invia", C.BLUE, icon = Icons.SEND) { showSend() },
            ui.lp(top = 14))
    }
    if (v != null && v.deadline > System.currentTimeMillis() && v.list?.status != "ordered")
        c.addView(ui.text("Si può modificare fino a " + shortDay(v.deadline), 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
    return c
}


/** One line: photo, name, what it is (or why to check it), − n + in place. Tap = its card. */
private fun MainActivity.lineRow(l: Line, warn: MainActivity.Check?): View {
    val r = ui.row()
    r.setPadding(ui.dp(12), ui.dp(10), ui.dp(8), ui.dp(10))
    val left = ui.row()
    left.addView(ui.photo(l.ean, l.name, 44, C.MUTED, 0xFFF1F4F8.toInt()))
    val c = ui.col()
    c.addView(ui.text(l.name.ifEmpty { l.ean }, 14f, C.INK, ui.bold).lines(2))
    val adv = if (l.kind == "griglia" || l.kind == "sub") Catalog.advise(catalog?.info(l.ean), packOf(l.ean)).boxes else null
    val big = adv != null && Feedbacks.overOrder(adv, l.boxes) && l.reason.isNullOrEmpty()
    val vol = catalog?.info(l.ean)?.vol
    val pk = packOf(l.ean)
    // the usual line says nothing special: the barcode takes its place (boxes · pieces go under − n +)
    val (sub, color) = when {
        big -> "Insolito: consigliati $adv ${colli(adv!!)}" to C.RED_INK
        warn != null -> warn.text to C.AMBER_INK
        l.kind == "sub" -> ("Al posto di " + (l.origName ?: l.origEan ?: "")) to C.BLUE_INK
        l.kind == "urgent" -> ("Non in Griglia · " + (l.reason ?: "")) to C.ORANGE
        l.kind == "remind" -> "Avvisami quando torna" to C.AMBER_INK
        !l.reason.isNullOrEmpty() -> ("Motivo · " + l.reason) to C.MUTED
        vol?.price != null && catalog?.volantino != null -> ("Volantino " + eur(vol.price) + " · dal " + Volantino.dm(catalog!!.volantino!!.start)) to C.VIOLET
        else -> null to C.MUTED
    }
    if (l.ean.isNotEmpty()) c.addView(ui.codeText(l.ean), ui.lp(top = 3))
    if (sub != null) c.addView(ui.text(sub, 12f, color).oneLine(), ui.lp(top = 2))
    left.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    ui.tap(left, 12) { openItem(l.origEan ?: l.ean) }
    r.addView(left, ui.lp(w = 0, weight = 1f))
    if (l.kind == "remind") {
        r.addView(ui.iconTap(Icons.CLOSE, C.MUTED, "Togli") { removeLine(l.ean); render() })
        return r
    }
    var nb = l.boxes
    val pcs = ui.text("", 11f, C.MUTED).apply { gravity = Gravity.CENTER }.oneLine()
    fun pieces() { pcs.text = pk?.let { "${n(it)} pz/collo · ${n(it * nb)} pz" } ?: "$nb ${colli(nb)}" }
    pieces()
    val st = Stepper(ui, { nb }, { nb = it }, 0, 40, 17f, l.name.ifEmpty { l.ean }, onChange = { pieces() }, onDone = {
        if (nb == l.boxes) return@Stepper
        if (nb <= 0) {
            ui.ask("Togliere dalla lista?", l.name, "Togli", C.RED, Icons.CLOSE, lead = ui.leadPhoto(l.ean, l.name), onCancel = { render() }) { removeLine(l.ean); render() }
        } else { change(l.copy(boxes = nb, updatedBy = api.deviceName, updatedAt = System.currentTimeMillis())) }
    })
    if (big) st.view.background = ui.bg(C.RED_BG, 12, 0xFFF3B8B2.toInt())
    val right = ui.col()
    right.addView(st.view)
    right.addView(pcs, ui.lp(top = 4))
    r.addView(right, LinearLayout.LayoutParams(ui.dp(118), LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(6) })
    return r
}

/** The last step before sending (2026-12-10, the store: «sending must ask first, never with one tap»). */
internal fun MainActivity.confirmSend(after: () -> Unit) {
    val v = list.server
    val chk = checks().size
    val msg = "${list.ordered.size} articoli · ${list.boxes} colli" + (if (list.urgent > 0) " · ${list.urgent} non in Griglia" else "") +
        (if (v != null) "\nModificabile fino a ${shortDay(v.deadline)}." else "") +
        (if (chk > 0) "\n\n$chk da controllare." else "") + (if (toCount.size > 0) "\n${toCount.size} ancora da contare." else "")
    ui.ask(if (list.submitted) "Inviare le modifiche all'ufficio acquisti?" else "Inviare la lista all'ufficio acquisti?", msg, "Invia", C.BLUE, Icons.SEND) { submit(after) }
}

internal fun MainActivity.submit(after: () -> Unit = { render() }) {
    val wait = ui.busy("Invio in corso…")
    io.execute {
        val r = runCatching {
            val sent = list.pending.values.toList()
            if (sent.isNotEmpty()) {
                val v = api.pushLines(sent)
                main.post { list.applied(v, sent); api.savePending(list) }
            }
            api.submitList()
        }
        main.post {
            wait.close()
            val e = r.exceptionOrNull()
            if (e == null) {
                list.server = r.getOrNull()
                offline = false
                beep(Kind.ORDER)
                after()
            } else if (e is ApiError && e.status == 401) unpaired()
            else ui.notice("Non inviata", if (e is ApiError) (e.message ?: e.code) else "Nessuna connessione: la lista resta salvata, riprova con il Wi-Fi.")
        }
    }
}
