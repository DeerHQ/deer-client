package deer.client.engine;

import deer.client.core.Explanation;
import deer.client.core.SimulationMode;

/** Gli errori del motore JDBC: sessioni, apertura, dati, prove, confronto e copia. */
public enum EngineProblem implements Explanation.Code {
    CONNECTION_READ_ONLY("La connessione «{0}» è in sola lettura: l'istruzione non è stata eseguita"),
    CONFIRM_PROTECTED("La connessione «{0}» è nell'ambiente {1}: confermi la modifica?"),
    CONFIRM_DESTRUCTIVE(
            "Connessione «{0}» ({1}).\nL'istruzione può cancellare dati o oggetti (DROP, TRUNCATE, DELETE o UPDATE "
            + "senza WHERE)."),
    CONFIRM_DESTRUCTIVE_IN(
            "Connessione «{0}» ({1}), database «{2}».\nL'istruzione può cancellare dati o oggetti (DROP, TRUNCATE, "
            + "DELETE o UPDATE senza WHERE)."),
    CONNECTION_CLOSED("La connessione è chiusa"),
    ADMIN_INTERRUPTED("Interrotto: {0} istruzioni su {1} eseguite."),
    ADMIN_FAILED("Istruzione {0} di {1} non riuscita: {2}\n{3}"),
    SCRIPT_UNSUPPORTED("Comando non supportato: {0}"),
    SCRIPT_HOST("Comando del sistema operativo: è segnalato e non viene eseguito"),
    SCRIPT_LAYOUT("{0} cambia solo l'aspetto e non ha effetto"),
    SCRIPT_CONNECT_NAME("CONNECT richiede il nome di una connessione salvata"),
    SCRIPT_PATH("Percorso non valido, o relativo in uno script non salvato: {0}"),
    SCRIPT_CYCLE("Ciclo di inclusioni, o troppi file annidati: {0}"),
    SCRIPT_MISSING_FILE("File chiamato non trovato o illeggibile: {0}"),
    SCRIPT_ON_ERROR_CONTINUE("A un errore lo script continua"),
    SCRIPT_ON_ERROR_ROLLBACK("A un errore lo script si ferma e annulla la transazione: le istruzioni non si confermano da sole"),
    SCRIPT_ON_ERROR_COMMIT("A un errore lo script si ferma e conferma ciò che è già stato eseguito"),
    SCRIPT_ON_ERROR_STOP("A un errore lo script si ferma; le istruzioni già confermate restano"),
    SCRIPT_UNDEFINED("Variabile non definita: {0}"),
    SCRIPT_NO_ERRORS("SHOW ERRORS: nessun oggetto creato dallo script"),
    SCRIPT_UNKNOWN_CONNECTION("Nessuna connessione salvata, o più di una, con il nome «{0}»"),
    NO_DRIVER("Nessun driver per «{0}»"),
    COMMAND_NOT_APPROVED(
            "Il comando della connessione «{0}» non è stato approvato: aprila dall'applicazione, che lo mostra e "
            + "chiede conferma."),
    HOOK_BEFORE("Comando prima della connessione"),
    HOOK_AFTER("Comando dopo la disconnessione"),
    HOOK_PASSWORD("Comando della password"),
    SIGN_IN_UNSUPPORTED("{0} non accetta questo tipo di accesso."),
    SIGN_IN_DENIED("L'accesso come «{0}» è riuscito, ma il database rifiuta questo utente: {1}"),
    STARTUP_FAILED("Impostazione d'avvio non riuscita ({0}): {1}"),
    STEP_AUTO_COMMIT("auto-commit"),
    STEP_ISOLATION("livello di isolamento {0}"),
    STEP_CATALOG("catalogo predefinito «{0}»"),
    STEP_SCHEMA("schema predefinito «{0}»"),
    STEP_QUERY("query d'avvio «{0}»"),
    STEP_SECRET_QUERY("query d'avvio n. {0}"),
    SERVER_TEXT_HIDDEN(
            "il testo del server non si mostra, perché può ripetere una password (SQLState {0}, codice {1})"),
    CANNOT_CHANGE_PASSWORD(
            "{0} non permette di cambiare da qui una password scaduta: cambiala con gli strumenti del server."),
    URL_REFUSED("Il driver {0} non accetta l'indirizzo"),
    NATIVE_LIBRARY(
            "Una libreria del driver {0} non si è caricata: manca per questo sistema, oppure il sistema l'ha "
            + "bloccata, per esempio con Smart App Control su Windows. ({1})"),
    OPEN_TIMEOUT("Il server non ha risposto entro {0} secondi"),
    STARTUP_UNCERTAIN(
            "{0}. Una query d'avvio può avere già modificato dei dati: controlla il database prima di riprovare."),
    STARTUP_CANCELLED_UNCERTAIN(
            "Connessione annullata, ma una query d'avvio può avere già modificato dei dati: controlla il database "
            + "prima di riprovare."),
    CURSOR_CLOSED("Il cursore di questo risultato è chiuso: per altre righe riesegui la query"),
    ISOLATION_IN_TRANSACTION("Conferma o annulla la transazione aperta prima di cambiare il livello di isolamento"),
    LOST_BEFORE_STATEMENT(
            "La connessione era caduta ed è stata riaperta: le modifiche non confermate della transazione aperta "
            + "sono andate perse. L'istruzione non è stata eseguita."),
    LOST_PENDING(
            "La connessione è caduta ed è stata riaperta: le modifiche non confermate della transazione aperta "
            + "sono andate perse. L'istruzione non è stata eseguita di nuovo. ({0})"),
    DATABASE_PENDING("Su questo server ogni database ha la sua connessione: conferma o annulla la transazione "
            + "aperta prima di lavorare su un altro database. L'istruzione non è stata eseguita."),
    SCHEMA_NOT_RESTORED("La connessione è stata riaperta, ma lo schema scelto non si è potuto ripristinare: "
            + "la sessione è in quello predefinito. L'istruzione non è stata eseguita: scegli di nuovo lo schema."),
    LOST_WRITE(
            "La connessione è caduta durante l'istruzione. L'esito è incerto e l'istruzione non è stata eseguita "
            + "di nuovo. Controlla i dati prima di ripeterla. ({0})"),
    COMMIT_ROLLED_BACK(
            "Il server ha annullato la transazione invece di confermarla, perché una sua istruzione era fallita: "
            + "le modifiche non ci sono. Correggi l'istruzione e ripetile."),
    TRANSACTION_FAILED(
            "Un'istruzione della transazione è fallita e il server rifiuta le altre: fai Rollback per ricominciare. "
            + "Le modifiche non confermate vanno perse. ({0})"),
    STATEMENT_CANCELLED("Istruzione annullata"),
    TIME_LIMIT(
            "Fermata da Deer Client: ha superato la durata massima di {0} secondi. Non c'è nessuna transazione aperta."),
    TIME_LIMIT_OPEN(
            "Fermata da Deer Client: ha superato la durata massima di {0} secondi. La transazione è ancora aperta, "
            + "con le modifiche di prima: decidi fra Commit e Rollback."),
    TIME_LIMIT_FAILED(
            "Fermata da Deer Client: ha superato la durata massima di {0} secondi. La transazione va annullata: "
            + "fai Rollback per continuare."),
    TIME_LIMIT_LOST(
            "Fermata da Deer Client: ha superato la durata massima di {0} secondi. La connessione si è chiusa e va "
            + "riaperta: le modifiche non confermate sono perse."),
    SESSION_STATE_LOST(
            "La connessione è stata chiusa e va riaperta: impostazioni di sessione e tabelle temporanee sono perse. "
            + "L'istruzione non è stata eseguita."),
    KEEP_ALIVE_LOST("Il keep-alive non ha ricevuto risposta: la connessione sembra caduta"),
    CLOSED_ON_REQUEST(
            "La connessione è stata chiusa su richiesta. L'istruzione in corso è stata interrotta e non è stata "
            + "eseguita di nuovo: se modificava dati, controlla se è arrivata al database prima di ripeterla."),
    CLOSED_AND_REOPENED(
            "La connessione è stata chiusa su richiesta ed è stata riaperta. L'istruzione in corso è stata "
            + "interrotta e non è stata eseguita di nuovo: se modificava dati, controlla se è arrivata al database "
            + "prima di ripeterla."),
    AND_CHANGES_LOST("{0} Le modifiche non confermate della transazione aperta sono andate perse."),
    ANALYZE_READ_ONLY(
            "La connessione «{0}» è in sola lettura: il piano con ANALYZE eseguirebbe davvero l'istruzione, che "
            + "modifica dati"),
    NO_PLAN_ROWS("Il piano di esecuzione non ha restituito righe"),
    APPLY_COUNT(
            "La modifica n. {0} ha toccato {1} righe invece di una. Verifica i dati prima di riprovare. SQL {2}"),
    ROW_CHANGED("La riga con {0} è cambiata da quando è stata letta: «{1}» era {2}, ora è {3}"),
    ROW_REPLACED("La riga con {0} non c'è più: la sua chiave ora trova un'altra riga"),
    SOURCE_CHANGED("«{0}» o i suoi oggetti associati sono cambiati dopo l'anteprima. Chiudi l'anteprima e riprova."),
    SOURCE_NOT_RECREATED("Non è stato possibile ricreare tutti gli oggetti associati a «{0}»."),
    MAYBE_CHANGED("{0} (la riga è stata cambiata o cancellata da altri?)"),
    NOT_EXPORTABLE("L'istruzione non restituisce righe da esportare"),
    EXPORT_CANCELLED("Esportazione annullata"),
    WRITE_FAILED("Scrittura dei dati non riuscita: {0}"),
    NO_IMPORT_COLUMNS("Indica almeno una colonna da importare"),
    IMPORT_CANCELLED("Importazione annullata: nessuna riga è stata inserita"),
    CANCELLED_ROWS_KEPT(
            "Scrittura annullata. Il server qui scrive solo in auto-commit: le righe già scritte restano."),
    ROWS_KEPT("{0} Il server qui scrive solo in auto-commit: le righe già scritte prima dell'errore restano."),
    IMPORT_ROW("Riga {0}: {1}"),
    NO_SAVEPOINT_ROLLBACK("{0} Il driver non permette i savepoint: l'intera transazione aperta è stata annullata."),
    ROLLED_BACK_BY_DATABASE(
            "Il database ha chiuso da solo la transazione aperta: le modifiche non confermate sono state "
            + "annullate. ({0})"),
    COMMITTED_BY_DATABASE(
            "{0}\nL'istruzione non è riuscita, ma ha confermato le modifiche che erano in sospeso: un rollback non le "
            + "annulla più."),
    CHANGE_PENDING("C'è già una modifica in attesa di commit o rollback"),
    NO_SESSION_LIST("{0} non ha un elenco delle sessioni"),
    CANNOT_CANCEL_SESSION("{0} non permette di interrompere un'istruzione"),
    CANNOT_END_SESSION("{0} non permette di chiudere una sessione"),
    COMPARE_ONLY_READS("Il confronto dei dati accetta solo letture: {0}"),
    COMPARE_NO_KEY("Indica almeno una colonna chiave per confrontare le righe"),
    COMPARE_KEY_MISSING("La colonna chiave «{0}» non c'è in tutte e due le parti"),
    COMPARE_CANCELLED("Confronto annullato"),
    COMPARE_DUPLICATE_KEY(
            "La parte {0} ha più righe con la chiave {1}: scegli colonne chiave che identificano una riga sola"),
    COMPARE_UNORDERED(
            "La parte {0} restituisce le chiavi fuori ordine ({1} prima di {2}): i due database ordinano il testo "
            + "in modo diverso. Usa chiavi numeriche o la stessa collation nelle due parti"),
    SIDE_LEFT("sinistra"),
    SIDE_RIGHT("destra"),
    NOTHING_CHANGES("La modifica non cambia nessuna colonna"),
    DEFAULT_IN_UPDATE_UNSUPPORTED("Questo database non permette di impostare DEFAULT su righe esistenti"),
    NO_COLUMN_IN("La colonna «{0}» non esiste in «{1}»"),
    NO_COLUMN_IN_TABLE("La colonna «{0}» non esiste nella tabella «{1}»"),
    NO_ROW_IDENTITY(
            "La tabella «{0}» non ha una chiave primaria né un indice UNIQUE su colonne NOT NULL: le sue righe non "
            + "si possono identificare, quindi non si possono modificare né cancellare."),
    KEY_VALUE_MISSING("Manca il valore della colonna chiave «{0}»"),
    KEY_NOT_DEFAULT("La colonna chiave «{0}» non può valere DEFAULT"),
    VALUE_NOT_KEPT("Il valore «{0}» cambierebbe nella colonna «{1}» della nuova tabella: il tipo {2} non lo tiene "
            + "com'è"),
    DECIMALS_NOT_KEPT("Il valore «{0}» ha più decimali di secondo di quanti ne tiene la colonna «{1}» di tipo {2}"),
    INVALID_VALUE("Il valore «{0}» non è valido per la colonna «{1}» di tipo {2}"),
    BINARY_PREVIEW("Il valore binario della colonna «{0}» è un'anteprima troncata e non si può usare in una "
            + "modifica"),
    VALUE_NOT_READ("Il valore della colonna «{0}» non è stato letto e non si può usare in una modifica"),
    TEXT_TOO_LARGE("Un testo è troppo grande da esportare: {0} caratteri"),
    BINARY_TOO_LARGE("Il valore binario della colonna «{0}» è troppo grande da esportare: {1} byte"),
    SEARCH_EMPTY("Scrivi il testo da cercare"),
    SEARCH_CANCELLED("Ricerca annullata"),
    DRY_NOTHING("Non c'è nessuna istruzione da provare"),
    DRY_GLOBAL_READ_ONLY("«Solo lettura» è acceso: la prova eseguirebbe comunque le istruzioni, prima di "
            + "annullarle"),
    DRY_READ_ONLY(
            "La connessione «{0}» è in sola lettura: la prova eseguirebbe comunque le istruzioni, prima di "
                    + "annullarle"),
    DRY_TRANSACTION("Lo script contiene un'istruzione di transazione ({0}): la prova non potrebbe annullare tutto"),
    DRY_SCHEMA(
            "Su {0} le istruzioni di schema confermano da sole la transazione: la prova di «{1}» non si potrebbe "
            + "annullare"),
    DRY_NO_SAVEPOINT(
            "Il driver non permette i savepoint: la prova annullerebbe tutta la transazione aperta. Conferma o "
            + "annulla la transazione e riprova."),
    DRY_CANCELLED("Prova annullata"),
    RESTORE_NOT_SIMPLE("Non è una modifica di una sola tabella che si possa copiare: dopo non si potrà rimettere com'era"),
    RESTORE_NO_KEY("La tabella «{0}» non ha una chiave primaria: dopo non si potrà rimettere com'era"),
    RESTORE_KEY_CHANGED("L'istruzione cambia la chiave primaria di «{0}»: dopo non si potrà rimettere com'era"),
    RESTORE_TOO_MANY_ROWS("L'istruzione tocca più di {0} righe: dopo non si potrà rimettere com'era"),
    RESTORE_TOO_BIG("Le righe toccate superano {0} MB: dopo non si potrà rimettere com'era"),
    RESTORE_READ_FAILED("Le righe non si sono potute copiare ({0}): dopo non si potrà rimettere com'era"),
    KEYSET_NOT_IN_RESULT("La colonna chiave «{0}» non è nel risultato"),
    KEYSET_EMPTY("La colonna chiave «{0}» è vuota"),
    NATIVE_DATABASE_NAME("Il nome del database non può contenere «=» o «://» per uno strumento esterno"),
    NATIVE_DASH("Il valore di «{0}» non può cominciare con «-» per uno strumento esterno"),
    FIELD_SERVER("server"),
    FIELD_USER("utente"),
    FIELD_DATABASE("database"),
    TOOL_CANCELLED("Annullato"),
    COPY_CANCELLED("Copia annullata"),
    COPY_CANCELLED_NOTHING("Copia annullata: nessuna riga è stata inserita"),
    COPY_SOURCE_FAILED("Lettura dell'origine non riuscita: {0}"),
    COPY_STOPPED("Copia interrotta"),
    CLOB_UNREADABLE("Impossibile leggere il CLOB"),
    SIMULATION_ON(SimulationMode.REFUSAL);

    private final String italian;

    EngineProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "engine";
    }
}
