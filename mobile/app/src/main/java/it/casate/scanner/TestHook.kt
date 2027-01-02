package it.casate.scanner

import android.content.Intent

/**
 * Only in the TEST app («CASA&TE Test»): lets the screenshot job open a page without touching the screen.
 *   adb shell am start -S -n it.casate.scanner.test/it.casate.scanner.MainActivity \
 *     --es pairUrl http://127.0.0.1:8080 --es page home [--es scan 8000000000017]
 * pairUrl: the platform to pair with (the fake one of mobile/shots/server.py), once.
  * page: scansearch · searchrecent · detsearch · listclosing · listsearch · send · sendconfirm · sent · thread · instore (+scan) · prodsales (+scan) · pick / treceive (+scan = EANs, comma) · tddt · home · orders · suppliers · det · scan · list · tasks · requests · history · volantino · transfers · newtr (+scan, open register, box 1 = by the box) · bms · bmsstores · bmsorder (+find) · bmsitem (+open qty) · bmsstore (+store)
 * scan: a barcode, as if scanned (opens the item card) once the catalog is there.
 * fit: 0 = pages not fitted to the screen (as before 2026-12-19).
 * open (page orders): arrived · notarrived · detail (+find) · new · suppliers.
 * dockbook (+find = typed) · dockbookweek (+find = weeks from now, +open bms) · dockday (+find = supplier) · dockbooked · dockreceive · dockweek (+find = weeks from now, +open bms) · dockbolla (+open ok · bad · bad3 · part · refused · ask · names · done · donepart · donerefused, +find): booking / receiving (2026-12-29, OrdersPages.kt).
 * update: a version name, as if a newer app were on the platform (banner «Nuova versione» on Oggi).
 * In the real app (isTest = false) this does nothing.
 */
/** A window to open on top of the page (pick: menu · qty; home: device). */
internal object TestHook { var open: String? = null }

