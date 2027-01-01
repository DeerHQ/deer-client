package deer.client.driver.mysql;

import deer.client.db.DbText;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.MavenArtifact;
import deer.client.db.MetaKind;
import deer.client.db.NativeTool;
import deer.client.db.ObjectFolder;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MariaDB con MariaDB Connector/J. Il driver è sotto LGPL-2.1: non si
 * distribuisce con l'applicazione, si scarica da Maven Central dopo che
 * l'utente ha visto la licenza. Rispetto a MySQL ha le sequenze e chiede il
 * piano misurato con {@code ANALYZE}.
 */
public final class MariaDbPlugin extends MySqlFamilyPlugin {
    static final MavenArtifact CONNECTOR_J = new MavenArtifact("org.mariadb.jdbc", "mariadb-java-client", "3.5.11",
            "42604178b9e57ec08ee0035079961516f086e455d0141f0b22c6eff29fb2fff4", 793_387L, "LGPL-2.1-or-later",
            "https://spdx.org/licenses/LGPL-2.1-or-later.html");

    @Override
    public String id() {
        return "mariadb";
    }

    @Override
    public String displayName() {
        return "MariaDB";
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Download(CONNECTOR_J, "org.mariadb.jdbc.Driver");
    }

    /** MariaDB Connector/J tiene «NO ACTION» distinto da «RESTRICT». */
    @Override
    String foreignKeyRule(String column) {
        return ruleCase(column, java.sql.DatabaseMetaData.importedKeyNoAction);
    }

    /** {@code -838:59:59}. */
    @Override
    int timeLength() {
        return 10;
    }

    @Override
    String urlScheme() {
        return "mariadb";
    }

    /**
     * MariaDB non ha {@code VIEW_TABLE_USAGE}: i legami si cercano nel testo delle viste, dove il server scrive
     * ogni oggetto come {@code `schema`.`nome`}. Il testo di una vista senza il permesso {@code SHOW VIEW} è
     * vuoto, e i suoi legami mancano.
     */
    @Override
    public Optional<String> dependenciesQuery() {
        return Optional.of("SELECT v.TABLE_SCHEMA, v.TABLE_NAME, 'VIEW', 'USED_BY' "
                + "FROM (SELECT ? AS s, ? AS n) o JOIN information_schema.VIEWS v ON " + mentions("o.s", "o.n")
                + " WHERE NOT (BINARY v.TABLE_SCHEMA = BINARY o.s AND BINARY v.TABLE_NAME = BINARY o.n) "
                + "UNION ALL SELECT t.TABLE_SCHEMA, t.TABLE_NAME, CASE t.TABLE_TYPE WHEN 'VIEW' THEN 'VIEW' "
                + "WHEN 'SEQUENCE' THEN 'SEQUENCE' ELSE 'TABLE' END, 'USES' "
                + "FROM information_schema.VIEWS v JOIN information_schema.TABLES t ON "
                + mentions("t.TABLE_SCHEMA", "t.TABLE_NAME")
                + " WHERE v.TABLE_SCHEMA = ? AND v.TABLE_NAME = ? "
                + "AND NOT (t.TABLE_SCHEMA = v.TABLE_SCHEMA AND t.TABLE_NAME = v.TABLE_NAME) ORDER BY 4, 1, 2");
    }

    /**
     * Se il testo della vista {@code v} nomina l'oggetto, fra backtick o, con {@code ANSI_QUOTES}, fra virgolette
     * doppie. Il testo si cerca com'è: in un nome fra backtick una virgoletta è un carattere del nome.
     */
    private static String mentions(String schema, String name) {
        return "(" + mentions(schema, name, "'`'", "'``'") + " OR " + mentions(schema, name, "'\"'", "'\"\"'") + ")";
    }

