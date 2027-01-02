package it.casate.scanner

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import java.util.WeakHashMap

/**
 * The small movements of the order pages (2026-12-29, the user's design): a page slides in from the right and back out,
 * the month slides, the blue square pops on a chosen day, a number jumps, a part of the page opens. Short (130 to 240 ms) and none
 * at all when Android's animations are off.
 */
internal object Moves {
    const val PAGE = 240L
    val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    fun on(): Boolean = ValueAnimator.areAnimatorsEnabled()

    /** The new page over (dir 1) or under (dir -1) the old one; the old one goes away at the end. */
    fun page(host: ViewGroup, new: View, old: View, dir: Int) {
        val w = host.width.toFloat()
        val lp = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (dir > 0) host.addView(new, lp) else host.addView(new, 0, lp)
        new.translationX = if (dir > 0) w else -w * 0.24f
        val end = { host.removeView(old); old.translationX = 0f; new.translationX = 0f }
        new.animate().translationX(0f).setDuration(PAGE).setInterpolator(EASE).withLayer().start()
        old.animate().translationX(if (dir > 0) -w * 0.24f else w).setDuration(PAGE).setInterpolator(EASE).withLayer()
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { old.animate().setListener(null); end() }
            }).start()
    }

    fun bounce(v: View) {
        if (!on()) return
        v.animate().cancel()
        v.scaleX = 1.22f; v.scaleY = 1.22f
        v.animate().scaleX(1f).scaleY(1f).setDuration(130).start()
    }

    fun fadeIn(v: View, ms: Long = 200, fromY: Float = 0f) {
        if (!on()) return
        v.alpha = 0f; v.translationY = fromY
        v.animate().alpha(1f).translationY(0f).setDuration(ms).start()
    }

    /** The new month comes in from the side it is on. */
    fun side(v: View, dir: Int, by: Float) {
        if (!on()) return
        v.animate().cancel()
        v.alpha = 0f; v.translationX = by * dir
        v.animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(EASE).start()
    }

    /** The blue square under a day just chosen. */
    fun pop(v: View) {
        v.animate().cancel()
        v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f
        if (!on()) return
        v.alpha = 0.3f; v.scaleX = 0.8f; v.scaleY = 0.8f
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).setInterpolator(EASE).start()
    }

    private val running = WeakHashMap<View, ValueAnimator>()

    /** Opens / closes a part of the page (its height, or its width with `wide`). */
    fun open(v: View, show: Boolean, wide: Int = 0) {
        running.remove(v)?.cancel()
        val lp = v.layoutParams
        val full = if (wide > 0) wide else ViewGroup.LayoutParams.WRAP_CONTENT
        fun set(n: Int) { if (wide > 0) lp.width = n else lp.height = n; v.layoutParams = lp }
        if (!on() || !v.isAttachedToWindow || (v.parent as? View)?.width == 0) {
            set(full); v.alpha = 1f
            v.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        val shown = v.visibility == View.VISIBLE
        val from = if (!shown) 0 else if (wide > 0) v.width else v.height
        val to = when {
            !show -> 0
            wide > 0 -> wide
            else -> {
                v.measure(View.MeasureSpec.makeMeasureSpec((v.parent as View).width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                v.measuredHeight
            }
        }
        if (from == to && shown == show) { set(full); return }
        v.visibility = View.VISIBLE
        val a0 = if (shown) v.alpha else 0f
        val a1 = if (show) 1f else 0f
        val an = ValueAnimator.ofFloat(0f, 1f)
        an.duration = 220
        an.interpolator = EASE
        an.addUpdateListener { val f = it.animatedValue as Float; set((from + (to - from) * f).toInt().coerceAtLeast(1)); v.alpha = a0 + (a1 - a0) * f }
        an.addListener(object : AnimatorListenerAdapter() {
            private var gone = false
            override fun onAnimationCancel(a: Animator) { gone = true }
            override fun onAnimationEnd(a: Animator) {
                if (gone) return
                running.remove(v)
                if (!show) v.visibility = View.GONE
                set(full)
            }
        })
        running[v] = an
        an.start()
    }
}

/** The round check mark of «Prenotato» / «Registrato»: the circle pops, the mark is drawn. */
internal class TickView(ctx: Context, color: Int) : View(ctx) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private var circle = 1f
    private var mark = 1f
    private var played = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (played || !Moves.on()) return
        played = true
        circle = 0f; mark = 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 160; duration = 280; interpolator = android.view.animation.OvershootInterpolator(1.6f)
            addUpdateListener { circle = it.animatedValue as Float; invalidate() }; start()
        }
        ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = 360; duration = 240
            addUpdateListener { mark = it.animatedValue as Float; invalidate() }; start()
        }
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) / 44f
        c.drawCircle(width / 2f, height / 2f, 20f * s * circle, fill)
        if (mark <= 0f) return
        val p = Path().apply { moveTo(13.5f * s, 22.5f * s); lineTo(19.5f * s, 28.5f * s); lineTo(30.5f * s, 16.5f * s) }
        line.strokeWidth = 3.4f * s
        val m = PathMeasure(p, false)
        val d = Path()
        m.getSegment(0f, m.length * mark, d, true)
        c.drawPath(d, line)
    }
}

