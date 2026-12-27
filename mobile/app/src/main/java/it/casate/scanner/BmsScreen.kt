package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * «Distribuzione BMS» screens (data and rules in Bms.kt), the whole app of a BMS warehouse scanner (design
 * «scanner-bms-分货设计稿», 2026-12-11):
 *
 *   Oggi     the orders the office sent (how far each one is) + how many stores are ready for the DDT
 *   Negozi   per store: what goes there, «Pronto per DDT» / «Mancano n articoli»
 *   Scan a product (anywhere) → one tile per store with its pieces: put them there, tap the tile (or «Messo tutto»)
 *   «Quantità diversa» changes the pieces at once · «Chiedi all'ufficio» writes to the office
 *   A store page: every product for it, ticked; «Pronto · fai il DDT» when all is put
 */
internal object BmsState {
    var view: BmsView? = null
    var at = 0L
    var busy = false
    var err: String? = null
    var flushing = false
    /** Redraws the BMS page on screen (order / store), null = a tab. */
    var page: (() -> Unit)? = null
    var queue: BmsQueue? = null
    /** The search on an order's page (null = closed) and the order it belongs to. */
    var q: String? = null
    var qOrder: Int? = null
    /** Transfers out of BMS the office decided, still to prepare (null = not known / older server). */
    var toPick: Int? = null
}

internal val MainActivity.isBms get() = api.store == Bms.STORE

private fun MainActivity.queue(): BmsQueue =
    BmsState.queue ?: BmsQueue({ api.bmsQueue }, { api.bmsQueue = it }).also { BmsState.queue = it }

/** Changes not sent yet. */
internal fun MainActivity.bmsWaiting(): Int = queue().size

/** Who did it: the name written on this scanner, else the scanner's name. */
private fun MainActivity.who(): String = api.counter.trim().ifEmpty { api.deviceName }.ifEmpty { "BMS" }.padEnd(2, '.')

private fun MainActivity.redraw() {
    if (sheet.isOpen) return
    val p = BmsState.page
    if (p != null) { if (BmsState.q.isNullOrBlank()) p() } else if (!fullScreen && !typing) render()
}

// ---------------------------------------------------------------- data
internal fun MainActivity.loadBms(force: Boolean = false) {
    if (BmsState.busy) return
    if (!force && System.currentTimeMillis() - BmsState.at < 30_000) return
    if (queue().size > 0) return flush()
    BmsState.busy = true
    io.execute {
        val r = runCatching { api.fetchBms() }
        // «Trasferimenti dal BMS» (2026-12-19): how many to prepare, for the line on Oggi
        val tp = if (r.isSuccess) runCatching { api.fetchTransfers().out.count { it.status == "approved" } }.getOrNull() else null
        main.post {
            if (r.isSuccess) BmsState.toPick = tp
            BmsState.busy = false
            BmsState.at = System.currentTimeMillis()
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e == null) { BmsState.view = r.getOrNull(); BmsState.err = null; offline = false }
            else BmsState.err = when {
                e is ApiError && e.status == 404 -> "Il server non ha ancora la distribuzione BMS: va aggiornato"
                e is ApiError -> e.message ?: e.code
                else -> "Serve la connessione: riprova con il Wi-Fi"
            }
            redraw()
        }
    }
}

/** Shows the change at once and sends it (in order, also after a restart without Wi-Fi). */
internal fun MainActivity.sendBms(t: BSplit, e: JSONObject) {
    val by = who()
    e.put("key", UUID.randomUUID().toString()).put("by", by)
    val next = Bms.apply(t, e, by) ?: return
    replace(next)
    queue().add(t.id, e)
    redraw()
    flush()
}

private fun replace(t: BSplit) {
    val v = BmsState.view ?: return
    BmsState.view = v.copy(open = v.open.map { if (it.id == t.id) t else it })
}

private fun MainActivity.flush() {
    val q = queue()
    if (BmsState.flushing || q.size == 0) return
    BmsState.flushing = true
    val (id, e) = q.items[0]
    io.execute {
        val r = runCatching { api.postBms(id, e) }
        main.post {
            BmsState.flushing = false
            val err = r.exceptionOrNull()
            if (err is ApiError && err.status == 401) return@post unpaired()
            if (err != null && err !is ApiError) { offline = true; return@post }          // no Wi-Fi: kept, sent later
            q.drop()
            offline = false
            if (err != null) {
                // the server said no (the office closed the order, a DDT made meanwhile…): its copy wins
                beep(Kind.UNKNOWN)
                v5.notice("Modifica non salvata", err.message ?: "Errore")
                BmsState.at = 0
                if (q.size == 0) loadBms(true) else flush()
                return@post
            }
            // the server's copy, once nothing else of this order is waiting
            r.getOrNull()?.let { s -> if (q.items.none { it.first == s.id }) { replace(s); redraw() } }
            if (q.size > 0) flush() else BmsState.at = System.currentTimeMillis()
        }
    }
}

