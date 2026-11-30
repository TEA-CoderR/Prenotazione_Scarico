package it.casate.scanner

/**
 * «Ordini passati»: the store's past DETERSIVO lists and what the purchasing office did with each item —
 * ordered (from which wholesaler, how many pieces), reduced, ordered as a substitute, not ordered and why.
 * Built from the list's feedback: the boxes decided when the office checked the list, then the result of the
 * comparison of the wholesalers (status · supplier · why · pieces · substitute). Pure Kotlin (unit-tested).
 */
object History {
    /** What happened to one item, in the order the page shows them (most important for the store first). */
    enum class Outcome { NOT, SUB, LESS, OK, WAIT }

    enum class Filter(val label: String) { ALL("Tutti"), OK("Ordinati"), SUB("Sostituiti"), NOT("Non ordinati") }

    data class Item(
        val ean: String,
        val name: String,
        val asked: Int,
        /** boxes ordered (null = the office has not decided yet) */
        val got: Int?,
        val outcome: Outcome,
        /** one line in plain Italian: «Ordinato da MELONI · 12 pz», «Nessun grossista lo aveva questa settimana»… */
        val detail: String,
        val supplier: String,
        /** the item really ordered, when it is not the one in the list */
        val instead: String,
    )

    data class Week(val list: ListState, val items: List<Item>) {
        val ordered get() = items.count { it.outcome == Outcome.OK || it.outcome == Outcome.LESS }
        val reduced get() = items.count { it.outcome == Outcome.LESS }
        val substituted get() = items.count { it.outcome == Outcome.SUB }
        val notOrdered get() = items.count { it.outcome == Outcome.NOT }
        val waiting get() = items.count { it.outcome == Outcome.WAIT }
        /** the wholesalers were compared: the order is really placed */
        val placed get() = (list.feedback?.orderedAt ?: 0L) > 0
        /** wholesaler → items, most items first */
        val suppliers: List<Pair<String, Int>>
            get() = items.filter { it.supplier.isNotEmpty() }
                .flatMap { i -> i.supplier.split(" · ").map { it.trim() }.filter { it.isNotEmpty() } }
                .groupingBy { it }.eachCount().entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key to it.value }

        /** Only the items ordered from this wholesaler (null = all of them). */
        fun of(supplier: String?): List<Item> =
            if (supplier == null) items else items.filter { i -> i.supplier.split(" · ").any { it.trim() == supplier } }

        fun count(f: Filter, supplier: String? = null) = page(f, supplier).size

        fun page(f: Filter, supplier: String? = null): List<Item> {
            val all = of(supplier)
            return when (f) {
                Filter.ALL -> all
                Filter.OK -> all.filter { it.outcome == Outcome.OK || it.outcome == Outcome.LESS }
                Filter.SUB -> all.filter { it.outcome == Outcome.SUB }
                Filter.NOT -> all.filter { it.outcome == Outcome.NOT }
            }
        }

        /** «Ordinato» · «Deciso dall'ufficio» · «In lavorazione» · «Inviata» · «Non inviata» */
        val state: String
            get() = when {
                placed -> "Ordinato"
                list.feedback != null -> "Deciso dall'ufficio"
                list.receivedAt > 0 -> "In lavorazione"
                list.submittedAt > 0 -> "Inviata"
                else -> "Non inviata"
            }
    }

    private fun pcs(v: Double?): String {
        v ?: return ""
        val s = if (v == Math.floor(v)) v.toLong().toString() else String.format(java.util.Locale.ITALY, "%.1f", v)
        return "$s pz"
    }

    private fun key(e: String) = e.trimStart('0')

    fun item(l: Line, f: Feedback?): Item {
        val k = key(l.ean)
        val e = f?.boxes?.keys?.firstOrNull { key(it) == k }
        val got = e?.let { f.boxes[it] }
        val note = e?.let { f.notes[it] }.orEmpty()
        val r = e?.let { f.results[it] }
        val supplier = if (r?.status == "ordered") r.supplier else ""
        val instead = r?.subName?.ifEmpty { r.subEan }.orEmpty()
        val from = listOf(if (supplier.isNotEmpty()) "da $supplier" else "", pcs(r?.pieces?.takeIf { it > 0 })).filter { it.isNotEmpty() }
        val (o, d) = when {
            f == null || got == null -> Outcome.WAIT to "In attesa dell'ufficio acquisti"
            got <= 0 || r?.status == "skipped" -> Outcome.NOT to note.ifEmpty { "Non ordinato dall'ufficio acquisti" }
            r?.status == "missing" -> Outcome.NOT to r.why.ifEmpty { "Nessun grossista lo aveva questa settimana" }
            r?.status == "transfer" -> Outcome.OK to r.why.ifEmpty { "Arriva da un altro negozio" }
            instead.isNotEmpty() -> Outcome.SUB to ("Al suo posto: $instead" + (if (from.isEmpty()) "" else " · " + from.joinToString(" · ")))
            l.kind == "sub" -> Outcome.SUB to ("Al posto di " + (l.origName ?: l.origEan ?: "") +
                (if (from.isEmpty()) "" else " · " + from.joinToString(" · ")))
            got < l.boxes -> Outcome.LESS to note.ifEmpty { "Ridotto da ${l.boxes} a $got" }
            else -> Outcome.OK to (if (from.isEmpty()) note.ifEmpty { "Ordinato" } else "Ordinato " + from.joinToString(" · "))
        }
        return Item(l.ean, l.name, l.boxes, got, o, d, supplier, instead)
    }

    /** One past list → its items, most important first (not ordered, substituted, reduced, ordered), then by name. */
    fun week(list: ListState): Week {
        val items = list.lines.filter { it.boxes > 0 && it.kind != "remind" }.map { item(it, list.feedback) }
            .sortedWith(compareBy({ it.outcome.ordinal }, { it.name.lowercase() }))
        return Week(list, items)
    }

    /** The view to open: «Non ordinati» when there are some (what the store wants to know first), else all. */
    fun firstFilter(w: Week) = if (w.notOrdered > 0) Filter.NOT else Filter.ALL
}
