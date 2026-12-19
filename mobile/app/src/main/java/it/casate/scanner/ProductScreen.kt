package it.casate.scanner

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Scanning outside a module (2026-12-08): every module shows its own scan result (DETERSIVI = the DETERSIVI card);
 * on the home, in «Ordini e arrivi», «Altri fornitori» and «Ufficio» a scan opens the «Scheda prodotto»: any
 * product, its price and the stock of every store (published by the purchasing program each day; offline the
 * DETERSIVI catalog gives this store's numbers). The raised «Scansiona» button opens the scan page and starts the
 * scanner like the yellow key.
 */
/** The modules' own pages: a scan there opens that module's result. */
internal fun MainActivity.inDetersivi() = tab == MainActivity.Tab.SCAN || tab == MainActivity.Tab.LIST || tab == MainActivity.Tab.TASKS ||
    tab == MainActivity.Tab.VOLANTINO || tab == MainActivity.Tab.HISTORY

private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)

// ---------------------------------------------------------------- scan page
/** The scan window: corner brackets, a sweeping laser, green and a tick when a code is read. */
private class ScanWindow(ctx: android.content.Context, private val px: Float) : View(ctx) {
    var sweep = 0f
    var ok = 0f
    private val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 5 * px }
    private val laser = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x22FFFFFF }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val l = 34 * px
        val col = blend(0xFF7FB2FF.toInt(), 0xFF35D07F.toInt(), ok)
        corner.color = col
        val pad = corner.strokeWidth / 2
        // four corners (L shapes, round caps)
        for ((x, y, dx, dy) in listOf(Quad(pad, pad, 1f, 1f), Quad(w - pad, pad, -1f, 1f), Quad(pad, h - pad, 1f, -1f), Quad(w - pad, h - pad, -1f, -1f))) {
            c.drawLine(x, y, x + dx * l, y, corner)
            c.drawLine(x, y, x, y + dy * l, corner)
        }
        // a faint barcode in the middle
        val bx = w * 0.22f
        val bw = w * 0.56f
        var x = bx
        var k = 0
        val widths = floatArrayOf(3f, 1f, 2f, 1f, 1f, 3f, 1f, 2f, 2f, 1f, 3f, 1f, 1f, 2f, 1f, 3f, 2f, 1f)
        while (x < bx + bw) {
            val bwid = widths[k % widths.size] * 2.2f * px
            if (k % 2 == 0) c.drawRect(x, h * 0.34f, x + bwid, h * 0.66f, bars)
            x += bwid + 2.2f * px
            k++
        }
        // the laser
        if (ok < 1f) {
            val y = h * (0.12f + 0.76f * sweep)
            glow.shader = LinearGradient(0f, y - 26 * px, 0f, y, 0x00FF5A5A, 0x55FF5A5A, Shader.TileMode.CLAMP)
            c.drawRect(14 * px, y - 26 * px, w - 14 * px, y, glow)
            laser.shader = LinearGradient(14 * px, 0f, w - 14 * px, 0f, intArrayOf(0x00FF4D4D, 0xFFFF4D4D.toInt(), 0x00FF4D4D), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(14 * px, y - 1.5f * px, w - 14 * px, y + 1.5f * px, 2 * px, 2 * px, laser)
        }
    }

    private data class Quad(val x: Float, val y: Float, val dx: Float, val dy: Float)
    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 0xFF) + ((b shr s and 0xFF) - (a shr s and 0xFF)) * t).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

/**
 * The «Scansiona» page. typing = opened from the search button of the home: the field is open with the keyboard.
 * The field takes a barcode or a name (2026-12-10, the store): while typing, the scan window steps aside so the
 * keyboard never covers the field, and the products found are listed under it.
 */
