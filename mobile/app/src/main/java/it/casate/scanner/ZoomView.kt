package it.casate.scanner

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A photo that can be zoomed with two fingers (up to 6×), moved with one, double tap = zoom in / back to the whole
 * page. When the photo is not zoomed, a swipe left / right calls [onSwipe] (next / previous page).
 */
class ZoomImageView(context: Context) : ImageView(context) {
    private val m = Matrix()
    private var fit = 1f
    private var bmpW = 0
    private var bmpH = 0
    var onSwipe: ((Int) -> Unit)? = null

    init {
        scaleType = ScaleType.MATRIX
    }

    fun show(b: Bitmap?) {
        setImageBitmap(b)
        bmpW = b?.width ?: 0
        bmpH = b?.height ?: 0
        if (width > 0) reset()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        reset()
    }

    private fun reset() {
        if (bmpW == 0 || width == 0) return
        fit = min(width.toFloat() / bmpW, height.toFloat() / bmpH)
        m.reset()
        m.postScale(fit, fit)
        m.postTranslate((width - bmpW * fit) / 2f, (height - bmpH * fit) / 2f)
        imageMatrix = m
    }

    private fun scale(): Float { val v = FloatArray(9); m.getValues(v); return v[Matrix.MSCALE_X] }

    /** Keeps the page on screen: centred when smaller than the view, edges not past the view's edges. */
    private fun clamp() {
        val r = RectF(0f, 0f, bmpW.toFloat(), bmpH.toFloat())
        m.mapRect(r)
        var dx = 0f
        var dy = 0f
        if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
        else if (r.left > 0) dx = -r.left else if (r.right < width) dx = width - r.right
        if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
        else if (r.top > 0) dy = -r.top else if (r.bottom < height) dy = height - r.bottom
        m.postTranslate(dx, dy)
        imageMatrix = m
    }

    private fun zoomTo(target: Float, fx: Float, fy: Float) {
        val from = scale()
        val a = ValueAnimator.ofFloat(from, target).setDuration(220)
        var last = from
        a.addUpdateListener {
            val s = it.animatedValue as Float
            m.postScale(s / last, s / last, fx, fy); last = s
            clamp()
        }
        a.start()
    }

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val s = scale()
            val f = (s * d.scaleFactor).coerceIn(fit, fit * 6f) / s
            m.postScale(f, f, d.focusX, d.focusY)
            clamp()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale() <= fit * 1.01f) return false
            m.postTranslate(-dx, -dy)
            clamp()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (scale() > fit * 1.05f) zoomTo(fit, width / 2f, height / 2f) else zoomTo(fit * 2.5f, e.x, e.y)
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (scale() > fit * 1.01f || e1 == null) return false
            val dx = e2.x - e1.x
            if (abs(dx) > max(abs(e2.y - e1.y), width / 6f)) { onSwipe?.invoke(if (dx < 0) 1 else -1); return true }
            return false
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        if (e.pointerCount > 1 || scale() > fit * 1.01f) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }
}

/** Full-screen black window with the photos: ✕ · «Bolla · pagina 1 di 2» · the photo (zoom) · dots for the pages. */
object PhotoViewer {
    fun show(a: MainActivity, title: String, pages: List<ByteArray>, start: Int) {
        if (pages.isEmpty()) return
        val ui = a.ui
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        var at = start.coerceIn(0, pages.size - 1)
        val root = FrameLayout(a)
        root.setBackgroundColor(0xFF0B1220.toInt())
        val img = ZoomImageView(a)
        root.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val top = ui.row()
        top.setPadding(ui.dp(12), ui.dp(14), ui.dp(16), ui.dp(14))
        top.setBackgroundColor(0x990B1220.toInt())
        val close = FrameLayout(a)
        close.background = ui.circle(0x33FFFFFF)
        close.addView(ui.icon(Icons.CLOSE, Color.WHITE, 18, 2.6f), FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
        close.contentDescription = "Chiudi"
        ui.tap(close, 999, true) { d.dismiss() }
        top.addView(close, ui.fixed(40, 40))
        val t = ui.text("", 16f, Color.WHITE, ui.bold)
        top.addView(t, ui.lp(w = 0, weight = 1f, start = 12))
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        val hint = ui.text("Allarga con due dita · doppio tocco per ingrandire", 13f, Color.WHITE, ui.medium).apply {
            background = ui.bg(0x33FFFFFF, 999); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8))
        }
        val bottom = ui.col()
        bottom.gravity = Gravity.CENTER_HORIZONTAL
        bottom.addView(hint, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT))
        val dots = ui.row(Gravity.CENTER)
        bottom.addView(dots, ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = 12))
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = ui.dp(28) })
        fun paint() {
            img.show(BitmapFactory.decodeByteArray(pages[at], 0, pages[at].size))
            t.text = if (pages.size > 1) "$title · pagina ${at + 1} di ${pages.size}" else title
            dots.removeAllViews()
            if (pages.size > 1) for (k in pages.indices) dots.addView(View(a).apply { background = ui.bg(if (k == at) Color.WHITE else 0x66FFFFFF, 999) },
                LinearLayout.LayoutParams(ui.dp(if (k == at) 20 else 7), ui.dp(7)).apply { marginStart = ui.dp(3); marginEnd = ui.dp(3) })
        }
        img.onSwipe = { dir -> val n = (at + dir).coerceIn(0, pages.size - 1); if (n != at) { at = n; paint(); img.alpha = 0f; img.animate().alpha(1f).setDuration(160).start() } }
        // the hint goes after a few seconds
        hint.postDelayed({ hint.animate().alpha(0f).setDuration(400).start() }, 3500)
        paint()
        d.setContentView(root)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        d.show()
    }
}
