package it.casate.scanner

import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import org.json.JSONObject
import java.util.UUID

/**
 * «Prenota scarico» and «Merce arrivata», the two quick ways in (2026-12-20, design «扫码枪-预约卸货和确认收货-设计稿»,
 * the user: «这个操作一定要非常简单非常快捷 … 入口也需要非常容易找到»). The logic is in Dock.kt.
 *
 *   Oggi / Ordini: two big buttons on top.
 *   Prenota scarico: «Chi sta chiamando?» (keyboard up at once, a few letters find the supplier) → the next working days,
 *                    morning / afternoon with the places left, one tap → «Prenotato»: the day, the time and the code in big
 *                    letters to read to the supplier. Orders of one supplier come on one truck: booked together.
 *   Merce arrivata:  who arrived (booked for today first) → the camera opens → the scanner reads the note: not readable
 *                    = take it again (no skip; after 3 photos: register it on the site with a photo or a scan of the note);
 *                    readable = the DDT number and date filled in, the supplier's name checked → Tutto / Manca / Respinto,
 *                    who received (this scanner's last one already chosen) → Conferma.
 * SAN FILIPPO also handles the BMS orders (same dock): they carry a «BMS» chip.
 */

// ---------------------------------------------------------------- pieces
private fun MainActivity.dockField(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS): EditText =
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

/**
 * The names that fit what is typed in [field], as chips right under it (2026-12-21: «SAI» → SAIS…, «RONA» →
 * RONALDO…). Tap = the name goes in the field. Nothing typed: the first names ([showEmpty]) or none. The chips
 * hide when the field already holds one of the names.
 */
internal fun MainActivity.suggestions(field: EditText, all: List<String>, tone: Int, minChars: Int = 1, max: Int = 6,
                                     showEmpty: Boolean = false, onPick: (String) -> Unit = {}): View {
    val flow = FlowLayout(this, ui.dp(8), ui.dp(8))
    fun paint(q: String) {
        flow.removeAllViews()
        val k = Dock.norm(q)
        val list = when {
            k.isEmpty() && !showEmpty -> emptyList()
            k.isNotEmpty() && k.length < minChars -> emptyList()
            k.isNotEmpty() && Dock.isExact(all, q) -> emptyList()
            else -> Dock.suggest(all, q, max)
        }
        for (n in list) flow.addView(ui.choice(n, false, tone) {
            field.setText(n); field.setSelection(n.length); onPick(n)
        })
        flow.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
    }
    onText(field) { paint(it) }
    paint(field.text.toString())
    return flow
}

/** The site's page where a delivery is registered with a photo or a scan of the note (after three unreadable photos). */
private fun MainActivity.sitePage(): String = api.baseUrl.removePrefix("https://").removePrefix("http://").trimEnd('/') + "/negozio/arrivi"

private fun MainActivity.dockFail(e: Throwable?): String =
    if (e is ApiError) (e.message ?: e.code) else "Serve la connessione: riprova con il Wi-Fi."

private fun MainActivity.whiteDock(): LinearLayout {
    val d = ui.col()
    d.background = android.graphics.drawable.GradientDrawable().apply {
        setColor(Color.WHITE)
        val r = ui.dpf(24f)
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }
    d.elevation = ui.dpf(12f)
    d.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(14))
    return d
}

/** The chip of the store an order is for, only when it is not this store (the BMS orders at SAN FILIPPO). */
private fun MainActivity.storeChip(o: AOrder, home: Int): View? =
    if (o.entityCode < 0 || o.entityCode == home) null
    else ui.chip(o.store.ifEmpty { "${o.entityCode}" } + (o.orderNo?.let { " · $it" } ?: ""), C.VIOLET_INK, C.VIOLET_SOFT, 11f)

/** «COLZANI» with the typed letters marked yellow. */
private fun marked(name: String, q: String): CharSequence {
    val r = Dock.hit(name, q) ?: return name
    return SpannableString(name).apply { setSpan(BackgroundColorSpan(0xFFFFF1A8.toInt()), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
}

/** One supplier (one or more orders): initials · name · what and where · a state chip or an icon. */
private fun MainActivity.groupRow(g: DockGroup, home: Int, q: String, trail: View?, sub: String, onTap: () -> Unit): View {
    val c = ui.card(18)
    c.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    val r = ui.row()
    r.addView(ui.initials(g.supplier, C.SLATE, 0xFFEEF2F8.toInt(), 42))
    val t = ui.col()
    t.addView(ui.text(marked(g.supplier, q), 16f, C.INK, ui.bold).oneLine())
    t.addView(ui.text(sub, 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    val chips = g.orders.mapNotNull { storeChip(it, home) }
    if (chips.isNotEmpty() || g.orders.size > 1) {
        val cr = FlowLayout(this, ui.dp(6), ui.dp(6))
        for (o in g.orders) cr.addView(storeChip(o, home) ?: ui.chip(storeName(o) + (o.orderNo?.let { " · $it" } ?: ""), 0xFF3D4556.toInt(), 0xFFEEF0F4.toInt(), 11f))
        t.addView(cr, ui.lp(top = 6))
    }
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    if (trail != null) r.addView(trail, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    c.addView(r)
    c.contentDescription = g.supplier
    ui.tap(c, 18) { c.haptic(); onTap() }
    return c
}

private fun MainActivity.storeName(o: AOrder) = o.store.ifEmpty { store }

private fun MainActivity.ordersSub(g: DockGroup): String = listOfNotNull(
    if (g.orders.size == 1) "1 ordine" else "${g.orders.size} ordini",
    g.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" },
).joinToString(" · ")

private fun MainActivity.bookChip(g: DockGroup): View {
    val b = g.booking
    return when {
        g.toBook > 0 -> ui.chip("Da prenotare", C.AMBER_INK, C.AMBER_SOFT, 11f)
        b != null -> ui.chip(Arrivals.day(b.date) + " · " + (Arrivals.HALF[b.slot]?.take(4)?.lowercase() ?: b.time), C.GREEN_INK, C.GREEN_SOFT, 11f)
        else -> ui.chip("Prenotato", C.GREEN_INK, C.GREEN_SOFT, 11f)
    }
}

/** A search box like the product search (round, outlined), the field inside. */
private fun MainActivity.searchBox(field: EditText, strong: Boolean): FrameLayout {
    val box = FrameLayout(this)
    box.background = ui.bg(C.CARD, 16, if (strong) C.TEAL else C.LINE2, if (strong) 2 else 1)
    box.addView(ui.icon(Icons.SEARCH, C.MUTED, 20, 2.2f),
        FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
    field.apply {
        setHintTextColor(C.FAINT); setTextColor(C.INK); textSize = 17f; background = null; setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(0, 0, 0, 0)
    }
    box.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
        marginStart = ui.dp(44); marginEnd = ui.dp(44)
    })
    val clear = ui.icon(Icons.CLOSE, C.MUTED, 36, 2.2f).apply {
        setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)); contentDescription = "Cancella"; visibility = View.GONE
    }
    ui.tap(clear, 999) { field.setText(""); field.requestFocus(); showKeyboard(field) }
    box.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
    box.setOnClickListener { field.requestFocus(); showKeyboard(field) }
    field.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE }
    })
    return box
}

