package deer.client.db;

/**
 * Le funzioni di aggregazione che l'analisi dei risultati sa chiedere: in
 * memoria sulle righe caricate o sul server, con
 * {@link DatabasePlugin#aggregateQuery}.
 */
public enum Aggregation {
    /** La somma dei valori numerici. */
    SUM,
    /** Il numero dei valori non {@code NULL}. */
    COUNT,
    /** La media dei valori numerici. */
    AVG,
    /** Il valore più piccolo. */
    MIN,
    /** Il valore più grande. */
    MAX;

    /** Il nome della funzione SQL. */
    public String sqlName() {
        return name();
    }
}
