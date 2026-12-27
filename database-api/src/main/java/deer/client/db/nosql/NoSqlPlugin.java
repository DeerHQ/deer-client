package deer.client.db.nosql;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.DatabaseException;

/**
 * Tutto ciò che è specifico di un motore non SQL. È la sorella di
 * {@link deer.client.db.DatabasePlugin}: niente JDBC, niente SQL, ma lo
 * stesso profilo di connessione e la stessa regola, il resto
 * dell'applicazione non nomina mai il motore. Le implementazioni si trovano
 * con {@link java.util.ServiceLoader} (ADR 0026).
 */
public interface NoSqlPlugin {

    /** Identificatore stabile, salvato nei profili, diverso da quello di ogni {@code DatabasePlugin}. */
    String id();

    String displayName();

    /** La porta predefinita del server. */
    int defaultPort();

    NoSqlModel model();

    /**
     * L'indirizzo del profilo da mostrare, senza credenziali: per esempio
     * {@code schema://server:porta/database}.
     */
    String address(ConnectionProfile profile);

    /**
     * Che cosa scrivere nel campo database del profilo: un suggerimento da
     * mostrare, vuoto se il campo non serve.
     */
    default String databaseHint() {
        return "";
    }

    /**
     * Apre la connessione. La password arriva dall'archivio credenziali e non
     * si conserva: il plugin la passa al driver e non la scrive altrove.
     * Con {@link ConnectionProfile#readOnly()} la connessione rifiuta ogni
     * scrittura, qualunque cosa chieda l'interfaccia.
     *
     * @param profile il profilo, già con la sola lettura della policy applicata
     * @param password la password, vuota se non serve
     * @return un {@link DocumentStore} o un {@link KeyValueStore}, secondo {@link #model()}
     */
    NoSqlConnection open(ConnectionProfile profile, Secret password) throws DatabaseException;
}