private fun onText(field: EditText, f: (String) -> Unit) = field.addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) { f(s?.toString().orEmpty()) }
})

/** Loads «Ordini e arrivi» if needed, then runs `then` with it (or shows why not). */
private fun MainActivity.withArrivals(then: (ArrivalsView) -> Unit) {
    arrivals?.let { if (System.currentTimeMillis() - arrivalsAt < 60_000) return then(it) }
    val wait = ui.busy("Caricamento degli ordini…")
    io.execute {
        val r = runCatching { api.fetchArrivals() }
        main.post {
            wait.close()
            val v = r.getOrNull()
            if (v == null) {
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                run { ui.notice("Ordini non disponibili", dockFail(e)); return@post }
            }
            arrivals = v
            arrivalsAt = System.currentTimeMillis()
            then(v)
        }
    }
}

// ---------------------------------------------------------------- the two buttons (Oggi, Ordini)
/** «Prenota scarico» · «Merce arrivata»: the first thing on Oggi and on Ordini. */
internal fun MainActivity.dockButtons(): View {
    val r = ui.row(Gravity.TOP)
    fun big(icon: Icons.Spec, title: String, sub: String, fill: Int, onTap: () -> Unit): View {
        val c = ui.col()
        c.background = ui.bg(fill, 22)
        c.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        c.minimumHeight = ui.dp(112)
        c.addView(ui.iconBadge(icon, 0x33FFFFFF, Color.WHITE, 40, 22, 2.4f), ui.fixed(40, 40))
        c.addView(View(this), ui.lp(h = 0, weight = 1f))
        c.addView(ui.text(title, 17f, Color.WHITE, ui.bold).lines(2), ui.lp(top = 10))
        c.addView(ui.text(sub, 12f, 0xD9FFFFFF.toInt()).oneLine(), ui.lp(top = 1))
        c.contentDescription = title
        ui.tap(c, 22, onDark = true) { c.haptic(); onTap() }
        return c
    }
    r.addView(big(Icons.CALENDAR, "Prenota scarico", "Un fornitore chiama", C.TEAL) { showBookSearch() }, ui.lp(w = 0, weight = 1f))
    r.addView(big(Icons.CAMERA, "Merce arrivata", "Fotografa la bolla", C.GREEN) { showReceivePick() }, ui.lp(w = 0, weight = 1f, start = 10))
    return r
}

/** «Arrivano oggi»: the trucks booked for today (and the orders expected today without a booking). */
internal fun MainActivity.arrivingToday(body: LinearLayout, av: ArrivalsView, title: (String, String) -> View) {
    val today = av.arrivingToday
    if (today.isEmpty()) return
    body.addView(title("Arrivano oggi", "${today.size}"), ui.lp(top = 20))
    for (g in Dock.groups(today).take(4)) {
        val b = g.booking
        val sub = if (b != null) Dock.sayHalf(b.slot, b.time, b.endTime).removePrefix(" · ") + (b.pallets.takeIf { it > 0 }?.let { " · $it bancali" } ?: "")
        else "Previsto oggi · da prenotare"
        body.addView(groupRow(g, av.home, "", if (b != null) ui.chip("Prenotato", C.GREEN_INK, C.GREEN_SOFT, 11f) else ui.chip("Da prenotare", C.AMBER_INK, C.AMBER_SOFT, 11f), sub) {
            if (b != null) receiveGroup(g) else showBookDay(g.supplier, g.orders)
        }, ui.lp(top = 8))
    }
}

// ---------------------------------------------------------------- Prenota scarico: who is on the phone
internal fun MainActivity.showBookSearch(typed: String = "") {
    withArrivals { av ->
        val groups = Dock.groups(av.open)
        val root = ui.col()
        root.setBackgroundColor(C.CANVAS)
        val field = EditText(this).apply { hint = "Nome del fornitore o n. ordine" }
        fun leave() { hideKeyboard(field); render() }
        root.addView(header("Prenota scarico", "Chi sta chiamando?", C.MUTED) { leave() })
        val box = searchBox(field, true)
        root.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(52)).apply { setMargins(ui.dp(16), 0, ui.dp(16), 0) })
        val body = ui.col()
        body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
        fun paint(q: String) {
            body.removeAllViews()
            val found = Dock.find(groups, q)
            if (found.isNotEmpty()) {
                val h = ui.row()
                h.addView(ui.caption(if (q.isBlank()) "Ordini da prenotare e in arrivo" else "Ordini aperti"), ui.lp(w = 0, weight = 1f))
                h.addView(ui.num("${found.size}", 13f, C.MUTED))
                body.addView(h, ui.lp(top = 14))
            }
            for (g in found.take(30)) body.addView(groupRow(g, av.home, q, bookChip(g), ordersSub(g)) {
                hideKeyboard(field); showBookDay(g.supplier, g.orders)
            }, ui.lp(top = 8))
            // a supplier without an open order here (phone order, unexpected delivery): book it all the same
            for (s in Dock.otherSuppliers(av.suppliers, groups, q)) body.addView(ui.listRow(ui.iconBadge(Icons.PLUS, C.TEAL_SOFT, C.TEAL, 42, 20, 2.4f),
                marked(s, q), "Nessun ordine aperto: prenota lo stesso", C.MUTED, null) { hideKeyboard(field); showBookDay(s, emptyList()) }.also {
                it.background = ui.bg(C.CARD, 18, C.LINE); it.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            }, ui.lp(top = 8))
            if (q.trim().length >= 2 && Dock.find(groups, q).none { Dock.norm(it.supplier) == Dock.norm(q) }) {
                val name = q.trim().uppercase()
                val add = ui.listRow(ui.iconBadge(Icons.PLUS, C.TEAL_SOFT, C.TEAL, 42, 20, 2.4f), "Prenota «$name» senza ordine",
                    "Altro fornitore o consegna non prevista", C.MUTED, null) { hideKeyboard(field); showBookDay(name, emptyList()) }
                add.background = ui.dashed(C.LINE2, C.CARD, 18)
                add.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                body.addView(add, ui.lp(top = 8))
            }
            if (found.isEmpty() && q.isBlank()) body.addView(ui.text("Nessun ordine aperto: scrivi il nome del fornitore", 14f, C.MUTED), ui.lp(top = 20))
        }
        onText(field) { paint(it) }
        field.setText(typed)
        paint(typed)
        root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
        showFull(root, dark = false) { leave() }
        main.postDelayed({ field.requestFocus(); field.setSelection(field.text.length); showKeyboard(field) }, 200)
    }
}

// ---------------------------------------------------------------- Prenota scarico: when
/**
 * The next working days, morning and afternoon with the places left: one tap chooses. `orders` empty = a supplier
 * without an order (one is added first). Several orders of the supplier: all ticked (one truck), each can be unticked.
 */
