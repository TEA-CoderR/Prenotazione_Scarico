package it.casate.scanner

import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * «Merce arrivata» on ONE page that fits the screen (2026-12-29, the user: «确认收货的页面都放在一个页面上做»): the photo of the
 * note, DDT / Fattura and its number (always typed by hand), Tutto / Manca qualcosa / Respinta, colli and bancali from 0,
 * who received, the amount, a note. A last question from the bottom, then «Registrato».
 * The note must be readable (Ocr + Dock.read); after [Dock.TRIES_FOR_SITE] bad photos the delivery is registered on the site.
 */

private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
private val MATCH = FrameLayout.LayoutParams.MATCH_PARENT

/** One photo of the note and what the scanner read on it. */
private class NotePage(val jpeg: ByteArray, val read: BollaRead) { val picture by lazy { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = 2 }) } }

internal fun MainActivity.showReceive(o: AOrder, camera: Boolean = true, back: () -> Unit) {
    val av = arrivals
    val key = UUID.randomUUID().toString()          // the same delivery sent twice is registered once
    val pages = mutableListOf<NotePage>()
    var bad: BollaRead? = null
    var tries = 0
    var checking = false
    var docType = "ddt"
    var result = "full"
    var reason = ""
    var who = ""

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
    lateinit var paint: () -> Unit
    lateinit var paintPhoto: () -> Unit

    // ---- the fields
    val num = box("Numero", CAPS, 19f, name = "Numero della bolla")
    val lack = box("Cosa manca?", TEXT)
    val note = box("Nota (facoltativa)", TEXT)
    val amount = box("facoltativo", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, 16f, name = "Importo in euro").apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,")
        setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        filters = arrayOf(android.text.InputFilter.LengthFilter(12))
    }
    num.typeface = ui.bold
    val colli = QtyBox(this, "Colli", if (o.boxes > 0) (if (o.boxes == 1) "1 ordinato" else "${o.boxes} ordinati") else "", 5000, 0) { paint() }
    val pallets = QtyBox(this, "Bancali", "", 60, 0) { paint() }
    for (f in listOf(num, lack, note, amount)) onText(f) { paint() }
    fun now() = Orders.Receipt(result, pages.isNotEmpty(), num.text.toString(), colli.value, who, lack.text.toString(), reason, note.text.toString(), amount.text.toString())

    fun leave() {
        leaveFields()
        if (pages.isEmpty() && num.text.isBlank() && colli.value == 0 && pallets.value == 0 && lack.text.isBlank() && note.text.isBlank()) return back()
        ui.ask("Uscire senza registrare?", "La foto e quello che hai scritto si perdono.", "Esci", C.RED, cancel = "Resta") { back() }
    }
    body.addView(pageHead(Orders.name(o.supplier), { leave() }, logo(o.supplier, 68, 46), Orders.line(o, av)))

    // ---- the note
    val doc = block()
    val shot = FrameLayout(this)
    doc.addView(shot, LinearLayout.LayoutParams(MATCH, ui.dp(106)))
    val dr = ui.row()
    dr.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
    dr.addView(PillSeg(this, listOf("DDT", "Fattura"), listOf(1f, 1f), listOf(C.INK, C.INK), 0) { docType = if (it == 0) "ddt" else "fattura" }, ui.lp(w = ui.dp(164)))
    dr.addView(num, LinearLayout.LayoutParams(0, ui.dp(48), 1f).apply { marginStart = ui.dp(10) })
    doc.addView(dr)
    body.addView(doc, ui.lp(top = 12))

    // ---- how it came
    val partLack = ui.col().apply { addView(lack, ui.lp(h = ui.dp(48), top = 12)); visibility = View.GONE }
    val whyBox = DropBox(this, "Perché", up = false, { Orders.REASONS.map { it.second } }) { i, _ -> reason = Orders.REASONS[i].first; note.hint = if (reason == "other") "Scrivi il motivo" else "Nota (facoltativa)"; paint() }
    val partWhy = ui.col().apply { addView(label("Perché?"), ui.lp(top = 12)); addView(whyBox.view, ui.lp(h = ui.dp(48), top = 6)); visibility = View.GONE }
    val partQty = ui.col().apply { addView(qtyPair(colli, pallets), ui.lp(top = 12)) }
    val partNote = ui.col().apply { addView(note, ui.lp(h = ui.dp(48), top = 12)) }
    val money = ui.col().apply { addView(label("Importo €")); addView(amount, ui.lp(h = ui.dp(48), top = 6)); setPadding(ui.dp(10), 0, 0, 0) }
    val moneyWide = ui.dp(152)
    val kinds = PillSeg(this, listOf("Tutto", "Manca qualcosa", "Respinta"), listOf(87.7f, 131.6f, 96.7f), listOf(C.GREEN_INK, C.AMBER_INK, C.RED_INK), 0) { k ->
        leaveFields()
        result = listOf("full", "partial", "refused")[k]
        note.hint = if (k == 2 && reason == "other") "Scrivi il motivo" else "Nota (facoltativa)"
        Moves.open(partLack, k == 1)
        Moves.open(partWhy, k == 2)
        Moves.open(partQty, k != 2)
        Moves.open(partNote, k != 1)
        Moves.open(money, k != 2, moneyWide)
        paint()
    }
    body.addView(kinds, ui.lp(top = 12))
    body.addView(partLack)
    body.addView(partWhy)
    body.addView(partQty)

    // ---- who, how much, a note
    lateinit var whoBox: DropBox
    val names = av?.receivers.orEmpty()
    whoBox = DropBox(this, "Ricevuto da", up = true, { names }, "Altro nome" to {
        val f = box("Nome e cognome", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val s = ui.form("Chi riceve la merce?", content = ui.col().apply { addView(f, ui.lp(h = ui.dp(50))) }, ok = "OK", keyboard = true) {
            val t = f.text.toString().trim().replace(Regex("\\s+"), " ")
            if (t.length < 2) { toast("Scrivi il nome"); false } else { who = names.firstOrNull { it.equals(t, true) } ?: t; whoBox.set(who); paint(); true }
        }
        main.postDelayed({ if (s.dialog.isShowing) { f.requestFocus(); showKeyboard(f) } }, 200)
    }) { _, s -> who = s; paint() }
    val last = ui.row(Gravity.TOP)
    last.addView(ui.col().apply { addView(label("Ricevuto da")); addView(whoBox.view, ui.lp(h = ui.dp(48), top = 6)) }, ui.lp(w = 0, weight = 1f))
    last.addView(money, LinearLayout.LayoutParams(moneyWide, WRAP))
    body.addView(last, ui.lp(top = 12))
    body.addView(partNote)
    val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    val foot = FrameLayout(this)
    root.addView(foot)

    // ---- the photo
    lateinit var open: () -> Unit
    fun check(jpeg: ByteArray) {
        val page = pages.size + 1
        checking = true
        bad = null
        if (page == 1) tries++
        paintPhoto(); paint()
        Thread {
            val read = runCatching { val r = Ocr.read(jpeg); Dock.read(r.lines, o.supplier, r.look, r.width, r.height, page) }
                .getOrElse { BollaRead(false, listOf("Non sono riuscito a leggere la foto"), 0, 0, null, null, null, "ddt", "") }
            val p = NotePage(jpeg, read)
            if (read.readable) p.picture
            main.post {
                checking = false
                if (!root.isAttachedToWindow) return@post
                if (read.readable) { pages += p; beep(Kind.ORDER) } else bad = read
                paintPhoto(); paint()
                if (!read.readable && page == 1 && tries >= Dock.TRIES_FOR_SITE) { slide = 1; showSite(o, tries, back = { slide = -1; open() }) { slide = -1; open(); shootAgain() } }
                else if (!read.readable && page > 1) toast("Pagina $page non si legge: rifalla")
            }
        }.start()
    }
    fun shoot() {
        if (checking) return
        leaveFields()
        if (pages.size >= Dock.MAX_PAGES) return toast("Al massimo ${Dock.MAX_PAGES} pagine")
        onPhoto = { b -> if (b != null) check(b) }
        // page 1 bigger (it must stay readable for the office): all together stay under the upload limit
        if (!Photos.take(this, 1600, if (pages.isEmpty()) 600_000 else 330_000)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
    }
    shootAgain = { shoot() }
    paintPhoto = {
        shot.removeAllViews()
        shot.foreground = null
        shot.setOnClickListener(null)
        val first = pages.firstOrNull()
        val b = bad
        if (first != null) {
            shot.setBackgroundColor(0xFF3A4150.toInt())
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(first.picture) }
            shot.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
            shot.contentDescription = "Foto della bolla"
            shot.setOnClickListener { showNotePhoto(first.jpeg) { pages.clear(); bad = null; tries = 0; paintPhoto(); paint(); shoot() } }
            if (pages.size < Dock.MAX_PAGES) {
                val p = ui.row()
                p.background = ui.bg(C.CARD, 17)
                p.setPadding(ui.dp(10), 0, ui.dp(14), 0)
                if (checking) p.addView(ProgressBar(this), ui.fixed(18, 18)) else p.addView(ui.icon(Icons.PLUS, C.INK, 16, 2.4f))
                p.addView(ui.text(if (checking) "Leggo…" else "Pagina", 14f, C.INK, ui.bold), ui.lp(w = WRAP, start = 6))
                p.contentDescription = "Aggiungi una pagina"
                ui.tap(p, 17) { shoot() }
                shot.addView(p, FrameLayout.LayoutParams(WRAP, ui.dp(36), Gravity.BOTTOM or Gravity.START).apply { setMargins(ui.dp(10), 0, 0, ui.dp(10)) })
            }
            val say = if (pages.size > 1) "${pages.size} pagine" else if (first.read.supplierMatch == false) "Non trovo «${Orders.name(o.supplier)}»" else ""
            if (say.isNotEmpty()) shot.addView(ui.chip(say, if (pages.size > 1) C.INK else C.AMBER_INK, if (pages.size > 1) C.CARD else C.AMBER_SOFT, 13f).oneLine(),
                FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(ui.dp(60), ui.dp(10), ui.dp(10), 0) })
            Moves.fadeIn(iv)
        } else {
            val red = b != null && !checking
            shot.setBackgroundColor(if (red) 0xFFFDE7E4.toInt() else C.BLUE_SOFT)
            val r = ui.row(Gravity.CENTER)
            r.setPadding(ui.dp(14), 0, ui.dp(14), 0)
            val sq = FrameLayout(this)
            sq.background = ui.bg(if (red) C.RED_INK else C.BLUE, 16)
            if (checking) sq.addView(ProgressBar(this).apply { indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE) }, FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.CENTER))
            else sq.addView(ui.icon(Icons.CAMERA, Color.WHITE, 28, 2.2f), FrameLayout.LayoutParams(ui.dp(28), ui.dp(28), Gravity.CENTER))
            r.addView(sq, ui.fixed(56, 56))
            val t = ui.col()
            t.addView(ui.text(if (checking) "Leggo la bolla…" else if (red) "Rifai la foto" else "Fotografa la bolla", 18f, if (red) C.RED_INK else C.BLUE_INK, ui.bold).oneLine())
            t.addView(ui.text(if (checking) "Un momento" else if (red) "Non si legge, tentativo $tries di ${Dock.TRIES_FOR_SITE}" else "Tutta la pagina, ben ferma", 14f, C.INK).oneLine(), ui.lp(top = 2))
            // why: dark, blurred, too far…
            if (red) b?.reasons?.firstOrNull()?.let { t.addView(ui.text(it, 12.5f, C.MUTED).lines(2), ui.lp(top = 2)) }
            r.addView(t, if (red) ui.lp(w = 0, weight = 1f, start = 14) else ui.lp(w = WRAP, start = 14))
            r.contentDescription = if (red) "Rifai la foto" else "Fotografa la bolla"
            ui.tap(r, 0) { r.haptic(); shoot() }
            shot.addView(r, FrameLayout.LayoutParams(MATCH, MATCH))
        }
    }

    // ---- send
    fun send() {
        val r = now()
        val refused = result == "refused"
        val words = if (result == "partial") lack.text.toString().trim() else note.text.toString().trim()
        val b = JSONObject().put("key", key).put("result", result).put("receiver", who).put("docType", docType)
            .put("pallets", if (refused) 0 else pallets.value).put("colli", if (refused) 0 else colli.value)
        if (r.number.isNotBlank()) b.put("ddt", r.number.trim())
        if (!refused) Orders.amount(r.amount)?.let { b.put("amount", it) }
        if (refused) b.put("reason", reason)
        if (words.isNotEmpty()) b.put("note", words)
        pages.firstOrNull()?.read?.let { f -> b.put("bolla", JSONObject().put("readable", true).put("damaged", false).put("tries", tries.coerceAtLeast(1))
            .put("lines", f.lines).put("chars", f.chars).put("ddtNo", f.ddtNo ?: JSONObject.NULL).put("ddtDate", f.ddtDate ?: JSONObject.NULL)
            .put("supplierMatch", f.supplierMatch ?: JSONObject.NULL).put("text", pages.joinToString("\n\n") { it.read.text }.take(8000))) }
        val wait = ui.busy("Registrazione…")
        val photo = pages.firstOrNull()?.jpeg
        val more = pages.drop(1).map { it.jpeg }
        io.execute {
            val x = runCatching { api.registerArrival(o.id, b, photo, more) }
            main.post {
                wait.close()
                val e = x.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                if (e != null) { ui.notice("Non registrato", orderFail(e) + if (e !is ApiError) "\nRiprova: non verrà registrato due volte." else ""); return@post }
                beep(Kind.ORDER)
                val done = r.copy(missing = if (result == "partial") words else "", note = if (result != "partial") words else "")
                if (result == "full") arrivals = arrivals?.let { v -> v.copy(open = v.open.filter { it.id != o.id }) }
                slide = 1
                showRegistered(o, done)
                loadArrivals(force = true)
            }
        }
    }
    fun ask() {
        val r = now()
        val refused = result == "refused"
        val head = if (refused) "Merce respinta" else Orders.arrivedText(r.colli, o.boxes)
        val what = when (result) { "partial" -> r.missing.trim(); "refused" -> Orders.reason(reason).orEmpty(); else -> (if (docType == "ddt") "DDT " else "Fattura ") + r.number.trim() }
        val small = "Dopo la conferma non si modifica."
        val msg = SpannableString("$what · riceve $who\n$small").apply {
            setSpan(ForegroundColorSpan(C.MUTED), length - small.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(RelativeSizeSpan(0.93f), length - small.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        ui.ask(head, msg, if (refused) "Respingi" else "Conferma", if (refused) C.RED_INK else C.BLUE, if (refused) null else Icons.CHECK, "Indietro") { send() }
    }
    paint = {
        val todo = if (checking) "Leggo la bolla…" else Orders.todo(now())
        foot.removeAllViews()
        val refused = result == "refused"
        foot.addView(footBar(actButton(when (result) { "partial" -> "Conferma, manca qualcosa"; "refused" -> "Respingi la merce"; else -> "Conferma arrivo" },
            if (todo == null && !refused) Icons.CHECK else null, if (refused) C.RED_INK else C.BLUE, enabled = todo == null) {
            leaveFields()
            if (todo == null) ask() else {
                toast(todo)
                val f: EditText? = when { todo.contains("numero") -> num; todo.contains("cosa manca") -> lack; todo.contains("motivo") -> note; else -> null }
                f?.let { it.requestFocus(); showKeyboard(it) }
            }
        } to 1f))
    }
    open = {
        showFull(root, dark = false) { leave() }
        imeHook = { up -> foot.visibility = if (up) View.GONE else View.VISIBLE }
    }
    paintPhoto(); paint()
    testReceive = TestReceive({ sharp -> check(Ocr.testNote(sharp)) }, { n, c, w -> num.setText(n); colli.put(c); who = w; whoBox.set(w); paint() }, { ask() }, { whoBox.open() }, { k -> kinds.pick(k); if (k == 1) lack.setText("3 colli di piatti piani"); if (k == 2) { reason = "damaged"; whyBox.set(Orders.reason(reason).orEmpty()) } })
    open()
    // the first thing to do here is the photo: the camera opens by itself, once (2026-12-31, the user)
    if (camera) main.postDelayed({ if (root.isAttachedToWindow && onPhoto == null && pages.isEmpty() && !checking && !sheet.isOpen) shoot() }, 350)
}

/** Set by the page on screen: takes the photo again (from «3 foto non leggibili»). */
private var shootAgain: () -> Unit = {}
/** TEST app: fills the page on screen for the screenshots. */
internal class TestReceive(val photo: (Boolean) -> Unit, val fill: (String, Int, String) -> Unit, val ask: () -> Unit, val names: () -> Unit, val kind: (Int) -> Unit)
internal var testReceive: TestReceive? = null

/** The photo in full, to look at it or take it again. */
private fun MainActivity.showNotePhoto(jpeg: ByteArray, again: () -> Unit) {
    val s = Sheet(ui, "Bolla")
    s.body.addView(ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { setImageBitmap(it) } },
        LinearLayout.LayoutParams(MATCH, (resources.displayMetrics.heightPixels * 0.55).toInt()))
    s.buttons("Rifai la foto", C.BLUE, Icons.CAMERA, "Chiudi") { s.close(); again() }
    s.show()
}

// ---------------------------------------------------------------- three photos nobody can read
private fun MainActivity.showSite(o: AOrder, tries: Int, back: () -> Unit, retry: () -> Unit) {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    body.addView(pageHead("Merce arrivata", back))
    val r = ui.row()
    r.background = ui.bg(C.CARD, 22, C.LINE)
    r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    r.addView(logo(o.supplier, 84, 52))
    val t = ui.col()
    t.addView(ui.text(Orders.name(o.supplier), 18f, C.INK, ui.bold).oneLine())
    t.addView(ui.text(Orders.line(o, arrivals), 14f, C.MUTED).oneLine(), ui.lp(top = 2))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    body.addView(r, ui.lp(top = 14))
    val c = block(line = 0xFFF3B8B2.toInt())
    val a = ui.col()
    a.setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(18))
    a.addView(ui.text("$tries foto non leggibili", 20f, C.RED_INK, ui.bold))
    a.addView(ui.text("Registra l'arrivo dal computer, con la scansione della bolla.", 16f, C.INK).apply { setLineSpacing(0f, 1.2f) }, ui.lp(top = 6))
    c.addView(a)
    c.addView(hair())
    val b = ui.col()
    b.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    b.addView(ui.text("Dal sito", 14f, C.MUTED, ui.medium))
    b.addView(ui.text("Negozio, Arrivi", 17f, C.INK, ui.bold), ui.lp(top = 2))
    b.addView(ui.text("cerca ${Orders.name(o.supplier)}, poi «Registra arrivo»", 15f, C.MUTED), ui.lp(top = 2))
    c.addView(b)
    body.addView(c, ui.lp(top = 14))
    root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }, ui.lp(h = 0, weight = 1f))
    root.addView(footBar(actButton("Riprova la foto", Icons.CAMERA) { retry() } to 1f))
    showFull(root, dark = false, back = back)
}

