package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.IsolationLevel;
import deer.client.core.Secret;
import deer.client.db.ExecutionResult;
import deer.client.db.ExplainedDatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableOrigin;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * La tabella che una lettura ha letto, stabilita sulla sessione: la griglia scrive solo in quella.
 * Come le altre prove su PostgreSQL, con {@code DEER_CLIENT_TEST_PG}.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresOrigineIntegrationTest {
    private static final ExecutionOptions LOCATE = ExecutionOptions.DEFAULT.withLocateTable(true);

    private static ConnectionProfile profile() {
        URI u = PostgresIntegrationTest.server();
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                true);
    }

    private static void run(DatabaseSession s, String... sql) {
        for (String st : sql) {
            s.execute(st, new ExecutionOptions(100, 1000, true)).join();
        }
    }

    private static ExecutionResult.Rows read(DatabaseSession s, String sql) {
        return (ExecutionResult.Rows) s.execute(sql, LOCATE).join();
    }

    private static TableOrigin table(String schema, String name) {
        return new TableOrigin(null, schema, true, name, true);
    }

    private static void prepare(DatabaseSession s) {
        clean(s);
        run(s, "CREATE SCHEMA dcorigine_filiale", "CREATE SCHEMA dcorigine_ufficio",
                "CREATE TABLE dcorigine_filiale.dcorigine_persone (id int PRIMARY KEY, nome text)",
                "CREATE TABLE dcorigine_ufficio.dcorigine_persone (id int PRIMARY KEY, nome text)",
                "CREATE TABLE public.dcorigine_persone (id int PRIMARY KEY, nome text)",
                "CREATE TABLE public.\"Dcorigine_persone\" (id int PRIMARY KEY, nome text)",
                "INSERT INTO dcorigine_filiale.dcorigine_persone VALUES (1, 'filiale')",
                "INSERT INTO dcorigine_ufficio.dcorigine_persone VALUES (1, 'ufficio')",
                "INSERT INTO public.dcorigine_persone VALUES (1, 'public'), (2, 'altra')",
                "INSERT INTO public.\"Dcorigine_persone\" VALUES (1, 'maiuscola')");
    }

    /** Salva come la griglia: la tabella è quella dell'origine, la riga quella della chiave. */
    private static void save(DatabaseSession s, ExecutionResult.Rows read, String name) throws Exception {
        TableOrigin origin = read.origin();
        MetaNode node = new MetaNode(MetaKind.TABLE, origin.table(), origin.catalog(), origin.schema(), null, null,
                "", false);
        DataEditor editor = new DataEditor(s.plugin(), s.metadata().tableInfo(node).join());
        RowChange change = new RowChange.Update(Map.of("id", read.rows().getFirst().getFirst()),
                Map.of("nome", name));
        s.apply(editor.statements(List.of(change)), ExecutionOptions.DEFAULT).join();
    }

    /** Tutte le righe delle quattro tabelle: filiale, ufficio, public e quella con la maiuscola. */
    private static List<String> names(DatabaseSession s) {
        return read(s, "SELECT nome FROM (SELECT 1 AS t, id, nome FROM dcorigine_filiale.dcorigine_persone"
                + " UNION ALL SELECT 2, id, nome FROM dcorigine_ufficio.dcorigine_persone"
                + " UNION ALL SELECT 3, id, nome FROM public.dcorigine_persone"
                + " UNION ALL SELECT 4, id, nome FROM public.\"Dcorigine_persone\") x ORDER BY t, id").rows().stream()
                .map(r -> String.valueOf(r.getFirst())).toList();
    }

    private static Object value(DatabaseSession s, String sql) {
        return read(s, sql).rows().getFirst().getFirst();
    }

    private static void clean(DatabaseSession s) {
        run(s, "DROP SCHEMA IF EXISTS dcorigine_filiale CASCADE", "DROP SCHEMA IF EXISTS dcorigine_ufficio CASCADE",
                "DROP TABLE IF EXISTS public.dcorigine_persone, public.\"Dcorigine_persone\"");
    }

    @Test
    void laTabellaEQuellaDelPercorsoDellaSessioneAlMomentoDellaLettura(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(s);
            try {
                String sql = "SELECT id, nome FROM Dcorigine_persone";
                assertEquals(table("public", "dcorigine_persone"), read(s, sql).origin());
                assertEquals(table("public", "Dcorigine_persone"),
                        read(s, "SELECT id, nome FROM \"Dcorigine_persone\"").origin());
                // Scritto a mano, come chi non usa il selettore.
                run(s, "SET search_path TO dcorigine_filiale, public");
                assertEquals("dcorigine_filiale", s.movedSchema().orElseThrow());
                assertEquals(table("dcorigine_filiale", "dcorigine_persone"), read(s, sql).origin());
                // Il primo schema del percorso non ha la tabella: conta il primo che la ha.
                run(s, "CREATE SCHEMA IF NOT EXISTS dcorigine_vuoto", "SET search_path TO dcorigine_vuoto, public");
                assertEquals(table("public", "dcorigine_persone"), read(s, sql).origin());
                run(s, "DROP SCHEMA dcorigine_vuoto", "CREATE TEMP TABLE dcorigine_persone (id int PRIMARY KEY, nome text)");
                assertNull(read(s, sql).origin(), "una tabella temporanea non si salva da un'altra sessione");
            } finally {
                run(s, "DROP SCHEMA IF EXISTS dcorigine_vuoto", "DROP TABLE IF EXISTS pg_temp.dcorigine_persone",
                        "RESET search_path");
                clean(s);
            }
        }
    }

    @Test
    void ilSalvataggioCambiaSoloLaRigaDellaTabellaLetta(@TempDir Path dir) throws Exception {
        String sql = "SELECT id, nome FROM Dcorigine_persone WHERE id = 1";
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir);
                DatabaseSession other = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(other);
            try {
                // Due schede sulla stessa connessione: vale lo schema scelto per ultimo.
                run(s, "SET search_path TO dcorigine_filiale", "SET search_path TO dcorigine_ufficio");
                save(s, read(s, sql), "u2");
                assertEquals(List.of("filiale", "u2", "public", "altra", "maiuscola"), names(other));

                run(s, "SET search_path TO dcorigine_filiale, public");
                save(s, read(s, sql), "f2");
                assertEquals(List.of("f2", "u2", "public", "altra", "maiuscola"), names(other));

                run(s, "SET search_path TO public");
                save(s, read(s, sql), "p2");
                assertEquals(List.of("f2", "u2", "p2", "altra", "maiuscola"), names(other));

                save(s, read(s, "SELECT id, nome FROM \"Dcorigine_persone\""), "m2");
                assertEquals(List.of("f2", "u2", "p2", "altra", "m2"), names(other));
            } finally {
                clean(other);
            }
        }
    }

    /** Il percorso predefinito: la tabella dello schema dell'utente viene prima di quella di {@code public}. */
    @Test
    void loSchemaDellUtenteVienePrimaDiPublic(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir)) {
            String user = String.valueOf(value(s, "SELECT current_user"));
            assumeTrue(((Number) value(s, "SELECT count(*) FROM pg_namespace WHERE nspname = current_user"))
                    .intValue() == 0, "lo schema dell'utente c'è già: la prova lo cancellerebbe");
            String mine = s.plugin().quoteIdentifier(user);
            prepare(s);
            try {
                run(s, "CREATE SCHEMA " + mine, "CREATE TABLE " + mine
                        + ".dcorigine_persone (id int PRIMARY KEY, nome text)",
                        "INSERT INTO " + mine + ".dcorigine_persone VALUES (1, 'mia')",
                        "SET search_path TO \"$user\", public");
                ExecutionResult.Rows read = read(s, "SELECT id, nome FROM dcorigine_persone WHERE id = 1");
                assertEquals("mia", read.rows().getFirst().get(1));
                assertEquals(table(user, "dcorigine_persone"), read.origin());
                save(s, read, "mia2");
                assertEquals("mia2", value(s, "SELECT nome FROM " + mine + ".dcorigine_persone"));
                assertEquals(List.of("filiale", "ufficio", "public", "altra", "maiuscola"), names(s));
            } finally {
                run(s, "RESET search_path", "DROP SCHEMA IF EXISTS " + mine + " CASCADE");
                clean(s);
            }
        }
    }

    /** Con il commit manuale: rileggere lo schema non lascia una transazione aperta, e segue gli annullamenti. */
    @Test
    void dopoLaFineDellaTransazioneLoSchemaEQuelloVeroESenzaTransazioniAperte(@TempDir Path dir)
            throws Exception {
        URI u = PostgresIntegrationTest.server();
        ConnectionProfile manual = PostgresIntegrationTest.profile(u.getHost(), u.getPort(),
                u.getPath().substring(1), u.getUserInfo(), false);
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(manual, pw, dir);
                DatabaseSession other = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(other);
            try {
                Object pid = value(s, "SELECT pg_backend_pid()");
                run(s, "SET search_path TO dcorigine_filiale");
                s.commit().join();
                assertEquals("dcorigine_filiale", s.movedSchema().orElseThrow());
                assertEquals("idle", value(other, "SELECT state FROM pg_stat_activity WHERE pid = " + pid));
                s.setIsolation(IsolationLevel.REPEATABLE_READ).join();

                run(s, "SET search_path TO dcorigine_ufficio");
                assertEquals("dcorigine_ufficio", s.movedSchema().orElseThrow());
                s.rollback().join();
                assertEquals("dcorigine_filiale", s.movedSchema().orElseThrow());
                assertEquals("idle", value(other, "SELECT state FROM pg_stat_activity WHERE pid = " + pid));

                run(s, "SAVEPOINT prima", "SET search_path TO dcorigine_ufficio", "ROLLBACK TO SAVEPOINT prima");
                assertEquals("dcorigine_filiale", s.movedSchema().orElseThrow());

                // Riaccendere l'auto-commit su una transazione fallita la annulla.
                run(s, "SET search_path TO dcorigine_ufficio");
                assertThrows(CompletionException.class, () -> run(s, "SELECT 1 / 0"));
                assertThrows(CompletionException.class, () -> s.setAutoCommit(true).join());
                assertEquals("dcorigine_filiale", s.movedSchema().orElseThrow());
            } finally {
                s.rollback().join();
                clean(other);
            }
        }
    }

    @Test
    void dopoLaRiconnessioneTornaLoSchemaScelto(@TempDir Path dir) throws Exception {
        ConnectionProfile p = profile();
        p = p.withOptions(p.options().withKeepAlive(0, true));
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(p, pw, dir);
                DatabaseSession other = PostgresIntegrationTest.open(profile(), pw, dir)) {
            prepare(other);
            try {
                run(s, "SET search_path TO \"dcorigine_filiale\"");
                String sql = "SELECT id, nome FROM dcorigine_persone";
                Object pid = read(s, "SELECT pg_backend_pid()").rows().getFirst().getFirst();
                run(other, "SELECT pg_terminate_backend(" + pid + ")");
                ExecutionResult.Rows again = read(s, sql);
                assertEquals("filiale", again.rows().getFirst().get(1));
                assertEquals(table("dcorigine_filiale", "dcorigine_persone"), again.origin());
                save(s, again, "dopo-f5");
                assertEquals(List.of("dopo-f5", "ufficio", "public", "altra", "maiuscola"), names(other));

                // Lo schema non c'è più: PostgreSQL accetta lo stesso il percorso, e non legge altrove.
                pid = read(s, "SELECT pg_backend_pid()").rows().getFirst().getFirst();
                run(other, "DROP SCHEMA dcorigine_filiale CASCADE", "SELECT pg_terminate_backend(" + pid + ")");
                assertThrows(CompletionException.class, () -> read(s, sql));
            } finally {
                clean(other);
            }
        }
    }

    /** Il ruolo si perde con la connessione: con «$user» lo stesso percorso porta in un altro schema. */
    @Test
    void persoIlRuoloLaPrimaIstruzioneNonVaNellAltroSchema(@TempDir Path dir) throws Exception {
        try (Secret pw = PostgresIntegrationTest.password();
                DatabaseSession s = PostgresIntegrationTest.open(profile(), pw, dir);
                DatabaseSession other = PostgresIntegrationTest.open(profile(), pw, dir)) {
            assumeTrue(Boolean.TRUE.equals(value(other, "SELECT rolsuper FROM pg_roles WHERE rolname = current_user")),
                    "serve un utente che crea ruoli");
            prepare(other);
            try {
                run(other, "DROP ROLE IF EXISTS dcorigine_filiale", "CREATE ROLE dcorigine_filiale",
                        "ALTER SCHEMA dcorigine_filiale OWNER TO dcorigine_filiale",
                        "ALTER TABLE dcorigine_filiale.dcorigine_persone OWNER TO dcorigine_filiale");
                run(s, "SET search_path TO \"$user\", public", "SET ROLE dcorigine_filiale");
                assertEquals("dcorigine_filiale", s.movedSchema().orElseThrow());
                s.forceClose().get(30, TimeUnit.SECONDS);
                String update = "UPDATE dcorigine_persone SET nome = 'x' WHERE id = 1";
                var error = assertThrows(CompletionException.class, () -> run(s, update));
                assertEquals(EngineProblem.SCHEMA_NOT_RESTORED,
                        assertInstanceOf(ExplainedDatabaseException.class, error.getCause()).explanation().code());
                assertEquals(List.of("filiale", "ufficio", "public", "altra", "maiuscola"), names(other));
                run(s, "SET ROLE dcorigine_filiale", update);
                assertEquals(List.of("x", "ufficio", "public", "altra", "maiuscola"), names(other));
            } finally {
                clean(other);
                run(other, "DROP ROLE IF EXISTS dcorigine_filiale");
            }
        }
    }
}
