package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Manager scanners (2026-12-12, the office: «a manager account that can switch to every store and BMS: wherever the
 * manager goes, they switch to that store»). Paired from the purchasing program as «管理设备» with the stores it may use.
 *
 *   First start: «In quale negozio sei?» — one card per store (and BMS) with what is waiting there
 *   Oggi: the store's name (▾) is the switch button, the line under it says «Gestione · <name>» (design «方案 A»:
 *         no extra bar, nothing taken from the page); inner pages show a small «MA MARLIA ▾» chip
 *   Switching with unsent list changes: send them first, or keep them on the scanner under that store
 *   The first time the app comes back on another day: «Sei ancora a MARLIA?»
 * What the device does counts for the chosen store (Api sends X-Store); the office sees every switch.
 */
data class StoreLine(
    val store: Int,
    val listStatus: String,
    val items: Int,
    val boxes: Int,
    val submittedAt: Long,
    val toPick: Int,
    val toReceive: Int,
    val bmsOpen: Int,
    val bmsTodo: Int,
)

internal object ManagerState {
    var lines: List<StoreLine>? = null
    var at = 0L
    var busy = false

    fun name(code: Int) = if (code == Bms.STORE) "BMS · Magazzino" else Api.STORES[code] ?: "Negozio $code"
    fun short(code: Int) = if (code == Bms.STORE) "BMS" else Bms.short("$code")

    /** One short line of what is going on in a store (from GET /api/scanner/stores). */
    fun summary(l: StoreLine?, pendingHere: Int, day: (Long) -> String): String {
        if (l == null) return if (pendingHere > 0) "$pendingHere modifiche non inviate" else ""
        val parts = mutableListOf<String>()
        if (l.store == Bms.STORE) {
            parts += if (l.bmsOpen == 0) "Nessun ordine da distribuire" else "${l.bmsOpen} " + (if (l.bmsOpen == 1) "ordine" else "ordini") + " da distribuire"
        } else {
            parts += when {
                l.listStatus == "submitted" && l.submittedAt > 0 -> "Lista inviata ${day(l.submittedAt)}"
                l.items == 0 -> "Lista vuota"
                else -> "Lista: ${l.items} " + (if (l.items == 1) "articolo" else "articoli")
            }
            if (l.toPick > 0) parts += "${l.toPick} da preparare"
            if (l.toReceive > 0) parts += "${l.toReceive} da ricevere"
        }
        if (pendingHere > 0) parts += "$pendingHere non inviate"
        return parts.joinToString(" · ")
    }
}

internal val MainActivity.isManager get() = api.isManager

/** Loads the per-store lines (choose / switch screens) in the background, then `then` on the main thread. */
internal fun MainActivity.loadStoreLines(then: () -> Unit) {
    if (ManagerState.busy) return
    ManagerState.busy = true
    io.execute {
        val r = runCatching { api.fetchStores() }
        main.post {
            ManagerState.busy = false
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e == null) { ManagerState.lines = r.getOrThrow(); ManagerState.at = System.currentTimeMillis() }
            then()
        }
    }
}

private fun MainActivity.storeBadge(code: Int, size: Int, on: Boolean = false): View =
    ui.text(ManagerState.short(code), if (code == Bms.STORE) 13f else 16f, if (on) Color.WHITE else if (code == Bms.STORE) C.BLUE_INK else C.VIOLET_INK, ui.bold).apply {
        gravity = Gravity.CENTER
        background = ui.bg(if (on) C.VIOLET_INK else if (code == Bms.STORE) C.BLUE_SOFT else C.VIOLET_SOFT, 13)
        layoutParams = LinearLayout.LayoutParams(ui.dp(size), ui.dp(size))
    }

/** Oggi of a manager scanner: the store's letters on violet with a small ⇄ (a store scanner never has it). */
internal fun MainActivity.managerBadge(): View {
    val f = android.widget.FrameLayout(this)
    f.addView(storeBadge(api.store, 44).apply { layoutParams = android.widget.FrameLayout.LayoutParams(ui.dp(44), ui.dp(44)) })
    val b = ui.iconBadge(Icons.SWAP, C.VIOLET_INK, Color.WHITE, 20, 12, 2.4f)
    f.addView(b, android.widget.FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.BOTTOM or Gravity.END))
    f.layoutParams = LinearLayout.LayoutParams(ui.dp(50), ui.dp(50))
    f.contentDescription = "Menu dello scanner"
    return f
}

/** The stores the device may use, the office's order (stores first, BMS last as on the desktop program). */
private fun MainActivity.myStores(): List<Int> = api.stores.ifEmpty { listOf(1, 2, 3, 4, 5, 0) }

/**
 * «In quale negozio sei?»: the page of a manager scanner that has not chosen a store yet (first start, or the office
 * took its store away). One card per store, a tap = work there.
 */
