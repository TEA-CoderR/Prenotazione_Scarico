package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** One tappable row of the new look: coloured square icon, title, line under it, chevron. */
internal fun MainActivity.navRow(icon: Icons.Spec, fg: Int, fill: Int, title: String, sub: String, subFg: Int = C.MUTED,
                                 line: Int = C.LINE, onClick: () -> Unit): View {
    val r = ui.row()
    r.background = ui.bg(C.CARD, 18, line)
    r.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
    r.addView(ui.iconBadge(icon, fill, fg, 44, 22, 2.2f), ui.fixed(44, 44))
    val t = ui.col()
    t.addView(ui.text(title, 15f, C.INK, ui.bold).lines(2))
    if (sub.isNotEmpty()) t.addView(ui.text(sub, 13f, subFg).lines(2), ui.lp(top = 2))
    r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
    ui.tap(r, 18) { onClick() }
    return r
}

/** Round white back button of the module pages. */
internal fun MainActivity.roundBack(desc: String = "Indietro", onClick: () -> Unit): View {
    val b = ui.icon(Icons.BACK, C.INK, 40, 2.2f).apply {
        setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
        background = ui.bg(C.CARD, 20, C.LINE)
        contentDescription = desc
    }
    ui.tap(b, 20) { onClick() }
    return b
}
