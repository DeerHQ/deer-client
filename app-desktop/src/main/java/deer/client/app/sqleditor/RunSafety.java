package deer.client.app.sqleditor;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DataChange;
import deer.client.sql.SelectShape;
import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

/**
 * I controlli prima di eseguire un'istruzione nell'editor: una modifica che
 * toccherebbe più righe della soglia, una lettura senza limite da una
 * tabella più grande della soglia. Qui c'è solo la decisione; le stime le
 * dà il plugin del database.
 */
public final class RunSafety {
    /** Le modifiche di cui si stimano le righe toccate. */
    private static final Set<String> ESTIMATED = Set.of("UPDATE", "DELETE", "MERGE");
    /** Tabelle stimate al massimo per una lettura. */
    public static final int MAX_TABLES = 3;
    /**
     * Quanto si aspetta una stima prima di eseguire. Se non arriva si chiede
     * conferma: un controllo acceso non si salta perché il server è lento.
     */
    public static final java.time.Duration ESTIMATE_TIMEOUT = java.time.Duration.ofSeconds(2);

    private RunSafety() {}

    /** Che cosa controllare. */
    public enum Check {
        /** Niente. */
        NONE,
        /** Le righe che la modifica toccherebbe. */
        AFFECTED_ROWS,
        /** Le righe delle tabelle lette senza limite. */
        TABLE_ROWS
    }

    /**
     * Che cosa controllare prima di eseguire.
     *
     * @param sql l'istruzione
     * @param flavor il dialetto
     * @param prefs le soglie; una soglia 0 spegne il suo controllo
     * @return il controllo da fare
     */
    public static Check checkFor(String sql, SqlFlavor flavor, ExecutionPreferences prefs) {
        String verb = DataChange.firstWord(sql);
        if (ESTIMATED.contains(verb)) {
            return prefs.affectedRowsWarning() > 0 ? Check.AFFECTED_ROWS : Check.NONE;
        }
        if (prefs.tableRowsWarning() > 0 && SelectShape.of(sql, flavor).unbounded()) {
            return Check.TABLE_ROWS;
        }
        return Check.NONE;
    }

    /**
     * Le tabelle di una lettura da stimare, al massimo {@link #MAX_TABLES}.
     *
     * @param sql la lettura
     * @param flavor il dialetto
     * @return i nodi delle tabelle, con lo schema scritto nel testo
     */
    public static List<MetaNode> tables(String sql, SqlFlavor flavor) {
        return SelectShape.of(sql, flavor).tables().stream().limit(MAX_TABLES)
                .map(t -> new MetaNode(MetaKind.TABLE, t.name(), null, t.schema(), null, null, "", false))
                .toList();
    }

    /**
     * Vero se la stima supera la soglia.
     *
     * @param estimate la stima, vuota se il database non la dà
     * @param threshold la soglia; 0 spegne il controllo
     * @return vero se bisogna avvisare
     */
    public static boolean exceeds(OptionalLong estimate, long threshold) {
        return threshold > 0 && estimate.isPresent() && estimate.getAsLong() > threshold;
    }

    /**
     * La stima più grande tra quelle date.
     *
     * @param estimates le stime
     * @return la più grande, vuota se nessuna c'è
     */
    public static OptionalLong largest(List<OptionalLong> estimates) {
        return estimates.stream().filter(OptionalLong::isPresent).mapToLong(OptionalLong::getAsLong).max();
    }

    /**
     * Vero se la stima non è arrivata in tempo ({@link #ESTIMATE_TIMEOUT}):
     * allora si chiede conferma. Una stima fallita per altri motivi resta come
     * prima, senza dialogo: il database non la dà.
     *
     * @param failure l'errore del future della stima, già scartato dei suoi involucri
     * @return vero per un timeout
     */
    public static boolean timedOut(Throwable failure) {
        return failure instanceof java.util.concurrent.TimeoutException;
    }

    /**
     * Vero se si deve notificare la fine di una query: è durata almeno la soglia.
     *
     * @param millis quanto è durata
     * @param thresholdSeconds la soglia in secondi; 0 mai
     * @return vero per una query lunga
     */
    public static boolean isLong(long millis, int thresholdSeconds) {
        return thresholdSeconds > 0 && millis >= thresholdSeconds * 1000L;
    }

    /**
     * Vero se l'istruzione si può eseguire più volte per misurarla: una
     * lettura sempre, un'istruzione che modifica solo in modalità prova, dove
     * ogni giro si annulla.
     *
     * @param sql l'istruzione
     * @param dryRunMode vero se la modalità prova è accesa
     * @return vero se si può ripetere
     */
    public static boolean repeatAllowed(String sql, boolean dryRunMode) {
        return dryRunMode || !deer.client.sql.SqlClassifier.classify(sql).modifies();
    }
}
