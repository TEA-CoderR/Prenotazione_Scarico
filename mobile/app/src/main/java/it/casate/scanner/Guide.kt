package it.casate.scanner

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * «Novità e guida»: after an update the store sees, once, what changed and how to use it — a picture of the real
 * screen with numbered markers (drawn by mobile/guide/screens.py) and one short line per number.
 * Always reachable again from the menu («Novità e guida»).
 * New release: add a Release at the top of RELEASES (new id) → every scanner shows it once after updating.
 */
object Guide {
    data class Page(val image: String, val title: String, val points: List<String>)
    /** bms = only for the scanners of the BMS warehouse (their own app); the others only for the stores. */
    data class Release(val id: String, val title: String, val pages: List<Page>, val bms: Boolean = false, val manager: Boolean = false,
                       /** Only where «Ordini e arrivi» is on (ORDERS_LIVE). */ val orders: Boolean = false)

    // 2026-12-19: shown to stores (Colli), BMS and manager scanners (all three)
    private val COLLI = Page("guide_newtr_colli", "Trasferimenti a colli", listOf(
        "«Pezzi | Colli»: scegli se contare a pezzi o a colli (anche toccando «COLLO» in alto). Lo scanner se lo ricorda per i prossimi articoli.",
        "A colli: + e − aggiungono o tolgono un collo intero; toccando il numero scrivi i colli.",
        "Sotto il negozio vedi i pezzi che fanno («= 24 pz»): si salvano sempre i pezzi. Torna a «Pezzi» per aggiungere qualche pezzo sciolto.",
        "Solo per gli articoli con il collo scritto nel gestionale."))
    private val BMS_TRANSFERS = Page("guide_bms_transfers", "Trasferimenti dal BMS", listOf(
        "Su Oggi: «Trasferimenti dal BMS».",
        "«Nuovo trasferimento»: leggi gli articoli e dividili tra i cinque negozi, come nei negozi. «Registra» e l'ufficio fa la lista per ITO e il DDT.",
        "Qui trovi anche i trasferimenti dal BMS decisi dall'ufficio, da preparare."))
    private val BMS_SEARCH = Page("guide_bms_search", "Cerca nell'ordine", listOf(
        "Sotto ogni articolo i cinque negozi, sempre allo stesso posto (FO MA FI SM SC); verde ✓ = già messo.",
        "Il codice non si legge? Tocca la lente in basso a destra e scrivi le ultime cifre del codice (es. 7350). «ABC» per cercare per nome.",
        "In cima gli articoli il cui codice finisce così, con le cifre evidenziate. Se ne resta uno, «Cerca» apre subito dove metterlo."))

    // 2026-12-19: the supplier next to the department, pages that fit a shorter screen (stores and manager scanners)
    private val SCREEN = Page("guide_product_supplier", "Tutto in una schermata", listOf(
        "Il FORNITORE ora è in blu accanto al reparto, sopra il nome, senza «S.R.L.», «S.P.A.»…: si legge tutto.",
        "Sugli scanner con lo schermo più piccolo la scheda di un articolo (DETERSIVI, Scheda prodotto, Nuovo trasferimento) si rimpicciolisce un po' per stare tutta nello schermo: non serve più scorrere."))

    // 2026-12-23: a label that does not read — for stores, BMS and manager scanners
    private val NEWTR_SEARCH = Page("guide_newtr_search", "Cerca senza scansionare", listOf(
        "Il codice a barre non si legge? In «Nuovo trasferimento» tocca la lente in basso a destra.",
        "Scrivi il nome o le ultime cifre del codice, poi tocca l'articolo.",
        "Si apre come dopo una lettura: scegli quanti pezzi dare a ogni negozio. Il tasto giallo funziona sempre."))

    // 2026-12-27: goods sent to the BMS warehouse to be kept there (stores and manager scanners)
    private val NEWTR_BMS = Page("guide_newtr_bms", "Manda merce al BMS", listOf(
        "In «Nuovo trasferimento», sotto i negozi c'è il BMS: scegli quanti pezzi (o colli) mandare in magazzino.",
        "«Registra» crea anche il trasferimento per il BMS. La lista per ITO e il DDT si fanno come per i negozi."))

    // 2026-12-29: Oggi with four tiles, booking and receiving redone (stores; the TEST app for now)
    private val ORDERS_PAGES = listOf(
        Page("guide_ord_oggi", "Prenota scarico e Merce arrivata", listOf(
            "Il fornitore telefona per scaricare? «Prenota scarico»: scegli chi sta chiamando.",
            "La merce è arrivata? «Merce arrivata»: scegli l'ordine e registralo.")),
        Page("guide_ord_prenota", "Scegli il giorno", listOf(
            "Sotto ogni giorno i posti liberi: tocca quello che va bene.",
            "«Prenota»: poi leggi al fornitore il giorno e il codice.")),
        Page("guide_ord_arrivo", "Registra l'arrivo", listOf(
            "Fotografa la bolla (DDT o fattura) e scrivi il numero.",
            "È arrivato tutto, manca qualcosa o la merce è respinta?",
            "Conta i colli e i bancali.",
            "Scegli chi ha ricevuto e conferma.")))

