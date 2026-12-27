package deer.client.simulation;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import deer.client.db.DatabaseException;

/**
 * Un errore della simulazione: un errore simulato del motore (tabella o
 * colonna che non c'è, sintassi), o un problema del modello. Il messaggio
 * comincia sempre con {@link #MARK}, così non passa per un errore vero; il
 * motivo porta lo stesso segno, che l'applicazione dice nella sua lingua.
 */
public final class SimulationException extends DatabaseException implements Explained {
    private static final long serialVersionUID = 1L;
    /** Il segno davanti a ogni messaggio. */
    public static final String MARK = "[simulato] ";

    private final transient Explanation explanation;
    private final boolean setup;

    /** @param text un testo già nella lingua dell'interfaccia o di un altro programma, senza il segno */
    public SimulationException(String text) {
        this(text, null);
    }

    /** @param text un testo già nella lingua dell'interfaccia o di un altro programma, senza il segno */
    public SimulationException(String text, Throwable cause) {
        this(cause, Explanation.of(SimulationProblem.MARKED, text), false);
    }

    /** @param problem il motivo, senza il segno */
    public SimulationException(Explanation problem) {
        this(problem, null);
    }

    /** @param problem il motivo, senza il segno */
    public SimulationException(Explanation problem, Throwable cause) {
        this(cause, Explanation.of(SimulationProblem.MARKED, problem), false);
    }

    private SimulationException(Throwable cause, Explanation marked, boolean setup) {
        super(marked.message(), cause);
        this.explanation = marked;
        this.setup = setup;
    }

    /**
     * La simulazione non può partire finché non si cambiano le sue
     * impostazioni (modello, indirizzo): l'istruzione non c'entra.
     *
     * @param text come in {@link #SimulationException(String, Throwable)}
     */
    public static SimulationException setup(String text, Throwable cause) {
        return new SimulationException(cause, Explanation.of(SimulationProblem.MARKED, text), true);
    }

    /** Vero se si risolve nelle impostazioni della simulazione. */
    public boolean needsSetup() {
        return setup;
    }

    @Override
    public Explanation explanation() {
        return explanation;
    }
}