internal fun MainActivity.showScanPage(typing: Boolean = false) {
    // searching by name / code has its own light page now (2026-12-10, the store: «white board, black frame»)
    if (typing) return showSearchPage(inDetersivi())
    val root = FrameLayout(this)
    root.setBackgroundColor(C.NAVY)
    val col = ui.col()
    col.gravity = Gravity.CENTER_HORIZONTAL
    col.setPadding(ui.dp(20), ui.dp(14), ui.dp(20), ui.dp(24))
    // top: close
    val top = ui.row()
    val close = ui.iconBadge(Icons.CLOSE, 0x22FFFFFF, Color.WHITE, 44, 22, 2.4f)
    close.contentDescription = "Chiudi"
    ui.tap(close, 999, true) { DataWedge.softScan(this, false); render() }
    top.addView(close, ui.fixed(44, 44))
    top.addView(View(this), ui.lp(w = 0, h = 1, weight = 1f))
    top.addView(ui.chip(store, Color.WHITE, 0x22FFFFFF, 12f))
    col.addView(top, ui.lp())
    val title = ui.text("Scansiona un prodotto", 26f, Color.WHITE, ui.bold).apply { gravity = Gravity.CENTER }
    col.addView(title, ui.lp(top = 28))
    val hint = ui.text("Punta lo scanner sul codice a barre", 14f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }
    col.addView(hint, ui.lp(top = 6))
    // the window
    val win = ScanWindow(this, ui.dpf(1f))
    val frame = FrameLayout(this)
    frame.addView(win, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    val tick = ui.iconBadge(Icons.CHECK, 0xFF35D07F.toInt(), Color.WHITE, 72, 40, 3.2f).apply { alpha = 0f; scaleX = 0.4f; scaleY = 0.4f }
    frame.addView(tick, FrameLayout.LayoutParams(ui.dp(72), ui.dp(72), Gravity.CENTER))
    col.addView(frame, LinearLayout.LayoutParams(ui.dp(280), ui.dp(220)).apply { topMargin = ui.dp(36) })
    val sweep = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1500; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; interpolator = PathInterpolator(0.45f, 0f, 0.55f, 1f)
        addUpdateListener { win.sweep = it.animatedValue as Float; win.invalidate() }
    }
    win.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { sweep.start() }
        override fun onViewDetachedFromWindow(v: View) { sweep.cancel() }
    })
    // the big round trigger (like the yellow key)
    val pulse = View(this).apply { background = ui.circle(0x334C8DFF) }
    val trig = FrameLayout(this)
    trig.addView(pulse, FrameLayout.LayoutParams(ui.dp(104), ui.dp(104), Gravity.CENTER))
    val btn = FrameLayout(this).apply { background = ui.circle(C.BLUE); elevation = ui.dpf(10f) }
    btn.addView(ui.icon(Icons.SCAN, Color.WHITE, 36, 2.4f), FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.CENTER))
    btn.contentDescription = "Avvia la scansione"
    trig.addView(btn, FrameLayout.LayoutParams(ui.dp(84), ui.dp(84), Gravity.CENTER))
    col.addView(trig, LinearLayout.LayoutParams(ui.dp(110), ui.dp(110)).apply { topMargin = ui.dp(36) })
    val trigHint = ui.text("Tocca per scansionare, o premi il tasto giallo", 13f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }
    col.addView(trigHint, ui.lp(top = 6))
    val breathe = ValueAnimator.ofFloat(0.85f, 1.12f).apply {
        duration = 1100; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; interpolator = PathInterpolator(0.4f, 0f, 0.6f, 1f)
        addUpdateListener { val v = it.animatedValue as Float; pulse.scaleX = v; pulse.scaleY = v; pulse.alpha = 1.4f - v }
    }
    trig.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { breathe.start() }
        override fun onViewDetachedFromWindow(v: View) { breathe.cancel() }
    })
    fun fire() {
        btn.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).withEndAction { btn.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(EASE).start() }.start()
        btn.haptic()
        DataWedge.softScan(this)
    }
    ui.tap(btn, 999, true) { fire() }
    // type the code or a name (a label that does not read, or no barcode at hand)
    val spacer = View(this)
    col.addView(spacer, ui.lp(h = 0, weight = 1f))
    val typed = EditText(this).apply {
        setHint("Nome o codice a barre")
        setHintTextColor(C.ON_NAVY_MUTED)
        setTextColor(Color.WHITE)
        textSize = 16f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        setSingleLine()
        background = ui.bg(0x1FFFFFFF, 16, 0x33FFFFFF)
        setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
    }
    // a tap = the search page (light, with recent searches); the field here is only its door
    typed.isFocusable = false
    typed.isFocusableInTouchMode = false
    typed.isCursorVisible = false
    typed.setOnClickListener { DataWedge.softScan(this, false); showSearchPage(inDetersivi()) }
    col.addView(typed, ui.lp(top = 10))
    val found = ui.col()
    val foundBox = ScrollView(this).apply { addView(found); visibility = View.GONE; isVerticalScrollBarEnabled = false }
    col.addView(foundBox, ui.lp(h = 0, weight = 1f, top = 10))
    root.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    // typing: the scan window steps aside, the field goes up under the title (the keyboard covers only the lower half)
    val scanParts = listOf(hint, frame, trig, trigHint, spacer)
    fun searchMode(on: Boolean) {
        for (v in scanParts) v.visibility = if (on) View.GONE else View.VISIBLE
        foundBox.visibility = if (on) View.VISIBLE else View.GONE
        title.text = if (on) "Cerca un prodotto" else "Scansiona un prodotto"
        (title.layoutParams as LinearLayout.LayoutParams).topMargin = ui.dp(if (on) 12 else 28)
        if (on) DataWedge.softScan(this, false)
    }
    typed.setOnFocusChangeListener { _, has -> if (has) searchMode(true) else if (typed.text.isBlank()) searchMode(false) }

    var done = false
    fun got(raw: String) {
        if (done) return
        done = true
        DataWedge.softScan(this, false)
        sweep.cancel()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            addUpdateListener { win.ok = it.animatedValue as Float; win.invalidate() }
            start()
        }
        tick.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        hint.text = raw
        main.postDelayed({ if (inDetersivi()) { render(); onScan(raw) } else showProduct(raw) }, 420)
    }
    // products found while typing: the DETERSIVI catalog at once (with «Ordinabile», «Non in Griglia · solo urgenze»…
    // like the old search of the home, 2026-12-10 the store: «you see at once what can be ordered»), then every other
    // product the office publishes (server)
    var asked = 0
    fun openHit(ean: String, det: Boolean) {
        hideKeyboard(typed)
        DataWedge.softScan(this, false)
        if (det) { tab = MainActivity.Tab.SCAN; render(); openItem(ean) } else showProduct(ean)
    }
    fun showFound(q: String, det: List<Item>, other: List<ProductHit>, note: String?) {
        found.removeAllViews()
        if (q.length >= 2 && note != "Cerco…") {
            val n = det.size + other.size
            found.addView(ui.text(when (n) { 0 -> "Nessun articolo"; 1 -> "1 articolo"; else -> "$n articoli" }, 12f, C.ON_NAVY_MUTED, ui.bold), ui.lp(top = 4))
        }
        if (det.isNotEmpty() || other.isNotEmpty()) {
            val c = ui.col()
            c.background = ui.bg(C.CARD, 16, C.LINE)
            c.setPadding(ui.dp(10), ui.dp(2), ui.dp(6), ui.dp(2))
            var k = 0
            for (it in det) {
                if (k++ > 0) c.addView(ui.divider(60))
                c.addView(searchRow(it) { openHit(it.ean, true) })
            }
            for (h in other) {
                if (k++ > 0) c.addView(ui.divider(60))
                val r = ui.row()
                r.setPadding(ui.dp(2), ui.dp(10), ui.dp(2), ui.dp(10))
                r.minimumHeight = ui.dp(68)
                r.addView(ui.photo(h.ean, h.name, 48, C.MUTED, zoomable = false))
                val t = ui.col()
                t.addView(ui.text(h.name.ifEmpty { h.ean }, 15f, C.INK, ui.medium).lines(2))
                if (h.dept.isNotEmpty()) t.addView(ui.text(h.dept.lowercase().replaceFirstChar { x -> x.uppercase() }, 12f, C.MUTED, ui.bold).oneLine(), ui.lp(top = 4))
                t.addView(ui.codeText(h.ean), ui.lp(top = 2))
                r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
                r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
                ui.tap(r, 12) { openHit(h.ean, false) }
                c.addView(r)
            }
            found.addView(c, ui.lp(top = 6))
        }
        val tip = note ?: if (det.isEmpty() && other.isEmpty() && q.length >= 2)
            (if (q.all { it.isDigit() }) "Premi Cerca per aprire questo codice" else "Prova con un'altra parola o con il codice a barre") else null
        if (tip != null) found.addView(ui.text(tip, 13f, C.ON_NAVY_MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    }
    val lookup = Runnable {
        val q = typed.text.toString().trim()
        val n = ++asked
        if (q.length < 2) { showFound(q, emptyList(), emptyList(), null); return@Runnable }
        val local = catalog?.search(q, 30).orEmpty()
        showFound(q, local, emptyList(), "Cerco…")
        io.execute {
            val r = runCatching { api.searchProducts(q) }
            main.post {
                if (n != asked || !fullScreen) return@post
                val far = r.getOrNull().orEmpty().filter { h -> local.none { Catalog.keys(it.ean).contains(h.ean) || it.ean.trimStart('0') == h.ean } }
                showFound(q, local, far, if (r.isFailure && local.isEmpty()) "Senza connessione: si cerca solo nel catalogo DETERSIVI" else null)
            }
        }
    }
    typed.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(e: android.text.Editable?) { main.removeCallbacks(lookup); main.postDelayed(lookup, 300) }
    })
    typed.setOnEditorActionListener { _, _, _ ->
        val q = typed.text.toString().trim()
        if (q.length >= 4 && q.all { it.isDigit() }) got(q) else main.post(lookup)
        true
    }
    showFull(root, dark = true) { DataWedge.softScan(this, false); render() }     // the same as ✕
    window.statusBarColor = C.NAVY
    scanHook = { raw -> got(raw); true }
    if (typing) {
        searchMode(true)
        typed.requestFocus()
        typed.post { showKeyboard(typed) }
    } else main.postDelayed({ if (!done && fullScreen) DataWedge.softScan(this) }, 350)
}

