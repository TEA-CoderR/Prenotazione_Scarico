package it.casate.scanner

import android.animation.ValueAnimator
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView

/**
 * Lists that stay where they were and can be searched (2026-12-01, the store: «every time I open an item and come
 * back the list is at the top», «sometimes the list jumps to the top by itself», «a search button on these lists»).
 *
 *  · Every page is rebuilt when something changes (render()): a list ScrollView tagged with [keep] gets back the
 *    position it had, so coming back from an item, the sync every minute or a −/+ in the list no longer jump to the top.
 *  · [Finder]: a round search button floating at the bottom right of the list. Tap = it stretches into a search
 *    field and the list shows only the lines with those words. It fades away after 2 s without scrolling and comes
 *    back as soon as the list moves; with a search typed it stays.
 * Positions and searches are forgotten when the store goes to another page (MainActivity.go).
 */
internal object Lists {
    val scroll = HashMap<String, Int>()
    val query = HashMap<String, String>()
    fun forget() { scroll.clear(); query.clear() }
    const val TAG = "keep:"
}

/** This list keeps its position under `key` (different views of a page = different keys). */
internal fun ScrollView.keep(key: String): ScrollView { tag = Lists.TAG + key; return this }
/** A row of chips that slides sideways keeps its position too (the chip chosen stays in sight). */
internal fun HorizontalScrollView.keep(key: String): HorizontalScrollView { tag = Lists.TAG + key; return this }

private fun kept(v: View): String? = (v.tag as? String)?.takeIf { (v is ScrollView || v is HorizontalScrollView) && it.startsWith(Lists.TAG) }

/** Before the page is replaced: where each kept list is now. */
internal fun saveScrolls(v: View) {
    kept(v)?.let { Lists.scroll[it] = if (v is HorizontalScrollView) v.scrollX else v.scrollY }
    if (v is ViewGroup) for (i in 0 until v.childCount) saveScrolls(v.getChildAt(i))
}

/** After the new page is in: each kept list goes back where it was, before the first frame is drawn (no flash at the top). */
internal fun restoreScrolls(v: View) {
    kept(v)?.let { t ->
        val y = Lists.scroll[t] ?: 0
        if (y > 0) v.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnPreDrawListener(this)
                if (v is HorizontalScrollView) v.scrollTo(y, 0) else v.scrollTo(0, y)
                return true
            }
        })
    }
    if (v is ViewGroup) for (i in 0 until v.childCount) restoreScrolls(v.getChildAt(i))
}

/**
 * The search of one list page. Build the page as before and register what can be found:
 * [row] a line (with its words), [sep] a divider between lines, [group] a title or a card (hidden when none of the
 * lines registered after it is found), [extra] something that makes no sense while searching (hint, «add all»).
 * Then [host] puts the list and the floating button together.
 */
internal class Finder(private val a: MainActivity, private val key: String) {
    private class Row(val v: View, val hay: String, val folded: Boolean)
    private val rows = ArrayList<Row>()
    private val seps = LinkedHashSet<View>()
    private val groups = ArrayList<Pair<View, ArrayList<View>>>()
    private val extras = ArrayList<View>()
    private var empty: TextView? = null
    private var scroll: ScrollView? = null

    private lateinit var pill: FrameLayout
    private lateinit var field: EditText
    private lateinit var clear: View
    private var open = false
    /** The search is a field always on top of the page ([bar]), not the floating button (2026-12-10, the store). */
    private var onTop = false
    private var shown = true
    private var anim: ValueAnimator? = null
    private val ui get() = a.ui

    val query get() = Lists.query[key].orEmpty()
    /** The list moved: (new position, how much). */
    var onScroll: ((Int, Int) -> Unit)? = null
    /** Room under the floating button (something else floats at the bottom of the page). */
    var lift = 0
    /** Called after the lines shown change (the search typed). */
    var onFilter: (() -> Unit)? = null
    /** This line is on screen now (found by the search, or no search). */
    fun shown(v: View): Boolean = v.visibility == View.VISIBLE
    /** The field has the focus (keyboard up): the page is not redrawn from the background meanwhile. */
    val typing get() = (open || onTop) && ::field.isInitialized && field.hasFocus()