    // 2026-12-29 (test app only, with the order pages): the suppliers the store orders from itself
    private val SUPPLIER_PAGES = listOf(
        Page("guide_sup_giorno", "Fornitori settimanali", listOf(
            "In «Acquisti»: i fornitori da ordinare oggi, quelli rimasti dai giorni prima e quelli già inviati.",
            "«Cambia giorno» per gli altri giorni o per vederli tutti.")),
        Page("guide_sup_lista", "Controlla e invia", listOf(
            "In «Lista» c'è solo quello che aggiungi tu. − e + cambiano i colli; a 0 l'articolo è fuori dalla lista.",
            "Manca qualcosa? Scansiona l'articolo o cercalo.",
            "«Invia»: parte tutta la lista. Sotto il minimo del fornitore non si può inviare: la lista resta salvata.")),
        Page("guide_sup_contare", "Da contare", listOf(
            "La giacenza non torna? Metti l'articolo qui e contalo quando vuoi: non blocca l'ordine.",
            "La lista è la stessa su tutti gli scanner del negozio.")))

    // 2026-12-30: suggested = ticked, new items, an item in no Griglia
    private val PROPOSAL = Page("guide_sup_proposta", "Articolo non in Griglia", listOf(
        "Scansioni un articolo che nessuna lista ha? Scegli di quale fornitore è, quanti colli ti servono e «Proponi».",
        "Se il gestionale non conosce il fornitore, fotografa l'etichetta.",
        "L'ufficio controlla: se va bene, i colli vanno da soli nella lista di quel fornitore."))
    private val NEWS = Page("guide_sup_novita", "Le novità", listOf(
        "In «Tutti», in alto: gli articoli nuovi che non hai ancora venduto. Il sistema non li consiglia: scegli tu se provarli.",
        "Premi + e un collo va in lista."))

    // 2026-12-31 (test app only, with the order pages): the paper week planner of the stores
    private val WEEK = Page("guide_ord_settimana", "La settimana", listOf(
        "In «Merce arrivata», il calendario accanto alla ricerca: chi arriva ogni giorno, chi è già arrivato. Lo scanner ricorda la vista che usi.",
        "Ogni giorno chi ha prenotato, con i bancali. Chi non ha ancora un giorno è in fondo, in «Da prenotare».",
        "In rosso in alto chi era prenotato e non è arrivato. Tocca un fornitore per registrare l'arrivo."))

    private val LOGO = Page("guide_sup_logo", "Di quale fornitore è", listOf(
        "Scansioni un articolo dei fornitori settimanali: il logo è in basso a destra, sulla scheda dell'articolo. Senza logo c'è il nome.",
        "Anche in «Scheda prodotto» il logo è in alto a destra."))

    // 2026-12-31, after two days in the stores: − n + on every row, the name, the camera
    private val STEPS = Page("guide_sup_lista", "− e + su ogni riga", listOf(
        "«Altri fornitori» ora si chiama «Fornitori settimanali».",
        "Ogni articolo ha − e +: il primo + mette i colli consigliati, poi uno alla volta. A 0 è fuori dalla lista.",
        "Sotto trovi quanti pezzi ha un collo e quanti ne ordini in tutto. Tocca il numero per scriverlo."))
    private val CAMERA = Page("guide_ord_arrivo", "Merce arrivata: subito la foto", listOf(
        "Scegli l'ordine e si apre la fotocamera: fotografa la bolla.",
        "Se la chiudi, la foto la fai quando vuoi con «Fotografa la bolla»."))

    // 2026-12-31: no week numbers under the bars
    private val SALES_DATES = Page("guide_sales_dates", "Vendite: le date si leggono", listOf(
        "«Sett.»: in alto trovi le date della settimana in blu e quanti pezzi hai venduto.",
        "Tocca una settimana: si apre sui suoi giorni, con il giorno e la data (lun 30, mar 1…).",
        "«Mese»: ogni mese ha il suo nome (gen, feb, mar…)."))

    private val SUGGESTED = Page("guide_sup_consigliati", "I consigliati li aggiungi tu", listOf(
        "«Consigliati»: quello che propone il sistema. «Aggiungi» mette l'articolo in lista; il pulsante in basso li aggiunge tutti insieme.",
        "«Da decidere»: giacenza sotto zero, fermi da più di 30 giorni o scorta per più di 2 mesi. Li aggiungi solo uno per uno.",
        "«Lista»: solo gli articoli che hai aggiunto. Si invia da qui."))
    private val STRIP = Page("guide_altra_lista_giallo", "Articolo di un'altra lista", listOf(
        "Striscia gialla in alto: l'articolo è di un altro fornitore. C'è scritto di chi è e in quale lista lo aggiungi.",
        "Quando l'hai aggiunto torni dov'eri, anche tra un fornitore settimanale e l'altro.",
        "Se l'articolo è già in lista, lo vedi appena lo scansioni."))
    private val SALES_YEAR = Page("guide_vendite_anno", "Vendite: l'anno da gennaio", listOf(
        "«Mese»: blu quest'anno, da gennaio a dicembre; grigio lo stesso mese dell'anno scorso.",
        "«Sett.»: sotto ogni colonna ci sono i giorni e il mese della settimana, per esempio 14–20 dic."))