/** Two or three words in a grey bar, a white pill slides under the chosen one. */
internal class PillSeg(a: MainActivity, labels: List<String>, private val weights: List<Float>, private val colors: List<Int>, start: Int,
                       private val onPick: (Int) -> Unit) : ViewGroup(a) {
    private val ui = a.ui
    private val gap = ui.dp(3)
    private val h = ui.dp(44)
    private val pill = View(a).apply { background = ui.bg(C.CARD, 12); elevation = ui.dpf(1f) }
    private val words = labels.mapIndexed { i, l -> ui.text(l, 15f, C.MUTED, ui.bold).apply {
        gravity = android.view.Gravity.CENTER; maxLines = 1; elevation = ui.dpf(1f); outlineProvider = null
        contentDescription = l
        ui.tap(this, 12) { if (i != on) { haptic(); pick(i) } }
    } }
    var on = start
        private set
    private var from = 0f
    private var to = start.toFloat()
    private var f = 1f

    init {
        background = GradientDrawable().apply { setColor(0xFFE6E8EE.toInt()); cornerRadius = ui.dpf(15f) }
        addView(pill)
        words.forEach { addView(it) }
        paint()
    }

    private fun paint() = words.forEachIndexed { i, w -> w.setTextColor(if (i == on) colors[i] else C.MUTED); w.isSelected = i == on }

    /** As if tapped. */
    fun pick(i: Int) { choose(i); onPick(i) }

    private fun choose(i: Int) {
        from = on.toFloat(); to = i.toFloat(); on = i
        paint()
        if (!Moves.on() || width == 0) { f = 1f; requestLayout(); return }
        ValueAnimator.ofFloat(0f, 1f).apply { duration = 200; interpolator = Moves.EASE; addUpdateListener { f = it.animatedValue as Float; placePill() }; start() }
    }

    override fun onMeasure(w: Int, hs: Int) {
        val width = MeasureSpec.getSize(w)
        val room = width - gap * (words.size + 1)
        val sum = weights.sum()
        words.forEachIndexed { i, t -> t.measure(MeasureSpec.makeMeasureSpec((room * weights[i] / sum).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)) }
        setMeasuredDimension(width, h + gap * 2)
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = gap
        for (w in words) { w.layout(x, gap, x + w.measuredWidth, gap + h); x += w.measuredWidth + gap }
        placePill()
    }

    private fun placePill() {
        val a = words[from.toInt()]; val b = words[to.toInt()]
        pill.layout((a.left + (b.left - a.left) * f).toInt(), gap, (a.right + (b.right - a.right) * f).toInt(), gap + h)
    }
}
