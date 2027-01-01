package it.casate.scanner

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Tab 3 · Da fare: only what needs the store's hands before sending, most urgent first — stock to count, lines to check,
 * items back in stock. Empty = "Tutto fatto". Requests are on «Ufficio», stock reports on «Da contare», last week on
 * «Ordini passati» (RONALDO, 2027-01-01).
 */
internal fun MainActivity.tasksTab(): View {
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    val n = todoCount()
    root.addView(header("Da fare", if (n == 0) "Niente in sospeso" else "$n da fare", C.ON_NAVY_MUTED) { go(MainActivity.Tab.SCAN) })
    val body = ui.col()
    body.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(20))

    fun section(title: String, count: Int, color: Int, fill: (LinearLayout) -> Unit) {
        val h = ui.row()
        h.addView(ui.caption(title, color), ui.lp(w = 0, weight = 1f))
        if (count > 0) h.addView(ui.num("$count", 13f, color))
        body.addView(h, ui.lp(top = if (body.childCount == 0) 4 else 20))
        val card = ui.card(20)
        card.setPadding(ui.dp(12), ui.dp(2), ui.dp(10), ui.dp(2))
        fill(card)
        body.addView(card, ui.lp(top = 8))
    }

    update?.let { u ->
        section("Aggiornamento app", 0, C.BLUE_INK) { c ->
            c.addView(ui.listRow(ui.iconBadge(Icons.REFRESH, C.BLUE_SOFT, C.BLUE_INK, 40, 20, 2.2f), "Versione ${u.versionName}",
                "Un minuto · lista e collegamento restano", C.MUTED, ui.outline("Aggiorna", C.BLUE_INK, 0xFFC6D5FF.toInt()) { startUpdate(u) }))
        }
    }

    val items = toCount.all()
    if (items.isNotEmpty()) section("Da contare", items.size, C.AMBER_INK) { c ->
        for ((i, it) in items.withIndex()) {
            if (i > 0) c.addView(ui.divider(52))
            val sys = catalog?.info(it.ean)
            val trail = ui.row()
            trail.addView(ui.iconTap(Icons.CLOSE, C.FAINT, "Togli") { toCount.remove(it.ean); saveToCount(); render() })
            if (sys != null) trail.addView(ui.outline("Conta", C.AMBER_INK, C.AMBER) {
                showCount(it.ean, it.name, sys, after = { counted -> render(); toast("Segnalato: $counted pz") }, back = { render() })
            })
            c.addView(ui.listRow(ui.photo(it.ean, it.name, 40, C.AMBER_INK), it.name.ifEmpty { it.ean },
                if (sys != null) "A sistema ${n(sys.stock)} pz" else "Dati del negozio non pubblicati", C.MUTED, trail, code = it.ean))
        }
    }

    val chk = checks()
    if (chk.isNotEmpty()) section("Da controllare prima di inviare", chk.size, C.AMBER_INK) { c ->
        for ((i, k) in chk.withIndex()) {
            if (i > 0) c.addView(ui.divider(52))
            val fg = when (k.level) { 1 -> C.BLUE_INK; 2 -> C.RED_INK; else -> C.AMBER_INK }
            c.addView(ui.listRow(ui.photo(k.line.ean, k.line.name, 40, fg), k.line.name, k.text, fg,
                ui.num("${k.line.boxes}", 15f), code = k.line.ean) { openItem(k.line.origEan ?: k.line.ean) })
        }
    }

    val back = backInStock()
    if (back.isNotEmpty()) section("Di nuovo disponibili", back.size, C.GREEN_INK) { c ->
        for ((i, l) in back.withIndex()) {
            if (i > 0) c.addView(ui.divider(52))
            c.addView(ui.listRow(ui.photo(l.ean, l.name, 40, C.GREEN), l.name, "L'avevi chiesto: ora si può ordinare", C.GREEN_INK,
                ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), code = l.ean) { openItem(l.ean) })
        }
    }

    if (body.childCount == 0) {
        val e = ui.col(32)
        e.gravity = Gravity.CENTER_HORIZONTAL
        e.addView(ui.iconBadge(Icons.CHECK, C.GREEN_SOFT, C.GREEN_INK, 72, 36, 2.6f), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        e.addView(ui.text("Tutto fatto", 20f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 14))
        e.addView(ui.text("Qui compare quello che serve contare o controllare", 13f, C.MUTED).apply { gravity = Gravity.CENTER }, ui.lp(top = 4))
        body.addView(e, ui.lp(top = 40))
    }
    root.addView(PullFrame(this, ScrollView(this).keep("tasks").apply { addView(body) }) { pullRefresh() }, ui.lp(h = 0, weight = 1f))
    return root
}
