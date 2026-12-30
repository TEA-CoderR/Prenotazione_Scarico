package it.casate.scanner

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * The windows of the app in the new look (white panel from the bottom, rounded top, big rows),
 * instead of the grey Android dialogs: a list of choices, a yes / no, a number, a message.
 * Every window has a title, an optional line under it (code · barcode…) and optionally the
 * product photo on the left, so it is always clear what it is about.
 */
class Opt(
    val label: String,
    val sub: String? = null,
    val icon: Icons.Spec? = null,
    val tone: Int = C.BLUE,
    val soft: Int = C.BLUE_SOFT,
    val danger: Boolean = false,
    val go: () -> Unit,
)

/** A scroll view that grows with its content but never above `maxH` (the buttons stay on screen). */
private class MaxScroll(ctx: android.content.Context, private val maxH: Int) : ScrollView(ctx) {
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }
}

class Sheet(val ui: Ui, title: String, sub: CharSequence? = null, lead: View? = null, cancelable: Boolean = true) {
    /**
     * The keyboard goes away with the window (2026-12-17, the store: after typing a number in «Nuovo trasferimento»
     * the keyboard came back on the page): Android keeps it open for the page under the window, where the invisible
     * scan field then has it. Hidden here, before the window goes (OK, Annulla, back key, a tap outside).
     */
    val dialog = object : Dialog(ui.ctx()) {
        override fun dismiss() {
            currentFocus?.let { f ->
                (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(f.windowToken, 0)
            }
            super.dismiss()
        }
    }
    val body: LinearLayout = ui.col()
    val foot: LinearLayout = ui.col()
    var onCancel: (() -> Unit)? = null
    private val head: android.widget.TextView

    init {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val r = ui.dpf(24f)
        val root = ui.col().apply {
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
            setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(16))
        }
        root.addView(View(ui.ctx()).apply { background = ui.bg(C.LINE2, 2) },
            LinearLayout.LayoutParams(ui.dp(36), ui.dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val top = ui.row()
        if (lead != null) top.addView(lead, (lead.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(ui.WRAP, ui.WRAP)).apply { marginEnd = ui.dp(12) })
        val words = ui.col()
        head = ui.text(title, 18f, C.INK, ui.bold).lines(2)
        words.addView(head)
        if (!sub.isNullOrEmpty()) words.addView(ui.text(sub, 13f, C.MUTED).lines(3), ui.lp(top = 2))
        top.addView(words, ui.lp(w = 0, weight = 1f))
        if (cancelable) {
            val x = ui.iconBadge(Icons.CLOSE, C.CANVAS, C.MUTED, 36, 18, 2.2f)
            x.contentDescription = "Chiudi"
            ui.tap(x, 999) { dialog.cancel() }
            top.addView(x, LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)).apply { marginStart = ui.dp(8); gravity = Gravity.TOP })
        }
        root.addView(top, ui.lp(top = 14))
        val maxH = (ui.ctx().resources.displayMetrics.heightPixels * 0.62).toInt()
        val scroll = MaxScroll(ui.ctx(), maxH).apply { isVerticalScrollBarEnabled = false; addView(body) }
        root.addView(scroll, ui.lp(top = 12))
        root.addView(foot, ui.lp(top = 4))
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.5f)
            attributes = attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)
        dialog.setOnCancelListener { onCancel?.invoke() }
    }

    fun title(s: String) { head.text = s }
    fun show(): Sheet { if ((ui.ctx() as? android.app.Activity)?.isFinishing != true) dialog.show(); return this }
    fun close() { if (dialog.isShowing) dialog.dismiss() }

    /** Two buttons side by side: quiet «Annulla» + the coloured action. */
    fun buttons(ok: String, okColor: Int = C.BLUE, icon: Icons.Spec? = null, cancel: String? = "Annulla", onOk: () -> Unit) {
        val r = ui.row()
        if (cancel != null) {
            r.addView(ui.button(cancel, C.CARD, C.INK, outline = C.LINE2, size = 16f) { dialog.cancel() }, ui.lp(w = 0, h = ui.dp(56), weight = 1f))
        }
        r.addView(ui.primary(ok, okColor, true, icon) { onOk() },
            ui.lp(w = 0, h = ui.dp(56), weight = if (cancel != null) 1.4f else 1f, start = if (cancel != null) 10 else 0))
        foot.addView(r, ui.lp(top = 12))
    }
}

/** The product photo for the left of a window's title. */
fun Ui.leadPhoto(ean: String, name: String): View = photo(ean, name, 56).apply { layoutParams = LinearLayout.LayoutParams(dp(56), dp(56)) }

