package it.casate.scanner

import android.animation.ValueAnimator
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/**
 * «Ordini e arrivi», the store's actions (phase 2, 2026-12-08). Today most suppliers still phone the store:
 *
 *   tap an order → Prenota / Sposta scarico (calendar of the next two months, morning or afternoon with the
 *                  places left, same places as the warehouse board) · Registra arrivo · Annulla prenotazione
 *   «Aggiungi ordine» → an order the program does not know (supplier, order number, note)
 *   Registra arrivo → how it came (all / something missing / refused), the photo of the delivery note (bolla,
 *                  required), DDT or fattura and its number, pallets and boxes, the amount (optional), who
 *                  received (names kept on the server, offered next time). It replaces the paper «registro arrivi».
 */

private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)

/** The white bar at the bottom of a page (rounded top, a shadow). */
private fun MainActivity.arrDock(): LinearLayout {
    val d = ui.col()
    d.background = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.WHITE)
        val r = ui.dpf(24f)
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
    d.elevation = ui.dpf(12f)
    d.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(16))
    return d
}

private fun MainActivity.input(value: String, hint: String, type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS): EditText =
    EditText(this).apply {
        setText(value)
        this.hint = hint
        setSingleLine()
        inputType = type
        textSize = 16f
        setTextColor(C.INK)
        setHintTextColor(C.FAINT)
        background = ui.bg(C.CARD, 14, C.LINE2)
        setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
    }

private fun MainActivity.failText(e: Throwable?): String =
    if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

