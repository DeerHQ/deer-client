package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.app.features.SchemaComparison.Result;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il confronto di schemi con {@code _}, {@code %} e {@code \\} nel nome
 * su un server vero: due schemi uguali restano uguali anche se un terzo
 * ha un nome simile, e lo script non tocca la chiave primaria. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}; crea i suoi schemi e li toglie.
 */
@Tag("servizio")
class ConfrontoNomiIntegrationTest {
    /** Un nome simile al primo per chi legge {@code _} e {@code %} come jolly, e quello del modello sano. */
    private record Names(String schema, String lookalike, String table, String tableLookalike) {}

    private static final String MODEL = "dcnomi modello";
    private static final List<Names> CASES = List.of(
            new Names("dcnomi_a", "dcnomixa", "lista_a", "lista1a"),
            new Names("dcnomi%a", "dcnomi altro a", "lista%a", "lista piccola a"),
            new Names("dcnomi\\_a", "dcnomi_a", "lista\\_a", "lista_a"));

    @TempDir
    private Path dir;

    @Test
    void unoSchemaConUnNomeSimileNonEntraNelConfronto() throws Exception {
        try (DatabaseSession s = open()) {
            for (Names n : CASES) {
                clean(s, n);
                try {
                    for (String schema : List.of(n.schema(), MODEL)) {
                        run(s, "CREATE SCHEMA " + q(schema));
                        run(s, "CREATE TABLE " + q(schema) + ".contatti (id integer PRIMARY KEY, nome text)");
                        run(s, "CREATE TABLE " + q(schema) + "." + q(n.table()) + " (id integer PRIMARY KEY, nome text)");
                        run(s, "CREATE TABLE " + q(schema) + "." + q(n.tableLookalike()) + " (titolo text)");
                        run(s, "INSERT INTO " + q(schema) + ".contatti VALUES (1, 'Roma')");
                    }
                    run(s, "CREATE SCHEMA " + q(n.lookalike()));
                    run(s, "CREATE TABLE " + q(n.lookalike()) + ".contatti (id integer PRIMARY KEY, telefono text)");
                    run(s, "CREATE TABLE " + q(n.lookalike()) + ".privati (id integer PRIMARY KEY)");

                    assertEquals(List.of(), compare(s, n.schema(), MODEL).differences(), n.toString());
                    assertEquals(List.of(), compare(s, MODEL, n.schema()).differences(), n.toString());

                    // Con una differenza vera lo script fa solo quella, nelle due direzioni.
                    run(s, "ALTER TABLE " + q(MODEL) + ".contatti ADD COLUMN email text");
                    Result back = compare(s, n.schema(), MODEL);
                    assertEquals(List.of("ALTER TABLE " + q(MODEL) + ".\"contatti\" DROP COLUMN \"email\""),
                            script(s, back, n.schema(), MODEL));
                    List<String> forward = script(s, compare(s, MODEL, n.schema()), MODEL, n.schema());
                    assertEquals(1, forward.size(), forward.toString());
                    forward.forEach(sql -> run(s, sql));
                    assertEquals(List.of(), compare(s, MODEL, n.schema()).differences(), n.toString());
                    var refused = assertThrows(CompletionException.class,
                            () -> run(s, "INSERT INTO " + q(n.schema()) + ".contatti VALUES (1, 'Milano')"));
                    assertTrue(refused.getMessage().contains("contatti_pkey"), refused.getMessage());
                } finally {
                    clean(s, n);
                }
            }
        }
    }

    private static List<String> script(DatabaseSession s, Result r, String source, String target) {
        return SchemaComparison.migration(r, new PluginDdlDialect(s.plugin()), source, null, target, false);
    }

    private static Result compare(DatabaseSession s, String source, String target) throws Exception {
        return SchemaComparison.compare(
                SchemaCompareView.tables(s.metadata(), new SchemaRef(null, source), true).join(),
                SchemaCompareView.tables(s.metadata(), new SchemaRef(null, target), true).join(), Options.DEFAULT);
    }

    private DatabaseSession open() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "DEER_CLIENT_TEST_PG non impostato");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("pg", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
        try (Secret pw = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir)).open(profile, pw);
        }
    }

    private static String q(String name) {
        return "\"" + name + "\"";
    }

    private static void clean(DatabaseSession s, Names n) {
        for (String schema : List.of(n.schema(), n.lookalike(), MODEL)) {
            run(s, "DROP SCHEMA IF EXISTS " + q(schema) + " CASCADE");
        }
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }
}