    /** Il nome qualificato delimitato da {@code quote}, che dentro un nome si scrive {@code doubled}. */
    private static String mentions(String schema, String name, String quote, String doubled) {
        String dot = quote.equals("'`'") ? "'`.`'" : "'\".\"'";
        return "LOCATE(BINARY CONCAT(" + quote + ", REPLACE(" + schema + ", " + quote + ", " + doubled + "), " + dot
                + ", REPLACE(" + name + ", " + quote + ", " + doubled + "), " + quote
                + "), BINARY v.VIEW_DEFINITION) > 0";
    }

    /** Come MySQL, più le sequenze (MariaDB 10.3 e successivi). */
    @Override
    public List<ObjectFolder> extraFolders() {
        List<ObjectFolder> out = new ArrayList<>(super.extraFolders());
        out.add(new ObjectFolder(MetaKind.SEQUENCE, DbText.SEQUENCES.text(),
                "SELECT TABLE_NAME, '' FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? "
                        + "AND TABLE_TYPE = 'SEQUENCE' ORDER BY 1"));
        return List.copyOf(out);
    }

    /**
     * {@code EXPLAIN}; con {@code analyze}, {@code ANALYZE <istruzione>}, che
     * la esegue e aggiunge alle colonne del piano le righe e i tempi misurati.
     */
    @Override
    public List<String> explain(String sql, boolean analyze) {
        return List.of((analyze ? "ANALYZE " : "EXPLAIN ") + DatabasePlugin.stripTerminator(sql));
    }

    /**
     * {@code mariadb-dump}: le distribuzioni di MariaDB 11 non hanno più {@code mysqldump}, che nel {@code PATH} può
     * essere quello di MySQL, e quello non legge un server MariaDB.
     */
    @Override
    public Optional<NativeTool> backupTool() {
        return super.backupTool().map(t -> renamed(t, "mariadb-dump", MySqlText.MARIADB_DUMP));
    }

    /** {@code mariadb}, o {@code mysql} nelle versioni di prima. */
    @Override
    public Optional<NativeTool> restoreTool() {
        return super.restoreTool().map(t -> renamed(t, "mariadb", MySqlText.MARIADB));
    }

    private static NativeTool renamed(NativeTool tool, String name, MySqlText description) {
        return new NativeTool(name, tool.arguments(), tool.passwordVariable(), description.text(),
                List.of(tool.program()));
    }

    @Override
    public List<String> commonTypes() {
        List<String> out = new ArrayList<>(super.commonTypes());
        out.add("UUID");
        out.add("INET6");
        return List.copyOf(out);
    }

