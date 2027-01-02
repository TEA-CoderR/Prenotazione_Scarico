package it.casate.scanner

import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Search a product (2026-12-10, the store: «the search page is a white board in a black frame, not nice»): a light
 * page like the rest of the app. The field on top next to the back button; Tutti / DETERSIVI / Altri; one row per
 * product with its stock here and whether it can be ordered; «Cercati di recente» before anything is typed.
 * The yellow key still scans from here (same result as on the page underneath).
 *
 * 2027-01-02 (RONALDO): the results are for finding what to order ([SearchResults], SearchList.kt). The old rows stay for [pick] and the
 * BMS warehouse, which order nothing here.
 *
 * detOnly = opened from the DETERSIVI pages: starts on «DETERSIVI».
 * pick = opened from a page that wants the product itself («Nuovo trasferimento», 2026-12-23, a label that does not
 * read): the product chosen — or read with the yellow key — goes to pick(ean, failed) instead of opening its card;
 * failed() = it could not be opened, the page stays. back = the page underneath.
 */
internal fun MainActivity.showSearchPage(detOnly: Boolean = false, back: () -> Unit = { render() }, resume: SearchState? = null, pick: ((String, () -> Unit) -> Unit)? = null) {
    val recent = RecentSearches(api.recentSearches)
    val words = RecentWords(api.recentWords)
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)

    // back · field
    val top = ui.row()
    top.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(4))
    val field = EditText(this).apply {
        hint = if (detOnly) "Cerca nei DETERSIVI" else "Nome o codice a barre"
        setHintTextColor(C.FAINT)
        setTextColor(C.INK)
        textSize = 16f
        background = null
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setPadding(0, 0, 0, 0)
    }
    fun leave() { hideKeyboard(field); back() }
    top.addView(roundBack { leave() }, ui.fixed(40, 40))
    val box = FrameLayout(this)
    box.background = ui.bg(C.CARD, 16, C.BLUE, 2)
    box.addView(ui.icon(Icons.SEARCH, C.MUTED, 20, 2.2f),
        FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
    box.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
        marginStart = ui.dp(44); marginEnd = ui.dp(44)
    })
    val clear = ui.icon(Icons.CLOSE, C.MUTED, 36, 2.2f).apply {
        setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)); contentDescription = "Cancella"; visibility = View.GONE
    }
    ui.tap(clear, 999) { field.setText(""); field.requestFocus(); showKeyboard(field) }
    box.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
    box.setOnClickListener { field.requestFocus(); showKeyboard(field) }
    top.addView(box, ui.lp(w = 0, h = ui.dp(50), weight = 1f, start = 10))
    root.addView(top)

    // Tutti · DETERSIVI · Altri (with how many found)
    val chips = ui.row()
    chips.setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(4))
    val chipBox = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips); visibility = View.GONE }
    root.addView(chipBox)
    val opening = ui.text("Apro l'articolo…", 13f, C.MUTED).apply { gravity = Gravity.CENTER; visibility = View.GONE }
    root.addView(opening, ui.lp(top = 8))

    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(24))
    val scroll = ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false }
    root.addView(scroll, ui.lp(h = 0, weight = 1f))

    var scope = if (detOnly) 1 else 0            // 0 all · 1 DETERSIVI · 2 other products
    var det: List<Item> = emptyList()
    var other: List<ProductHit> = emptyList()
    var note: String? = null
    var asked = 0
    var foundFor = ""                            // the words the products on screen answer to (all of them arrived)

    fun choose(code: String) {
        hideKeyboard(field)
        opening.visibility = View.VISIBLE
        pick?.invoke(code) { opening.visibility = View.GONE }
    }

    // what can be ordered, asked, or not (not for a transfer, not in the BMS warehouse)
    val plain = pick != null || isBms || isManager && api.store < 0
    val state = resume ?: SearchState()
    val results = if (plain) null else SearchList(this, detOnly, state, body, scroll,
        leaving = { ean, name, isDet ->
            words.add(field.text.toString()); api.recentWords = words.save()
            recent.add(ean, name, isDet, System.currentTimeMillis()); api.recentSearches = recent.save()
            hideKeyboard(field)
        },
        reopen = { if (root.isAttachedToWindow) false else { showSearchPage(detOnly, back, state); true } })

    fun keepWords() { words.add(field.text.toString()); api.recentWords = words.save() }

    fun open(ean: String, name: String, isDet: Boolean) {
        keepWords()
        recent.add(ean, name, isDet, System.currentTimeMillis())
        api.recentSearches = recent.save()
        if (pick != null) return choose(ean)
        hideKeyboard(field)
        if (isDet) { if (!inDetersivi()) tab = MainActivity.Tab.SCAN; render(); openItem(ean) } else showProduct(ean)
    }

    fun when_(at: Long): String {
        val d = Instant.ofEpochMilli(at).atZone(rome)
        val today = LocalDate.now(rome)
        return when (d.toLocalDate()) {
            today -> "Oggi " + d.format(DateTimeFormatter.ofPattern("HH:mm"))
            today.minusDays(1) -> "Ieri"
            else -> d.format(DateTimeFormatter.ofPattern("dd/MM"))
        }
    }

    /** A DETERSIVI item: stock here · whether it can be ordered (pill on the right). */
    fun detRow(it: Item): View {
        val k = Catalog.judgeItem(it).kind
        val r = ui.row()
        r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        r.minimumHeight = ui.dp(68)
        r.addView(ui.photo(it.ean, it.name, 48, C.MUTED, 0xFFF1F4F8.toInt(), zoomable = false))
        val c = ui.col()
        c.addView(ui.text(it.name.ifEmpty { it.ean }, 15f, C.INK, ui.bold).lines(2))
        val stock = catalog?.info(it.ean)?.stock
        c.addView(ui.text(it.ean + (if (stock != null) " · Giacenza ${n(stock)}" else ""), 12f, C.MUTED).oneLine(), ui.lp(top = 3))
        r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
        val to = if (pick == null) routeDet(it.ean, Catalog.judgeItem(it)) else Route.To.HERE
        val (label, fg, fill) = if (to == Route.To.WEEKLY) Triple("Ordinabile", C.GREEN_INK, C.GREEN_SOFT)
            else if (to == Route.To.OFFICE) Triple("Lo ordina l'ufficio", C.MUTED, 0xFFEEF0F4.toInt()) else when (k) {
            Kind.ORDER -> Triple("Ordinabile", C.GREEN_INK, C.GREEN_SOFT)
            Kind.SUBSTITUTE -> Triple("Sostituito", C.BLUE_INK, C.BLUE_SOFT)
            Kind.NOT_AVAILABLE -> Triple("Non disponibile", C.AMBER_INK, C.AMBER_SOFT)
            Kind.URGENT_ONLY -> Triple("Solo urgenze", C.ORANGE, C.ORANGE_SOFT)
            Kind.DIRECT_ONLY -> Triple("Non ordinabile", C.MUTED, 0xFFEEF0F4.toInt())
            Kind.OUT -> Triple("Fuori assortimento", C.STONE_INK, C.STONE_SOFT)
            Kind.UNKNOWN -> Triple("", C.MUTED, 0)
        }
        // for a transfer it does not matter whether it can be ordered
        if (pick != null) r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
        else if (label.isNotEmpty()) r.addView(ui.text(label, 12f, fg, ui.bold).apply {
            background = ui.bg(fill, 999); setPadding(ui.dp(10), ui.dp(5), ui.dp(10), ui.dp(5))
        }, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))
        ui.tap(r, 0) { open(it.ean, it.name, true) }
        return r
    }

    /** Any other product the office publishes: department · barcode (stock of every store on its card). */
    fun otherRow(h: ProductHit): View {
        val r = ui.row()
        r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        r.minimumHeight = ui.dp(68)
        r.addView(ui.photo(h.ean, h.name, 48, C.MUTED, 0xFFF1F4F8.toInt(), zoomable = false))
        val c = ui.col()
        c.addView(ui.text(h.name.ifEmpty { h.ean }, 15f, C.INK, ui.bold).lines(2))
        val dept = h.dept.lowercase().replaceFirstChar { x -> x.uppercase() }
        c.addView(ui.text(listOf(h.ean, dept).filter { it.isNotEmpty() }.joinToString(" · "), 12f, C.MUTED).oneLine(), ui.lp(top = 3))
        r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
        ui.tap(r, 0) { open(h.ean, h.name, false) }
        return r
    }

    fun card(rows: List<View>): View {
        val c = ui.card(18)
        c.clipToOutline = true
        c.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        for ((i, v) in rows.withIndex()) { if (i > 0) c.addView(ui.divider(72)); c.addView(v) }
        return c
    }

    lateinit var lookup: Runnable
    fun paint() {
        body.removeAllViews()
        val q = field.text.toString().trim()
        clear.visibility = if (field.text.isEmpty()) View.GONE else View.VISIBLE
        if (q.length < 2) {
            chipBox.visibility = View.GONE
            val said = words.list()
            if (said.isNotEmpty()) {
                val h = ui.row()
                h.addView(ui.caption("Parole cercate"), ui.lp(w = 0, weight = 1f))
                val del = ui.text("Cancella", 13f, C.BLUE, ui.bold).apply { setPadding(ui.dp(8), ui.dp(8), ui.dp(2), ui.dp(8)); contentDescription = "Cancella le parole cercate" }
                ui.tap(del, 8) { words.clear(); api.recentWords = ""; paint() }
                h.addView(del)
                body.addView(h)
                body.addView(wordChips(said, resources.displayMetrics.widthPixels - ui.dp(32)) { w ->
                    field.setText(w); field.setSelection(field.text.length); hideKeyboard(field)
                    keepWords(); main.removeCallbacks(lookup); main.post(lookup)
                }, ui.lp(top = 4))
            }
            val hits = recent.list().filter { !detOnly || it.det }
            if (hits.isNotEmpty()) {
                body.addView(ui.caption("Articoli aperti"), ui.lp(top = if (said.isEmpty()) 8 else 20))
                body.addView(card(hits.map { h ->
                    val r = ui.row()
                    r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                    r.addView(ui.photo(h.ean, h.name, 44, C.MUTED, 0xFFF1F4F8.toInt(), zoomable = false))
                    val c = ui.col()
                    c.addView(ui.text(h.name.ifEmpty { h.ean }, 15f, C.INK, ui.bold).lines(2))
                    c.addView(ui.text(when_(h.at), 12f, C.MUTED).oneLine(), ui.lp(top = 3))
                    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
                    r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
                    ui.tap(r, 0) { open(h.ean, h.name, h.det) }
                    r
                }), ui.lp(top = 8))
            }
            body.addView(ui.text("Oppure premi il tasto giallo per leggere il codice a barre", 13f, C.FAINT).apply { gravity = Gravity.CENTER },
                ui.lp(top = 18))
            return
        }
        if (results != null) { chipBox.visibility = View.GONE; return results.show(q) }
        // the chips: how many in each
        chipBox.visibility = View.VISIBLE
        chips.removeAllViews()
        val labels = listOf("Tutti" to det.size + other.size, "DETERSIVI" to det.size, "Altri" to other.size)
        for ((i, p) in labels.withIndex()) {
            chips.addView(catChip(p.first, p.second, i == scope) { scope = i; paint() },
                ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = if (i == 0) 0 else 6))
        }
        val rows = ArrayList<View>()
        if (scope != 2) det.forEach { rows += detRow(it) }
        if (scope != 1) other.forEach { rows += otherRow(it) }
        if (note != "Cerco…" || rows.isNotEmpty()) {
            body.addView(ui.caption(when (rows.size) { 0 -> "Nessun articolo"; 1 -> "1 articolo"; else -> "${rows.size} articoli" }), ui.lp(top = 8))
        }
        if (rows.isNotEmpty()) body.addView(card(rows), ui.lp(top = 8))
        val tip = note ?: if (rows.isEmpty())
            (if (if (pick != null) NewTransfer.fullCode(q) else q.all { it.isDigit() }) "Premi Cerca per aprire questo codice" else "Prova con un'altra parola o con il codice a barre") else null
        if (tip != null) body.addView(ui.text(tip, 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 14))
    }

    // the DETERSIVI catalog at once, then every other product the office publishes (server)
    lookup = Runnable {
        val q = field.text.toString().trim()
        val n = ++asked
        if (q.length < 2) { det = emptyList(); other = emptyList(); note = null; paint(); return@Runnable }
        val local = catalog?.search(q, 30).orEmpty()
        det = local; other = emptyList(); note = "Cerco…"
        results?.find(q)
        paint()
        io.execute {
            val r = runCatching { api.searchProducts(q) }
            main.post {
                if (n != asked || !fullScreen) return@post
                other = r.getOrNull().orEmpty().filter { h -> local.none { Catalog.keys(it.ean).contains(h.ean) || it.ean.trimStart('0') == h.ean } }
                foundFor = if (r.isSuccess) q else ""
                note = if (r.isFailure && local.isEmpty()) "Senza connessione: si cerca solo nel catalogo DETERSIVI" else null
                if (results != null) results.others(q, other) else paint()
            }
        }
    }
    resume?.let { field.setText(it.q); field.setSelection(field.text.length); results?.find(it.q) }
    field.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(e: android.text.Editable?) {
            clear.visibility = if (e.isNullOrEmpty()) View.GONE else View.VISIBLE
            main.removeCallbacks(lookup); main.postDelayed(lookup, 300)
        }
    })
    // a barcode typed (or written by a scanner into the field) + Cerca = open it
    field.setOnEditorActionListener { _, actionId, event ->
        val enter = actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE ||
            (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
        if (!enter) return@setOnEditorActionListener false
        val q = field.text.toString().trim()
        if (pick != null) {
            // the last digits of a code are not a barcode: open only what is certain, else the list stays
            val hits = if (foundFor == q) det.map { it.ean to it.name } + other.map { it.ean to it.name } else emptyList()
            val code = NewTransfer.typedCode(q, hits.map { it.first })
            val name = hits.firstOrNull { it.first == code }?.second
            when {
                code == null -> { keepWords(); hideKeyboard(field); main.removeCallbacks(lookup); main.post(lookup) }
                name != null -> open(code, name, det.any { it.ean == code })
                else -> choose(code)
            }
        } else if (q.length >= 4 && q.all { it.isDigit() }) {
            val item = catalog?.find(q)
            if (item != null) open(item.ean, item.name, true) else open(q, "", false)
        } else { keepWords(); hideKeyboard(field); main.removeCallbacks(lookup); main.post(lookup) }
        true
    }

    showFull(root, dark = false) { leave() }          // the back key: the page underneath
    paint()
    resume?.let { st -> scroll.post { scroll.scrollTo(0, st.y) } }
    // the yellow key: the same result as on the page underneath (DETERSIVI card inside DETERSIVI, product card elsewhere)
    scanHook = { raw ->
        hideKeyboard(field)
        if (pick != null) choose(raw) else if (inDetersivi()) { render(); onScan(raw) } else showProduct(raw)
        true
    }
    if (resume != null) return hideKeyboard(field)
    field.requestFocus()
    field.post { showKeyboard(field) }
}

/** The searched words, as many on a line as fit in [width]. */
private fun MainActivity.wordChips(words: List<String>, width: Int, onPick: (String) -> Unit): View {
    val box = ui.col()
    var row: LinearLayout? = null
    var used = 0
    for (w in words) {
        val t = ui.text(w, 14f, C.INK, ui.bold).oneLine().apply {
            gravity = Gravity.CENTER; background = ui.bg(C.CARD, 19, C.LINE); setPadding(ui.dp(14), 0, ui.dp(14), 0); contentDescription = "Cerca $w"
        }
        ui.tap(t, 19) { onPick(w) }
        t.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val need = t.measuredWidth.coerceAtMost(width)
        val gap = ui.dp(8)
        if (row == null || used + gap + need > width) { row = ui.row(); used = need; box.addView(row, ui.lp(top = if (box.childCount == 0) 0 else 8)) } else used += gap + need
        row.addView(t, LinearLayout.LayoutParams(need, ui.dp(38)).apply { if (row.childCount > 0) marginStart = gap })
    }
    return box
}