/** One choice: a big tile with a round coloured icon and a short name (no reading needed). */
fun Ui.tile(label: String, icon: Icons.Spec?, tone: Int, soft: Int, danger: Boolean = false, onTap: () -> Unit): View {
    val t = col()
    t.gravity = Gravity.CENTER
    t.background = bg(C.CARD, 18, C.LINE2, 1)
    t.setPadding(dp(10), dp(14), dp(10), dp(12))
    t.minimumHeight = dp(104)
    val tn = if (danger) C.RED else tone
    val sf = if (danger) C.RED_SOFT else soft
    if (icon != null) t.addView(iconBadge(icon, sf, tn, 46, 24, 2.3f), LinearLayout.LayoutParams(dp(46), dp(46)).apply { gravity = Gravity.CENTER_HORIZONTAL })
    t.addView(text(label, 15f, if (danger) C.RED_INK else C.INK, bold).lines(2).apply { gravity = Gravity.CENTER }, lp(top = 8))
    t.contentDescription = label
    return tap(t, 18) { t.haptic(); onTap() }
}

/** Tiles two by two (an odd last one takes the whole row). */
fun Ui.tileGrid(tiles: List<View>): LinearLayout {
    val g = col()
    var k = 0
    while (k < tiles.size) {
        val r = row(Gravity.TOP)
        r.addView(tiles[k], lp(w = 0, weight = 1f))
        if (k + 1 < tiles.size) r.addView(tiles[k + 1], lp(w = 0, weight = 1f, start = 10))
        g.addView(r, lp(top = if (k == 0) 0 else 10))
        k += 2
    }
    // tiles of one row as tall as each other
    g.post {
        for (i in 0 until g.childCount) {
            val r = g.getChildAt(i) as LinearLayout
            val h = (0 until r.childCount).maxOf { r.getChildAt(it).height }
            for (j in 0 until r.childCount) r.getChildAt(j).minimumHeight = h
        }
    }
    return g
}

/** A choice: big tiles, one tap = done. Back / outside / ✕ = `onCancel`. */
fun Ui.choose(title: String, sub: CharSequence? = null, lead: View? = null, opts: List<Opt>, onCancel: (() -> Unit)? = null): Sheet {
    val s = Sheet(this, title, sub, lead)
    s.onCancel = onCancel
    s.body.addView(tileGrid(opts.map { o -> tile(o.label, o.icon, o.tone, o.soft, o.danger) { s.close(); o.go() } }), lp(top = 4))
    s.foot.addView(spacer(6))
    return s.show()
}

/**
 * − big number + : the number can also be typed (tap it). `total` = «/ 12» after it.
 * The number is always between `min` and `max`.
 */
class Counter(private val ui: Ui, start: Int, private val min: Int, private val max: Int, total: Int? = null,
              private val onChange: (Int) -> Unit = {}) {
    var value = start.coerceIn(min, max)
        private set
    val field = EditText(ui.ctx()).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText("$value")
        textSize = 34f
        typeface = ui.bold
        setTextColor(C.INK)
        gravity = Gravity.CENTER
        background = null
        imeOptions = EditorInfo.IME_ACTION_DONE
        setSingleLine()
        setSelectAllOnFocus(true)
        setPadding(0, 0, 0, 0)
    }
    val view: LinearLayout = ui.row()
    private var quiet = false

    init {
        val box = ui.row(Gravity.CENTER)
        box.background = ui.bg(C.CANVAS, 18, C.LINE2)
        box.addView(field, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { })
        field.minWidth = ui.dp(48)
        if (total != null) box.addView(ui.text("/ $total", 20f, C.FAINT, ui.bold), ui.lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, start = 4))
        ui.tap(box, 18) { field.requestFocus(); field.selectAll(); keyboard(true) }
        view.addView(key(Icons.MINUS, -1), ui.fixed(68, 68))
        view.addView(box, ui.lp(w = 0, h = ui.dp(68), weight = 1f, start = 10))
        view.addView(key(Icons.PLUS, 1), ui.fixed(68, 68, 10))
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (quiet) return
                val n = s?.toString()?.toIntOrNull() ?: return
                val v = n.coerceIn(min, max)
                if (v != n) put(v) else if (v != value) { value = v; onChange(v) }
            }
        })
        field.setOnEditorActionListener { _, _, _ -> keyboard(false); field.clearFocus(); true }
    }

    fun put(n: Int) {
        value = n.coerceIn(min, max)
        quiet = true
        field.setText("$value")
        field.setSelection(field.text.length)
        quiet = false
        onChange(value)
    }

    private fun keyboard(show: Boolean) {
        val im = ui.ctx().getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        if (show) im.showSoftInput(field, 0) else im.hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun key(spec: Icons.Spec, d: Int): View {
        val k = FrameLayout(ui.ctx()).apply { background = ui.bg(C.CARD, 18, C.LINE2) }
        k.addView(ui.icon(spec, C.INK, 26, 2.6f), FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER))
        k.contentDescription = if (d < 0) "Meno" else "Più"
        // held down: keeps counting
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val again = object : Runnable { override fun run() { put(value + d); k.haptic(); main.postDelayed(this, 90) } }
        k.setOnLongClickListener { main.post(again); true }
        ui.tap(k, 18) { k.haptic(); put(value + d) }
        // after ui.tap (which sets the press motion): stop counting on release, and keep the motion
        k.setOnTouchListener { v, e -> Motion.touch(v, e); if (e.actionMasked == android.view.MotionEvent.ACTION_UP || e.actionMasked == android.view.MotionEvent.ACTION_CANCEL) main.removeCallbacks(again); false }
        return k
    }
}

