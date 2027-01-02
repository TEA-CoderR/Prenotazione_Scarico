package it.casate.scanner

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale
import java.util.concurrent.Executors

/**
 * CASA&TE Scanner (v4) — the store's weekly DETERSIVO order on the Zebra TC22.
 *
 * The whole flow is three steps, always the same:
 *   1. SCAN an item (yellow key, or type a code / name)
 *   2. DECIDE on one card that slides up: the system's suggestion is already filled in; adjust, give a
 *      reason only when asked, one button puts it in the list (stock wrong? two choices on the same card)
 *   3. SEND the list before the deadline (List tab); what is left to do is in the To-do tab
 *
 * Three tabs at the bottom (Scansiona · Lista · Da fare) and one bottom sheet; full screens only for
 * pairing and counting the stock. Screens are in ScanTab / ItemSheet / ListTab / TasksTab / CountScreen.
 */
class MainActivity : Activity() {
    internal lateinit var api: Api
    internal lateinit var ui: Ui
    internal var catalog: Catalog? = null
    internal lateinit var list: StoreList
    internal val io = Executors.newSingleThreadExecutor()
    internal val main = Handler(Looper.getMainLooper())
    private var tones: ToneGenerator? = null

    /** STORES = «Negozi» of the BMS warehouse scanner (BmsScreen.kt). */
    internal enum class Tab { HOME, ORDERS, SUPPLIERS, SCAN, LIST, TASKS, REQUESTS, VOLANTINO, HISTORY, STORES }
    internal var tab = Tab.HOME
    /** «Ordini e arrivi» (ModulesScreen.kt): last answer of the server, when, and why it failed. */
    internal var arrivals: ArrivalsView? = null
    internal var arrivalsAt = 0L
    internal var arrivalsBusy = false
    internal var arrivalsErr: String? = null
    internal var ordersSeg = 0
    /** «Altri fornitori» (SuppliersPages.kt): what the server said last, this scanner's changes, the day and the tab on screen. */
    internal var suppliers: SView? = null
    internal var suppliersRead = false
    internal var suppliersAt = 0L
    internal var suppliersBusy = false
    internal var suppliersErr: String? = null
    internal var suppliersOff = false
    internal var supplierChanges: LinkedHashMap<String, SChange>? = null
    internal var suppliersHook: (() -> Unit)? = null
    internal var supplierDay: Int? = null
    internal var supplierSeg = 0
    /** The order pages of 2026-12-29 (OrdersPages.kt): the store chosen on the switch (null = this store) · a page that wants
     *  to be drawn again when new orders come · its search field · which way the next page slides (1 in, -1 back, 0 not). */
    internal var ordersStore: Int? = null
    /** «Merce arrivata» as a week: which one (0 = this week) · go to today when drawn · the list opened from «In ritardo». */
    internal var weekAt = 0
    internal var weekToday = false
    /** The list of «Merce arrivata» opened from the week: «In ritardo» ([weekLate]) or only what is «Da prenotare» ([weekToBook] too). */
    internal var weekLate = false
    internal var weekToBook = false
    /** «Prenota scarico» as a week: weeks from this one, the day booked last (its row is blue). */
    internal var bookAt = 1
    internal var bookMark: String? = null
    internal var arrivalsHook: (() -> Unit)? = null
    internal var pageField: android.widget.EditText? = null
    internal var pageFieldNext: android.widget.EditText? = null
    internal var slide = 0
    private var movingUntil = 0L
    internal val pageMoving get() = android.os.SystemClock.uptimeMillis() < movingUntil
    /** Days of sales on the item card's «Venduti» tile (30 / 60 / 90; tap the tile to switch, remembered). */
    internal var soldDays: Int
        get() = getSharedPreferences("scanner_ui", MODE_PRIVATE).getInt("soldDays", 30).takeIf { it in setOf(30, 60, 90) } ?: 30
        set(v) { getSharedPreferences("scanner_ui", MODE_PRIVATE).edit().putInt("soldDays", v).apply() }
    /** The order of the tiles on Oggi, as this scanner's people dragged them (TileGrid.kt). */
    internal var tileOrder: String
        get() = getSharedPreferences("scanner_ui", MODE_PRIVATE).getString("tileOrder", "") ?: ""
        set(v) { getSharedPreferences("scanner_ui", MODE_PRIVATE).edit().putString("tileOrder", v).apply() }
    internal var tiles: TileGrid? = null
    /** The test build (CASA&TE Test): no self-update, «PROVA» on the home page. */
    internal val isTest by lazy { resources.getBoolean(R.bool.is_test) }
    /** A full-screen page over the tabs (pairing, counting): scans are ignored there. */
    internal var fullScreen = false
    internal lateinit var root: FrameLayout
    internal lateinit var page: FrameLayout
    internal lateinit var sheet: SheetHost
    internal var offline = false
    private var syncing = false
    /** The short message at the bottom after something was put in a list (Notice.kt). */
    internal val notice by lazy { NoticeHost(this) }
    /** The buttons at the bottom of the full page on screen: the message stays over them. */
    internal var pageFoot: View? = null
    internal fun bottomBar(): View? = if (fullScreen) pageFoot else navParts?.second
    internal var search = ""
    /** Set while the home page is in «search» mode (header and bottom bar hidden): Back leaves it. */
    internal var searchExit: (() -> Unit)? = null
    /** The view open on «Richieste all'ufficio» (null = choose when the page opens). */
    internal var reqFilter: Requests.Filter? = null
    /** The item on the card (see ItemSheet). */
    internal var pending: Pending? = null