// ---------------------------------------------------------------- product card
internal fun MainActivity.showProduct(raw: String) {
    if (isFinishing || isDestroyed) return       // a late scan / timer after the app was closed
    val ean = Catalog.keys(raw).firstOrNull() ?: raw.trim()
    val item = catalog?.find(raw)
    val info = catalog?.info(raw)
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("Scheda prodotto", store, C.MUTED) { render() })
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(24))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    // on one screen down to the stock of the stores (the rest by scrolling, 2026-12-19)
    var stockCard: View? = null

    fun paint(card: ProductCard?, state: String) {
        body.removeAllViews()
        val name = card?.name?.ifEmpty { null } ?: item?.name?.ifEmpty { null } ?: "Prodotto"
        // hero: photo, name, barcode, department
        val hero = ui.card(22)
        hero.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14))
        val hr = ui.row(Gravity.TOP)
        hr.addView(ui.photo(ean, name, 96, C.MUTED), ui.fixed(96, 96))
        val ht = ui.col()
        // department · supplier on the small blue line above the name, as on «Nuovo trasferimento» (2026-12-19, the
        // store: the «FORNITORE» row under the barcode spoilt the card and cut the name in half): up to two lines, whole
        val full = card?.supplier?.trim()?.ifEmpty { null }
        val supplier = full?.let { shortSupplier(it) }
        val old = !Fit.enabled        // screenshots «before» (test app): the row of 2026-12-18
        val bottomRow = Fit.supplierBelow
        val kicker = listOfNotNull(card?.dept?.ifEmpty { null }, supplier?.takeIf { !bottomRow && !old }).joinToString(" · ")
        if (kicker.isNotEmpty()) ht.addView(ui.text(kicker.uppercase(), 11f, C.BLUE_INK, ui.bold).apply { letterSpacing = 0.06f }.lines(2))
        ht.addView(ui.text(name, 18f, C.INK, ui.bold).lines(3), ui.lp(top = 2))
        ht.addView(ui.codeText(ean), ui.lp(top = 4))
        if (old) full?.let { ht.addView(factRow("FORNITORE", it, C.FAINT), ui.lp(top = 6)) }
        // purchase price (manager scanners only, violet like «⇄ GESTIONE») under the barcode (2026-12-18)
        card?.cost?.takeIf { isManager }?.let { ht.addView(factRow("ACQUISTO", costText(it), C.VIOLET), ui.lp(top = 6)) }
        hr.addView(ht, ui.lp(w = 0, weight = 1f, start = 14))
        hero.addView(hr)
        // price
        val price = card?.price ?: info?.price
        val promo = card?.promo ?: info?.promoPrice
        if (price != null || promo != null) {
            val pr = ui.row(Gravity.BOTTOM)
            if (promo != null && promo > 0) {
                pr.addView(ui.num(eur(promo), 26f, C.RED_INK))
                pr.addView(ui.struck(ui.text(eur(price), 14f, C.MUTED)), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8, bottom = 3))
                (card?.promoEnd ?: info?.promoEnd)?.takeIf { it.length >= 10 }?.let {
                    // the chip takes the room left and gives way first (2026-12-19: on a narrow screen «COLLO 6 pz» was cut)
                    val till = "fino al ${it.substring(8, 10)}/${it.substring(5, 7)}"
                    val chip = ui.chip("OFFERTA $till", C.RED_INK, C.RED_SOFT, 10f).oneLine()
                    // no room for all of it: only the date (never «OFFERTA fino al 2…»)
                    chip.post { if ((chip.layout?.getEllipsisCount(0) ?: 0) > 0) chip.text = till.replaceFirstChar { c -> c.uppercase() } }
                    val cf = FrameLayout(this)
                    cf.addView(chip, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM))
                    pr.addView(cf, ui.lp(w = 0, weight = 1f, start = 8, bottom = 3))
                }
            } else pr.addView(ui.num(eur(price), 26f, C.INK))
            // pieces per box in the empty space at the right of the price (2026-12-12)
            boxSize(ean, card)?.let { p ->
                if (pr.childCount > 0 && pr.getChildAt(pr.childCount - 1) !is FrameLayout) pr.addView(View(this), ui.lp(w = 0, weight = 1f))
                pr.addView(packTag(p), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8, bottom = 3))
            }
            hero.addView(pr, ui.lp(top = 12))
        } else boxSize(ean, card)?.let { p ->
            val pr = ui.row()
            pr.addView(View(this), ui.lp(w = 0, weight = 1f))
            pr.addView(packTag(p))
            hero.addView(pr, ui.lp(top = 10))
        }
        // the other way to show it (screenshots, --es sup below): a row of its own at the bottom of the card, the whole width
        if (bottomRow && supplier != null) {
            hero.addView(ui.divider(), ui.lp(top = 12))
            val sr = ui.row(Gravity.CENTER_VERTICAL)
            sr.addView(ui.text("Fornitore", 12f, C.MUTED), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
            sr.addView(ui.text(supplier, 14f, C.INK, ui.bold).lines(2).apply { gravity = Gravity.END }, ui.lp(w = 0, weight = 1f, start = 12))
            hero.addView(sr, ui.lp(top = 10))
        }
        body.addView(hero, ui.lp(top = 6))

        // stock of every store
        val rows: List<StoreQty> = card?.stock ?: run {
            val mine = info?.stock?.let { listOf(StoreQty(api.store, store, it, true)) }.orEmpty()
            mine + info?.others.orEmpty().map { StoreQty(-1, it.first, it.second, false) }
        }
        val h = ui.row()
        h.addView(ui.caption("Giacenza nei negozi"), ui.lp(w = 0, weight = 1f))
        (card?.dataDate ?: catalog?.dataDate)?.takeIf { it.length == 10 }?.let { h.addView(ui.text("dati del ${it.substring(8, 10)}/${it.substring(5, 7)}", 12f, C.FAINT)) }
        body.addView(h, ui.lp(top = 18))
        val sc = ui.card(20)
        stockCard = sc
        sc.setPadding(ui.dp(14), ui.dp(4), ui.dp(14), ui.dp(4))
        if (rows.isEmpty()) sc.addView(ui.text(when (state) {
            "loading" -> "Caricamento…"
            "offline" -> "Serve la connessione per vedere gli altri negozi"
            else -> "Non ancora pubblicato dall'ufficio acquisti"
        }, 14f, C.MUTED).apply { setPadding(0, ui.dp(14), 0, ui.dp(14)) })
        val top = rows.maxOfOrNull { it.qty }?.takeIf { it > 0 } ?: 1.0
        for ((k, s) in rows.withIndex()) {
            if (k > 0) sc.addView(ui.divider())
            val r = ui.row()
            r.minimumHeight = ui.dp(52)
            val nm = ui.col()
            nm.addView(ui.text(s.name, 15f, C.INK, if (s.mine) ui.bold else ui.medium).oneLine())
            if (s.mine) nm.addView(ui.text("Questo negozio", 11f, C.BLUE_INK, ui.bold).oneLine())
            // pieces sold there in the last 30 days (every product, 2026-12-10: is it worth asking them for some?)
            card?.takeIf { it.salesMonth != null }?.let { c ->
                val d = c.sales.firstOrNull { it.code == s.code }?.d30 ?: 0.0
                nm.addView(ui.text("venduti 30 gg: ${n(d)}", 11f, C.MUTED).oneLine(), ui.lp(top = 1))
            }
            r.addView(nm, ui.lp(w = ui.dp(128)))
            // bar
            val track = FrameLayout(this)
            track.background = ui.bg(C.CANVAS, 6)
            val fill = View(this).apply { background = ui.bg(if (s.qty <= 0) C.LINE2 else if (s.mine) C.BLUE else 0xFF9DB7E8.toInt(), 6); pivotX = 0f }
            val frac = (s.qty / top).coerceIn(0.0, 1.0).toFloat()
            track.addView(fill, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, ui.dp(10)))
            fill.scaleX = 0f
            fill.post { fill.animate().scaleX(maxOf(frac, if (s.qty > 0) 0.04f else 0f)).setDuration(420).setStartDelay(60L * k).setInterpolator(EASE).start() }
            r.addView(track, ui.lp(w = 0, h = ui.dp(10), weight = 1f, start = 8))
            r.addView(ui.num(n(s.qty) + " pz", 15f, if (s.qty <= 0) C.RED_INK else C.INK).apply { gravity = Gravity.END }, ui.lp(w = ui.dp(76)))
            sc.addView(r)
        }
        body.addView(sc, ui.lp(top = 8))

        // this store: sold, on the way (DETERSIVI: the catalog; any other product: the published sales, 2026-12-10)
        val local = info ?: card?.let { Products.storeInfo(it) }
        if (info == null && local != null) {
            val m = local.months.orEmpty()
            val st = ui.stats(listOfNotNull(
                local.sold30?.let { Stat("Venduti 30 gg", n(it), "pz") },
                Stat("Ultimi 12 mesi", n(m.sum()), "pz"),
                InStore.monthAvg(m)?.let { Stat("Media al mese", n(Math.round(it).toDouble()), "pz") },
            ))
            body.addView(st, ui.lp(top = 12))
            body.addView(navRow(Icons.CLOCK, C.BLUE_INK, C.BLUE_SOFT, "Vendite mese per mese", "Anche l'anno prima · $store") {
                showInStore(ean, name, local, null, salesOnly = true) { showProduct(raw) }
            }, ui.lp(top = 8))
        }
        if (info != null) {
            val st = ui.stats(listOfNotNull(
                Stat("Venduti 30 gg", n(info.sold30), "pz"),
                info.transitBoxes?.takeIf { it > 0 }?.let { Stat("In arrivo", n(it), colli(it.toInt())) },
                info.lastSaleDays?.let { Stat("Ultima vendita", if (it == 0) "oggi" else "$it", if (it == 0) "" else "gg fa") },
            ))
            body.addView(st, ui.lp(top = 12))
            // the whole story of this store: sales month by month (and a year earlier), arrivals, stock check
            if (info.months != null || info.arrivals.isNotEmpty()) body.addView(navRow(Icons.CLOCK, C.BLUE_INK, C.BLUE_SOFT,
                "Vendite e arrivi", "Mese per mese, anche l'anno prima · $store") {
                showInStore(ean, name, info, item?.pack ?: info.pack) { showProduct(raw) }
            }, ui.lp(top = 8))
        }
        // on its way in an order of «Ordini e arrivi»
        arrivals?.open?.filter { o -> o.items.any { Catalog.keys(it.ean).firstOrNull() == ean } }?.take(3)?.forEach { o ->
            val l = o.items.first { Catalog.keys(it.ean).firstOrNull() == ean }
            val r = ui.row()
            r.background = ui.bg(C.TEAL_SOFT, 16)
            r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            r.addView(ui.icon(Icons.TRUCK, C.TEAL, 20, 2.2f), ui.fixed(20, 20))
            r.addView(ui.text("In arrivo da ${o.supplier}: ${n(l.boxes)} ${colli(l.boxes.toInt())}" + (o.booking?.let { " · " + Arrivals.day(it.date) } ?: ""),
                14f, C.TEAL, ui.bold).lines(2), ui.lp(w = 0, weight = 1f, start = 10))
            body.addView(r, ui.lp(top = 10))
        }
        // DETERSIVI: open its own card
        if (item != null) {
            val r = ui.row()
            r.background = ui.bg(C.CARD, 18, C.LINE)
            r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
            r.addView(ui.iconBadge(Icons.BOTTLE, C.BLUE_SOFT, C.BLUE_INK, 40, 20, 2.2f), ui.fixed(40, 40))
            val t = ui.col()
            t.addView(ui.text("È un articolo DETERSIVI", 15f, C.INK, ui.bold).oneLine())
            t.addView(ui.text("Apri la sua scheda per ordinarlo", 12f, C.MUTED).oneLine(), ui.lp(top = 1))
            r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
            r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f))
            ui.tap(r, 18) { tab = MainActivity.Tab.SCAN; render(); openItem(raw) }
            body.addView(r, ui.lp(top = 14))
        }
        if (card == null && item == null && state != "loading") body.addView(ui.text(
            if (state == "offline") "Senza connessione: si vede solo quello che c'è nel catalogo DETERSIVI." else "Questo codice non è nel catalogo: controlla di averlo letto bene.",
            13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 16))
    }

    paint(null, "loading")
    showFull(fitted(root) { stockCard }, dark = false) { render() }        // the page underneath (Oggi, Ordini, Ufficio…)
    beep(if (item != null) Kind.ORDER else Kind.UNKNOWN)
    // another scan on this page: the next product
    scanHook = { r -> showProduct(r); true }
    io.execute {
        val r = runCatching { api.fetchProduct(ean) }
        main.post {
            if (!fullScreen) return@post
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            paint(r.getOrNull(), if (e != null) "offline" else "done")
        }
    }
}

