package it.casate.scanner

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
internal fun MainActivity.requestButton(target: String, name: String, v: Verdict, label: String? = null): View? {
    if (!Requests.eligible(v)) return null
    val r = list.request(target)
    return when (r?.status) {
        "info" -> ui.primary("Rispondi all'ufficio", C.AMBER, true, Icons.SEND) { replyOffice(r, name) }
        "open" -> null
        else -> ui.primary(if (r == null) label ?: "Chiedi all'ufficio" else "Chiedi di nuovo", C.BLUE, true, Icons.SEND) {
            askOffice(target, name, v, null)
        }
    }
}

/** Secondary button: change an open request. */
internal fun MainActivity.requestEdit(target: String, name: String, v: Verdict): View? {
    val r = list.request(target)?.takeIf { it.status == "open" && Requests.eligible(v) } ?: return null
    return ui.outline("Scrivi all'ufficio", C.BLUE_INK, 0xFFC6D5FF.toInt()) { askOffice(target, name, v, r) }
}

private var onShoot: ((ByteArray?) -> Unit)? = null

/** Who gets the photo taken from the conversation (null = nobody any more). */
internal fun onOfficePhoto(f: ((ByteArray?) -> Unit)?) { onShoot = f }

internal fun MainActivity.shoot() {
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
internal fun MainActivity.phraseStore(): Map<String, Int> = runCatching {
    val o = org.json.JSONObject(api.phrases.ifEmpty { "{}" })
    o.keys().asSequence().associateWith { o.optInt(it) }
}.getOrDefault(emptyMap())

internal fun MainActivity.learnPhrases(text: String) {
    api.phrases = org.json.JSONObject(Phrases.learn(phraseStore(), text) as Map<*, *>).toString()
}

/** Sends, then reloads the list (the requests come with it) and redraws the card. */
internal fun MainActivity.sendRequest(call: () -> ProductRequest, ok: String) {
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
                else -> v5.notice("Non inviata", if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi.")
            }
        }
    }
}
