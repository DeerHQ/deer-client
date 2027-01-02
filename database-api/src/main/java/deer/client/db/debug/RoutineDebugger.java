package deer.client.db.debug;

import deer.client.core.Explanation;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Il debugger delle routine di un motore. Servono due connessioni: quella di
 * controllo, che comanda, e quella bersaglio, che esegue la routine. Chi le
 * apre, le chiude e fa l'esecuzione è chi chiama: qui ci sono solo le
 * istruzioni del motore.
 */
public interface RoutineDebugger {

    /** Una routine di cui si può fare il debug: con più overload, una per firma. */
    record Target(String id, String signature, String callTemplate, boolean trigger) {
        public Target(String id, String signature, String callTemplate) {
            this(id, signature, callTemplate, false);
        }
    }

    /** Una riga del sorgente: la routine e il numero di riga nel suo corpo, da 1. */
    record Breakpoint(String routineId, int line) {}

    /**
     * Un oggetto che si può compilare con o senza le informazioni di debug.
     *
     * @param type la parola chiave del motore, per esempio {@code PACKAGE BODY}
     * @param debug vero se è compilato per il debug
     */
    record DebugObject(String schema, String name, String type, boolean debug) {}

    /** Che cosa manca per il debug, e il comando da passare a chi amministra il server. */
    record Check(List<Explanation> missing, String adminCommand) {
        public static final Check OK = new Check(List.of(), "");

        public boolean ready() {
            return missing.isEmpty();
        }
    }

    /** Le routine con il nome del nodo, nell'ordine in cui compaiono nel sorgente; per un trigger, la sua. */
    List<Target> targets(Connection control, MetaNode routine) throws SQLException;

    /** Controlla componente e permessi leggendo soltanto: non modifica nulla sul server. */
    Check check(Connection control, String routineId) throws SQLException;

    /**
     * Le righe del testo della pagina Sorgente in cui comincia il corpo di ogni
     * definizione (riga 1 del corpo), numerate da 0, nell'ordine di {@link #targets}.
     */
    List<Integer> bodyStarts(String sourceText);

    /** Ciò che l'annullamento della transazione finale non rimette com'era. */
    List<Explanation> notRolledBack();

    /** Prepara le due connessioni e mette il punto di ingresso; la routine non è ancora partita. */
    DebugSession open(Connection control, Connection target, String routineId) throws SQLException;

    /** Vero se si fa il debug anche delle routine di un package. */
    default boolean debugsPackages() {
        return false;
    }

    /** A quale unità appartengono i punti di interruzione scritti nel sorgente di una routine. */
    default String breakpointId(String targetId) {
        return targetId;
    }

    /**
     * Il codice che un'altra applicazione aggiunge per acconsentire al debug della propria sessione;
     * vuoto dove il motore non ha un consenso di questo tipo: lì non ci si aggancia.
     */
    default Optional<String> externalCode(String debugId) {
        return Optional.empty();
    }

    /** Si aggancia a una sessione che ha eseguito {@link #externalCode} con lo stesso identificativo. */
    default DebugSession attach(Connection control, String debugId, String routineId) throws SQLException {
        throw new SQLException("Debug di sessioni esterne non disponibile");
    }

    /**
     * La routine, per prima, e le unità che chiama; vuoto dove non si compila per il debug.
     */
    default List<DebugObject> debugObjects(Connection control, String routineId) throws SQLException {
        return List.of();
    }

    /** Tutti gli oggetti dello schema della routine ancora compilati per il debug. */
    default List<DebugObject> compiledForDebug(Connection control, String routineId) throws SQLException {
        return List.of();
    }

    /** La ricompilazione di un oggetto, senza terminatore. */
    default String compileSql(DebugObject object, boolean debug) {
        throw new UnsupportedOperationException();
    }
}