internal fun MainActivity.testHook(i: Intent?) {
    if (!isTest || i == null) return
    val url = i.getStringExtra("pairUrl")
    val page = i.getStringExtra("page")
    val scan = i.getStringExtra("scan")
    if (url == null && page == null && scan == null) return
    fun open() {
        api.guideSeen = guideNow().id
        TestHook.open = i.getStringExtra("open")
        // fit 0 = the pages as before (no fitting to a shorter screen)
        Fit.enabled = i.getStringExtra("fit") != "0"
        // update = a version name: as if the platform had a newer app (the «Nuova versione» banner on Oggi)
        i.getStringExtra("update")?.let { update = AppUpdate(Long.MAX_VALUE, it, "", 0, "") }
        when (page) {
            "transfers" -> { tab = MainActivity.Tab.HOME; showTransfers() }
            // a manager scanner (pairCode GESTIONE): choose the store · Oggi of a store · «Cambia negozio» · inner page
            "mchoose" -> { api.store = -1; render() }
            "mhome", "mswitch", "mlist", "mpending", "mstill" -> {
                val st = i.getStringExtra("store")?.toIntOrNull() ?: 2
                if (api.store != st) doSwitch(st)
                if (page == "mpending") {
                    // five unsent changes at MARLIA, then the switch to FOIANO
                    list.lines().take(5).forEach { l -> list.pending[l.ean] = l.copy(boxes = l.boxes + 1) }
                    api.savePending(list)
                }
                tab = if (page == "mlist") MainActivity.Tab.LIST else MainActivity.Tab.HOME
                render()
                when (page) {
                    // + scan: the «Scheda prodotto» of a manager scanner (supplier and purchase price, 2026-12-18)
                    "mhome" -> scan?.let { e -> main.postDelayed({ showProduct(e) }, 1500) }
                    "mswitch" -> main.postDelayed({ switchSheet() }, 400)
                    "mpending" -> main.postDelayed({ switchTo(1) }, 400)
                    "mstill" -> { api.storeAt = System.currentTimeMillis() - 2 * 86_400_000L; main.postDelayed({ askStillHere() }, 400) }
                }
                return
            }
            // «Nuovo trasferimento» (+scan = opens the product with a stepper per store; open register = «Registra»)
            // «I miei trasferimenti»
            "made" -> { tab = MainActivity.Tab.HOME; render(); showMadeTransfers(); return }
            "newtr" -> {
                tab = MainActivity.Tab.HOME; render()
                // box 1 = «Colli» on (2026-12-19), else by the piece as before
                transferByBox = i.getStringExtra("box") == "1"
                i.getStringExtra("draft")?.toIntOrNull()?.let { openDraftForTest(it) } ?: showNewTransfer()
                // scan = one barcode or several (comma): read one after the other, 3 s apart
                scan?.split(',')?.forEachIndexed { k, e -> main.postDelayed({ onScan(e.trim()) }, 1500L + 3000L * k) }
                if (TestHook.open == "register") main.postDelayed({ testRegister() }, 1500)
                return
            }
            // the BMS warehouse (pairCode BMS): home · stores · an order · a product's card (open qty = «Quantità diversa») · a store
            "bms", "bmsstores", "bmsorder", "bmsitem", "bmsstore" -> {
                tab = if (page == "bmsstores") MainActivity.Tab.STORES else MainActivity.Tab.HOME
                BmsState.at = 0
                io.execute {
                    val v = runCatching { api.fetchBms() }.getOrNull()
                    main.post {
                        BmsState.view = v
                        BmsState.at = System.currentTimeMillis()
                        render()
                        val t = v?.open?.firstOrNull() ?: return@post
                        when (page) {
                            // find = digits / words typed in the order's search (2026-12-19)
                            "bmsorder" -> { i.getStringExtra("find")?.let { BmsState.q = it; BmsState.qOrder = t.id }; showBmsOrder(t.id) }
                            "bmsitem" -> showBmsOrder(t.id, t.lines.firstOrNull { !t.done(it) }?.key)
                            "bmsstore" -> showBmsStore(i.getStringExtra("store") ?: "3")
                        }
                        scan?.let { e -> main.postDelayed({ onScan(e) }, 700) }
                    }
                }
                return
            }
            "scansearch" -> { tab = MainActivity.Tab.HOME; render(); showSearchPage(); return }
            "searchrecent" -> {
                // three products «searched» before: the page before anything is typed
                val c = catalog
                if (c != null) {
                    val r = RecentSearches()
                    val now = System.currentTimeMillis()
                    listOf("8000000000031", "8000000000055", "8000000000017").forEachIndexed { k, e ->
                        c.find(e)?.let { r.add(it.ean, it.name, true, now - (3 - k) * 3_600_000L * (if (k == 0) 9 else 1)) }
                    }
                    api.recentSearches = r.save()
                }
                tab = MainActivity.Tab.HOME; render(); showSearchPage(); return
            }
            "detsearch" -> { tab = MainActivity.Tab.SCAN; render(); showSearchPage(detOnly = true); return }
            "listclosing" -> {
                // the list closes in 2h 10m and is not sent: the yellow banner
                list.server = list.server?.copy(deadline = System.currentTimeMillis() + 130 * 60_000L + 30_000L)
                tab = MainActivity.Tab.LIST; render(); return
            }
            "listchanged" -> {
                // sent, then changed: «Invia modifiche · n colli» leaves little room, the search is only the magnifier
                val now = System.currentTimeMillis()
                list.server = list.server?.let { v -> v.copy(list = (v.list ?: ListState()).copy(status = "submitted", submittedAt = now - 3_600_000L, updatedAt = now)) }
                tab = MainActivity.Tab.LIST; render(); return
            }
            "listsearch" -> { tab = MainActivity.Tab.LIST; render(); main.postDelayed({ finder?.openSearch() }, 600); return }
            "history" -> { tab = MainActivity.Tab.SCAN; openHistory() }
            "send" -> { tab = MainActivity.Tab.LIST; render(); showSend() }
            "sendconfirm" -> { tab = MainActivity.Tab.LIST; render(); showSend(); main.postDelayed({ confirmSend { showSent() } }, 500); return }
            "thread" -> { tab = MainActivity.Tab.REQUESTS; render(); list.server?.requests?.firstOrNull()?.let { openThread(it) } }
            "sent" -> { tab = MainActivity.Tab.LIST; render(); showSent() }
            "pick", "tddt", "treceive", "ready" -> {
                tab = MainActivity.Tab.HOME; render()
                io.execute {
                    val v = runCatching { api.fetchTransfers() }.getOrNull()
                    main.post {
                        when (page) {
                            "tddt" -> v?.out?.firstOrNull { it.status == "picked" }?.let { showDdt(it) }
                            "treceive" -> v?.inc?.firstOrNull()?.let { showReceive(it) }
                            "ready" -> v?.out?.firstOrNull { it.status == "approved" }?.let { t ->
                                // two lines short, the rest all there: the «Pronto da spedire» page
                                val d = PickDraft(t, "test-ready")
                                for (i in t.lines.indices) if (i < 2) { d.short(t, i, "not_found"); d.qty[i] = i * 3 } else d.all(t, i)
                                api.savePickDraft(t.id, d.save())
                                showReadyTest(t, d)
                            }
                            else -> v?.out?.firstOrNull { it.status == "approved" }?.let { showPick(it) }
                        }
                        // scan = EANs (comma separated) read on the page, one after the other
                        scan?.split(',')?.forEachIndexed { k, e -> main.postDelayed({ onScan(e.trim()) }, 300L + 150L * k) }
                    }
                }
                return
            }
            "prodsales" -> {
                // the month-by-month sales of any product (published sales, not the DETERSIVI catalog)
                val e = scan ?: ""
                io.execute {
                    val c = runCatching { api.fetchProduct(e) }.getOrNull()
                    main.post { c?.let { Products.storeInfo(it) }?.let { showInStore(e, c.name, it, null, salesOnly = true) { render() } } }
                }
                return
            }
            "instore" -> {
                tab = MainActivity.Tab.SCAN; render()
                val c = catalog; val e = scan ?: ""
                val it0 = c?.find(e); val inf = c?.info(e)
                if (it0 != null && inf != null) showInStore(e, it0.name, inf, it0.pack) { render() }
                return
            }
            "device" -> { tab = MainActivity.Tab.HOME; render(); main.postDelayed({ menu() }, 600); return }
            "scanpage" -> { tab = MainActivity.Tab.HOME; render(); showScanPage(); return }
            // «Prenota scarico» / «Merce arrivata» / «Ordini» (2026-12-29: OrdersPages.kt, BookPage.kt, ReceivePage.kt)
            "dockbook", "dockbookweek", "dockday", "dockbooked", "dockreceive", "dockweek", "dockbolla" -> { tab = MainActivity.Tab.HOME; render(); testOrders(page, i.getStringExtra("find").orEmpty()); return }
            // «Altri fornitori» (SuppliersPages.kt): state = what the fake platform says of the list of LA BRIANTINA
            "supplier", "supday", "tocount" -> { testSuppliers(page, i.getStringExtra("state").orEmpty(), scan, i.getStringExtra("find").orEmpty()); return }
            "orders" -> { tab = MainActivity.Tab.ORDERS; render(); if (TestHook.open != null) testOrders(page, i.getStringExtra("find").orEmpty()); return }
            null -> {}
            else -> {
                tab = when (page) {
                    "orders" -> MainActivity.Tab.ORDERS
                    "suppliers" -> MainActivity.Tab.SUPPLIERS
                    "det", "scan" -> MainActivity.Tab.SCAN
                    "list" -> MainActivity.Tab.LIST
                    "tasks" -> MainActivity.Tab.TASKS
                    "requests" -> MainActivity.Tab.REQUESTS
                    "history" -> MainActivity.Tab.HISTORY
                    "volantino" -> MainActivity.Tab.VOLANTINO
                    else -> MainActivity.Tab.HOME
                }
                render()
            }
        }
        if (scan != null) main.postDelayed({ if (catalog != null) onScan(scan) }, 600)
    }
    // pairCode BMS: the fake platform pairs the scanner with the BMS warehouse (store 0)
    val code = i.getStringExtra("pairCode") ?: "TEST"
    if (url != null && (!api.paired || api.baseUrl != url || (code == "GESTIONE") != isManager || (code == "BMS") != (isBms && !isManager))) {
        api.baseUrl = url
        io.execute {
            val ok = runCatching { api.pair(code) }.isSuccess
            main.post {
                if (isDestroyed) return@post                   // restarted meanwhile (the next shot)
                if (!ok) return@post toast("Test: pairing failed")
                refreshCatalog(false)
                sync(quiet = true)
                main.postDelayed({ open() }, 1500)
            }
        }
    } else main.postDelayed({ open() }, 300)
}

