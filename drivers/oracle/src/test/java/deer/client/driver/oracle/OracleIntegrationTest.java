package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Su un Oracle Database vero, per esempio Oracle Database Free in un
 * container. Attivo solo con le variabili d'ambiente:
 *
 * <ul>
 *   <li>{@code DEER_CLIENT_TEST_ORA}: {@code oracle://utente@host:porta/servizio}, senza password;
 *   <li>{@code DEER_CLIENT_TEST_ORA_SID}: facoltativo, {@code oracle://utente@host:porta/SID} per la
 *       connessione con il SID;
 *   <li>{@code DEER_CLIENT_TEST_ORA_PASSWORD}: la password, uguale per i due utenti.
 * </ul>
 *
 * <p>Il driver si scarica davvero da Maven Central, come dopo il consenso
 * dell'utente, e la libreria ne verifica dimensione e SHA-256.
 */
@org.junit.jupiter.api.Tag("servizio")
class OracleIntegrationTest {
    private static final String[] CLEANUP = {"DROP MATERIALIZED VIEW dc_mv", "DROP SYNONYM dc_sin",
        "DROP PACKAGE dc_pkg", "DROP TABLE dc_clienti PURGE", "DROP SEQUENCE dc_seq"};

    /** Gli errori di un DROP su un oggetto che non c'è: tabella, sequenza, package, sinonimo, vista materializzata. */
    private static final List<String> MISSING = List.of("ORA-00942", "ORA-02289", "ORA-04043", "ORA-01434",
            "ORA-12003");

    private static Path dir;
    private static DriverLibrary library;

    @BeforeAll
    static void scaricaIlDriver() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_ORA");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_ORA non impostato");
        dir = Files.createTempDirectory("deer-client-oracle");
        library = new DriverLibrary(dir.resolve("drivers"));
        long[] seen = {0};
        Path jar = library.download(OraclePlugin.OJDBC, n -> seen[0] = n);
        assertEquals(OraclePlugin.OJDBC.size(), Files.size(jar), "dimensione del jar scaricato");
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        assertEquals(OraclePlugin.OJDBC.sha256(), sha256, "SHA-256 del jar scaricato");
        assertTrue(seen[0] > 0, "il progresso del download arriva");
        assertTrue(library.isReady(new OraclePlugin().driverSource()));
    }

    @AfterAll
    static void chiudi() {
        if (library != null) {
            library.close();
        }
    }

    private static Secret password() {
        return Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_ORA_PASSWORD", ""));
    }

    private static ConnectionProfile profile(URI u, boolean sid) {
        String user = u.getUserInfo() == null ? "" : u.getUserInfo();
        Map<String, String> props = sid ? Map.of(OraclePlugin.SID_PROPERTY, "true") : Map.of();
        return new ConnectionProfile("ora", "prova", "oracle", u.getHost(), u.getPort(), u.getPath().substring(1),
                user, "", props, Environment.DEV, "", false, true, false);
    }

    private static DatabaseSession open(ConnectionProfile p) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), library).open(p, password());
    }

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows();
    }

    /** Esegue uno script come l'editor: diviso dallo splitter del dialetto. */
    private static int script(DatabaseSession s, String script) {
        List<SqlStatement> statements = new SqlScriptSplitter(SqlFlavor.ORACLE).split(script);
        for (SqlStatement st : statements) {
            s.execute(st.text(), ExecutionOptions.DEFAULT).join();
        }
        return statements.size();
    }

    /**
     * Toglie gli oggetti di prova, uno per uno. Se la prova si è fermata a metà
     * qualcuno manca: «non esiste» si ignora, ogni altro errore no.
     */
    private static void drop(DatabaseSession s, String... statements) {
        for (String sql : statements) {
            try {
                // Un DROP è distruttivo: il motore lo esegue solo confermato.
                s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
            } catch (java.util.concurrent.CompletionException e) {
                String message = String.valueOf(e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
                if (MISSING.stream().noneMatch(message::contains)) {
                    throw e;
                }
            }
        }
    }

    /** I nomi degli oggetti di un tipo nello schema, come li mostra il navigator. */
    private static List<String> navigator(DatabaseSession s, String schema, MetaKind kind) throws Exception {
        var md = s.metadata();
        var queue = new ArrayDeque<MetaNode>(md.roots().join());
        List<String> names = new ArrayList<>();
        int visited = 0;
        while (!queue.isEmpty() && visited++ < 400) {
            MetaNode node = queue.poll();
            boolean ours = node.schema() == null || node.schema().isEmpty() || node.schema().equalsIgnoreCase(schema);
            if (node.kind() == MetaKind.FOLDER && node.folderOf() == kind && ours) {
                md.children(node).join().forEach(n -> names.add(n.name()));
            } else if ((node.kind() == MetaKind.SCHEMA && node.name().equalsIgnoreCase(schema))
                    || (node.kind() == MetaKind.FOLDER && ours && node.table() == null)
                    || node.kind() == MetaKind.CATALOG) {
                queue.addAll(md.children(node).join());
            }
        }
        return names;
    }

    @Test
    void conIlServiceNameEseguePlSqlENavigaGliOggetti() throws Exception {
        URI u = URI.create(System.getenv("DEER_CLIENT_TEST_ORA"));
        String schema = u.getUserInfo().toUpperCase(Locale.ROOT);
        try (var s = open(profile(u, false))) {
            assertEquals(List.of(List.<Object>of(java.math.BigDecimal.ONE)), rows(s, "SELECT 1 FROM DUAL"));
            String setup = """
                    CREATE TABLE dc_clienti (id NUMBER PRIMARY KEY, nome VARCHAR2(50) NOT NULL);
                    CREATE SEQUENCE dc_seq START WITH 10;
                    CREATE OR REPLACE TRIGGER dc_clienti_id
                    BEFORE INSERT ON dc_clienti FOR EACH ROW
                    BEGIN
                      IF :NEW.id IS NULL THEN
                        :NEW.id := dc_seq.NEXTVAL;
                      END IF;
                    END;
                    /
                    CREATE OR REPLACE PACKAGE dc_pkg AS
                      FUNCTION quanti RETURN NUMBER;
                    END dc_pkg;
                    /
                    CREATE OR REPLACE PACKAGE BODY dc_pkg AS
                      FUNCTION quanti RETURN NUMBER IS
                        n NUMBER;
                      BEGIN
                        SELECT COUNT(*) INTO n FROM dc_clienti;
                        RETURN n;
                      END;
                    END dc_pkg;
                    /
                    CREATE SYNONYM dc_sin FOR dc_clienti;
                    CREATE MATERIALIZED VIEW dc_mv AS SELECT COUNT(*) AS n FROM dc_clienti;
                    BEGIN
                      INSERT INTO dc_clienti (nome) VALUES ('Ada');
                      INSERT INTO dc_clienti (nome) VALUES ('Grace');
                    END;
                    /
                    """;
            // Otto istruzioni: tabella, sequenza, trigger, specifica e corpo del
            // package, sinonimo, vista materializzata e blocco anonimo. I punti e
            // virgola dentro un blocco non dividono; la barra non fa parte del testo.
            List<String> parts = new SqlScriptSplitter(SqlFlavor.ORACLE).split(setup).stream()
                    .map(SqlStatement::text).toList();
            assertEquals(8, parts.size(), "lo splitter divide il PL/SQL sulla barra: " + parts);
            assertEquals("CREATE SEQUENCE dc_seq START WITH 10", parts.get(1));
            assertTrue(parts.get(2).startsWith("CREATE OR REPLACE TRIGGER") && parts.get(2).endsWith("END;"),
                    parts.get(2));
            assertTrue(parts.get(3).startsWith("CREATE OR REPLACE PACKAGE dc_pkg")
                    && parts.get(3).endsWith("END dc_pkg;"), parts.get(3));
            assertTrue(parts.get(4).startsWith("CREATE OR REPLACE PACKAGE BODY")
                    && parts.get(4).endsWith("END dc_pkg;"), parts.get(4));
            assertEquals("CREATE SYNONYM dc_sin FOR dc_clienti", parts.get(5));
            assertTrue(parts.get(7).startsWith("BEGIN") && parts.get(7).endsWith("END;"), parts.get(7));
            // Una corsa interrotta lascia gli oggetti: si riparte da uno schema pulito.
            drop(s, CLEANUP);
            try {
                assertEquals(8, script(s, setup));
                // Un CREATE con errori di compilazione non fallisce: lascia l'oggetto non valido.
                assertEquals(List.of(), rows(s, "SELECT object_name || ' ' || object_type FROM user_objects "
                        + "WHERE object_type IN ('TRIGGER', 'PACKAGE', 'PACKAGE BODY') AND status <> 'VALID'"),
                        "trigger e package compilano senza errori");
                assertEquals(List.of(List.<Object>of(java.math.BigDecimal.valueOf(2))),
                        rows(s, "SELECT dc_pkg.quanti FROM DUAL"));
                assertEquals(List.of(List.<Object>of(java.math.BigDecimal.TEN)),
                        rows(s, "SELECT MIN(id) FROM dc_sin"), "il trigger usa la sequenza");
                assertTrue(navigator(s, schema, MetaKind.TABLE).contains("DC_CLIENTI"));
                assertTrue(navigator(s, schema, MetaKind.SEQUENCE).contains("DC_SEQ"));
                assertTrue(navigator(s, schema, MetaKind.TRIGGER).contains("DC_CLIENTI_ID"));
                assertTrue(navigator(s, schema, MetaKind.PACKAGE).contains("DC_PKG"));
                assertTrue(navigator(s, schema, MetaKind.SYNONYM).contains("DC_SIN"));
                assertTrue(navigator(s, schema, MetaKind.MATERIALIZED_VIEW).contains("DC_MV"));
                MetaNode table = new MetaNode(MetaKind.TABLE, "DC_CLIENTI", null, schema, null, null, "", false);
                String ddl = s.metadata().ddl(table).join();
                assertTrue(ddl.toUpperCase(Locale.ROOT).contains("CREATE TABLE"), ddl);
                var plan = s.explain("SELECT * FROM dc_clienti WHERE id = 10", false, ExecutionOptions.DEFAULT)
                        .join();
                assertTrue(!plan.rows().isEmpty(), "DBMS_XPLAN restituisce il piano");
            } finally {
                drop(s, CLEANUP);
            }
        }
    }

    @Test
    void conIlSidSiCollegaAncheSenzaServiceName() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_ORA_SID");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_ORA_SID non impostato");
        try (var s = open(profile(URI.create(url), true))) {
            assertEquals(1, rows(s, "SELECT instance_name FROM v$instance").size());
        }
    }
}
