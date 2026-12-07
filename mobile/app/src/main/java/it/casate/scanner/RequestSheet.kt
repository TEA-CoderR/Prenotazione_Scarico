package it.casate.scanner

import android.app.AlertDialog
import android.app.Dialog
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.text.InputType
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.TextView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/*
 * «Chiedi all'ufficio»: instead of phoning, the store asks the purchasing office about an item it cannot
 * order (unknown barcode, out of the Griglia, no wholesaler this week). The office answers from the
 * purchasing program; the answer shows on the item's card and in «Da fare».
 */

/** The state of the store's request on the item's card (or nothing if there is none). */
internal fun MainActivity.requestBlock(body: LinearLayout, target: String) {
    val r = list.request(target) ?: return
    if (r.status == "cancelled") return
    val (fg, fill, line, icon) = when (Requests.tone(r)) {
        0 -> Quad(C.GREEN_INK, C.GREEN_SOFT, C.GREEN_SOFT, Icons.CHECK)
        1 -> Quad(C.AMBER_INK, C.AMBER_SOFT, C.AMBER_LINE, if (r.status == "info") Icons.INFO else Icons.SWAP)
        3 -> Quad(C.RED_INK, C.RED_BG, 0xFFF7C6C0.toInt(), Icons.BAN)
        else -> Quad(C.BLUE_INK, C.BLUE_SOFT, 0xFFC6D5FF.toInt(), Icons.CLOCK)
    }
    val c = ui.col(16)
    c.background = ui.bg(fill, 16, line)
    val head = ui.row()
    head.addView(ui.icon(icon, fg, 18, 2.2f))
    head.addView(ui.text(Requests.title(r), 14f, fg, ui.bold).lines(2), ui.lp(w = 0, weight = 1f, start = 8))
    head.addView(ui.text(shortDay(if (r.handledAt > 0 && r.status != "open") r.handledAt else r.updatedAt), 11f, fg))
    c.addView(head)
    val last = r.thread().lastOrNull()
    if (last != null && last.text.isNotEmpty())
        c.addView(ui.text((if (last.mine) "Tu: " else "Ufficio: ") + last.text, 13f, C.INK).lines(3), ui.lp(top = 6))
    val n = r.thread().size
    c.addView(ui.text(if (n > 1) "Apri la conversazione · $n messaggi ›" else "Apri la conversazione ›", 12f, fg, ui.bold), ui.lp(top = 6))
    if (r.addedToList && r.answerBoxes != null) {
        c.addView(ui.text("Già messo in lista: ${r.answerBoxes} ${colli(r.answerBoxes)}", 12f, C.GREEN_INK, ui.bold), ui.lp(top = 4))
    }
    if (r.status == "answered" && r.answerKind == "use" && r.answerEan.isNotEmpty()) {
        val b = ui.outline("Apri " + r.answerName.ifEmpty { r.answerEan }.take(28), C.AMBER_INK, C.AMBER) { openItem(r.answerEan) }
        c.addView(b, ui.lp(top = 10, w = LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    ui.tap(c, 16) { officeThread(target, r.name.ifEmpty { target }, catalog?.judge(target) ?: Verdict(Kind.UNKNOWN, null, null), r) }
    body.addView(c, ui.lp(top = 12))
    if (r.unseen) markRequestSeen(r)
}

private data class Quad(val a: Int, val b: Int, val c: Int, val d: Icons.Spec)

internal fun MainActivity.markRequestSeen(r: ProductRequest) {
    io.execute {
        val ok = runCatching { api.requestAction(r.id, "seen") }.isSuccess
        if (ok) runCatching { api.fetchList() }.getOrNull()?.let { v -> main.post { list.applied(v, emptyList()); if (!sheet.isOpen && !fullScreen) render() } }
    }
}

/** The main button on the card of an item the store cannot order: ask, change the request or reply. */
internal fun MainActivity.requestButton(target: String, name: String, v: Verdict): View? {
    if (!Requests.eligible(v)) return null
    val r = list.request(target)
    return when (r?.status) {
        "info" -> ui.primary("Rispondi all'ufficio", C.AMBER, true, Icons.SEND) { replyOffice(r, name) }
        "open" -> null
        else -> ui.primary(if (r == null) "Chiedi all'ufficio" else "Chiedi di nuovo", C.BLUE, true, Icons.SEND) {
            askOffice(target, name, v, null)
        }
    }
}

/** Secondary button: change an open request. */
internal fun MainActivity.requestEdit(target: String, name: String, v: Verdict): View? {
    val r = list.request(target)?.takeIf { it.status == "open" && Requests.eligible(v) } ?: return null
    return ui.outline("Scrivi all'ufficio", C.BLUE_INK, 0xFFC6D5FF.toInt()) { askOffice(target, name, v, r) }
}

private fun MainActivity.bottomDialog(box: LinearLayout): Dialog {
    val d = Dialog(this)
    d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    box.background = ui.bg(C.CARD, 24)
    d.setContentView(ScrollView(this).apply { addView(box) })
    d.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM)
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        attributes = attributes.apply { y = ui.dp(8) }
        decorView.setPadding(ui.dp(8), 0, ui.dp(8), 0)
        setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    return d
}

private var onShoot: ((ByteArray?) -> Unit)? = null

private fun MainActivity.shoot() {
    val cb = onShoot
    onPhoto = { b -> cb?.invoke(b) }
    if (!Photos.take(this)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
}

/** Asking the office = the conversation of this item (new or going on). */
internal fun MainActivity.askOffice(target: String, name: String, v: Verdict, old: ProductRequest?) = officeThread(target, name, v, old)

/** The office asked something: same conversation, the answer goes as a reply. */
internal fun MainActivity.replyOffice(r: ProductRequest, name: String) =
    officeThread(r.ean, name, catalog?.judge(r.ean) ?: Verdict(Kind.UNKNOWN, null, null), r)

/** From «Richieste all'ufficio»: straight into the conversation; its top (the item) opens the item's card. */
internal fun MainActivity.openThread(r: ProductRequest) {
    officeThread(r.ean, r.name.ifEmpty { r.ean }, catalog?.judge(r.ean) ?: Verdict(Kind.UNKNOWN, null, null), r, toCard = true)
    if (r.unseen) markRequestSeen(r)
}

/** The quick sentences of this scanner (learned from what it sends). */
private fun MainActivity.phraseStore(): Map<String, Int> = runCatching {
    val o = org.json.JSONObject(api.phrases.ifEmpty { "{}" })
    o.keys().asSequence().associateWith { o.optInt(it) }
}.getOrDefault(emptyMap())

private fun MainActivity.learnPhrases(text: String) {
    api.phrases = org.json.JSONObject(Phrases.learn(phraseStore(), text) as Map<*, *>).toString()
}

/**
 * One window per item: the messages so far (store on the right, office on the left), quick sentences,
 * the text box (ready to type), boxes and photo next to «Invia». New request / change of an open one /
 * reply to the office's question all go through here.
 */
private fun MainActivity.officeThread(target: String, name: String, v: Verdict, r: ProductRequest?, toCard: Boolean = false) {
    val status = r?.status
    val replying = status == "info"
    val going = status == "open" || replying
    var boxes = if (status == "open") r?.boxes ?: 0 else 0
    val open = r == null || status == "cancelled" || going || status == "answered"
    // full screen (design «Chat»): head · the conversation · quick sentences + photo / text / send at the bottom
    lateinit var d: android.app.Dialog
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)

    val head = ui.row()
    head.setBackgroundColor(Color.WHITE)
    head.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    head.addView(roundBack { d.dismiss() })
    val item = ui.row()
    item.addView(ui.photo(target, name, 42, C.MUTED))
    val hc = ui.col()
    hc.addView(ui.text(name.ifEmpty { target }, 15f, C.INK, ui.bold).oneLine())
    val st = when {
        r == null || status == "cancelled" -> "Chiedi all'ufficio acquisti" to C.MUTED
        replying -> "L'ufficio ti ha chiesto qualcosa" to C.AMBER_INK
        status == "open" -> "In attesa di risposta" to C.BLUE_INK
        else -> Requests.title(r) to requestFg(r)
    }
    hc.addView(ui.text(st.first, 12f, st.second, ui.bold).oneLine(), ui.lp(top = 2))
    item.addView(hc, ui.lp(w = 0, weight = 1f, start = 10))
    if (toCard) {
        // the item opens its card: SCONOSCIUTO, SOSTITUITO…
        item.addView(ui.text("Scheda", 12f, C.BLUE, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
        item.addView(ui.icon(Icons.NEXT, C.BLUE, 14, 2.4f), LinearLayout.LayoutParams(ui.dp(14), ui.dp(14)).apply { marginStart = ui.dp(2) })
        ui.tap(item, 12) { d.dismiss(); openItem(target) }
    }
    head.addView(item, ui.lp(w = 0, weight = 1f, start = 10))
    root.addView(head)
    root.addView(ui.divider())

    // the conversation so far
    val thread = if (r != null && status != "cancelled") r.thread() else emptyList()
    val msgs = ui.col()
    msgs.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(8))
    val ctx = if (r == null || status == "cancelled") "Nuova richiesta" else "Richiesta"
    msgs.addView(ui.text(ctx, 12f, C.MUTED, ui.medium).apply {
        background = ui.bg(0xFFE6E8EE.toInt(), 999); setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
        gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(6)
    })
    for (m in thread) msgs.addView(bubble(m))
    if (thread.isEmpty()) msgs.addView(ui.text("Scrivi cosa ti serve: l'ufficio acquisti ti risponde qui sullo scanner.", 13f, C.MUTED).apply {
        gravity = Gravity.CENTER; setPadding(ui.dp(20), ui.dp(16), ui.dp(20), 0)
    })
    val sv = ScrollView(this).apply { addView(msgs); isVerticalScrollBarEnabled = false; isFillViewport = true }
    root.addView(sv, ui.lp(h = 0, weight = 1f))
    sv.post { sv.fullScroll(View.FOCUS_DOWN) }

    var note: EditText? = null
    if (open) {
        val bar = ui.col()
        bar.setBackgroundColor(Color.WHITE)
        bar.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12))
        val input = EditText(this).apply {
            textSize = 15f
            maxLines = 4
            hint = if (replying) "La tua risposta" else "Scrivi all'ufficio"
            setHintTextColor(C.FAINT)
            setTextColor(C.INK)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            background = ui.bg(C.CARD, 22, 0xFFD5DBE6.toInt())
            setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
            minHeight = ui.dp(44)
        }
        note = input
        // chips: boxes (new request / change) and the quick sentences (tap = add to the text)
        val chips = ui.row()
        fun chip(label: String, fg: Int, fill: Int, line: Int, onClick: () -> Unit): TextView {
            val c = ui.text(label, 13f, fg, ui.bold).apply {
                background = ui.bg(fill, 999, line); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)); maxLines = 1
            }
            ui.tap(c, 999) { c.haptic(); onClick() }
            chips.addView(c, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = if (chips.childCount == 0) 0 else 8))
            return c
        }
        if (!replying) {
            lateinit var bc: TextView
            fun boxLabel() = if (boxes > 0) "▣ $boxes ${colli(boxes)}" else "▣ Colli"
            bc = chip(boxLabel(), C.INK, C.CARD, C.LINE2) { askBoxes(boxes) { boxes = it; bc.text = boxLabel() } }
            for (ph in Phrases.shown(phraseStore(), catalog?.phrases.orEmpty()))
                chip(ph, 0xFF1E3FCC.toInt(), 0xFFF3F6FF.toInt(), 0xFFC9D5FF.toInt()) {
                    input.setText(Phrases.append(input.text.toString(), ph)); input.setSelection(input.text.length)
                }
        }
        if (chips.childCount > 0) bar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, ui.lp(bottom = 10))
        val row = ui.row()
        var photo: ByteArray? = null
        val cam = android.widget.FrameLayout(this)
        cam.background = ui.circle(Color.WHITE).apply { setStroke(ui.dp(1), 0xFFD5DBE6.toInt()) }
        val camIcon = ui.icon(Icons.CAMERA, C.INK, 20, 2f)
        cam.addView(camIcon, android.widget.FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        cam.contentDescription = "Foto"
        onShoot = { b ->
            if (b != null) { photo = b; cam.background = ui.circle(C.GREEN_SOFT).apply { setStroke(ui.dp(2), C.GREEN) }; toast("Foto pronta: parte con il messaggio") }
            else toast("Nessuna foto")
        }
        ui.tap(cam, 22) { shoot() }
        row.addView(cam, ui.fixed(44, 44))
        row.addView(input, ui.lp(w = 0, weight = 1f, start = 8))
        val send = android.widget.FrameLayout(this)
        send.background = ui.circle(C.BLUE)
        send.addView(ui.icon(Icons.SEND, Color.WHITE, 20, 2.2f), android.widget.FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        send.contentDescription = "Invia"
        ui.tap(send, 22, true) {
            val t = input.text.toString().trim()
            if (t.length < 3 && !(replying && photo != null)) { toast(if (replying) "Scrivi la risposta o fai una foto" else "Scrivi cosa ti serve"); return@tap }
            val pic = photo
            hideKeyboard(input)
            d.dismiss()
            if (t.length >= 3) learnPhrases(t)
            if (replying) sendRequest({ api.requestAction(r!!.id, "reply", t, pic) }, "Risposta inviata all'ufficio")
            else sendRequest({ api.askOffice(target, if (v.item != null) name else "", Requests.itemKind(v), "other", boxes, t, pic) },
                "Inviata all'ufficio: ${name.take(30)}")
        }
        row.addView(send, ui.fixed(44, 44, 8))
        bar.addView(row)
        if (status == "open" && r != null) {
            val w = ui.text("Non serve più · ritira la richiesta", 13f, C.RED_INK, ui.medium).apply { gravity = Gravity.CENTER; setPadding(0, ui.dp(10), 0, ui.dp(2)) }
            ui.tap(w, 8) {
                AlertDialog.Builder(this).setTitle("Ritirare la richiesta?").setMessage("L'ufficio non la vedrà più.")
                    .setPositiveButton("Ritira") { _, _ -> d.dismiss(); sendRequest({ api.requestAction(r.id, "cancel") }, "Richiesta ritirata") }
                    .setNegativeButton("No", null).show()
            }
            bar.addView(w, ui.lp(top = 4))
        }
        root.addView(View(this).apply { setBackgroundColor(0xFFE6E8EE.toInt()) }, ui.lp(h = 1))
        root.addView(bar)
    }

    d = android.app.Dialog(this, android.R.style.Theme_Material_Light_NoActionBar)
    d.setContentView(root)
    d.window?.apply {
        statusBarColor = Color.WHITE
        navigationBarColor = Color.WHITE
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            (if (open) android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else 0))
    }
    d.setOnDismissListener { onShoot = null; main.post { focusSink() } }
    d.show()
    note?.requestFocus()
}

