package deer.client.driver.duckdb;

import deer.client.core.Explanation;

/** Gli errori di DuckDB: piattaforma, file e appender. */
enum DuckDbProblem implements Explanation.Code {
    NO_NATIVE_LIBRARY("Il driver DuckDB {0} non contiene la libreria nativa per questo sistema ({1})"),
    XLSX("DuckDB legge i file XLSX solo con l'estensione excel, che si scarica dalla "
            + "rete: si convertono con il lettore XLSX"),
    MEMBER_NOT_KNOWN("Il testo non dice di che tipo è il valore della colonna «{0}» ({1}): scrivilo con "
            + "un'istruzione SQL"),
    ENUM_READ("Il driver DuckDB non riesce a leggere il testo del valore ENUM"),
    NO_APPENDER("Il driver DuckDB non ha l'appender: connessione di un altro driver?"),
    APPENDER_NOT_ACCESSIBLE("L'appender di DuckDB non è accessibile"),
    OTHER_APPENDER("Questa versione del driver DuckDB ha un appender diverso"),
    APPENDER_TYPE("L'appender di DuckDB non accetta valori {0}"),
    NOT_BOOLEAN("non è vero o falso: {0}"),
    ROW_SIZE("la riga ha {0} valori, la tabella {1} colonne"),
    NOT_CONVERTED("Il valore «{0}» della colonna {1} non si converte in {2}: {3}"),
    SOURCE_UNREADABLE("Il testo non comincia con un CREATE {0} che riesco a leggere: non tocco nulla."),
    SOURCE_OTHER_SCHEMA("Il testo nomina lo schema «{0}», ma l'oggetto sta in «{1}»: non tocco nulla."),
    SOURCE_OTHER_NAME("Il testo crea «{0}», ma la pagina è di «{1}»: non tocco nulla. Per un oggetto nuovo "
            + "apri il testo nell'editor SQL.");

    private final String italian;

    DuckDbProblem(String italian) {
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