    /**
     * {@code sslMode} di MariaDB Connector/J, con la CA in PEM
     * ({@code serverSslCert}) e il keystore del client ({@code keyStore}).
     */
    @Override
    public java.util.Map<String, String> sslProperties(deer.client.core.SslSettings ssl) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        switch (ssl.mode()) {
            case DEFAULT -> {
                return java.util.Map.of();
            }
            case DISABLE -> out.put("sslMode", "disable");
            case REQUIRE -> out.put("sslMode", "trust");
            case VERIFY_CA -> out.put("sslMode", "verify-ca");
            case VERIFY_FULL -> out.put("sslMode", "verify-full");
        }
        if (ssl.mode() != deer.client.core.SslMode.DISABLE) {
            if (!ssl.caCertificate().isEmpty()) {
                out.put("serverSslCert", ssl.caCertificate());
            }
            if (!ssl.clientCertificate().isEmpty()) {
                out.put("keyStore", ssl.clientCertificate());
            }
        }
        return java.util.Map.copyOf(out);
    }

    /** MariaDB non ha {@code performance_schema.data_locks}: i lock di InnoDB da {@code information_schema}. */
    @Override
    public java.util.Optional<String> waitsQuery() {
        return java.util.Optional.of("SELECT CAST(r.trx_mysql_thread_id AS CHAR), "
                + "CAST(b.trx_mysql_thread_id AS CHAR), p.USER, '', COALESCE(b.trx_query, p.INFO), "
                + "TIMESTAMPDIFF(SECOND, b.trx_started, NOW()) FROM information_schema.INNODB_LOCK_WAITS w "
                + "JOIN information_schema.INNODB_TRX r ON r.trx_id = w.requesting_trx_id "
                + "JOIN information_schema.INNODB_TRX b ON b.trx_id = w.blocking_trx_id "
                + "LEFT JOIN information_schema.PROCESSLIST p ON p.ID = b.trx_mysql_thread_id");
    }

    @Override
    public java.util.Optional<String> progressQuery(String id) {
        return java.util.Optional.of("SELECT ROUND(PROGRESS) FROM information_schema.PROCESSLIST WHERE ID = "
                + deer.client.db.DatabasePlugin.numericSessionId(id) + " AND PROGRESS > 0");
    }

    @Override
    public java.util.Optional<String> locksQuery() {
        return java.util.Optional.of("SELECT l.lock_trx_id AS transazione, t.trx_mysql_thread_id AS sessione, "
                + "l.lock_table AS tabella, l.lock_index AS indice, l.lock_type AS tipo, l.lock_mode AS modalita, "
                + "t.trx_state AS stato, l.lock_data AS dati FROM information_schema.INNODB_LOCKS l "
                + "LEFT JOIN information_schema.INNODB_TRX t ON t.trx_id = l.lock_trx_id");
    }

    /** In MariaDB lo stato globale sta in {@code information_schema}. */
    @Override
    String globalStatusTable() {
        return "information_schema.GLOBAL_STATUS";
    }

    // ---------------------------------------------------------------------
    // Riconoscere una connessione scritta da altri

    /**
     * {@code jdbc:mariadb:} e anche {@code jdbc:mysql:}, che molti strumenti
     * usano per MariaDB: lo stesso URL lo riconosce MySQL, e chi importa chiede
     * all'utente. L'URL che il plugin costruisce usa sempre {@code jdbc:mariadb:}.
     */
    @Override
    public List<String> urlPrefixes() {
        return List.of("jdbc:mariadb:", "jdbc:mysql:");
    }

    /** Lo schema degli URL e l'id di DBeaver e DataGrip: {@code mariadb}. */
    @Override
    public List<String> knownNames() {
        return List.of("mariadb", "mariadb-java-client", "mariadb.3");
    }

    @Override
    public List<String> dockerImages() {
        return List.of("mariadb", "bitnami/mariadb", "mariadb/server", "linuxserver/mariadb");
    }

    // Password scaduta: MariaDB dà gli stessi codici di MySQL (1820, 1862), che
    // passwordExpired riconosce. Il cambio non si offre: il server apre la
    // sessione «sandbox» solo ai client che lo dichiarano, e non è documentato
    // che MariaDB Connector/J lo faccia e poi tolleri il rifiuto delle istruzioni
    // con cui prepara la sessione. Si lasciano i predefiniti (nessun meccanismo).

    /**
     * MariaDB Connector/J 3.5.11 con {@code fetchSize} maggiore di 0 crea un
     * {@code StreamingResult}: il server manda tutto, ma il driver legge dal
     * socket {@code fetchSize} righe alla volta (al più 16.384), in qualunque
     * stato dell'auto-commit; con 0 legge tutto subito
     * ({@code ClientMessage.readPacket}). Il prezzo: chiudere un risultato a
     * metà legge e scarta le righe rimaste, e un'altra istruzione sulla stessa
     * connessione mette in memoria le righe non ancora lette
     * ({@code fetchRemaining}). Nessuna proprietà.
     */
    static final deer.client.db.FetchStrategy FETCH = new deer.client.db.FetchStrategy() {
        @Override
        public ServerCursors serverCursors() {
            return ServerCursors.ALWAYS;
        }

        @Override
        public String toString() {
            return "FetchStrategy MariaDB";
        }
    };

    /**
     * Le righe per viaggio della strategia predefinita: con un valore
     * maggiore di 0 il driver legge il risultato man mano.
     */
    @Override
    public deer.client.db.FetchStrategy fetchStrategy() {
        return FETCH;
    }

    @Override
    public Optional<Boolean> uncommittedChanges(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery("SELECT @@in_transaction")) {
            return Optional.of(rs.next() && rs.getInt(1) != 0);
        }
    }
}