internal fun bmsDay(s: String?) = s?.let { runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("dd/MM")) }.getOrNull() }

private fun wrapLp() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)

/** Per store, every open order: pieces, products, to put, ready, DDT made. */
internal data class StoreSum(val store: String, val pieces: Int, val products: Int, val todo: Int, val orders: Int, val ready: Int, val ddt: Int)

internal fun storeSums(v: BmsView): List<StoreSum> = listOf("1", "2", "3", "4", "5").mapNotNull { s ->
    val mine = v.open.mapNotNull { t -> t.store(s)?.takeIf { it.pieces > 0 } }
    if (mine.isEmpty()) null else StoreSum(s, mine.sumOf { it.pieces }, mine.sumOf { it.products }, mine.sumOf { it.todo }, mine.size,
        mine.count { it.readyBy != null || it.ddt != null }, mine.count { it.ddt != null })
}

// ---------------------------------------------------------------- scan → where it goes
/** A scan on any BMS page: the product's card (in this order first). */
internal fun MainActivity.bmsScan(raw: String, prefer: Int? = null) {
    val v = BmsState.view ?: run { beep(Kind.UNKNOWN); toast("Aspetta: sto caricando gli ordini"); loadBms(true); return }
    val hits = Bms.find(v, raw).sortedBy { if (it.first.id == prefer) 0 else 1 }
    if (hits.isEmpty()) { beep(Kind.UNKNOWN); toast("Non è in nessun ordine da distribuire"); return }
    beep(Kind.ORDER)
    val still = hits.filter { !it.first.done(it.second) }
    val pick = when {
        hits.size == 1 -> hits[0]
        still.size == 1 -> still[0]
        prefer != null && still.count { it.first.id == prefer } == 1 -> still.first { it.first.id == prefer }
        else -> null
    }
    if (pick != null) {
        if (pick.first.id == prefer) bmsItem(pick.first.id, pick.second.key) else showBmsOrder(pick.first.id, pick.second.key)
        return
    }
    val l0 = hits[0].second
    ui.choose("In più ordini", "Quale ordine?", ui.leadPhoto(l0.ean, l0.name), hits.map { (t, l) ->
        Opt(t.supplier, listOfNotNull(bmsDay(t.arrivedOn)?.let { "Arrivato $it" }, "${l.have} pz", if (t.done(l)) "già messo" else null).joinToString(" · "),
            Icons.BOX, C.BLUE, C.BLUE_SOFT) { showBmsOrder(t.id, l.key) }
    })
}

