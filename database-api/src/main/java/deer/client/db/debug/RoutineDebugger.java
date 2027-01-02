package deer.client.db.debug;

import deer.client.core.Explanation;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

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
}