/** «gio 10/12 · Mattina» chip of a card: green booked, amber to book. */
internal fun MainActivity.bookingChip(o: AOrder): View? {
    if (!o.isOpen) return null
    val b = o.booking
    val r = ui.row()
    r.background = ui.bg(if (b != null) C.GREEN_SOFT else C.AMBER_SOFT, 10)
    r.setPadding(ui.dp(10), ui.dp(6), ui.dp(12), ui.dp(6))
    r.addView(ui.icon(Icons.CALENDAR, if (b != null) C.GREEN_INK else C.AMBER_INK, 16, 2.2f), ui.fixed(16, 16))
    r.addView(ui.text(if (b != null) Arrivals.bookingText(b) else "Scarico da prenotare", 13f, if (b != null) C.GREEN_INK else C.AMBER_INK, ui.bold).oneLine(),
        ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
    return r
}

// ---------------------------------------------------------------- what to do with an order
internal fun MainActivity.arrivalActions(o: AOrder) {
    if (!o.isOpen) return
    val sub = listOfNotNull(o.orderNo?.let { "Ordine $it" }, o.booking?.let { "Scarico " + Arrivals.bookingText(it) } ?: "Scarico da prenotare").joinToString(" · ")
    val opts = mutableListOf(
        // the quick pages of 2026-12-20 (DockScreen.kt): the days at a glance; the camera first, the note read by the scanner
        Opt(if (o.booking != null) "Sposta scarico" else "Prenota scarico", icon = Icons.CALENDAR, tone = C.TEAL, soft = C.TEAL_SOFT) {
            showBookDay(o.supplier, listOf(o) + arrivals?.open.orEmpty().filter { it.id != o.id && o.booking != null && it.booking?.id == o.booking.id })
        },
        Opt("Merce arrivata", icon = Icons.CAMERA, tone = C.GREEN_INK, soft = C.GREEN_SOFT) { showReceive(o, autoCamera = true) },
    )
    if (o.booking != null) opts += Opt("Annulla prenotazione", icon = Icons.CLOSE, tone = C.RED_INK, soft = C.RED_SOFT, danger = true) {
        ui.ask("Annullare la prenotazione?", "${o.supplier} · " + Arrivals.bookingText(o.booking), "Annulla prenotazione", C.RED, Icons.CLOSE, "Indietro") {
            io.execute {
                val r = runCatching { api.cancelArrivalBooking(o.id) }
                main.post {
                    if (r.isSuccess) { toast("Prenotazione annullata"); loadArrivals(force = true) }
                    else ui.notice("Non annullata", failText(r.exceptionOrNull()))
                }
            }
        }
    }
    ui.choose(o.supplier, sub, null, opts)
}

// ---------------------------------------------------------------- add an order the program does not know
internal fun MainActivity.addArrivalOrder() {
    val c = ui.col()
    val sup = input("", "Fornitore", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
    val no = input("", "Numero ordine (facoltativo)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
    val note = input("", "Nota (facoltativa)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    // the full list in a drop-down under the field (2026-12-26: «SAI» → SAIS…)
    c.addView(dropField(sup, Icons.TRUCK, rows = { q -> supplierRows(arrivals?.suppliers.orEmpty(), q) }))
    c.addView(no, ui.lp(top = 10))
    c.addView(note, ui.lp(top = 10))
    ui.form("Aggiungi ordine", "Un ordine che non è in elenco (al telefono, consegna non prevista)", null, c, "Aggiungi", C.TEAL, Icons.PLUS, keyboard = true) {
        val s = sup.text.toString().trim()
        if (s.length < 2) { toast("Scrivi il fornitore"); return@form false }
        io.execute {
            val r = runCatching { api.addManualOrder(s, no.text.toString(), note.text.toString()) }
            main.post {
                if (r.isSuccess) { toast("$s aggiunto: ora puoi prenotare lo scarico"); loadArrivals(force = true) }
                else ui.notice("Non aggiunto", failText(r.exceptionOrNull()))
            }
        }
        true
    }
    main.postDelayed({ sup.requestFocus() }, 250)
}

// ---------------------------------------------------------------- register a delivery
private val REFUSE = listOf("damaged" to "Imballo danneggiato", "wrong_goods" to "Merce sbagliata", "wrong_qty" to "Quantità sbagliata",
    "no_ddt" to "Senza DDT", "other" to "Altro motivo")

internal fun MainActivity.showRegisterArrival(o: AOrder) {
    val key = UUID.randomUUID().toString()
    var result = "full"
    var photo: ByteArray? = null
    var docType = "ddt"
    var pallets = 0
    var colli = if (o.boxes in 1..500) o.boxes else 0
    var receiver = ""
    var reason = ""
    // leaving after something was filled in asks first (2026-12-12): set once the fields exist
    var filled: () -> Boolean = { false }
    fun leave() {
        if (!filled()) return render()
        ui.ask("Uscire senza registrare?", "Quello che hai inserito (foto, numeri, note) si perde.", "Esci", C.RED, cancel = "Resta") { render() }
    }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("Registra arrivo", o.supplier + (o.booking?.let { " · " + Arrivals.bookingText(it) } ?: ""), C.MUTED) { leave() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))

    // 1 · how it came
    body.addView(ui.caption("Com'è arrivato?"), ui.lp(top = 8))
    val goods = ui.col()
    val refused = ui.col()
    val noteField = input("", "Nota (facoltativa)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    body.addView(ui.seg(listOf("Tutto" to Icons.CHECK, "Manca qualcosa" to Icons.ALERT, "Respinto" to Icons.BAN), 0, C.TEAL) { k ->
        result = listOf("full", "partial", "refused")[k]
        goods.visibility = if (result == "refused") View.GONE else View.VISIBLE
        refused.visibility = if (result == "refused") View.VISIBLE else View.GONE
        noteField.hint = when { result == "partial" -> "Cosa manca? (obbligatorio)"; result == "refused" -> "Nota"; else -> "Nota (facoltativa)" }
    }, ui.lp(top = 8))

    // 2 · the delivery note
    body.addView(ui.caption("Bolla"), ui.lp(top = 18))
    val shot = FrameLayout(this)
    shot.background = ui.dashed(C.LINE2, C.CARD, 20)
    shot.minimumHeight = ui.dp(150)
    val empty = ui.col()
    empty.gravity = Gravity.CENTER
    empty.addView(ui.iconBadge(Icons.CAMERA, C.TEAL_SOFT, C.TEAL, 56, 28, 2.2f), ui.fixed(56, 56))
    empty.addView(ui.text("Fotografa la bolla", 16f, C.INK, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8))
    empty.addView(ui.text("Obbligatoria: l'ufficio acquisti la vede", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
    val preview = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; clipToOutline = true; background = ui.bg(C.CARD, 20) }
    val again = ui.chip("Rifai la foto", C.INK, C.CARD, 12f).apply { visibility = View.GONE; elevation = ui.dpf(3f) }
    shot.addView(empty, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(150)))
    shot.addView(preview, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(190)))
    shot.addView(again, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ui.dp(10), ui.dp(10)) })
    ui.tap(shot, 20) {
        onPhoto = { b ->
            if (b != null) {
                photo = b
                BitmapFactory.decodeByteArray(b, 0, b.size)?.let { preview.setImageBitmap(it) }
                preview.visibility = View.VISIBLE
                again.visibility = View.VISIBLE
                empty.visibility = View.GONE
                shot.background = ui.bg(C.CARD, 20, C.GREEN, 2)
                preview.alpha = 0f
                preview.animate().alpha(1f).setDuration(220).start()
            }
        }
        if (!Photos.take(this, 1600, 900_000)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
    }
    body.addView(shot, ui.lp(top = 8))
    val docRow = ui.row()
    val num = input("", "Numero", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
    docRow.addView(ui.seg(listOf("DDT" to null, "Fattura" to null), 0, C.TEAL) { k -> docType = if (k == 0) "ddt" else "fattura" }, ui.lp(w = ui.dp(190)))
    docRow.addView(num, ui.lp(w = 0, weight = 1f, start = 10))
    body.addView(docRow, ui.lp(top = 10))

    // 3 · what came (pallets above boxes) and the amount
    goods.addView(ui.caption("Cosa è arrivato"), ui.lp(top = 18))
    val card = ui.card(20)
    card.setPadding(ui.dp(16), ui.dp(6), ui.dp(12), ui.dp(6))
    fun line(label: String, sub: String, get: () -> Int, set: (Int) -> Unit, ask: String): View {
        val r = ui.row()
        r.minimumHeight = ui.dp(64)
        val w = ui.col()
        w.addView(ui.text(label, 16f, C.INK, ui.bold).oneLine())
        w.addView(ui.text(sub, 12f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(w, ui.lp(w = 0, weight = 1f))
        r.addView(Stepper(ui, get, set, 0, 44, 24f, ask, onChange = {}, onDone = {}, pill = true).view, ui.lp(w = ui.dp(170)))
        return r
    }
    card.addView(line("Bancali", "Pedane", { pallets }, { pallets = it }, "Quanti bancali?"))
    card.addView(ui.divider())
    card.addView(line("Colli", if (o.boxes > 0) "Ordinati ${o.boxes}" else "Scatole", { colli }, { colli = it }, "Quanti colli?"))
    goods.addView(card, ui.lp(top = 8))
    val amount = input("", "Importo € (facoltativo)", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
    goods.addView(amount, ui.lp(top = 10))
    body.addView(goods)

    // refused: why
    refused.visibility = View.GONE
    refused.addView(ui.caption("Perché è respinto?", C.RED_INK), ui.lp(top = 18))
    val why = FlowLayout(this, ui.dp(8), ui.dp(8))
    fun paintWhy() {
        why.removeAllViews()
        for ((k, label) in REFUSE) why.addView(ui.choice(label, reason == k, C.RED) { reason = k; paintWhy() })
    }
    paintWhy()
    refused.addView(why, ui.lp(top = 8))
    body.addView(refused)

    // 4 · who received
    body.addView(ui.caption("Ricevuto da"), ui.lp(top = 18))
    val names = arrivals?.receivers.orEmpty()
    val other = input("", "Nome e cognome")
    other.visibility = if (names.isEmpty()) View.VISIBLE else View.GONE
    val who = FlowLayout(this, ui.dp(8), ui.dp(8))
    var typing = names.isEmpty()
    fun paintWho() {
        who.removeAllViews()
        for (n in names) who.addView(ui.choice(n, !typing && receiver == n, C.TEAL) { typing = false; receiver = n; other.visibility = View.GONE; paintWho() })
        if (names.isNotEmpty()) who.addView(ui.choice("+ Altro nome", typing, C.TEAL) {
            typing = true; receiver = ""; other.visibility = View.VISIBLE; other.requestFocus(); paintWho()
        })
    }
    paintWho()
    if (names.isNotEmpty()) body.addView(who, ui.lp(top = 8))
    body.addView(other, ui.lp(top = 10))
    body.addView(noteField, ui.lp(top = 14))

    val scroll = ScrollView(this).apply { addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    val dock = arrDock()
    dock.addView(ui.primary("Conferma arrivo", C.TEAL, true, Icons.CHECK) {
        val name = (if (typing) other.text.toString() else receiver).trim()
        val amt = amount.text.toString().replace(",", ".").trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        val note = noteField.text.toString().trim()
        val miss = when {
            result != "refused" && photo == null -> "Fotografa la bolla"
            result != "refused" && pallets + colli == 0 -> "Quanti bancali o colli sono arrivati?"
            amount.text.isNotBlank() && amt == null -> "Controlla l'importo"
            result == "partial" && note.isEmpty() -> "Scrivi cosa manca"
            result == "refused" && reason.isEmpty() -> "Scegli perché è respinto"
            result == "refused" && reason == "other" && note.isEmpty() -> "Scrivi il motivo"
            name.length < 2 -> "Scegli chi ha ricevuto la merce"
            else -> null
        }
        if (miss != null) return@primary toast(miss)
        val what = listOfNotNull(pallets.takeIf { it > 0 }?.let { "$it " + if (it == 1) "bancale" else "bancali" }, colli.takeIf { it > 0 }?.let { "$it ${colli(it)}" }).joinToString(" e ")
        val text = when (result) {
            "full" -> "Arrivato tutto: $what, ricevuto da $name."
            "partial" -> "Arrivato in parte: $what. Manca: $note"
            else -> "Respinto: " + (REFUSE.firstOrNull { it.first == reason }?.second ?: "") + ". L'ufficio acquisti chiederà una nuova consegna."
        }
        ui.ask("Confermi?", "$text\nDopo la conferma non si modifica.", "Conferma", if (result == "refused") C.RED else C.TEAL, Icons.CHECK, "Indietro") {
            val b = JSONObject().put("key", key).put("result", result).put("receiver", name).put("docType", docType)
                .put("pallets", if (result == "refused") 0 else pallets).put("colli", if (result == "refused") 0 else colli)
            if (num.text.isNotBlank()) b.put("ddt", num.text.toString().trim())
            if (amt != null && result != "refused") b.put("amount", amt)
            if (result == "refused") b.put("reason", reason)
            if (note.isNotEmpty()) b.put("note", note)
            val wait = ui.busy("Registrazione…")
            io.execute {
                val r = runCatching { api.registerArrival(o.id, b, photo) }
                main.post {
                    wait.close()
                    val e = r.exceptionOrNull()
                    when {
                        e == null -> {
                            beep(Kind.ORDER)
                            toast("${o.supplier}: registrato")
                            arrivalsAt = 0
                            loadArrivals(force = true)
                            render()
                        }
                        e is ApiError && e.status == 401 -> unpaired()
                        else -> ui.notice("Non registrato", failText(e) + if (e !is ApiError) "\nRiprova: non verrà registrato due volte." else "")
                    }
                }
            }
        }
    })
    root.addView(dock)
    filled = {
        photo != null || result != "full" || pallets > 0 || reason.isNotEmpty() ||
            listOf(noteField, num, amount).any { it.text.isNotBlank() }
    }
    showFull(root, dark = false) { leave() }
}

/** Test hook: the registration page of the first open order. */
internal fun MainActivity.registerTest(o: AOrder) = showRegisterArrival(o)
