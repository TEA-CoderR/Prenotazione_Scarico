package it.casate.scanner

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup

/** The order of the tiles on Oggi: what this scanner saved, new tiles at the end, tiles that do not exist any more left out. */
internal object TileOrder {
    fun apply(saved: String?, all: List<String>): List<String> {
        val s = saved.orEmpty().split(',').filter { it in all }.distinct()
        return s + all.filter { it !in s }
    }
    /** [key] moved to place [to], the others make room. */
    fun <T> move(l: List<T>, key: T, to: Int): List<T> = (l - key).toMutableList().apply { add(to.coerceIn(0, size), key) }
}

/**
 * The tiles of Oggi, two per row, all the same size (2026-12-29, the user: «press and hold, then drag, so I can put them in the
 * order I want»). A tap opens the module as before; press and hold lifts the tile, the others make room under the finger.
 */
internal class TileGrid(ctx: Context, private val gap: Int, private val onOrder: (List<String>) -> Unit) : ViewGroup(ctx) {
    private var order = ArrayList<View>()
    private var held: View? = null
    private var grabX = 0f
    private var grabY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var cellW = 0
    private var cellH = 0
    /** A tile is in the hand: the page must not be drawn again. */
    val dragging get() = held != null

    fun add(key: String, v: View) {
        v.tag = key
        order.add(v)
        addView(v)
        v.setOnLongClickListener { lift(v); true }
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        cellW = (w - gap) / 2
        val cw = MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY)
        cellH = 0
        for (v in order) { v.measure(cw, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); cellH = maxOf(cellH, v.measuredHeight) }
        for (v in order) v.measure(cw, MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY))
        val rows = (order.size + 1) / 2
        setMeasuredDimension(w, rows * cellH + (rows - 1).coerceAtLeast(0) * gap)
    }

    private fun xOf(i: Int) = (i % 2) * (cellW + gap)
    private fun yOf(i: Int) = (i / 2) * (cellH + gap)
    private fun place() { for ((i, v) in order.withIndex()) v.layout(xOf(i), yOf(i), xOf(i) + cellW, yOf(i) + cellH) }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place()

    private fun lift(v: View) {
        held = v
        grabX = lastX - v.left
        grabY = lastY - v.top
        parent?.requestDisallowInterceptTouchEvent(true)       // the page does not scroll while a tile is in the hand
        v.haptic(true)
        v.isPressed = false
        v.elevation = 8 * resources.displayMetrics.density
        v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start()
    }

    private fun drag(x: Float, y: Float) {
        val v = held ?: return
        val i = order.indexOf(v)
        val col = if (x < width / 2f) 0 else 1
        val row = (y / (cellH + gap)).toInt().coerceIn(0, (order.size - 1) / 2)
        val to = (row * 2 + col).coerceIn(0, order.size - 1)
        if (to != i) {
            val was = order.associateWith { (it.left + it.translationX) to (it.top + it.translationY) }
            order = ArrayList(TileOrder.move(order, v, to))
            place()
            for (o in order) if (o !== v) {
                val (px, py) = was.getValue(o)
                if (px == o.left.toFloat() && py == o.top.toFloat()) continue
                o.translationX = px - o.left
                o.translationY = py - o.top
                o.animate().translationX(0f).translationY(0f).setDuration(180).start()
            }
            v.haptic()
        }
        v.translationX = x - grabX - v.left
        v.translationY = y - grabY - v.top
    }

    private fun drop() {
        val v = held ?: return
        held = null
        parent?.requestDisallowInterceptTouchEvent(false)
        v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(180).withEndAction { v.elevation = 0f }.start()
        onOrder(order.map { it.tag as String })
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastX = ev.x
        lastY = ev.y
        return super.dispatchTouchEvent(ev)
    }
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (held == null) return false
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) drop() else drag(ev.x, ev.y)
        return true
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (held == null) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> drag(ev.x, ev.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drop()
        }
        return true
    }
}