private fun requestFg(r: ProductRequest) = when (Requests.tone(r)) { 0 -> C.GREEN_INK; 1 -> C.AMBER_INK; 3 -> C.RED_INK; else -> C.BLUE_INK }

/** One message: the store's on the right (blue), the office's on the left (white, green / red when it decides). */
private fun MainActivity.bubble(m: RequestMessage): View {
    val wrap = ui.row(if (m.mine) Gravity.END else Gravity.START)
    val b = ui.col()
    val (fill, fg, line) = when {
        m.mine -> Triple(C.BLUE, Color.WHITE, 0)
        m.kind in setOf("use", "griglia", "once") -> Triple(C.GREEN_SOFT, C.INK, 0)
        m.kind == "no" -> Triple(C.RED_BG, C.INK, 0)
        m.kind == "info" -> Triple(C.AMBER_SOFT, C.INK, 0)
        else -> Triple(C.CARD, C.INK, C.LINE)
    }
    b.background = ui.bg(fill, 16, line)
    b.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8))
    val text = m.text.ifEmpty { if (m.photo) "📷 Foto" else "—" }
    b.addView(ui.text(text, 14f, fg))
    val meta = listOfNotNull(if (m.mine) "Tu" else "Ufficio acquisti", dayTime(m.at),
        m.boxes?.let { "$it ${colli(it)}" }, if (m.photo && m.text.isNotEmpty()) "📷" else null).joinToString(" · ")
    b.addView(ui.text(meta, 11f, if (m.mine) 0xCCFFFFFF.toInt() else C.MUTED), ui.lp(top = 3))
    val w = (resources.displayMetrics.widthPixels * 0.78).toInt()
    b.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    b.minimumWidth = 0
    (b.getChildAt(0) as TextView).maxWidth = w - ui.dp(24)
    wrap.addView(b)
    wrap.setPadding(0, ui.dp(4), 0, ui.dp(4))
    return wrap
}

