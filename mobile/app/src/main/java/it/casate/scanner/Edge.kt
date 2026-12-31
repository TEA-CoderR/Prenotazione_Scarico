package it.casate.scanner

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.widget.LinearLayout

/**
 * Android 15+ draws an app that targets it (API 35+, the Google Play build) under the status bar, the navigation bar and
 * the keyboard, and ignores statusBarColor. The pages are made for the room between the bars, so here they keep it: a
 * coloured strip under each bar, the page in the middle. On every other scanner / build nothing changes ([on] = false).
 */
object Edge {
    private const val VANILLA = 35

    fun on(a: android.content.Context) = Build.VERSION.SDK_INT >= VANILLA && a.applicationInfo.targetSdkVersion >= VANILLA

    private const val BARS = "edge-top"

    /** The page of the activity: itself, or between the two strips. */
    fun wrap(a: Activity, page: View): View {
        if (!on(a)) return page
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val top = View(a).apply { tag = BARS }
        val bottom = View(a).apply { setBackgroundColor(Color.WHITE) }
        val w = LinearLayout.LayoutParams.MATCH_PARENT
        col.addView(top, LinearLayout.LayoutParams(w, 0))
        col.addView(page, LinearLayout.LayoutParams(w, 0, 1f))
        col.addView(bottom, LinearLayout.LayoutParams(w, 0))
        col.setOnApplyWindowInsetsListener { _, i ->
            val r = room(i)
            top.layoutParams = top.layoutParams.apply { height = r.top }
            bottom.layoutParams = bottom.layoutParams.apply { height = r.bottom }
            WindowInsets.CONSUMED
        }
        return col
    }

    /** A full-screen window of its own (the conversation with the office): its content stays between the bars. */
    fun pad(content: View) {
        if (!on(content.context)) return
        content.setOnApplyWindowInsetsListener { v, i ->
            val r = room(i)
            v.setPadding(r.left, r.top, r.right, r.bottom)
            WindowInsets.CONSUMED
        }
    }

    @android.annotation.TargetApi(30)
    private fun room(i: WindowInsets) = i.getInsets(
        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())

    /** Colour behind the status bar. */
    @Suppress("DEPRECATION")
    fun top(w: Window, color: Int) {
        w.statusBarColor = color
        w.decorView.findViewWithTag<View>(BARS)?.setBackgroundColor(color)
    }
}
