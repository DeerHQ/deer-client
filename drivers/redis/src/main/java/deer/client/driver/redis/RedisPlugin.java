package deer.client.driver.redis;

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
import java.net.URI;
import java.net.URISyntaxException;
import java.security.GeneralSecurityException;
import java.util.Optional;
import javax.net.ssl.SSLContext;
import redis.clients.jedis.Connection;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.DefaultRedisCredentials;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.RedisProtocol;
import redis.clients.jedis.exceptions.JedisException;

/**
 * Redis con Jedis (MIT), incluso nel pacchetto: una connessione sola per
 * spazio di lavoro, sul database scelto dal numero nel campo database.
 *
 * <p>Server e porta dal profilo, oppure un indirizzo {@code redis://} o
 * {@code rediss://} scritto a mano, senza password: l'utente (ACL) sta nel suo
 * campo, la password nell'archivio del sistema. TLS dalle impostazioni SSL del
 * profilo ({@link TlsContexts}) o da {@code rediss://}.
 */
public final class RedisPlugin implements NoSqlPlugin {

    /** Dove collegarsi, letto dal profilo. */
    record Target(String host, int port, int database, boolean tls, String user) {}

    @Override
    public String id() {
        return "redis";
    }

    @Override
    public String displayName() {
        return "Redis";
    }

    @Override
    public int defaultPort() {
        return 6379;
    }

    @Override
    public NoSqlModel model() {
        return NoSqlModel.KEY_VALUE;
    }

    @Override
    public String databaseHint() {
        return "0";
    }

    @Override
    public String address(ConnectionProfile p) {
        try {
            Target t = target(p);
            return (t.tls() ? "rediss://" : "redis://") + t.host() + ":" + t.port() + "/" + t.database();
        } catch (DatabaseException e) {
            return p.customUrl();
        }
    }

    static Target target(ConnectionProfile p) throws DatabaseException {
        boolean tls = TlsContexts.enabled(p.options().ssl());
        String host = p.host().isEmpty() ? "localhost" : p.host();
        int port = p.port() == 0 ? 6379 : p.port();
        String db = p.database();
        String user = p.user();
        if (!p.customUrl().isEmpty()) {
            URI uri;
            try {
                uri = new URI(p.customUrl());
            } catch (URISyntaxException e) {
                // Il messaggio di Java riporta l'indirizzo per intero, password compresa: né quello né la causa.
                throw new ExplainedDatabaseException(Explanation.of(RedisProblem.INVALID_ADDRESS,
                        Math.max(0, e.getIndex()) + 1));
            }
            String scheme = Optional.ofNullable(uri.getScheme()).orElse("");
            if (!scheme.equals("redis") && !scheme.equals("rediss")) {
                throw new ExplainedDatabaseException(Explanation.of(RedisProblem.SCHEME));
            }
            if (uri.getRawUserInfo() != null && uri.getRawUserInfo().contains(":")) {
                throw new ExplainedDatabaseException(Explanation.of(DbProblem.PASSWORD_IN_ADDRESS));
            }
            if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty() && user.isEmpty()) {
                user = uri.getUserInfo();
            }
            tls = tls || scheme.equals("rediss");
            host = uri.getHost() == null ? host : uri.getHost();
            port = uri.getPort() > 0 ? uri.getPort() : port;
            String path = Optional.ofNullable(uri.getPath()).orElse("").replace("/", "");
            if (db.isEmpty() && !path.isEmpty()) {
                db = path;
            }
        }
        int index;
        try {
            index = db.isEmpty() ? 0 : Integer.parseInt(db.strip());
        } catch (NumberFormatException e) {
            throw new ExplainedDatabaseException(Explanation.of(RedisProblem.DATABASE_NOT_NUMBER, db), e);
        }
        if (index < 0) {
            throw new ExplainedDatabaseException(Explanation.of(RedisProblem.DATABASE_NEGATIVE));
        }
        return new Target(host, port, index, tls, user);
    }

    private static int timeoutMillis(ConnectionProfile profile) {
        return (profile.options().connectTimeoutSeconds() > 0 ? profile.options().connectTimeoutSeconds()
                : 10) * 1000;
    }

    /**
     * La configurazione di Jedis. Il protocollo è RESP2, la forma di risposta che {@link RedisStore} legge e che
     * {@code redis-cli} mostra: senza dirlo Jedis chiede RESP3, dove un hash e i punteggi arrivano in un'altra
     * forma.
     */
    static JedisClientConfig config(Target t, Secret password, int timeout) {
        DefaultJedisClientConfig.Builder config = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(timeout)
                .socketTimeoutMillis(Math.max(timeout, 60_000))
                .database(t.database())
                .clientName("deer-client")
                .protocol(RedisProtocol.RESP2);
        if (password != null && !password.isEmpty()) {
            config.credentials(new DefaultRedisCredentials(t.user().isEmpty() ? null : t.user(),
                    password.chars().clone()));
        } else if (!t.user().isEmpty()) {
            config.user(t.user());
        }
        return config.build();
    }

    @Override
    public NoSqlConnection open(ConnectionProfile profile, Secret password) throws DatabaseException {
        Target t = target(profile);
        int timeout = timeoutMillis(profile);
        JedisClientConfig config = config(t, password, timeout);
        Connection connection;
        try {
            if (t.tls()) {
                SslSettings ssl = profile.options().ssl();
                SSLContext ctx = TlsContexts.enabled(ssl) ? TlsContexts.context(ssl).orElseThrow()
                        : SSLContext.getDefault();
                // Con rediss:// e nessuna modalità SSL scelta: le CA del sistema e il nome verificato.
                boolean verify = TlsContexts.verifyHostname(ssl) || !TlsContexts.enabled(ssl);
                connection = new Connection(new TlsSocketFactory(t.host(), t.port(), ctx, verify, timeout),
                        config);
            } else {
                connection = new Connection(new HostAndPort(t.host(), t.port()), config);
            }
            connection.connect();
        } catch (IOException | GeneralSecurityException e) {
            throw new ExplainedDatabaseException(Explanation.of(DbProblem.TLS, Explanation.detail(e)), e);
        } catch (JedisException e) {
            throw new DatabaseException(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage(), e);
        }
        RedisStore store = new RedisStore(new JedisTransport(connection), profile.readOnly());
        try {
            store.serverVersion();
            return store;
        } catch (DatabaseException | RuntimeException e) {
            store.close();
            throw e;
        }
    }
}
