package it.casate.scanner

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * «Ufficio» in the look of 2026-12-27: the questions to the purchasing office (last 90 days, all the store's scanners),
 * the conversation about one item, a new question. What can be asked and how it is sent: RequestSheet.kt, Requests.
 */

/** «08:50» today, «ieri», «mar 22», «12/11» before this month. */
private fun MainActivity.when5(ms: Long): String {
    if (ms <= 0) return ""
    val d = Instant.ofEpochMilli(ms).atZone(rome)
    val today = LocalDate.now(rome)
    return when {
        d.toLocalDate() == today -> d.format(DateTimeFormatter.ofPattern("HH:mm"))
        d.toLocalDate() == today.minusDays(1) -> "ieri"
        d.toLocalDate() > today.minusDays(28) -> d.format(DateTimeFormatter.ofPattern("EEE d", Locale.ITALIAN))
        else -> d.format(DateTimeFormatter.ofPattern("dd/MM"))
    }
}

internal fun MainActivity.requestsTab(): View {
    val all = list.server?.requests.orEmpty()
    val counts = Requests.counts(all)
    val f = reqFilter ?: Requests.firstFilter(all).also { reqFilter = it }
    val head = ui.col()
    val h = ui.col()
    h.setPadding(ui.dp(20), ui.dp(6), ui.dp(20), 0)
    h.addView(v5.big("Ufficio"))
    h.addView(v5.text("Le domande all'ufficio acquisti e le risposte", 14f, K5.MUT, 500).oneLine(), ui.lp(top = 2))
    head.addView(h)
    val views = Requests.Filter.values().toList()
    head.addView(v5.chips(views.map { x ->
        val n = counts[x] ?: 0
        val label = if (x == Requests.Filter.TODO) "Da leggere" else x.label
        if (n > 0 && (x == Requests.Filter.TODO || x == Requests.Filter.WAITING)) "$label · $n" else label
    }, views.indexOf(f), keep = "req-chips") { reqFilter = views[it]; render() })

    val find = Finder(this, "req").also { finder = it }
    val body = ui.col()
    val rows = Requests.page(all, f)
    // a search field only when there is something to search in
    if (rows.size >= 8 || find.query.isNotEmpty()) body.addView(find.topField("Nome o codice"), ui.lp(h = ui.dp(46), top = 12).apply { marginStart = ui.dp(12); marginEnd = ui.dp(12) })
    else find.topField("")
    if (rows.isEmpty()) body.addView(v5.empty(when (f) {
        Requests.Filter.TODO -> "Niente da leggere\nLe risposte nuove dell'ufficio compaiono qui"
        Requests.Filter.WAITING -> "Nessuna richiesta in attesa\nL'ufficio ha risposto a tutte"
        Requests.Filter.ANSWERED -> "Ancora nessuna risposta\nQuando l'ufficio risponde la trovi qui"
        Requests.Filter.ALL -> "Nessuna richiesta\nTocca «Nuova domanda» per chiedere di un articolo che non si può ordinare"
    })) else {
        val g = find.group(v5.grp())
        for (r in rows) g.addView(find.row(requestRow5(r), r.name.ifEmpty { catalog?.judge(r.ean)?.item?.name.orEmpty() }, r.ean, Requests.title(r), r.answer))
        body.addView(g, v5.grpLp(12))
        body.addView(find.extra(v5.note("Ultimi 90 giorni · tutti gli scanner del negozio")))
    }
    val p = v5.page(head, body, keep = "req:$f", bottom = 170, wrap = { find.host(it) })
    p.addView(v5.fab("Nuova domanda") { showNewQuestion() })
    return p
}

/** One request: photo · name · when · what the office said (or what we asked) · state · blue dot = not read yet. */
private fun MainActivity.requestRow5(r: ProductRequest): View {
    val look = Requests.toLook(r)
    // asked before the item had a name: today's catalogue may know it
    val name = r.name.ifEmpty { catalog?.judge(r.ean)?.item?.name.orEmpty() }
    val row = ui.row()
    row.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    row.addView(v5.photo(r.ean, name, 48))
    val c = ui.col()
    val top = ui.row()
    top.addView(v5.text(name.ifEmpty { r.ean }, 16f, K5.INK, if (look) 700 else 600).oneLine(), ui.lp(w = 0, weight = 1f))
    val answered = r.status != "open" && r.answer.isNotEmpty()
    top.addView(v5.text(when5(if (!answered) r.createdAt else if (r.handledAt > 0) r.handledAt else r.updatedAt), 12.5f, if (look) K5.BLUE else K5.FAINT, 500).oneLine(), ui.lp(w = ui.WRAP, start = 8))
    c.addView(top)
    val asked = r.thread().lastOrNull { it.mine }?.text.orEmpty().ifEmpty { "Chiesto all'ufficio" }
    c.addView(v5.text(if (answered) "Ufficio: ${r.answer}" else asked, 13.5f, if (look) K5.INK else K5.MUT, if (look) 500 else 400).oneLine(), ui.lp(top = 2))
    val (state, color) = when {
        r.status == "cancelled" -> "Annullata dal negozio" to K5.GREY
        r.status == "open" -> ("In attesa" + (r.boxes?.takeIf { it > 0 }?.let { " · $it ${colli(it)}" } ?: "")) to K5.GREY
        r.status == "info" -> "Rispondi all'ufficio" to K5.AMBER
        r.addedToList && r.answerBoxes != null -> "Già in lista: ${r.answerBoxes} ${colli(r.answerBoxes)}" to K5.GREEN
        r.answerKind == "no" -> "Risposta: no" to K5.RED
        r.answerKind == "use" -> "Risposta: usa un altro articolo" to K5.GREY
        else -> "Risposta" to K5.GREY
    }
    c.addView(v5.text(state, 12.5f, color, if (color == K5.GREY) 500 else 600).oneLine(), ui.lp(top = 5))
    row.addView(c, ui.lp(w = 0, weight = 1f, start = 14))
    if (look) row.addView(View(this).apply { background = ui.circle(K5.BLUE) }, ui.fixed(10, 10, 14))
    row.contentDescription = name.ifEmpty { r.ean }
    return ui.tap(row, 0) { openThread(r) }
}

// ---------------------------------------------------------------- a new question
/** «Nuova domanda»: which item? Scan it or search it, then its conversation (an item that can be ordered opens its card). */
internal fun MainActivity.showNewQuestion() {
    val leave = { tab = MainActivity.Tab.REQUESTS; render() }
    val body = ui.col()
    body.addView(v5.text("Su quale articolo?", 14f, K5.MUT, 500), ui.lp(top = 4).apply { marginStart = ui.dp(20) })
    val r = ui.row()
    r.addView(v5.btn("Scansiona", icon = I5.SCAN) { DataWedge.softScan(this); toast("Punta lo scanner sul codice a barre") }, ui.lp(w = 0, h = ui.dp(52), weight = 1f))
    r.addView(v5.btn("Cerca", K5.CARD, I5.SEARCH) {
        showSearchPage(back = { showNewQuestion() }) { ean, _ -> leave(); askAbout(ean) }
    }, ui.lp(w = 0, h = ui.dp(52), weight = 1f, start = 10))
    body.addView(r, v5.grpLp(12))
    body.addView(v5.note("Un articolo che non si può ordinare o che lo scanner non conosce"))
    v5.open(v5.page(v5.hdr("Nuova domanda") { leave() }, body, bottom = 30)) { leave() }
    scanHook = { raw -> leave(); askAbout(raw); true }
}

private fun MainActivity.askAbout(code: String) {
    val v = catalog?.judge(code) ?: Verdict(Kind.UNKNOWN, null, null)
    if (!Requests.eligible(v)) {
        toast("Si può ordinare: ecco la sua scheda")
        tab = MainActivity.Tab.SCAN
        render()
        return openItem(v.item?.ean ?: code)
    }
    val ean = v.item?.ean ?: code
    val seen = RecentSearches(api.recentSearches).list().firstOrNull { it.ean == ean }?.name.orEmpty()
    officeThread(ean, v.item?.name ?: seen.ifEmpty { ean }, v, list.request(ean))
}

// ---------------------------------------------------------------- the conversation
/**
 * One page per item: the messages so far (store on the right, office on the left), quick sentences, the text box
 * (ready to type), boxes and photo next to «Invia». New request / change of an open one / reply to the office's
 * question all go through here. toCard = the item on top opens its card.
 */
internal fun MainActivity.officeThread(target: String, name: String, v: Verdict, r: ProductRequest?, toCard: Boolean = false) {
    val status = r?.status
    val replying = status == "info"
    var boxes = if (status == "open") r?.boxes ?: 0 else 0
    lateinit var d: android.app.Dialog
    val msgs = ui.col()

    // the item
    val item = ui.row()
    item.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    item.addView(v5.photo(target, name, 56))
    val ic = ui.col()
    ic.addView(v5.text(name.ifEmpty { target }, 16f, K5.INK, 600).lines(2))
    ic.addView(v5.mono(target), ui.lp(top = 3))
    val info = catalog?.info(target)
    val stock = listOfNotNull(info?.stock?.let { "In negozio ${n(it)} pz" }, info?.sold30?.let { "venduti 30 gg ${n(it)}" }).joinToString(" · ")
    if (stock.isNotEmpty()) ic.addView(v5.text(stock, 13.5f, K5.MUT, 400).oneLine(), ui.lp(top = 2))
    item.addView(ic, ui.lp(w = 0, weight = 1f, start = 12))
    if (toCard) {
        item.addView(v5.chev(), ui.fixed(18, 18, 12))
        item.contentDescription = "Scheda"
        ui.tap(item, 18) { d.dismiss(); openItem(target) }
    }
    msgs.addView(item, v5.grpLp(4))

    // the conversation so far, a small date over each day
    fun middle(s: String, top: Int, bottom: Int) = msgs.addView(v5.text(s, 12f, K5.FAINT, 600, line = 1.35f).apply { gravity = Gravity.CENTER; setPadding(ui.dp(24), ui.dp(top), ui.dp(24), ui.dp(bottom)) })
    val thread = if (r != null && status != "cancelled") r.thread() else emptyList()
    var last: LocalDate? = null
    val today = LocalDate.now(rome)
    for (m in thread) {
        val day = Instant.ofEpochMilli(m.at).atZone(rome).toLocalDate()
        if (m.at > 0 && day != last) middle(when (day) {
            today -> "Oggi"
            today.minusDays(1) -> "Ieri"
            else -> day.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ITALIAN)).replaceFirstChar { it.uppercase() }
        }, 18, 8)
        last = day
        msgs.addView(bubble5(m), ui.lp(bottom = 10))
    }
    when {
        thread.isEmpty() -> middle("Scrivi cosa ti serve: l'ufficio acquisti ti risponde qui sullo scanner.", 28, 8)
        status == "open" -> middle("L'ufficio non ha ancora risposto", 6, 8)
        replying -> msgs.addView(v5.text("L'ufficio aspetta la tua risposta", 13f, K5.AMBER, 600).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(6), 0, ui.dp(8)) })
    }
    if (r != null && r.addedToList && r.answerBoxes != null)
        msgs.addView(v5.text("Già messo in lista: ${r.answerBoxes} ${colli(r.answerBoxes)}", 13f, K5.GREEN, 600).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(6), 0, ui.dp(8)) })
    // sent already and still open: it can be taken back
    if (status == "open" && r != null) {
        val w = v5.text("Non serve più · ritira la richiesta", 13f, K5.RED, 600).apply { gravity = Gravity.CENTER; setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8)) }
        ui.tap(w, 8) {
            v5.ask("Ritirare la richiesta?", "L'ufficio non la vedrà più.", "Ritira", K5.RED, "No") {
                d.dismiss(); sendRequest({ api.requestAction(r.id, "cancel") }, "Richiesta ritirata")
            }
        }
        msgs.addView(w)
    }

    val sv = ScrollView(this).apply { addView(msgs); isVerticalScrollBarEnabled = false; isFillViewport = true }
    val root = ui.col()
    root.setBackgroundColor(Color.WHITE)
    root.addView(v5.hdr("Ufficio acquisti") { d.dismiss() })
    root.addView(sv, ui.lp(h = 0, weight = 1f))
    sv.post { sv.fullScroll(View.FOCUS_DOWN) }

    val bar = ui.col()
    // chips: boxes (new request / change) and the quick sentences (tap = add to the text)
    val input = v5.edit(if (replying) "La tua risposta" else "Scrivi all'ufficio", "", 15f).apply {
        isSingleLine = false
        maxLines = 4
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        typeface = V5.face(this@officeThread, 500)
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NONE
        setPadding(0, ui.dp(12), 0, ui.dp(12))
    }
    if (!replying) {
        val chips = ui.row()
        fun chip(label: String, onClick: () -> Unit): TextView = v5.text(label, 13.5f, K5.MUT, 600).oneLine().apply {
            gravity = Gravity.CENTER
            background = ui.bg(K5.CARD, 99)
            setPadding(ui.dp(14), 0, ui.dp(14), 0)
            contentDescription = label
            ui.tap(this, 99) { haptic(); onClick() }
            chips.addView(this, LinearLayout.LayoutParams(ui.WRAP, ui.dp(34)).apply { if (chips.childCount > 0) marginStart = ui.dp(8) })
        }
        lateinit var bc: TextView
        fun label() = if (boxes > 0) "$boxes ${colli(boxes)}" else "+ Colli"
        bc = chip(label()) { askBoxes5(boxes) { boxes = it; bc.text = label(); bc.setTextColor(if (it > 0) K5.BLUE else K5.MUT) } }
        if (boxes > 0) bc.setTextColor(K5.BLUE)
        for (ph in Phrases.shown(phraseStore(), catalog?.phrases.orEmpty()))
            chip(ph) { input.setText(Phrases.append(input.text.toString(), ph)); input.setSelection(input.text.length) }
        bar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, ui.lp(bottom = 10))
    }
    val row = ui.row(Gravity.BOTTOM)
    var photo: ByteArray? = null
    val field = ui.row()
    field.background = ui.bg(0xFFF0F2F5.toInt(), 24)
    field.setPadding(ui.dp(18), 0, ui.dp(4), 0)
    field.minimumHeight = ui.dp(48)
    field.addView(input, ui.lp(w = 0, weight = 1f))
    val cam = FrameLayout(this)
    fun drawCam() { cam.removeAllViews(); cam.addView(v5.icon(if (photo == null) I5.CAM else I5.CHECK, 22, if (photo == null) K5.MUT else K5.GREEN, if (photo == null) 1.9f else 2.6f), FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER)) }
    drawCam()
    cam.contentDescription = "Foto"
    onOfficePhoto { b -> if (b != null) { photo = b; drawCam(); toast("Foto pronta: parte con il messaggio") } else toast("Nessuna foto") }
    ui.tap(cam, 22) { shoot() }
    field.addView(cam, ui.fixed(44, 44, 4))
    row.addView(field, ui.lp(w = 0, weight = 1f))
    val send = FrameLayout(this)
    send.background = ui.circle(K5.BLUE)
    send.addView(v5.icon(I5.SEND, 20, Color.WHITE, 2f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
    send.contentDescription = "Invia"
    ui.tap(send, 24, true) {
        val t = input.text.toString().trim()
        if (t.length < 3 && !(replying && photo != null)) { toast(if (replying) "Scrivi la risposta o fai una foto" else "Scrivi cosa ti serve"); return@tap }
        val pic = photo
        hideKeyboard(input)
        d.dismiss()
        if (t.length >= 3) learnPhrases(t)
        if (replying) sendRequest({ api.requestAction(r!!.id, "reply", t, pic) }, "Risposta inviata all'ufficio")
        else sendRequest({ api.askOffice(target, if (v.item != null) name else "", Requests.itemKind(v), "other", boxes, t, pic) }, "Inviata all'ufficio: ${name.take(30)}")
    }
    row.addView(send, ui.fixed(48, 48, 10))
    bar.addView(row)
    root.addView(v5.dock(bar))

    d = android.app.Dialog(this, android.R.style.Theme_Material_Light_NoActionBar)
    d.setContentView(Scale5(this, root))
    d.window?.apply {
        statusBarColor = Color.WHITE
        navigationBarColor = Color.WHITE
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }
    d.setOnDismissListener { onOfficePhoto(null); main.post { focusSink() } }
    d.show()
    input.requestFocus()
}

/** One message: the store's on the right (blue), the office's on the left. */
private fun MainActivity.bubble5(m: RequestMessage): View {
    val wrap = ui.row(if (m.mine) Gravity.END else Gravity.START)
    wrap.setPadding(ui.dp(12), 0, ui.dp(12), 0)
    val b = ui.col()
    val r = ui.dpf(20f)
    val s = ui.dpf(6f)
    b.background = GradientDrawable().apply {
        setColor(if (m.mine) K5.BLUE else Color.WHITE)
        cornerRadii = if (m.mine) floatArrayOf(r, r, r, r, s, s, r, r) else floatArrayOf(r, r, r, r, r, r, s, s)
    }
    b.setPadding(ui.dp(15), ui.dp(11), ui.dp(15), ui.dp(11))
    val t = v5.text(m.text.ifEmpty { if (m.photo) "Foto" else "—" }, 15.5f, if (m.mine) Color.WHITE else if (m.kind == "no") K5.RED else K5.INK, 500, line = 1.35f)
    t.maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt() - ui.dp(30)
    b.addView(t, LinearLayout.LayoutParams(ui.WRAP, ui.WRAP))
    val time = if (m.at > 0) Instant.ofEpochMilli(m.at).atZone(rome).format(DateTimeFormatter.ofPattern("HH:mm")) else ""
    b.addView(v5.text(listOfNotNull(if (m.mine) "Tu" else "Ufficio acquisti", time.ifEmpty { null }, m.boxes?.let { "$it ${colli(it)}" },
        if (m.photo && m.text.isNotEmpty()) "con foto" else null).joinToString(" · "), 11f, if (m.mine) 0xB3FFFFFF.toInt() else K5.FAINT, 500),
        LinearLayout.LayoutParams(ui.WRAP, ui.WRAP).apply { topMargin = ui.dp(4); gravity = if (m.mine) Gravity.END else Gravity.START })
    wrap.addView(b, LinearLayout.LayoutParams(ui.WRAP, ui.WRAP))
    return wrap
}

/** «Colli»: − n + (0 = just asking). */
private fun MainActivity.askBoxes5(now: Int, done: (Int) -> Unit) {
    var n = now
    v5.sheet("Quanti colli ti servirebbero?", "0 = chiedi solo un'informazione · se l'ufficio dice sì, vanno in lista da soli") { b, s ->
        b.addView(v5.wide(now) { n = it }, ui.lp(top = 16))
        b.addView(v5.btn("OK") { s.close(); done(n) }, ui.lp(h = ui.dp(52), top = 16))
    }
}