private fun MainActivity.testSuppliers(page: String, state: String, scan: String?, find: String) {
    val open = TestHook.open
    tab = MainActivity.Tab.SUPPLIERS
    api.supplierChanges = ""; supplierChanges = null; suppliers = null; suppliersRead = true; supplierDay = null; supplierSeg = 0
    suppliersAt = System.currentTimeMillis()
    toCount.replace(emptyList()); api.toCount = ""; api.countBase = emptyList()
    io.execute {
        val v = runCatching { api.testSuppliers(state) }.getOrNull()
        main.post {
            if (v == null || isDestroyed) return@post
            suppliers = v; suppliersAt = System.currentTimeMillis()
            toCount.replace(v.toCount); api.countBase = v.toCount.map { it.ean }
            if (state.startsWith("prop")) sync(true)
            if (page == "tocount") return@post showToCount()
            if (page == "supday") {
                when (open) { "all" -> supplierDay = 0; "empty" -> supplierDay = find.toIntOrNull() }
                render()
                if (open == "pick") main.postDelayed({ pickDay(SupplierOrders.dayOf(supToday())) }, 300)
                scan?.let { e -> main.postDelayed({ onScan(e) }, 500) }
                return@post
            }
            if (open == "offline") { suppliersBusy = true   // no Wi-Fi: nothing leaves
                supChanges()["LABRIANTINA"] = SChange(emptyMap(), "send", System.currentTimeMillis()) }
            supplierSeg = when (open) { "best" -> 1; "every" -> 2; else -> 0 }
            openSupplier("LABRIANTINA")
            main.postDelayed({
                when (open) {
                    "confirm" -> supCard("LABRIANTINA")?.let { confirmSupplier(it) }
                    "nothing" -> supCard("LABRIANTINA")?.let { confirmNothing(it) {} }
                    // an item in no Griglia: + find = the supplier picked, open pickprop = the choice of the supplier
                    "prop", "pickprop" -> scan?.let { e -> onScan(e); main.postDelayed({ testProposal(find, open == "pickprop") }, 1200) }
                    "below" -> confirmSupplier(supCard("LABRIANTINA")!!)
                    "stock" -> { scan?.let { e -> onScan(e) }; pending?.let { it.mode = 1; showItem() } }
                    else -> scan?.split(',')?.forEachIndexed { k, e -> main.postDelayed({ onScan(e) }, 400L * k) }
                }
            }, 500)
        }
    }
}

