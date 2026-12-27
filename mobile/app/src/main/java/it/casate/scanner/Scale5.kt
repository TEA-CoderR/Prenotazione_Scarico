package it.casate.scanner

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import kotlin.math.min

/**
 * The pages of 2026-12-27 were designed on a screen 390 wide; the store's scanners are narrower (360) and showed them
 * too big: lines broken, fewer rows. This lays a page out as on the design's screen and draws the whole of it smaller,
 * so sizes, spaces and line breaks are the design's own. Wider screens: nothing changes.
 */
internal class Scale5(ctx: Context, private val page: View) : FrameLayout(ctx) {
    private var k = 1f

    init { addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        k = factor(w / resources.displayMetrics.density)
        val mode = MeasureSpec.getMode(hs)
        val h = MeasureSpec.getSize(hs)
        page.measure(MeasureSpec.makeMeasureSpec(Math.round(w / k), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.round(h / k), mode))
        setMeasuredDimension(w, if (mode == MeasureSpec.EXACTLY) h else Math.round(page.measuredHeight * k))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        page.pivotX = 0f
        page.pivotY = 0f
        page.scaleX = k
        page.scaleY = k
        page.layout(0, 0, page.measuredWidth, page.measuredHeight)
    }

    companion object {
        const val WIDTH = 390f
        /** How much smaller on a screen `w` dp wide (never under 0.8: too small to read). */
        fun factor(w: Float): Float = min(1f, w / WIDTH).coerceAtLeast(0.8f)
    }
}