    private var toCountNow: ToCount? = null
    /** Products still to count (kept per store on a manager scanner: reset when it switches). */
    internal val toCount: ToCount get() = toCountNow ?: ToCount(api.toCount).also { toCountNow = it }
    internal fun resetToCount() { toCountNow = null; suppliers = null; suppliersRead = false; suppliersAt = 0; supplierChanges = null }
    /** Waiting for the camera (a photo for the purchasing office, see Photos / RequestSheet). */
    internal var onPhoto: ((ByteArray?) -> Unit)? = null

    @Deprecated("Activity API (no AndroidX in this app)")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == Photos.REQUEST) {
            val cb = onPhoto
            onPhoto = null
            val ok = resultCode == RESULT_OK
            io.execute { val b = Photos.result(this, ok); main.post { cb?.invoke(b) } }
            return
        }
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
    }
    internal fun saveToCount() { api.toCount = toCount.save(); syncSuppliers() }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val data = Scanners.extract(intent) ?: return      // Zebra, Honeywell, Urovo, Newland… (Scanners.kt)
            scanVia = "intent"; scansIntent++
            onScan(data.trim())
        }
    }

    // ---- scanner (DataWedge) state, shown in the menu «Stato dello scanner»
    private var dwResult: String? = null
    private var dwActive: String? = null
    private var dwTries = 0
    private var scanVia = ""
    private var scansIntent = 0
    private var scansKeys = 0
    private val keyScan = KeyScan()
    private val keyFlush = Runnable { keyScan.finish()?.let { scannedByKeys(it) } }

    private val dwReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val (res, active) = DataWedge.readResult(intent)
            if (res != null) {
                dwResult = res
                api.dwOk = res == "SUCCESS"
                if (res == "SUCCESS") main.postDelayed({ DataWedge.askActiveProfile(this@MainActivity) }, 800)
            }
            if (active != null) {
                dwActive = active
                // the app is in front but another profile is active: write ours again (a few times at most)
                if (active != DataWedge.PROFILE && dwTries < 3) { dwTries++; DataWedge.configure(this@MainActivity) }
            }
        }
    }

    private fun scannedByKeys(code: String) {
        scanVia = "tastiera"; scansKeys++
        if (dwTries < 3 && Scanners.isZebra) { dwTries++; DataWedge.configure(this) }
        onScan(code)
    }

    // ---- invisible scan field: scanners that write the code straight into the focused text field
    // (Honeywell / Urovo «keyboard wedge»: no key events) used to need a tap on the search box first.
    // This field keeps the focus when no other field has it, so the code lands here and is read as a scan.
    private lateinit var sink: android.widget.EditText
    private var sinkFirst = 0L
    private var sinkBusy = false
    private var scansField = 0
    private val sinkFlush = Runnable { flushSink() }

    private fun makeSink() {
        sink = android.widget.EditText(this).apply {
            alpha = 0f
            isCursorVisible = false
            showSoftInputOnFocus = false
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setOnEditorActionListener { _, _, _ -> main.removeCallbacks(sinkFlush); flushSink(); true }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    if (sinkBusy || e.isNullOrEmpty()) return
                    if (sinkFirst == 0L) sinkFirst = System.currentTimeMillis()
                    if (e.contains('\n')) { main.removeCallbacks(sinkFlush); flushSink(); return }
                    main.removeCallbacks(sinkFlush)
                    main.postDelayed(sinkFlush, KeyScan.GAP_MS + 30)
                }
            })
        }
        root.addView(sink, FrameLayout.LayoutParams(2, 2))
    }

    private fun flushSink() {
        val raw = sink.text?.toString() ?: ""
        val ms = System.currentTimeMillis() - sinkFirst
        sinkBusy = true
        sink.setText("")
        sinkBusy = false
        sinkFirst = 0L
        val code = Scanners.clean(raw)
        if (code.length >= KeyScan.MIN_LEN && ms <= code.length * KeyScan.PER_CHAR_MS + 300) {
            scanVia = "campo"; scansField++
            onScan(code)
        }
    }

    /** The invisible field takes the focus when no other field has it (never on pairing / full screens). */
    internal fun focusSink() {
        if (!::sink.isInitialized || !api.paired || fullScreen) return
        val f = currentFocus
        if (f === sink || (f is android.widget.EditText && f.isShown)) return
        sink.requestFocus()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) main.post {
            focusSink()
            // back from a window that had the keyboard: the invisible scan field must never keep it (2026-12-17)
            if (::sink.isInitialized && currentFocus === sink) hideKeyboard(sink)
        }
    }

    /** Scanner in keystroke mode (default Profile0): catch the typed code even when no field has focus. */
    // ---- the finger on the screen (2026-12-11, the store: the list «stutters a little» while scrolling): the background
    // sync redrew the whole page every minute, also in the middle of a scroll / fling. Now it waits until the screen
    // has been still for a moment.
    private var fingerDown = false
    private var lastTouch = 0L
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (pageMoving && ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) return true      // two taps would open two pages
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> fingerDown = true
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> fingerDown = false
        }
        lastTouch = android.os.SystemClock.uptimeMillis()
        return super.dispatchTouchEvent(ev)
    }
    private val idleRender = object : Runnable {
        override fun run() {
            val still = android.os.SystemClock.uptimeMillis() - lastTouch
            if (fingerDown || still < SCROLL_SETTLE_MS) { main.postDelayed(this, SCROLL_SETTLE_MS - still.coerceAtMost(SCROLL_SETTLE_MS) + 50); return }
            if (!fullScreen && !sheet.isOpen && !typing) render()
        }
    }
    /** Redraw after a background update, but never under a moving list (finger on it or a fling still going). */
    private fun renderWhenStill() { main.removeCallbacks(idleRender); idleRender.run() }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (currentFocus !is android.widget.EditText || (::sink.isInitialized && currentFocus === sink)) {
            val code = event.keyCode
            if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_TAB) {
                if (keyScan.pending()) {
                    if (event.action == KeyEvent.ACTION_UP) { main.removeCallbacks(keyFlush); keyFlush.run() }
                    return true
                }
            } else {
                val ch = event.unicodeChar.toChar()
                if (event.unicodeChar != 0 && (ch.isLetterOrDigit() || ch == '-') && !event.isCtrlPressed) {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        keyScan.add(ch)
                        main.removeCallbacks(keyFlush)
                        main.postDelayed(keyFlush, KeyScan.GAP_MS + 30)
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private var lastTick = 0L
    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            // the office's answers: every 20 s while «Richieste all'ufficio» is open, every minute elsewhere
            val every = if (tab == Tab.REQUESTS) 20_000L else 60_000L
            if (now - lastTick >= every - 1_000 && (isBms || !fullScreen) && !sheet.isOpen) { lastTick = now; sync(quiet = true) }
            main.postDelayed(this, 20_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        catchCrashes()
        api = Api(this)
        ui = Ui(this)
        ui.images = Images(this)
        list = api.loadList()
        tones = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()
        root = FrameLayout(this)
        page = FrameLayout(this)
        root.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        sheet = SheetHost(this)
        root.addView(sheet.layer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        makeSink()
        setContentView(root)
        root.viewTreeObserver.addOnGlobalLayoutListener { checkIme() }
        window.navigationBarColor = Color.WHITE
        // no grey scrim over the white bottom bars (gesture navigation)
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (api.paired) {
            catalog = api.loadCatalog()
            useImageUrl()
            render()
        } else showPairing(null)
        showLastCrash()
        if (!isTest && api.forcedMin > Updater.installed(this)) showForced(null)
        if (!isTest) AutoUpdate.schedule(this)
        testHook(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        testHook(intent)
    }

    // ================================================================== crashes
    private val crashFile get() = java.io.File(filesDir, "last_crash.txt")

    /** If the app ever closes because of an error, keep what happened (shown at the next start, to send us). */
    private fun catchCrashes() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                crashFile.writeText("app ${Updater.installedName(this)} · ${java.time.LocalDateTime.now()} · ${t.name}\n$sw")
            }
            prev?.uncaughtException(t, e)
        }
    }

    private fun showLastCrash() {
        val f = crashFile
        if (!f.exists()) return
        val txt = runCatching { f.readText() }.getOrDefault("")
        f.delete()
        if (txt.isBlank()) return
        val lines = txt.lines()
        // the error and where it happened in this app's code (what is worth a photo)
        val ours = lines.filter { it.contains("it.casate.scanner") }.take(6)
        val short = (lines.take(2) + ours).joinToString("\n").take(1200)
        ui.notice("L'app si era chiusa per un errore", "Fai una foto a questa schermata e mandala all'ufficio acquisti:\n\n$short")
    }

    override fun onResume() {
        super.onResume()
        val filter = Scanners.filter()
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED) else registerReceiver(receiver, filter)
        Scanners.claim(this)
        val rf = IntentFilter(DataWedge.RESULT_ACTION).apply { addCategory(Intent.CATEGORY_DEFAULT) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dwReceiver, rf, Context.RECEIVER_EXPORTED) else registerReceiver(dwReceiver, rf)
        // not confirmed yet (or written by an older version): write the profile again; otherwise just check it
        if (Scanners.isZebra || !Scanners.isHoneywell) {
            if (!api.dwOk) DataWedge.configure(this) else main.postDelayed({ DataWedge.askActiveProfile(this) }, 800)
        }
        main.post { focusSink() }
        if (api.paired) {
            if (catalog == null || System.currentTimeMillis() - api.lastCheck > 30 * 60_000) refreshCatalog(false)
            sync(quiet = true)
            askStillHere()
        }
        // every 30 minutes (was 3 hours): a forced update must block the old scanners soon
        // (TEST app: every 2 minutes, so a new test build shows up while it is being tried)
        if (System.currentTimeMillis() - updateAt > (if (isTest) 2 else 30) * 60_000L) checkUpdate(false)
        main.removeCallbacks(tick)
        main.postDelayed(tick, 60_000)
    }

    override fun onPause() {
        super.onPause()
        runCatching { unregisterReceiver(receiver) }
        runCatching { unregisterReceiver(dwReceiver) }
        Scanners.release(this)
        main.removeCallbacks(tick)
        if (isManager && api.store >= 0) api.storeAt = System.currentTimeMillis()      // «Sei ancora a …?» tomorrow
    }

    override fun onDestroy() {
        tones?.release()
        io.shutdown()
        super.onDestroy()
    }

    private val exitGuard = ExitGuard()

    /** The back key: one fixed order, see Back.kt. */
    @Deprecated("Back key")
    override fun onBackPressed() {
        // forced update on screen: back only closes its own windows, else the app goes to the background
        if (forcedView != null) { if (sheet.isOpen) sheet.back() else moveTaskToBack(true); return }
        // the list's search closes itself when it is open (only asked when nothing above it comes first)
        val finderOpen = !sheet.isOpen && pageBack == null && api.paired && finder?.back() == true
        when (Back.resolve(tab, sheet.isOpen, pageBack != null, api.paired, finderOpen, searchExit != null)) {
            Back.Action.CLOSE_SHEET -> sheet.back()
            Back.Action.PAGE_BACK -> pageBack?.invoke()
            Back.Action.LEAVE -> @Suppress("DEPRECATION") super.onBackPressed()
            Back.Action.FINDER -> {}
            Back.Action.SEARCH_EXIT -> searchExit?.invoke()
            Back.Action.HISTORY_BACK -> historyBack()
            Back.Action.TO_BUYING -> go(Tab.SCAN)
            Back.Action.TO_HOME -> { reqFilter = null; go(Tab.HOME) }
            Back.Action.ASK_EXIT -> if (exitGuard.press()) @Suppress("DEPRECATION") super.onBackPressed()
                else toast("Premi di nuovo Indietro per uscire")
        }
    }

    // ================================================================== frame: tabs + bottom navigation
    internal fun go(t: Tab) {
        if (t != tab) Lists.forget()        // another page: its lists start at the top, no search left on
        tab = t
        render()
    }

    /** Redraws the current tab (cheap: the screens are small). */
    internal fun render() {
        if (!api.paired) return
        if (tab == Tab.HOME && tiles?.dragging == true) { main.postDelayed({ if (!fullScreen && !sheet.isOpen && !typing) render() }, 1_000); return }
        fullScreen = false
        Guide.open = false
        pageBack = null
        scanHook = null
        finder = null
        imeHook = null
        val col = ui.col()
        col.setBackgroundColor(C.CANVAS)
        // a manager scanner that has not chosen a store yet: «In quale negozio sei?» (ManagerSwitch.kt)
        if (isManager && api.store < 0) {
            navParts = null
            col.addView(chooseStorePage(), ui.lp(h = 0, weight = 1f))
            statusBar(dark = false)
            page.removeAllViews()
            page.addView(col)
            return
        }
        // the BMS warehouse has its own app: the orders to split among the stores (BmsScreen.kt)
        if (isBms && tab != Tab.HOME && tab != Tab.STORES) tab = Tab.HOME
        val content = if (isBms) (if (tab == Tab.STORES) bmsStoresTab() else bmsHome()) else when (tab) {
            Tab.HOME, Tab.STORES -> homeTab()
            Tab.ORDERS -> ordersTab()
            Tab.SUPPLIERS -> if (ORDERS_LIVE) suppliersPage() else suppliersTab()
            Tab.SCAN -> detHome()
            Tab.LIST -> listTab()
            Tab.TASKS -> tasksTab()
            Tab.REQUESTS -> requestsTab()
            Tab.VOLANTINO -> volantinoTab()
            Tab.HISTORY -> historyTab()
        }
        val light = tab == Tab.HOME || tab == Tab.STORES || tab == Tab.ORDERS || tab == Tab.SUPPLIERS || tab == Tab.SCAN || tab == Tab.LIST
        if (light || tab == Tab.REQUESTS) {
            // the bar lies over the bottom of the page: the raised scan button sticks out over the page
            val f = FrameLayout(this)
            f.addView(content, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { bottomMargin = if (imeOpen) 0 else ui.dp(NAV_BAR) })
            val nav = bottomNav()
            if (imeOpen) nav.visibility = View.GONE
            f.addView(nav)
            navParts = content to nav
            col.addView(f, ui.lp(h = 0, weight = 1f))
        } else { navParts = null; col.addView(content, ui.lp(h = 0, weight = 1f)) }
        statusBar(dark = false)
        arrivalsHook = null
        suppliersHook = null
        pageField = pageFieldNext.takeIf { tab == Tab.ORDERS || tab == Tab.SUPPLIERS }
        pageFieldNext = null
        saveScrolls(page)
        swapPage(col)
        restoreScrolls(col)
        afterRender?.invoke()
        afterRender = null
        main.post { focusSink() }
        if (api.guideSeen != guideNow().id) main.postDelayed({ if (!fullScreen && !sheet.isOpen && (tab == Tab.SCAN || tab == Tab.HOME || isBms) && !(isManager && api.store < 0)) maybeShowGuide() }, 600)
    }

    internal var afterRender: (() -> Unit)? = null

    // ---- the keyboard is up: the bottom bar and the raised scan button go away (2026-12-10, the store: with the
    // keyboard, the bar and the button the list had a few lines left). The page takes their room back.
    internal var imeOpen = false
        private set
    /** The page wants to know when the keyboard comes up / goes away (the list's bottom row). */
    internal var imeHook: ((Boolean) -> Unit)? = null
    private var navParts: Pair<View, View>? = null
    private fun checkIme() {
        val r = android.graphics.Rect()
        root.getWindowVisibleDisplayFrame(r)
        val h = root.rootView.height
        val open = h > 0 && h - r.bottom > h / 4
        if (open == imeOpen) return
        imeOpen = open
        imeHook?.invoke(open)
        val (content, nav) = navParts ?: return
        nav.visibility = if (open) View.GONE else View.VISIBLE
        (content.layoutParams as? FrameLayout.LayoutParams)?.let { it.bottomMargin = if (open) 0 else ui.dp(NAV_BAR); content.layoutParams = it }
    }
    /** The search of the list on screen (ListFind.kt), null on pages without one. */
    internal var finder: Finder? = null
    /** Not now: the store is typing in a search field (a redraw would close the keyboard). */
    internal val typing get() = finder?.typing == true || search.isNotEmpty() || pageField?.hasFocus() == true

    /**
     * Full-screen page without tabs. `back` = where the back key goes, the same as the page's ← arrow (null only
     * on the pairing page: back leaves the app). Required so that no page forgets it (2026-12-12: four pages had
     * none and back closed the app). See Back.kt.
     */
    internal fun showFull(v: View, dark: Boolean, back: (() -> Unit)?) {
        fullScreen = true
        pageBack = back
        scanHook = null
        imeHook = null
        Guide.open = false
        statusBar(dark)
        saveScrolls(page)
        finder = null
        navParts = null
        pageFoot = null
        arrivalsHook = null
        suppliersHook = null
        pageField = null
        swapPage(v)
    }

    /** The new page takes the place of the old one: at once, or sliding when [slide] says so (the order pages). */
    private fun swapPage(v: View) {
        val dir = slide
        slide = 0
        val old = if (movingUntil == 0L || !pageMoving) page.getChildAt(0) else null
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        if (dir == 0 || old == null || old === v || page.width == 0 || !Moves.on()) {
            for (i in 0 until page.childCount) page.getChildAt(i).animate().setListener(null).cancel()
            page.removeAllViews()
            v.translationX = 0f
            page.addView(v)
            movingUntil = 0L
            return
        }
        movingUntil = android.os.SystemClock.uptimeMillis() + Moves.PAGE + 40
        Moves.page(page, v, old, dir)
    }

    /** A short buzz: booked, registered. */
    @Suppress("DEPRECATION")
    internal fun buzz(ms: Long) {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        runCatching { v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    internal fun statusBar(dark: Boolean) {
        window.statusBarColor = if (dark) C.NAVY else C.CANVAS
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (dark) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    /** Things waiting in the To-do tab (badge). */
    internal fun todoCount(): Int = toCount.size + checks().size + backInStock().size + (if (update != null) 1 else 0)

    /** Navy bar of the inner pages: Back · store · week · what is in the list. */
    internal fun topBar(back: Boolean, onBack: () -> Unit = { onBackPressed() }): View {
        val r = ui.row()
        r.setBackgroundColor(C.NAVY)
        r.setPadding(ui.dp(if (back) 8 else 16), 0, ui.dp(16), 0)
        if (back) {
            val b = ui.icon(Icons.BACK, Color.WHITE, 40, 2.4f).apply {
                setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9))
                contentDescription = "Indietro"
            }
            ui.tap(b, 10, true) { onBack() }
            r.addView(b, ui.fixed(40, 40))
        }
        r.addView(ui.text(store, 15f, Color.WHITE, ui.bold).also { if (isManager) ui.tap(it, 8, true) { switchSheet() } })
        val wk = list.server?.week?.let { weekNo(it).lowercase() }.orEmpty()
        if (wk.isNotEmpty()) r.addView(ui.text("  · $wk", 14f, C.ON_NAVY_MUTED))
        r.addView(View(this), ui.lp(w = 0, h = 1, weight = 1f))
        r.addView(ui.num("${list.ordered.size} art · ${list.boxes} colli", 13f, C.ON_NAVY))
        r.layoutParams = ui.lp(h = ui.dp(52))
        return r
    }

    /** Navy header with a back arrow, a title and a line under it (List, To do). */
    /**
     * Header of the inner pages (new look, light): round back button, title, a line under it.
     * Structure kept for the pages that add to it: head(col) → row(back, col(title, sub)).
     * Colours meant for the old navy header are mapped: yellow → amber, light grey → grey.
     */
    internal fun header(title: String, sub: String?, subColor: Int, onBack: (() -> Unit)?): LinearLayout {
        val head = ui.col()
        head.setBackgroundColor(C.CANVAS)
        head.setPadding(ui.dp(16), ui.dp(14), ui.dp(18), ui.dp(12))
        val t = ui.row()
        if (onBack != null) t.addView(roundBack { onBack() }, ui.fixed(40, 40))
        val tc = ui.col()
        tc.addView(ui.text(title, 22f, C.INK, ui.bold).apply { letterSpacing = -0.01f }.oneLine())
        val fg = when (subColor) { C.YELLOW -> C.AMBER_INK; C.ON_NAVY_MUTED, C.ON_NAVY -> C.MUTED; else -> subColor }
        if (!sub.isNullOrEmpty()) tc.addView(ui.text(sub, 13f, fg, ui.medium).oneLine(), ui.lp(top = 1))
        t.addView(tc, ui.lp(w = 0, weight = 1f, start = if (onBack != null) 12 else 2))
        head.addView(t)
        return head
    }

    // ================================================================== scanning
    internal fun onScan(raw: String) {
        if (forcedView != null) return     // forced update: nothing works until the app is updated
        notice.hide()
        // a page that reads the scans itself (picking / receiving a transfer)
        scanHook?.let { if (it(raw)) return }
        if (fullScreen && Guide.open) { api.guideSeen = guideNow().id; render() }
        if (isBms) { if (!fullScreen) { if (sheet.isOpen) sheet.close(); bmsScan(raw) }; return }
        if (fullScreen) return
        if (ORDERS_LIVE && tab == Tab.SUPPLIERS && supplierScan(raw, null)) return
        // every module shows its own result: outside DETERSIVI the product card (any product, stock of every store)
        if (!inDetersivi()) { if (sheet.isOpen) sheet.close(); return showProduct(raw) }
        val cat = catalog
        if (cat == null) {
            beep(Kind.UNKNOWN)
            ui.ask("Catalogo mancante", "Collega lo scanner al Wi-Fi: il catalogo si scarica da solo.", "Aggiorna ora", C.BLUE, Icons.REFRESH, "Chiudi") { refreshCatalog(true) }
            return
        }
        val key = Catalog.keys(raw).firstOrNull() ?: return
        val p = pending
        if (sheet.isOpen && p != null && Catalog.keys(p.scan).firstOrNull() == key) {
            // the same item again: one more box (still confirmed with the button)
            if (p.orderable) { p.boxes += 1; beep(Kind.ORDER); showItem() }
            return
        }
        openItem(raw)
    }

    // ================================================================== list changes
    internal fun change(line: Line) {
        list.set(line)
        api.savePending(list)
        sync(quiet = true)
    }

    internal fun removeLine(ean: String) {
        list.remove(ean)
        api.savePending(list)
        sync(quiet = true)
    }

    /** Lines worth a second look before sending. level: 0 much stock · 1 already coming · 2 not orderable. */
    internal class Check(val line: Line, val text: String, val level: Int)

    internal fun checks(): List<Check> {
        val cat = catalog
        val out = ArrayList<Check>()
        for (l in list.ordered) {
            val info = cat?.info(l.ean)
            val kind = cat?.judge(l.ean)?.kind
            when {
                // dropped from the assortment after it went in the list (an urgent line too: it is not ordered any more)
                kind == Kind.OUT -> out.add(Check(l, "Fuori assortimento", 2))
                l.kind != "urgent" && kind != null && kind != Kind.ORDER && kind != Kind.SUBSTITUTE -> out.add(Check(l, "Non più ordinabile", 2))
                l.reason.isNullOrEmpty() && Catalog.overstocked(info) && !list.counted(l.ean) -> {
                    val c = info!!.coverDays((info.transitBoxes ?: 0.0) * (info.pack ?: 0.0))
                    out.add(Check(l, "Hai già ${n(info.stock)} pz" + (if (c != null) " · bastano ${Catalog.months(c)}" else ""), 0))
                }
                (info?.transitBoxes ?: 0.0) > 0 && l.reason.isNullOrEmpty() -> out.add(Check(l, "${n(info!!.transitBoxes)} ${colli(info.transitBoxes!!.toInt())} già in arrivo", 1))
            }
        }
        return out
    }

    /** Reminders that are orderable again and not in the list yet. */
    internal fun backInStock(): List<Line> = list.server?.reminders.orEmpty()
        .filter { r -> catalog?.judge(r.ean)?.kind == Kind.ORDER && (list.line(r.ean)?.boxes ?: 0) == 0 }

    // ================================================================== formatting
    internal val rome: ZoneId = ZoneId.of("Europe/Rome")
    internal val store get() = Api.STORES[api.store] ?: "—"

    internal fun weekNo(week: String): String = runCatching { "Sett. " + LocalDate.parse(week).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }.getOrDefault("")

    internal fun shortDay(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(rome).format(DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ITALIAN))

    internal fun dayTime(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(rome).format(DateTimeFormatter.ofPattern("dd/MM HH:mm", Locale.ITALIAN))

    internal fun countdown(deadline: Long): String {
        val left = (deadline - System.currentTimeMillis()) / 60_000
        if (left <= 0) return "chiusa"
        val d = left / (60 * 24)
        val h = (left / 60) % 24
        val m = left % 60
        return when { d > 0 -> "$d g $h h"; h > 0 -> "$h h $m min"; else -> "$m min" }
    }

    internal fun eur(v: Double?): String = if (v == null || v <= 0) "–" else "€ " + String.format(Locale.ITALY, "%.2f", v)
    internal fun n(v: Double?): String = when {
        v == null -> "–"
        v == Math.floor(v) -> v.toLong().toString()
        else -> String.format(Locale.ITALY, "%.1f", v)
    }
    internal fun colli(k: Int) = if (k == 1) "collo" else "colli"

    internal fun packOf(ean: String): Double? =
        catalog?.info(ean)?.pack?.takeIf { it > 0 } ?: catalog?.find(ean)?.pack?.takeIf { it > 0 }

    internal fun kindColor(k: Kind) = when (k) {
        Kind.ORDER -> C.GREEN
        Kind.SUBSTITUTE -> C.BLUE
        Kind.NOT_AVAILABLE -> C.AMBER
        Kind.URGENT_ONLY -> C.ORANGE
        Kind.DIRECT_ONLY -> C.RED
        Kind.OUT -> C.STONE
        Kind.UNKNOWN -> C.FAINT
    }

    internal fun lineColor(kind: String) = when (kind) {
        "sub" -> C.BLUE
        "urgent" -> C.ORANGE
        "remind" -> C.AMBER
        else -> C.GREEN
    }

    internal fun showKeyboard(v: View) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
    }

    internal fun hideKeyboard(v: View) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
    }

    internal fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun useImageUrl() {
        catalog?.imageUrl?.takeIf { it.contains("{ean}") }?.let { ui.images?.template = it }
        catalog?.imageBackupUrl?.let { ui.images?.backup = it }       // "" = the office switched backup photos off
    }

    internal fun catalogDate(): String = runCatching { dayTime(Instant.parse(catalog!!.publishedAt).toEpochMilli()).substring(0, 5) }.getOrDefault("")

    // ================================================================== server
    /** Sends this scanner's changes and picks up the other scanners' ones. */
    internal fun sync(quiet: Boolean) {
        if (!api.paired || syncing) return
        if (isManager && api.store < 0) return
        if (isBms) return loadBms(force = !quiet)
        syncSuppliers()
        syncing = true
        val sent = list.pending.values.toList()
        val at = api.store
        io.execute {
            val r = runCatching { if (sent.isEmpty()) api.fetchList() else api.pushLines(sent) }
            main.post {
                syncing = false
                if (api.store != at) return@post sync(true)        // a manager switched meanwhile: that answer was for the other store
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                val was = offline
                if (e == null) {
                    list.applied(r.getOrThrow(), sent)
                    api.savePending(list)
                    offline = false
                    placeApproved()
                    if (list.pending.isNotEmpty()) sync(true)
                } else {
                    offline = e !is ApiError
                    if (e is ApiError && e.status == 400) {
                        for (l in sent) list.pending.remove(l.ean)
                        api.savePending(list)
                    }
                }
                // never redraw under the user's thumb (open card, count, typing)
                if (!fullScreen && !sheet.isOpen && !typing && (e == null || was != offline)) renderWhenStill()
            }
        }
    }

    internal fun unpaired() {
        api.forget()
        resetToCount()                        // the next pairing may be another store: nothing of this one goes there
        catalog = null
        list = StoreList()
        sheet.close(false)
        showPairing("Scanner scollegato dall'ufficio acquisti: inserisci un nuovo codice.")
    }

    internal fun refreshCatalog(manual: Boolean) {
        if (io.isShutdown) return          // the page was closed meanwhile (a late post after onDestroy)
        io.execute {
            val r = runCatching { api.refreshCatalog() }
            val loaded = if (r.getOrNull() == true || catalog == null) api.loadCatalog() else catalog
            val at = api.store
            main.post {
                if (api.store != at) return@post        // a manager switched meanwhile: the new store loads its own
                val e = r.exceptionOrNull()
                if (e is ApiError && e.status == 401) return@post unpaired()
                val changed = loaded !== catalog
                catalog = loaded
                useImageUrl()
                if (changed && !fullScreen && !sheet.isOpen && !typing) render()
                if (manual) toast(when {
                    e == null && loaded != null -> "Catalogo aggiornato · ${loaded.size} articoli"
                    e is ApiError && e.status == 404 -> "Catalogo non ancora pubblicato"
                    else -> "Nessuna connessione: uso l'ultimo catalogo"
                })
            }
        }
    }

    internal fun menu() {
        ui.choose(api.deviceName.ifEmpty { "Scanner" }, "$store · app " + Updater.installedName(this), null, listOfNotNull(
            if (isManager) Opt("Cambia negozio", "Lavora per un altro negozio o per il BMS", Icons.SWAP, C.VIOLET, C.VIOLET_SOFT) { switchSheet() } else null,
            Opt("Aggiorna catalogo", "Scarica subito le ultime novità dall'ufficio", Icons.REFRESH, C.BLUE, C.BLUE_SOFT) { refreshCatalog(true); sync(false) },
            Opt("Aggiorna l'app", "Installa la nuova versione se c'è", Icons.DOWN, C.GREEN, C.GREEN_SOFT) { checkUpdate(true) },
            Opt("Novità e guida", "Cosa c'è di nuovo e come si usa", Icons.SPARK, C.VIOLET, C.VIOLET_SOFT) { showGuide(guideNow()) },
            Opt("Stato scanner", "Se il lettore non legge i codici", Icons.SCAN, C.SLATE, C.SLATE_SOFT) { scannerStatus() },
            Opt("Scollega scanner", "Servirà un nuovo codice dall'ufficio", Icons.CLOSE, danger = true) {
                ui.ask("Scollegare lo scanner?", "Servirà un nuovo codice dall'ufficio acquisti." +
                    (if (list.pending.isNotEmpty()) "\n${list.pending.size} modifiche non ancora inviate andranno perse." else "") +
                    (if (supChanges().isNotEmpty()) "\nLe ultime modifiche ai fornitori settimanali non sono ancora inviate e andranno perse." else ""),
                    "Scollega", C.RED, Icons.CLOSE) { unpaired() }
            },
        ))
    }

    /** What DataWedge says and how the last scans arrived: tells a device problem from an app problem. */
    private fun scannerStatus() {
        val ok = dwActive == DataWedge.PROFILE
        val msg = buildString {
            if (!Scanners.isZebra) {
                append(if (Scanners.isHoneywell) "Scanner Honeywell: l'app chiede le letture direttamente al lettore." else
                    "Scanner ${Scanners.brand.ifBlank { "non Zebra" }}: l'app ascolta i lettori più diffusi " +
                        "(Honeywell, Urovo, Newland, iData, Sunmi, Chainway, Seuic, Datalogic) e i codici scritti come tastiera.")
                append("\nSe il codice non arriva: nelle impostazioni dello scanner scegli l'uscita «Intent / Broadcast» " +
                    "oppure «Tastiera», senza toccare la casella di ricerca.")
            } else append(if (ok) "✓ Il tasto giallo funziona in tutta l'app." else if (dwActive == null && dwResult == null)
                "DataWedge non risponde: lo scanner potrebbe non essere uno Zebra o DataWedge è disattivato." else
                "⚠ Lo scanner usa il profilo «${dwActive ?: "?"}»: i codici arrivano come tastiera. L'app li legge lo stesso, ma è meglio ripristinare.")
            append("\n\nModello: ").append(Build.MANUFACTURER ?: "").append(" ").append(Build.MODEL ?: "")
            if (Scanners.isZebra) {
                append("\nProfilo attivo: ").append(dwActive ?: "—")
                append("\nImpostazione: ").append(dwResult ?: "nessuna risposta")
            }
            append("\nLetture: ").append(scansIntent).append(" dirette · ").append(scansKeys).append(" da tastiera · ")
                .append(scansField).append(" scritte nel campo")
        }
        ui.ask("Stato dello scanner", msg, "Ripristina lo scanner", C.NAVY, Icons.REFRESH, "Chiudi") {
                dwTries = 0; dwResult = null; dwActive = null; api.dwOk = false
                if (Scanners.isHoneywell) { Scanners.release(this); main.postDelayed({ Scanners.claim(this) }, 500) }
                else DataWedge.configure(this)
                focusSink()
                main.postDelayed({ scannerStatus() }, 2500)
            }
    }

    // ================================================================== app update
    internal var update: AppUpdate? = null
    private var updateAt = 0L

    internal fun checkUpdate(manual: Boolean) {
        updateAt = System.currentTimeMillis()
        if (isTest) { checkTestUpdate(manual); return }
        Thread {
            val u = Updater.latest(api.baseUrl)
            val mine = Updater.installed(this)
            main.post {
                val had = update
                update = if (AppUpdate.isNewer(u, mine)) u else null
                if (u != null) api.forcedMin = u.minCode
                if (AppUpdate.mustUpdate(u, mine)) showForced(u)
                else if (u != null || api.forcedMin <= mine) showForced(null)
                else if (forcedView != null) showForced(null, offline = true)
                if (had?.versionCode != update?.versionCode && api.paired && !fullScreen && !sheet.isOpen) render()
                if (manual) {
                    val nu = update
                    if (nu != null) startUpdate(nu)
                    else toast(if (u == null) "Nessuna connessione: riprova più tardi" else "App aggiornata · ${Updater.installedName(this)}")
                }
            }
        }.start()
    }

    /** TEST app (2026-12-27, user: «not every time from the site»): the newest test build, offered like a normal update;
     *  never forced, never installed by itself at night. */
    private fun checkTestUpdate(manual: Boolean) {
        Thread {
            val u = Updater.latest(api.baseUrl, test = true)
            val mine = Updater.installed(this)
            main.post {
                val had = update
                update = if (AppUpdate.isNewer(u, mine)) u else null
                if (had?.versionCode != update?.versionCode && api.paired && !fullScreen && !sheet.isOpen) render()
                if (manual) {
                    val nu = update
                    if (nu != null) startUpdate(nu)
                    else toast(if (u == null) "Nessuna connessione: riprova più tardi" else "Versione di prova aggiornata · ${Updater.installedName(this)}")
                }
            }
        }.start()
    }

    // ---- forced update (2026-12-26, user: «a version all scanners must install before they can be used»)
    internal var forcedView: View? = null
        private set

    /** Covers the whole app (under its own windows) until it is updated; u = null and !offline takes it away. */
    internal fun showForced(u: AppUpdate?, offline: Boolean = false) {
        forcedView?.let { root.removeView(it) }
        forcedView = null
        if (u == null && !offline && api.forcedMin <= Updater.installed(this)) return
        if (sheet.isOpen) sheet.close()
        val c = ui.col(24)
        c.gravity = Gravity.CENTER
        c.setBackgroundColor(C.CANVAS)
        c.isClickable = true                      // nothing under it can be touched
        c.addView(ui.iconBadge(Icons.DOWN, C.AMBER_SOFT, C.AMBER_INK, 72, 36), LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)))
        c.addView(ui.text("Aggiornamento obbligatorio", 22f, C.INK, ui.bold).apply { gravity = Gravity.CENTER }, ui.lp(top = 18))
        c.addView(ui.text("L'ufficio ha pubblicato una versione che serve a tutti gli scanner. " +
            "Aggiorna per continuare: ci vuole un minuto, la lista e il collegamento restano.", 15f, C.MUTED)
            .apply { gravity = Gravity.CENTER }, ui.lp(top = 10))
        val to = u?.versionName ?: "1.0.${api.forcedMin}"
        c.addView(ui.text("Versione ${Updater.installedName(this)} → $to", 14f, C.INK, ui.medium).apply { gravity = Gravity.CENTER }, ui.lp(top = 16))
        if (offline) c.addView(ui.text("Nessuna connessione: collega lo scanner al Wi-Fi.", 13f, C.RED_INK).apply { gravity = Gravity.CENTER }, ui.lp(top = 8))
        c.addView(ui.iconButton("Aggiorna ora", Icons.DOWN, C.BLUE) { if (u != null) startUpdate(u) else checkUpdate(true) },
            ui.lp(h = ui.dp(52), top = 24))
        // under the windows (permission, progress) so they stay usable
        root.addView(c, root.indexOfChild(sheet.layer).coerceAtLeast(0),
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        forcedView = c
        statusBar(dark = false)
    }

    internal fun startUpdate(u: AppUpdate) {
        if (!Updater.canInstall(this)) {
            ui.ask("Permetti gli aggiornamenti", "Solo la prima volta: attiva «Consenti da questa fonte», poi torna qui e tocca di nuovo «Aggiorna».",
                "Apri impostazioni", C.BLUE) { Updater.openInstallPermission(this) }
            return
        }
        api.savePending(list)
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val pct = ui.text("0%", 13f, C.MUTED)
        val c = ui.col()
        c.addView(ui.text("Versione ${Updater.installedName(this)} → ${u.versionName}", 14f, C.INK, ui.medium))
        c.addView(bar, ui.lp(top = 14))
        c.addView(pct, ui.lp(top = 6))
        val dlg = ui.busy("Aggiornamento", c)
        Thread {
            val r = runCatching {
                val f = Updater.download(this, api.baseUrl, u, isTest) { p -> main.post { bar.progress = p; pct.text = "$p%" } }
                main.post { pct.text = "Installazione…" }
                Updater.install(this, f)
            }
            main.post {
                dlg.close()
                r.exceptionOrNull()?.let { e -> ui.notice("Aggiornamento non riuscito", (e.message ?: "Errore") + "\nRiprova con il Wi-Fi.") }
            }
        }.start()
    }

    // ================================================================== sound
    internal fun beep(k: Kind) {
        val g = tones ?: return
        // the page closing at that moment (tones already released) must not close the app
        runCatching { when (k) {
            Kind.ORDER -> g.startTone(ToneGenerator.TONE_PROP_ACK, 120)
            Kind.SUBSTITUTE, Kind.NOT_AVAILABLE, Kind.URGENT_ONLY -> g.startTone(ToneGenerator.TONE_PROP_BEEP2, 220)
            else -> { g.startTone(ToneGenerator.TONE_SUP_ERROR, 380); vibrate() }
        } }
    }

    @Suppress("DEPRECATION")
    internal fun vibrate() {
        val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        v.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    // ================================================================== count screen state
    /** Where the back key goes from the full page on screen (set by showFull, cleared by render). */
    internal var pageBack: (() -> Unit)? = null
    /** Set by a full-screen page that handles scans itself; true = the scan was taken. */
    internal var scanHook: ((String) -> Boolean)? = null
}

/** How long the screen must be still before a background update redraws the page (a fling lasts about 1 s). */
private const val SCROLL_SETTLE_MS = 1200L
