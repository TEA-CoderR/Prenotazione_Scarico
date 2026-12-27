package it.casate.scanner

import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView


/** What a search result is, in the words of the item card. */
private fun searchLabel(item: Item, k: Kind): String = when (k) {
    Kind.ORDER -> "Ordinabile"
    Kind.SUBSTITUTE -> "Sostituito" + (item.substituteName.takeIf { it.isNotEmpty() }?.let { " da $it" } ?: "")
    Kind.NOT_AVAILABLE -> "Non disponibile questa settimana"
    Kind.URGENT_ONLY -> "Non in Griglia · solo urgenze"
    Kind.DIRECT_ONLY -> if (item.griglia == 2) "Tolto dalla Griglia" else "Non in Griglia"
    Kind.OUT -> "Fuori assortimento"
    Kind.UNKNOWN -> "Sconosciuto"
}

/** One search result: photo (tap = open, not zoom) · full name on two lines · what it is · barcode.
 *  Also the results of the «Scansiona» page (ProductScreen.showScanPage): a DETERSIVI item says if it can be ordered. */
internal fun MainActivity.searchRow(item: Item, onClick: () -> Unit): View {
    val k = Catalog.judgeItem(item).kind
    val fg = kindColor(k)
    val r = ui.row()
    r.setPadding(ui.dp(2), ui.dp(10), ui.dp(2), ui.dp(10))
    r.minimumHeight = ui.dp(68)
    r.addView(ui.photo(item.ean, item.name, 48, fg, zoomable = false))
    val c = ui.col()
    c.addView(ui.text(item.name.ifEmpty { item.ean }, 15f, C.INK, ui.medium).lines(2))
    val sub = ui.row()
    sub.addView(ui.dot(fg, 7), LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)).apply { marginEnd = ui.dp(6) })
    sub.addView(ui.text(searchLabel(item, k), 12f, fg, ui.bold).oneLine(), ui.lp(w = 0, weight = 1f))
    c.addView(sub, ui.lp(top = 4))
    c.addView(ui.codeText(item.ean), ui.lp(top = 2))
    r.addView(c, ui.lp(w = 0, weight = 1f, start = 12))
    r.addView(ui.icon(Icons.NEXT, C.FAINT, 18, 2.2f), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)).apply { marginStart = ui.dp(6) })
    ui.tap(r, 12) { onClick() }
    return r
}
