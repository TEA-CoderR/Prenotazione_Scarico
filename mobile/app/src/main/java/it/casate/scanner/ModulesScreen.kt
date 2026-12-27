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

// ---------------------------------------------------------------- Altri fornitori (later)
internal fun MainActivity.suppliersTab(): View {
    val body = ui.col()
    body.addView(buyHead(onDet = false))
    body.addView(v5.text("Fornitori che ordina il negozio, ognuno con la sua lista come DETERSIVI", 14f, K5.MUT, 400).lines(3), ui.lp(top = 14, start = 20).apply { marginEnd = ui.dp(20) })
    val c = box5()
    c.addView(v5.text("In arrivo a breve", 17f, K5.INK, 700))
    c.addView(v5.text("Stiamo preparando le liste degli altri fornitori: appena è pronto lo trovi qui, con un aggiornamento dell'app.", 13.5f, K5.GREY, 500, line = 1.3f), ui.lp(top = 4))
    val steps = ui.row()
    listOf("Scansiona" to I5.SCAN, "Lista del fornitore" to I5.EDIT, "Invia" to I5.SEND).forEachIndexed { k, (t, i) ->
        val s = ui.col()
        s.gravity = Gravity.CENTER_HORIZONTAL
        s.background = ui.bg(android.graphics.Color.WHITE, 14)
        s.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
        s.addView(v5.icon(i, 22, K5.BLUE, 2f))
        s.addView(v5.text(t, 12.5f, K5.INK, 600).apply { gravity = Gravity.CENTER }.lines(2), ui.lp(top = 6))
        steps.addView(s, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { if (k > 0) marginStart = ui.dp(8) })
    }
    c.addView(steps, ui.lp(top = 14))
    c.addView(v5.text("Stesse schermate di DETERSIVI: niente di nuovo da imparare", 13f, K5.MUT, 500).apply { gravity = Gravity.CENTER }, ui.lp(top = 12))
    body.addView(c, v5.grpLp(14))
    if (ORDERS_LIVE) body.addView(v5.note("Gli arrivi di tutti i fornitori sono già in «Ordini e arrivi»."))
    return v5.page(null, body, keep = "sup")
}
