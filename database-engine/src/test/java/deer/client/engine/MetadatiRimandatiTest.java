package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ExecutionResult;
import deer.client.sql.SqlFlavor;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * I metadati di un risultato che costano un viaggio al server arrivano dopo
 * la prima pagina solo a chi lo chiede e solo dove il plugin sa dare i tipi
 * senza quel viaggio. Le colonne complete sono sempre quelle di
 * un'esecuzione che le aspetta: la tabella d'origine serve alle maschere per
 * tabella e all'intestazione della griglia.
 */
class MetadatiRimandatiTest {

    /** Un plugin su H2 in memoria che dà i nomi dei tipi a modo suo, come farebbe senza il catalogo. */
    private static final class QuickPlugin implements DatabasePlugin {
        final AtomicInteger asked = new AtomicInteger();
        /** Che cosa risponde: i tipi, niente, un tipo in meno o un errore. */
        volatile String mode = "tipi";

        @Override
        public String id() {
            return "rapido";
        }

        @Override
        public String displayName() {
            return "Rapido";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return true;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("org.h2.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "jdbc:h2:mem:rapido";
        }

        @Override
        public Optional<List<String>> quickTypeNames(ResultSet rs) throws SQLException {
            asked.incrementAndGet();
            ResultSetMetaData md = rs.getMetaData();
            List<String> out = new ArrayList<>();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                out.add("base:" + md.getColumnTypeName(i));
            }
            return switch (mode) {
                case "tipi" -> Optional.of(out);
                case "niente" -> Optional.empty();
                case "uno in meno" -> Optional.of(out.subList(1, out.size()));
                default -> throw new SQLException("driver inatteso");
            };
        }
    }

    private static final ExecutionOptions DEFERRED = ExecutionOptions.DEFAULT.withDeferredOrigin(true);
    private static final String QUERY = "SELECT id, email FROM clienti ORDER BY id";

    private static DatabaseSession session(QuickPlugin plugin, String name) throws SQLException {
        ConnectionProfile p = new ConnectionProfile("r", "rapido", "rapido", "", 0, name, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
        String url = "jdbc:h2:mem:" + name;
        Connection c = DriverManager.getConnection(url, "sa", "");
        DatabaseSession s = new DatabaseSession(p, plugin, c, () -> {
            try {
                return DriverManager.getConnection(url, "sa", "");
            } catch (SQLException e) {
                throw deer.client.db.DatabaseException.of(e);
            }
        });
        s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, email VARCHAR(80))", ExecutionOptions.DEFAULT).join();
        for (int i = 1; i <= 5; i++) {
            s.execute("INSERT INTO clienti VALUES (" + i + ", 'c" + i + "@example.org')", ExecutionOptions.DEFAULT)
                    .join();
        }
        return s;
    }

    private static ExecutionResult.Rows run(DatabaseSession s, String sql, ExecutionOptions options) {
        return (ExecutionResult.Rows) s.execute(sql, options).join();
    }

    private static List<ColumnInfo> full(ExecutionResult.Rows rows) throws Exception {
        return rows.fullColumns().get(10, TimeUnit.SECONDS);
    }

    @Test
    void senzaChiederloLeColonneArrivanoCompleteConLaPrimaPagina() throws Exception {
        QuickPlugin plugin = new QuickPlugin();
        try (DatabaseSession s = session(plugin, "aspetta")) {
            ExecutionResult.Rows rows = run(s, QUERY, ExecutionOptions.DEFAULT);
            assertEquals(0, plugin.asked.get(), "il plugin non viene nemmeno interrogato");
            assertTrue(rows.fullColumns().isDone());
            assertSame(rows.columns(), rows.fullColumns().join());
            assertTrue(rows.columns().getFirst().sourceTable().endsWith("CLIENTI"),
                    rows.columns().getFirst().sourceTable());
        }
    }