internal fun MainActivity.showBookDay(supplier: String, orders: List<AOrder>) {
    val av = arrivals
    val home = av?.home ?: -1
    val dock = av?.dock.orEmpty()
    val ticked = orders.map { it.id }.toMutableSet()
    var forStore = home                                // a supplier without an order: for this store, or BMS at SAN FILIPPO
    var pick: Pair<CalDay, CalSlot>? = null
    var pallets = orders.mapNotNull { it.booking?.pallets }.maxOrNull() ?: 0
    // colli (2026-12-21): what was booked, else the ordered boxes of the ticked orders until someone changes it
    fun orderedColli() = orders.filter { it.id in ticked }.sumOf { it.boxes }.coerceIn(0, 999)
    var colliTouched = orders.any { (it.booking?.parcels ?: 0) > 0 }
    var colli = orders.mapNotNull { it.booking?.parcels }.maxOrNull()?.takeIf { it > 0 } ?: orderedColli()
    var colliStep: Stepper? = null
    var days: List<CalDay> = emptyList()
    val moving = orders.any { it.booking != null }

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header(supplier, if (moving) "Sposta scarico" else "Prenota scarico", C.MUTED) { showBookSearch() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(2), ui.dp(16), ui.dp(20))

    // which orders (one truck)
    if (orders.size > 1) {
        val card = ui.card(18)
        card.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(4))
        fun paintOrders() {
            card.removeAllViews()
            for ((k, o) in orders.withIndex()) {
                if (k > 0) card.addView(ui.divider())
                val r = ui.row()
                r.minimumHeight = ui.dp(54)
                r.addView(ui.checkbox(o.id in ticked, 24), ui.fixed(24, 24))
                val t = ui.col()
                val nr = ui.row()
                nr.addView(ui.text(o.orderNo?.let { "Ordine $it" } ?: "Ordine", 15f, C.INK, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
                nr.addView(storeChip(o, home) ?: ui.chip(storeName(o), 0xFF3D4556.toInt(), 0xFFEEF0F4.toInt(), 11f), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
                t.addView(nr)
                t.addView(ui.text(listOfNotNull(o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }, o.orderedOn?.let { "ordinato " + Arrivals.day(it) },
                    o.booking?.let { "ora " + Arrivals.bookingText(it) }).joinToString(" · "), 12f, C.MUTED).oneLine(), ui.lp(top = 1))
                r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
                ui.tap(r, 10) {
                    if (o.id in ticked) { if (ticked.size > 1) ticked -= o.id } else ticked += o.id
                    if (!colliTouched) { colli = orderedColli(); colliStep?.refresh() }
                    paintOrders()
                }
                card.addView(r)
            }
        }
        paintOrders()
        body.addView(ui.caption("Stesso camion · prenota insieme"), ui.lp(top = 4))
        body.addView(card, ui.lp(top = 8))
    } else if (orders.isEmpty() && dock.size > 1) {
        body.addView(ui.caption("Per"), ui.lp(top = 4))
        body.addView(ui.seg(dock.map { it.second to null }, dock.indexOfFirst { it.first == forStore }.coerceAtLeast(0), C.TEAL) { k -> forStore = dock[k].first }, ui.lp(top = 8))
    } else if (orders.size == 1) {
        val o = orders[0]
        body.addView(ui.text(listOfNotNull(o.orderNo?.let { "Ordine $it" }, storeChip(o, home)?.let { o.store }, o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" },
            o.booking?.let { "ora " + Arrivals.bookingText(it) }).joinToString(" · "), 13f, C.MUTED), ui.lp(top = 0))
    } else body.addView(ui.text("Nessun ordine in elenco: lo aggiungo e lo prenoto", 13f, C.MUTED))

    // when: the quick days
    val dh = ui.row()
    dh.addView(ui.caption("Quando?"), ui.lp(w = 0, weight = 1f))
    dh.addView(ui.text("posti liberi", 12f, C.FAINT))
    body.addView(dh, ui.lp(top = 18))
    val grid = ui.col()
    grid.addView(ui.text("Caricamento del calendario…", 14f, C.MUTED), ui.lp(top = 8))
    body.addView(grid)
    val other = ui.row(Gravity.CENTER)
    other.minimumHeight = ui.dp(48)
    other.addView(ui.icon(Icons.CALENDAR, C.TEAL, 18, 2.2f), ui.fixed(18, 18))
    val otherText = ui.text("Altra data", 15f, C.TEAL, ui.bold)
    other.addView(otherText, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
    body.addView(other, ui.lp(top = 6))

    // colli and pallets (what the supplier says on the phone; colli start from the order)
    val pc = ui.card(18)
    pc.setPadding(ui.dp(14), ui.dp(4), ui.dp(10), ui.dp(4))
    fun amount(label: String, sub: String, step: Stepper): View {
        val r = ui.row()
        r.minimumHeight = ui.dp(58)
        val w = ui.col()
        w.addView(ui.text(label, 15f, C.INK, ui.bold).oneLine())
        w.addView(ui.text(sub, 12f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(w, ui.lp(w = 0, weight = 1f))
        r.addView(step.view, ui.lp(w = ui.dp(150)))
        return r
    }
    val cs = Stepper(ui, { colli }, { colli = it.coerceAtMost(999); colliTouched = true }, 0, 40, 22f, "Quanti colli?", onChange = {}, onDone = {}, pill = true)
    colliStep = cs
    pc.addView(amount("Colli", if (orders.any { it.boxes > 0 }) "Dall'ordine · cambia se serve" else "Se il fornitore lo dice", cs))
    pc.addView(ui.divider())
    pc.addView(amount("Bancali", "Se il fornitore lo dice", Stepper(ui, { pallets }, { pallets = it.coerceAtMost(33) }, 0, 40, 22f, "Quanti bancali?", onChange = {}, onDone = {}, pill = true)))
    body.addView(pc, ui.lp(top = 8))

    // already booked: cancel it here too (2026-12-21: before, only from «Ordini»)
    val wasBooked = orders.firstOrNull { it.booking != null }
    if (wasBooked != null) {
        val cancel = ui.row(Gravity.CENTER)
        cancel.minimumHeight = ui.dp(48)
        cancel.addView(ui.icon(Icons.BAN, C.RED_INK, 18, 2.2f), ui.fixed(18, 18))
        cancel.addView(ui.text("Annulla prenotazione", 15f, C.RED_INK, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        cancel.contentDescription = "Annulla prenotazione"
        ui.tap(cancel, 12) {
            val b = wasBooked.booking!!
            ui.ask("Annullare la prenotazione?", "$supplier · " + Arrivals.bookingText(b) + "\nIl posto torna libero" +
                (if (orders.count { it.booking != null } > 1) " (vale per tutti gli ordini dello stesso camion)." else ".") + " Gli ordini restano in elenco.",
                "Annulla prenotazione", C.RED, Icons.BAN, "Indietro") {
                val wait = ui.busy("Annullamento…")
                io.execute {
                    val r = runCatching { api.cancelArrivalBooking(wasBooked.id) }
                    main.post {
                        wait.close()
                        if (r.isFailure) { ui.notice("Non annullato", dockFail(r.exceptionOrNull())); return@post }
                        toast("Prenotazione annullata: $supplier")
                        arrivalsAt = 0
                        loadArrivals(force = true)
                        render()
                    }
                }
            }
        }
        body.addView(cancel, ui.lp(top = 14))
    }

    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val dockBar = whiteDock()
    val holder = FrameLayout(this)
    dockBar.addView(holder)
    root.addView(dockBar)

    fun book() {
        val (d, s) = pick ?: return
        val wait = ui.busy("Prenotazione…")
        io.execute {
            val r = runCatching {
                val ids = if (orders.isEmpty()) listOf(api.addManualOrder(supplier, "", "Prenotato al telefono", forStore.takeIf { it != home && it >= 0 }))
                else orders.filter { it.id in ticked }.map { it.id }
                val code = api.bookArrival(ids.first(), d.date, s.slot, pallets, ids.drop(1), colli)
                code to ids
            }
            main.post {
                wait.close()
                val v = r.getOrNull()
                if (v == null) { ui.notice("Non prenotato", dockFail(r.exceptionOrNull())); return@post }
                arrivalsAt = 0
                loadArrivals(force = true)
                val booked = orders.filter { it.id in v.second }
                showBooked(supplier, d.date, s, v.first, pallets, booked.ifEmpty { null }?.let { bs ->
                    bs.joinToString(" e ") { o -> (o.orderNo ?: "") + (storeChip(o, home)?.let { " (${o.store})" } ?: "") }.trim()
                })
            }
        }
    }
    fun paintOk() {
        holder.removeAllViews()
        val p = pick
        holder.addView(ui.primary(if (p == null) "Scegli giorno e mezza giornata" else "Prenota " + Arrivals.day(p.first.date) + " · " + (Arrivals.HALF[p.second.slot] ?: "").lowercase(),
            C.TEAL, p != null, Icons.CHECK, whyDisabled = { toast("Tocca un giorno: mattina o pomeriggio") }) { book() })
    }
    fun paintDays() {
        grid.removeAllViews()
        val quick = Dock.quickDays(days).toMutableList()
        pick?.first?.let { d -> if (quick.none { it.date == d.date }) quick += d }      // a day chosen in «Altra data»
        if (quick.isEmpty()) { grid.addView(ui.text("Nessun giorno libero nei prossimi due mesi", 14f, C.MUTED), ui.lp(top = 8)); return }
        for (d in quick) {
            val r = ui.row()
            r.addView(ui.text(Arrivals.day(d.date), 14f, C.INK, ui.bold).oneLine(), ui.lp(w = ui.dp(80)))
            for (h in listOf("am", "pm")) {
                val s = d.slots.firstOrNull { it.slot == h }
                val on = pick?.first?.date == d.date && pick?.second?.slot == h
                val c = ui.col()
                c.minimumHeight = ui.dp(52)
                c.setPadding(ui.dp(10), ui.dp(6), ui.dp(8), ui.dp(6))
                c.gravity = Gravity.CENTER_VERTICAL
                c.background = when {
                    on -> ui.bg(C.TEAL, 14)
                    s != null && s.free > 0 -> ui.bg(C.CARD, 14, C.LINE2)
                    else -> ui.bg(C.CANVAS, 14, C.LINE)
                }
                val fg = if (on) Color.WHITE else C.INK
                c.addView(ui.text((if (on) "✓ " else "") + (Arrivals.HALF[h] ?: h), 14f, if (s == null || s.free == 0) C.FAINT else fg, ui.bold).oneLine())
                val sub = when {
                    s == null -> "Chiuso"
                    s.free == 0 -> "Pieno"
                    else -> "${s.time.removePrefix("0").substringBefore(':')}–${s.endTime.removePrefix("0").substringBefore(':')} · ${s.free} " + if (s.free == 1) "posto" else "posti"
                }
                c.addView(ui.text(sub, 12f, when { on -> 0xD9FFFFFF.toInt(); s?.free == 0 -> C.RED_INK; s == null -> C.FAINT; else -> C.MUTED }).oneLine(), ui.lp(top = 1))
                c.contentDescription = Arrivals.longDay(d.date) + " " + (Arrivals.HALF[h] ?: h) + ", " + sub
                if (s != null && s.free > 0) ui.tap(c, 14) { c.haptic(); pick = d to s; paintDays(); paintOk() }
                r.addView(c, ui.lp(w = 0, weight = 1f, start = 6))
            }
            grid.addView(r, ui.lp(top = 6))
        }
    }
    ui.tap(other, 12) {
        if (days.isEmpty()) return@tap
        val s = Sheet(ui, "Altra data", "Tocca un giorno, poi mattina o pomeriggio")
        var chosen: Pair<String, String>? = null
        val cal = MonthCalendar(this, days, pick?.first?.date) { d, h -> chosen = if (d == null || h == null) null else d to h }
        s.body.addView(cal.view)
        s.buttons("Scegli", C.TEAL, Icons.CHECK, "Annulla") {
            val c = chosen ?: return@buttons toast("Scegli il giorno e mattina o pomeriggio")
            val d = days.firstOrNull { it.date == c.first } ?: return@buttons
            val sl = d.slots.firstOrNull { it.slot == c.second } ?: return@buttons
            s.close(); pick = d to sl; paintDays(); paintOk()
        }
        s.show()
    }
    paintOk()
    showFull(root, dark = false) { showBookSearch() }
    io.execute {
        val r = runCatching { api.fetchCalendar() }
        main.post {
            if (!fullScreen) return@post
            val v = r.getOrNull()
            if (v == null) {
                grid.removeAllViews()
                grid.addView(ui.text(dockFail(r.exceptionOrNull()), 14f, C.RED_INK), ui.lp(top = 8))
                return@post
            }
            days = v
            if (TestHook.open == "pick") { TestHook.open = null; Dock.quickDays(v).firstOrNull()?.let { d -> d.slots.firstOrNull { it.free > 0 }?.let { pick = d to it } }; paintOk() }
            paintDays()
        }
    }
}

// ---------------------------------------------------------------- Prenotato: read it to the supplier
internal fun MainActivity.showBooked(supplier: String, date: String, slot: CalSlot, code: String, pallets: Int, orders: String?) {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val body = ui.col()
    body.gravity = Gravity.CENTER_HORIZONTAL
    body.setPadding(ui.dp(20), ui.dp(48), ui.dp(20), ui.dp(20))
    val ok = ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN, 84, 44, 3f)
    body.addView(ok, ui.fixed(84, 84))
    body.addView(ui.text("PRENOTATO", 14f, C.GREEN_INK, ui.bold).apply { letterSpacing = 0.08f }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 14))
    body.addView(ui.text(Dock.sayDay(date), 30f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
    body.addView(ui.text(Dock.sayHalf(slot.slot, slot.time, slot.endTime), 23f, C.TEAL, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
    val c = ui.card(18)
    c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    val r = ui.row()
    val l = ui.col()
    l.addView(ui.text("Codice prenotazione", 13f, C.MUTED))
    l.addView(ui.text(code.ifEmpty { "—" }, 24f, C.INK, ui.bold).apply { letterSpacing = 0.08f })
    r.addView(l, ui.lp(w = 0, weight = 1f))
    if (pallets > 0) r.addView(ui.chip("$pallets " + if (pallets == 1) "bancale" else "bancali", 0xFF3D4556.toInt(), 0xFFEEF0F4.toInt()))
    c.addView(r)
    c.addView(ui.divider(), ui.lp(top = 10))
    c.addView(ui.text(supplier + (orders?.takeIf { it.isNotBlank() }?.let { " · ordini $it" } ?: ""), 13f, C.MUTED).lines(2), ui.lp(top = 10))
    body.addView(c, ui.lp(top = 22))
    val say = "«Va bene " + Arrivals.longDay(date).substringBefore(' ') + " " + date.takeLast(2).trimStart('0') + ", " +
        (Arrivals.HALF[slot.slot]?.lowercase() ?: "") + " dalle " + slot.time.removePrefix("0") + " alle " + slot.endTime.removePrefix("0") + "." +
        (if (code.isNotEmpty()) " Il codice è $code." else "") + "»"
    body.addView(ui.text(say, 14f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 16))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    val d = whiteDock()
    val br = ui.row()
    br.addView(ui.outline("Sposta", C.INK) {
        withArrivals { av -> showBookDay(supplier, av.open.filter { Dock.norm(it.supplier) == Dock.norm(supplier) && it.booking?.code == code }.ifEmpty { av.open.filter { Dock.norm(it.supplier) == Dock.norm(supplier) } }) }
    }.apply { minimumHeight = ui.dp(56) }, ui.lp(w = 0, weight = 1f))
    br.addView(ui.primary("Fatto", C.TEAL, true, null) { render() }, ui.lp(w = 0, weight = 2f, start = 10))
    d.addView(br)
    root.addView(d)
    showFull(root, dark = false) { render() }
    beep(Kind.ORDER)
}

// ---------------------------------------------------------------- Merce arrivata: who arrived
internal fun MainActivity.showReceivePick() {
    withArrivals { av ->
        val groups = Dock.groups(av.open)
        val today = Dock.groups(av.arrivingToday.filter { it.booking?.date == av.today })
        val root = ui.col()
        root.setBackgroundColor(C.CANVAS)
        val field = EditText(this).apply { hint = "Cerca fornitore" }
        fun leave() { hideKeyboard(field); render() }
        root.addView(header("Merce arrivata", "Chi è arrivato?", C.MUTED) { leave() })
        root.addView(searchBox(field, false), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(50)).apply { setMargins(ui.dp(16), 0, ui.dp(16), 0) })
        val body = ui.col()
        body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
        fun camIcon() = ui.iconBadge(Icons.CAMERA, C.GREEN_SOFT, C.GREEN_INK, 40, 20, 2.2f)
        fun section(title: String, gs: List<DockGroup>, q: String, sub: (DockGroup) -> String) {
            if (gs.isEmpty()) return
            val h = ui.row()
            h.addView(ui.caption(title), ui.lp(w = 0, weight = 1f))
            h.addView(ui.num("${gs.size}", 13f, C.MUTED))
            body.addView(h, ui.lp(top = 14))
            for (g in gs) body.addView(groupRow(g, av.home, q, camIcon(), sub(g)) { hideKeyboard(field); receiveGroup(g) }, ui.lp(top = 8))
        }
        fun paint(q: String) {
            body.removeAllViews()
            if (q.isBlank()) {
                section("Prenotati per oggi", today, "") { g -> g.booking?.let { Dock.sayHalf(it.slot, it.time, it.endTime).substringBefore(" ·") + " · " } .orEmpty() + ordersSub(g) }
                val rest = groups.filter { g -> today.none { it.supplier == g.supplier } }
                section("Altri ordini in arrivo", rest, "") { g -> g.orders.first().let { o -> o.booking?.let { "Prenotato " + Arrivals.day(it.date) } ?: o.expected?.let { "Previsto " + Arrivals.day(it) } ?: "Senza data" } + " · " + ordersSub(g) }
            } else {
                section("Ordini aperti", Dock.find(groups, q), q) { ordersSub(it) }
                // a supplier with no order in the list (2026-12-21): the name comes from the full list
                for (s in Dock.otherSuppliers(av.suppliers, groups, q)) body.addView(ui.listRow(ui.iconBadge(Icons.PLUS, C.GREEN_SOFT, C.GREEN_INK, 40, 20, 2.4f),
                    marked(s, q), "Nessun ordine aperto: registra lo stesso", C.MUTED, null) { hideKeyboard(field); receiveUnknown(s) }.also {
                    it.background = ui.bg(C.CARD, 18, C.LINE); it.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                }, ui.lp(top = 8))
            }
            val add = ui.listRow(ui.iconBadge(Icons.PLUS, C.GREEN_SOFT, C.GREEN_INK, 40, 20, 2.4f), "Altro fornitore", "Consegna senza ordine in elenco", C.MUTED, null) {
                hideKeyboard(field); receiveUnknown(q.trim().uppercase())
            }
            add.background = ui.dashed(C.LINE2, C.CARD, 18)
            add.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            body.addView(add, ui.lp(top = 14))
        }
        onText(field) { paint(it) }
        paint("")
        root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
        showFull(root, dark = false) { leave() }
    }
}

/** A supplier tapped: one order = straight to the note; several = which one first. */
private fun MainActivity.receiveGroup(g: DockGroup) {
    if (g.orders.size == 1) return showReceive(g.orders[0], autoCamera = true)
    val home = arrivals?.home ?: -1
    ui.choose(g.supplier, "Quale ordine registri? Poi ti chiedo l'altro", null, g.orders.map { o ->
        Opt(listOfNotNull(o.orderNo?.let { "Ordine $it" } ?: "Ordine", if (o.entityCode != home && o.entityCode >= 0) o.store else null).joinToString(" · "),
            listOfNotNull(o.boxes.takeIf { it > 0 }?.let { "$it ${colli(it)}" }, o.booking?.let { Arrivals.bookingText(it) }).joinToString(" · ").ifEmpty { null },
            icon = Icons.CAMERA, tone = C.GREEN_INK, soft = C.GREEN_SOFT) { showReceive(o, autoCamera = true) }
    })
}

/** A delivery the program does not know: the supplier (and for SAN FILIPPO, which store), then the note. */
private fun MainActivity.receiveUnknown(typed: String) {
    val av = arrivals
    val c = ui.col()
    val sup = dockField("Fornitore", typed)
    c.addView(sup)
    c.addView(suggestions(sup, av?.suppliers.orEmpty(), C.GREEN, minChars = 2), ui.lp(top = 8))
    val dock = av?.dock.orEmpty()
    var forStore = av?.home ?: -1
    if (dock.size > 1) c.addView(ui.seg(dock.map { it.second to null }, 0, C.GREEN) { k -> forStore = dock[k].first }, ui.lp(top = 10))
    ui.form("Altro fornitore", "Una consegna che non è in elenco", null, c, "Avanti", C.GREEN, Icons.CAMERA, keyboard = true) {
        val s = sup.text.toString().trim()
        if (s.length < 2) { toast("Scrivi il fornitore"); return@form false }
        val wait = ui.busy("Un momento…")
        io.execute {
            val r = runCatching { api.addManualOrder(s, "", "Consegna non prevista", forStore.takeIf { it != av?.home && it >= 0 }) }
            main.post {
                wait.close()
                val id = r.getOrNull() ?: run { ui.notice("Non aggiunto", dockFail(r.exceptionOrNull())); return@post }
                arrivalsAt = 0
                val o = AOrder(id, s.uppercase(), null, null, "ordered", true, false, 0, 0, null, null, null, 0, manual = true,
                    entityCode = forStore, store = dock.firstOrNull { it.first == forStore }?.second.orEmpty())
                showReceive(o, autoCamera = true)
            }
        }
        true
    }
}

// ---------------------------------------------------------------- Merce arrivata: the note, then how it came
private val REFUSE_WHY = listOf("damaged" to "Imballo danneggiato", "wrong_goods" to "Merce sbagliata", "wrong_qty" to "Quantità sbagliata",
    "no_ddt" to "Senza DDT", "other" to "Altro motivo")

/** One photo of the note and what the scanner read on it. */
private class Page(val jpeg: ByteArray, val read: BollaRead)

/**
 * Registers a delivery. The camera opens at once; the note must be read (Dock.read) before Conferma, or be marked
 * registered on the site after [Dock.TRIES_FOR_SITE] photos. Then Tutto / Manca / Respinto, colli and bancali, who received.
 */
internal fun MainActivity.showReceive(o: AOrder, autoCamera: Boolean = false, test: Boolean? = null) {
    val key = UUID.randomUUID().toString()
    val av = arrivals
    val home = av?.home ?: -1
    val pages = mutableListOf<Page>()
    var failed: Page? = null                          // the last photo that could not be read
    var tries = 0
    var checking = false
    var result = "full"
    var reason = ""
    var pallets = 0
    var colli = if (o.boxes in 1..500) o.boxes else 0
    val names = av?.receivers.orEmpty()
    val receiver = Dock.receiver(api.lastReceiver, names) ?: names.firstOrNull().orEmpty()

    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    fun leave() {
        if (pages.isEmpty() && failed == null) return render()
        ui.ask("Uscire senza registrare?", "La foto della bolla e quello che hai inserito si perdono.", "Esci", C.RED, cancel = "Resta") { render() }
    }
    val sub = listOfNotNull(o.orderNo?.let { "Ordine $it" }, if (o.entityCode != home && o.entityCode >= 0) o.store else null,
        o.booking?.let { Arrivals.bookingText(it) }).joinToString(" · ")
    root.addView(header(o.supplier, sub.ifEmpty { "Merce arrivata" }, C.MUTED) { leave() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(2), ui.dp(16), ui.dp(24))

    // 1 · the note
    body.addView(ui.caption("Bolla"))
    val shots = ui.row(Gravity.TOP)
    val shotsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(shots) }
    body.addView(shotsScroll, ui.lp(top = 8))
    val verdict = ui.col()
    body.addView(verdict, ui.lp(top = 10))
    val num = dockField("Numero DDT o fattura")
    var docType = "ddt"

    // 2 · how it came
    val rest = ui.col()
    rest.addView(ui.caption("Com'è arrivato?"), ui.lp(top = 18))
    val goods = ui.col()
    val refusedBox = ui.col()
    val note = dockField("Nota (facoltativa)", type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    lateinit var paintDock: () -> Unit
    rest.addView(ui.seg(listOf("Tutto" to Icons.CHECK, "Manca" to Icons.ALERT, "Respinto" to Icons.BAN), 0, C.GREEN) { k ->
        result = listOf("full", "partial", "refused")[k]
        goods.visibility = if (result == "refused") View.GONE else View.VISIBLE
        refusedBox.visibility = if (result == "refused") View.VISIBLE else View.GONE
        note.hint = when (result) { "partial" -> "Cosa manca? (obbligatorio)"; "refused" -> "Nota"; else -> "Nota (facoltativa)" }
        paintDock()
    }, ui.lp(top = 8))
    val card = ui.card(18)
    card.setPadding(ui.dp(14), ui.dp(4), ui.dp(10), ui.dp(4))
    fun line(label: String, subLine: String, get: () -> Int, set: (Int) -> Unit, ask: String): View {
        val r = ui.row()
        r.minimumHeight = ui.dp(58)
        val w = ui.col()
        w.addView(ui.text(label, 15f, C.INK, ui.bold).oneLine())
        w.addView(ui.text(subLine, 12f, C.MUTED).oneLine(), ui.lp(top = 1))
        r.addView(w, ui.lp(w = 0, weight = 1f))
        r.addView(Stepper(ui, get, set, 0, 40, 22f, ask, onChange = {}, onDone = {}, pill = true).view, ui.lp(w = ui.dp(150)))
        return r
    }
    card.addView(line("Colli", if (o.boxes > 0) "Ordinati ${o.boxes}" else "Scatole", { colli }, { colli = it }, "Quanti colli?"))
    card.addView(ui.divider())
    card.addView(line("Bancali", "Pedane", { pallets }, { pallets = it }, "Quanti bancali?"))
    goods.addView(card, ui.lp(top = 10))
    rest.addView(goods)
    refusedBox.visibility = View.GONE
    refusedBox.addView(ui.caption("Perché è respinto?", C.RED_INK), ui.lp(top = 14))
    val why = FlowLayout(this, ui.dp(8), ui.dp(8))
    fun paintWhy() {
        why.removeAllViews()
        for ((k, label) in REFUSE_WHY) why.addView(ui.choice(label, reason == k, C.RED) { reason = k; paintWhy(); paintDock() })
    }
    paintWhy()
    refusedBox.addView(why, ui.lp(top = 8))
    rest.addView(refusedBox)
    rest.addView(ui.caption("N. bolla"), ui.lp(top = 16))
    rest.addView(num, ui.lp(top = 8))

    // 3 · who received
    rest.addView(ui.caption("Ricevuto da"), ui.lp(top = 16))
    // the name typed with the names of the store under it (2026-12-21: «RONA» → RONALDO); the last one is filled in
    val other = dockField("Nome di chi riceve", receiver, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS).apply { setSelectAllOnFocus(true) }
    rest.addView(other, ui.lp(top = 8))
    rest.addView(suggestions(other, names, C.TEAL, showEmpty = true, max = 8) { hideKeyboard(other) }, ui.lp(top = 8))
    rest.addView(note, ui.lp(top = 12))
    body.addView(rest)

    val scroll = ScrollView(this).apply { addView(body) }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))
    val bar = whiteDock()
    root.addView(bar)

    fun ok() = pages.isNotEmpty()
    lateinit var paintShots: () -> Unit
    fun accept(p: Page) {
        pages += p
        failed = null
        if (pages.size == 1) {
            p.read.ddtNo?.let { if (num.text.isBlank()) num.setText(it) }
            docType = p.read.docType
        }
    }
    // the check (Ocr + Dock.read) runs on its own thread: the recognition takes a second or two
    fun runCheck(jpeg: ByteArray, page: Int) {
        checking = true
        if (page == 1) tries++
        paintShots(); paintDock()
        Thread {
            val read = runCatching { val r = Ocr.read(jpeg); Dock.read(r.lines, o.supplier, r.look, r.width, r.height, page) }
                .getOrElse { BollaRead(false, listOf("Non sono riuscito a leggere la foto: rifalla"), 0, 0, null, null, null, "ddt", "") }
            main.post {
                checking = false
                if (!fullScreen) return@post
                val p = Page(jpeg, read)
                if (read.readable) { accept(p); beep(Kind.ORDER) } else failed = p
                paintShots(); paintDock()
                if (read.readable) main.postDelayed({ scroll.smoothScrollTo(0, verdict.top - ui.dp(8)) }, 250)   // what was read stays on screen
            }
        }.start()
    }
    fun takePhoto() {
        if (pages.size >= Dock.MAX_PAGES) return toast("Al massimo ${Dock.MAX_PAGES} pagine")
        val page = pages.size + 1
        onPhoto = { b -> if (b != null) runCheck(b, page) else paintDock() }
        // page 1 bigger (it must stay readable for the office), the others smaller: all together stay under the upload limit
        if (!Photos.take(this, 1600, if (page == 1) 600_000 else 330_000)) { onPhoto = null; toast("Fotocamera non disponibile su questo scanner") }
    }

    paintShots = {
        shots.removeAllViews()
        fun thumb(p: Page?, bad: Boolean): View {
            val f = FrameLayout(this)
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = ui.bg(C.CARD, 16) }
            p?.let { BitmapFactory.decodeByteArray(it.jpeg, 0, it.jpeg.size)?.let { b -> iv.setImageBitmap(b) } }
            f.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            f.foreground = ui.bg(Color.TRANSPARENT, 16, if (bad) C.RED else C.GREEN, 3)
            if (p != null) ui.tap(f, 16) { showNote(p.jpeg) }
            return f
        }
        for (p in pages) shots.addView(thumb(p, false), LinearLayout.LayoutParams(ui.dp(120), ui.dp(160)).apply { marginEnd = ui.dp(8) })
        failed?.let { shots.addView(thumb(it, true), LinearLayout.LayoutParams(ui.dp(120), ui.dp(160)).apply { marginEnd = ui.dp(8) }) }
        if (checking) {
            val c = ui.col()
            c.gravity = Gravity.CENTER
            c.background = ui.bg(C.CARD, 16, C.LINE2)
            c.addView(ProgressBar(this), ui.fixed(36, 36))
            c.addView(ui.text("Leggo la bolla…", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
            shots.addView(c, LinearLayout.LayoutParams(ui.dp(120), ui.dp(160)))
        } else if (pages.isEmpty() && failed == null) {
            val c = ui.col()
            c.gravity = Gravity.CENTER
            c.background = ui.dashed(C.LINE2, C.CARD, 18)
            c.addView(ui.iconBadge(Icons.CAMERA, C.GREEN_SOFT, C.GREEN_INK, 56, 28, 2.2f), ui.fixed(56, 56))
            c.addView(ui.text("Fotografa la bolla", 16f, C.INK, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 8))
            c.addView(ui.text("Obbligatoria · tutta la pagina, ben ferma", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 2))
            ui.tap(c, 18) { takePhoto() }
            shots.addView(c, LinearLayout.LayoutParams(resources.displayMetrics.widthPixels - ui.dp(32), ui.dp(160)))
        } else if (failed == null && pages.size < Dock.MAX_PAGES) {
            val c = ui.col()
            c.gravity = Gravity.CENTER
            c.background = ui.dashed(C.LINE2, C.CARD, 16)
            c.addView(ui.icon(Icons.PLUS, C.TEAL, 22, 2.4f), ui.fixed(22, 22))
            c.addView(ui.text("Pagina\n${pages.size + 1}", 12f, C.TEAL, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 4))
            c.contentDescription = "Aggiungi pagina"
            ui.tap(c, 16) { takePhoto() }
            shots.addView(c, LinearLayout.LayoutParams(ui.dp(76), ui.dp(160)))
        }

        verdict.removeAllViews()
        val first = pages.firstOrNull()
        val bad = failed
        when {
            checking -> {}
            bad != null -> {
                val v = ui.card(16, C.RED_BG, 0xFFF3B8B2.toInt())
                v.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                v.addView(ui.text(if (bad === failed && pages.isNotEmpty()) "Pagina ${pages.size + 1} non leggibile" else "Bolla non leggibile", 17f, C.RED_INK, ui.bold))
                for (why in bad.read.reasons.take(3)) v.addView(ui.text("• $why", 14f, C.INK), ui.lp(top = 6))
                v.addView(ui.text("Appoggia la bolla sul piano, tieni lo scanner fermo con due mani, tutta la pagina nella foto.", 12f, C.MUTED), ui.lp(top = 8))
                if (pages.isEmpty() && tries >= Dock.TRIES_FOR_SITE) {
                    v.addView(ui.divider(), ui.lp(top = 10))
                    v.addView(ui.text("Non si legge dopo $tries foto", 15f, C.INK, ui.bold), ui.lp(top = 10))
                    v.addView(ui.text("Non si può confermare senza una bolla leggibile. Registra l'arrivo dal sito con la foto o la scansione della bolla:", 13f, C.INK), ui.lp(top = 4))
                    v.addView(ui.text(sitePage(), 14f, C.NAVY, ui.bold), ui.lp(top = 4))
                }
                verdict.addView(v)
            }
            first != null -> {
                val r = first.read
                val v = ui.card(16, 0xFFF2FBF7.toInt(), 0xFFA7E3C9.toInt())
                v.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
                v.addView(ui.text("✓ Bolla leggibile" + if (pages.size > 1) " · ${pages.size} pagine" else "", 16f, C.GREEN_INK, ui.bold))
                fun kv(k: String, value: String, fg: Int = C.INK) {
                    val row = ui.row()
                    row.addView(ui.text(k, 13f, C.MUTED), ui.lp(w = ui.dp(90)))
                    row.addView(ui.text(value, 14f, fg, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
                    v.addView(row, ui.lp(top = 6))
                }
                kv(if (r.docType == "fattura") "Fattura n." else "DDT n.", r.ddtNo ?: "non trovato: scrivilo sotto", if (r.ddtNo == null) C.AMBER_INK else C.INK)
                r.ddtDate?.let { kv("Data", it) }
                when (r.supplierMatch) {
                    true -> kv("Fornitore", o.supplier + " ✓", C.GREEN_INK)
                    false -> kv("Fornitore", "non trovo «${o.supplier}»: è la bolla giusta?", C.AMBER_INK)
                    null -> {}
                }
                verdict.addView(v)
            }
        }
    }
    paintDock = {
        bar.removeAllViews()
        val bad = failed
        when {
            checking -> bar.addView(ui.primary("Leggo la bolla…", C.GREEN, false, null) {})
            !ok() && pages.isEmpty() && bad == null && !(result == "refused" && reason == "no_ddt") ->
                bar.addView(ui.primary("Fotografa la bolla", C.GREEN, true, Icons.CAMERA) { takePhoto() })
            bad != null -> {
                bar.addView(ui.primary("Rifai la foto", C.RED, true, Icons.CAMERA) {
                    if (pages.isEmpty()) { failed = null }
                    takePhoto()
                })
                val n = tries
                if (pages.isEmpty() && n >= Dock.TRIES_FOR_SITE) bar.addView(ui.ghost("Registra dal sito", C.NAVY) {
                    ui.notice("Registra dal sito", "Dal computer apri ${sitePage()}, cerca ${o.supplier} e tocca «Merce arrivata»: " +
                        "carica la foto o la scansione della bolla.\nL'ufficio acquisti la controlla.")
                })
                else if (pages.isNotEmpty()) bar.addView(ui.ghost("Lascia stare questa pagina", C.MUTED) { failed = null; paintShots(); paintDock() })
                else bar.addView(ui.text("Tentativo $n · la bolla è obbligatoria", 12f, C.FAINT).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
            }
            else -> {
                val (label, color) = when (result) {
                    "partial" -> "Conferma · manca qualcosa" to C.AMBER_INK
                    "refused" -> "Conferma · respinto" to C.RED
                    else -> "Conferma · tutto arrivato" to C.GREEN
                }
                bar.addView(ui.primary(label, color, true, Icons.CHECK) { confirmReceive() })
            }
        }
    }

    // ---- send
    fun send() {
        val name = other.text.toString().trim()
        val b = JSONObject().put("key", key).put("result", result).put("receiver", name).put("docType", docType)
            .put("pallets", if (result == "refused") 0 else pallets).put("colli", if (result == "refused") 0 else colli)
        if (num.text.isNotBlank()) b.put("ddt", num.text.toString().trim())
        if (result == "refused") b.put("reason", reason)
        note.text.toString().trim().takeIf { it.isNotEmpty() }?.let { b.put("note", it) }
        val first = pages.firstOrNull()?.read ?: failed?.read
        val photo = pages.firstOrNull()?.jpeg
        if (first != null && pages.isNotEmpty()) b.put("bolla", JSONObject().put("readable", true).put("damaged", false).put("tries", tries.coerceAtLeast(1))
            .put("lines", first.lines).put("chars", first.chars).put("ddtNo", first.ddtNo ?: JSONObject.NULL).put("ddtDate", first.ddtDate ?: JSONObject.NULL)
            .put("supplierMatch", first.supplierMatch ?: JSONObject.NULL).put("text", pages.joinToString("\n\n") { it.read.text }.ifEmpty { first.text }.take(8000)))
        val wait = ui.busy("Registrazione…")
        io.execute {
            val r = runCatching { api.registerArrival(o.id, b, photo, pages.drop(1).map { it.jpeg }) }
            main.post {
                wait.close()
                val e = r.exceptionOrNull()
                when {
                    e == null -> {
                        beep(Kind.ORDER)
                        api.lastReceiver = name
                        toast("${o.supplier}: registrato")
                        arrivalsAt = 0
                        loadArrivals(force = true)
                        // the other orders of the same supplier (one truck): register them next
                        val next = av?.open?.filter { it.id != o.id && Dock.norm(it.supplier) == Dock.norm(o.supplier) }.orEmpty()
                        render()
                        if (next.isNotEmpty()) main.postDelayed({
                            val n = next.first()
                            ui.ask("Registra anche l'altro ordine?", "${o.supplier} · " + listOfNotNull(n.orderNo?.let { "ordine $it" }, if (n.entityCode != home && n.entityCode >= 0) n.store else null).joinToString(" · "),
                                "Registra", C.GREEN, Icons.CAMERA, "Non ora") { showReceive(n, autoCamera = true) }
                        }, 300)
                    }
                    e is ApiError && e.status == 401 -> unpaired()
                    else -> ui.notice("Non registrato", dockFail(e) + if (e !is ApiError) "\nRiprova: non verrà registrato due volte." else "")
                }
            }
        }
    }
    confirmReceive = fun() {
        val name = other.text.toString().trim()
        val noteText = note.text.toString().trim()
        val miss = when {
            !ok() && !(result == "refused" && reason == "no_ddt") -> "Prima fotografa la bolla"
            result != "refused" && pallets + colli == 0 -> "Quanti colli o bancali sono arrivati?"
            result == "partial" && noteText.isEmpty() -> "Scrivi cosa manca"
            result == "refused" && reason.isEmpty() -> "Scegli perché è respinto"
            result == "refused" && reason == "other" && noteText.isEmpty() -> "Scrivi il motivo"
            name.length < 2 -> "Scegli chi ha ricevuto la merce"
            else -> null
        }
        if (miss != null) {
            toast(miss)
            if (result == "partial" && noteText.isEmpty()) { note.requestFocus(); showKeyboard(note) }
            return
        }
        // «Tutto» needs no second question (quick); a missing part or a refusal is said once more
        if (result == "full") return send()
        val text = if (result == "partial") "Arrivato in parte. Manca: $noteText"
        else "Respinto: " + (REFUSE_WHY.firstOrNull { it.first == reason }?.second ?: "") + ". L'ufficio acquisti chiederà una nuova consegna."
        ui.ask("Confermi?", "$text\nDopo la conferma non si modifica.", "Conferma", if (result == "refused") C.RED else C.AMBER_INK, Icons.CHECK, "Indietro") { send() }
    }

    paintShots(); paintDock()
    showFull(root, dark = false) { leave() }
    testRetake = { if (fullScreen) runCheck(Ocr.testNote(false), 1) }
    testReceiver = { t -> if (fullScreen) { scroll.post { scroll.smoothScrollTo(0, rest.bottom) }; other.requestFocus(); other.setText(t); other.setSelection(t.length) } }
    if (test != null) runCheck(Ocr.testNote(test), 1)
    else if (autoCamera) main.postDelayed({ if (fullScreen) takePhoto() }, 250)
}

/** The Conferma of the page on screen (set by showReceive). */
private var confirmReceive: () -> Unit = {}
/** TEST app: another unreadable photo on the page on screen (screenshots of «Registra dal sito»). */
private var testRetake: () -> Unit = {}
internal fun testRetakeBad() = testRetake()
/** TEST app: letters typed in «Ricevuto da» (screenshot of the names offered). */
private var testReceiver: (String) -> Unit = {}
internal fun testTypeReceiver(t: String) = testReceiver(t)

/** A photo of the note, full screen (pinch is the system viewer's: here a simple large view). */
private fun MainActivity.showNote(jpeg: ByteArray) {
    val s = Sheet(ui, "Bolla")
    val iv = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.let { iv.setImageBitmap(it) }
    s.body.addView(iv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.6).toInt()))
    s.buttons("Chiudi", C.NAVY, null, null) { s.close() }
    s.show()
}
