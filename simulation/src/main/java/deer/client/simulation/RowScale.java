package deer.client.simulation;

/**
 * Che cosa dice un numero di un risultato simulato rispetto al database
 * vero. Il mondo ha poche righe per tabella, il campione; quando il
 * catalogo dà la stima delle righe vere, i conteggi si riportano a quella
 * scala.
 *
 * @param kind se il numero è scalato, del campione, o senza statistiche
 * @param table la tabella da cui viene la scala, {@code schema.nome} o solo il nome; vuota se non c'è
 * @param catalogRows le righe della tabella lette dalle statistiche del catalogo, la fonte della stima; -1 se non c'è
 * @param sampleCount il numero contato nel campione; -1 se non c'è
 * @param estimatedCount il numero riportato alla scala del database vero, quello che il risultato mostra;
 *     -1 se non c'è
 */
public record RowScale(Kind kind, String table, long catalogRows, long sampleCount, long estimatedCount) {
    /** Come leggere i numeri di un risultato simulato. */
    public enum Kind {
        /** Niente da dire: l'istruzione non conta righe di tabelle generate, o il numero è esatto. */
        NONE,
        /** Il numero mostrato è una stima: il campione riportato alle statistiche del catalogo. */
        ESTIMATED,
        /** Le statistiche ci sono, ma qui la scala non si applica in modo sicuro: i numeri sono del campione. */
        SAMPLE,
        /** Il catalogo non dà statistiche per queste tabelle: i numeri sono del campione. */
        NO_STATISTICS
    }

    /** Niente da dire. */
    public static final RowScale NONE = new RowScale(Kind.NONE, "", -1, -1, -1);
    /** Numeri del campione, con le statistiche disponibili. */
    static final RowScale SAMPLE = new RowScale(Kind.SAMPLE, "", -1, -1, -1);
    /** Numeri del campione, senza statistiche. */
    static final RowScale NO_STATISTICS = new RowScale(Kind.NO_STATISTICS, "", -1, -1, -1);

    /** Vero se il numero mostrato è una stima scalata. */
    public boolean estimated() {
        return kind == Kind.ESTIMATED;
    }
}
