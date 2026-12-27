package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The module shell of the new look (design «CASA&TE 门店 App · 新界面设计», 2026-12-07):
 *
 *   Oggi (home) = one tile per module + «Da fare» from every module
 *   Modules: DETERSIVI (the weekly list: the old home, ScanTab) · Ordini e arrivi · Trasferimenti ·
 *            Altri fornitori (later)
 *   Bottom bar on the top-level pages: Oggi · Scansiona · Ufficio
 *
 * A module's colour is only on its icon and name, never used for a state (green = ok, amber = look, red = bad).
 */
internal enum class Module(val title: String, val icon: Icons.Spec, val fg: Int, val bg: Int) {
    DET("DETERSIVI", Icons.BOTTLE, C.BLUE_INK, C.BLUE_SOFT),
    ORD("ORDINI E ARRIVI", Icons.TRUCK, C.TEAL, C.TEAL_SOFT),
    TRA("TRASFERIMENTI", Icons.SWAP, C.VIOLET_INK, C.VIOLET_SOFT),
    FOR("ALTRI FORNITORI", Icons.STORE, C.BROWN, C.BROWN_SOFT),
    UFF("UFFICIO ACQUISTI", Icons.CHAT, C.SLATE, C.SLATE_SOFT),
}

/** «Ordini e arrivi» is not ready for the stores yet (2026-12-10, the office; 2026-12-19 still off): shown as «In arrivo a breve»
 *  like «Altri fornitori», nothing is downloaded. Only the TEST app («CASA&TE Test», never in the stores) shows the module as built,
 *  so its screenshots can be checked (MainActivity.onCreate sets it from isTest). */
internal var ORDERS_LIVE = false

// ---------------------------------------------------------------- data of «Ordini e arrivi» (cached)
internal fun MainActivity.loadArrivals(force: Boolean = false) {
    if (!ORDERS_LIVE) return
    if (arrivalsBusy) return
    if (!force && System.currentTimeMillis() - arrivalsAt < 120_000) return
    arrivalsBusy = true
    io.execute {
        val r = runCatching { api.fetchArrivals() }
        main.post {
            arrivalsBusy = false
            arrivalsAt = System.currentTimeMillis()
            val e = r.exceptionOrNull()
            if (e is ApiError && e.status == 401) return@post unpaired()
            if (e == null) { arrivals = r.getOrNull(); arrivalsErr = null }
            else arrivalsErr = when {
                e is ApiError && e.status == 404 -> "Il server non ha ancora «Ordini e arrivi»: va aggiornato"
                e is ApiError -> e.message ?: e.code
                else -> "Serve la connessione: riprova con il Wi-Fi"
            }
            if ((tab == MainActivity.Tab.HOME || tab == MainActivity.Tab.ORDERS) && !fullScreen && !sheet.isOpen && !typing) render()
        }
    }
}

// ---------------------------------------------------------------- pieces
private fun MainActivity.moduleBadge(m: Module, size: Int = 40, icon: Int = 22): View =
    ui.iconBadge(m.icon, m.bg, m.fg, size, icon, 2.2f).also { (it.background as? android.graphics.drawable.GradientDrawable)?.apply { shape = android.graphics.drawable.GradientDrawable.RECTANGLE; cornerRadius = ui.dpf(size * 0.32f) } }