    /** A line found by these words; `folded` = hidden unless searching (a closed section of the list). */
    fun <V : View> row(v: V, vararg words: String?, folded: Boolean = false): V {
        rows += Row(v, ListSearch.hay(*words), folded)
        groups.lastOrNull()?.second?.add(v)
        return v
    }
    fun <V : View> sep(v: V): V { seps += v; return v }
    fun <V : View> group(v: V): V { groups += v to ArrayList(); return v }
    fun <V : View> extra(v: V): V { extras += v; if (query.isNotBlank()) v.visibility = View.GONE; return v }

    /** The list (its body is the ScrollView's child) with the floating search button over it. */
    fun host(sv: ScrollView): View {
        scroll = sv
        val frame = PullFrame(a, sv) { a.pullRefresh() }
        (sv.getChildAt(0) as? ViewGroup)?.let { body ->
            // «nothing found» on top of the list; room at the bottom so the button never covers the last line
            empty = ui.text("", 14f, C.MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(ui.dp(24), ui.dp(36), ui.dp(24), ui.dp(12))
                visibility = View.GONE
            }
            // just above the first title / line (under the summary of «Ordini passati»), at the top otherwise
            val first = groups.firstOrNull()?.first ?: rows.firstOrNull()?.v
            val at = first?.takeIf { it.parent === body }?.let { body.indexOfChild(it) } ?: 0
            body.addView(empty, at, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            body.addView(View(a), ViewGroup.LayoutParams(1, ui.dp(64)))
        }
        sv.setOnScrollChangeListener { _, _, y, _, oy -> if (y != oy) { appear(); onScroll?.invoke(y, y - oy) } }
        if (onTop) { refilter(); return frame }
        frame.addView(makePill(), FrameLayout.LayoutParams(ui.dp(SIZE), ui.dp(SIZE), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(ui.dp(MARGIN), 0, ui.dp(MARGIN), ui.dp(MARGIN) + lift)
        })
        refilter()
        if (query.isNotEmpty()) {
            // came back with a search on (from an item, after a sync): field already open, no animation
            open = true
            field.visibility = View.VISIBLE
            field.alpha = 1f
            clear.visibility = View.VISIBLE
            setWidth(FrameLayout.LayoutParams.MATCH_PARENT)
            styleOpen(true)
        }
        a.main.removeCallbacks(hideLater)
        a.main.postDelayed(hideLater, IDLE_MS)
        return frame
    }

    /**
     * The search field always on top of the page, under the title (2026-12-10, the store: «a search box wherever one
     * is needed»): put the returned view in the page before [host]; the floating button is then not used.
     */
    fun bar(hint: String = "Cerca nella lista"): View {
        onTop = true
        val box = FrameLayout(a)
        box.background = ui.bg(C.CARD, 14, C.LINE)
        box.contentDescription = hint
        box.addView(ui.icon(Icons.SEARCH, C.MUTED, 20, 2.2f),
            FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
        makeField(hint)
        field.visibility = View.VISIBLE
        field.alpha = 1f
        field.setOnFocusChangeListener { _, has -> box.background = if (has) ui.bg(C.CARD, 14, C.BLUE, 2) else ui.bg(C.CARD, 14, C.LINE) }
        box.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
            marginStart = ui.dp(44); marginEnd = ui.dp(44)
        })
        clear = ui.icon(Icons.CLOSE, C.MUTED, 36, 2.2f).apply {
            setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9))
            contentDescription = "Cancella la ricerca"
            visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
        }
        ui.tap(clear, 999) { clearTop() }
        box.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
        box.setOnClickListener { field.requestFocus(); a.showKeyboard(field) }
        box.layoutParams = android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(48))
        return box
    }

    /** The × of the field on top: the search is cleared, the whole list is back, the keyboard goes away. */
    private fun clearTop() {
        if (field.text.isNotEmpty()) field.setText("")
        a.hideKeyboard(field)
        field.clearFocus()
        a.focusSink()
    }

    private fun makePill(): View {
        pill = FrameLayout(a)
        pill.background = ui.bg(C.CARD, 999, C.LINE2)
        pill.elevation = ui.dpf(6f)
        pill.contentDescription = "Cerca nella lista"
        val icon = ui.icon(Icons.SEARCH, C.INK, 20, 2.2f)
        pill.addView(icon, FrameLayout.LayoutParams(ui.dp(20), ui.dp(20), Gravity.START or Gravity.CENTER_VERTICAL).apply { marginStart = ui.dp(14) })
        makeField("Cerca nome o codice")
        field.setOnFocusChangeListener { _, has -> if (has) a.main.removeCallbacks(hideLater) else a.main.postDelayed(hideLater, IDLE_MS) }
        pill.addView(field, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
            marginStart = ui.dp(44); marginEnd = ui.dp(44)
        })
        clear = ui.icon(Icons.CLOSE, C.MUTED, 36, 2.2f).apply {
            setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9))
            contentDescription = "Chiudi la ricerca"
            visibility = View.GONE
        }
        ui.tap(clear, 999) { if (field.text.isNotEmpty()) { field.setText(""); field.requestFocus() } else close() }
        pill.addView(clear, FrameLayout.LayoutParams(ui.dp(36), ui.dp(36), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = ui.dp(6) })
        ui.tap(pill, 999) { if (!open) expand() else { field.requestFocus(); a.showKeyboard(field) } }
        return pill
    }

    private fun makeField(hintText: String) {
        field = EditText(a).apply {
            hint = hintText
            setHintTextColor(C.FAINT)
            setTextColor(C.INK)
            textSize = 15f
            background = null
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setPadding(0, 0, 0, 0)
            setText(query)
            visibility = View.GONE
            alpha = 0f
            setOnEditorActionListener { v, _, _ -> a.hideKeyboard(v); v.clearFocus(); a.focusSink(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) {
                    val q = e?.toString().orEmpty()
                    if (q == query) return
                    if (q.isEmpty()) Lists.query.remove(key) else Lists.query[key] = q
                    if (onTop && ::clear.isInitialized) clear.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                    refilter()
                    // on top: the list goes back to where the results start (the field stays in sight)
                    scroll?.let { sv -> if (onTop) sv.scrollTo(0, minOf(sv.scrollY, topOfResults())) else sv.scrollTo(0, 0) }
                }
            })
        }
    }

    /** Where the first title / line of the list starts (the field on top of a list that scrolls stays in sight). */
    private fun topOfResults(): Int = (empty?.takeIf { it.visibility == View.VISIBLE }?.top
        ?: groups.firstOrNull { it.first.visibility == View.VISIBLE }?.first?.top
        ?: rows.firstOrNull { it.v.visibility == View.VISIBLE }?.v?.top ?: 0).let { (it - ui.dp(120)).coerceAtLeast(0) }

    /** Open = the search field of the lists (white card, thin border, like the old «Cerca nome o codice» row);
     *  closed = the round button (2026-12-10, the store: keep only the button, but its field should look like that row). */
    private fun styleOpen(on: Boolean) {
        pill.background = if (on) ui.bg(C.CARD, 16, C.LINE, 2) else ui.bg(C.CARD, 999, C.LINE2)
    }

    private fun fullWidth(): Int = ((pill.parent as? View)?.width ?: 0).let { w -> if (w > 0) w - ui.dp(MARGIN) * 2 else ui.dp(SIZE) }

    private fun setWidth(w: Int) {
        val lp = pill.layoutParams ?: return
        lp.width = w
        pill.layoutParams = lp
    }

    private fun animateWidth(to: Int, ms: Long, end: () -> Unit = {}) {
        anim?.cancel()
        anim = ValueAnimator.ofInt(pill.width.coerceAtLeast(ui.dp(SIZE)), to).apply {
            duration = ms
            interpolator = EASE
            addUpdateListener { setWidth(it.animatedValue as Int) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(x: android.animation.Animator) { end() }
            })
            start()
        }
    }

    /** The button stretches to the left into the search field (the magnifier stays where it is). */
    private fun expand() {
        open = true
        appear()
        a.main.removeCallbacks(hideLater)
        pill.haptic()
        styleOpen(true)
        field.visibility = View.VISIBLE
        field.alpha = 0f
        clear.visibility = View.VISIBLE
        clear.alpha = 0f
        animateWidth(fullWidth(), 320)
        field.animate().alpha(1f).setStartDelay(120).setDuration(200).start()
        clear.animate().alpha(1f).setStartDelay(160).setDuration(180).start()
        field.requestFocus()
        field.post { if (open) a.showKeyboard(field) }
    }

    /** Back to the round button (the search is cleared, the whole list is back). */
    fun close() {
        if (!open) return
        open = false
        a.hideKeyboard(field)
        field.clearFocus()
        if (field.text.isNotEmpty()) field.setText("")
        field.animate().alpha(0f).setStartDelay(0).setDuration(120).start()
        clear.animate().alpha(0f).setStartDelay(0).setDuration(100).start()
        animateWidth(ui.dp(SIZE), 260) {
            if (!open) { field.visibility = View.GONE; clear.visibility = View.GONE; styleOpen(false) }
        }
        a.focusSink()
        a.main.removeCallbacks(hideLater)
        a.main.postDelayed(hideLater, IDLE_MS)
    }

    /** Back key: closes the search first. */
    fun back(): Boolean {
        if (onTop) {
            if (!::field.isInitialized || (!field.hasFocus() && field.text.isEmpty())) return false
            clearTop(); return true
        }
        if (!open) return false; close(); return true
    }
    /** Opens the search field (the search row at the top of a page). */
    fun openSearch() {
        if (onTop) { field.requestFocus(); field.post { a.showKeyboard(field) }; return }
        if (!open) expand()
    }

    /** The list moved: the button comes back (and goes away again 2 s after the list stops). */
    private fun appear() {
        if (onTop || !::pill.isInitialized) return
        if (!shown) {
            shown = true
            pill.visibility = View.VISIBLE
            pill.animate().cancel()
            pill.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(180).setInterpolator(EASE).start()
        }
        a.main.removeCallbacks(hideLater)
        a.main.postDelayed(hideLater, IDLE_MS)
    }

    private val hideLater = Runnable {
        if (onTop || !::pill.isInitialized || !pill.isAttachedToWindow || !shown) return@Runnable
        if (open && (field.hasFocus() || query.isNotEmpty())) return@Runnable      // searching: it stays
        if (open) close()
        shown = false
        pill.animate().cancel()
        pill.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).translationY(ui.dpf(8f)).setDuration(220).setInterpolator(EASE)
            .withEndAction { if (!shown) pill.visibility = View.INVISIBLE }.start()
    }

    /** Shows only the lines with the words searched (all of them when the search is empty). */
    private fun refilter() {
        val q = query
        val on = q.isNotBlank()
        var found = 0
        val vis = HashSet<View>()
        for (r in rows) {
            val show = if (on) ListSearch.matches(r.hay, q) else !r.folded
            r.v.visibility = if (show) View.VISIBLE else View.GONE
            if (show) { vis += r.v; found++ }
        }
        for ((g, members) in groups) g.visibility = if (!on || members.any { it in vis }) View.VISIBLE else View.GONE
        for (x in extras) x.visibility = if (on) View.GONE else View.VISIBLE
        // a divider stays only between two lines that are both shown
        for (p in seps.mapNotNull { it.parent as? ViewGroup }.distinct()) {
            val kids = (0 until p.childCount).map { p.getChildAt(it) }
            for ((i, s) in kids.withIndex()) {
                if (s !in seps) continue
                val before = kids.subList(0, i).lastOrNull { it !in seps }
                val after = kids.subList(i + 1, kids.size).any { it !in seps && it.visibility == View.VISIBLE }
                s.visibility = if (before != null && before.visibility == View.VISIBLE && after) View.VISIBLE else View.GONE
            }
        }
        empty?.let { e ->
            e.visibility = if (on && found == 0 && rows.isNotEmpty()) View.VISIBLE else View.GONE
            e.text = "Nessun articolo con «${q.trim()}»"
        }
        onFilter?.invoke()
    }

    companion object {
        const val SIZE = 48
        const val MARGIN = 16
        const val IDLE_MS = 2000L
        /** Material «emphasized» curve: fast start, long soft landing. */
        private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    }
}

