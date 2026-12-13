package it.casate.scanner

/**
 * The back key, one fixed order (2026-12-12, the store: «back closed the app instead of going to the page before»).
 * The first rule that applies wins:
 *   1. the keyboard is up → the system closes it (never reaches the app)
 *   2. a dialog / choice window is open → it closes (Android's Dialog; «busy» windows can't be closed)
 *   3. the item card at the bottom is open → it closes (or goes one step back inside it)
 *   4. a full page (product, booking, transfers…) → the page that opened it, the same as its ← arrow
 *      (every full page must say where: MainActivity.showFull(…, back))
 *   5. a search open on the list → it closes
 *   6. the bottom-bar pages: Acquisti's inner pages (Lista, Da fare, Volantino, Ordini passati) → Acquisti;
 *      Acquisti (DETERSIVI / Altri fornitori), Ordini, Ufficio, Negozi (BMS) → Oggi
 *   7. Oggi → «press back again to exit»; a second press within [ExitGuard.WINDOW_MS] leaves the app
 * Not paired yet (pairing page): back leaves the app.
 */
internal object Back {
    enum class Action { CLOSE_SHEET, PAGE_BACK, LEAVE, FINDER, SEARCH_EXIT, HISTORY_BACK, TO_BUYING, TO_HOME, ASK_EXIT }

    fun resolve(
        tab: MainActivity.Tab,
        sheetOpen: Boolean = false,
        pageBack: Boolean = false,
        paired: Boolean = true,
        finderOpen: Boolean = false,
        searchExit: Boolean = false,
    ): Action = when {
        sheetOpen -> Action.CLOSE_SHEET
        pageBack -> Action.PAGE_BACK
        !paired -> Action.LEAVE
        finderOpen -> Action.FINDER
        tab == MainActivity.Tab.SCAN && searchExit -> Action.SEARCH_EXIT
        tab == MainActivity.Tab.HISTORY -> Action.HISTORY_BACK
        tab == MainActivity.Tab.LIST || tab == MainActivity.Tab.TASKS || tab == MainActivity.Tab.VOLANTINO -> Action.TO_BUYING
        tab != MainActivity.Tab.HOME -> Action.TO_HOME
        else -> Action.ASK_EXIT
    }
}

/** «Premi di nuovo Indietro per uscire»: the app closes only on a second press within WINDOW_MS. */
class ExitGuard(private val now: () -> Long = { System.currentTimeMillis() }) {
    private var first = 0L

    /** true = leave now; false = show the hint and wait for the second press. */
    fun press(): Boolean {
        val t = now()
        if (first > 0 && t - first <= WINDOW_MS) { first = 0; return true }
        first = t
        return false
    }

    companion object { const val WINDOW_MS = 2_000L }
}