/** The product's card: one tile per store (tap = put there / not yet), «Resta in BMS», the two actions, «Messo tutto». */
internal fun MainActivity.bmsItem(id: Int, key: String) {
    val t0 = BmsState.view?.open?.firstOrNull { it.id == id } ?: return
    val l0 = t0.lines.firstOrNull { it.key == key } ?: return
    val sub = listOfNotNull(l0.ean.ifEmpty { null }, if (l0.pack > 1) "${l0.pack} pz/collo" else null).joinToString(" · ")
    val s = Sheet(ui, l0.name.ifEmpty { l0.ean }, sub, ui.leadPhoto(l0.ean, l0.name))
    val grid = ui.col()
    val foot = ui.col()
    fun cur() = BmsState.view?.open?.firstOrNull { it.id == id }
    lateinit var paint: () -> Unit
    paint = {
        val t = cur()
        val l = t?.lines?.firstOrNull { it.key == key }
        grid.removeAllViews()
        foot.removeAllViews()
        if (t != null && l != null) {
            grid.addView(ui.text("Arrivati ${l.arrived} pz" + (Bms.boxes(l.arrived, l.pack).takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "") +
                (l.counted?.let { " · contati $it" } ?: ""), 14f, if (l.counted != null) C.AMBER_INK else C.INK, ui.bold))
            grid.addView(ui.caption("Metti nei negozi"), ui.lp(top = 12))
            val cells = ArrayList<View>()
            for ((st, n) in l.alloc) {
                if (n <= 0) continue
                val on = t.placed(l.key, st)
                val locked = t.store(st)?.ddt != null
                val c = ui.col()
                c.background = ui.bg(if (on) 0xFFEFFAF4.toInt() else C.CARD, 18, if (on) C.GREEN else C.LINE, if (on) 2 else 1)
                c.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
                val hr = ui.row()
                hr.addView(ui.text(Bms.name(st), 13f, if (on) C.GREEN_INK else C.MUTED, ui.bold).apply { letterSpacing = 0.04f }.oneLine(), ui.lp(w = 0, weight = 1f))
                hr.addView(if (on) ui.iconBadge(Icons.CHECK, C.GREEN, Color.WHITE, 26, 15, 2.6f) else View(this).apply { background = ui.bg(Color.TRANSPARENT, 999, C.LINE2, 2) }, ui.fixed(26, 26))
                c.addView(hr)
                val nr = ui.row(Gravity.BOTTOM)
                nr.addView(ui.text("$n", 32f, C.INK, ui.bold).apply { includeFontPadding = false })
                nr.addView(ui.text(" pz", 15f, C.MUTED, ui.bold), wrapLp())
                c.addView(nr, ui.lp(top = 4))
                c.addView(ui.text(if (locked) "DDT già fatto" else Bms.boxes(n, l.pack).ifEmpty { " " }, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
                c.contentDescription = Bms.name(st)
                ui.tap(c, 18) {
                    if (locked) { toast("${Bms.name(st)}: il DDT è già stato fatto"); return@tap }
                    c.haptic()
                    sendBms(t, JSONObject().put("kind", if (on) "unplaced" else "placed").put("line", l.key).put("stores", JSONArray(listOf(st))))
                    paint()
                }
                cells.add(c)
            }
            val bms = ui.col()
            bms.background = ui.bg(0xFFF6F7FA.toInt(), 18, C.LINE)
            bms.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
            bms.addView(ui.text("RESTA IN BMS", 13f, C.FAINT, ui.bold).apply { letterSpacing = 0.04f }.oneLine())
            val br = ui.row(Gravity.BOTTOM)
            br.addView(ui.text("${l.bms}", 32f, if (l.bms > 0) C.INK else C.FAINT, ui.bold).apply { includeFontPadding = false })
            br.addView(ui.text(" pz", 15f, C.FAINT, ui.bold), wrapLp())
            bms.addView(br, ui.lp(top = 4))
            bms.addView(ui.text(Bms.boxes(l.bms, l.pack).ifEmpty { " " }, 12f, C.MUTED).oneLine(), ui.lp(top = 2))
            cells.add(bms)
            for (k in cells.indices step 2) {
                val r = ui.row(Gravity.TOP)
                r.addView(cells[k], ui.lp(w = 0, weight = 1f))
                if (k + 1 < cells.size) r.addView(cells[k + 1], ui.lp(w = 0, weight = 1f, start = 10)) else r.addView(View(this), ui.lp(w = 0, h = 1, weight = 1f, start = 10))
                grid.addView(r, ui.lp(top = if (k == 0) 8 else 10))
            }
            val acts = ui.row()
            acts.addView(ui.iconButton("Quantità diversa", Icons.ALERT, C.CARD, C.INK, outline = C.LINE2, size = 14f) { s.close(); bmsQty(id, key) }, ui.lp(w = 0, h = ui.dp(48), weight = 1f))
            acts.addView(ui.iconButton("Chiedi all'ufficio", Icons.CHAT, C.CARD, C.INK, outline = C.LINE2, size = 14f) { s.close(); bmsAsk(id, key) }, ui.lp(w = 0, h = ui.dp(48), weight = 1f, start = 10))
            grid.addView(acts, ui.lp(top = 14))
            val left = l.alloc.filter { (st, n) -> n > 0 && !t.placed(l.key, st) && t.store(st)?.ddt == null }.keys.toList()
            val pcs = l.alloc.filterKeys { it in left }.values.sum()
            if (left.isNotEmpty()) {
                foot.addView(ui.primary("Messo tutto · $pcs pz", C.GREEN, true, Icons.CHECK) {
                    sendBms(t, JSONObject().put("kind", "placed").put("line", l.key).put("stores", JSONArray(left)))
                    s.close()
                }, ui.lp(top = 12))
                foot.addView(ui.text("Tocca un negozio per segnarlo uno alla volta", 12f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
            } else foot.addView(ui.primary("Fatto", C.NAVY, true, Icons.CHECK) { s.close() }, ui.lp(top = 12))
        }
    }
    s.body.addView(grid)
    s.foot.addView(foot)
    paint()
    s.dialog.setOnDismissListener { BmsState.page?.invoke() }
    s.show()
    if (TestHook.open == "qty") { TestHook.open = null; main.postDelayed({ s.close(); bmsQty(id, key) }, 500) }
}

/** «Quantità diversa»: the pieces of every store and of BMS, changed here; they count at once. */
private fun MainActivity.bmsQty(id: Int, key: String) {
    val t = BmsState.view?.open?.firstOrNull { it.id == id } ?: return
    val l = t.lines.firstOrNull { it.key == key } ?: return
    val s = Sheet(ui, "Quantità diversa", "${l.name.ifEmpty { l.ean }} · arrivati ${l.arrived} pz", ui.leadPhoto(l.ean, l.name))
    val stores = t.stores.map { it.store }.filter { t.store(it)?.ddt == null || l.to(it) > 0 }
    val vals = LinkedHashMap<String, Int>().apply { for (st in stores) put(st, l.to(st)); put("bms", l.bms) }
    val total = ui.text("", 15f, C.INK, ui.bold)
    val warn = ui.text("", 13f, C.AMBER_INK)
    fun sum() = vals.values.sum()
    fun refresh() {
        total.text = "Contati ${sum()} pz"
        warn.text = if (sum() != l.arrived) "Il programma ne aspetta ${l.arrived}: l'ufficio vede la differenza" else "Stesso totale: cambia solo dove vanno"
        warn.setTextColor(if (sum() != l.arrived) C.AMBER_INK else C.MUTED)
    }
    s.body.addView(total)
    s.body.addView(warn, ui.lp(top = 2))
    for ((k, _) in vals) {
        val r = ui.row()
        r.setPadding(0, ui.dp(6), 0, ui.dp(6))
        val locked = k != "bms" && t.store(k)?.ddt != null
        val name = if (k == "bms") "Resta in BMS" else Bms.name(k)
        val lc = ui.col()
        lc.addView(ui.text(name, 15f, C.INK, ui.bold).oneLine())
        lc.addView(ui.text(if (locked) "DDT già fatto" else if (k == "bms") "in magazzino" else "il programma: ${l.to(k)} pz", 12f, C.MUTED).oneLine())
        r.addView(lc, ui.lp(w = 0, weight = 1f))
        if (locked) r.addView(ui.text("${vals[k]} pz", 16f, C.MUTED, ui.bold), wrapLp())
        else {
            val st = Stepper(ui, { vals[k] ?: 0 }, { n -> vals[k] = n }, 0, 40, 18f, name, { refresh() }, {})
            r.addView(st.view, LinearLayout.LayoutParams(ui.dp(132), ui.dp(40)))
        }
        s.body.addView(r, ui.lp(top = 6))
    }
    refresh()
    s.body.addView(ui.text("Vale subito: non serve la conferma dell'ufficio", 12f, C.MUTED), ui.lp(top = 10))
    s.buttons("Salva", C.BLUE, Icons.CHECK) {
        val max = maxOf(l.arrived * 2, l.arrived + 10)
        if (sum() > max) { toast("${sum()} pz: ne sono arrivati ${l.arrived}. Controlla il numero"); return@buttons }
        val a = JSONObject()
        for ((k, n) in vals) if (k != "bms") a.put(k, n)
        s.close()
        sendBms(t, JSONObject().put("kind", "qty").put("line", l.key).put("alloc", a).put("bms", vals["bms"] ?: 0))
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.dialog.setOnDismissListener { BmsState.page?.invoke() }
    s.show()
}

private fun MainActivity.textField(value: String, hint: String, multi: Boolean = false): EditText = EditText(this).apply {
    setText(value)
    this.hint = hint
    if (multi) { minLines = 2; maxLines = 4 } else setSingleLine()
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    textSize = 16f
    setTextColor(C.INK)
    background = ui.bg(C.CARD, 14, C.LINE2)
    setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
}

/** «Chiedi all'ufficio»: one line to the office about this product (it arrives in the program). */
private fun MainActivity.bmsAsk(id: Int, key: String) {
    val t = BmsState.view?.open?.firstOrNull { it.id == id } ?: return
    val l = t.lines.firstOrNull { it.key == key } ?: return
    val s = Sheet(ui, "Chiedi all'ufficio", l.name.ifEmpty { l.ean }, ui.leadPhoto(l.ean, l.name))
    val f = textField("", "Cosa c'è? (es. scatola rotta, colore diverso)", true)
    s.body.addView(f)
    s.buttons("Invia", C.BLUE, Icons.SEND) {
        val txt = f.text.toString().trim()
        if (txt.isEmpty()) { toast("Scrivi cosa c'è"); return@buttons }
        hideKeyboard(f)
        s.close()
        sendBms(t, JSONObject().put("kind", "note").put("line", l.key).put("text", txt.take(500)))
        toast("Inviato all'ufficio")
    }
    s.dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.dialog.setOnDismissListener { BmsState.page?.invoke() }
    s.show()
    f.requestFocus()
    f.post { showKeyboard(f) }
}
