package deer.client.driver.duckdb;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del DDL di DuckDB dove il motore non sa fare una modifica. */
enum DuckDbNote implements Explanation.Code {
    REBUILD("DuckDB non sa {0} con ALTER TABLE.\n"
            + "Ricostruisci la tabella: CREATE TABLE di una tabella nuova con la struttura voluta,\n"
            + "INSERT INTO ... SELECT * FROM {1}, DROP TABLE {1}, ALTER TABLE ... RENAME TO {2}."),
    ADD_FOREIGN_KEY("aggiungere la chiave esterna ({0}) verso «{1}»"),
    DROP_FOREIGN_KEY("togliere la chiave esterna ({0}) verso «{1}»"),
    DROP_PRIMARY_KEY("togliere la chiave primaria"),
    TEXT_LENGTH_IGNORED("DuckDB tratta «{0}».«{1}» come testo senza limite di lunghezza. "
            + "Il limite di {2} caratteri resta nel modello."),
    MACRO_DEFAULTS("Non riesco a leggere i valori predefiniti dei parametri di «{0}».\n"
            + "Senza, salvare questo testo cambierebbe la macro: non lo scrivo.");

    private final String italian;

    DuckDbNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "duckdb";
    }
}
