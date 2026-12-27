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
