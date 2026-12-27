package deer.client.app.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelSchema;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlScriptSplitter;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * I predefiniti del modello confrontati con ciò che PostgreSQL ne scrive nel catalogo. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}; crea uno schema e lo toglie.
 */
@Tag("servizio")
class ModelloPredefinitiIntegrationTest {
    private static final String SCHEMA = "dcpredefiniti_predefiniti";

    @TempDir
    private Path dir;

    private static DataModel model(String stato) {
        List<DataModel.Attribute> columns = new ArrayList<>();
        String[][] all = {{"stato", "text(12)", stato}, {"nota", "text", "'l''altro'"}, {"meno", "integer", "-1"},
            {"grande", "bigint", "5"}, {"sconto", "decimal(5,2)", "-1.50"}, {"peso", "double", "0.5"},
            {"attivo", "boolean", "FALSE"}, {"giorno", "date", "'2020-01-01'"}, {"creato", "timestamp", "Now()"},
            {"quando", "timestamp", "'2020-01-01 10:00:00'"}, {"ora", "time", "'10:00:00'"},
            {"codice", "uuid", "'0b9f8c1e-6b1d-4c4e-9f3a-2f5d1c7e8a90'"}, {"dati", "json", "'{}'"},
            {"cast_scritto", "text(12)", "'nuovo'::character varying"}, {"niente", "text(12)", "NULL"}};
        columns.add(new DataModel.Attribute("id", "integer", true, "", ""));
        for (String[] c : all) {
            columns.add(new DataModel.Attribute(c[0], c[1], true, c[2], ""));
        }
        return new DataModel(DataModel.FORMAT, "predefiniti", List.of(DataModel.Entity.of("clienti", columns,
                List.of("id"))), List.of(), List.of());
    }

    @Test
    void unPredefinitoGiaApplicatoNonEUnaDifferenza() throws Exception {
        try (DatabaseSession s = open()) {
            clean(s);
            try {
                run(s, "CREATE SCHEMA " + SCHEMA);
                run(s, ModelSchema.ddl(model("'nuovo'"), s.plugin(), null, SCHEMA));
                ModelCompare.Comparison same = compare(s, model("'nuovo'"));
                assertTrue(same.isEmpty(), same.result().differences() + same.script());
                assertEquals("", same.script());

                // Il testo tra gli apici conta, maiuscole comprese; applicato una volta, non si ripropone.
                for (String other : List.of("'Nuovo'", "'nuovo '", "'vecchio'")) {
                    ModelCompare.Comparison changed = compare(s, model(other));
                    assertEquals("ALTER TABLE \"" + SCHEMA + "\".\"clienti\" ALTER COLUMN \"stato\" SET DEFAULT " + other
                            + ";", changed.script().strip());
                    run(s, changed.script());
                    assertTrue(compare(s, model(other)).isEmpty(), other);
                }
                assertEquals("[['vecchio'::character varying]]", rows(s, "SELECT column_default FROM"
                        + " information_schema.columns WHERE table_schema = '" + SCHEMA + "' AND column_name = 'stato'"));
            } finally {
                clean(s);
            }
        }
    }

    private static ModelCompare.Comparison compare(DatabaseSession s, DataModel model) throws Exception {
        TableInfo read = s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "clienti", null, SCHEMA, null, null, "",
                false)).join();
        return ModelCompare.compare(model, List.of(read), s.plugin(), null, SCHEMA, false);
    }

    private static String rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows().toString();
    }

    private static void clean(DatabaseSession s) {
        run(s, "DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
    }

    private static void run(DatabaseSession s, String script) {
        for (var st : new SqlScriptSplitter(s.plugin().flavor()).split(script)) {
            if (!st.text().lines().allMatch(l -> l.isBlank() || l.strip().startsWith("--"))) {
                s.execute(st.text(), ExecutionOptions.DEFAULT.confirm()).join();
            }
        }
    }

    private DatabaseSession open() throws Exception {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        assumeTrue(url != null && !url.isBlank(), "serve DEER_CLIENT_TEST_PG");
        URI u = URI.create(url);
        ConnectionProfile profile = new ConnectionProfile("prova", "prova", "postgresql", u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV, "", false, true, false);
        ConnectionFactory factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir));
        try (Secret password = Secret.of(System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            return factory.open(profile, password);
        }
    }
}
