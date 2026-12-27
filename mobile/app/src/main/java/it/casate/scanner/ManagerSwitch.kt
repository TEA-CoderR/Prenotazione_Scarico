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
            if (l.toReceive > 0) parts += "${l.toReceive} in arrivo"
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

/** The icon of a store (shop front) or of the BMS warehouse. */
private fun MainActivity.storeIcon(code: Int): View = v5.icon(if (code == Bms.STORE) I5.PALLET else I5.STORE, 22, K5.INK, 1.8f)

/** The stores the device may use, the office's order (stores first, BMS last as on the desktop program). */
private fun MainActivity.myStores(): List<Int> = api.stores.ifEmpty { listOf(1, 2, 3, 4, 5, 0) }

/**
 * «In quale negozio sei?»: the page of a manager scanner that has not chosen a store yet (first start, or the office
 * took its store away). One card per store, a tap = work there.
 */
internal fun MainActivity.chooseStorePage(): View {
    if (ManagerState.lines == null && !ManagerState.busy) loadStoreLines { if (isManager && api.store < 0) render() }
    val body = ui.col()
    val who = ui.col()
    who.setPadding(ui.dp(22), ui.dp(14), ui.dp(12), 0)
    who.addView(v5.text("Scanner di gestione", 14f, K5.GREY, 500).oneLine())
    who.addView(v5.big("Ciao ${api.deviceName.substringAfter("·").trim().ifEmpty { api.deviceName }}"))
    ui.tap(who, 12) { menu() }
    body.addView(who)
    body.addView(v5.sec("In quale negozio sei?"))
    val lines = ManagerState.lines?.associateBy { it.store }
    val g = v5.grp()
    for (code in myStores()) g.addView(v5.row(storeIcon(code), ManagerState.name(code),
        ManagerState.summary(lines?.get(code), api.pendingCount(code)) { shortDay(it) }, size = 15f) { switchTo(code) })
    body.addView(g, v5.grpLp())
    body.addView(v5.note("Puoi cambiare negozio quando vuoi toccando il suo nome. Quello che fai conta per il negozio scelto, a nome «${api.deviceName}»."))
    return v5.page(null, body, bottom = 24)
}

/** The line under the store's name on Oggi: «Gestione · Luca · sab 12 dic» (manager) instead of only the date. */
internal fun MainActivity.managerSubtitle(today: String): CharSequence {
    val name = api.deviceName.substringAfter("·").trim().ifEmpty { api.deviceName }
    val s = android.text.SpannableString("Gestione · $name · $today")
    s.setSpan(android.text.style.ForegroundColorSpan(K5.INK), 0, "Gestione · $name".length, 0)
    return s
}

/** «Cambia negozio»: one row per store, the current one ticked; changes not sent yet are said under their store. */
internal fun MainActivity.switchSheet() {
    if (!isManager) return menu()
    v5.sheet("Cambia negozio") { b, s ->
        b.addView(v5.text("Lista, trasferimenti e richieste passano al negozio che scegli.", 13f, K5.GREY, 500, line = 1.25f), ui.lp(top = 2, bottom = 12))
        val g = v5.grp()
        for (code in myStores()) {
            val cur = code == api.store
            val n = if (cur) list.pending.size else api.pendingCount(code)
            g.addView(v5.row(storeIcon(code), ManagerState.name(code), if (n > 0) "$n " + (if (n == 1) "modifica non inviata" else "modifiche non inviate") else null,
                size = 15f, subColor = K5.AMBER, trail = if (cur) v5.icon(I5.CHECK, 22, K5.BLUE, 2.6f) else null, chevron = false) { s.close(); if (!cur) switchTo(code) })
        }
        b.addView(g)
    }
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
    v5.choose("$fromName ha $waiting " + (if (waiting == 1) "modifica non inviata" else "modifiche non inviate"),
        "Restano salvate su questo scanner, sotto $fromName: le ritrovi quando torni.", listOf(
            Opt("Invia a $fromName e vai a $toName", "Prima manda le modifiche all'ufficio", I5.SEND) { sendThenSwitch(to) },
            Opt("Tienile e vai a $toName", "Le invii quando torni a $fromName", I5.SWAP) { doSwitch(to) },
        ))
}

private fun MainActivity.sendThenSwitch(to: Int) {
    val sent = list.pending.values.toList()
    val wait = v5.busy("Invio a ${Api.STORES[api.store]}…")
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
            } else v5.ask("Non inviate", "Nessuna connessione: le modifiche restano su questo scanner, sotto ${Api.STORES[from]}. Cambiare lo stesso?",
                "Cambia") { doSwitch(to) }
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
    v5.sheet(if (api.store == Bms.STORE) "Sei ancora al magazzino BMS?" else "Sei ancora a $name?", sub, cancelable = false) { b, s ->
        b.addView(v5.btn(if (api.store == Bms.STORE) "Sì, resto al BMS" else "Sì, resto a $name", icon = I5.CHECK) { s.close(); api.storeAt = System.currentTimeMillis() }, ui.lp(h = ui.dp(52), top = 18))
        b.addView(v5.btn("Cambia negozio", K5.CARD) { s.close(); api.storeAt = System.currentTimeMillis(); switchSheet() }, ui.lp(h = ui.dp(52), top = 10))
    }
}