    // 2027-01-01: «Arrivi e vendite» redone
    private val PICS = Page("guide_icone", "Icone nuove", listOf(
        "Ogni sezione ha la sua icona: la stessa nella Home, in Acquisti e nelle righe delle liste.",
        "La pagina «Oggi» ora si chiama «Home»."))
    private val OTHER_LIST = Page("guide_altra_lista", "Ogni articolo nella sua lista", listOf(
        "Scansiona qualsiasi articolo, in DETERSIVI o in Fornitori settimanali: in alto vedi in quale lista va.",
        "Il pulsante lo aggiunge a quella lista. In basso compare un messaggio per qualche secondo.",
        "Poi torni dov'eri. Se c'è scritto «Lo ordina l'ufficio» non devi fare niente; «Fuori assortimento» = non si riordina più."))
    private val WORDS = Page("guide_cerca_parole", "Cerca: le parole già usate", listOf(
        "Tocca una parola per cercarla di nuovo. «Cancella» le toglie tutte.",
        "Qui sotto gli articoli che hai aperto."))
    private val ARRIVI = Page("guide_arrivi", "Arrivi e vendite", listOf(
        "Sulla scheda di un articolo tocca «Arrivi e vendite».",
        "«In arrivo»: che giorno arriva e quanti pezzi. Verde = scarico prenotato, grigio = solo previsto.",
        "«Arrivi»: ogni quanto arriva e quanti pezzi hai venduto dopo ogni arrivo.",
        "In basso i pezzi che hanno il BMS e gli altri negozi."))

    // 2027-01-02 (test app only): the same week where the store books
    private val BOOK_WEEK = Page("guide_ord_prenota_settimana", "Prenota scarico: la settimana", listOf(
        "Il calendario accanto alla ricerca: chi è già prenotato ogni giorno e, sotto la data, i posti liberi. Lo scanner ricorda la vista che usi.",
        "«+ Aggiungi uno scarico» (o «+», se quel giorno c'è già qualcuno): scegli il fornitore, scrivi colli e bancali, «Prenota». Non c'è? «+ Nuovo».",
        "In grigio chi viene per l'altro negozio: i posti sono gli stessi."))

    // 2027-01-02 (test app only): the results of the search
    private val RESULTS = Page("guide_cerca_risultati", "Cerca cosa ordinare", listOf(
        "Scrivi una parola nella ricerca di Home: gli articoli sono divisi per categoria. «Aggiungi» li mette nella lista giusta.",
        "L'angolo blu «NOVITÀ»: il tuo negozio non l'ha mai avuto. Tocca la foto per vederla grande.",
        "«Da chiedere»: i grossisti li hanno, noi non ancora. Tocca «Chiedi» e l'ufficio ti risponde."))

    // 2027-01-02 (test app only): the minimum of each supplier, ordering together through BMS
    private val TOGETHER = Page("guide_sup_bms", "Il minimo e gli ordini tramite BMS", listOf(
        "Ogni fornitore: quanto hai in lista / il minimo, e quanto manca. «€226 ordinabili»: i consigliati bastano per il minimo. Con «raggiunto» invii.",
        "«Tramite BMS»: da solo il tuo negozio non arriva al minimo, si ordina insieme ad altri negozi. Il tuo minimo è più basso.",
        "Arrivato lì, «Invia» ti chiede: subito tramite BMS, o continui per la consegna diretta."))

    // 2027-01-03: the first update of the stores with everything the TEST app had since 2026-12-29. Every scanner only shows
    // the newest release by itself, so this one has the pages a store needs to start working; the rest stays in the menu.
    private val LAUNCH = ORDERS_PAGES + listOf(BOOK_WEEK, WEEK, SUPPLIER_PAGES[0].copy(image = "guide_sup_bms"), SUGGESTED,
        Page("guide_sup_lista", "Controlla e invia", listOf(
            "In «Lista»: − e + cambiano i colli, a 0 l'articolo è fuori. Tocca il numero per scriverlo.",
            "Manca qualcosa? Scansiona l'articolo o cercalo.",
            "«Invia»: parte tutta la lista. Sotto il minimo non si può inviare: la lista resta salvata.")),
        TOGETHER, SUPPLIER_PAGES[2], STRIP, RESULTS)

