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
    val dialog = Dialog(ui.ctx())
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

/** One row of a list of choices: coloured round icon, label, a line of explanation, arrow. */
private fun Ui.optRow(o: Opt, onTap: () -> Unit): View {
    val r = row()
    r.background = bg(C.CARD, 16, C.LINE)
    r.setPadding(dp(12), dp(10), dp(12), dp(10))
    r.minimumHeight = dp(64)
    val tone = if (o.danger) C.RED else o.tone
    val soft = if (o.danger) C.RED_SOFT else o.soft
    if (o.icon != null) r.addView(iconBadge(o.icon, soft, tone, 40, 22, 2.2f))
    val words = col()
    words.addView(text(o.label, 16f, if (o.danger) C.RED_INK else C.INK, bold).lines(2))
    o.sub?.let { words.addView(text(it, 13f, C.MUTED).lines(2), lp(top = 2)) }
    r.addView(words, lp(w = 0, weight = 1f, start = if (o.icon != null) 12 else 4))
    r.addView(icon(Icons.NEXT, C.FAINT, 18, 2f), LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
    r.contentDescription = o.label
    return tap(r, 16) { r.haptic(); onTap() }
}

/** A list of choices. Back / outside / ✕ = `onCancel`. */
fun Ui.choose(title: String, sub: CharSequence? = null, lead: View? = null, opts: List<Opt>, onCancel: (() -> Unit)? = null): Sheet {
    val s = Sheet(this, title, sub, lead)
    s.onCancel = onCancel
    for ((k, o) in opts.withIndex()) s.body.addView(optRow(o) { s.close(); o.go() }, lp(top = if (k == 0) 0 else 8))
    s.foot.addView(ghost("Annulla", C.MUTED) { s.dialog.cancel() }, lp(top = 6))
    return s.show()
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

/**
 * How many: − big number + (keyboard open), quick buttons under it (`quick` = label to value),
 * OK. `then` gets the number between `min` and `max`.
 */
fun Ui.askNumber(title: String, sub: CharSequence? = null, start: Int, min: Int = 0, max: Int = 9999, lead: View? = null,
                 quick: List<Pair<String, Int>> = emptyList(), ok: String = "OK", onCancel: (() -> Unit)? = null, then: (Int) -> Unit): Sheet {
    val s = Sheet(this, title, sub, lead)
    s.onCancel = onCancel
    val e = EditText(ctx()).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(if (start > 0) "$start" else "")
        hint = "0"
        setHintTextColor(C.FAINT)
        selectAll()
        textSize = 32f
        typeface = bold
        setTextColor(C.INK)
        gravity = Gravity.CENTER
        background = null
        imeOptions = EditorInfo.IME_ACTION_DONE
        setSingleLine()
    }
    val box = FrameLayout(ctx()).apply { background = bg(C.CANVAS, 16, C.LINE2) }
    box.addView(e, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    fun value() = e.text.toString().toIntOrNull()
    fun put(n: Int) { e.setText("${n.coerceIn(min, max)}"); e.setSelection(e.text.length) }
    fun key(spec: Icons.Spec, d: Int): View {
        val k = FrameLayout(ctx()).apply { background = bg(C.CARD, 16, C.LINE2) }
        k.addView(icon(spec, C.INK, 24, 2.4f), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        k.contentDescription = if (d < 0) "Meno" else "Più"
        return tap(k, 16) { k.haptic(); put((value() ?: 0) + d) }
    }
    val r = row()
    r.addView(key(Icons.MINUS, -1), fixed(64, 64))
    r.addView(box, lp(w = 0, h = dp(64), weight = 1f, start = 10))
    r.addView(key(Icons.PLUS, 1), fixed(64, 64, 10))
    s.body.addView(r)
    if (quick.isNotEmpty()) {
        val f = FlowLayout(ctx(), dp(8), dp(8))
        for ((label, v) in quick) f.addView(choice(label, false) { put(v) })
        s.body.addView(f, lp(top = 12))
    }
    fun done() {
        val n = value() ?: return
        s.close()
        then(n.coerceIn(min, max))
    }
    e.setOnEditorActionListener { _, _, _ -> done(); true }
    s.buttons(ok, C.NAVY, Icons.CHECK) { done() }
    s.dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    s.show()
    e.requestFocus()
    return s
}
