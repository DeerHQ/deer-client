package deer.client.db.nosql;

/** Che cosa sono i documenti restituiti da un comando rispetto a quelli memorizzati nella collezione. */
public enum ResultOrigin {
    /** I documenti della collezione, interi. */
    WHOLE,
    /** Documenti della collezione con la loro identità, ma con campi nascosti o ridotti. */
    PARTIAL,
    /** Documenti calcolati, o senza un'identità certa: non dicono quale documento memorizzato cambiare. */
    DERIVED
}
