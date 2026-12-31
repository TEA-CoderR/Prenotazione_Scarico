package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout

/*
 * «Merce arrivata» as a week (2026-12-31, the user: the stores keep a paper week planner with the suppliers of each day).
 * Seven days one under the other, the name of the supplier and the pallets; the list stays the first view and the scanner
 * remembers the one used last (Api.receiveWeek). What is on which day: Orders.week.
 */

/** List | week, next to the search (or to the arrows of the week). */
internal fun MainActivity.viewSwitch(week: Boolean, onPick: (Boolean) -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 16, C.LINE2)
    r.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3))
    for (w in listOf(false, true)) {
        val on = w == week
        val c = FrameLayout(this)
        if (on) c.background = ui.bg(C.INK, 12)
        c.addView(ui.icon(if (w) Icons.CALENDAR else Icons.LIST, if (on) Color.WHITE else C.MUTED, 20, 2.2f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        c.contentDescription = if (w) "Settimana" else "Elenco"
        c.isSelected = on
        ui.tap(c, 12, on) { if (!on) { c.haptic(); onPick(w) } }
        r.addView(c, LinearLayout.LayoutParams(ui.dp(44), FULL))
    }
    return r
}

/** ‹ Questa settimana · 28 dic – 3 gen ›; an arrow with nothing beyond it is pale and does nothing. */
internal fun MainActivity.weekArrows(w: Orders.Week, onMove: (Int) -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 16, C.LINE2)
    fun arrow(i: Icons.Spec, name: String, d: Int, on: Boolean): View {
        val f = FrameLayout(this)
        f.addView(ui.icon(i, C.INK, 20, 2.4f), FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        f.contentDescription = name
        f.alpha = if (on) 1f else 0.35f
        f.isEnabled = on
        return if (on) ui.tap(f, 16) { f.haptic(); onMove(d) } else f
    }
    r.addView(arrow(Icons.BACK, "Settimana prima", -1, w.before), LinearLayout.LayoutParams(ui.dp(44), FULL))
    val c = ui.col()
    c.addView(ui.text(w.title, 15f, C.INK, ui.bold).oneLine().apply { gravity = Gravity.CENTER }, ui.lp())
    if (w.range.isNotEmpty()) c.addView(ui.text(w.range, 13f, C.MUTED).oneLine().apply { gravity = Gravity.CENTER }, ui.lp())
    r.addView(c, ui.lp(w = 0, weight = 1f))
    r.addView(arrow(Icons.NEXT, "Settimana dopo", 1, w.after), LinearLayout.LayoutParams(ui.dp(44), FULL))
    return r
}

/** «In ritardo, non arrivati 6 ›» · «Senza data 1 ›»: what is on no day to come; opens the list. */
internal fun MainActivity.weekRest(label: String, n: Int, late: Boolean, onTap: () -> Unit): View {
    val r = ui.row()
    val fg = if (late) C.RED_INK else C.INK
    r.background = ui.bg(if (late) C.RED_SOFT else C.CARD, 16, if (late) 0 else C.LINE)
    r.minimumHeight = ui.dp(44)
    r.setPadding(ui.dp(16), 0, ui.dp(12), 0)
    r.addView(ui.text(label, 15f, fg, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    r.addView(ui.text("$n", 16f, fg, ui.bold), ui.lp(w = WRAP_W, start = 8))
    r.addView(ui.icon(Icons.NEXT, fg, 18, 2.2f), ui.fixed(18, 18, 8))
    r.contentDescription = "$label: $n"
    return ui.tap(r, 16) { r.haptic(); onTap() }
}
private const val WRAP_W = LinearLayout.LayoutParams.WRAP_CONTENT
private const val FULL = LinearLayout.LayoutParams.MATCH_PARENT

private fun MainActivity.weekEntry(e: Orders.WeekEntry, onTap: () -> Unit): View {
    val est = e.state == Orders.Due.EXPECTED
    val r = ui.row()
    r.minimumHeight = ui.dp(48)
    r.setPadding(0, ui.dp(2), ui.dp(10), ui.dp(2))
    r.addView(logo(e.order.supplier, 48, 36).apply { if (est) background = ui.dashed(0xFFAEB6C6.toInt(), C.CARD, 10) })
    val c = ui.col()
    c.addView(ui.text(Orders.name(e.order.supplier), 16f, if (est) C.MUTED else C.INK, if (est) ui.medium else ui.bold).oneLine())
    val fg = when (e.state) { Orders.Due.LATE, Orders.Due.REFUSED -> C.RED_INK; Orders.Due.SHORT -> C.AMBER_INK; Orders.Due.ARRIVED -> C.GREEN_INK; else -> C.MUTED }
    c.addView(ui.text(e.sub, 13f, fg, if (fg == C.MUTED) null else ui.medium).oneLine(), ui.lp(top = 1))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 10))
    r.addView(if (e.state == Orders.Due.ARRIVED) ui.icon(Icons.CHECK, C.GREEN_INK, 20, 2.4f) else ui.icon(Icons.NEXT, C.MUTED, 18, 2f), ui.fixed(20, 20, 10))
    r.contentDescription = Orders.name(e.order.supplier) + ", " + e.sub
    return ui.tap(r, 10) { r.haptic(); onTap() }
}

/** The seven days in one white card; [mark] gets the row of today. */
internal fun MainActivity.weekCard(w: Orders.Week, mark: (View) -> Unit, onTap: (AOrder, Boolean) -> Unit): View {
    val b = block(18)
    for ((i, d) in w.days.withIndex()) {
        if (i > 0) b.addView(hair())
        val r = ui.row(Gravity.NO_GRAVITY)
        r.minimumHeight = ui.dp(44)
        if (d.today) { r.setBackgroundColor(0xFFF2F5FF.toInt()); mark(r) }
        val n = ui.col()
        n.gravity = if (d.entries.isEmpty()) Gravity.CENTER else Gravity.CENTER_HORIZONTAL
        if (d.entries.isNotEmpty()) n.setPadding(0, ui.dp(7), 0, ui.dp(7))
        n.addView(ui.text(d.name, 12f, if (d.today) C.BLUE_INK else C.MUTED, ui.bold).oneLine(), ui.lp(w = WRAP_W))
        val num = ui.text("${d.day}", 18f, if (d.today) Color.WHITE else if (d.past || d.entries.isEmpty()) C.MUTED else C.INK, ui.bold).apply { gravity = Gravity.CENTER }
        if (d.today) num.background = ui.bg(C.BLUE_INK, 10)
        n.addView(num, if (d.today) ui.fixed(34, 28).apply { topMargin = ui.dp(1) } else ui.lp(w = WRAP_W))
        r.addView(n, LinearLayout.LayoutParams(ui.dp(58), if (d.entries.isEmpty()) FULL else WRAP_W))
        val c = ui.col()
        c.gravity = Gravity.CENTER_VERTICAL
        c.setPadding(0, ui.dp(4), 0, ui.dp(4))
        for (e in d.entries) c.addView(weekEntry(e) { onTap(e.order, e.state.done) })
        r.addView(c, ui.lp(w = 0, weight = 1f))
        b.addView(r)
    }
    return b
}

/** Once, before the first frame: the page goes down to today when today is not on the screen. */
internal fun showToday(page: FindPage, today: View) {
    val vto = today.viewTreeObserver
    vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            val o = if (vto.isAlive) vto else today.viewTreeObserver
            o.removeOnPreDrawListener(this)
            page.reveal(today)
            return true
        }
    })
}