internal fun MainActivity.chooseStorePage(): View {
    if (ManagerState.lines == null && !ManagerState.busy) loadStoreLines { if (isManager && api.store < 0) render() }
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(24))
    val top = ui.row()
    top.addView(ui.iconBadge(Icons.STORE, C.VIOLET_SOFT, C.VIOLET_INK, 48, 24, 2.2f), ui.fixed(48, 48))
    val who = ui.col()
    who.addView(ui.text("Ciao ${api.deviceName.substringAfter("·").trim().ifEmpty { api.deviceName }}", 22f, C.INK, ui.bold).oneLine())
    who.addView(ui.text("Scanner di gestione", 13f, C.MUTED).oneLine(), ui.lp(top = 1))
    top.addView(who, ui.lp(w = 0, weight = 1f, start = 12))
    ui.tap(top, 14) { menu() }
    body.addView(top)
    body.addView(ui.text("In quale negozio sei?", 18f, C.INK, ui.bold), ui.lp(top = 22))
    val lines = ManagerState.lines?.associateBy { it.store }
    for (code in myStores()) {
        val r = ui.row()
        r.background = ui.bg(C.CARD, 18, C.LINE)
        r.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
        r.minimumHeight = ui.dp(68)
        r.addView(storeBadge(code, 44))
        val t = ui.col()
        t.addView(ui.text(ManagerState.name(code), 16f, C.INK, ui.bold).oneLine())
        val sub = ManagerState.summary(lines?.get(code), api.pendingCount(code)) { shortDay(it) }
        if (sub.isNotEmpty()) t.addView(ui.text(sub, 12.5f, C.MUTED).oneLine(), ui.lp(top = 2))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f), ui.fixed(18, 18))
        r.contentDescription = ManagerState.name(code)
        ui.tap(r, 18) { switchTo(code) }
        body.addView(r, ui.lp(top = 10))
    }
    body.addView(ui.text("Puoi cambiare negozio quando vuoi toccando il suo nome. Quello che fai conta per il negozio scelto, a nome «${api.deviceName}».",
        13f, C.MUTED).apply { setLineSpacing(0f, 1.15f) }, ui.lp(top = 16))
    return ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(body) }
}

/**
 * Small «MA MARLIA ▾» chip for the top row of the inner pages (manager scanners only; null for a store scanner):
 * shows where the work counts, a tap opens «Cambia negozio». `compact` = only the two letters (narrow rows).
 */
internal fun MainActivity.storeChip(compact: Boolean = false): View? {
    if (!isManager || api.store < 0) return null
    val r = ui.row()
    r.background = ui.bg(0xFFF6F3FF.toInt(), 999, 0xFFC9BDF5.toInt(), 2)
    r.setPadding(ui.dp(4), ui.dp(4), ui.dp(10), ui.dp(4))
    r.addView(ui.text(ManagerState.short(api.store), 11f, Color.WHITE, ui.bold).apply {
        gravity = Gravity.CENTER; background = ui.bg(C.VIOLET_INK, 9)
    }, LinearLayout.LayoutParams(ui.dp(if (api.store == Bms.STORE) 34 else 28), ui.dp(28)))
    val label = (if (compact) "" else (Api.STORES[api.store] ?: "") + " ") + "▾"
    r.addView(ui.text(label, 13f, C.VIOLET_INK, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
    r.contentDescription = "Cambia negozio · ${Api.STORES[api.store]}"
    ui.tap(r, 999) { switchSheet() }
    r.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(8) }
    return r
}

/** The line under the store's name on Oggi: «Gestione · Luca · sab 12 dic» (manager) instead of only the date. */
internal fun MainActivity.managerSubtitle(today: String): CharSequence {
    val name = api.deviceName.substringAfter("·").trim().ifEmpty { api.deviceName }
    val s = android.text.SpannableString("Gestione · $name · $today")
    s.setSpan(android.text.style.ForegroundColorSpan(C.VIOLET_INK), 0, "Gestione · $name".length, 0)
    s.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, "Gestione · $name".length, 0)
    return s
}

/** «Cambia negozio»: one row per store, the current one marked; fresh numbers are loaded while it is open. */
internal fun MainActivity.switchSheet() {
    if (!isManager) return menu()
    val s = Sheet(ui, "Cambia negozio", "Lista, trasferimenti e richieste passano al negozio che scegli.")
    fun fill() {
        s.body.removeAllViews()
        val lines = ManagerState.lines?.associateBy { it.store }
        for (code in myStores()) {
            val cur = code == api.store
            val r = ui.row()
            r.background = if (cur) ui.bg(0xFFF6F3FF.toInt(), 16, C.VIOLET_INK, 2) else ui.bg(C.CARD, 16, C.LINE)
            r.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
            r.minimumHeight = ui.dp(62)
            r.addView(storeBadge(code, 42))
            val t = ui.col()
            t.addView(ui.text(ManagerState.name(code), 16f, C.INK, ui.bold).oneLine())
            val sub = ManagerState.summary(lines?.get(code), if (cur) list.pending.size else api.pendingCount(code)) { shortDay(it) }
            val line = if (cur) "Sei qui" + (if (sub.isNotEmpty()) " · $sub" else "") else sub
            if (line.isNotEmpty()) t.addView(ui.text(line, 12.5f, C.MUTED).oneLine(), ui.lp(top = 2))
            r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
            if (cur) r.addView(ui.chip("ADESSO", Color.WHITE, C.VIOLET_INK, 10f))
            r.contentDescription = ManagerState.name(code)
            ui.tap(r, 16) { s.close(); if (!cur) switchTo(code) }
            s.body.addView(r, ui.lp(top = if (s.body.childCount == 0) 0 else 8))
        }
    }
    fill()
    s.foot.addView(ui.spacer(6))
    s.show()
    if (System.currentTimeMillis() - ManagerState.at > 30_000) loadStoreLines { if (s.dialog.isShowing) fill() }
}

