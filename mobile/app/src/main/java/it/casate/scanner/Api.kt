package it.casate.scanner

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class ApiError(val status: Int, val code: String, message: String) : Exception(message)

/** Talks to the booking platform server (/api/scanner/...) and keeps the device key and the catalog on the device. */
class Api(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("scanner", Context.MODE_PRIVATE)

    var baseUrl: String
        // the first builds had a wrong default (casa-te.top): a saved old address is corrected on read
        get() = (prefs.getString("url", DEFAULT_URL) ?: DEFAULT_URL).replace("casa-te.top", "casaete.top")
        set(v) = prefs.edit().putString("url", v.trim().trimEnd('/')).apply()
    /** «Merce arrivata» opens as a week: the view this scanner used last (false = the list). */
    var receiveWeek: Boolean
        get() = prefs.getBoolean("receiveWeek", false)
        set(v) = prefs.edit().putBoolean("receiveWeek", v).apply()
    /** The same for «Prenota scarico» (2027-01-02). */
    var bookWeek: Boolean
        get() = prefs.getBoolean("bookWeek", false)
        set(v) = prefs.edit().putBoolean("bookWeek", v).apply()

    /** DataWedge confirmed our scanner profile for this app version (else it is written again). */
    var dwOk: Boolean
        get() = prefs.getInt("dwOkVersion", -1) == appVersion
        set(v) = prefs.edit().putInt("dwOkVersion", if (v) appVersion else -1).apply()
    private val appVersion: Int = runCatching {
        @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    }.getOrDefault(0)

    private val autoState: String by lazy { runCatching { Updater.autoState(ctx) }.getOrDefault("") }

    var token: String?
        get() = prefs.getString("token", null)
        set(v) = prefs.edit().putString("token", v).apply()
    var deviceName: String
        get() = prefs.getString("device", "") ?: ""
        set(v) = prefs.edit().putString("device", v).apply()
    /** The store the scanner works for (0 = BMS, -1 = none): a store scanner's own; a manager scanner's chosen one. */
    var store: Int
        get() = prefs.getInt("store", -1)
        set(v) = prefs.edit().putInt("store", v).apply()

    // ---- manager scanners (2026-12-12): one device a manager carries from store to store, switching between the
    // stores (and BMS) the office ticked. Every call says which store it is for (X-Store); everything the app keeps
    // for one store (the list and its unsent changes, the catalog with the store's numbers, what is left to count,
    // the BMS events not sent yet) is kept apart per store, so nothing is lost or mixed when switching.
    /** "store" or "manager". */
    var kind: String
        get() = prefs.getString("kind", "store") ?: "store"
        set(v) = prefs.edit().putString("kind", v).apply()
    val isManager get() = kind == "manager"
    /** Manager scanner: the codes it may switch to, in the office's order. */
    var stores: List<Int>
        get() = (prefs.getString("stores", "") ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }
        set(v) = prefs.edit().putString("stores", v.joinToString(",")).apply()
    /** Manager scanner: when the store was last confirmed (switch, «Sì, resto qui», the app put away). */
    var storeAt: Long
        get() = prefs.getLong("store_at", 0)
        set(v) = prefs.edit().putLong("store_at", v).apply()

    /** The preference key of something kept per store (a store scanner keeps the old names). */
    private fun scoped(key: String, at: Int = store) = if (isManager) "$key@$at" else key

    /** Manager scanner: work for another store from now on (its own list / catalog / counts are picked up). */
    fun switchStore(to: Int) {
        store = to
        storeAt = System.currentTimeMillis()
    }

    /** Manager scanner: unsent list changes kept for a store (to show before switching back to it). */
    fun pendingCount(at: Int): Int =
        runCatching { JSONArray(prefs.getString(scoped("pending", at), null) ?: "[]").length() }.getOrDefault(0)
    var lastCheck: Long
        get() = prefs.getLong("lastCheck", 0)
        set(v) = prefs.edit().putLong("lastCheck", v).apply()

    val paired get() = !token.isNullOrEmpty()

    fun forget() {
        val e = prefs.edit().remove("token").remove("device").remove("store").remove("list_view").remove("pending").remove("etag")
            .remove("kind").remove("stores").remove("store_at").remove("sup_pending").remove("sup_direct").remove("count_base")
        if (!isManager && store >= 0) e.putInt("to_count_of", store)
        for (k in prefs.all.keys) if (k.contains('@')) e.remove(k)
        e.apply()
        catalogFile.delete()
        ctx.filesDir.listFiles()?.filter { it.name.startsWith("catalog@") || it.name.startsWith("suppliers") }?.forEach { it.delete() }
    }

    /** into: a successful answer goes straight into this file (the catalog: ~10 MB, never held as one big text in memory) */
    private fun request(method: String, path: String, body: JSONObject? = null, etag: String? = null, into: File? = null): Triple<Int, String, String?> {
        val c = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 60_000
            c.setRequestProperty("Accept", "application/json")
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (isManager && store >= 0) c.setRequestProperty("X-Store", store.toString())
            // which app / Android this scanner runs and whether the night update can install by itself (office: «Scanner»)
            c.setRequestProperty("X-App-Version", appVersion.toString())
            c.setRequestProperty("X-Android", android.os.Build.VERSION.RELEASE ?: "")
            c.setRequestProperty("X-Auto-Update", autoState)
            etag?.let { c.setRequestProperty("If-None-Match", it) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else if (status == 304) null else c.inputStream
            if (into != null && status in 200..299) {
                stream?.use { i -> into.outputStream().use { o -> i.copyTo(o, 64 * 1024) } } ?: into.writeText("")
                return Triple(status, "", c.getHeaderField("ETag"))
            }
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (status >= 400) {
                val code = runCatching { JSONObject(text).optString("error") }.getOrNull().orEmpty().ifEmpty { "HTTP $status" }
                val msg = runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty()
                throw ApiError(status, code, msg.ifEmpty { code })
            }
            return Triple(status, text, c.getHeaderField("ETag"))
        } finally {
            c.disconnect()
        }
    }

    /** Exchange the one-time code for the device key. */
    fun pair(code: String) {
        token = null
        val (_, text, _) = request("POST", "/api/scanner/pair", JSONObject().put("code", code))
        val o = JSONObject(text)
        token = o.getString("token")
        val d = o.getJSONObject("device")
        deviceName = d.optString("name")
        kind = d.optString("kind", "store").ifEmpty { "store" }
        stores = d.optJSONArray("stores")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty()
        store = if (d.isNull("entityCode")) -1 else d.optInt("entityCode", -1)
        // «Da contare» is shared by the scanners of a store now: what was noted in another store does not go there
        val of = prefs.getInt("to_count_of", store)
        prefs.edit().remove("to_count_of").apply { if (of != store) remove("to_count") }.apply()
    }

    /** Manager scanner: one line per store it may switch to (GET /api/scanner/stores); also refreshes the stores. */
    fun fetchStores(): List<StoreLine> {
        val o = JSONObject(request("GET", "/api/scanner/stores").second)
        val a = o.optJSONArray("stores") ?: JSONArray()
        val out = (0 until a.length()).map { i ->
            val x = a.getJSONObject(i)
            val l = x.optJSONObject("list")
            val t = x.optJSONObject("transfers")
            val b = x.optJSONObject("bms")
            StoreLine(
                x.getInt("store"),
                l?.optString("status").orEmpty(), l?.optInt("items") ?: 0, l?.optInt("boxes") ?: 0,
                l?.let { time(str(it, "submittedAt")) } ?: 0L,
                t?.optInt("toPick") ?: 0, t?.optInt("toReceive") ?: 0,
                b?.optInt("open") ?: 0, b?.optInt("todo") ?: 0,
            )
        }
        if (out.isNotEmpty()) stores = out.map { it.store }
        return out
    }

    /** Downloads the catalog when the server has a newer one. Returns true if it changed. */
    fun refreshCatalog(): Boolean {
        // file and tag fixed before the call: a manager switching meanwhile never gets one store's numbers in another's file
        val file = catalogFile
        val tagKey = scoped("etag")
        val etag = prefs.getString(tagKey, null)?.takeIf { file.exists() && it.contains("-") } // old tags (no store data): full download once
        val tmp = File(ctx.filesDir, file.name + ".tmp")
        val (status, _, newTag) = request("GET", "/api/scanner/catalog", etag = etag, into = tmp)
        lastCheck = System.currentTimeMillis()
        if (status == 304) return false
        tmp.renameTo(file)
        prefs.edit().putString(tagKey, newTag).apply()
        return true
    }

    private val catalogFile get() = File(ctx.filesDir, if (isManager) "catalog@$store.json" else "catalog.json")

    // ------------------------------------------------------------------ the store's list

    /** The server's list as last seen, plus this scanner's unsent changes (kept across restarts). */
    fun loadList(): StoreList {
        val view = prefs.getString(scoped("list_view"), null)?.let { t -> runCatching { parseView(JSONObject(t)) }.getOrNull() }
        val pending = LinkedHashMap<String, Line>()
        prefs.getString(scoped("pending"), null)?.let { t ->
            runCatching {
                val a = JSONArray(t)
                for (i in 0 until a.length()) parseLine(a.getJSONObject(i)).let { pending[it.ean] = it }
            }
        }
        return StoreList(view, pending)
    }

    fun savePending(list: StoreList) {
        val a = JSONArray()
        for (l in list.pending.values) a.put(lineJson(l))
        prefs.edit().putString(scoped("pending"), a.toString()).apply()
    }

    private fun keepView(text: String): ServerView {
        val v = parseView(JSONObject(text))
        prefs.edit().putString(scoped("list_view"), text).apply()
        return v
    }

    fun fetchList(): ServerView = keepView(request("GET", "/api/scanner/list").second)

    /** The store's past lists (newest first) with what the purchasing office ordered: «Ordini passati». */
    fun fetchHistory(weeks: Int = 12): List<ListState> {
        val a = JSONObject(request("GET", "/api/scanner/history?weeks=$weeks").second).optJSONArray("lists") ?: return emptyList()
        return (0 until a.length()).mapNotNull { parseHistoryList(a.optJSONObject(it)) }
    }

    /** Sends the queued changes; returns the server's list after them. */
    fun pushLines(lines: Collection<Line>): ServerView {
        val a = JSONArray()
        for (l in lines) a.put(lineJson(l))
        return keepView(request("PUT", "/api/scanner/list", JSONObject().put("lines", a)).second)
    }

    fun submitList(): ServerView = keepView(request("POST", "/api/scanner/list/submit", JSONObject()).second)

    /** Name of who counts stock on this scanner (asked once, then suggested). */
    var counter: String
        get() = prefs.getString("counter", "") ?: ""
        set(v) = prefs.edit().putString("counter", v.trim()).apply()

    /** Items marked "count later" on this scanner (ToCount.save()). */
    var toCount: String
        get() = prefs.getString(scoped("to_count"), "") ?: ""
        set(v) = prefs.edit().putString(scoped("to_count"), v).apply()

    /** Who received the last delivery on this scanner (offered first next time, «Merce arrivata»). */
    var lastReceiver: String
        get() = prefs.getString(scoped("last_receiver"), "") ?: ""
        set(v) = prefs.edit().putString(scoped("last_receiver"), v).apply()

    /** Id of the newest «Novità e guida» this scanner has seen (Guide.RELEASES). */
    /** The oldest app version still allowed (last minVersionCode seen): kept so a restart offline stays blocked. */
    var forcedMin: Long
        get() = prefs.getLong("forced_min", 0)
        set(v) = prefs.edit().putLong("forced_min", v).apply()
    var guideSeen: String
        get() = prefs.getString("guide_seen", "") ?: ""
        set(v) = prefs.edit().putString("guide_seen", v).apply()

    /** Sections folded on the list page (comma-separated Sections.Kind names; "-" = none). */
    var listFolded: String
        get() = prefs.getString("list_folded", "") ?: ""
        set(v) = prefs.edit().putString("list_folded", v).apply()

    /** Products opened from the search page, newest first (RecentSearches.save()). */
    var recentSearches: String
        get() = prefs.getString("recent_searches", "") ?: ""
        set(v) = prefs.edit().putString("recent_searches", v).apply()
    /** The words typed in the search page, newest first (RecentWords.save()). */
    var recentWords: String
        get() = prefs.getString("recent_words", "") ?: ""
        set(v) = prefs.edit().putString("recent_words", v).apply()

    /** Quick sentences for the office, learned from what this scanner sends (JSON sentence → uses; see Phrases). */
    var phrases: String
        get() = prefs.getString("phrases", "") ?: ""
        set(v) = prefs.edit().putString("phrases", v).apply()

    /** How often this scanner chose each "why do you order it" reason (most used shown first). */
    var whyUse: String
        get() = prefs.getString("why_use", "") ?: ""
        set(v) = prefs.edit().putString("why_use", v).apply()

    /**
     * The office's answer to a stock report («Giacenza corretta dall'ufficio» / «Segnalazione respinta») is shown
     * once per report: true the first time (and remembers it), false after. Keeps the last 200 ids.
     */
    fun firstStockAnswer(id: Int): Boolean {
        val seen = (prefs.getString("fix_seen", "") ?: "").split(',').filter { it.isNotEmpty() }
        if (id.toString() in seen) return false
        prefs.edit().putString("fix_seen", (seen + id.toString()).takeLast(200).joinToString(",")).apply()
        return true
    }

    /** Sends a stock error: the store counted `counted` pieces (shelf + back room); the system says `system`. */
    fun reportStock(ean: String, name: String, system: Double?, counted: Int, by: String): StockReport {
        val body = JSONObject().put("ean", ean).put("name", name.take(120)).put("systemQty", system ?: JSONObject.NULL)
            .put("counted", counted).put("countedBy", by).put("shelf", true).put("backroom", true)
        return parseReport(JSONObject(request("POST", "/api/scanner/stock-report", body).second))
    }

    // ---- transfers between stores (Transfers.kt / TransfersScreen.kt)
    fun fetchArrivals(): ArrivalsView = Arrivals.parseView(JSONObject(request("GET", "/api/scanner/arrivals").second))
    // ---- «Altri fornitori» (SupplierOrders.kt): what the server said last (a file: the plan is some hundred KB), changes not sent yet
    private fun suppliersFile(at: Int) = File(ctx.filesDir, scoped("suppliers", at) + ".json")
    fun cachedSuppliers(at: Int = store): SView? = runCatching { SupplierOrders.parse(JSONObject(suppliersFile(at).readText())) }.getOrNull()
    /** The answer without the plan (it did not change) is kept together with the plan we have. */
    private fun keepSuppliers(text: String, old: SView?, at: Int): SView {
        val o = JSONObject(text)
        val v = SupplierOrders.parse(o, old)
        val f = suppliersFile(at)
        if (!o.has("plan") && v.plans.isNotEmpty()) runCatching { JSONObject(f.readText()).optJSONObject("plan") }.getOrNull()?.let { o.put("plan", it) }
        val tmp = File(ctx.filesDir, f.name + ".new")
        tmp.writeText(o.toString()); tmp.renameTo(f)
        return v
    }
    fun fetchSuppliers(old: SView?, at: Int = store): SView =
        keepSuppliers(request("GET", "/api/scanner/suppliers" + (old?.planAt?.takeIf { it.isNotEmpty() }?.let { "?have=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")).second, old, at)
    /** Screenshots only (the fake platform): the list of a supplier in the state asked for. */
    fun testSuppliers(state: String): SView = keepSuppliers(request("GET", "/api/scanner/suppliers?test=$state").second, null, store)
    fun postSupplier(supplier: String, c: SChange, old: SView?, at: Int = store): SView =
        SupplierOrders.calls(c).fold(old) { v, x -> keepSuppliers(request("POST", "/api/scanner/suppliers", SupplierOrders.changeJson(supplier, x).put("have", v?.planAt ?: "")).second, v, at) }!!
    /** In steps of [CountSync.STEP]: the server takes at most that many at a time (a scanner used for months can have more). */
    fun postCount(add: List<ToCount.Item>, remove: List<String>, old: SView?, at: Int = store): SView =
        CountSync.steps(add, remove).fold(old) { v, (a, r) -> postCountStep(a, r, v, at) }!!
    private fun postCountStep(add: List<ToCount.Item>, remove: List<String>, old: SView?, at: Int): SView =
        keepSuppliers(request("POST", "/api/scanner/suppliers/count", JSONObject().put("add", JSONArray().apply { add.forEach { put(JSONObject().put("ean", it.ean).put("name", it.name.take(200))) } })
            .put("remove", JSONArray(remove)).put("have", old?.planAt ?: "")).second, old, at)
    var supplierChanges: String
        get() = prefs.getString(scoped("sup_pending"), "") ?: ""
        set(v) = prefs.edit().putString(scoped("sup_pending"), v).apply()
    /** Suppliers of an order through BMS that this scanner goes on collecting for an order of the store's own (SupplierOrders.directKey). */
    var supplierDirect: Set<String>
        get() = prefs.getStringSet(scoped("sup_direct"), null)?.toSet() ?: emptySet()
        set(v) = prefs.edit().putStringSet(scoped("sup_direct"), v).apply()
    /** The barcodes of «Da contare» as the server had them last. */
    var countBase: List<String>
        get() = (prefs.getString(scoped("count_base"), "") ?: "").split(',').filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString(scoped("count_base"), v.joinToString(",")).apply()

    /** The product card (any product): null = the office has not published it. */
    fun fetchProduct(ean: String): ProductCard? = try {
        Products.parse(JSONObject(request("GET", "/api/scanner/product?ean=" + java.net.URLEncoder.encode(ean, "UTF-8")).second))
    } catch (e: ApiError) { if (e.status == 404) null else throw e }
    /** Products by name or code (every product the office publishes; at most 30). */
    fun searchProducts(q: String): List<ProductHit> {
        val a = JSONObject(request("GET", "/api/scanner/products?q=" + java.net.URLEncoder.encode(q, "UTF-8")).second).optJSONArray("items")
        return (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
            ProductHit(it.optString("ean"), it.optString("code"), it.optString("name"), it.optString("dept"))
        }
    }
    fun fetchCalendar(): List<CalDay> = Arrivals.parseCalendar(JSONObject(request("GET", "/api/scanner/arrivals/calendar?weekend=1").second))
    /** Books the unloading; `also` = other orders on the same truck (one booking). → the booking's code. */
    fun bookArrival(id: Int, date: String, slot: String, pallets: Int, also: List<Int> = emptyList(), colli: Int = 0): String {
        val b = JSONObject().put("date", date).put("slot", slot).put("pallets", pallets)
        if (colli > 0) b.put("colli", colli)
        if (also.isNotEmpty()) b.put("also", org.json.JSONArray(also))
        return JSONObject(request("POST", "/api/scanner/arrivals/$id/booking", b).second).optString("code")
    }
    fun cancelArrivalBooking(id: Int) { request("DELETE", "/api/scanner/arrivals/$id/booking") }
    /** An order the program does not know (entityCode: a store of the same dock, e.g. BMS at SAN FILIPPO). → its id. */
    fun addManualOrder(supplier: String, orderNo: String, note: String, entityCode: Int? = null): Int {
        val b = JSONObject().put("supplier", supplier.trim())
        if (orderNo.isNotBlank()) b.put("orderNo", orderNo.trim())
        if (note.isNotBlank()) b.put("note", note.trim())
        if (entityCode != null) b.put("entityCode", entityCode)
        return JSONObject(request("POST", "/api/scanner/arrivals/manual", b).second).optInt("id")
    }
    /** Registers a delivery (body as /api/scanner/arrivals/:id; photo = JPEG of the delivery note). */
    fun registerArrival(id: Int, body: JSONObject, photo: ByteArray?, pages: List<ByteArray> = emptyList()) {
        if (photo != null) body.put("photo", android.util.Base64.encodeToString(photo, android.util.Base64.NO_WRAP))
        if (pages.isNotEmpty()) body.put("pages", org.json.JSONArray(pages.map { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }))
        request("POST", "/api/scanner/arrivals/$id", body)
    }
    fun fetchTransfers(): TransferView = Transfers.parseView(JSONObject(request("GET", "/api/scanner/transfers").second))
    fun pickTransfer(id: Int, body: JSONObject) { request("POST", "/api/scanner/transfers/$id/pick", body) }
    fun receiveTransfer(id: Int, body: JSONObject) { request("POST", "/api/scanner/transfers/$id/receive", body) }
    // ---- «Nuovo trasferimento» (NewTransfer.kt / NewTransferScreen.kt): the store's draft on the server
    /** id null = this scanner's newest draft */
    fun fetchNewDraft(id: Int? = null): NDraft =
        NewTransfer.parse(JSONObject(request("GET", "/api/scanner/transfers/draft" + (id?.let { "?id=$it" } ?: "")).second))
    fun putNewLine(body: JSONObject) { request("PUT", "/api/scanner/transfers/draft", body) }
    /** Throws a draft away (kept 7 days); another scanner's draft: this scanner stops working on it. */
    fun clearNewDraft(id: Int?) { request("DELETE", "/api/scanner/transfers/draft" + (id?.let { "?id=$it" } ?: "")) }
    /** → how many transfers were written (or updated); asNew = a «Modifica» whose registration is locked, saved as new */
    fun submitNewDraft(key: String, by: String, id: Int?, asNew: Boolean = false): Int =
        JSONObject(request("POST", "/api/scanner/transfers/draft/submit", JSONObject().put("key", key).put("by", by)
            .apply { if (id != null) put("draft", id); if (asNew) put("asNew", true) }).second)
            .optJSONArray("transfers")?.length() ?: 0
    // «I miei trasferimenti»: drafts of the store's scanners, registrations with each store's step, thrown away
    fun fetchMade(): NMadeView = NewTransfer.parseMade(JSONObject(request("GET", "/api/scanner/transfers/made").second))
    /** «Nuovo trasferimento» → the new draft's id */
    fun newDraft(by: String, name: String): Int =
        JSONObject(request("POST", "/api/scanner/transfers/made", JSONObject().put("by", by).put("name", name)).second).optInt("id")
    fun joinDraft(id: Int) { request("POST", "/api/scanner/transfers/made/join", JSONObject().put("draft", id)) }
    fun restoreDraft(id: Int) { request("POST", "/api/scanner/transfers/made/restore", JSONObject().put("draft", id)) }
    fun renameDraft(id: Int, name: String) { request("POST", "/api/scanner/transfers/made/name", JSONObject().put("draft", id).put("name", name)) }
    /** «Modifica» a registration → the draft that changes it */
    fun editMade(key: String, by: String): Int =
        JSONObject(request("POST", "/api/scanner/transfers/made/edit", JSONObject().put("key", key).put("by", by)).second).optInt("id")
    /** «Nuovo trasferimento»: changes not sent yet (no Wi-Fi), JSON array of PUT bodies (NewTransferScreen.Pending) */
    var pendingLines: String
        get() = prefs.getString(scoped("new_transfer_pending"), null) ?: "[]"
        set(v) = prefs.edit().putString(scoped("new_transfer_pending"), v).apply()
    /** The key of a «Registra» not confirmed yet (a retry after bad Wi-Fi must not write twice). */
    var newDraftKey: String?
        get() = prefs.getString(scoped("new_transfer_key"), null)
        set(v) = prefs.edit().apply { if (v == null) remove(scoped("new_transfer_key")) else putString(scoped("new_transfer_key"), v) }.apply()
    // ---- «Distribuzione BMS» (Bms.kt / BmsScreen.kt), only the BMS warehouse
    fun fetchBms(): BmsView = Bms.parseView(JSONObject(request("GET", "/api/scanner/bms").second))
    /** One event of the warehouse → the order as the server has it now. */
    fun postBms(id: Int, e: JSONObject): BSplit? =
        JSONObject(request("POST", "/api/scanner/bms/$id/event", e).second).optJSONObject("split")?.let(Bms::parse)
    /** Events not sent yet (BmsQueue). */
    var bmsQueue: String
        get() = prefs.getString(scoped("bms_queue"), "") ?: ""
        set(v) = prefs.edit().putString(scoped("bms_queue"), v).apply()
    /** A pick in progress (PickDraft.save), kept until it is sent. */
    fun pickDraft(id: Int): String? = prefs.getString("pick_$id", null)
    fun savePickDraft(id: Int, s: String?) { prefs.edit().apply { if (s == null) remove("pick_$id") else putString("pick_$id", s) }.apply() }

    /** Asks the purchasing office about an item (replaces the store's open request of the same item). */
    fun askOffice(ean: String, name: String, kind: String, reason: String, boxes: Int?, note: String, photo: ByteArray?): ProductRequest {
        val body = JSONObject().put("ean", ean).put("name", name.take(120)).put("kind", kind).put("reason", reason)
            .put("boxes", boxes?.takeIf { it > 0 } ?: JSONObject.NULL).put("note", note.trim().take(300).ifEmpty { null } ?: JSONObject.NULL)
        if (photo != null) body.put("photo", android.util.Base64.encodeToString(photo, android.util.Base64.NO_WRAP))
        return parseRequest(JSONObject(request("POST", "/api/scanner/requests", body).second))
    }

    /** reply (to the office's question, with a note and/or a photo) · seen · cancel */
    fun requestAction(id: Int, action: String, note: String? = null, photo: ByteArray? = null): ProductRequest {
        val body = JSONObject().put("action", action)
        if (!note.isNullOrBlank()) body.put("note", note.trim().take(300))
        if (photo != null) body.put("photo", android.util.Base64.encodeToString(photo, android.util.Base64.NO_WRAP))
        return parseRequest(JSONObject(request("POST", "/api/scanner/requests/$id", body).second))
    }

    fun loadCatalog(): Catalog? {
        if (!catalogFile.exists()) return null
        return runCatching { parse(JSONObject(catalogFile.readText(Charsets.UTF_8))) }.getOrNull()
    }

    companion object {
        const val DEFAULT_URL = "https://prenota.casaete.top"
        val STORES = mapOf(0 to "BMS", 1 to "FOIANO", 2 to "MARLIA", 3 to "S.FILIPPO", 4 to "S.MARCO", 5 to "S.CONCORDIO")

        private fun time(s: String?): Long =
            if (s.isNullOrEmpty() || s == "null") 0 else runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(0)

        private fun str(o: JSONObject, k: String): String? = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }

        fun lineJson(l: Line): JSONObject = JSONObject()
            .put("ean", l.ean).put("name", l.name).put("boxes", l.boxes).put("kind", l.kind)
            .put("reason", l.reason ?: JSONObject.NULL).put("origEan", l.origEan ?: JSONObject.NULL)
            .put("origName", l.origName ?: JSONObject.NULL)
            .put("updatedBy", l.updatedBy ?: JSONObject.NULL).put("at", l.updatedAt)

        fun parseLine(o: JSONObject) = Line(
            ean = o.optString("ean"),
            name = o.optString("name"),
            boxes = o.optInt("boxes"),
            kind = o.optString("kind", "griglia"),
            reason = str(o, "reason"),
            origEan = str(o, "origEan"),
            origName = str(o, "origName"),
            updatedBy = str(o, "updatedBy"),
            updatedAt = if (o.has("at")) o.optLong("at") else time(str(o, "updatedAt")),
        )

        fun parseHistoryList(o: JSONObject?): ListState? = parseList(o)

        private fun parseList(o: JSONObject?): ListState? {
            o ?: return null
            val lines = ArrayList<Line>()
            o.optJSONArray("lines")?.let { a -> for (i in 0 until a.length()) lines.add(parseLine(a.getJSONObject(i))) }
            val fb = o.optJSONObject("feedback")?.let { f ->
                val boxes = HashMap<String, Int>()
                val notes = HashMap<String, String>()
                val results = HashMap<String, Feedback.Result>()
                f.optJSONObject("lines")?.let { m ->
                    for (k in m.keys()) {
                        val x = m.optJSONObject(k) ?: continue
                        boxes[k] = x.optDouble("boxes", 0.0).toInt()
                        x.optString("note").takeIf { it.isNotEmpty() }?.let { notes[k] = it }
                        val st = str(x, "status")
                        val sub = str(x, "subEan")
                        if (st != null || sub != null) results[k] = Feedback.Result(
                            st.orEmpty(), str(x, "supplier").orEmpty(), str(x, "why").orEmpty(),
                            if (x.has("pieces") && !x.isNull("pieces")) x.optDouble("pieces") else null,
                            sub.orEmpty(), str(x, "subName").orEmpty())
                    }
                }
                val del = ArrayList<Pair<String, String>>()
                f.optJSONArray("deliveries")?.let { a ->
                    for (i in 0 until a.length()) a.optJSONObject(i)?.let { del.add(Pair(it.optString("supplier"), it.optString("when"))) }
                }
                Feedback(boxes, notes, del, results, time(str(f, "orderedAt")))
            }
            return ListState(
                id = o.optInt("id"), week = o.optString("week"), status = o.optString("status"),
                submittedAt = time(str(o, "submittedAt")), submittedBy = o.optString("submittedBy"),
                receivedAt = time(str(o, "receivedAt")), updatedAt = time(str(o, "updatedAt")),
                lines = lines, feedback = fb,
            )
        }

        fun parseView(o: JSONObject): ServerView {
            val rem = ArrayList<Line>()
            o.optJSONArray("reminders")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { rem.add(Line(it.optString("ean"), it.optString("name"), 0, "remind")) }
            }
            val reps = ArrayList<StockReport>()
            o.optJSONArray("stockReports")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { reps.add(parseReport(it)) }
            }
            val reqs = ArrayList<ProductRequest>()
            o.optJSONArray("requests")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { reqs.add(parseRequest(it)) }
            }
            return ServerView(
                week = o.optString("week"), deadline = time(o.optString("deadline")),
                list = parseList(o.optJSONObject("list")), previous = parseList(o.optJSONObject("previous")),
                reminders = rem, fetchedAt = System.currentTimeMillis(), stockReports = reps, requests = reqs,
                toPick = o.optJSONObject("transfers")?.optInt("toPick") ?: 0,
                toReceive = o.optJSONObject("transfers")?.optInt("toReceive") ?: 0,
            )
        }

        fun parseRequest(o: JSONObject) = ProductRequest(
            id = o.optInt("id"), ean = o.optString("ean"), name = o.optString("name"), kind = o.optString("kind"),
            reason = o.optString("reason"), boxes = if (o.isNull("boxes") || !o.has("boxes")) null else o.optInt("boxes"),
            note = str(o, "note") ?: "", hasPhoto = o.optBoolean("hasPhoto"), status = o.optString("status"),
            answerKind = str(o, "answerKind") ?: "", answer = str(o, "answer") ?: "", answerEan = str(o, "answerEan") ?: "",
            answerName = str(o, "answerName") ?: "",
            answerBoxes = if (o.isNull("answerBoxes") || !o.has("answerBoxes")) null else o.optInt("answerBoxes"),
            addedToList = o.optBoolean("addedToList"), storeReply = str(o, "storeReply") ?: "",
            seenAt = time(str(o, "seenAt")), createdAt = time(str(o, "createdAt")), updatedAt = time(str(o, "updatedAt")),
            handledAt = time(str(o, "handledAt")),
            messages = o.optJSONArray("messages")?.let { a ->
                (0 until a.length()).mapNotNull { k -> a.optJSONObject(k) }.map { m ->
                    RequestMessage(m.optString("by") != "office", m.optString("text"), time(str(m, "at")),
                        if (m.has("boxes") && !m.isNull("boxes")) m.optInt("boxes") else null, m.optBoolean("photo"), m.optString("kind"))
                }
            }.orEmpty(),
        )

        fun parseReport(o: JSONObject) = StockReport(
            id = o.optInt("id"), ean = o.optString("ean"), name = o.optString("name"),
            systemQty = if (o.isNull("systemQty")) null else o.optDouble("systemQty"),
            counted = o.optInt("counted"), countedBy = o.optString("countedBy"), status = o.optString("status"),
            answer = str(o, "answer") ?: "", createdAt = time(str(o, "createdAt")), handledAt = time(str(o, "handledAt")),
        )

        /**
         * A JSON array of numbers kept as plain doubles (8 bytes each), not a list of boxed Double (~24 bytes each):
         * the sales of every item (12 + 12 months, 53 weeks, 91 days) are ~2.6 million numbers in a big store, too much
         * memory for the older scanners (FOIANO TC22, Android 11, closed itself while loading the catalog, 2026-12-15).
         */
        internal fun doubles(a: JSONArray): List<Double> = DoubleList(DoubleArray(a.length()) { k -> a.optDouble(k, 0.0) })

        private fun num(a: JSONArray, i: Int): Double? = if (i >= a.length() || a.isNull(i)) null else a.optDouble(i).takeIf { !it.isNaN() }

        fun parse(o: JSONObject): Catalog {
            val sources = o.optJSONArray("sources") ?: JSONArray()
            val directs = o.optJSONArray("directs") ?: JSONArray()
            val arr = o.optJSONArray("items") ?: JSONArray()
            val map = HashMap<String, Item>(arr.length() * 2)
            for (i in 0 until arr.length()) {
                val r = arr.optJSONArray(i) ?: continue
                val ean = r.optString(0)
                if (ean.isEmpty()) continue
                val w = r.optJSONArray(3)
                val names = ArrayList<String>()
                if (w != null) for (k in 0 until w.length()) sources.optString(w.optInt(k), "").takeIf { it.isNotEmpty() }?.let(names::add)
                val d = r.optInt(6, -1)
                map[ean] = Item(
                    ean = ean,
                    name = r.optString(1),
                    griglia = r.optInt(2),
                    wholesalers = names,
                    substituteEan = r.optString(4),
                    substituteName = r.optString(5),
                    direct = if (d >= 0) directs.optString(d, "") else "",
                    pack = num(r, 7)?.takeIf { it > 0 },
                    bestPrice = num(r, 8)?.takeIf { it > 0 },
                    bestSource = r.optInt(9, -1).let { k -> if (k >= 0) sources.optString(k, "") else "" },
                    cat = if (r.isNull(10)) "" else r.optString(10).intern(),
                )
            }
            // This store's numbers: [ean, stock, sold30, transitBoxes, suggestBoxes, cost, price, promoPrice, promoEnd, pack,
            //   lastSaleDays, suspect, arrivals, months, others, vol, [sold60, sold90], prev, [monday, weeks] (DETERSIVO),
            //   [monday, weeks, days] (every item: the chart month → week → day),
            //   [[ordered, supplier, boxes, pieces, day, booked]] (only with goods on the way)]
            val st = o.optJSONArray("store") ?: JSONArray()
            val info = HashMap<String, StoreInfo>(st.length() * 2)
            for (i in 0 until st.length()) {
                val r = st.optJSONArray(i) ?: continue
                val ean = r.optString(0)
                if (ean.isEmpty()) continue
                info[ean] = StoreInfo(
                    stock = num(r, 1), sold30 = num(r, 2), transitBoxes = num(r, 3), suggestBoxes = num(r, 4)?.toInt(),
                    cost = num(r, 5), price = num(r, 6), promoPrice = num(r, 7),
                    promoEnd = if (r.length() > 8 && !r.isNull(8)) r.optString(8) else "", pack = num(r, 9),
                    lastSaleDays = num(r, 10)?.toInt(), suspect = (num(r, 11) ?: 0.0) > 0,
                    arrivals = r.optJSONArray(12)?.let { a ->
                        (0 until a.length()).mapNotNull { k -> a.optJSONArray(k)?.let { x ->
                            Arrival(x.optInt(0), x.optDouble(1, 0.0), x.optInt(2) == 1, x.optString(3), num(x, 4)) } }
                    }.orEmpty(),
                    months = r.optJSONArray(13)?.let(::doubles),
                    others = r.optJSONArray(14)?.let { a ->
                        (0 until a.length()).mapNotNull { k -> a.optJSONArray(k)?.let { x -> x.optString(0) to x.optDouble(1, 0.0) } }
                    }.orEmpty(),
                    vol = r.optJSONArray(15)?.let { x ->
                        VolItem(num(x, 0), x.optDouble(1, 0.0), x.optInt(2, 2), if (x.isNull(3)) "" else x.optString(3),
                            num(x, 4)?.toInt(), x.optInt(5) == 1, if (x.length() > 6 && !x.isNull(6)) x.optString(6).trim() else "")
                    },
                    sold60 = r.optJSONArray(16)?.let { num(it, 0) }, sold90 = r.optJSONArray(16)?.let { num(it, 1) },
                    prev = r.optJSONArray(17)?.let(::doubles)?.takeIf { it.size == 12 },
                    weeks = r.optJSONArray(18)?.optJSONArray(1)?.let(::doubles)?.takeIf { it.isNotEmpty() },
                    weeksFrom = r.optJSONArray(18)?.optString(0).orEmpty(),
                    salesFrom = r.optJSONArray(19)?.optString(0).orEmpty(),
                    salesWeeks = r.optJSONArray(19)?.optJSONArray(1)?.let(::doubles)?.takeIf { it.isNotEmpty() },
                    salesDays = r.optJSONArray(19)?.optJSONArray(2)?.let(::doubles)?.takeIf { it.isNotEmpty() },
                    coming = r.optJSONArray(20)?.let { a ->
                        (0 until a.length()).mapNotNull { k -> a.optJSONArray(k)?.let { x ->
                            fun s(j: Int) = if (x.isNull(j)) null else x.optString(j).ifEmpty { null }
                            Coming(s(0), s(1).orEmpty(), num(x, 2), num(x, 3), s(4), x.optInt(5) == 1) } }
                    }.orEmpty(),
                )
            }
            val adv = o.optJSONObject("advice")
            val vol = o.optJSONObject("volantino")?.let {
                VolantinoInfo(it.optString("name"), it.optString("start"), it.optString("end"), it.optInt("days"), it.optInt("items"))
            }
            return Catalog(o.optInt("id"), o.optString("week"), o.optString("publishedAt"), map, info, o.optString("imageUrl"),
                imageBackupUrl = if (o.has("imageBackupUrl")) o.optString("imageBackupUrl") else null,
                horizon = adv?.optInt("horizon", 14) ?: 14, dataDate = adv?.optString("dataDate", "") ?: "", volantino = vol,
                phrases = o.optJSONArray("phrases")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
                alt = o.optJSONObject("alt")?.let { a -> a.keys().asSequence().associateWith { a.optString(it) }.filterValues { it.isNotEmpty() } }.orEmpty())
        }
    }
}
