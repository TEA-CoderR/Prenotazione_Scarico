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
 * One line of header, one button at the bottom: as many lines on the screen as possible.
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
    // search (opens the list's search field) — same as the round button at the bottom right
    val sr = searchRow { finder?.openSearch() }
    hd.addView(sr, ui.lp(top = 12))
    head.addView(hd)

    val find = Finder(this, "list").also { finder = it }
    val body = ui.col()
    // the header scrolls away with the list (more lines on the screen); the search stays pinned on top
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
    val barH = ui.dp(8 + 56 + NAV_RAISE + 10)
    body.addView(View(this), LinearLayout.LayoutParams(1, barH))
    find.lift = barH - ui.dp(NAV_RAISE)
    val sv = ScrollView(this).keep("list").apply { addView(body) }
    val stage = FrameLayout(this)
    stage.addView(find.host(sv), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

    // pinned search: slides in from the top once the header has scrolled away
    val pin = ui.col()
    pin.setBackgroundColor(C.CANVAS)
    pin.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10))
    pin.elevation = ui.dpf(4f)
    pin.addView(searchRow { finder?.openSearch() })
    pin.visibility = View.INVISIBLE
    stage.addView(pin, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
    var pinned = false
    // just built (page redrawn, position restored): no animation, it is already where it was
    val born = android.os.SystemClock.uptimeMillis()
    fun fresh() = android.os.SystemClock.uptimeMillis() - born < 500
    fun pinTo(on: Boolean) {
        if (on == pinned) return
        pinned = on
        pin.animate().cancel()
        if (fresh()) { pin.visibility = if (on) View.VISIBLE else View.INVISIBLE; pin.translationY = 0f; pin.alpha = 1f; return }
        if (on) {
            pin.visibility = View.VISIBLE
            if (pin.height > 0) pin.translationY = -pin.height.toFloat()
            pin.alpha = 0f
            pin.animate().translationY(0f).alpha(1f).setDuration(200).setInterpolator(EASE_OUT).start()
        } else pin.animate().translationY(-pin.height.toFloat()).alpha(0f).setDuration(160).setInterpolator(EASE_OUT)
            .withEndAction { if (!pinned) pin.visibility = View.INVISIBLE }.start()
    }

    // dark bar (design «Rivedi e invia · 74 colli»): its text says the state of the list.
    // Floats over the list: full at the top and at the end of the list, a small pill on the right while scrolling.
    val bar = FrameLayout(this)
    bar.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(NAV_RAISE + 10))      // clear of the raised scan button
    bar.clipToPadding = false
    val sendBar = ui.row()
    sendBar.minimumHeight = ui.dp(56)
    sendBar.setPadding(ui.dp(18), 0, ui.dp(10), 0)
    val (label, fill, enabled) = when {
        sent && v?.list?.status == "ordered" -> Triple("Ordinata dall'ufficio", C.GREEN, false)
        sent -> Triple("Inviata " + dayTime(v!!.list!!.submittedAt), C.GREEN, false)
        list.submitted -> Triple("Invia le modifiche", C.AMBER_INK, list.ordered.isNotEmpty())
        else -> Triple("Rivedi e invia", C.NAVY, list.ordered.isNotEmpty())
    }
    sendBar.background = ui.bg(if (list.ordered.isEmpty() && !sent) 0xFF9AA3B5.toInt() else fill, 18)
    sendBar.elevation = ui.dpf(6f)
    val text = ui.text(label, 16f, Color.WHITE, ui.bold).oneLine()
    sendBar.addView(text, ui.lp(w = 0, weight = 1f))
    val arrow = ui.icon(if (sent) Icons.CHECK else Icons.SEND, Color.WHITE, 18, 2.2f)
    sendBar.addView(arrow, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginEnd = ui.dp(10) })
    arrow.visibility = View.GONE
    sendBar.addView(ui.text("${list.boxes} ${colli(list.boxes)}", 14f, Color.WHITE, ui.bold).apply {
        background = ui.bg(if (fill == C.NAVY) C.BLUE else 0x33FFFFFF, 999); setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
    })
    sendBar.contentDescription = label
    ui.tap(sendBar, 18, true) { if (enabled) showSend() else if (list.ordered.isEmpty()) toast("La lista è vuota") }
    bar.addView(sendBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END))
    stage.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    var small = false
    var anim: android.animation.ValueAnimator? = null
    fun shrink(on: Boolean, quick: Boolean = false) {
        val now = quick || fresh()
        if (on == small) return
        val full = bar.width - bar.paddingLeft - bar.paddingRight
        if (full <= 0) return
        small = on
        val lp = sendBar.layoutParams as FrameLayout.LayoutParams
        val from = if (lp.width > 0) lp.width else full
        // width of the small pill (arrow + boxes), measured with the label out
        val tv = text.visibility; val av = arrow.visibility
        text.visibility = View.GONE; arrow.visibility = View.VISIBLE
        sendBar.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val pillW = sendBar.measuredWidth
        text.visibility = tv; arrow.visibility = av
        val old = anim
        anim = null
        old?.cancel()
        text.animate().cancel()
        if (on) text.animate().alpha(0f).setDuration(if (now) 0 else 90).start()
        else { arrow.visibility = View.GONE; text.visibility = View.VISIBLE; text.alpha = 0f }
        val va = android.animation.ValueAnimator.ofInt(from, if (on) pillW else full)
        anim = va
        va.apply {
            duration = if (now) 0 else 260
            interpolator = EASE_OUT
            addUpdateListener { lp.width = it.animatedValue as Int; sendBar.layoutParams = lp }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    if (a !== anim) return
                    if (small) { text.visibility = View.GONE; arrow.visibility = View.VISIBLE }
                    else {
                        lp.width = FrameLayout.LayoutParams.MATCH_PARENT; sendBar.layoutParams = lp
                        text.animate().alpha(1f).setDuration(if (now) 0 else 140).start()
                    }
                }
            })
            start()
        }
    }
    sendSmall?.let { s0 -> bar.post { shrink(s0, quick = true) } }
    var acc = 0
    find.onScroll = { y, dy ->
        // where the search field of the header is in the list (it passed the top = pin it)
        var top = sr.top
        var p = sr.parent as View
        while (p !== body) { top += p.top; p = p.parent as View }
        pinTo(y > top + sr.height / 2)
        val end = !sv.canScrollVertically(1)
        if ((dy > 0) != (acc > 0)) acc = 0
        acc += dy
        when {
            y <= ui.dp(8) || end -> shrink(false)
            acc > ui.dp(24) -> shrink(true)
            acc < -ui.dp(48) -> shrink(false)
        }
        sendSmall = small
    }
    root.addView(stage, ui.lp(h = 0, weight = 1f))
    return root
}