    @Test
    void chiedendoloLaPrimaPaginaHaITipiDelPluginELaTabellaArrivaDopo() throws Exception {
        QuickPlugin plugin = new QuickPlugin();
        try (DatabaseSession s = session(plugin, "rimanda")) {
            List<ColumnInfo> eager = run(s, "SELECT id, email FROM clienti", ExecutionOptions.DEFAULT).columns();
            ExecutionResult.Rows rows = run(s, QUERY, DEFERRED);
            assertEquals(List.of("ID", "EMAIL"), rows.columns().stream().map(ColumnInfo::label).toList());
            assertEquals(List.of("base:INTEGER", "base:CHARACTER VARYING"),
                    rows.columns().stream().map(ColumnInfo::typeName).toList());
            assertEquals(List.of("", ""), rows.columns().stream().map(ColumnInfo::sourceTable).toList());
            assertEquals(eager.stream().map(ColumnInfo::jdbcType).toList(),
                    rows.columns().stream().map(ColumnInfo::jdbcType).toList());
            assertEquals(5, rows.rows().size());
            // Il cursore è già chiuso (non ci sono altre righe): i metadati completi arrivano lo stesso.
            assertEquals(eager, full(rows), "le colonne complete sono quelle di chi le aspetta");
        }
    }

    @Test
    void conIlCursoreApertoLePagineSuccessiveSiLeggonoComePrima() throws Exception {
        QuickPlugin plugin = new QuickPlugin();
        try (DatabaseSession s = session(plugin, "pagine")) {
            ExecutionResult.Rows rows = run(s, QUERY, new ExecutionOptions(2, 2, false).withDeferredOrigin(true));
            assertTrue(rows.hasMore());
            assertTrue(full(rows).getFirst().sourceTable().endsWith("CLIENTI"));
            ExecutionResult.Rows next = s.fetchMore(2).join();
            assertEquals(List.of(3, "c3@example.org"), next.rows().getFirst());
        }
    }

    @Test
    void rieseguendoLaStessaQueryLeColonneCompleteValgonoSubito() throws Exception {
        QuickPlugin plugin = new QuickPlugin();
        try (DatabaseSession s = session(plugin, "riesegue")) {
            List<ColumnInfo> first = full(run(s, QUERY, DEFERRED));
            ExecutionResult.Rows again = run(s, QUERY, DEFERRED);
            assertEquals(first, again.columns(), "nome del tipo e tabella dell'ultima volta");
            assertSame(again.columns(), full(again), "niente è cambiato: la stessa lista");
            // Un'altra istruzione con colonne diverse non eredita nulla.
            ExecutionResult.Rows other = run(s, "SELECT email FROM clienti", DEFERRED);
            assertEquals("", other.columns().getFirst().sourceTable());
            assertNotEquals(other.columns(), full(other));
        }
    }

    @Test
    void seLaTabellaDietroLaStessaQueryCambiaLeColonneCompleteSiCorreggono() throws Exception {
        QuickPlugin plugin = new QuickPlugin();
        try (DatabaseSession s = session(plugin, "cambia")) {
            String sql = "SELECT id, email FROM v";
            s.execute("CREATE TABLE altri (id INTEGER, email VARCHAR(80))", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE SYNONYM v FOR clienti", ExecutionOptions.DEFAULT).join();
            assertTrue(full(run(s, sql, DEFERRED)).getFirst().sourceTable().endsWith("CLIENTI"));
            s.execute("DROP SYNONYM v", ExecutionOptions.DEFAULT.confirm()).join();
            s.execute("CREATE SYNONYM v FOR altri", ExecutionOptions.DEFAULT).join();
            ExecutionResult.Rows after = run(s, sql, DEFERRED);
            assertTrue(full(after).getFirst().sourceTable().endsWith("ALTRI"), full(after).toString());
        }
    }

    @Test
    void seIlPluginNonHaUnaStradaPiuCortaSiLeggeTuttoSubito() throws Exception {
        for (String mode : List.of("niente", "uno in meno", "errore")) {
            QuickPlugin plugin = new QuickPlugin();
            plugin.mode = mode;
            try (DatabaseSession s = session(plugin, "senza" + mode.length())) {
                ExecutionResult.Rows rows = run(s, QUERY, DEFERRED);
                assertEquals(1, plugin.asked.get(), mode);
                assertTrue(rows.fullColumns().isDone(), mode);
                assertSame(rows.columns(), rows.fullColumns().join(), mode);
                assertEquals("INTEGER", rows.columns().getFirst().typeName(), mode);
                assertTrue(rows.columns().getFirst().sourceTable().endsWith("CLIENTI"), mode);
            }
        }
    }

    @Test
    void leOpzioniDerivateTengonoLaScelta() {
        assertTrue(DEFERRED.confirm().withTrace(7).withLazyLobs(true).withServerOutput(null).deferOrigin());
        assertEquals(false, ExecutionOptions.DEFAULT.deferOrigin());
        assertEquals(false, DEFERRED.withDeferredOrigin(false).deferOrigin());
    }
}
