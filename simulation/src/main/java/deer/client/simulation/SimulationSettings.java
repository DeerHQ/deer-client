package deer.client.simulation;

/**
 * Le impostazioni della simulazione, scelte dall'utente.
 *
 * @param model il modello da usare; vuoto per quello dell'assistente AI
 * @param rowsPerTable quante righe generare per ogni tabella, tra 1 e {@link #MAX_ROWS}
 * @param seed il seme scritto nella richiesta, per risultati riproducibili con un modello che lo rispetta
 * @param compact vero per un modello piccolo con poco contesto: una tabella per richiesta, le chiavi le
 *     assegna il motore e la risposta ha uno schema JSON
 */
public record SimulationSettings(String model, int rowsPerTable, long seed, boolean compact) {
    /** Le righe per tabella proposte. */
    public static final int DEFAULT_ROWS = 20;
    /** Il massimo di righe per tabella: oltre, la risposta del modello diventa troppo lunga. */
    public static final int MAX_ROWS = 200;

    /** Le impostazioni per un modello che riempie più tabelle con una risposta. */
    public SimulationSettings(String model, int rowsPerTable, long seed) {
        this(model, rowsPerTable, seed, false);
    }

    /** Normalizza i valori fuori dai limiti. */
    public SimulationSettings {
        model = model == null ? "" : model.strip();
        rowsPerTable = Math.clamp(rowsPerTable <= 0 ? DEFAULT_ROWS : rowsPerTable, 1, MAX_ROWS);
    }

    /** Le impostazioni proposte: modello dell'assistente, venti righe, seme 1. */
    public static SimulationSettings defaults() {
        return new SimulationSettings("", DEFAULT_ROWS, 1);
    }
}
