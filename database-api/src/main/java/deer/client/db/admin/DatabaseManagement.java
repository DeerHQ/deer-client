package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * La gestione dei database e dei parametri del server di un motore. Un plugin la offre da
 * {@link AdminDialect#management()}. I metodi che scrivono SQL non lo eseguono: preparano un
 * {@link Change} che l'interfaccia mostra prima di eseguirlo. Quelli che leggono ricevono una
 * connessione aperta e non la chiudono.
 */
public interface DatabaseManagement {

    /** Le azioni su un database; il server può permetterne solo alcune (servizi gestiti). */
    enum Action {
        CREATE, RENAME, DROP, OFFLINE, ONLINE, SINGLE_USER, MULTI_USER, DETACH, ATTACH
    }

    /** Dove si scrive un parametro del server, per i motori che lo distinguono. */
    enum Scope {
        MEMORY, FILE, BOTH
    }

    /** Lo stato di un'impostazione. */
    enum State {
        /** Il valore configurato è quello in uso. */
        APPLIED,
        /** Configurata ma non in uso: serve un riavvio (o è scritta solo nel file dei parametri). */
        PENDING,
        /** Cambiata solo in memoria: al riavvio torna il valore del file. */
        MEMORY_ONLY
    }

    /**
     * Un database del server.
     *
     * @param system vero per i database di sistema, su cui non si agisce
     */
    record Database(String name, String state, String access, String recovery, String collation, String owner,
            boolean system) {
        /** Vero se è in linea. */
        public boolean online() {
            return "ONLINE".equalsIgnoreCase(state);
        }

        /** Vero se è a utente singolo. */
        public boolean singleUser() {
            return "SINGLE_USER".equalsIgnoreCase(access);
        }
    }

    /**
     * Una proprietà di un database o un parametro del server.
     *
     * @param id il nome che le dà il motore
     * @param value il valore configurato
     * @param inUse il valore in uso
     * @param choices i valori ammessi; vuota se si scrive a mano
     * @param restart vero se un cambio vale solo dal prossimo avvio
     */
    record Setting(String id, String value, String inUse, List<String> choices, boolean editable, boolean restart,
            State state) {
        /** Normalizza i valori assenti. */
        public Setting {
            Objects.requireNonNull(id, "id");
            value = value == null ? "" : value;
            inUse = inUse == null ? "" : inUse;
            choices = choices == null ? List.of() : List.copyOf(choices);
        }

        /** Una riga che si legge soltanto. */
        public static Setting info(String id, String value) {
            return new Setting(id, value, value, List.of(), false, false, State.APPLIED);
        }
    }

    /** Una sessione che un'azione chiuderà. */
    record Session(String id, String user, String program, String state) {}

    /** Un database da creare; i campi vuoti lasciano fare al server. */
    record NewDatabase(String name, String owner, String collation, String dataFile, String logFile,
            String recovery) {}

    /**
     * Una modifica da mostrare e poi eseguire.
     *
     * @param inverse le istruzioni che riportano com'era; vuota se non si torna indietro
     * @param restart vero se serve un riavvio del server
     * @param closesSessions vero se chiude le sessioni aperte sul database
     * @param warning un avviso, o {@link DbText#NONE}
     */
    record Change(List<AdminStatement> statements, List<AdminStatement> inverse, boolean restart,
            boolean closesSessions, Explanation warning) {
        /** Copia le liste. */
        public Change {
            statements = List.copyOf(statements);
            inverse = inverse == null ? List.of() : List.copyOf(inverse);
            warning = warning == null ? DbText.NONE.text() : warning;
        }
    }

    /** Vero se il motore ha database che si gestiscono da qui. */
    default boolean managesDatabases() {
        return false;
    }

    /** Le azioni che questo server permette. */
    default Set<Action> actions(Connection connection) throws SQLException {
        return Set.of();
    }

    /** I permessi che mancano a chi è collegato: senza, le modifiche falliscono. */
    default List<Explanation> missingPermissions(Connection connection) throws SQLException {
        return List.of();
    }

    /** I database del server, in ordine di nome. */
    default List<Database> databases(Connection connection) throws SQLException {
        return List.of();
    }

    /** Le proprietà di un database. */
    default List<Setting> properties(Connection connection, String database) throws SQLException {
        return List.of();
    }

    /** I file di un database, per ricollegarlo dopo averlo scollegato. */
    default List<String> files(Connection connection, String database) throws SQLException {
        return List.of();
    }

    /** Informazioni e parametri del server. */
    default List<Setting> serverSettings(Connection connection) throws SQLException {
        return List.of();
    }

    /** Le sessioni, oltre a questa, che stanno usando il database. */
    default List<Session> sessions(Connection connection, String database) throws SQLException {
        return List.of();
    }

    /** Crea un database. */
    default Change create(NewDatabase database) {
        throw new UnsupportedOperationException();
    }

    /**
     * Un'azione su un database esistente.
     *
     * @param newName il nome nuovo, solo per {@link Action#RENAME}
     * @param files i file del database: per {@link Action#ATTACH} quelli da collegare, per
     *     {@link Action#DETACH} quelli letti ora, che servono al comando inverso
     */
    default Change act(Action action, Database database, String newName, List<String> files) {
        throw new UnsupportedOperationException();
    }

    /** Cambia una proprietà di un database. */
    default Change alter(String database, Setting property, String newValue) {
        throw new UnsupportedOperationException();
    }

    /** Vero se per un parametro del server si sceglie dove scriverlo. */
    default boolean hasScopes() {
        return false;
    }

    /** Le istanze di un cluster; vuota dove il motore non ne ha o ne ha una sola. */
    default List<String> instances(Connection connection) throws SQLException {
        return List.of();
    }

    /**
     * Come {@link #set(Setting, String, Scope)}, per una sola istanza.
     *
     * @param instance una di {@link #instances}, o vuota per tutte
     */
    default Change set(Setting parameter, String newValue, Scope scope, String instance) {
        return set(parameter, newValue, scope);
    }

    /** Cambia un parametro del server; {@code scope} conta solo se {@link #hasScopes()}. */
    default Change set(Setting parameter, String newValue, Scope scope) {
        throw new UnsupportedOperationException();
    }
}