/** Opens one of the order pages with the orders of the (fake) platform; [find] = the supplier it begins with. */
private fun MainActivity.testOrders(page: String, find: String) {
    val open = TestHook.open
    io.execute {
        val v = runCatching { api.fetchArrivals() }.getOrNull()
        main.post {
            if (v == null || isDestroyed) return@post
            arrivals = v; arrivalsAt = System.currentTimeMillis()
            fun pick(l: List<AOrder>) = l.firstOrNull { find.isNotEmpty() && Dock.norm(it.supplier).startsWith(Dock.norm(find)) } ?: l.firstOrNull()
            when (page) {
                "dockbook" -> { Lists.query["book"] = find; showBookList() }
                // as a week (+find = weeks from this one, +open bms)
                "dockbookweek" -> { bookAt = find.toIntOrNull() ?: 1; if (open == "bms") ordersStore = 0; showBookWeek() }
                "dockreceive" -> { Lists.query["receive"] = find; showReceiveList() }
                // «Merce arrivata» as a week (+find = weeks from this one, +open bms)
                "dockweek" -> { weekAt = find.toIntOrNull() ?: 0; if (open == "bms") ordersStore = 0; showReceiveWeek() }
                "dockday" -> pick(if (find.isEmpty()) Orders.toBook(v.open, v.today) else v.open)?.let { showBook(it, { showBookList() }) }
                "dockbooked" -> pick(v.open.filter { Orders.isBooked(it, v.today) })?.let { showBooked(it, null) }
                "dockbolla" -> pick(Orders.comingToday(v.open, v.today).ifEmpty { v.open })?.let { testNote(it, open) }
                else -> when (open) {
                    "arrived" -> { ordersSeg = 1; render() }
                    "notarrived" -> { ordersSeg = 2; render() }
                    "detail" -> pick(v.open)?.let { showOrder(it) { render() } }
                    "new" -> showNewOrder(Next.BOOK) { render() }
                    "suppliers" -> showNewOrder(Next.BOOK, pick = true) { render() }
                    else -> { ordersSeg = 0; render() }
                }
            }
        }
    }
}

private fun MainActivity.testNote(o: AOrder, open: String?) {
    val who = "Anna Rossi"
    val few = (o.boxes - 3).coerceAtLeast(1)
    when (open) {
        "done" -> return showRegistered(o, Orders.Receipt("full", true, "1842", o.boxes.coerceAtLeast(1), who, "", "", "", ""))
        "donepart" -> return showRegistered(o, Orders.Receipt("partial", true, "1842", few, who, "3 colli di piatti piani", "", "", ""))
        "donerefused" -> return showRegistered(o, Orders.Receipt("refused", true, "1842", 0, who, "", "damaged", "Bancale rovesciato", ""))
    }
    showReceive(o, camera = false) { showReceiveList() }
    val t = testReceive ?: return
    when (open) {
        null -> {}
        "bad" -> t.photo(false)
        "bad3" -> for (n in 0..2) main.postDelayed({ t.photo(false) }, n * 9000L)
        "names" -> main.postDelayed({ t.names() }, 500)
        else -> {
            t.photo(true)
            main.postDelayed({
                when (open) { "part" -> t.kind(1); "refused" -> t.kind(2) }
                t.fill("1842", if (open == "part") few else o.boxes.coerceAtLeast(1), who)
                if (open == "ask") main.postDelayed({ t.ask() }, 700)
            }, 9000)
        }
    }
}
