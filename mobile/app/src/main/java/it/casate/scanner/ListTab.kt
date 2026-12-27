package it.casate.scanner

/** The last step before sending (2026-12-10, the store: «sending must ask first, never with one tap»). */
internal fun MainActivity.confirmSend(after: () -> Unit) {
    val v = list.server
    val chk = checks().size
    val msg = "${list.ordered.size} articoli · ${list.boxes} colli" + (if (list.urgent > 0) " · ${list.urgent} non in Griglia" else "") +
        (if (v != null) "\nModificabile fino a ${shortDay(v.deadline)}." else "") +
        (if (chk > 0) "\n\n$chk da controllare." else "") + (if (toCount.size > 0) "\n${toCount.size} ancora da contare." else "")
    // a manager scanner: the store's name in the question and who sends it (2026-12-12: never the wrong store's list)
    if (isManager) {
        val st = store
        v5.ask(if (list.submitted) "Inviare le modifiche di $st?" else "Inviare la lista di $st?", "$msg\n\nInviata a nome di ${api.deviceName}.",
            "Invia lista di $st") { submit(after) }
        return
    }
    v5.ask(if (list.submitted) "Inviare le modifiche all'ufficio acquisti?" else "Inviare la lista all'ufficio acquisti?", msg, "Invia") { submit(after) }
}

internal fun MainActivity.submit(after: () -> Unit = { render() }) {
    val wait = v5.busy("Invio in corso…")
    io.execute {
        val r = runCatching {
            val sent = list.pending.values.toList()
            if (sent.isNotEmpty()) {
                val v = api.pushLines(sent)
                main.post { list.applied(v, sent); api.savePending(list) }
            }
            api.submitList()
        }
        main.post {
            wait.close()
            val e = r.exceptionOrNull()
            if (e == null) {
                list.server = r.getOrNull()
                offline = false
                beep(Kind.ORDER)
                after()
            } else if (e is ApiError && e.status == 401) unpaired()
            else v5.notice("Non inviata", if (e is ApiError) (e.message ?: e.code) else "Nessuna connessione: la lista resta salvata, riprova con il Wi-Fi.")
        }
    }
}