/** Light header of a module page: back to Oggi · module icon and name · big title · a line. */
internal fun MainActivity.moduleHead(m: Module, title: String, sub: String?, onBack: (() -> Unit)? = { go(MainActivity.Tab.HOME) }): View {
    val c = ui.col()
    c.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(6))
    val r = ui.row()
    val back = FrameLayout(this)
    back.background = ui.bg(C.CARD, 999, C.LINE)
    back.addView(ui.icon(Icons.BACK, C.INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
    back.contentDescription = "Indietro"
    ui.tap(back, 999) { onBack?.invoke() }
    if (onBack != null) r.addView(back, ui.fixed(40, 40))
    r.addView(moduleBadge(m, 28, 16), ui.fixed(28, 28, if (onBack != null) 10 else 0))
    r.addView(ui.text(m.title, 12f, m.fg, ui.bold).apply { letterSpacing = 0.08f }.oneLine(), ui.lp(w = 0, weight = 1f, start = 8))
    c.addView(r)
    c.addView(ui.text(title, 28f, C.INK, ui.bold).oneLine(), ui.lp(top = 14))
    if (!sub.isNullOrEmpty()) c.addView(ui.text(sub, 14f, C.MUTED).lines(2), ui.lp(top = 4))
    return c
}

/**
 * Top of «Acquisti» (2026-12-10): the store's order lists, DETERSIVI and (later) the other suppliers, like «采购» on
 * the desktop program.
 */
internal fun MainActivity.buyTabs(onDet: Boolean): View {
    val seg = ui.row()
    seg.background = ui.bg(0xFFE6E8EE.toInt(), 14)
    seg.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    fun half(on: Boolean, label: String, soon: Boolean, onClick: () -> Unit) {
        val c = ui.row(Gravity.CENTER)
        c.minimumHeight = ui.dp(40)
        if (on) { c.background = ui.bg(C.CARD, 11); c.elevation = ui.dpf(1f) }
        if (on && !soon) c.addView(ui.iconBadge(Icons.BOTTLE, C.BLUE_SOFT, C.BLUE_INK, 22, 13, 2.2f), ui.fixed(22, 22))
        c.addView(ui.text(label, 14f, if (on) C.INK else C.MUTED, ui.bold).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = if (on && !soon) 7 else 0))
        if (soon) c.addView(ui.chip("PRESTO", C.BROWN, C.BROWN_SOFT, 9f), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 6))
        c.contentDescription = label
        if (!on) ui.tap(c, 11) { onClick() }
        seg.addView(c, ui.lp(w = 0, weight = 1f))
    }
    half(onDet, "DETERSIVI", false) { go(MainActivity.Tab.SCAN) }
    half(!onDet, "Altri fornitori", true) { go(MainActivity.Tab.SUPPLIERS) }
    return seg
}

// ---------------------------------------------------------------- Altri fornitori (later)
internal fun MainActivity.suppliersTab(): View {
    val root = ui.col()
    root.addView(buyTabs(onDet = false), ui.lp(top = 12, bottom = 4).apply { marginStart = ui.dp(16); marginEnd = ui.dp(16) })
    root.addView(moduleHead(Module.FOR, "Altri fornitori", "Fornitori che ordina il negozio, ognuno con la sua lista come DETERSIVI", onBack = null))
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(NAV_ROOM))
    val how = ui.card(20, 0xFFFFF8EE.toInt(), 0xFFF3DDBD.toInt())
    how.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
    val steps = ui.row(Gravity.TOP)
    listOf("Scansiona", "Lista del fornitore", "Invia").forEachIndexed { i, s ->
        val c = ui.col()
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.addView(ui.text("${i + 1}", 14f, C.BROWN, ui.bold).apply { gravity = Gravity.CENTER; background = ui.bg(C.CARD, 999, 0xFFE9C99A.toInt(), 2) }, ui.fixed(32, 32))
        c.addView(ui.text(s, 12f, 0xFF3D4556.toInt(), ui.medium).apply { gravity = Gravity.CENTER }, ui.lp(top = 6))
        steps.addView(c, ui.lp(w = 0, weight = 1f))
    }
    how.addView(steps)
    how.addView(ui.text("Stesse schermate di DETERSIVI: niente di nuovo da imparare", 13f, 0xFF7A4A10.toInt()).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    body.addView(how)
    body.addView(soonCard("Stiamo preparando le liste degli altri fornitori: appena è pronto lo trovi qui, con un aggiornamento dell'app."), ui.lp(top = 12))
    if (ORDERS_LIVE) body.addView(ui.text("Gli arrivi di tutti i fornitori sono già in «Ordini e arrivi».", 13f, C.MUTED), ui.lp(top = 14))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    return root
}

/** «In arrivo a breve» card (a module that is not ready yet). */
private fun MainActivity.soonCard(text: String): View {
    val soon = ui.card(20)
    soon.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16))
    val sr = ui.row()
    sr.addView(ui.iconBadge(Icons.SPARK, C.BROWN_SOFT, C.BROWN, 44, 22, 2.2f), ui.fixed(44, 44))
    val sc = ui.col()
    sc.addView(ui.text("In arrivo a breve", 17f, C.INK, ui.bold).oneLine())
    sc.addView(ui.text(text, 13f, C.MUTED).lines(3), ui.lp(top = 2))
    sr.addView(sc, ui.lp(w = 0, weight = 1f, start = 12))
    soon.addView(sr)
    return soon
}

/** A module page that is not ready yet: its header and the «In arrivo a breve» card. */
private fun MainActivity.soonPage(m: Module, title: String, text: String): View {
    val root = ui.col()
    root.addView(moduleHead(m, title, null, onBack = null))     // «Ordini» is an entry of the bottom bar
    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(NAV_ROOM))
    body.addView(soonCard(text))
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))
    return root
}