// ---------------------------------------------------------------- Registrato
internal fun MainActivity.showRegistered(o: AOrder, r: Orders.Receipt) {
    val refused = r.result == "refused"
    val done = { home() }
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(20))
    body.addView(pageHead(if (refused) "Merce respinta" else "Registrato", done, TickView(this, if (refused) C.RED_INK else C.GREEN_INK).apply { layoutParams = ui.fixed(44, 44) }))
    val hour = Instant.now().atZone(rome).format(DateTimeFormatter.ofPattern("HH:mm"))
    val short = !refused && o.boxes > 0 && r.colli < o.boxes
    val cells = ArrayList<Triple<String, String, Int>>()
    cells += Triple("${r.colli.takeIf { !refused } ?: 0}", if (refused || (o.boxes > 0 && r.colli != o.boxes)) (if (o.boxes > 0) "colli su ${o.boxes}" else "colli") else colli(r.colli),
        if (refused) C.RED_INK else if (short) C.AMBER_INK else C.INK)
    if (r.number.isNotBlank()) cells += Triple(r.number.trim(), "bolla", C.INK)
    body.addView(bigCard(o.supplier, "${r.who}, ore $hour", cells), ui.lp(top = 16))
    if (r.result == "partial") body.addView(sayCard("Manca", r.missing, null), ui.lp(top = 16))
    if (refused) body.addView(sayCard("Motivo", listOfNotNull(Orders.reason(r.reason), r.note.ifEmpty { null }).joinToString(" · "), null).also {
        (it as LinearLayout).addView(ui.text("L'ufficio acquisti chiederà una nuova consegna.", 15f, C.MUTED), ui.lp(top = 3))
    }, ui.lp(top = 16))
    // what else comes today (the same truck first): one tap goes on with it
    val av = arrivals
    if (av != null) {
        val rest = Orders.comingToday(av.open, av.today).filter { it.id != o.id }.sortedBy { Dock.norm(it.supplier) != Dock.norm(o.supplier) }
        if (rest.isNotEmpty()) {
            body.addView(secTitle("Arrivano anche oggi", "${rest.size}"), ui.lp(top = 20))
            for (x in rest.take(4)) {
                val go = { slide = 1; showReceive(x) { slide = -1; showRegistered(o, r) } }
                val b = actButton("Registra", color = C.BLUE_INK, line = true, radius = 13, size = 15f) { go() }
                b.setPadding(ui.dp(13), 0, ui.dp(13), 0)
                b.layoutParams = LinearLayout.LayoutParams(WRAP, ui.dp(44))
                body.addView(orderRow(x.supplier, Orders.line(x, av).replace("Ordine ", ""), right = b) { go() }, ui.lp(top = 8))
            }
        }
    }
    root.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }, ui.lp(h = 0, weight = 1f))
    root.addView(footBar(actButton("Fatto") { done() } to 1f))
    showFull(root, dark = false, back = done)
    buzz(30)
}