/** Small choice of the windows (two or three side by side): outlined, filled when chosen. */
fun Ui.seg(labels: List<Pair<String, Icons.Spec?>>, chosen: Int, color: Int, onPick: (Int) -> Unit): LinearLayout {
    val r = row()
    val views = ArrayList<LinearLayout>()
    fun paint(on: Int) {
        for ((k, v) in views.withIndex()) {
            val sel = k == on
            v.background = if (sel) bg(color, 14) else bg(C.CARD, 14, C.LINE2, 1)
            (v.getChildAt(0) as? android.widget.ImageView)?.setImageDrawable(IconDrawable(labels[k].second ?: Icons.CHECK, if (sel) Color.WHITE else color, 2.2f))
            (v.getChildAt(v.childCount - 1) as android.widget.TextView).setTextColor(if (sel) Color.WHITE else C.INK)
        }
    }
    for ((k, l) in labels.withIndex()) {
        val c = row(Gravity.CENTER)
        c.minimumHeight = dp(52)
        c.setPadding(dp(10), dp(6), dp(10), dp(6))
        if (l.second != null) c.addView(icon(l.second!!, color, 18, 2.2f), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) })
        c.addView(text(l.first, 14f, C.INK, bold).lines(2).apply { gravity = Gravity.CENTER })
        views += c
        r.addView(tap(c, 14) { c.haptic(); paint(k); onPick(k) }, lp(w = 0, weight = 1f, start = if (k == 0) 0 else 8))
    }
    paint(chosen)
    return r
}

/** Yes / no before something that changes data. */
fun Ui.ask(title: String, msg: CharSequence?, ok: String, okColor: Int = C.BLUE, icon: Icons.Spec? = null, cancel: String = "Annulla",
           lead: View? = null, onCancel: (() -> Unit)? = null, onOk: () -> Unit): Sheet {
    val s = Sheet(this, title, null, lead)
    s.onCancel = onCancel
    if (!msg.isNullOrEmpty()) s.body.addView(text(msg, 15f, C.INK).apply { setLineSpacing(0f, 1.15f) })
    s.buttons(ok, okColor, icon, cancel) { s.close(); onOk() }
    return s.show()
}

/** A message with one button (something did not work, what to do now). */
fun Ui.notice(title: String, msg: CharSequence, ok: String = "OK", color: Int = C.NAVY, then: (() -> Unit)? = null): Sheet {
    val s = Sheet(this, title)
    s.onCancel = then
    s.body.addView(text(msg, 15f, C.INK).apply { setLineSpacing(0f, 1.15f) })
    s.buttons(ok, color, cancel = null) { s.close(); then?.invoke() }
    return s.show()
}

/** A window with your own content (a stepper, a text field…) and the two buttons. `onOk` false = stays open. */
fun Ui.form(title: String, sub: CharSequence? = null, lead: View? = null, content: View, ok: String, okColor: Int = C.BLUE,
            icon: Icons.Spec? = null, cancel: String = "Annulla", keyboard: Boolean = false, onOk: () -> Boolean): Sheet {
    val s = Sheet(this, title, sub, lead)
    s.body.addView(content)
    s.buttons(ok, okColor, icon, cancel) { if (onOk()) s.close() }
    if (keyboard) s.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    return s.show()
}

/** A window that only says something is going on (no buttons, can't be closed). */
fun Ui.busy(title: String, content: View? = null): Sheet {
    val s = Sheet(this, title, cancelable = false)
    s.body.addView(content ?: android.widget.ProgressBar(ctx(), null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true })
    return s.show()
}

/** How many: − big number + (the number can be typed), quick buttons under it (`quick` = label to value), OK. */
fun Ui.askNumber(title: String, sub: CharSequence? = null, start: Int, min: Int = 0, max: Int = 9999, lead: View? = null,
                 quick: List<Pair<String, Int>> = emptyList(), ok: String = "OK", onCancel: (() -> Unit)? = null, then: (Int) -> Unit): Sheet {
    val s = Sheet(this, title, sub, lead)
    s.onCancel = onCancel
    val c = Counter(this, start, min, max)
    s.body.addView(c.view)
    if (quick.isNotEmpty()) {
        val f = FlowLayout(ctx(), dp(8), dp(8))
        for ((label, v) in quick) f.addView(choice(label, false) { c.put(v) })
        s.body.addView(f, lp(top = 12))
    }
    c.field.setOnEditorActionListener { _, _, _ -> s.close(); then(c.value); true }
    s.buttons(ok, C.NAVY, Icons.CHECK) { s.close(); then(c.value) }
    s.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    return s.show()
}
