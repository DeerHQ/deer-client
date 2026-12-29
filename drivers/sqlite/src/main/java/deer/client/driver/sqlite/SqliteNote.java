package deer.client.driver.sqlite;

import deer.client.core.Explanation;

/** Che cosa dicono i commenti del DDL di SQLite dove il motore non sa fare una modifica. */
enum SqliteNote implements Explanation.Code {
    REBUILD("SQLite non sa {0} con ALTER TABLE.\n"
            + "Ricostruisci la tabella {1}: CREATE TABLE di una tabella nuova con la struttura voluta,\n"
            + "INSERT INTO ... SELECT dei dati, DROP TABLE {1}, ALTER TABLE ... RENAME TO {2},\n"
            + "poi di nuovo indici e trigger; con PRAGMA foreign_keys = OFF durante la ricostruzione."),
    ADD_REQUIRED_COLUMN("aggiungere la colonna obbligatoria «{0}» senza un valore predefinito"),
    CHANGE_TYPE("cambiare il tipo della colonna «{0}» in {1}"),
    MAKE_OPTIONAL("rendere facoltativa la colonna «{0}»"),
    MAKE_REQUIRED("rendere obbligatoria la colonna «{0}»"),
    CHANGE_DEFAULT("cambiare il valore predefinito della colonna «{0}»"),
    ADD_PRIMARY_KEY("aggiungere la chiave primaria ({0})"),
    DROP_PRIMARY_KEY("togliere o cambiare la chiave primaria"),
    ADD_FOREIGN_KEY("aggiungere la chiave esterna ({0}) verso «{1}»"),
    DROP_FOREIGN_KEY("togliere la chiave esterna ({0}) verso «{1}»"),
    NO_RENAME("SQLite non rinomina «{0}»: ricrealo con il nome nuovo."),
    NO_SCHEMAS("SQLite non ha schemi: un altro file si collega con ATTACH DATABASE."),
    SOURCE_EXPECTED_VIEW("Per salvare «{0}», scrivi una sola istruzione CREATE VIEW."),
    SOURCE_MISSING_VIEW("La vista «{0}» non è presente nel database SQLite."),
    SOURCE_TEMP_TRIGGER("La vista «{0}» ha un trigger temporaneo. Il salvataggio lo eliminerebbe."),
    NO_SEQUENCES("SQLite non ha sequenze: usa INTEGER PRIMARY KEY o AUTOINCREMENT.");

    private final String italian;

    SqliteNote(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "sqlite";
    }
}
