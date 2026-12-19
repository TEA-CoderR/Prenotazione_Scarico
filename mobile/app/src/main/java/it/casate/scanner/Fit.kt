package it.casate.scanner

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.max
import kotlin.math.min

/**
 * A page that fits a shorter screen (2026-12-19, the store: «on the small scanners you only see half of the item
 * card, on the bigger ones everything is there»): the SAME layout, drawn a bit smaller, so that everything
 * (or everything down to [anchor]) is on the screen without scrolling. Nothing moves or wraps differently:
 * the page is laid out a little wider (screen width / scale) and the whole of it is scaled down, like the page
 * of a bigger screen. Never below [MIN_SCALE] (smaller text would be hard to read): what is left then scrolls as before.
 *
 * The scale only goes down while the same thing is on screen (a redraw that grows does not make the page jump
 * back and forth); [reset] for the next item.
 */
class FitFrame(ctx: Context, private val page: View) : FrameLayout(ctx) {
    /** Fit down to the bottom of this view (+ a little room), not the whole page (e.g. the product card: the stock). */
    var anchor: (() -> View?)? = null
    var scale = 1f
        private set
    private var floor = 1f
    /** The tallest this page has been: much shorter = the keyboard is up (keep the size, the page scrolls). */
    private var tallest = 0

    init {
        addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Next item: start again from full size. */
    fun reset() { floor = 1f; requestLayout() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        var s = floor
        tallest = max(tallest, h)
        val keyboard = h < tallest * 3 / 4
        if (Fit.enabled && w > 0 && h > 0 && !keyboard) {
            lay(w, h, s)
            var over = overflow()
            if (over > 1) {
                // too tall: smaller until it fits (laid out wider, a long name may take one line less: fits sooner)…
                var hi = s
                for (k in 0 until 4) {
                    hi = s
                    s = max(MIN_SCALE, min(s - 0.005f, h / (h / s + over)))
                    lay(w, h, s)
                    over = overflow()
                    if (over <= 1 || s <= MIN_SCALE) break
                }
                // …then the biggest size that still fits (no empty band left at the bottom)
                if (over <= 1) {
                    var lo = s
                    for (k in 0 until 5) {
                        if (hi - lo < 0.006f) break
                        val mid = (lo + hi) / 2
                        lay(w, h, mid)
                        if (overflow() <= 1) lo = mid else hi = mid
                    }
                    s = lo
                }
            }
        } else if (!Fit.enabled) s = 1f
        floor = s
        scale = s
        page.measure(MeasureSpec.makeMeasureSpec(Math.round(w / s), MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(Math.round(h / s), MeasureSpec.EXACTLY))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        page.pivotX = 0f
        page.pivotY = 0f
        page.scaleX = scale
        page.scaleY = scale
        page.layout(0, 0, page.measuredWidth, page.measuredHeight)
    }

    private fun lay(w: Int, h: Int, s: Float) {
        val pw = Math.round(w / s)
        val ph = Math.round(h / s)
        page.measure(MeasureSpec.makeMeasureSpec(pw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ph, MeasureSpec.EXACTLY))
        page.layout(0, 0, pw, ph)     // to know where the anchor is
    }

    /** How much of the page (in its own pixels) does not fit in its scrolling part. */
    private fun overflow(): Float {
        val sv = findScroll(page) ?: return 0f
        val content = sv.getChildAt(0) ?: return 0f
        val room = sv.height - sv.paddingTop - sv.paddingBottom
        val whole = content.measuredHeight
        val a = anchor?.invoke()
        val need = if (a != null && isInside(a, content)) {
            min(whole, bottomIn(a, content) + Math.round(16 * resources.displayMetrics.density))
        } else whole
        return (need - room).toFloat()
    }

    private fun isInside(v: View, root: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === root) return true; p = p.parent }
        return false
    }

    private fun bottomIn(v: View, root: View): Int {
        var y = v.height
        var p: View = v
        while (p !== root) {
            y += p.top
            p = p.parent as? View ?: return y
        }
        return y
    }

    private fun findScroll(v: View): ScrollView? {
        if (v is ScrollView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findScroll(v.getChildAt(i))?.let { return it }
        return null
    }

    companion object {
        /** 0.8 = text of 14 shows as about 11: still easy to read on the scanners. */
        const val MIN_SCALE = 0.8f
    }
}

internal object Fit {
    /** Off only in the screenshots «before» (test app, --es fit 0). */
    var enabled = true
    /** Screenshots only (--es sup below): the supplier on a row of its own at the bottom of the product card. */
    var supplierBelow = false
}

/** A full page that fits the screen (see [FitFrame]); `anchor` = fit only down to that view. */
internal fun MainActivity.fitted(root: View, anchor: (() -> View?)? = null): FitFrame =
    FitFrame(this, root).also { it.anchor = anchor }