/**
 * Pull down from the top of a list = update (2026-12-01): the catalog, the list and the office's answers, like
 * «Aggiorna catalogo e lista» in the menu. A round arrow follows the finger and turns; let go past the line = it spins
 * while updating (the page is redrawn when new data arrives).
 */
internal class PullFrame(private val a: MainActivity, private val sv: ScrollView, private val onRefresh: () -> Unit) : FrameLayout(a) {
    private val ui get() = a.ui
    private val slop = android.view.ViewConfiguration.get(a).scaledTouchSlop
    private val max = ui.dpf(110f)
    private val line = ui.dpf(70f)
    private var y0 = 0f
    private var x0 = 0f
    private var pulling = false
    private var dist = 0f
    private val ball: FrameLayout = FrameLayout(a).apply {
        background = ui.circle(C.CARD)
        elevation = ui.dpf(4f)
        alpha = 0f
        visibility = View.INVISIBLE
    }
    private val arrow = ui.icon(Icons.REFRESH, C.BLUE, 20, 2.4f)

    init {
        addView(sv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        ball.addView(arrow, LayoutParams(ui.dp(20), ui.dp(20), Gravity.CENTER))
        addView(ball, LayoutParams(ui.dp(40), ui.dp(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = -ui.dp(44) })
    }

    override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { y0 = e.y; x0 = e.x; pulling = false }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dy = e.y - y0
                if (!pulling && dy > slop && dy > Math.abs(e.x - x0) && !sv.canScrollVertically(-1) && !spinning) {
                    pulling = true
                    y0 = e.y
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
        }
        return pulling
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (!pulling) return super.onTouchEvent(e)
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_MOVE -> {
                // the further the finger goes, the slower the arrow follows (feels elastic)
                val raw = (e.y - y0).coerceAtLeast(0f)
                dist = max * (1f - Math.exp((-raw / max).toDouble()).toFloat())
                follow(dist)
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                pulling = false
                if (dist >= line * 0.85f && e.actionMasked == android.view.MotionEvent.ACTION_UP) spin() else back()
            }
        }
        return true
    }

