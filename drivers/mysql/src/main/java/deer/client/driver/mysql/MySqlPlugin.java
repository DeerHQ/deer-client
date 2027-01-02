package deer.client.driver.mysql;

import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

/**
 * MySQL con MySQL Connector/J. Il driver è sotto GPLv2 con la Universal FOSS
 * Exception: non si distribuisce con l'applicazione, si scarica da Maven
 * Central dopo che l'utente ha visto la licenza.
 */
public final class MySqlPlugin extends MySqlFamilyPlugin {
    /** ER_CANT_CHANGE_TX_CHARACTERISTICS: c'è una transazione aperta. */
    private static final int TRANSACTION_IN_PROGRESS = 1568;

    static final MavenArtifact CONNECTOR_J = new MavenArtifact("com.mysql", "mysql-connector-j", "26.10.0",
            "cef70caf532833c9ab8f41f74773ce22c08bf503fad215c9c2ee1e9db87e759e", 2_618_793L,
            "GNU General Public License v2 con Universal FOSS Exception v1.0",
            "https://oss.oracle.com/licenses/universal-foss-exception/");

    @Override
    public String id() {
        return "mysql";
    }

    @Override
    public String displayName() {
        return "MySQL";
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(CONNECTOR_J, "com.mysql.cj.jdbc.Driver");
    }

    /** Connector/J dà «NO ACTION» come «RESTRICT»: per InnoDB sono la stessa cosa. */
    @Override
    String foreignKeyRule(String column) {
        return ruleCase(column, java.sql.DatabaseMetaData.importedKeyRestrict);
    }

    @Override
    String urlScheme() {
        return "mysql";
    }

