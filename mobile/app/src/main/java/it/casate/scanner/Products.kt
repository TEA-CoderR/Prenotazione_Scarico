package it.casate.scanner

import org.json.JSONObject

/** The «Scheda prodotto» data of any product (GET /api/scanner/product), published by the purchasing program each day. */
data class ProductHit(val ean: String, val code: String, val name: String, val dept: String)
data class StoreQty(val code: Int, val name: String, val qty: Double, val mine: Boolean)
/** One store's sales of a product (2026-12-10, every product): months oldest → [ProductCard.salesMonth], the last 30 days. */
data class StoreSales(val code: Int, val name: String, val months: List<Double>, val d30: Double, val mine: Boolean)
data class ProductCard(val ean: String, val code: String, val name: String, val dept: String, val supplier: String,
                       val price: Double?, val promo: Double?, val promoEnd: String?, val stock: List<StoreQty>, val dataDate: String?,
                       val sales: List<StoreSales> = emptyList(), val salesMonth: String? = null,
                       /** pieces per box published by the office (null = not known) */
                       val pack: Double? = null,
                       /** purchase price per piece (only a manager scanner receives it, 2026-12-18; null = not known) */
                       val cost: Double? = null)

object Products {
    private fun dbl(o: JSONObject, k: String): Double? = if (o.isNull(k) || !o.has(k)) null else o.optDouble(k).takeIf { !it.isNaN() }
    fun parse(o: JSONObject): ProductCard {
        val a = o.optJSONArray("stock")
        val st = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
            StoreQty(it.optInt("code"), it.optString("name"), it.optDouble("qty", 0.0), it.optBoolean("mine"))
        }
        val sa = o.optJSONArray("sales")
        val sales = (0 until (sa?.length() ?: 0)).mapNotNull { sa!!.optJSONObject(it) }.map { x ->
            val m = x.optJSONArray("months")
            StoreSales(x.optInt("code"), x.optString("name"), (0 until (m?.length() ?: 0)).map { m!!.optDouble(it, 0.0) },
                x.optDouble("d30", 0.0), x.optBoolean("mine"))
        }
        return ProductCard(o.optString("ean"), o.optString("code"), o.optString("name"), o.optString("dept"), o.optString("supplier"),
            dbl(o, "price"), dbl(o, "promo"), o.optString("promoEnd").ifEmpty { null }, st, o.optString("dataDate").ifEmpty { null },
            sales, if (o.isNull("salesMonth")) null else o.optString("salesMonth").ifEmpty { null },
            dbl(o, "pack")?.takeIf { it > 0 }, dbl(o, "cost")?.takeIf { it > 0 })
    }

    /**
     * This store's numbers for the «Vendite» page from the published sales of any product (not DETERSIVI): the last 12
     * months, the 12 before, the last 30 days, the stock of every store. Months are moved so the last one is [now]'s
     * month (data a month or two old: the newest months count 0); null = this store sold nothing / data too old.
     */
    fun storeInfo(card: ProductCard, now: java.time.YearMonth = java.time.YearMonth.now()): StoreInfo? {
        val mine = card.sales.firstOrNull { it.mine } ?: return null
        val last = runCatching { java.time.YearMonth.parse(card.salesMonth) }.getOrNull() ?: return null
        val gap = java.time.temporal.ChronoUnit.MONTHS.between(last, now).toInt()
        if (gap < 0 || gap > 2 || mine.months.isEmpty()) return null
        val all = mine.months + List(gap) { 0.0 }
        val months = all.takeLast(12).let { List(12 - it.size) { 0.0 } + it }
        val prev = all.dropLast(12).takeLast(12).takeIf { it.size == 12 && it.any { v -> v != 0.0 } }
        return StoreInfo(
            stock = card.stock.firstOrNull { it.mine }?.qty,
            sold30 = if (gap == 0) mine.d30 else null,
            months = months,
            prev = prev,
            others = card.stock.filter { !it.mine }.map { it.name to it.qty },
        )
    }

    /** Enough to count it: this store's stock in the system (and the pack); null = not published for this store. */
    fun stockInfo(card: ProductCard): StoreInfo? =
        (storeInfo(card) ?: StoreInfo(stock = card.stock.firstOrNull { it.mine }?.qty)).takeIf { it.stock != null }?.copy(pack = card.pack)
}

/** The company form and what follows it («S.R.L.», «S.A.S. DI …», «SOCIETA' …», «A SOCIO UNICO», «& C.»). */
private val LEGAL = Regex("[\\s,]+(?:(?:S\\.A\\.R\\.L|S\\.C\\.A\\.R\\.L|S\\.R\\.L\\.S|S\\.R\\.L|S\\.R\\.I|S\\.RL|S\\.R\\.|S\\.P\\.A|S\\.N\\.C|S\\.A\\.S|S\\.R\\.O|S\\.L\\.U|S\\.A|S\\.L)\\.?" +
    "|(?:SRLS|SRL|SPA|SNC|SAS|SARL|SCARL|SLU|SL|SA|SOC\\.?\\s?COOP|SOCIETA'|SOCIETÀ|LIMITED|LTD|BV|GMBH|INC|UNIPERSONALE|A SOCIO UNICO|CON SOCIO UNICO|CON UNICO SOCIO)(?![A-Z0-9'])" +
    "|&\\s*C\\b|E\\s+C\\.|-\\s).*$")

/**
 * The supplier as the store knows it: the ERP name without the company form and the owners (2026-12-19, the store:
 * «SACAR DISTRIBUZIONE S.A.S.DI CARDUCCI DANIELE, ANDREA & C.» showed half on the product card) → «SACAR DISTRIBUZIONE».
 * «… DI <owner>» goes only from a long name: «PUNTO DI PARTENZA», «CERERIA DI GIORGIO» stay whole.
 */
fun shortSupplier(name: String): String {
    val n = name.trim().replace(Regex("\\s+"), " ")
    var s = n.substring(0, n.length - (LEGAL.find(n.uppercase())?.value?.length ?: 0)).trimEnd(',', '-', '.', ' ')
    if (s.length > 24) {
        val k = s.uppercase().indexOf(" DI ")
        if (k >= 3) s = s.substring(0, k).trimEnd(',', '-', '.', ' ')
    }
    return if (s.length >= 3) s else n
}
