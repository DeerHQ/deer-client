package deer.client.core.perf;

/**
 * Le fasi di un'esecuzione, nell'ordine in cui il codice le attraversa:
 * dall'input dell'utente fino al primo frame dopo il risultato. Non ogni
 * esecuzione le ha tutte: un'istruzione che non restituisce righe non ha
 * {@link #FIRST_ROW}, una pagina successiva parte da {@link #QUEUED}.
 */
public enum Phase {
    /** Il gestore del comando comincia (Ctrl+Invio, «Applica», «Aggiorna»). Porta l'ora di parete in ms. */
    INPUT("input"),
    /** Il testo è diviso in istruzioni e gli {@code @include} sono espansi. */
    SPLIT("divisione"),
    /** Variabili {@code @set} e parametri sostituiti (compresa l'eventuale finestra dei parametri). */
    VARIABLES("variabili"),
    /** La sessione dell'editor è pronta e il risultato di {@code connectEditor} è tornato sul thread JavaFX. */
    SESSION_READY("sessione"),
    /** Finiti i controlli prima di eseguire: stime, guardie, rete di sicurezza. */
    SAFETY("controlli"),
    /** Il lavoro entra nella coda del thread della sessione. */
    QUEUED("in coda"),
    /** Il thread della sessione prende il lavoro dalla coda. */
    DEQUEUED("fuori coda"),
    /** La connessione è verificata o riaperta ({@code ensureConnected}). */
    CONNECTED("connessione"),
    /** Il cursore del risultato precedente è chiuso. */
    CURSOR_CLOSED("cursore chiuso"),
    /** Subito prima di consegnare l'istruzione al driver JDBC. */
    SENT("invio"),
    /** Il driver JDBC restituisce il controllo dopo {@code execute}. */
    EXECUTED("eseguita"),
    /**
     * Nomi, tipi e tabelle d'origine delle colonne letti dai metadati del
     * risultato. Su PostgreSQL la prima volta che una connessione vede una
     * tabella costa una query in più al catalogo.
     */
    RESULT_METADATA("metadati"),
    /** La prima riga è disponibile ({@code next()} vero). */
    FIRST_ROW("prima riga"),
    /** La pagina è letta. */
    PAGE_READ("pagina letta"),
    /** Il tempo speso a convertire i valori della pagina: il valore dell'evento, in ns, non un istante. */
    CONVERSION("conversione"),
    /** L'esecuzione è finita con un errore o è stata annullata. */
    FAILED("fallita"),
    /** Il risultato è tornato sul thread JavaFX. */
    FX_RETURN("ritorno fx"),
    /** La griglia ha colonne, righe e maschere ({@code ResultsView.show}). */
    SHOWN("mostrato"),
    /** Il primo pulse di JavaFX dopo {@code show}, con CSS e layout fatti. */
    FIRST_FRAME("primo frame"),
    /** Il thread JavaFX ha finito il pulse e svuotato la coda: l'interfaccia risponde di nuovo. */
    INTERACTIVE("interattiva"),
    /**
     * Il thread del disegno di JavaFX ha finito il frame del primo pulse,
     * compresa la consegna dell'immagine alla finestra. Arriva dopo
     * {@link #INTERACTIVE}: il disegno corre su un altro thread, e la fase si
     * chiede quando il thread JavaFX è libero.
     */
    DRAWN("disegnato");

    private static final Phase[] VALUES = values();

    private final String label;

    Phase(String label) {
        this.label = label;
    }

    /** Il nome italiano della fase, usato nei rapporti. */
    public String label() {
        return label;
    }

    /** Vero se il valore dell'evento è una durata e non un dato accessorio. */
    public boolean isDuration() {
        return this == CONVERSION;
    }

    static Phase of(int ordinal) {
        return VALUES[ordinal];
    }
}