    /**
     * {@code EXPLAIN}; con {@code analyze}, {@code EXPLAIN ANALYZE} (MySQL
     * 8.0.18 e successivi), che esegue l'istruzione e mostra i tempi. Su un
     * server più vecchio il database risponde con un errore di sintassi.
     */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of((analyze ? "EXPLAIN ANALYZE " : "EXPLAIN ") + DatabasePlugin.stripTerminator(sql));
    }

    /**
     * {@code sslMode} di Connector/J. CA e certificato del client si danno
     * come keystore (JKS o PKCS12): {@code trustCertificateKeyStoreUrl} e
     * {@code clientCertificateKeyStoreUrl}.
     */
    @Override
    public java.util.Map<String, String> sslProperties(deer.client.core.SslSettings ssl) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        switch (ssl.mode()) {
            case DEFAULT -> {
                return java.util.Map.of();
            }
            case DISABLE -> out.put("sslMode", "DISABLED");
            case REQUIRE -> out.put("sslMode", "REQUIRED");
            case VERIFY_CA -> out.put("sslMode", "VERIFY_CA");
            case VERIFY_FULL -> out.put("sslMode", "VERIFY_IDENTITY");
        }
        if (ssl.mode() != deer.client.core.SslMode.DISABLE) {
            if (!ssl.caCertificate().isEmpty()) {
                out.put("trustCertificateKeyStoreUrl", java.nio.file.Path.of(ssl.caCertificate()).toUri().toString());
            }
            if (!ssl.clientCertificate().isEmpty()) {
                out.put("clientCertificateKeyStoreUrl",
                        java.nio.file.Path.of(ssl.clientCertificate()).toUri().toString());
            }
        }
        return java.util.Map.copyOf(out);
    }

    /** Connector/J passa da un proxy SOCKS da sé. */
    @Override
    public java.util.Map<String, String> socksProperties(String host, int port) {
        return java.util.Map.of("socksProxyHost", host, "socksProxyPort", String.valueOf(port));
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    /** Gli URL di Connector/J, anche con il record DNS SRV; MariaDB riconosce anch'esso {@code jdbc:mysql:}. */
    @Override
    public java.util.List<String> urlPrefixes() {
        return List.of("jdbc:mysql:", "jdbc:mysql+srv:");
    }

    /**
     * Lo schema degli URL ({@code mysql://}, {@code mysql2://} di Rails), gli
     * id dei driver di DBeaver ({@code mysql8}, {@code mysql5}) e di DataGrip
     * ({@code mysql.8}, {@code mysql.5}).
     */
    @Override
    public List<String> knownNames() {
        return List.of("mysql", "mysql2", "mysql8", "mysql5", "mysql.8", "mysql.5", "mysql-connector-j");
    }

    @Override
    public List<String> dockerImages() {
        return List.of("mysql", "mysql/mysql-server", "container-registry.oracle.com/mysql/community-server",
                "mysql/community-server", "bitnami/mysql", "percona", "percona/percona-server");
    }

    // ---------------------------------------------------------------------
    // Password scaduta

    /**
     * {@code disconnectOnExpiredPasswords=false}: con la password scaduta
     * Connector/J non chiude la connessione e il server la apre in modalità
     * «sandbox», dove si può solo cambiare la password.
     * {@code useLocalSessionState=true}: prima di ogni istruzione il driver
     * chiede al server se la sessione è in sola lettura, e nella sandbox anche
     * quella domanda è rifiutata con l'errore 1820; così risponde da sé.
     */
    @Override
    public java.util.Map<String, String> changePasswordProperties(char[] newPassword) {
        return java.util.Map.of("disconnectOnExpiredPasswords", "false", "useLocalSessionState", "true");
    }

    /**
     * {@code ALTER USER USER() IDENTIFIED BY '<nuova>'} (MySQL 5.7.6 e
     * successivi): {@code USER()} è l'utente della sessione, così non serve
     * sapere da quale host il server l'ha riconosciuto. La password va in un
     * letterale con apici e barre rovesciate raddoppiati.
     */
    @Override
    public java.util.Optional<String> changePasswordSql(String user, char[] newPassword) {
        return java.util.Optional.of("ALTER USER USER() IDENTIFIED BY " + stringLiteral(new String(newPassword)));
    }

    /**
     * MySQL Connector/J 26.10.0 legge tutto il risultato alla prima riga.
     * Legge a blocchi solo in due casi, e il plugin non ne accende nessuno:
     * con {@code fetchSize = Integer.MIN_VALUE} (una riga alla volta) la
     * connessione resta occupata finché il risultato non è letto o chiuso, e
     * chiuderlo vuol dire leggere tutte le righe rimaste; con la proprietà
     * {@code useCursorFetch=true} il driver accende anche
     * {@code useServerPrepStmts} per tutta la connessione
     * ({@code JdbcPropertySetImpl}) e ogni istruzione con fetch size passa per
     * un'istruzione preparata sul server ({@code StatementImpl.useServerFetch}).
     * Misurato con 20 ms di andata e ritorno: con {@code useCursorFetch} la
     * prima pagina costa 3 viaggi invece di 1 (98-103 ms invece di 60-74) e
     * ogni istruzione breve dopo 3 viaggi invece di 1 (70 ms invece di 24).
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.NEVER;
        }

        @Override
        public String toString() {
            return "FetchStrategy MySQL";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: Connector/J le
     * ignora senza cursori, e non costano niente.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    /**
     * Senza permessi in più il server lo dice solo rifiutando di cambiare l'isolamento della prossima transazione
     * mentre ce n'è una aperta. Il valore è quello che la sessione ha già, quindi se riesce non cambia niente.
     */
    @Override
    public Optional<Boolean> uncommittedChanges(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("SET @@transaction_isolation = @@session.transaction_isolation");
            return Optional.of(false);
        } catch (SQLException e) {
            if (e.getErrorCode() == TRANSACTION_IN_PROGRESS) {
                return Optional.of(true);
            }
            throw e;
        }
    }

    @Override
    public java.util.Optional<String> lockTimeoutStatement(int seconds) {
        return java.util.Optional.of("SET SESSION lock_wait_timeout = " + seconds);
    }

    @Override
    public java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.EnumSet.allOf(deer.client.core.SignIn.Kind.class);
    }

    /** Il gettone viaggia come password: solo dentro una connessione cifrata e verificata. */
    @Override
    public void applyToken(java.util.Properties props, String token) {
        String mode = props.getProperty("sslMode", "PREFERRED");
        if (mode.equalsIgnoreCase("DISABLED") || mode.equalsIgnoreCase("PREFERRED")) {
            props.setProperty("sslMode", "VERIFY_IDENTITY");
        }
        props.setProperty("password", token);
    }

    @Override
    public java.util.List<String> versionTypes(int majorVersion) {
        java.util.List<String> types = new java.util.ArrayList<>();
        if (majorVersion >= 8) {
            types.add("JSON");
        }
        if (majorVersion >= 9) {
            types.add("VECTOR(3)");
        }
        return types;
    }

    @Override
    public java.util.List<deer.client.db.VersionTarget> targetVersions() {
        return java.util.List.of(
                new deer.client.db.VersionTarget("5.7", 5, 7),
                new deer.client.db.VersionTarget("8.0", 8, 0),
                new deer.client.db.VersionTarget("8.4", 8, 4),
                new deer.client.db.VersionTarget("9", 9, 0));
    }

    @Override
    public java.util.List<deer.client.db.VersionFeature> versionFeatures() {
        return java.util.List.of(
                new deer.client.db.VersionFeature("CHECK",
                        "\\bCHECK\\s*\\(", new deer.client.db.VersionTarget("8.0", 8, 0)),
                new deer.client.db.VersionFeature("INVISIBLE",
                        "\\bINVISIBLE\\b", new deer.client.db.VersionTarget("8.0", 8, 0)),
                new deer.client.db.VersionFeature("utf8mb4_0900",
                        "\\butf8mb4_0900\\w*", new deer.client.db.VersionTarget("8.0", 8, 0)),
                new deer.client.db.VersionFeature("VECTOR",
                        "\\bVECTOR\\s*\\(", new deer.client.db.VersionTarget("9", 9, 0)));
    }

    @Override
    public java.util.List<String> spaceClauses() {
        return java.util.List.of(
                "\\bROW_FORMAT\\s*=\\s*\\w+",
                "\\bKEY_BLOCK_SIZE\\s*=\\s*\\d+",
                "\\bSTATS_(?:PERSISTENT|AUTO_RECALC|SAMPLE_PAGES)\\s*=\\s*\\w+");
    }

    @Override
    public java.util.Optional<deer.client.db.DatabaseCopy> databaseCopy() {
        return java.util.Optional.of(new MySqlDatabaseCopy());
    }
}
