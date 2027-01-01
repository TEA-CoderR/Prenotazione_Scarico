package it.casate.scanner

/**
 * An item that is in no Griglia (2026-12-30): the store says whose it is and how many boxes it wants, the office checks and adds
 * it. It travels as a request to the office (same list, same answers), the supplier is written in its note in plain words: an
 * older program of the office shows it as any other request. Pure Kotlin for the tests.
 */
object Proposals {
    /** grid = to add to the supplier's Griglia; false = the supplier has no list of ours: only a request. */
    data class Tag(val supplier: String, val grid: Boolean)

    private const val ADD = "Da aggiungere in Griglia"
    private const val ASK = "Da ordinare senza Griglia"
    private val NOTE = Regex("^($ADD|$ASK) · fornitore: (.+)$")

    fun note(t: Tag): String = (if (t.grid) ADD else ASK) + " · fornitore: " + t.supplier.trim().take(120)
    fun parse(note: String): Tag? = NOTE.find(note.trim())?.let { Tag(it.groupValues[2].trim(), it.groupValues[1] == ADD) }
    fun of(r: ProductRequest): Tag? = parse(r.note)

    private fun yes(r: ProductRequest) = r.status == "answered" && r.answerKind == "direct"
    fun approved(r: ProductRequest): Boolean = yes(r) && of(r)?.grid == true
    fun refused(r: ProductRequest): Boolean = r.status == "answered" && r.answerKind == "no" && of(r) != null
    /** Approved with boxes: they still have to go in the supplier's list (seen = done, for all the scanners of the store). */
    fun waiting(r: ProductRequest): Boolean = approved(r) && r.seenAt == 0L && (r.boxes ?: 0) > 0

    class Place(val request: ProductRequest, val key: String, val item: SItem)

    /**
     * The approved boxes that can go in a list now: the item is among the supplier's items (the office's program publishes them every
     * morning) and this week's list is not sent yet; otherwise they wait for the next list. Not for ever: [DAYS] days.
     */
    fun toPlace(reqs: List<ProductRequest>, v: SView, done: (String) -> Boolean, now: Long): List<Place> =
        reqs.filter { waiting(it) && now - it.handledAt < DAYS * 86_400_000L }.mapNotNull { r ->
            val e = r.ean.trimStart('0')
            val at = plan(v.plans, of(r)!!.supplier)
            (listOfNotNull(at) + v.plans).firstNotNullOfOrNull { p -> p.item(e)?.let { Place(r, p.key, it) } }?.takeIf { !done(it.key) }
        }
    private const val DAYS = 28L

    /** The supplier of the store's lists that is this one, however it is written («LA BRIANTINA S.P.A.»); null = none. */
    fun plan(plans: List<SPlan>, name: String): SPlan? {
        if (name.isBlank()) return null
        val k = Suppliers.key(name)
        plans.firstOrNull { it.key == name || Suppliers.key(it.name) == k }?.let { return it }
        val same = spellings(plans.map { it.name }, name)
        return plans.filter { it.name.trim() in same }.singleOrNull()
    }

    /** How [names] and [name] write the same supplier ([name] too), or nothing. */
    fun spellings(names: List<String>, name: String): List<String> =
        Suppliers.together(names + name).firstOrNull { name.trim() in it.spellings }?.spellings.orEmpty()

    enum class Proof { SAME, OTHER, NONE }
    /** Does the gestionale say the same supplier? erp = the one it has for the item ("" = none / item not there). */
    fun proof(plans: List<SPlan>, chosen: String, erp: String): Proof = when {
        erp.isBlank() -> Proof.NONE
        Suppliers.key(chosen) == Suppliers.key(erp) -> Proof.SAME
        else -> plan(plans, erp)?.let { if (it.key == plan(plans, chosen)?.key) Proof.SAME else Proof.OTHER } ?: Proof.OTHER
    }
}