    val RELEASES = listOf(
        Release("2027-01-03-nuova-app", "La nuova app", LAUNCH, orders = true),
        Release("2027-01-03-gestione-nuova-app", "La nuova app", LAUNCH, manager = true),
        Release("2027-01-02-bms", "Ordinare insieme, tramite BMS", listOf(TOGETHER), orders = true),
        Release("2027-01-02-cerca", "Cerca cosa ordinare", listOf(RESULTS, BOOK_WEEK), orders = true),
        Release("2027-01-02-settimana", "La settimana", listOf(BOOK_WEEK, WEEK), orders = true),
        Release("2027-01-01-consigliati", "Consigliati e lista", listOf(SUGGESTED), orders = true),
        Release("2027-01-01-striscia", "Articolo di un'altra lista", listOf(STRIP), orders = true),
        Release("2027-01-01-vendite-anno", "Vendite: l'anno da gennaio", listOf(SALES_YEAR)),
        Release("2027-01-01-icone", "Icone nuove", listOf(PICS), orders = true),
        Release("2027-01-01-liste", "Scansiona e aggiungi", listOf(OTHER_LIST, WORDS), orders = true),
        Release("2027-01-01-arrivi", "Arrivi e vendite", listOf(ARRIVI)),
        Release("2026-12-31-vendite-date", "Vendite: date più chiare", listOf(SALES_DATES)),
        Release("2026-12-31-settimanali", "Fornitori settimanali", listOf(STEPS, CAMERA), orders = true),
        Release("2026-12-31-logo", "Il logo del fornitore", listOf(LOGO), orders = true),
        Release("2026-12-31-settimana", "Merce arrivata: la settimana", listOf(WEEK), orders = true),
        Release("2026-12-30-fornitori-proposte", "Fornitori settimanali: più veloce", listOf(NEWS, PROPOSAL), orders = true),
        Release("2026-12-29-fornitori", "Fornitori settimanali", SUPPLIER_PAGES, orders = true),
        Release("2026-12-29-ordini", "Ordini e arrivi", ORDERS_PAGES, orders = true),
        Release("2026-12-27-trasf-bms", "Trasferimenti: anche al BMS", listOf(NEWTR_BMS)),
        Release("2026-12-27-gestione-trasf-bms", "Trasferimenti: anche al BMS", listOf(NEWTR_BMS), manager = true),
        Release("2026-12-23-cerca-trasf", "Trasferimenti: cerca un articolo", listOf(NEWTR_SEARCH)),
        Release("2026-12-23-bms-cerca-trasf", "Trasferimenti: cerca un articolo", listOf(NEWTR_SEARCH), bms = true),
        Release("2026-12-23-gestione-cerca-trasf", "Trasferimenti: cerca un articolo", listOf(NEWTR_SEARCH), manager = true),
        // «a colli» went out first (#87): this one only says what is new now (2026-12-19)
        Release("2026-12-19-schermo", "Tutto in una schermata", listOf(SCREEN)),
        Release("2026-12-19-gestione-schermo", "Tutto in una schermata", listOf(SCREEN), manager = true),
        Release("2026-12-19-colli", "Trasferimenti a colli", listOf(
            COLLI,
        )),
        Release("2026-12-19-bms-trasferimenti", "BMS: trasferimenti e ricerca", listOf(
            BMS_TRANSFERS,
            BMS_SEARCH,
            COLLI,
        ), bms = true),
        Release("2026-12-19-gestione-bms", "BMS: trasferimenti, ricerca, colli", listOf(
            BMS_TRANSFERS,
            BMS_SEARCH,
            COLLI,
        ), manager = true),
        Release("2026-12-18-arrivati", "Trasferimenti: niente più «Ricevi»", listOf(
            Page("guide_transfers_arrived", "Arrivati con il DDT", listOf(
                "In arrivo: il negozio che manda l'ha preparato, il DDT non c'è ancora.",
                "Con il DDT il trasferimento è chiuso: il gestionale ha già caricato la merce nel tuo negozio. Non serve toccare niente.",
                "Manca qualcosa o è rotto? «Segnala», entro 7 giorni dal DDT.")),
            Page("guide_transfer_report", "Segnalare una differenza", listOf(
                "Tocca (o leggi con il tasto giallo) l'articolo che manca o è rotto e scrivi quanti ne sono arrivati.",
                "«Segnala»: l'ufficio acquisti vede la differenza e sistema il gestionale.")),
        )),
        Release("2026-12-17-fuori-assortimento", "Articoli fuori assortimento", listOf(
            Page("guide_out", "Fuori assortimento", listOf(
                "Grigio «Fuori assortimento»: l'articolo non è più nella Griglia DETERSIVI e nessun fornitore diretto lo vende. Non si riordina, nemmeno come urgenza.",
                "Se ne hai ancora: vendi quelli che hai. Sotto vedi l'ultimo acquisto e l'ultima vendita.",
                "Rosso «Togli il cartellino dallo scaffale»: è finito. Togli il cartellino e libera il posto per gli articoli in Griglia.",
                "Se i clienti lo chiedono: «Chiedi di riprenderlo» e l'ufficio ti risponde sullo scanner. Se era già in lista, lo trovi in «Da controllare».")),
        )),
        Release("2026-12-18-acquisto", "Scheda prodotto: fornitore e prezzo d'acquisto", listOf(
            Page("guide_product_cost", "Fornitore e prezzo d'acquisto", listOf(
                "Leggi un articolo da Oggi (o da Ordini, Ufficio…): in blu, accanto al reparto, c'è il FORNITORE dell'articolo.",
                "ACQUISTO (in viola, sotto il codice a barre): il prezzo d'acquisto di un pezzo, come nel gestionale. Lo vedono solo gli scanner di gestione, mai quelli dei negozi.")),
        ), manager = true),
        Release("2026-12-18-fornitore", "Scheda prodotto: il fornitore", listOf(
            Page("guide_product_supplier", "Il fornitore dell'articolo", listOf(
                "Leggi un articolo da Oggi (o da Ordini, Ufficio…): in blu, accanto al reparto, c'è il FORNITORE dell'articolo.")),
        )),
        Release("2026-12-12-gestione", "Scanner di gestione", listOf(
            Page("guide_manager_choose", "In quale negozio sei?", listOf(
                "Questo è uno scanner di gestione: lavora per il negozio che scegli (o per il magazzino BMS).",
                "Ogni riga dice cosa c'è da fare in quel negozio. Tocca il negozio dove sei.",
                "Quello che fai (lista, trasferimenti, richieste, BMS) conta per quel negozio, a nome tuo.")),
            Page("guide_manager_oggi", "Il negozio si cambia in Oggi", listOf(
                "In Oggi il nome del negozio ha ▾: toccalo per cambiare negozio. Sotto c'è «Gestione · il tuo nome».",
                "Si cambia negozio solo da Oggi (o dal menu: «Cambia negozio»): le altre pagine restano come sempre.",
                "Prima di inviare una lista l'app ripete il nome del negozio.")),
            Page("guide_manager_switch", "Cambiare negozio", listOf(
                "Scegli il negozio: lista, trasferimenti e richieste passano a quel negozio.",
                "Se hai modifiche non inviate puoi inviarle prima o tenerle: restano sotto quel negozio e le ritrovi quando torni.",
                "Il giorno dopo l'app chiede «Sei ancora a …?»: così non lavori per il negozio sbagliato.")),
        ), manager = true),
        Release("2026-12-12-vendite-zoom", "Vendite: mese, settimana, giorno", listOf(
            Page("guide_sales_zoom", "Mese → settimana → giorno", listOf(
                "Tocca un mese: il grafico si apre sulle sue settimane (sotto di loro un fondo azzurro). Tocca una settimana: i suoi 7 giorni.",
                "Per tornare indietro tocca in alto «Mese», «Sett.» o «Giorno»: vai subito lì. Il tasto Indietro e la X chiudono la scheda come sempre.",
                "Settimane e giorni: scorri il grafico di lato per vedere quelli prima (i giorni una settimana alla volta, solo le ultime 13 settimane). " +
                    "Il mese ha anche l'anno prima (grigio); settimane e giorni solo quest'anno. DETERSIVI si apre sulle settimane.")),
        )),
        Release("2026-12-13-miei-trasf", "I miei trasferimenti", listOf(
            Page("guide_newtr_continue", "Ognuno il suo trasferimento", listOf(
                "«Nuovo trasferimento»: scrivi chi lo fa e, se vuoi, un nome. È tuo: gli altri scanner non ci aggiungono niente e non lo possono buttare via.",
                "Sotto vedi quelli in corso del negozio, con il nome di chi li fa. Per aiutare un collega: tocca il suo e «Lavora insieme».",
                "«I miei trasferimenti»: tutto quello registrato negli ultimi 30 giorni, negozio per negozio: Da fare DDT, Partito, Ricevuto. " +
                    "Rosso «Lista da riscaricare»: è cambiato dopo che hai scaricato la lista per ITO.")),
            Page("guide_newtr_edit", "Modificare un trasferimento", listOf(
                "In «I miei trasferimenti» tocca un trasferimento e «Modifica»: si apre con gli stessi articoli, cambi i pezzi o ne aggiungi.",
                "Finché non tocchi «Aggiorna» vale quello registrato (liste, DDT). «Lascia perdere la modifica»: non cambia niente.",
                "Quando un negozio ha già la merce o il DDT non si può più modificare: registralo come trasferimento nuovo.",
                "Senza Wi-Fi i pezzi restano sullo scanner e partono da soli appena c'è la connessione.")),
        )),
        Release("2026-12-12-nuovo-trasf", "Nuovo trasferimento", listOf(
            Page("guide_newtr_main", "Fai tu un trasferimento", listOf(
                "In Trasferimenti: «Nuovo trasferimento». Ogni negozio che riceve ha il suo colore, in alto quanti pezzi gli vanno.",
                "Leggi gli articoli con il tasto giallo: l'ultimo letto è in cima, con il codice a barre; vedi a chi va cosa e quanto resta qui.",
                "Finito: «Registra» e chi ha preparato. Si crea un trasferimento per ogni negozio, già pronto: l'ufficio fa la lista per ITO e il DDT.")),
            Page("guide_newtr_alloc", "Dividi tra i negozi", listOf(
                "In alto quanto resta in questo negozio: cambia mentre dividi.",
                "Per ogni negozio la sua giacenza e le vendite degli ultimi 30 giorni; con − e + (o toccando il numero) scegli quanti pezzi.",
                "Ogni numero si salva da solo, non serve un pulsante. Leggi subito il prossimo articolo: si apre lui, anche il terzo, il quarto…",
                "Collo: quanti pezzi ci sono in una confezione (— = non scritto nel gestionale); sotto ogni negozio vedi quanti colli gli dai.")),
        )),
        Release("2026-12-12-bms", "Distribuzione BMS", listOf(
            Page("guide_bms_oggi", "Gli ordini da distribuire", listOf(
                "Qui ci sono gli ordini arrivati in BMS che l'ufficio ha già controllato e mandato allo scanner.",
                "Ogni ordine mostra quanti pezzi sono già nei negozi. «Pronti per DDT»: i negozi completi.",
                "In basso: Oggi · Scansiona · Negozi.")),
            Page("guide_bms_scan", "Scansiona un articolo", listOf(
                "Premi il tasto giallo su un articolo: si apre dove va, un riquadro per negozio con i pezzi (e i colli).",
                "Metti i pezzi al posto del negozio e tocca il riquadro: diventa verde. «Messo tutto» segna tutti i negozi insieme.",
                "Se i pezzi non sono quelli previsti: «Quantità diversa», cambia i numeri e salva. Vale subito, non serve rifarlo in ufficio. " +
                    "Per una domanda: «Chiedi all'ufficio».")),
            Page("guide_bms_store", "Pronto per il DDT", listOf(
                "In «Negozi» tocca un negozio: tutti i suoi articoli, con la spunta verde quelli già messi. Toccane uno per segnarlo o toglierlo.",
                "Quando sono tutti a posto: «Pronto · fai il DDT» e chi ha preparato.",
                "L'ufficio lo vede subito, prepara la lista per ITO e fa il DDT.")),
        ), bms = true),
        Release("2026-12-12-vendite", "Vendite alla settimana", listOf(
            Page("guide_sales_weeks", "Vendite alla settimana", listOf(
                "DETERSIVI si ordina una volta alla settimana: nella scheda dell'articolo le vendite sono settimana per settimana. " +
                    "Sotto ogni barra il numero della settimana (come «sett.» in alto); la barra blu è questa settimana, non ancora finita.",
                "Scorri il grafico verso destra per vedere le settimane prima (fino a sei mesi).",
                "Gli altri fornitori restano mese per mese: grigio = un anno prima, blu = quest'anno, ognuno con il suo numero sopra la sua barra.")),
        )),
        Release("2026-12-11", "Nuovo aspetto", listOf(
            Page("guide_new_oggi", "Quattro voci in basso", listOf(
                "In basso: Oggi · Acquisti · Scansiona · Ordini · Ufficio, come nel programma dell'ufficio.",
                "Oggi: DETERSIVI, Trasferimenti e «Da fare». La lente accanto al nome cerca qualsiasi prodotto; tocca il nome del negozio per il menu dello scanner (aggiorna, novità…).",
                "Il pulsante blu Scansiona (o il tasto giallo) legge un codice: in DETERSIVI apre l'articolo della lista, altrove la scheda del prodotto.")),
            Page("guide_new_acquisti", "Acquisti", listOf(
                "In alto: DETERSIVI | Altri fornitori (gli altri fornitori arrivano più avanti).",
                "La lista della settimana, il Volantino e gli Ordini passati sono qui.")),
            Page("guide_new_list", "La lista", listOf(
                "In basso «Cerca nella lista» e «Invia» sulla stessa riga. Scorrendo in giù la riga si nasconde, scorrendo un po' in su torna.",
                "− e + cambiano i colli quando alzi il dito; tieni premuto per andare veloce. Scorrere sopra − / + non cambia niente.")),
            Page("guide_new_product", "Scheda del prodotto", listOf(
                "Per ogni prodotto: giacenza di tutti i negozi, venduti negli ultimi 30 giorni e gli arrivi.",
                "«Vendite mese per mese»: grigio = un anno prima, blu = quest'anno, ognuno con il suo numero sopra la barra.")),
        )),
        Release("2026-12-08", "Trasferimenti tra negozi", listOf(
            Page("guide_transfers", "Trasferimenti tra negozi", listOf(
                "Sulla prima pagina compare «Trasferimenti tra negozi» quando l'ufficio ne approva uno: da preparare o in arrivo.",
                "Il negozio che manda la merce la prepara qui. Poi, sul sito del negozio («Trasferimenti»), scarica la lista, importala in ITO e fai il DDT: il DDT va con la merce.",
                "Il negozio che la riceve conferma qui, con un tocco.")),
            Page("guide_transfer_pick", "Preparare un trasferimento", listOf(
                "Gli articoli sono in ordine di reparto. Premi il tasto giallo su ogni articolo: ogni lettura è un pezzo nel collo. " +
                    "Non si può metterne più di quelli richiesti. Accanto al codice a barre c'è la giacenza del tuo negozio.",
                "Se ne trovi meno, tocca l'articolo: dal basso si apre una finestra con foto e codice; scegli quanti ne hai messi e perché (non c'è sullo scaffale, rotto).",
                "Quando tutti gli articoli sono a posto: «Pronto», quanti colli (o bancali) e chi ha preparato.")),
            Page("guide_transfer_receive", "Ricevere un trasferimento", listOf(
                "Se è arrivato tutto: «Tutto arrivato» e chi ha ricevuto.",
                "Se qualcosa manca o è rotto, tocca (o leggi) quell'articolo e scrivi quanti ne sono arrivati e quanti rotti: l'ufficio acquisti sistema il gestionale.")),
        )),
        Release("2026-12-01", "Cerca nelle liste", listOf(
            Page("guide_list_search", "Cerca nella lista", listOf(
                "In basso a destra c'è la lente: toccala per cercare nella lista (Volantino, Lista, Ordini passati, Richieste). " +
                    "Sparisce dopo 2 secondi e torna appena scorri.",
                "Quando apri un articolo e torni indietro, la lista resta dove eri; non torna più in cima da sola.",
                "Per aggiornare, tira giù la lista dall'alto: la freccia gira e arrivano catalogo, lista e risposte dell'ufficio.")),
            Page("guide_list_search_open", "Scrivi il nome o il codice", listOf(
                "La lente si allarga: scrivi una parte del nome o del codice a barre. La ✕ cancella; con la lista vuota chiude la ricerca.",
                "Restano solo gli articoli trovati, ancora divisi per reparto.",
                "Nel VOLANTINO «Aggiungi i consigliati» aggiunge solo gli articoli trovati.")),
        )),
        Release("2026-11-30", "Volantino per reparto", listOf(
            Page("guide_volantino_reparti", "VOLANTINO diviso per reparto", listOf(
                "Sotto le schede ci sono i reparti (Bucato, Capelli…) con quanti articoli ha ciascuno.",
                "Con «Tutti» la lista è divisa per reparto, in ordine alfabetico: scorri fino al reparto che ti serve.",
                "«Aggiungi i consigliati» aggiunge solo quelli che vedi.")),
            Page("guide_volantino_reparto", "Solo un reparto", listOf(
                "Tocca un reparto per vedere solo i suoi articoli; toccalo di nuovo (o «Tutti») per vederli tutti.",
                "Il pulsante in basso aggiunge i consigliati di quel reparto.")),
            Page("guide_card_volantino", "Il prossimo volantino sulla scheda", listOf(
                "Se l'articolo è nel prossimo VOLANTINO, accanto al prezzo c'è l'etichetta viola con il prezzo e da quando.",
                "Se ha già un'offerta adesso, vedi tutte e due: rossa = offerta di adesso, viola = prossimo volantino.",
                "Quando il volantino è iniziato resta solo l'etichetta rossa OFFERTA.")),
            Page("guide_history_supplier", "Ordini passati per grossista", listOf(
                "Nel riepilogo della settimana tocca un grossista: vedi solo gli articoli ordinati da lui.",
                "I grossisti stanno su una riga: se non ci stanno tutti, scorri di lato. «Tutti» (o di nuovo il grossista) torna a tutti gli articoli.")),
        )),
        Release("2026-11-29", "Ordini passati", listOf(
            Page("guide_history_weeks", "Ordini passati", listOf(
                "Dalla home apri «Ordini passati»: una scheda per settimana. Qui la lista è ancora in mano all'ufficio.",
                "Quando l'ufficio ha ordinato vedi subito quanti articoli sono stati ordinati, sostituiti, ridotti e non ordinati.")),
            Page("guide_history", "Cosa non è arrivato e perché", listOf(
                "In alto i numeri della settimana e da quali grossisti arriva la merce.",
                "Tocca «Non ordinati», «Sostituiti»… per vedere solo quegli articoli.",
                "Ogni articolo dice perché non è stato ordinato: nessun grossista lo aveva, scorta alta, ecc.")),
            Page("guide_history_sub", "Ordinati e sostituiti", listOf(
                "In blu l'articolo ordinato al suo posto (e da chi).",
                "In giallo i colli ridotti: a destra quanti ne avevi chiesti e quanti sono stati ordinati.",
                "Gli altri: da quale grossista e quanti pezzi. Tocca un articolo per aprire la sua scheda. Nella scheda, «Salva» ora mostra il numero giusto di colli.")),
        )),
        Release("2026-11-28", "Aggiornamento di novembre", listOf(
            Page("guide_search", "Cerca per nome", listOf(
                "Scrivi il nome (anche solo una parte) e premi «Cerca». Il codice a barre funziona come sempre.",
                "Ogni risultato mostra il nome intero e se si può ordinare. Tocca la riga per aprire l'articolo.")),
            Page("guide_list", "La lista è più comoda", listOf(
                "In alto ci sono sempre gli articoli da controllare (troppi colli, già in arrivo…).",
                "Gli articoli sono divisi in gruppi: tocca il titolo di un gruppo per chiuderlo o aprirlo.",
                "Un solo tasto in basso: dice anche se la lista è già inviata.")),
            Page("guide_ask", "Chiedi all'ufficio", listOf(
                "Frase pronta: toccala per scriverla, poi aggiungi quello che serve.",
                "Scrivi la domanda: niente più motivi da scegliere.",
                "Se servono, aggiungi i colli o una foto, poi «Invia».")),
            Page("guide_requests", "Le risposte dell'ufficio", listOf(
                "In «Richieste all'ufficio» tocca una riga: si apre la conversazione, rispondi da lì. Tocca l'articolo in alto per aprire la sua scheda.",
                "Dalla home, «Richieste all'ufficio» diventa gialla quando c'è una risposta da leggere.")),
            Page("guide_instore", "In negozio", listOf(
                "La giacenza di oggi. Ci arrivi toccando i riquadri della giacenza sulla scheda dell'articolo.",
                "Controlla la giacenza: arrivati, venduti da allora e quanti ne dice il sistema. Se non torna, contali e segnala.",
                "Tutti gli arrivi degli ultimi 12 mesi: data, da chi e quanti pezzi.",
                "Quanti pezzi si vendono ogni mese: utile per capire quanto ordinare.")),
            Page("guide_substitute", "Articolo sostituito", listOf(
                "Ora vedi anche codice, giacenza e vendite del vecchio articolo, senza cercarlo. Toccalo per i dettagli.",
                "Sotto c'è l'articolo da ordinare al suo posto.")),
            Page("guide_volantino", "Prossimo VOLANTINO", listOf(
                "Dalla home apri il volantino: «Da preparare» sono gli articoli per cui ti manca merce.",
                "Il sistema calcola i colli dai volantini passati. «Aggiungi» li mette nella lista DETERSIVI.",
                "Puoi aggiungere tutti i consigliati in una volta. Se l'ufficio non l'ha ancora caricato, la home lo dice.")),
        )),
    )

