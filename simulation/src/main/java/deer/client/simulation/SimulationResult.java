package deer.client.simulation;

import deer.client.core.Explanation;
import deer.client.db.ExecutionResult;
import java.util.List;

/**
 * Il risultato di un'istruzione simulata con la sua scala.
 *
 * @param result il risultato; se la scala è {@link RowScale.Kind#ESTIMATED} il conteggio che porta (la cella di un
 *     {@code count}, o le righe modificate) è già quello stimato
 * @param scale come leggere i numeri: stima, campione, o senza statistiche
 * @param notes gli avvisi del risultato come dato, per dirli nella lingua dell'interfaccia; {@code result} li ha in
 *     italiano
 */
public record SimulationResult(ExecutionResult result, RowScale scale, List<Explanation> notes) {
    /** Copia gli avvisi. */
    public SimulationResult {
        notes = List.copyOf(notes);
    }

    /** Un risultato con il solo avviso che nessuna istruzione è arrivata al database. */
    SimulationResult(ExecutionResult result, RowScale scale) {
        this(result, scale, List.of(Explanation.of(SimulationProblem.NOTHING_SENT)));
    }
}
