package deer.client.driver.live;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.engine.testing.PluginConformanceTest.Capability;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Il motore vero su cui girano le prove di questo modulo, scelto con le
 * variabili d'ambiente:
 *
 * <ul>
 *   <li>{@code DEER_CLIENT_TEST_ENGINE}: l'identificatore del plugin, per esempio {@code mysql};
 *   <li>{@code DEER_CLIENT_TEST_ENGINE_URL}: {@code motore://utente@host:porta/database}, senza password;
 *   <li>{@code DEER_CLIENT_TEST_ENGINE_PASSWORD}: la password, se il server la vuole.
 * </ul>
 *
 * <p>Qui sta tutto ciò che cambia da un motore all'altro per le prove: le
 * proprietà della connessione, dove finiscono le tabelle create e che cosa
 * il motore non ha. Le prove non nominano mai un motore: chiedono a questa
 * classe.
 */
final class LiveEngine {
    /** Il tag JUnit dei test che vogliono un servizio vero. */
    static final String TAG = "servizio";

    private static DriverLibrary library;

    private final String id;
    private final URI url;

    private LiveEngine(String id, URI url) {
        this.id = id;
        this.url = url;
    }

    /** Il motore configurato; se non c'è, la prova si salta. */
    static LiveEngine require() {
        String id = System.getenv("DEER_CLIENT_TEST_ENGINE");
        String url = System.getenv("DEER_CLIENT_TEST_ENGINE_URL");
        assumeTrue(id != null && !id.isBlank(), "DEER_CLIENT_TEST_ENGINE non impostato");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_ENGINE_URL non impostato");
        return new LiveEngine(id.strip(), URI.create(url.strip()));
    }

    /**
     * Il motore delle variabili d'ambiente, fuori da un test: se manca una
     * variabile si ferma con un errore invece di saltare.
     */
    static LiveEngine fromEnvironment() {
        String id = System.getenv("DEER_CLIENT_TEST_ENGINE");
        String url = System.getenv("DEER_CLIENT_TEST_ENGINE_URL");
        if (id == null || id.isBlank() || url == null || url.isBlank()) {
            throw new IllegalStateException("Servono DEER_CLIENT_TEST_ENGINE e DEER_CLIENT_TEST_ENGINE_URL "
                    + "(e DEER_CLIENT_TEST_ENGINE_PASSWORD se il server la vuole), oppure --file per SQLite");
        }
        return new LiveEngine(id.strip(), URI.create(url.strip()));
    }

    /** Un database SQLite in un file, come destinazione di una copia. */
    static LiveEngine sqlite(Path file) {
        return new LiveEngine("sqlite", URI.create("sqlite:///" + file.toAbsolutePath()));
    }

    String id() {
        return id;
    }

    private String database() {
        String path = url.getPath() == null ? "" : url.getPath();
        return path.startsWith("/") ? path.substring(1) : path;
    }

    private String user() {
        return url.getUserInfo() == null ? "" : url.getUserInfo();
    }

    /** Le proprietà della connessione che servono alle prove su questo motore. */
    private Map<String, String> properties() {
        return switch (id) {
            // Lo scenario comune scrive gli identificatori tra virgolette doppie, come lo standard.
            case "mysql", "mariadb" -> Map.of("sessionVariables", "sql_mode=ANSI_QUOTES");
            // Il container ha un certificato firmato da sé.
            case "sqlserver" -> Map.of("encrypt", "true", "trustServerCertificate", "true");
            default -> Map.of();
        };
    }

    ConnectionProfile profile() {
        return profile(true);
    }

    ConnectionProfile profile(boolean autoCommit) {
        return profile(autoCommit, Map.of());
    }

    /**
     * Il profilo con proprietà del driver in più, che vincono su quelle delle
     * prove. Un motore in un file (SQLite, H2, DuckDB) non ha server né porta:
     * il percorso del file è quello dell'URL, senza la barra iniziale.
     */
    ConnectionProfile profile(boolean autoCommit, Map<String, String> extra) {
        Map<String, String> props = new java.util.HashMap<>(properties());
        props.putAll(extra);
        // Un server H2 si apre con l'URL scritto a mano, come nel dialogo; host e porta servono a
        // withEndpoint, che riscrive l'URL per passare dal proxy delle prove.
        String customUrl = id.equals("h2") && networked()
                ? "jdbc:h2:tcp://" + url.getHost() + ":" + url.getPort() + "/" + database() : "";
        return new ConnectionProfile("live", "prova", id, url.getHost() == null ? "" : url.getHost(),
                Math.max(0, url.getPort()), database(), user(), customUrl, Map.copyOf(props), Environment.DEV, "", false,
                autoCommit, false);
    }

    /** Vero se il motore è un server raggiungibile in rete, che si può mettere dietro un proxy. */
    boolean networked() {
        return url.getHost() != null && !url.getHost().isEmpty() && url.getPort() > 0;
    }

    String host() {
        return url.getHost();
    }

    int port() {
        return url.getPort();
    }

    private static Secret password() {
        return Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_ENGINE_PASSWORD", ""));
    }

    /**
     * La libreria dei driver, una per tutte le prove: sta in una cartella
     * temporanea che resta tra una corsa e l'altra, così il driver si scarica
     * una volta sola.
     */
    private static synchronized DriverLibrary library() throws Exception {
        if (library == null) {
            Path dir = Path.of(System.getProperty("java.io.tmpdir"), "deer-client-live-drivers");
            Files.createDirectories(dir);
            library = new DriverLibrary(dir);
        }
        return library;
    }

    /** Apre una sessione; il driver che si scarica su richiesta si scarica davvero. */
    DatabaseSession open() throws Exception {
        return open(profile());
    }

    DatabaseSession open(ConnectionProfile profile) throws Exception {
        try (Secret pw = password()) {
            return factory().open(profile, pw);
        }
    }

    /** Le connessioni del motore, con il driver già scaricato. */
    ConnectionFactory factory() throws Exception {
        PluginRegistry registry = PluginRegistry.load();
        DatabasePlugin plugin = registry.byId(id).orElseThrow(() -> new IllegalStateException("nessun plugin " + id));
        DriverLibrary drivers = library();
        synchronized (LiveEngine.class) {
            if (plugin.driverSource() instanceof DriverSource.Download d && !drivers.isReady(d)) {
                drivers.download(d.artifact(), n -> {});
            }
        }
        return new ConnectionFactory(registry, drivers);
    }

    /** Le istruzioni che creano un utente con la password già scaduta; vuoto se la prova non le ha per il motore. */
    List<String> expiredUser(String name, String password) {
        return switch (id) {
            case "mysql" -> List.of("CREATE USER '" + name + "'@'%' IDENTIFIED BY '" + password + "' PASSWORD EXPIRE",
                    "GRANT SELECT ON " + database() + ".* TO '" + name + "'@'%'");
            default -> List.of();
        };
    }

    /**
     * Vero se sul server c'è già un accesso con quel nome, distinto dall'utente del database;
     * dove i due non sono separati è sempre falso.
     */
    boolean hasServerLogin(DatabaseSession s, String name) throws Exception {
        if (!id.equals("sqlserver")) {
            return false;
        }
        return s.metadata().read((java.sql.Connection c) -> {
            try (var ps = c.prepareStatement("SELECT 1 FROM sys.server_principals WHERE name = ?")) {
                ps.setString(1, name);
                try (var rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        }).join();
    }

    /** Toglie l'accesso a livello di server creato da una prova; altrove non fa niente. */
    void dropServerLogin(DatabaseSession s, String name) {
        if (id.equals("sqlserver")) {
            attempt(s, "DROP LOGIN [" + name + "]");
        }
    }

    /** Il profilo di un altro utente, con le proprietà di serie: quelle delle prove non ci sono. */
    ConnectionProfile profileOf(String name) {
        return new ConnectionProfile("live-" + name, "prova", id, host(), port(), database(), name, "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    /** Il catalogo delle tabelle create, per i motori che partono dai cataloghi. */
    String catalog() {
        return switch (id) {
            case "mysql", "mariadb" -> database();
            case "trino" -> database().split("/", 2)[0];
            default -> null;
        };
    }

    /** Lo schema delle tabelle create, o {@code null} dove non ci sono schemi. */
    String schema() {
        return switch (id) {
            case "mysql", "mariadb" -> null;
            case "sqlserver" -> "dbo";
            case "oracle" -> user().toUpperCase(Locale.ROOT);
            case "clickhouse" -> database().isEmpty() ? "default" : database();
            case "trino" -> database().contains("/") ? database().split("/", 2)[1] : "default";
            // H2 scrive in maiuscolo gli identificatori senza virgolette, e il catalogo li cerca così.
            case "h2" -> "PUBLIC";
            case "duckdb" -> "main";
            default -> "public";
        };
    }

    boolean has(Capability capability) {
        return switch (id) {
            // Un motore a colonne: niente chiavi esterne né indici unici, il piano non esegue una
            // modifica, e una tabella MergeTree qualunque rifiuta UPDATE e DELETE di una riga
            // («Lightweight updates are not supported»).
            case "clickhouse" -> switch (capability) {
                case FOREIGN_KEYS, KEYS_AND_INDEXES, EXPLAIN_ANALYZE, ROW_CHANGES -> false;
                default -> true;
            };
            // Il connettore in memoria non ha chiavi, indici, valori predefiniti né modifiche delle
            // righe, e non toglie una colonna.
            case "trino" -> false;
            default -> true;
        };
    }

    /** Gli indici che solo questo motore sa fare: vedi {@code PluginConformanceTest.richIndexes()}. */
    List<String> richIndexes() {
        String on = " ON \"indici\" ";
        return switch (id) {
            case "postgresql" -> List.of(
                    "CREATE UNIQUE INDEX \"minuscole\"" + on + "(lower(\"zona\"))",
                    "CREATE UNIQUE INDEX \"con_nota\"" + on + "(\"attivo\", \"id\") INCLUDE (\"nota\")",
                    "CREATE INDEX \"a_blocchi\"" + on + "USING brin (\"attivo\")",
                    "CREATE INDEX \"per_prefisso\"" + on + "(\"zona\" varchar_pattern_ops) WITH (fillfactor = 80)",
                    "CREATE INDEX \"byte\"" + on + "(\"zona\" COLLATE \"C\" DESC NULLS LAST) "
                            + "WHERE \"nota\" = ' WHERE ('");
            case "cockroachdb" -> List.of("CREATE UNIQUE INDEX \"minuscole\"" + on + "(lower(\"zona\"))",
                    "CREATE INDEX \"con_nota\"" + on + "(\"attivo\") STORING (\"nota\")");
            case "mysql" -> List.of("CREATE UNIQUE INDEX \"iniziali\"" + on + "(\"zona\"(5))",
                    "CREATE INDEX \"minuscole\"" + on + "((concat(lower(\"zona\"), 'x')) DESC)",
                    "CREATE FULLTEXT INDEX \"parole\"" + on + "(\"zona\", \"nota\")",
                    "CREATE INDEX \"nascosto\"" + on + "(\"zona\", \"nota\") INVISIBLE");
            case "mariadb" -> List.of("CREATE UNIQUE INDEX \"iniziali\"" + on + "(\"zona\"(5))",
                    "CREATE FULLTEXT INDEX \"parole\"" + on + "(\"zona\", \"nota\")",
                    "CREATE INDEX \"nascosto\"" + on + "(\"zona\", \"nota\") IGNORED");
            case "sqlserver" -> List.of(
                    "CREATE UNIQUE INDEX \"con_nota\"" + on + "(\"attivo\", \"id\" DESC) INCLUDE (\"nota\")",
                    "CREATE UNIQUE INDEX \"scarta\"" + on + "(\"zona\", \"id\") WITH (IGNORE_DUP_KEY = ON)",
                    "CREATE NONCLUSTERED COLUMNSTORE INDEX \"a_colonne\"" + on + "(\"zona\", \"nota\")");
            case "oracle" -> List.of("CREATE UNIQUE INDEX \"minuscole\"" + on + "(LOWER(\"zona\"))",
                    "CREATE BITMAP INDEX \"bitmap\"" + on + "(\"attivo\")",
                    "CREATE INDEX \"rovescio\"" + on + "(\"nota\", \"attivo\") REVERSE",
                    "CREATE INDEX \"nascosto\"" + on + "(\"zona\", \"nota\") INVISIBLE");
            case "h2" -> List.of(
                    "CREATE UNIQUE NULLS NOT DISTINCT INDEX \"un_null\"" + on + "(\"attivo\", \"nota\")",
                    "CREATE UNIQUE INDEX \"con_nota\"" + on + "(\"attivo\", \"id\") INCLUDE (\"nota\")",
                    "CREATE INDEX \"null_dopo\"" + on + "(\"zona\" NULLS LAST)");
            default -> List.of();
        };
    }

    /** I due indici unici con condizioni opposte: vedi {@code PluginConformanceTest.partialIndexes()}. */
    List<String> partialIndexes() {
        return switch (id) {
            case "postgresql", "cockroachdb", "sqlserver" -> List.of(
                    "CREATE UNIQUE INDEX \"attivi\" ON \"indici\" (\"zona\") WHERE \"attivo\" = 1",
                    "CREATE UNIQUE INDEX \"inattivi\" ON \"indici\" (\"zona\") WHERE \"attivo\" <> 1");
            // Oracle lo dice con un'espressione: le righe fuori dalla condizione valgono NULL e non entrano.
            case "oracle" -> List.of(
                    "CREATE UNIQUE INDEX \"attivi\" ON \"indici\" "
                            + "(CASE WHEN \"attivo\" = 1 THEN \"zona\" END)",
                    "CREATE UNIQUE INDEX \"inattivi\" ON \"indici\" "
                            + "(CASE WHEN \"attivo\" <> 1 THEN \"zona\" END)");
            default -> List.of();
        };
    }

    /** Oracle rifiuta due indici con le stesse colonne (ORA-01408). */
    boolean allowsEqualIndexes() {
        return !id.equals("oracle");
    }

    /** Lo scenario comune, nella forma che il motore accetta. */
    List<String> scenario(List<String> common) {
        if (id.equals("clickhouse")) {
            // Senza chiavi esterne né indici unici, che il motore non ha: stessi nomi, stessi dati.
            return List.of(
                    "CREATE TABLE \"clienti\" (\"id\" INTEGER, \"nome\" String DEFAULT 'anonimo', "
                            + "\"saldo\" Nullable(Decimal(10,2))) ENGINE = MergeTree ORDER BY \"id\"",
                    "CREATE TABLE \"prodotti\" (\"codice\" String, \"variante\" INTEGER, "
                            + "\"prezzo\" Nullable(Float32)) ENGINE = MergeTree ORDER BY (\"codice\", \"variante\")",
                    "CREATE TABLE \"ordini\" (\"id\" INTEGER, \"cliente_id\" INTEGER, "
                            + "\"codice\" Nullable(String), \"variante\" Nullable(INTEGER)) "
                            + "ENGINE = MergeTree ORDER BY \"id\"",
                    "CREATE VIEW \"grandi\" AS SELECT * FROM \"clienti\" WHERE \"saldo\" > 100",
                    "INSERT INTO \"clienti\" (\"id\", \"nome\", \"saldo\") VALUES (1, 'Ada', 10), "
                            + "(2, 'Bruno', 200), (3, 'Carla', 300)");
        }
        if (id.equals("trino")) {
            // Il connettore in memoria non ha chiavi, indici né valori predefiniti: stessi nomi, stessi dati.
            return List.of(
                    "CREATE TABLE \"clienti\" (\"id\" INTEGER, \"nome\" VARCHAR(50) NOT NULL, "
                            + "\"saldo\" DECIMAL(10,2))",
                    "CREATE TABLE \"prodotti\" (\"codice\" VARCHAR(20) NOT NULL, \"variante\" INTEGER NOT NULL, "
                            + "\"prezzo\" REAL)",
                    "CREATE TABLE \"ordini\" (\"id\" INTEGER, \"cliente_id\" INTEGER NOT NULL, "
                            + "\"codice\" VARCHAR(20), \"variante\" INTEGER)",
                    "CREATE VIEW \"grandi\" AS SELECT * FROM \"clienti\" WHERE \"saldo\" > 100",
                    "INSERT INTO \"clienti\" (\"id\", \"nome\", \"saldo\") VALUES (1, 'Ada', 10), "
                            + "(2, 'Bruno', 200), (3, 'Carla', 300)");
        }
        return common.stream().map(this::ddl).toList();
    }

    /**
     * Un'istruzione scritta nella forma comune (identificatori tra virgolette
     * doppie, tipi dello standard), nella forma che il motore accetta.
     */
    String ddl(String sql) {
        return switch (id) {
            // Il riferimento scritto accanto alla colonna si legge e si ignora: la chiave va dichiarata a parte.
            case "mysql", "mariadb" -> sql.replace(
                    "\"cliente_id\" INTEGER NOT NULL REFERENCES \"clienti\" (\"id\"), ",
                    "\"cliente_id\" INTEGER NOT NULL, CONSTRAINT \"ordini_cliente\" FOREIGN KEY (\"cliente_id\") "
                            + "REFERENCES \"clienti\" (\"id\"), ");
            // Un motore a colonne: una colonna accetta NULL solo se lo dice, i tipi hanno altri nomi.
            // E una tabella dice come è ordinata.
            case "clickhouse" -> {
                String adapted = sql.replace(" SCHEMA ", " DATABASE ").replace("VARCHAR(50)", "Nullable(String)")
                        .replace("NUMERIC(10,2)", "Nullable(Decimal(10,2))");
                boolean bare = adapted.startsWith("CREATE TABLE") && !adapted.contains("PRIMARY KEY")
                        && !adapted.contains("ENGINE");
                yield bare ? adapted + " ENGINE = MergeTree ORDER BY tuple()" : adapted;
            }
            // Il valore predefinito si scrive prima di NOT NULL, e uno schema è un utente.
            case "oracle" -> {
                String user = sql.replace(" SCHEMA ", " USER ");
                yield user.startsWith("CREATE USER ") ? user + " NO AUTHENTICATION QUOTA UNLIMITED ON USERS"
                        : user.replace("NOT NULL DEFAULT 'anonimo'", "DEFAULT 'anonimo' NOT NULL");
            }
            // Il connettore in memoria non dichiara chiavi.
            case "trino" -> sql.replace(" PRIMARY KEY", "").replace("NUMERIC(", "DECIMAL(");
            default -> sql;
        };
    }

    /** Falso dove una modifica si conferma da sola e più istruzioni non stanno in una transazione. */
    boolean hasTransactions() {
        return !id.equals("clickhouse") && !id.equals("trino");
    }

    /** Vero dove dopo un errore il server rifiuta tutto fino al ROLLBACK, e risponde ROLLBACK a un COMMIT. */
    boolean errorFailsTransaction() {
        return id.equals("postgresql") || id.equals("cockroachdb");
    }

    /**
     * Le manutenzioni che il server rifiuta su una tabella appena creata, per
     * un motivo che non è un difetto del plugin.
     */
    java.util.Set<String> maintenanceRefusedOnNewTable() {
        return switch (id) {
            // CLUSTER senza indice vuole una tabella già ordinata una volta: «there is no previously clustered index».
            case "postgresql" -> java.util.Set.of("cluster");
            default -> java.util.Set.of();
        };
    }

    /**
     * Falso dove l'importazione a blocchi non può girare: scrive in una
     * transazione, e il catalogo in memoria di Trino scrive solo in
     * auto-commit («Catalog only supports writes using autocommit»).
     */
    boolean importsInBatches() {
        return !id.equals("trino");
    }

    /**
     * Falso dove l'editor dati non riesce a scrivere il testo di una cella in
     * una colonna di tipo speciale: il driver di Trino rifiuta un parametro
     * senza tipo dichiarato («Unsupported target SQL type: 1111»).
     */
    boolean editorWritesSpecialTypes() {
        return !id.equals("trino");
    }

    /**
     * Una colonna di un tipo che la griglia modifica con un editor speciale.
     *
     * @param literal il valore come letterale SQL, dove l'editor non lo sa scrivere; altrimenti {@code null}
     */
    record SpecialColumn(String name, String type, deer.client.db.ValueKind kind, String text, String edited,
            String literal) {
        SpecialColumn(String name, String type, deer.client.db.ValueKind kind, String text, String edited) {
            this(name, type, kind, text, edited, null);
        }
    }

    /**
     * Le colonne dei tipi speciali che il motore ha: il tipo come si scrive
     * nel {@code CREATE TABLE}, il genere atteso dall'editor, il testo che
     * l'utente scrive nella cella e quello con cui lo cambia.
     */
    List<SpecialColumn> specialColumns() {
        var json = deer.client.db.ValueKind.JSON;
        var uuid = deer.client.db.ValueKind.UUID;
        var array = deer.client.db.ValueKind.ARRAY;
        var interval = deer.client.db.ValueKind.INTERVAL;
        String u1 = "123e4567-e89b-12d3-a456-426614174000";
        String u2 = "123e4567-e89b-12d3-a456-426614174001";
        return switch (id) {
            case "postgresql", "cockroachdb" -> List.of(
                    new SpecialColumn("documento", "JSONB", json, "{\"a\": 1}", "{\"b\": 2}"),
                    new SpecialColumn("codice", "UUID", uuid, u1, u2),
                    new SpecialColumn("numeri", "INTEGER[]", array, "{1,2}", "{3,4,5}"),
                    new SpecialColumn("durata", "INTERVAL", interval, "1 day", "2 hours"));
            case "mysql", "mariadb" -> List.of(
                    new SpecialColumn("documento", "JSON", json, "{\"a\": 1}", "{\"b\": 2}"));
            case "sqlserver" -> List.of(new SpecialColumn("codice", "UNIQUEIDENTIFIER", uuid, u1, u2));
            case "oracle" -> List.of(
                    new SpecialColumn("documento", "JSON", json, "{\"a\": 1}", "{\"b\": 2}"),
                    new SpecialColumn("durata", "INTERVAL DAY TO SECOND", interval, "1 0:0:0", "0 2:0:0"));
            case "clickhouse" -> List.of(
                    new SpecialColumn("codice", "UUID", uuid, u1, u2),
                    new SpecialColumn("numeri", "Array(Int32)", array, "[1,2]", "[3,4,5]"));
            case "trino" -> List.of(
                    new SpecialColumn("codice", "UUID", uuid, u1, u2, "UUID '" + u1 + "'"),
                    new SpecialColumn("numeri", "ARRAY(INTEGER)", array, "[1, 2]", "[3, 4, 5]", "ARRAY[1, 2]"));
            default -> List.of();
        };
    }

    /**
     * Una colonna non testuale per la ricerca nei dati.
     *
     * @param setup l'istruzione che crea il tipo, o {@code null}
     * @param literal il valore, come si scrive in un {@code INSERT}
     * @param text un pezzo del suo testo, che nessun'altra colonna contiene
     */
    record SearchColumn(String name, String type, String setup, String literal, String text) {}

    /** Le colonne non testuali che la ricerca nei dati deve trovare; vuoto dove non si è provato. */
    List<SearchColumn> searchColumns() {
        return switch (id) {
            case "postgresql" -> List.of(
                    new SearchColumn("umore", "dc_umore", "CREATE TYPE dc_umore AS ENUM ('felice', 'triste')",
                            "'triste'", "RIST"),
                    new SearchColumn("numero", "NUMERIC(12,2)", null, "9871.50", "871.5"),
                    new SearchColumn("giorno", "DATE", null, "'2026-03-14'", "-03-14"),
                    new SearchColumn("documento", "JSONB", null, "'{\"chiave\": \"valore\"}'", "chiave"),
                    new SearchColumn("codice", "UUID", null, "'123e4567-e89b-12d3-a456-426614174000'", "e89b"),
                    new SearchColumn("etichette", "TEXT[]", null, "'{rosso,verde}'", "verde"),
                    new SearchColumn("attivo", "BOOLEAN", null, "true", "true"));
            case "h2", "duckdb" -> List.of(
                    new SearchColumn("umore", "ENUM('felice', 'triste')", null, "'triste'", "RIST"),
                    new SearchColumn("numero", "NUMERIC(12,2)", null, "9871.50", "871.5"),
                    new SearchColumn("giorno", "DATE", null, "DATE '2026-03-14'", "-03-14"),
                    new SearchColumn("attivo", "BOOLEAN", null, "true", "true"));
            // TINYINT(1) il driver lo dichiara BIT, come BIT(8): in entrambi si cerca il numero.
            case "mysql", "mariadb" -> List.of(
                    new SearchColumn("numero", "NUMERIC(12,2)", null, "9871.50", "871.5"),
                    new SearchColumn("attivo", "TINYINT(1)", null, "4", "4"),
                    new SearchColumn("maschera", "BIT(8)", null, "b'1100100'", "100"));
            default -> List.of();
        };
    }

    /** Vero dove la prova di scala del catalogo sa creare e togliere migliaia di tabelle. */
    boolean scales() {
        return switch (id) {
            case "postgresql", "cockroachdb", "mysql", "mariadb", "sqlserver", "oracle", "clickhouse", "trino", "h2" ->
                    true;
            default -> false;
        };
    }

    /**
     * Vero dove il plugin leggeva le chiavi una tabella alla volta prima
     * della lettura in blocco: la prova di scala misura anche quella
     * strada e confronta i due modelli.
     */
    boolean keysWereReadByTable() {
        return switch (id) {
            case "cockroachdb", "mysql", "mariadb", "sqlserver", "clickhouse", "trino" -> true;
            default -> false;
        };
    }

    /**
     * Quante tabelle crea di norma la prova di scala. Meno dove diecimila non
     * stavano nel tempo della CI: qui le tabelle si creano una alla volta, e
     * su un runner con il disco lento MySQL e MariaDB superavano i 10 minuti.
     * Su Trino la lettura per tabella fa due query ciascuna; su CockroachDB
     * crearne 10.000 è costato 215,9 s e leggerne 1.000 una alla volta più di
     * due minuti. {@code DEER_LIVE_TABLES} ne chiede quante se ne vuole.
     */
    int scaleTables() {
        return switch (id) {
            case "mysql", "mariadb" -> 2_000;
            case "trino" -> 1_000;
            case "cockroachdb" -> 500;
            default -> 10_000;
        };
    }

    /**
     * Le tabelle oltre le quali la prova di scala non misura la lettura per
     * tabella: su CockroachDB 1.000 tabelle lette così costano già più di due
     * minuti.
     */
    int byTableLimit() {
        return id.equals("cockroachdb") ? 1_000 : Integer.MAX_VALUE;
    }

    /** Vero dove il driver legge le chiavi di uno schema intero con una chiamata JDBC senza tabella. */
    boolean driverReadsKeysBySchema() {
        return switch (id) {
            case "postgresql", "cockroachdb", "clickhouse", "trino" -> true;
            default -> false;
        };
    }

    /**
     * Vero dove il plugin legge le chiavi di uno schema intero, con il driver
     * o con le query del catalogo, senza chiederle una tabella alla volta.
     */
    boolean readsKeysBySchema() {
        return switch (id) {
            case "postgresql", "cockroachdb", "mysql", "mariadb", "sqlserver", "oracle" -> true;
            default -> false;
        };
    }

    /**
     * Le chiavi esterne lette con JDBC, con i nomi delle regole che dà il
     * plugin. Cambiano solo su Oracle: il driver chiama «RESTRICT» ciò che
     * Oracle, e il plugin, chiamano «NO ACTION».
     */
    List<deer.client.db.ForeignKeyDef> pluginRules(List<deer.client.db.ForeignKeyDef> keys) {
        if (!id.equals("oracle")) {
            return keys;
        }
        return keys.stream().map(f -> new deer.client.db.ForeignKeyDef(f.name(), f.columns(), f.refSchema(),
                f.refTable(), f.refColumns(), f.onUpdate().replace("RESTRICT", "NO ACTION"),
                f.onDelete().replace("RESTRICT", "NO ACTION"))).toList();
    }

    /** Il catalogo del contenitore della prova di scala: i motori a cataloghi lo creano come database. */
    String scaleCatalog(String name) {
        return switch (id) {
            case "mysql", "mariadb" -> name;
            // Lo schema nasce nel catalogo della connessione.
            case "trino" -> catalog();
            default -> null;
        };
    }

    /** Lo schema del contenitore della prova di scala, o {@code null} dove è un catalogo. */
    String scaleSchema(String name) {
        return switch (id) {
            case "mysql", "mariadb" -> null;
            case "h2", "oracle" -> name.toUpperCase(Locale.ROOT);
            default -> name;
        };
    }

    /** L'istruzione che crea il contenitore della prova di scala. */
    String createScaleContainer(String name) {
        return switch (id) {
            case "mysql", "mariadb", "clickhouse" -> "CREATE DATABASE " + name;
            // Uno schema di Oracle è un utente: senza password né accesso, solo per contenere le tabelle.
            case "oracle" -> "CREATE USER " + name + " NO AUTHENTICATION QUOTA UNLIMITED ON USERS";
            default -> "CREATE SCHEMA " + name;
        };
    }

    /**
     * Le istruzioni che creano le tabelle da {@code from} a {@code to} escluso
     * nel contenitore: {@code t00000}, {@code t00001}… con una chiave primaria
     * e quattro colonne. Dove il motore ha un linguaggio procedurale è un
     * blocco solo, altrimenti un'istruzione per tabella.
     */
    List<String> createScaleTables(String name, int from, int to) {
        return switch (id) {
            case "postgresql" -> List.of("DO $$ BEGIN FOR i IN " + from + ".." + (to - 1) + " LOOP EXECUTE format("
                    + "'CREATE TABLE " + name + ".t%s (id integer PRIMARY KEY, nome text, importo numeric(12,2),"
                    + " creato timestamptz)', lpad(i::text, 5, '0')); END LOOP; END $$");
            case "sqlserver" -> List.of("DECLARE @i int = " + from + "; DECLARE @sql nvarchar(400);"
                    + " WHILE @i < " + to + " BEGIN SET @sql = "
                    + "N'CREATE TABLE " + name + ".t' + RIGHT('00000' + CAST(@i AS varchar(10)), 5) + "
                    + "N' (id integer PRIMARY KEY, nome varchar(200), importo numeric(12,2), creato datetime2)';"
                    + " EXEC(@sql); SET @i = @i + 1; END");
            case "oracle" -> List.of("BEGIN FOR i IN " + from + ".." + (to - 1) + " LOOP EXECUTE IMMEDIATE "
                    + "'CREATE TABLE " + name + ".t' || LPAD(i, 5, '0') || ' (id NUMBER(10) PRIMARY KEY,"
                    + " nome VARCHAR2(200), importo NUMBER(12,2), creato TIMESTAMP)'; END LOOP; END;");
            default -> {
                String columns = switch (id) {
                    case "cockroachdb" -> " (id integer PRIMARY KEY, nome text, importo numeric(12,2), creato timestamptz)";
                    // La chiave primaria di ClickHouse è l'ordinamento della tabella.
                    case "clickhouse" -> " (id Int32, nome String, importo Decimal(12,2), creato DateTime)"
                            + " ENGINE = MergeTree ORDER BY id";
                    // Il connettore in memoria non ha chiavi.
                    case "trino" -> " (id integer, nome varchar, importo decimal(12,2), creato timestamp)";
                    case "h2" -> " (id integer PRIMARY KEY, nome varchar(200), importo numeric(12,2), creato timestamp)";
                    default -> " (id integer PRIMARY KEY, nome text, importo numeric(12,2), creato datetime)";
                };
                List<String> out = new java.util.ArrayList<>(to - from);
                for (int i = from; i < to; i++) {
                    out.add("CREATE TABLE " + name + String.format(Locale.ROOT, ".t%05d", i) + columns);
                }
                yield out;
            }
        };
    }

    /**
     * Le istruzioni che tolgono il contenitore della prova di scala con le sue
     * tabelle. Possono fallire se non c'è: si eseguono con {@link #attempt}.
     *
     * @param batch quante tabelle togliere per volta dove un'istruzione sola finirebbe i lock
     */
    List<String> dropScaleContainer(String name, int batch) {
        return switch (id) {
            // Un DROP SCHEMA CASCADE unico finirebbe i lock di una transazione.
            case "postgresql" -> List.of("DO $$ DECLARE r record; n integer := 0; BEGIN LOOP n := 0; FOR r IN SELECT"
                    + " tablename FROM pg_tables WHERE schemaname = '" + name + "' LIMIT " + batch + " LOOP EXECUTE"
                    + " format('DROP TABLE " + name + ".%I', r.tablename); n := n + 1; END LOOP; EXIT WHEN n = 0;"
                    + " COMMIT; END LOOP; END $$", "DROP SCHEMA " + name + " CASCADE");
            case "sqlserver" -> List.of("DECLARE @sql nvarchar(max) = N''; SELECT @sql = @sql + N'DROP TABLE " + name
                    + ".' + QUOTENAME(name) + N';' FROM sys.tables WHERE schema_id = SCHEMA_ID('" + name + "');"
                    + " EXEC sp_executesql @sql", "DROP SCHEMA " + name);
            case "mysql", "mariadb", "clickhouse" -> List.of("DROP DATABASE " + name);
            case "oracle" -> List.of("DROP USER " + name + " CASCADE");
            default -> List.of("DROP SCHEMA " + name + " CASCADE");
        };
    }

    /**
     * Una tabella di venti colonne di tipi misti (interi, decimali, testo,
     * date e ore con e senza fuso, booleani, UUID, JSON, binario) con
     * {@code rows} righe, per misurare metadati e conversione di un risultato. La prima colonna si incrementa da sola.
     *
     * @return le istruzioni che la creano e la riempiono; vuote dove la tabella non è scritta per il motore
     */
    List<String> mixedTypesTable(String name, int rows) {
        return switch (id) {
            case "postgresql" -> List.of(
                    "CREATE TABLE \"" + name + "\" (id SERIAL PRIMARY KEY, piccolo SMALLINT, grande BIGINT, "
                            + "importo NUMERIC(12,2), reale REAL, doppio DOUBLE PRECISION, nome VARCHAR(80), "
                            + "nota TEXT, sigla CHAR(3), giorno DATE, ora TIME, ora_fuso TIMETZ, "
                            + "momento TIMESTAMP, istante TIMESTAMPTZ, attivo BOOLEAN, codice UUID, "
                            + "documento JSON, documento_b JSONB, allegato BYTEA, email TEXT)",
                    "INSERT INTO \"" + name + "\" (piccolo, grande, importo, reale, doppio, nome, nota, sigla, "
                            + "giorno, ora, ora_fuso, momento, istante, attivo, codice, documento, documento_b, "
                            + "allegato, email) SELECT (g % 100)::smallint, g::bigint * 1000000007, "
                            + "(g * 1.37)::numeric(12,2), (g / 7.0)::real, g / 3.0, 'Cliente numero ' || g, "
                            + "CASE WHEN g % 10 = 0 THEN NULL ELSE repeat('nota ', 1 + g % 8) END, "
                            + "substr('abcdefghij', 1 + g % 8, 3), DATE '2026-01-01' + g, "
                            + "TIME '08:00:00' + g * INTERVAL '1 minute', TIMETZ '08:00:00+01' + g * INTERVAL '1 minute', "
                            + "TIMESTAMP '2026-01-01 08:00:00.123' + g * INTERVAL '1 hour', "
                            + "TIMESTAMPTZ '2026-01-01 08:00:00.123456+01' + g * INTERVAL '1 hour', g % 2 = 0, "
                            + "md5(g::text)::uuid, json_build_object('id', g, 'tag', 'x' || g), "
                            + "jsonb_build_object('id', g, 'voci', jsonb_build_array(g, g + 1)), "
                            + "decode(md5(g::text), 'hex'), 'utente' || g || '@example.org' "
                            + "FROM generate_series(1, " + rows + ") AS g");
            default -> List.of();
        };
    }

    /**
     * La query che dà l'identificativo della sessione sul server, per
     * guardarla da un'altra connessione con {@link #lastStatementQuery};
     * {@code null} dove il motore non mostra l'ultima istruzione di una sessione.
     */
    String serverSessionIdQuery() {
        return id.equals("postgresql") ? "SELECT pg_backend_pid()" : null;
    }

    /** La query che dà il testo dell'ultima istruzione arrivata al server dalla sessione {@code sessionId}. */
    String lastStatementQuery(long sessionId) {
        return "SELECT query FROM pg_stat_activity WHERE pid = " + sessionId;
    }

    MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, catalog(), schema(), null, null, "", false);
    }

    /** Vero dove i package esistono: il DDL di uno che non c'è è un errore del server, non un commento. */
    boolean hasPackages() {
        return id.equals("oracle");
    }

    static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows();
    }

    /** Esegue un'istruzione che può fallire perché l'oggetto non c'è: serve a ripulire prima di una prova. */
    static void attempt(DatabaseSession s, String sql) {
        try {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        } catch (java.util.concurrent.CompletionException e) {
            // L'oggetto non c'era: è il caso normale alla prima corsa.
        }
        try {
            if (!s.isAutoCommit()) {
                s.rollback().join();
            }
        } catch (java.util.concurrent.CompletionException e) {
            // Niente da annullare.
        }
    }

    /** Il testo di ogni riga della tabella delle prove di lettura a pagine: 50 caratteri. */
    static final String FETCH_TEXT = "abcdefghijabcdefghijabcdefghijabcdefghijabcdefghij";

    /**
     * Le istruzioni che creano la tabella {@code fetch_righe} delle prove di
     * lettura a pagine: 100.000 righe, {@code id} da 1 a 100.000 e un
     * testo di 50 caratteri. Dove si può, con un prodotto di dieci cifre per
     * se stesse, che ogni motore SQL sa fare.
     */
    List<String> fetchTable() {
        if (id.equals("clickhouse")) {
            return List.of("CREATE TABLE fetch_righe (id Int32, testo String) ENGINE = MergeTree ORDER BY id",
                    "INSERT INTO fetch_righe SELECT toInt32(number + 1), '" + FETCH_TEXT + "' FROM numbers(100000)");
        }
        List<String> out = new java.util.ArrayList<>();
        out.add("CREATE TABLE fetch_cifre (d INTEGER)");
        for (int d = 0; d < 10; d++) {
            out.add("INSERT INTO fetch_cifre (d) VALUES (" + d + ")");
        }
        out.add(id.equals("trino") ? "CREATE TABLE fetch_righe (id INTEGER, testo VARCHAR(60))"
                : "CREATE TABLE fetch_righe (id INTEGER PRIMARY KEY, testo VARCHAR(60))");
        out.add("INSERT INTO fetch_righe (id, testo) SELECT a.d + 10 * b.d + 100 * c.d + 1000 * e.d + 10000 * f.d + 1, '"
                + FETCH_TEXT + "' FROM fetch_cifre a CROSS JOIN fetch_cifre b CROSS JOIN fetch_cifre c "
                + "CROSS JOIN fetch_cifre e CROSS JOIN fetch_cifre f");
        return out;
    }

    /** Le istruzioni che tolgono le tabelle di {@link #fetchTable}; possono fallire, si eseguono con {@link #attempt}. */
    List<String> dropFetchTable() {
        return List.of("DROP TABLE fetch_righe", "DROP TABLE fetch_cifre");
    }

    /** La tabella dello scorrimento di un milione di righe ({@link #millionTable}). */
    static final String MILLION = "dc_milione";

    /**
     * Le istruzioni che creano {@link #MILLION} per lo scorrimento di un
     * milione di righe: {@code id} da 1 a {@code blocks × 100.000}, un
     * testo di circa 50 caratteri, una nota di circa 100, un decimale e un
     * intero. I valori li calcola il server, 100.000 righe per istruzione:
     * un'istruzione sola da un milione supera la memoria per query di alcuni
     * motori, e mandare le righe dal client costerebbe minuti.
     */
    List<String> millionTable(int blocks) {
        List<String> out = new java.util.ArrayList<>();
        String nota = FETCH_TEXT + FETCH_TEXT.substring(0, 40);
        String testo = FETCH_TEXT.substring(0, 43);
        if (id.equals("clickhouse")) {
            out.add("CREATE TABLE " + MILLION + " (id Int32, testo String, nota String, importo Decimal(12,2), "
                    + "intero Int32) ENGINE = MergeTree ORDER BY id");
            out.add("INSERT INTO " + MILLION + " SELECT toInt32(number + 1), concat(toString(number + 1), '" + testo
                    + "'), concat(toString(number + 1), '" + nota + "'), toDecimal64((number + 1) * 0.37, 2), "
                    + "toInt32(number % 100) * 7 FROM numbers(" + blocks * 100_000L + ")");
            return out;
        }
        out.add("CREATE TABLE dc_cifre (d INTEGER)");
        for (int d = 0; d < 10; d++) {
            out.add("INSERT INTO dc_cifre (d) VALUES (" + d + ")");
        }
        out.add(ddl("CREATE TABLE " + MILLION + " (id INTEGER PRIMARY KEY, testo VARCHAR(60), nota VARCHAR(120), "
                + "importo DECIMAL(12,2), intero INTEGER)"));
        // Il testo di un numero: MySQL e MariaDB convertono solo in CHAR, altrove CHAR aggiungerebbe spazi.
        String text = id.equals("mysql") || id.equals("mariadb") ? "CHAR(12)" : "VARCHAR(12)";
        for (int block = 0; block < blocks; block++) {
            String n = "a.d + 10 * b.d + 100 * c.d + 1000 * e.d + 10000 * f.d + " + (block * 100_000 + 1);
            out.add("INSERT INTO " + MILLION + " (id, testo, nota, importo, intero) SELECT " + n
                    + ", CONCAT(CAST(" + n + " AS " + text + "), '" + testo + "'), CONCAT(CAST(" + n + " AS " + text
                    + "), '" + nota + "'), CAST((" + n + ") * 0.37 AS DECIMAL(12,2)), (a.d + 10 * b.d) * 7 "
                    + "FROM dc_cifre a CROSS JOIN dc_cifre b CROSS JOIN dc_cifre c CROSS JOIN dc_cifre e "
                    + "CROSS JOIN dc_cifre f");
        }
        return out;
    }

    /** Le istruzioni che tolgono le tabelle di {@link #millionTable}; possono fallire. */
    List<String> dropMillionTable() {
        return List.of("DROP TABLE " + MILLION, "DROP TABLE dc_cifre");
    }

    /**
     * I viaggi al più che la prima pagina di un risultato costa con la
     * strategia del plugin; 0 dove il protocollo non permette di
     * dirlo: Trino chiede le righe con più richieste HTTP ({@code nextUri}).
     * Un server H2 ne vuole due: il driver prepara ogni istruzione con un
     * viaggio ({@code SESSION_PREPARE}, nel costruttore di {@code CommandRemote})
     * e la esegue con un altro, anche per un {@code Statement} semplice.
     */
    int firstPageTrips() {
        return switch (id) {
            case "trino" -> 0;
            case "h2" -> 2;
            default -> 1;
        };
    }

    /** Falso dove il driver rifiuta l'auto-commit spento: ClickHouse («setAutoCommit(false) is not supported»). */
    boolean hasManualCommit() {
        return !id.equals("clickhouse");
    }

    /**
     * L'istruzione che fa rinunciare una lettura dopo {@code ms} millisecondi
     * di attesa di un lock, dove chi legge può aspettare la transazione di chi
     * scrive: SQL Server con l'isolamento di serie, e CockroachDB. Senza, una
     * lettura di una riga non confermata aspetta finché la transazione non si
     * chiude. {@code null} dove chi legge non aspetta mai.
     *
     * @param ms i millisecondi; 0 rimette il comportamento di serie, che aspetta senza limite
     */
    String lockTimeout(int ms) {
        return switch (id) {
            case "sqlserver" -> "SET LOCK_TIMEOUT " + (ms == 0 ? -1 : ms);
            case "cockroachdb" -> "SET lock_timeout = " + ms;
            default -> null;
        };
    }

    /** Vero se l'errore è quello di {@link #lockTimeout}: 1222 su SQL Server, SQLSTATE 55P03 su CockroachDB. */
    boolean isLockTimeout(java.sql.SQLException e) {
        return id.equals("sqlserver") ? e.getErrorCode() == 1222 : "55P03".equals(e.getSQLState());
    }

    /**
     * Falso dove lasciare un risultato a metà dentro una transazione la
     * annulla: Trino annulla la query del risultato chiuso, e con lei la
     * transazione («Current transaction is aborted», provato con Trino 476).
     */
    boolean keepsTransactionAfterAbandonedResult() {
        return !id.equals("trino");
    }

    /**
     * Vero dove il driver dà un LOB grande come localizzatore, e la griglia
     * con i LOB su richiesta mostra un segnaposto: Oracle, e un server H2
     * (il LOB resta sul server e il client lo legge a pezzi, {@code LOB_READ}).
     * H2 in un file dà invece il valore.
     */
    boolean lobLocators() {
        return id.equals("oracle") || (id.equals("h2") && networked());
    }

    /** Una query di una riga, che non legge tabelle. */
    String quickQuery() {
        return id.equals("oracle") ? "SELECT 1 FROM DUAL" : "SELECT 1";
    }

    /**
     * Le proprietà del driver da provare in più rispetto a quelle del plugin,
     * per confrontarle nelle prove di lettura a pagine: per nome della variante.
     */
    Map<String, Map<String, String>> fetchVariants() {
        return switch (id) {
            // I cursori lato server di Connector/J: il plugin non li accende, la prova dice perché.
            case "mysql" -> Map.of("useCursorFetch", Map.of("useCursorFetch", "true"));
            default -> Map.of();
        };
    }
}
