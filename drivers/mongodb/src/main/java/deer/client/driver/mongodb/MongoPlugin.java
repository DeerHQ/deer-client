package deer.client.driver.mongodb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCredential;
import com.mongodb.ServerAddress;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import deer.client.core.ClearSecrets;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.core.SslSettings;
import deer.client.db.DatabaseException;
import deer.client.db.DbProblem;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlModel;
import deer.client.db.nosql.NoSqlPlugin;
import deer.client.db.nosql.TlsContexts;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;

/**
 * MongoDB con il driver Java ufficiale (Apache-2.0), incluso nel pacchetto.
 *
 * <p>Server e porta dal profilo, oppure un indirizzo {@code mongodb://} o
 * {@code mongodb+srv://} scritto a mano (campo URL), senza credenziali:
 * l'utente sta nel suo campo, la password nell'archivio del sistema. Le
 * proprietà del profilo {@code authSource}, {@code authMechanism},
 * {@code replicaSet} e {@code appName} vanno al driver. TLS dalle
 * impostazioni SSL del profilo ({@link TlsContexts}).
 */
public final class MongoPlugin implements NoSqlPlugin {
    static final List<String> PROPERTIES = List.of("authSource", "authMechanism", "replicaSet", "appName");

    @Override
    public String id() {
        return "mongodb";
    }

    @Override
    public String displayName() {
        return "MongoDB";
    }

    @Override
    public int defaultPort() {
        return 27017;
    }

    @Override
    public NoSqlModel model() {
        return NoSqlModel.DOCUMENTS;
    }

    @Override
    public String databaseHint() {
        return "test";
    }

    @Override
    public String address(ConnectionProfile p) {
        if (!p.customUrl().isEmpty()) {
            return p.customUrl();
        }
        return "mongodb://" + (p.host().isEmpty() ? "localhost" : p.host()) + ":"
                + (p.port() == 0 ? defaultPort() : p.port()) + "/" + p.database();
    }

    @Override
    public NoSqlConnection open(ConnectionProfile profile, Secret password) throws DatabaseException {
        MongoClientSettings settings = settings(profile, password);
        MongoClient client = MongoClients.create(settings);
        try {
            MongoStore store = new MongoStore(client, database(profile), profile.readOnly());
            store.serverVersion(); // la prima chiamata scopre se server e credenziali vanno
            return store;
        } catch (DatabaseException | RuntimeException e) {
            client.close();
            throw e;
        }
    }

    /** Il database del profilo, o quello dell'indirizzo scritto a mano. */
    static String database(ConnectionProfile p) {
        if (!p.database().isEmpty()) {
            return p.database();
        }
        if (!p.customUrl().isEmpty()) {
            String db = new ConnectionString(p.customUrl()).getDatabase();
            return db == null ? "" : db;
        }
        return "";
    }

    /**
     * Un indirizzo che il driver non legge. Il suo messaggio può riportarne un pezzo: se l'indirizzo può
     * portare una password non si ripete, e non resta nemmeno come causa.
     */
    private static DatabaseException invalidAddress(String url, IllegalArgumentException e) {
        return url.contains("@") || ClearSecrets.inUrl(url)
                ? new ExplainedDatabaseException(Explanation.of(MongoProblem.INVALID_ADDRESS))
                : new ExplainedDatabaseException(Explanation.of(MongoProblem.INVALID_ADDRESS_BECAUSE,
                        String.valueOf(e.getMessage())), e);
    }

    /** Le impostazioni del driver; la password resta in un {@code char[]} del driver, mai in un testo. */
    static MongoClientSettings settings(ConnectionProfile p, Secret password) throws DatabaseException {
        MongoClientSettings.Builder b = MongoClientSettings.builder();
        Map<String, String> props = p.properties();
        if (!p.customUrl().isEmpty()) {
            ConnectionString cs;
            try {
                cs = new ConnectionString(p.customUrl());
            } catch (IllegalArgumentException e) {
                throw invalidAddress(p.customUrl(), e);
            }
            if (cs.getPassword() != null) {
                throw new ExplainedDatabaseException(Explanation.of(DbProblem.PASSWORD_IN_ADDRESS));
            }
            b.applyConnectionString(cs);
        } else {
            String host = p.host().isEmpty() ? "localhost" : p.host();
            int port = p.port() == 0 ? 27017 : p.port();
            b.applyToClusterSettings(c -> c.hosts(List.of(new ServerAddress(host, port))));
            if (props.containsKey("replicaSet")) {
                b.applyToClusterSettings(c -> c.requiredReplicaSetName(props.get("replicaSet")));
            }
        }
        if (props.containsKey("appName")) {
            b.applicationName(props.get("appName"));
        } else {
            b.applicationName("Deer Client");
        }
        if (!p.user().isEmpty()) {
            String source = props.getOrDefault("authSource", "admin");
            char[] chars = password == null ? new char[0] : password.chars().clone();
            MongoCredential cred = switch (props.getOrDefault("authMechanism", "").toUpperCase(java.util.Locale.ROOT)) {
                case "SCRAM-SHA-1" -> MongoCredential.createScramSha1Credential(p.user(), source, chars);
                case "SCRAM-SHA-256" -> MongoCredential.createScramSha256Credential(p.user(), source, chars);
                case "PLAIN" -> MongoCredential.createPlainCredential(p.user(), source, chars);
                case "MONGODB-X509" -> MongoCredential.createMongoX509Credential(p.user());
                case "" -> MongoCredential.createCredential(p.user(), source, chars);
                default -> throw new ExplainedDatabaseException(Explanation.of(MongoProblem.AUTH_MECHANISM,
                        props.get("authMechanism")));
            };
            b.credential(cred);
        }
        SslSettings ssl = p.options().ssl();
        try {
            SSLContext ctx = TlsContexts.context(ssl).orElse(null);
            if (ctx != null) {
                b.applyToSslSettings(s -> s.enabled(true).context(ctx)
                        .invalidHostNameAllowed(!TlsContexts.verifyHostname(ssl)));
            }
        } catch (IOException | GeneralSecurityException e) {
            throw new ExplainedDatabaseException(Explanation.of(DbProblem.TLS, Explanation.detail(e)), e);
        }
        int timeout = p.options().connectTimeoutSeconds() > 0 ? p.options().connectTimeoutSeconds() : 10;
        b.applyToClusterSettings(c -> c.serverSelectionTimeout(timeout, TimeUnit.SECONDS));
        b.applyToSocketSettings(s -> s.connectTimeout(timeout, TimeUnit.SECONDS));
        return b.build();
    }
}
