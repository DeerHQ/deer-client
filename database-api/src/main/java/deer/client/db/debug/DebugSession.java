package deer.client.db.debug;

import java.sql.SQLException;
import java.util.List;

/**
 * Una sessione di debug sulla connessione di controllo. I metodi si chiamano
 * uno alla volta; {@link #cancel} può arrivare da un altro thread mentre uno
 * di loro aspetta il server.
 */
public interface DebugSession {

    /** Come andare avanti. «Esci» lo compone chi chiama con {@link #OVER}. */
    enum Step { INTO, OVER, CONTINUE }

    /** Un elemento della pila: livello 0 il più interno. */
    record Frame(int level, String routineId, String name, int line) {}

    /** Una variabile o un argomento con il valore corrente; i figli sono i campi o gli elementi. */
    record Variable(String name, String type, String value, boolean argument, List<Variable> children) {
        public Variable(String name, String type, String value, boolean argument) {
            this(name, type, value, argument, List.of());
        }
    }

    /** I campi di un record o gli elementi di una collezione; vuoto per i valori semplici. */
    default List<Variable> children(Variable variable) throws SQLException {
        return List.of();
    }

    /** Vero quando il motore sa da sé che il programma osservato è finito. */
    default boolean finished() {
        return false;
    }

    /** Aspetta che la routine, appena lanciata sul bersaglio, si fermi all'ingresso. */
    void awaitEntry() throws SQLException;

    void setBreakpoint(RoutineDebugger.Breakpoint breakpoint) throws SQLException;

    void removeBreakpoint(RoutineDebugger.Breakpoint breakpoint) throws SQLException;

    /** Avanza e aspetta la fermata successiva; se la routine finisce, l'attesa si annulla con {@link #cancel}. */
    void resume(Step step) throws SQLException;

    /** La pila, dal livello 0. */
    List<Frame> stack() throws SQLException;

    /** Le variabili di un livello della pila. */
    List<Variable> variables(int level) throws SQLException;

    /** Il corpo di una routine: la riga 1 è la prima. */
    String source(String routineId) throws SQLException;

    /** Interrompe l'attesa in corso. */
    void cancel();

    /** Ferma la routine in pausa, senza farla andare avanti. */
    void abort() throws SQLException;
}
