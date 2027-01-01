package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout

/** What the card did to a list: «Aggiunto alla lista La Briantina» · «3 colli · PANNO FURBETTO BAGNO». */
internal data class Said(val title: String, val sub: String, val good: Boolean = true) {
    companion object {
        /** [had] = boxes that were in the list before (0 = it was not there). */
        fun put(list: String, name: String, boxes: Int, had: Int, extra: String = ""): Said {
            val sub = "$boxes ${if (boxes == 1) "collo" else "colli"} · " + (if (extra.isEmpty()) "" else "$extra · ") + name
            return when {
                boxes <= 0 -> Said("Tolto dalla lista $list", name, false)
                had <= 0 -> Said("Aggiunto alla lista $list", sub)
                had == boxes -> Said("Già nella lista $list", sub)
                else -> Said("Lista $list aggiornata", sub)
            }
        }
    }
}

/**
 * Where an item scanned in a module goes (RONALDO, 2027-01-01): anything can be scanned, it goes in the list of who supplies it and the
 * store stays in the module it is in. An item in both: the module on screen wins.
 */
internal object Route {
    enum class To { HERE, WEEKLY, DETERSIVI, OFFICE, OUT }

    /** Scanned in DETERSIVI. [weekly] = it is in the list of a weekly supplier; [open] = something about it is going on here (in the list, asked to the office). */
    fun fromDet(kind: Kind, weekly: Boolean, office: Boolean, open: Boolean): To = when {
        open || kind != Kind.DIRECT_ONLY && kind != Kind.UNKNOWN && kind != Kind.OUT -> To.HERE
        weekly -> To.WEEKLY
        office -> To.OFFICE
        else -> To.HERE
    }

    /** Scanned in «Fornitori settimanali», in the list of none of them. [proposed] = the store said whose it is: that page shows how it goes. */
    fun fromWeekly(kind: Kind?, office: Boolean, open: Boolean, proposed: Boolean = false): To = when {
        kind == Kind.OUT && !proposed -> To.OUT
        kind == Kind.ORDER || kind == Kind.SUBSTITUTE || kind == Kind.NOT_AVAILABLE -> To.DETERSIVI
        office && !open -> To.OFFICE
        else -> To.HERE
    }

    /** Its direct supplier is not one the stores order from: the head office does it. No lists yet on this scanner = nobody knows. */
    fun office(item: Item?, plans: List<SPlan>): Boolean =
        item != null && item.direct.isNotEmpty() && plans.isNotEmpty() && Proposals.plan(plans, item.direct) == null

    /**
     * Not in the catalog, but of a supplier whose list the company keeps (a wholesaler, L'Oréal…): it is not in that list, so it is
     * «Fuori assortimento» like the others (RONALDO, 2027-01-01). A supplier the stores order from is not: they can propose the item.
     */
    fun dropped(supplier: String, names: List<String>, plans: List<SPlan>): Boolean =
        supplier.isNotBlank() && plans.isNotEmpty() && Proposals.plan(plans, supplier) == null &&
            (names.any { Suppliers.key(it) == Suppliers.key(supplier) } || Proposals.spellings(names, supplier).any { it != supplier.trim() && it in names })

    /** The yellow strip of an item of another list: «È un articolo di La Briantina» · «Lo aggiungi a La Briantina, non a DETERSIVI»; [had] = boxes already in that list. */
    fun strip(list: String, from: String, had: Int): Pair<String, String> =
        (if (list == "DETERSIVI") "È un articolo DETERSIVI" else "È un articolo di $list") to
            if (had > 0) "Già in lista $list: $had ${if (had == 1) "collo" else "colli"}" else "Lo aggiungi a $list, non a $from"

    /** «Aggiungi a La Briantina»; a name that does not fit the button = «Aggiungi in lista» (the card says whose it is). */
    fun button(list: String): String = (ON_BUTTON[list] ?: list).let { if (it.length <= 13) "Aggiungi a $it" else "Aggiungi in lista" }
    /** Only on the button: short names for suppliers whose own name does not fit (RONALDO, 2027-01-01). */
    private val ON_BUTTON = mapOf("Sun Distribuzione" to "Sunlux", "Sun Disbuzione" to "Sunlux", "Century Italia" to "Century",
        "S.N. Commerciale" to "S.N.", "Nestlè Purina Commerciale" to "Purina", "Cuki Confresco" to "Cuki", "Marchetti Angiolo" to "Marchetti")
}

/**
 * The app's own short message at the bottom (2027-01-01, in place of Android's): over the buttons of the page, 3 seconds; a tap or the
 * next scan takes it away.
 */
internal class NoticeHost(private val a: MainActivity) {
    private var now: View? = null
    private val off = Runnable { hide() }

    fun hide(slide: Boolean = true) {
        val v = now ?: return
        now = null
        a.main.removeCallbacks(off)
        val gone = { (v.parent as? ViewGroup)?.removeView(v); Unit }
        v.animate().cancel()
        if (slide && Moves.on()) v.animate().alpha(0f).translationY(a.ui.dpf(16f)).setDuration(160).withEndAction(gone).start() else gone()
    }

    fun show(s: Said) {
        hide(slide = false)
        val ui = a.ui
        val r = ui.row()
        r.background = ui.bg(C.NAVY, 18)
        r.elevation = ui.dpf(8f)
        r.setPadding(ui.dp(12), ui.dp(12), ui.dp(16), ui.dp(12))
        r.addView(ui.iconBadge(if (s.good) Icons.CHECK else Icons.CLOSE, if (s.good) C.GREEN else 0xFF475569.toInt(), Color.WHITE, 36, 20, 2.8f), ui.fixed(36, 36))
        val t = ui.col()
        t.addView(ui.text(s.title, 15f, Color.WHITE, ui.bold).lines(2))
        if (s.sub.isNotEmpty()) t.addView(ui.text(s.sub, 13f, 0xFFC3CAD9.toInt()).oneLine(), ui.lp(top = 1))
        r.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        r.contentDescription = s.title + " · " + s.sub
        r.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        ui.tap(r, 18) { hide() }
        now = r
        // under the item card (a card opened meanwhile covers it), over the page
        a.root.addView(r, a.root.indexOfChild(a.sheet.layer).coerceAtLeast(0),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(DEFAULT))
            })
        // over the buttons at the bottom of the page on screen, once they have their size
        r.alpha = 0f
        r.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            var placed = false
            override fun onPreDraw(): Boolean {
                if (now !== r) { r.viewTreeObserver.removeOnPreDrawListener(this); return true }
                if (!placed) {
                    placed = true
                    a.bottomBar()?.takeIf { it.isShown && it.height > 0 }?.let { b ->
                        val at = IntArray(2); val host = IntArray(2)
                        b.getLocationInWindow(at); a.root.getLocationInWindow(host)
                        val lp = r.layoutParams as FrameLayout.LayoutParams
                        val m = (a.root.height - (at[1] - host[1]) + ui.dp(12)).coerceIn(ui.dp(16), a.root.height / 2)
                        if (m != lp.bottomMargin) { lp.bottomMargin = m; r.layoutParams = lp; return false }
                    }
                }
                r.viewTreeObserver.removeOnPreDrawListener(this)
                if (Moves.on()) { r.translationY = ui.dpf(24f); r.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(Moves.EASE).start() } else r.alpha = 1f
                return true
            }
        })
        a.main.postDelayed(off, MS)
    }

    companion object { const val MS = 3_000L; private const val DEFAULT = 24 }
}