    private var spinning = false

    private fun follow(d: Float) {
        ball.visibility = View.VISIBLE
        ball.animate().cancel()
        ball.translationY = d
        ball.alpha = (d / line).coerceIn(0f, 1f)
        val s = 0.6f + 0.4f * (d / line).coerceIn(0f, 1f)
        ball.scaleX = s; ball.scaleY = s
        arrow.rotation = d / line * 270f
        if (d >= line * 0.85f && !armed) { armed = true; ball.haptic() } else if (d < line * 0.85f) armed = false
    }
    private var armed = false

    private fun back() {
        armed = false
        ball.animate().translationY(0f).alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(200)
            .withEndAction { if (!pulling && !spinning) ball.visibility = View.INVISIBLE }.start()
    }

    private fun spin() {
        spinning = true
        ball.animate().translationY(line * 0.85f).setDuration(150).start()
        arrow.animate().rotationBy(360f * 3).setDuration(1500).setInterpolator(android.view.animation.LinearInterpolator()).start()
        onRefresh()
        // the page is usually redrawn before (new data); otherwise the arrow goes away by itself
        a.main.postDelayed({ spinning = false; if (isAttachedToWindow) back() }, 1500)
    }
}

/** Pull down = «Aggiorna catalogo e lista» (and, on «Ordini passati», the orders again). */
internal fun MainActivity.pullRefresh() {
    refreshCatalog(true)
    sync(quiet = false)
    if (tab == MainActivity.Tab.HISTORY) loadHistory(true)
}

/** The search field on top of a list page, with the page's margins (Finder.bar). */
internal fun MainActivity.searchBar(find: Finder, hint: String, top: Int = 10, bottom: Int = 2): View {
    val c = ui.col()
    c.setBackgroundColor(C.CANVAS)
    c.setPadding(ui.dp(16), ui.dp(top), ui.dp(16), ui.dp(bottom))
    c.addView(find.bar(hint))
    return c
}
