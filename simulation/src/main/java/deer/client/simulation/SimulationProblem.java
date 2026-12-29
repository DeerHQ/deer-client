package deer.client.simulation;

import deer.client.core.Explanation;

/**
 * Gli errori e gli avvisi della simulazione, come dato: l'applicazione li dice nella lingua
 * dell'interfaccia. Al modello, quando la sua risposta non passa, arriva sempre il testo italiano.
 */
public enum SimulationProblem implements Explanation.Code {
    /** Il segno davanti a ogni errore, così non passa per un errore vero. */
    MARKED("[simulato] {0}"),
    /** L'avviso su ogni risultato. */
    NOTHING_SENT("Risultato simulato: nessuna istruzione è arrivata al database"),
    MODEL_ANSWERED("Risposta del modello: il mondo locale non sa eseguire la query, i conti "
            + "possono essere meno precisi"),
    NO_TRANSACTIONS("Le transazioni non si simulano: ogni istruzione vale subito"),
    OFF("simulazione spenta"),
    WORLD_NOT_OPENED("il mondo simulato non si apre: {0}"),
    WORLD_NOT_RESET("il mondo non si azzera: {0}"),
    SYNTAX("errore di sintassi: {0}"),
    SCHEMA_UNREADABLE("lo schema di {0} non si legge: {1}"),
    NO_ANSWER("il modello non risponde: {0}"),
    TWO_INVALID("il modello ha dato due risposte non valide, nessun dato è stato mostrato: {0}"),
    /** Due problemi della stessa risposta. */
    ALSO("{0}; {1}"),
    ROWS_NOT_ADDED("le righe non entrano nel mondo: {0}"),
    EMPTY_REPLY("risposta vuota"),
    NO_JSON("la risposta non contiene un oggetto JSON"),
    INVALID_JSON("JSON non valido: {0}"),
    NOT_OBJECT("la risposta non è un oggetto JSON"),
    MODEL_REFUSED("il modello non ha generato le righe: {0}"),
    NO_TABLES("manca l'oggetto \"tables\""),
    NO_ROWS("mancano le righe di {0}"),
    TOO_MANY_TABLE_ROWS("{0}: {1} righe, al massimo {2}"),
    ROW_NOT_OBJECT("{0} riga {1}: non è un oggetto"),
    UNKNOWN_COLUMN("{0} riga {1}: la colonna {2} non esiste"),
    BAD_VALUE("{0} riga {1}, {2}: {3}"),
    NULL_VALUE("{0} riga {1}: {2} è NOT NULL e non ha un valore"),
    NOT_INTEGER("atteso un intero, trovato {0}"),
    INTEGER_TOO_LARGE("l'intero {0} non sta tra -9223372036854775808 e 9223372036854775807"),
    NOT_BOOLEAN("atteso un booleano, trovato {0}"),
    NOT_NUMBER("atteso un numero, trovato {0}"),
    NOT_DATE("attesa una data ISO 8601, trovato {0}"),
    NOT_TIME("attesa un'ora ISO 8601, trovato {0}"),
    NOT_TIMESTAMP("attesa una data e ora ISO 8601, trovato {0}"),
    TEXT_TOO_LONG("testo di {0} caratteri, al massimo {1}"),
    NULL_KEY("{0}: chiave primaria nulla"),
    REPEATED_VALUE("{0}: valore ripetuto {1} in {2}, che è unico"),
    NO_PARENT("{0}: {1} = {2} non esiste in {3}"),
    NO_COLUMNS("servono \"columns\" (non vuota) e \"rows\""),
    COLUMN_NAMES("i nomi delle colonne devono essere testi"),
    OTHER_COLUMNS("le colonne {0} non sono quelle della SELECT {1}"),
    TOO_MANY_ROWS("troppe righe: {0}"),
    ROW_SIZE("ogni riga deve avere {0} valori"),
    COMPLEX_VALUE("valore non semplice nella colonna {0}");

    private final String italian;

    SimulationProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "simulation";
    }
}
