package deer.client.app.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ColumnInfo;
import deer.client.db.DataFileEngine;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.RowSink;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.transfer.EngineTableWriter;
import deer.client.transfer.ParquetWriter;
import deer.client.transfer.RowWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I {@code numeric} di un PostgreSQL vero nel motore locale: dalle
 * righe caricate nella griglia, da tutte le righe in un Parquet e nella
 * tabella di una federazione, riga per riga e nei totali. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}.
 */
@Tag("servizio")
class DecimaliPostgresIntegrationTest {
    private static final List<String> TABLE = List.of(
            "CREATE TEMP TABLE pagamenti (k int PRIMARY KEY, codice numeric(20,0), prezzo numeric(20,2),"
                    + " aliquota numeric(30,10), altro bigint)",
            "INSERT INTO pagamenti VALUES"
                    + " (1, 9007199254740992, 123456789012345.67, 123456789012345678.1234567890, 9007199254740992),"
                    + " (2, 9007199254740993, 123456789012345.68, 123456789012345678.1234567891, 9007199254740993),"
                    + " (3, -5, -0.01, NULL, -1), (4, NULL, NULL, -0.0000000001, NULL)");
    /** Le ultime due colonne sono calcolate: il server non ne dice precisione e scala. */
    private static final String QUERY = "SELECT *, codice / 3 AS terzo, sum(prezzo) OVER () AS somma FROM pagamenti"
            + " ORDER BY k";

    @TempDir
    private Path dir;

    @Test
    void iNumericRestanoEsattiNeiTrePercorsi() throws Exception {
        PluginRegistry registry = PluginRegistry.load();
        DatabasePlugin duck = registry.all().stream().filter(p -> p.dataFileEngine().isPresent()).findFirst()
                .orElseThrow();
        assumeTrue(duck.unavailableHere().isEmpty(), "motore locale non disponibile qui");
        DataFileEngine engine = duck.dataFileEngine().orElseThrow();
        try (DatabaseSession s = open(registry);
                Connection c = DriverManager.getConnection("jdbc:duckdb:" + dir.resolve("motore.duckdb"))) {
            for (String sql : TABLE) {
                s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
            }
            var grid = (ExecutionResult.Rows) s.execute(QUERY, ExecutionOptions.DEFAULT).join();
            for (List<ColumnInfo> columns : List.of(grid.columns(), grid.fullColumns().join())) {
                assertEquals(List.of("20,0", "20,2", "30,10"), columns.subList(1, 4).stream()
                        .map(i -> i.precision() + "," + i.scale()).toList());
            }
            Path loaded = dir.resolve("caricate.parquet");
            try (RowWriter w = new ParquetWriter(c, duck, engine, loaded, false)) {
                w.start(grid.columns());
                for (List<Object> row : grid.rows()) {
                    w.row(row);
                }
                w.end();
            }
            Path all = dir.resolve("tutte.parquet");
            try (RowWriter w = new ParquetWriter(c, duck, engine, all, false)) {
                s.stream(QUERY, ExecutionOptions.DEFAULT, sink(w)).join();
            }
            try (RowWriter w = new EngineTableWriter(c, duck, engine, "fonte", "pagamenti")) {
                s.stream(QUERY, ExecutionOptions.DEFAULT, sink(w)).join();
            }
            for (String from : List.of(engine.scan(loaded, DataFileEngine.Format.PARQUET),
                    engine.scan(all, DataFileEngine.Format.PARQUET), "fonte.pagamenti")) {
                check(c, from, grid.rows());
            }
        }
    }

    private static void check(Connection c, String from, List<List<Object>> expected) throws Exception {
        try (Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT * FROM " + from + " ORDER BY k")) {
                for (List<Object> row : expected) {
                    rs.next();
                    for (int i = 0; i < row.size(); i++) {
                        assertEquals(decimal(row.get(i)), decimal(rs.getObject(i + 1)), from + " colonna " + (i + 1));
                    }
                }
            }
            List<String> totals = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("SELECT count(DISTINCT codice), sum(prezzo), count(DISTINCT aliquota),"
                    + " count(DISTINCT altro) FROM " + from)) {
                rs.next();
                for (int i = 1; i <= 4; i++) {
                    totals.add(rs.getString(i));
                }
            }
            assertEquals(List.of("3", "246913578024691.34", "3", "3"), totals, from);
        }
    }

    private static BigDecimal decimal(Object v) {
        return v == null ? null : new BigDecimal(v.toString()).stripTrailingZeros();
    }

    private static RowSink sink(RowWriter w) {
        return new RowSink() {
            @Override
            public void start(List<ColumnInfo> columns) throws IOException {
                w.start(columns);
            }

            @Override
            public void row(List<Object> values) throws IOException {
                w.row(values);
            }

            @Override
            public void end() throws IOException {
                w.end();
            }
        };
    }

    private DatabaseSession open(PluginRegistry registry) throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("pg", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            return new ConnectionFactory(registry, new DriverLibrary(dir)).open(profile, pw);
        }
    }
}
