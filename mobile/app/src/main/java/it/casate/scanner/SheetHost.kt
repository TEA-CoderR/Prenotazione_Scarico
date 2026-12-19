package it.casate.scanner

import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The item page (new look): the coloured header of the verdict (close · module · week), the grey panel
 * with rounded corners that scrolls over it, the buttons fixed at the bottom. It covers the screen above the home / list;
 * a new scan replaces it in place. Back = back inside it first (stock choices), then close.
 */
class SheetHost(private val a: MainActivity) {
    val layer = FrameLayout(a).apply { visibility = View.GONE; isClickable = true; setBackgroundColor(C.CANVAS) }
    private val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    /** The whole card on one screen, also on the shorter scanners (Fit.kt, 2026-12-19). */
    private val fit = FitFrame(a, col)
    private val top = FrameLayout(a)
    private val hero = FrameLayout(a)
    private val scroll = ScrollView(a).apply { isFillViewport = true }
    /** The grey panel with rounded top corners that slides over the coloured header (design «Scansione»). */
    private val panel = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val foot = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val handle = View(a)
    private var panelBg: android.graphics.drawable.Drawable? = null
    var isOpen = false
        private set
    var onBack: (() -> Boolean)? = null
    var onClose: (() -> Unit)? = null

    init {
        col.addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(hero, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val d = a.resources.displayMetrics.density
        val r = 24 * d
        panel.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(C.CANVAS); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        panelBg = panel.background
        panel.clipToOutline = true
        panel.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        panel.addView(handle.apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(C.LINE2); cornerRadius = 2 * d } },
            LinearLayout.LayoutParams((36 * d).toInt(), (4 * d).toInt()).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; topMargin = (8 * d).toInt() })
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(panel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = -(22 * d).toInt() })
        foot.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        foot.elevation = a.resources.displayMetrics.density * 12
        col.addView(foot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        layer.addView(fit, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /**
     * `head` = the coloured verdict band with its own close button (`color` = its colour, for the status bar;
     * `darkIcons` on a light colour), `body` scrolls on the grey panel, `actions` stay at the bottom.
     */
    fun show(head: View?, body: View, actions: View?, animate: Boolean = false, color: Int = C.NAVY, darkIcons: Boolean = false,
             overlap: Boolean = false) {
        val y = if (isOpen) scroll.scrollY else 0
        if (!isOpen || animate) fit.reset()      // a new item: its own size
        // overlap = the cards start on the coloured header (item card, v4); otherwise the grey panel with its handle
        val d = a.resources.displayMetrics.density
        panel.background = if (overlap) null else panelBg
        panel.clipToOutline = !overlap
        handle.visibility = if (overlap) View.GONE else View.VISIBLE
        val pull = ((if (overlap) 30 else 22) * d).toInt()
        (panel.layoutParams as LinearLayout.LayoutParams).topMargin = -pull
        // LinearLayout does not count a negative margin of the weighted panel: without this the same height
        // stays empty under the buttons (the grey band at the bottom)
        (foot.layoutParams as LinearLayout.LayoutParams).bottomMargin = -pull
        panel.requestLayout()
        top.removeAllViews()
        if (head == null) top.addView(a.topBar(back = true) { back() })
        hero.removeAllViews()
        if (head != null) hero.addView(head)
        scroll.removeAllViews()
        scroll.addView(body)
        foot.removeAllViews()
        if (actions != null) { foot.addView(actions); foot.visibility = View.VISIBLE } else foot.visibility = View.GONE
        a.window.statusBarColor = color
        @Suppress("DEPRECATION")
        a.window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR or (if (darkIcons) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0)
        if (!isOpen) {
            a.currentFocus?.let { a.hideKeyboard(it) }      // opened from a list search: the card gets the whole screen
            isOpen = true
            layer.visibility = View.VISIBLE
            layer.alpha = 0f
            layer.animate().alpha(1f).setDuration(140).start()
        } else scroll.post { scroll.scrollTo(0, y) }
        if (animate && head != null) {
            head.alpha = 0f
            head.translationY = -a.resources.displayMetrics.density * 12
            head.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }
    }

    fun top() { scroll.post { scroll.scrollTo(0, 0) } }

    fun back() {
        if (onBack?.invoke() == true) return
        close()
        a.render()
    }

    fun close(@Suppress("UNUSED_PARAMETER") animate: Boolean = true) {
        if (!isOpen) return
        isOpen = false
        onBack = null
        val done = onClose
        onClose = null
        a.currentFocus?.let { a.hideKeyboard(it) }
        layer.visibility = View.GONE
        done?.invoke()
    }
}
