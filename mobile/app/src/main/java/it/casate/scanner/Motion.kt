package it.casate.scanner

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.AnimationSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.LayoutAnimationController
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.animation.TranslateAnimation
import android.widget.ScrollView

/**
 * The motion of the app (2026-12-26: «原生设计感强！注重用户交互…动画设计多一点», on the pages as they are): a page slides in,
 * its blocks come up one after the other, a touched button sinks a little and springs back, a done mark pops.
 * Everything is short (≤ 360 ms) and follows the phone's animation setting: with animations off in Android nothing moves
 * (ValueAnimator.areAnimatorsEnabled).
 */
internal object Motion {
    /** The «native» ease: quick start, soft landing. */
    private val EASE = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)

    fun on(): Boolean = ValueAnimator.areAnimatorsEnabled()

    /** A touched button sinks (wide rows only a little) and springs back on release. */
    @SuppressLint("ClickableViewAccessibility")
    fun press(v: View) = v.setOnTouchListener { view, e -> touch(view, e); false }

    /** The sink-and-spring of [press], for a view that has its own touch listener (call it from there). */
    fun touch(view: View, e: MotionEvent) {
            if (!on()) return
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val wide = view.width > view.resources.displayMetrics.widthPixels * 0.7f
                    val s = if (wide) 0.985f else 0.95f
                    view.animate().scaleX(s).scaleY(s).setDuration(90).setInterpolator(DecelerateInterpolator()).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(2.2f)).start()
            }
    }

    /** A new page: in from the right (forward) or from the left (back), fading in. */
    fun enter(v: View, forward: Boolean = true) {
        if (!on()) return
        val dx = v.resources.displayMetrics.widthPixels * 0.08f * (if (forward) 1 else -1)
        v.translationX = dx
        v.alpha = 0f
        v.animate().translationX(0f).alpha(1f).setDuration(300).setInterpolator(EASE).start()
    }

    /** Another tab: rises a little and fades in. */
    fun rise(v: View) {
        if (!on()) return
        v.translationY = v.resources.displayMetrics.density * 14
        v.alpha = 0f
        v.animate().translationY(0f).alpha(1f).setDuration(260).setInterpolator(EASE).start()
    }

    /** A done mark: from small to its size with a little overshoot. */
    fun pop(v: View, delay: Long = 80) {
        if (!on()) return
        v.scaleX = 0.4f; v.scaleY = 0.4f; v.alpha = 0f
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(delay).setDuration(420).setInterpolator(OvershootInterpolator(2.6f)).start()
    }

    /** The blocks of the page's list come up one after the other (the first scrolling list of `root`). */
    fun stagger(root: View) {
        if (!on()) return
        val list = firstScroll(root) ?: return
        val set = AnimationSet(true).apply {
            addAnimation(AlphaAnimation(0f, 1f))
            addAnimation(TranslateAnimation(0f, 0f, root.resources.displayMetrics.density * 18, 0f))
            duration = 320
            interpolator = EASE
        }
        list.layoutAnimation = LayoutAnimationController(set, 0.12f).apply { order = LayoutAnimationController.ORDER_NORMAL }
        list.scheduleLayoutAnimation()
    }

    private fun firstScroll(v: View): ViewGroup? {
        if (v is ScrollView) return v.getChildAt(0) as? ViewGroup
        if (v is ViewGroup) for (k in 0 until v.childCount) firstScroll(v.getChildAt(k))?.let { return it }
        return null
    }
}
