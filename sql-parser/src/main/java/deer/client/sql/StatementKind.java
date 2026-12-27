package deer.client.sql;

/** Che cosa fa un'istruzione, per decidere conferme, sola lettura e transazioni. */
public enum StatementKind {
    /** Legge soltanto: SELECT, WITH ... SELECT, SHOW, EXPLAIN, VALUES. */
    QUERY,
    /** Modifica righe in modo mirato. */
    DML,
    /** Modifica lo schema senza distruggere dati. */
    DDL,
    /** Distrugge dati o oggetti: DROP, TRUNCATE, DELETE e UPDATE senza WHERE. */
    DESTRUCTIVE,
    /** COMMIT, ROLLBACK, SAVEPOINT, BEGIN di una transazione. */
    TRANSACTION,
    /** Blocchi procedurali, chiamate e tutto il resto. */
    OTHER;

    public boolean modifies() {
        return this == DML || this == DDL || this == DESTRUCTIVE || this == OTHER;
    }
}
