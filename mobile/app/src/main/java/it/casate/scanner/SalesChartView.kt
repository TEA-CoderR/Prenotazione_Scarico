package it.casate.scanner

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The bars, drawn on one canvas so the levels can zoom into each other. Taps and sideways drags are its own; a drag
 * up or down goes to the page (it scrolls as before).
 */
@SuppressLint("ViewConstructor")
internal class SalesChartView(ctx: Context, private val s: Series, val st: ChartState, private val onLevel: () -> Unit,
                              private val onMessage: (String) -> Unit) : View(ctx) {
    private val dm = ctx.resources.displayMetrics
    private fun dp(v: Float) = v * dm.density
    private fun sp(v: Float) = v * dm.scaledDensity
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val line = Paint().apply { color = C.LINE; strokeWidth = 1f }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFFC3C9D5.toInt(); strokeWidth = dp(1f); pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
    }
    private val bold = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
    private val plain = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
    private val path = Path()
    private val rect = RectF()
    private val top = DoubleArray(3) { 1.0 }
    /** first day of the week the header talks about = the blue bar */
    private var head = Long.MIN_VALUE
    private val grid = Paint().apply { color = 0xFFDCE1EA.toInt(); strokeWidth = dp(1f) }

    private class Anim(val from: Int, val to: Int, val a0: Double, val b0: Double, val a1: Double, val b1: Double, val t0: Long, val dur: Long)
    private var anim: Anim? = null
    private var flash: Pair<Bar, Long>? = null
    private var pressed: Bar? = null
    private val reduce = ValueAnimator.areAnimatorsEnabled().not()

    init {
        isFocusable = false                 // the scanner's keys: no grey focus box over the chart (PR #54)
        defaultFocusHighlightEnabled = false
        for (l in 0..2) if (s.has(l)) top[l] = visMax(l, if (l == st.level) st.a else wholeA(l), if (l == st.level) st.b else wholeB(l))
        contentDescription = "Vendite"
        markHead()
    }

    private fun markHead() { if (st.level == 1) head = SalesChart.headWeek(s, st.b)?.s ?: Long.MIN_VALUE }

    private fun wholeA(l: Int) = s.bars(l).first().s.toDouble()
    private fun wholeB(l: Int) = s.bars(l).last().e.toDouble()

    private fun visMax(l: Int, a: Double, b: Double): Double {
        var m = 0.0
        for (it in s.bars(l)) if (it.e > a && it.s < b && !it.noData) m = max(m, max(it.v, it.pv ?: 0.0))
        return max(m, if (l == 2) 3.0 else 1.0)
    }

    // ---------------------------------------------------------------- moving between levels
    /** Go to [to] (animated); [push] = the back key comes back here. */
    fun go(to: ChartState.Snap, push: Boolean = true) {
        if (push) st.stack.add(st.snap())
        val from = st.level
        val a0 = st.a; val b0 = st.b
        if (to.level == 0 && from != 0) {
            val c = (a0 + b0) / 2
            s.months.firstOrNull { c >= it.s && c < it.e }?.let { flash = it to SystemClock.uptimeMillis() + 300 }
        }
        st.set(to)
        markHead()
        top[to.level] = visMax(to.level, to.a, to.b)
        anim = Anim(from, to.level, a0, b0, to.a, to.b, SystemClock.uptimeMillis(), if (reduce) 0 else if (from == to.level) 240 else 420)
        onLevel()
        postInvalidateOnAnimation()
    }

    /** The back key: one step back; false = nothing to go back to (the card closes). */
    fun back(): Boolean {
        if (st.stack.isEmpty()) return false
        go(st.stack.removeAt(st.stack.size - 1), push = false)
        return true
    }

    fun jump(level: Int) { if (anim == null) SalesChart.jump(s, st, level)?.let { go(it) } }

    // ---------------------------------------------------------------- drawing
    private var winA = st.a
    private var winB = st.b
    private fun x(t: Double) = ((t - winA) / (winB - winA) * width).toFloat()
    private val labelH get() = dp(16f)
    private val numH get() = dp(16f)
    private fun bh() = height - labelH - numH
    private fun hOf(l: Int, v: Double) = (v / top[l] * bh()).toFloat()
    private fun parentH(pl: Int, t: Double): Float = s.bars(pl).firstOrNull { t >= it.s && t < it.e }?.let { hOf(pl, it.v) } ?: 0f
    private fun sm(a: Float, b: Float, p: Float): Float { val x = ((p - a) / (b - a)).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    private fun ease(p: Float) = if (p < .5f) 4 * p * p * p else 1 - (-2 * p + 2).pow(3) / 2

    private fun drawBar(c: Canvas, left: Float, w: Float, h: Float, color: Int, alpha: Float) {
        val base = height - labelH
        val hh = max(h, 1f)
        val r = min(dp(3f), min(w / 2, hh))
        bar.color = color; bar.alpha = (alpha * 255).toInt()
        path.reset()
        rect.set(left, base - hh, left + w, base)
        path.addRoundRect(rect, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
        c.drawPath(path, bar)
    }

    private fun drawNum(c: Canvas, v: Double, cx: Float, y: Float, size: Float, color: Int, b: Boolean, alpha: Float) {
        txt.textSize = sp(size); txt.typeface = if (b) bold else plain; txt.color = color; txt.alpha = (alpha * 255).toInt()
        c.drawText(SalesChart.num(Math.round(v).toDouble()), cx, y, txt)
    }

    private fun band(c: Canvas, a: Double, b: Double, alpha: Float) {
        if (alpha <= 0.01f) return
        bar.color = 0xFFEEF2FF.toInt(); bar.alpha = (alpha * 255).toInt()
        rect.set(x(a) + 1, 0f, x(b) - 1, height.toFloat())
        c.drawRoundRect(rect, dp(8f), dp(8f), bar)
    }

    private fun drawLevel(c: Canvas, l: Int, alpha: Float, morph: Float, pl: Int?) {
        if (alpha <= 0.01f) return
        val base = height - labelH
        if (l == 1) drawMonths(c, alpha)
        for (it in s.bars(l)) {
            val on = if (l == 1) it.s == head else it.cur
            val x0 = x(it.s.toDouble()); val x1 = x(it.e.toDouble())
            if (x1 < -dp(40f) || x0 > width + dp(40f)) continue
            val sw = x1 - x0; val cx = (x0 + x1) / 2
            var h = hOf(l, it.v)
            if (pl != null && morph < 1f) h = parentH(pl, (it.s + it.e) / 2.0) + (h - parentH(pl, (it.s + it.e) / 2.0)) * morph
            val press = pressed === it
            when {
                l == 0 -> {
                    val bw = min(max(sw * .4f, 1f), dp(13f)); val g = min(dp(2f), sw * .05f)
                    val hp = hOf(0, it.pv ?: 0.0)
                    if (it.pv != null) drawBar(c, cx - bw - g / 2, bw, hp, if (press) 0xFFBCC3D0.toInt() else PREV_GREY, alpha)
                    val bx = if (it.pv != null) cx + g / 2 else cx - bw / 2
                    drawBar(c, bx, bw, if (it.v > 0) max(h, dp(2f)) else h, if (it.cur) C.BLUE else if (press) BAR_PRESSED else BAR_SOFT, alpha)
                    if (sw >= dp(22f)) {
                        if (it.pv != null) drawNum(c, it.pv, cx - bw / 2 - g / 2, base - max(hp, 1f) - dp(4f), 9f, C.MUTED, false, alpha)
                        drawNum(c, it.v, bx + bw / 2, base - max(h, 1f) - dp(4f), if (it.pv != null) 9f else 11f,
                            if (it.cur) C.BLUE else if (it.v > 0) C.INK else C.FAINT, true, alpha)
                    }
                }
                it.noData -> {
                    val bw = min(max(sw * .5f, 1f), dp(22f))
                    dash.alpha = (alpha * 255).toInt()
                    c.drawRect(cx - bw / 2, base - dp(14f), cx + bw / 2, base - dp(.5f), dash)
                }
                else -> {
                    val bw = min(max(sw * .55f, 1f), dp(if (l == 2) 22f else 16f))
                    drawBar(c, cx - bw / 2, bw, if (it.v > 0) max(h, dp(3f)) else h, if (on) C.BLUE else if (press) BAR_PRESSED else BAR_SOFT, alpha)
                    if (sw >= dp(14f)) drawNum(c, it.v, cx, base - max(h, 1f) - dp(4f), 11f, if (on) C.BLUE else if (it.v > 0) C.INK else C.FAINT, true, alpha)
                }
            }
            if (it.label.isNotEmpty() && sw >= dp(if (l == 2) 34f else 20f)) {
                txt.textSize = sp(11f); txt.typeface = plain
                txt.color = if (it.cur) C.BLUE else if (it.noData) C.FAINT else C.MUTED; txt.alpha = (alpha * 255).toInt()
                c.drawText(it.label, cx, base + dp(13f), txt)
            }
        }
    }

    /** Weeks: a thin line on the 1st of each month, its name at the right of it (January with the year). */
    private fun drawMonths(c: Canvas, alpha: Float) {
        val base = height - labelH
        grid.alpha = (alpha * 255).toInt()
        var m = LocalDate.ofEpochDay(ceil(winA).toLong()).let { if (it.dayOfMonth == 1) it else it.withDayOfMonth(1).plusMonths(1) }
        while (m.toEpochDay() < winB) {
            val px = x(m.toEpochDay().toDouble())
            val next = x(m.plusMonths(1).toEpochDay().toDouble())
            txt.textSize = sp(11f); txt.typeface = plain; txt.color = C.MUTED; txt.alpha = (alpha * 255).toInt()
            val name = SalesChart.MONTHS_SHORT[m.monthValue - 1] + if (m.monthValue == 1) " ${m.year}" else ""
            val w = txt.measureText(name)
            // no room for the name (the last days on the right): no line either
            if (px + dp(4f) + w <= min(next, width.toFloat())) {
                c.drawLine(px, 0f, px, height.toFloat(), grid)
                c.drawText(name, px + dp(4f) + w / 2, base + dp(13f), txt)
            }
            m = m.plusMonths(1)
        }
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        val now = SystemClock.uptimeMillis()
        var more = false
        // what is drawn: (level, alpha, morph = how far the finer bars have grown from their parent's height, parent)
        var show = listOf(Triple(st.level, 1f, 1f) to (null as Int?))
        val an = anim
        if (an != null) {
            val p = if (an.dur == 0L) 1f else ((now - an.t0).toFloat() / an.dur).coerceIn(0f, 1f)
            val e = ease(p)
            val wa = an.b0 - an.a0; val wb = an.b1 - an.a1
            if (abs(wa - wb) < 1e-6) { winA = an.a0 + (an.a1 - an.a0) * e; winB = winA + wb }
            else {
                // zoom: the width changes geometrically and the start follows it (the tapped bar stays under the finger)
                val ww = wa.pow(1.0 - e) * wb.pow(e.toDouble()); val q = (wa - ww) / (wa - wb)
                winA = an.a0 + (an.a1 - an.a0) * q; winB = winA + ww
            }
            if (an.from != an.to) {
                val co = min(an.from, an.to); val fi = max(an.from, an.to)
                show = if (an.to > an.from) listOf(Triple(co, 1 - sm(0f, .6f, p), 1f) to null, Triple(fi, sm(.15f, .85f, p), sm(.15f, 1f, p)) to co)
                       else listOf(Triple(co, sm(.4f, 1f, p), 1f) to null, Triple(fi, 1 - sm(.15f, .85f, p), 1 - sm(0f, .8f, p)) to co)
            }
            if (p >= 1f) { anim = null; winA = st.a; winB = st.b } else more = true
        } else { winA = st.a; winB = st.b }
        // while dragging the bars rescale smoothly to what is on screen
        if (anim == null) {
            val l = st.level; val t = visMax(l, winA, winB)
            if (abs(t - top[l]) > .01) { top[l] += (t - top[l]) * .25; more = true }
        }
        st.focus?.let { f -> show.firstOrNull { it.first.first == 1 }?.let { band(c, f.first, f.second, it.first.second) } }
        flash?.let { (m, t0) ->
            val a = 1f - ((now - t0).toFloat() / 1400f).coerceIn(0f, 1f)
            val m0 = show.firstOrNull { it.first.first == 0 }
            if (now < t0) { band(c, m.s.toDouble(), m.e.toDouble(), m0?.first?.second ?: 0f); more = true }
            else if (a > 0f) { band(c, m.s.toDouble(), m.e.toDouble(), a * (m0?.first?.second ?: 1f)); more = true } else flash = null
        }
        c.drawLine(0f, height - labelH + .5f, width.toFloat(), height - labelH + .5f, line)
        for ((t, pl) in show) drawLevel(c, t.first, t.second, t.third, pl)
        if (more) postInvalidateOnAnimation()
    }

    // ---------------------------------------------------------------- touch
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f; private var downY = 0f
    private var dragging = false
    private var dragA = 0.0
    private var vt: VelocityTracker? = null

    private fun hit(px: Float): Bar? = s.bars(st.level).firstOrNull { px >= x(it.s.toDouble()) && px < x(it.e.toDouble()) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (anim != null) { anim = null; flash = null }       // a touch stops the animation where it is going
                downX = e.x; downY = e.y; dragging = false; dragA = st.a
                vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(e) }
                pressed = hit(e.x)?.takeIf { st.level < 2 && !it.noData }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - downX; val dy = e.y - downY
                if (!dragging && anim == null && st.level > 0 && abs(dx) > slop && abs(dx) > abs(dy)) {
                    dragging = true; pressed = null; parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (!dragging && abs(dy) > slop && pressed != null) { pressed = null; invalidate() }
                if (dragging) {
                    val span = st.b - st.a
                    var a = dragA - dx / width * span
                    val lo = s.bars(st.level).first().s.toDouble(); val hi = s.bars(st.level).last().e - span
                    if (a < lo) a = lo - (lo - a) * .3
                    if (a > hi) a = hi + (a - hi) * .3
                    st.a = a; st.b = a + span
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                vt?.addMovement(e); vt?.computeCurrentVelocity(1)
                val v = vt?.xVelocity ?: 0f
                vt?.recycle(); vt = null
                if (dragging) settle(e.x - downX, v)
                else {
                    val p = pressed
                    pressed = null
                    if (p != null && abs(e.x - downX) < slop) {
                        val (to, msg) = SalesChart.drill(s, st, p)
                        if (to != null) go(to) else if (msg != null) onMessage(msg)
                    }
                    invalidate()
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                vt?.recycle(); vt = null
                pressed = null
                if (dragging) settle(0f, 0f)
                dragging = false
                invalidate()
            }
        }
        return true
    }

    /** End of a drag: weeks snap to a Monday (with the fling), days turn a whole week. */
    private fun settle(dx: Float, v: Float) {
        val span = st.b - st.a
        val a = if (st.level == 2) {
            dragA + when {
                dx < -width * .18f || v < -.35f -> 7.0
                dx > width * .18f || v > .35f -> -7.0
                else -> 0.0
            }
        } else {
            val proj = st.a - v * 180f / width * span
            SalesChart.mondayOf(Math.round(proj) + 3).toDouble()
        }
        val w = SalesChart.clamp(s, st.level, a, span)
        val a0 = st.a; val b0 = st.b                // where the finger left it
        st.a = w.first; st.b = w.second
        markHead()
        anim = Anim(st.level, st.level, a0, b0, w.first, w.second, SystemClock.uptimeMillis(), if (reduce) 0 else 240)
        onLevel()
        postInvalidateOnAnimation()
    }

    companion object {
        val PREV_GREY = 0xFFD5DAE3.toInt()
        val BAR_SOFT = 0xFFC9D7FF.toInt()
        val BAR_PRESSED = 0xFFA9BEFA.toInt()
    }
}

/**
 * The chart with its header: title + the switch «Mese · Sett. · Giorno», the line under it (legend / period, average
 * or total), the bars ([chartH] dp). Same height on every level. null = nothing to draw.
 */
internal fun MainActivity.salesChart(info: StoreInfo, state: ChartState?, chartH: Int, keep: (ChartState) -> Unit): Pair<View, SalesChartView>? {
    val s = SalesChart.series(info)
    val st = state?.takeIf { s.has(it.level) } ?: SalesChart.start(s) ?: return null
    keep(st)
    val box = ui.col()
    val head = ui.row()
    val title = ui.caption("").apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    head.addView(title, ui.lp(w = 0, weight = 1f))
    val sub = ui.row()
    val subL = ui.row()
    val subR = ui.text("", 11f, C.MUTED).oneLine()
    sub.addView(subL, ui.lp(w = 0, weight = 1f))
    sub.addView(subR, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 8))

    // the switch: only the levels that have data; none when there is only one
    val levels = s.levels
    val labels = listOf("Mese", "Sett.", "Giorno")
    val seg = FrameLayout(this)
    // no elevation: it would draw the white pill over the selected word (emulator shots of PR #64)
    val thumb = View(this).apply { background = ui.bg(C.CARD, 999, 0xFFDCE1EA.toInt(), 1) }
    val segRow = ui.row()
    val buttons = HashMap<Int, TextView>()
    lateinit var chart: SalesChartView
    if (levels.size > 1) {
        seg.background = ui.bg(0xFFEEF1F6.toInt(), 999)
        seg.setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2))
        seg.addView(thumb, FrameLayout.LayoutParams(0, ui.dp(24)))
        for (l in levels) {
            val b = ui.text(labels[l], 11f, C.MUTED, ui.bold).apply {
                gravity = Gravity.CENTER; setPadding(ui.dp(10), 0, ui.dp(10), 0); contentDescription = "Vendite " + listOf("al mese", "alla settimana", "al giorno")[l]
            }
            ui.tap(b, 999) { chart.jump(l) }
            buttons[l] = b
            segRow.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ui.dp(24)))
        }
        seg.addView(segRow)
        head.addView(seg, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, ui.dp(28)).apply { marginStart = ui.dp(8) })
    }
    var thumbAnim: ValueAnimator? = null
    fun moveThumb(animate: Boolean) {
        val b = buttons[st.level] ?: return
        if (b.width == 0) return
        for ((l, t) in buttons) t.setTextColor(if (l == st.level) C.BLUE_INK else C.MUTED)
        val lp = thumb.layoutParams
        val x0 = thumb.translationX; val w0 = lp.width.toFloat()
        val x1 = b.left.toFloat(); val w1 = b.width.toFloat()
        thumbAnim?.cancel()
        if (!animate || w0 == 0f) { thumb.translationX = x1; lp.width = w1.toInt(); thumb.layoutParams = lp; return }
        thumbAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            interpolator = android.view.animation.PathInterpolator(.3f, .7f, .2f, 1f)
            addUpdateListener { va -> val f = va.animatedValue as Float
                thumb.translationX = x0 + (x1 - x0) * f; lp.width = (w0 + (w1 - w0) * f).toInt(); thumb.layoutParams = lp }
            start()
        }
    }
    /** «**30 nov – 6 dic**  4 settimane fa» on one baseline. */
    fun headline(big: String, small: String, color: Int): CharSequence = android.text.SpannableStringBuilder().apply {
        if (big.isNotEmpty()) {
            append(big)
            setSpan(android.text.style.AbsoluteSizeSpan(14, true), 0, length, 0)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(color), 0, length, 0)
            if (small.isNotEmpty()) append("  ")
        }
        append(small)
    }
    var lastTitle = ""
    fun fill() {
        val h = SalesChart.texts(s, st.level, st.a, st.b)
        val t = h.title
        // with the switch the title is only «Vendite» (the switch says month / week / day; a long title would wrap)
        title.text = (if (buttons.isEmpty()) t else "Vendite").uppercase()
        subL.removeAllViews()
        if (st.level == 0) {
            fun key(color: Int, label: String) {
                subL.addView(View(this).apply { background = ui.bg(color, 2) }, LinearLayout.LayoutParams(ui.dp(9), ui.dp(9)).apply { marginEnd = ui.dp(5) })
                subL.addView(ui.text(label, 11f, C.MUTED).oneLine(), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 0))
            }
            // last year first, like the bars (grey on the left, blue on the right)
            if (s.hasPrev) {
                key(SalesChartView.PREV_GREY, "Un anno prima" + (InStore.monthAvg(s.months.map { it.pv ?: 0.0 })?.let { " · ${Math.round(it)}" } ?: ""))
                subL.addView(View(this), ui.fixed(10, 1))
            }
            key(SalesChartView.BAR_SOFT, "Ultimi 12 mesi")
        } else subL.addView(ui.text("", 11.5f, C.MUTED).oneLine().apply { text = headline(h.strong, h.note, C.INK) }, ui.lp(w = 0, weight = 1f))
        subR.text = headline(h.value, h.tail, C.BLUE)
    }
    fun update() {
        val t = SalesChart.texts(s, st.level, st.a, st.b).title
        moveThumb(true)
        // a new level: the line under the title fades out and back in with the new words
        if (t != lastTitle && lastTitle.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
            sub.animate().alpha(0f).setDuration(120).withEndAction { fill(); sub.animate().alpha(1f).setDuration(140).start() }.start()
        } else fill()
        lastTitle = t
    }
    chart = SalesChartView(this, s, st, onLevel = { update() }, onMessage = { toast(it) })
    box.addView(head, ui.lp(h = ui.dp(28)))
    box.addView(sub, ui.lp(h = ui.dp(20), top = 2))
    box.addView(chart, ui.lp(h = ui.dp(chartH), top = 4))
    fill()
    lastTitle = SalesChart.texts(s, st.level, st.a, st.b).title
    segRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (thumb.layoutParams.width == 0) moveThumb(false) }
    return box to chart
}
