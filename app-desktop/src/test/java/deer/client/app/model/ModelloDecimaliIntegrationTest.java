package deer.client.app.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelReverse;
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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Il modello ricavato da uno schema vero e applicato a un altro tiene precisione e scala dei {@code numeric}.
 * Gira solo con {@code DEER_CLIENT_TEST_PG}, dalla versione 15; crea due schemi e li toglie.
 */
@Tag("servizio")
class ModelloDecimaliIntegrationTest {
    private static final String FROM = "dcdecimali_origine";
    private static final String TO = "dcdecimali_copia";

    @TempDir
    private Path dir;

    @Test
    void loSchemaCreatoDalModelloTieneGliStessiValori() throws Exception {
        try (DatabaseSession s = open()) {
            clean(s);
            try {
                s.execute("CREATE SCHEMA " + FROM, ExecutionOptions.DEFAULT).join();
                s.execute("CREATE SCHEMA " + TO, ExecutionOptions.DEFAULT).join();
                run(s, "CREATE TABLE " + FROM + ".misure (id integer PRIMARY KEY, libero numeric, prezzo decimal(2,5),"
                        + " arrotondato numeric(4,-2), quota numeric(7,3), lunga numeric(14,18))");
                run(s, "INSERT INTO " + FROM + ".misure VALUES (1, 1234567.123456, 0.00042, 441.1, 42.347, 0.00001),"
                        + " (2, 123456789012345.123456, 0.00008, 262.23, 1.441, NULL)");
                TableInfo from = table(s, FROM);
                DataModel model = ModelReverse.fromTables("misure", List.of(from), s.plugin()).model();
                assertEquals(List.of("integer", "decimal", "decimal(2,5)", "decimal(4,-2)", "decimal(7,3)",
                        "decimal(14,18)"), model.entities().getFirst().attributes().stream()
                        .map(DataModel.Attribute::type).toList());
                run(s, ModelSchema.ddl(model, s.plugin(), null, TO));

                assertEquals(types(s, FROM), types(s, TO));
                run(s, "INSERT INTO " + TO + ".misure SELECT * FROM " + FROM + ".misure");
                assertEquals("[[0]]", rows(s, "SELECT count(*) FROM (TABLE " + FROM + ".misure EXCEPT TABLE " + TO
                        + ".misure) d"));
                assertTrue(compare(s, model, from).isEmpty());
                assertTrue(compare(s, model, table(s, TO)).isEmpty());

                // Una precisione cambiata si vede, e lo script la riporta com'era.
                run(s, "ALTER TABLE " + TO + ".misure ALTER libero TYPE numeric(24,4), ALTER arrotondato TYPE numeric(4,0)");
                ModelCompare.Comparison changed = compare(s, model, table(s, TO));
                assertEquals(List.of("arrotondato", "libero"), changed.result().differences().getFirst().items()
                        .stream().map(i -> i.name()).sorted().toList());
                run(s, changed.script());
                assertEquals(types(s, FROM), types(s, TO));
            } finally {
                clean(s);
            }
        }
    }

    private static ModelCompare.Comparison compare(DatabaseSession s, DataModel model, TableInfo table) {
        return ModelCompare.compare(model, List.of(table), s.plugin(), null, table.table().schema(), false);
    }

    private static TableInfo table(DatabaseSession s, String schema) throws Exception {
        return s.metadata().tableInfo(new MetaNode(MetaKind.TABLE, "misure", null, schema, null, null, "", false))
                .join();
    }

    private static String types(DatabaseSession s, String schema) {
        return rows(s, "SELECT attname, format_type(atttypid, atttypmod) FROM pg_attribute WHERE attrelid = '" + schema
                + ".misure'::regclass AND attnum > 0 ORDER BY attnum");
    }

    private static String rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows().toString();
    }

    private static void clean(DatabaseSession s) {
        run(s, "DROP SCHEMA IF EXISTS " + FROM + " CASCADE");
        run(s, "DROP SCHEMA IF EXISTS " + TO + " CASCADE");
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