/** «Colli»: small window with − n + (0 = just asking). */
private fun MainActivity.askBoxes(now: Int, done: (Int) -> Unit) {
    var n = now
    val c = ui.col(20)
    c.addView(ui.text("Quanti colli ti servirebbero?", 17f, C.INK, ui.bold))
    c.addView(ui.text("0 = chiedi solo un'informazione · se l'ufficio dice sì, vanno in lista da soli", 12f, C.MUTED).lines(3), ui.lp(top = 4))
    c.addView(Stepper(ui, { n }, { n = it }, 0, 52, 30f, "Quanti colli?", onChange = {}, onDone = {}).view, ui.lp(top = 14))
    AlertDialog.Builder(this).setView(c).setPositiveButton("OK") { _, _ -> done(n) }.setNegativeButton("Annulla", null).show()
}

/** Sends, then reloads the list (the requests come with it) and redraws the card. */
private fun MainActivity.sendRequest(call: () -> ProductRequest, ok: String) {
    toast("Invio…")
    io.execute {
        val res = runCatching { call(); api.fetchList() }
        main.post {
            val e = res.exceptionOrNull()
            when {
                e == null -> {
                    list.applied(res.getOrThrow(), emptyList())
                    beep(Kind.ORDER)
                    if (sheet.isOpen && pending != null) showItem() else render()
                    toast(ok)
                }
                e is ApiError && e.status == 401 -> unpaired()
                else -> AlertDialog.Builder(this).setTitle("Non inviata")
                    .setMessage(if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }
}
