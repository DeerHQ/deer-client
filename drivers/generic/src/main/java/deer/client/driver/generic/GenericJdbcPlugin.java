package deer.client.driver.generic;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.sql.SqlFlavor;
import java.util.List;

/**
 * Un database qualunque con un driver JDBC scelto dall'utente: uno o più
 * file JAR sul disco, il nome della classe del driver e l'URL scritto a mano.
 * I JAR si caricano in un class loader isolato, come i driver scaricati. Il
 * dialetto è quello dello standard SQL.
 */
public final class GenericJdbcPlugin implements DatabasePlugin {
    /** Identificatore salvato nei profili. */
    public static final String ID = "generic";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "JDBC generico";
    }

    @Override
    public String sqlDialectName() {
        return "SQL standard (ANSI)";
    }

    @Override
    public int defaultPort() {
        return 0;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.STANDARD;
    }

    /** Senza profilo il driver non è noto: nessun JAR, nessuna classe. */
    @Override
    public DriverSource driverSource() {
        return new DriverSource.LocalJars(List.of(), "");
    }

    @Override
    public DriverSource driverSource(ConnectionProfile profile) {
        return new DriverSource.LocalJars(profile.options().driverJars(), profile.options().driverClass());
    }

    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        if (profile.customUrl().isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(GenericProblem.URL_REQUIRED));
        }
        return profile.customUrl();
    }

    @Override
    public boolean usesCatalogs() {
        return false;
    }

    /**
     * Il driver JDBC «generico» di DBeaver: una connessione che altri
     * strumenti aprono con un driver qualunque. Nessun URL, porta o immagine:
     * quelli restano dei plugin dei motori.
     */
    @Override
    public List<String> knownNames() {
        return List.of(ID);
    }
}