/** «FORNITORE  GD PETSHOP SRL»: a small label (fixed width, so the values line up) and the value on one line. */
private fun MainActivity.factRow(label: String, value: String, labelColor: Int): View {
    val r = ui.row(Gravity.CENTER_VERTICAL)
    r.addView(ui.text(label, 9.5f, labelColor, ui.bold).apply { letterSpacing = 0.07f }.oneLine(), ui.lp(w = ui.dp(64)))
    r.addView(ui.text(value, 13f, C.INK, ui.medium).oneLine(), ui.lp(w = 0, weight = 1f))
    return r
}

/** Purchase price: «€ 5,00», three decimals only when the ERP has them («€ 5,865»). */
internal fun costText(v: Double): String {
    val three = Math.round(v * 1000) % 10 != 0L
    return "€ " + String.format(java.util.Locale.ITALY, if (three) "%.3f" else "%.2f", v)
}

/** «12 pz / collo»: small, quiet, at the right of the price on the product card. */
internal fun MainActivity.packTag(p: Double): View {
    val c = ui.col()
    c.gravity = Gravity.END
    c.addView(ui.text("COLLO", 10f, C.MUTED, ui.bold).apply { letterSpacing = 0.06f; gravity = Gravity.END })
    c.addView(ui.num("${n(p)} pz", 16f, C.INK).apply { gravity = Gravity.END })
    return c
}