/** Small state of the bar kept between redraws of the page (null = not decided yet). */
private var sendSmall: Boolean? = null
private val EASE_OUT = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)

/** «Cerca nome o codice» (opens the search of the list). */
private fun MainActivity.searchRow(onTap: () -> Unit): View {
    val sr = ui.row()
    sr.background = ui.bg(C.CARD, 16, C.LINE)
    sr.setPadding(ui.dp(14), 0, ui.dp(8), 0)
    sr.minimumHeight = ui.dp(48)
    sr.addView(ui.icon(Icons.SEARCH, C.MUTED, 18, 2.2f))
    sr.addView(ui.text("Cerca nome o codice", 15f, C.FAINT).oneLine(), ui.lp(w = 0, weight = 1f, start = 10))
    sr.addView(ui.iconBadge(Icons.SCAN, C.BLUE_SOFT, C.BLUE_INK, 34, 18, 2.2f), ui.fixed(34, 34))
    ui.tap(sr, 16) { onTap() }
    return sr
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

private fun MainActivity.confirmSend() {
    val v = list.server
    val chk = checks().size
    val msg = "${list.ordered.size} articoli · ${list.boxes} colli" + (if (list.urgent > 0) " · ${list.urgent} non in Griglia" else "") +
        (if (v != null) "\nModificabile fino a ${shortDay(v.deadline)}." else "") +
        (if (chk > 0) "\n\n$chk da controllare." else "") + (if (toCount.size > 0) "\n${toCount.size} ancora da contare." else "")
    ui.ask("Inviare all'ufficio acquisti?", msg, "Invia", C.BLUE, Icons.SEND) { submit() }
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