/**
 * Work for `to` from now on. Unsent list changes of the store being left: send them first, or keep them on the
 * scanner under that store (they come back when switching back) — never lost, never moved to the other store.
 */
internal fun MainActivity.switchTo(to: Int) {
    val from = api.store
    if (to == from) return render()
    val waiting = if (from > 0) list.pending.size else 0
    if (waiting == 0) return doSwitch(to)
    val fromName = Api.STORES[from] ?: ""
    val toName = Api.STORES[to] ?: ""
    ui.choose("$fromName ha $waiting " + (if (waiting == 1) "modifica non inviata" else "modifiche non inviate"),
        "Restano salvate su questo scanner, sotto $fromName: le ritrovi quando torni.", null, listOf(
            Opt("Invia a $fromName e vai a $toName", "Prima manda le modifiche all'ufficio", Icons.SEND, C.BLUE, C.BLUE_SOFT) { sendThenSwitch(to) },
            Opt("Tienile e vai a $toName", "Le invii quando torni a $fromName", Icons.SWAP, C.VIOLET, C.VIOLET_SOFT) { doSwitch(to) },
        ))
}

private fun MainActivity.sendThenSwitch(to: Int) {
    val sent = list.pending.values.toList()
    val wait = ui.busy("Invio a ${Api.STORES[api.store]}…")
    val from = api.store
    io.execute {
        val r = runCatching { api.pushLines(sent) }
        main.post {
            wait.close()
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (api.store != from) return@post
            if (e == null) {
                list.applied(r.getOrThrow(), sent)
                api.savePending(list)
                doSwitch(to)
            } else ui.ask("Non inviate", "Nessuna connessione: le modifiche restano su questo scanner, sotto ${Api.STORES[from]}. Cambiare lo stesso?",
                "Cambia", C.VIOLET, Icons.SWAP) { doSwitch(to) }
        }
    }
}

/** Switches now: the new store's list / catalog / counts come from the scanner at once, then fresh from the server. */
internal fun MainActivity.doSwitch(to: Int) {
    api.switchStore(to)
    list = api.loadList()
    catalog = api.loadCatalog()
    resetToCount()
    arrivals = null
    arrivalsAt = 0L
    BmsState.view = null
    BmsState.at = 0L
    BmsState.queue = null
    BmsState.page = null
    HistoryState.weeks = null
    HistoryState.loadedAt = 0L
    HistoryState.open = null
    Lists.forget()
    NtPending.forget()
    NtPage.reload = null
    sheet.close(false)
    tab = MainActivity.Tab.HOME
    render()
    toast("Ora lavori per ${ManagerState.name(to)}")
    sync(quiet = true)            // also tells the platform (logged as a switch)
    refreshCatalog(false)
    ManagerState.at = 0L          // the numbers changed: fresh ones next time the list opens
}

/**
 * Back on another day (the device was put away yesterday at MARLIA): «Sei ancora a MARLIA?» before anything counts
 * for the wrong store. Called when the app comes to the front.
 */
internal fun MainActivity.askStillHere() {
    if (!isManager || api.store < 0 || !api.paired) return
    val last = api.storeAt
    val day = DateTimeFormatter.ofPattern("yyyyMMdd")
    if (last > 0 && Instant.ofEpochMilli(last).atZone(rome).format(day) == Instant.now().atZone(rome).format(day)) return
    val name = Api.STORES[api.store] ?: ""
    val sub = if (last > 0) "L'ultima volta: " + Instant.ofEpochMilli(last).atZone(rome).format(DateTimeFormatter.ofPattern("EEEE HH:mm", Locale.ITALIAN)) else null
    val s = Sheet(ui, if (api.store == Bms.STORE) "Sei ancora al magazzino BMS?" else "Sei ancora a $name?", sub, storeBadge(api.store, 48), cancelable = false)
    s.foot.addView(ui.primary(if (api.store == Bms.STORE) "Sì, resto al BMS" else "Sì, resto a $name", C.VIOLET_INK, true, Icons.CHECK) {
        s.close(); api.storeAt = System.currentTimeMillis()
    }, ui.lp(h = ui.dp(56), top = 8))
    s.foot.addView(ui.outline("Cambia negozio", C.INK) { s.close(); api.storeAt = System.currentTimeMillis(); switchSheet() }, ui.lp(h = ui.dp(52), top = 10))
    s.show()
}