    val latest get() = RELEASES.first { !it.bms && !it.manager && (!it.orders || ORDERS_LIVE) }
    val latestBms get() = RELEASES.first { it.bms }
    val latestManager get() = RELEASES.first { it.manager }

    /** The guide is on screen: a scan closes it (marked as seen) and is handled normally. */
    var open = false
}

/** Shows the guide of the newest release once (after an update or the first pairing). */
internal fun MainActivity.maybeShowGuide() {
    if (!api.paired || api.guideSeen == guideNow().id || fullScreen || sheet.isOpen) return
    showGuide(guideNow())
}

/** The newest guide of this scanner (the BMS warehouse has its own). */
internal fun MainActivity.guideNow() = if (isManager) Guide.latestManager else if (isBms) Guide.latestBms else Guide.latest

internal fun MainActivity.showGuide(r: Guide.Release, start: Int = 0) {
    val i = start.coerceIn(0, r.pages.size - 1)
    val pg = r.pages[i]
    val root = ui.col()
    root.setBackgroundColor(C.CANVAS)
    root.addView(header("Novità · " + r.title, "${i + 1} di ${r.pages.size} · ${pg.title}", C.YELLOW) {
        api.guideSeen = r.id; pageBack = null; render()
    })

    val body = ui.col()
    body.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12))
    // the picture of the screen (as big as it fits)
    val img = ImageView(this).apply {
        val id = resources.getIdentifier(pg.image, "drawable", packageName)
        if (id != 0) setImageResource(id)
        scaleType = ImageView.ScaleType.FIT_CENTER
        adjustViewBounds = true
        background = ui.bg(C.CARD, 18, C.LINE)
        setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
        contentDescription = pg.title
    }
    val h = (resources.displayMetrics.heightPixels * 0.48).toInt()
    body.addView(img, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h))
    body.addView(ui.text(pg.title, 19f, C.INK, ui.bold), ui.lp(top = 14))
    for ((n, t) in pg.points.withIndex()) {
        val row = ui.row(Gravity.TOP)
        val dot = ui.text("${n + 1}", 13f, C.INK, ui.bold).apply {
            gravity = Gravity.CENTER
            background = ui.bg(C.AMBER, 999)
        }
        row.addView(dot, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
        row.addView(ui.text(t, 14f, C.INK), ui.lp(w = 0, weight = 1f, start = 10))
        body.addView(row, ui.lp(top = 10))
    }
    root.addView(ScrollView(this).apply { addView(body) }, ui.lp(h = 0, weight = 1f))

    // page dots + Back / Next
    val bar = ui.col()
    bar.setBackgroundColor(C.CARD)
    bar.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(12))
    val dots = ui.row(Gravity.CENTER)
    for (k in r.pages.indices) dots.addView(View(this).apply { background = ui.bg(if (k == i) C.BLUE else C.LINE2, 999) },
        LinearLayout.LayoutParams(ui.dp(if (k == i) 18 else 7), ui.dp(7)).apply { marginStart = ui.dp(3); marginEnd = ui.dp(3) })
    bar.addView(dots, ui.lp(bottom = 10))
    val btns = ui.row()
    if (i > 0) btns.addView(ui.button("Indietro", 0, C.INK) { showGuide(r, i - 1) }, ui.lp(w = 0, weight = 1f, h = ui.dp(50)))
    val last = i == r.pages.size - 1
    btns.addView(ui.iconButton(if (last) "Ho capito" else "Avanti", if (last) Icons.CHECK else Icons.NEXT, if (last) C.GREEN else C.BLUE, after = !last) {
        if (last) { api.guideSeen = r.id; pageBack = null; render(); toast("Trovi la guida nel menu: «Novità e guida»") }
        else showGuide(r, i + 1)
    }, ui.lp(w = 0, h = ui.dp(50), weight = if (i > 0) 1.4f else 1f, start = if (i > 0) 8 else 0))
    bar.addView(btns)
    root.addView(bar)
    showFull(root, dark = false) { api.guideSeen = r.id; render() }
    Guide.open = true
}
