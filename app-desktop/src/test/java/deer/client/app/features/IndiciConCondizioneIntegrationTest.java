package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.admin.IndexAnalysis;
import deer.client.db.admin.IndexFinding;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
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
 * {@link IndiciConCondizioneTest} su un PostgreSQL vero, fra due schemi. Gira solo con
 * {@code DEER_CLIENT_TEST_PG}; crea due schemi suoi e li toglie.
 */
@Tag("servizio")
class IndiciConCondizioneIntegrationTest {
    private static final String FROM = "dccondizioni_progetti";
    private static final String TO = "dccondizioni_uffici";

    @TempDir
    private Path dir;

    @Test
    void loScriptPortaCondizioneEFunzioniNellAltroSchema() throws Exception {
        try (DatabaseSession s = open()) {
            clean(s);
            try {
                for (String schema : List.of(FROM, TO)) {
                    run(s, "CREATE SCHEMA " + schema);
                    run(s, "CREATE FUNCTION " + schema + ".pulita(text) RETURNS text IMMUTABLE LANGUAGE sql "
                            + "AS 'SELECT lower($1)'");
                }
                table(s, FROM, "");
                run(s, "CREATE UNIQUE INDEX solo_attivi ON " + FROM + ".codici (zona) WHERE attivo");
                run(s, "CREATE UNIQUE INDEX pulite ON " + FROM + ".codici (" + FROM + ".pulita(nota), id)");
                IndiciConCondizioneTest.migrate(s, FROM, s, TO);
                check(s);

                // Con una condizione opposta sotto lo stesso nome, il confronto la vede e la cambia.
                run(s, "TRUNCATE " + TO + ".codici");
                run(s, "DROP INDEX " + TO + ".solo_attivi");
                run(s, "CREATE UNIQUE INDEX solo_attivi ON " + TO + ".codici (zona) WHERE NOT attivo");
                IndiciConCondizioneTest.migrate(s, FROM, s, TO);
                check(s);
            } finally {
                clean(s);
            }
        }
    }

    @Test
    void rinominareUnaColonnaECambiareIlSuoIndiceInsiemeNonLoPerde() throws Exception {
        try (DatabaseSession s = open()) {
            clean(s);
            try {
                run(s, "CREATE SCHEMA " + TO);
                table(s, TO, "");
                run(s, "CREATE INDEX solo_attivi ON " + TO + ".codici (zona DESC) WHERE attivo");
                IndiciConCondizioneTest.renameAndChange(s, TO);
                run(s, "ALTER TABLE " + TO + ".codici RENAME COLUMN valido TO attivo");
                check(s);
            } finally {
                clean(s);
            }
        }
    }

    /** Due casi, con la lista intera delle istruzioni proposte. */
    @Test
    void loScriptInteroDellAnalisiToglieSoloIlDoppioneVero() throws Exception {
        try (DatabaseSession s = open()) {
            clean(s);
            try {
                run(s, "CREATE SCHEMA " + FROM);
                table(s, FROM, ", \"Nota\" text");
                run(s, "CREATE UNIQUE INDEX a_attivi ON " + FROM + ".codici (zona) WHERE attivo");
                run(s, "CREATE UNIQUE INDEX b_inattivi ON " + FROM + ".codici (zona) WHERE NOT attivo");
                run(s, "CREATE UNIQUE INDEX c_interno ON " + FROM + ".codici (nota)");
                run(s, "CREATE UNIQUE INDEX d_esterno ON " + FROM + ".codici (\"Nota\")");
                run(s, "CREATE INDEX coppia1 ON " + FROM + ".codici (attivo)");
                run(s, "CREATE INDEX coppia2 ON " + FROM + ".codici (attivo)");
                var tables = IndiciConCondizioneTest.tables(s, FROM);
                List<IndexFinding> unused = s.metadata().query(s.plugin().admin().unusedIndexes().orElseThrow().sql()
                        .replace("?", "'" + FROM + "'"), 100).join().rows().stream().map(r -> IndexAnalysis.unused(
                                s.plugin(), tables.getFirst().table(), r.get(1), r.get(2))).toList();
                assertEquals(2, unused.size(), unused.toString());
                List<IndexFinding> all = IndexAnalysis.withUnused(tables, IndexAnalysis.analyze(s.plugin(), tables),
                        unused);
                assertEquals(List.of("DROP INDEX \"" + FROM + "\".\"coppia2\";"),
                        all.stream().map(IndexFinding::script).toList());
                run(s, "DROP INDEX \"" + FROM + "\".\"coppia2\"");
                run(s, "INSERT INTO " + FROM + ".codici (id, zona, attivo, nota, \"Nota\") VALUES "
                        + "(1, 'Roma', true, 'a', 'A'), (2, 'Roma', false, 'b', 'B')");
                for (String row : List.of("(3, 'Roma', false, 'c', 'C')", "(3, 'Pisa', false, 'c', 'B')")) {
                    assertThrows(CompletionException.class, () -> run(s, "INSERT INTO " + FROM
                            + ".codici (id, zona, attivo, nota, \"Nota\") VALUES " + row));
                }
            } finally {
                clean(s);
            }
        }
    }

    private static void table(DatabaseSession s, String schema, String more) {
        run(s, "CREATE TABLE " + schema + ".codici (id integer PRIMARY KEY, zona text, attivo boolean, nota text"
                + more + ")");
    }

    private static void check(DatabaseSession s) {
        run(s, "INSERT INTO " + TO + ".codici (id, zona, attivo) VALUES (1, 'Roma', true), (2, 'Roma', false), "
                + "(3, 'Roma', false)");
        assertThrows(CompletionException.class,
                () -> run(s, "INSERT INTO " + TO + ".codici (id, zona, attivo) VALUES (4, 'Roma', true)"));
    }

    private static void run(DatabaseSession s, String sql) {
        IndiciConCondizioneTest.run(s, sql);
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

    private static void clean(DatabaseSession s) {
        for (String schema : List.of(FROM, TO)) {
            run(s, "DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }
}
