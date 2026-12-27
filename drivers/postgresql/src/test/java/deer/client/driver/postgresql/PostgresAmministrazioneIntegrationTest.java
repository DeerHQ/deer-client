package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.IndexAnalysis;
import deer.client.db.admin.IndexFinding;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.ServerView;
import deer.client.engine.DatabaseSession;
import java.net.URI;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * L'amministrazione su un PostgreSQL vero (le variabili di
 * {@link PostgresIntegrationTest}): utenti e privilegi, manutenzione,
 * partizioni, estensioni, analisi degli indici e, se il server carica
 * pg_stat_statements, le query lente. Ogni prova crea i suoi oggetti e li
 * toglie alla fine.
 */
@org.junit.jupiter.api.Tag("servizio")
class PostgresAmministrazioneIntegrationTest {

    private static ConnectionProfile profile(URI u) {
        return PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(),
                true);
    }

    private static int run(DatabaseSession s, List<AdminStatement> statements, List<String> out) {
        return s.admin().run(statements, true, out::add).join();
    }

    private static int run(DatabaseSession s, String... sql) {
        return run(s, AdminStatement.of(List.of(sql)), new ArrayList<>());
    }

    @Test
    void creaUnUtenteConPasswordGliConcedeUnaTabellaELoToglie(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        ConnectionProfile p = profile(u);
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(p, pw,
                dir)) {
            AdminDialect admin = s.plugin().admin();
            run(s, "DROP TABLE IF EXISTS deer_adm_conti", "DROP ROLE IF EXISTS deer_adm_utente",
                    "DROP ROLE IF EXISTS deer_adm_lettori", "CREATE TABLE deer_adm_conti (id int primary key, v text)");
            try {
                run(s, admin.createRole(new RoleSpec("deer_adm_lettori", "", false, Set.of("INHERIT"), "", -1,
                        List.of(), null)), new ArrayList<>());
                char[] secret = "Prova-amministrazione-1".toCharArray();
                List<AdminStatement> create;
                try (Secret userPw = Secret.of(secret)) {
                    create = admin.createRole(new RoleSpec("deer_adm_utente", "", true, Set.of("INHERIT"),
                            "2099-12-31", 3, List.of("deer_adm_lettori"), userPw));
                }
                assertFalse(create.getFirst().shown().contains("Prova-amministrazione-1"), "anteprima mascherata");
                assertTrue(create.getFirst().shown().contains(AdminStatement.MASK));
                assertTrue(create.getFirst().sql().contains("SCRAM-SHA-256$4096:"), "il server riceve il verificatore");
                assertFalse(create.getFirst().sql().contains("Prova-amministrazione-1"), "mai la password in chiaro");
                List<String> out = new ArrayList<>();
                assertEquals(2, run(s, create, out));
                assertTrue(out.stream().noneMatch(l -> l.contains("SCRAM") || l.contains("Prova-amministrazione")),
                        out.toString());

                RoleInfo info = s.metadata().read(admin::roles).join().stream().filter(r -> r.name().equals("deer_adm_utente")).findFirst().orElseThrow();
                assertTrue(info.canLogin());
                assertEquals(3, info.connectionLimit());
                assertTrue(info.validUntil().startsWith("2099-12-31"), info.validUntil());
                assertEquals(List.of("deer_adm_lettori"), info.memberOf());

                // Il verificatore calcolato sul client vale davvero: l'utente si collega.
                try (var c = DriverManager.getConnection(jdbc(u), props("deer_adm_utente", new String(secret)));
                        var st = c.createStatement(); var rs = st.executeQuery("SELECT current_user")) {
                    assertTrue(rs.next());
                    assertEquals("deer_adm_utente", rs.getString(1));
                }

                MetaNode conti = new MetaNode(MetaKind.TABLE, "deer_adm_conti", null, "public", null, null, "", false);
                run(s, List.of(admin.grant(conti, "SELECT", info), admin.grant(conti, "UPDATE", info)),
                        new ArrayList<>());
                var privileges = s.metadata().read(c -> admin.privilegesOf(c, null, "public", info)).join();
                assertTrue(privileges.stream().anyMatch(x -> x.object().equals("deer_adm_conti")
                        && x.privilege().equals("SELECT")), privileges.toString());
                run(s, List.of(admin.revoke(conti, "UPDATE", info)), new ArrayList<>());
                privileges = s.metadata().read(c -> admin.privilegesOf(c, null, "public", info)).join();
                assertTrue(privileges.stream().noneMatch(x -> x.privilege().equals("UPDATE")), privileges.toString());

                // Modifica: niente più limite di connessioni, tolto il ruolo.
                List<AdminStatement> alter = admin.alterRole(info, new RoleSpec("deer_adm_utente", "", true,
                        Set.of("INHERIT"), "", -1, List.of(), null));
                run(s, alter, new ArrayList<>());
                RoleInfo after = s.metadata().read(admin::roles).join().stream()
                        .filter(r -> r.name().equals("deer_adm_utente")).findFirst().orElseThrow();
                assertEquals(-1, after.connectionLimit());
                assertEquals("", after.validUntil());
                assertTrue(after.memberOf().isEmpty());

                // Il navigator mostra la cartella degli utenti sotto la connessione.
                List<MetaNode> roots = s.metadata().roots().join();
                MetaNode folder = roots.stream().filter(n -> n.folderOf() == MetaKind.ROLE).findFirst().orElseThrow();
                assertTrue(s.metadata().children(folder).join().stream()
                        .anyMatch(n -> n.kind() == MetaKind.ROLE && n.name().equals("deer_adm_utente")));
                String ddl = s.metadata().ddl(new MetaNode(MetaKind.ROLE, "deer_adm_utente", null, null, null, null,
                        "", true)).join();
                assertTrue(ddl.contains("CREATE ROLE \"deer_adm_utente\" WITH LOGIN"), ddl);

                run(s, "REVOKE ALL ON deer_adm_conti FROM deer_adm_utente");
                run(s, admin.dropRole(after), new ArrayList<>());
                assertTrue(s.metadata().read(admin::roles).join().stream()
                        .noneMatch(r -> r.name().equals("deer_adm_utente")));
            } finally {
                run(s, "DROP TABLE IF EXISTS deer_adm_conti", "DROP ROLE IF EXISTS deer_adm_utente",
                        "DROP ROLE IF EXISTS deer_adm_lettori");
            }
        }
    }

    @Test
    void vacuumAnalyzeGiraFuoriDallaTransazioneEMostraLOutput(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        // Una connessione senza auto-commit: VACUUM deve comunque girare, sulla connessione sua.
        ConnectionProfile p = PostgresIntegrationTest.profile(u.getHost(), u.getPort(), u.getPath().substring(1),
                u.getUserInfo(), false);
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(p, pw,
                dir)) {
            AdminDialect admin = s.plugin().admin();
            run(s, "DROP TABLE IF EXISTS deer_adm_vacuum", "CREATE TABLE deer_adm_vacuum AS "
                    + "SELECT g AS id FROM generate_series(1, 1000) g", "DELETE FROM deer_adm_vacuum WHERE id % 2 = 0");
            try {
                var vacuum = admin.maintenanceTasks(MaintenanceScope.TABLE).stream()
                        .filter(t -> t.id().equals("vacuum")).findFirst().orElseThrow();
                MetaNode t = new MetaNode(MetaKind.TABLE, "deer_adm_vacuum", null, "public", null, null, "", false);
                List<String> sql = admin.maintenanceSql(vacuum, Set.of("ANALYZE", "VERBOSE"), t);
                assertEquals(List.of("VACUUM (ANALYZE, VERBOSE) \"public\".\"deer_adm_vacuum\";"), sql);
                List<String> out = new ArrayList<>();
                assertEquals(1, run(s, AdminStatement.of(sql), out));
                assertTrue(out.stream().anyMatch(l -> l.toLowerCase().contains("deer_adm_vacuum")), out.toString());
                var all = admin.maintenanceTasks(MaintenanceScope.DATABASE).stream()
                        .filter(x -> x.id().equals("analyze")).findFirst().orElseThrow();
                assertEquals(1, run(s, AdminStatement.of(admin.maintenanceSql(all, Set.of(), null)),
                        new ArrayList<>()));
            } finally {
                run(s, "DROP TABLE IF EXISTS deer_adm_vacuum");
            }
        }
    }

    @Test
    void lePartizioniSiVedonoSiCreanoSiStaccanoESiRiagganciano(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(
                profile(u), pw, dir)) {
            AdminDialect admin = s.plugin().admin();
            run(s, "DROP TABLE IF EXISTS deer_adm_misure", "CREATE TABLE deer_adm_misure (giorno date, v int) "
                    + "PARTITION BY RANGE (giorno)");
            try {
                MetaNode parent = new MetaNode(MetaKind.TABLE, "deer_adm_misure", null, "public", null, null, "",
                        false);
                run(s, admin.createPartitionSql(parent, "deer_adm_misure_2025", "FROM ('2025-01-01') TO ('2026-01-01')"),
                        admin.createPartitionSql(parent, "deer_adm_misure_2026",
                                "FOR VALUES FROM ('2026-01-01') TO ('2027-01-01')"),
                        "INSERT INTO deer_adm_misure SELECT DATE '2025-06-01' + g, g FROM generate_series(0, 300) g",
                        "ANALYZE deer_adm_misure");
                List<MetaNode> folders = s.metadata().children(parent).join();
                MetaNode partFolder = folders.stream().filter(n -> n.folderOf() == MetaKind.PARTITION).findFirst()
                        .orElseThrow(() -> new AssertionError(folders.toString()));
                List<MetaNode> parts = s.metadata().children(partFolder).join();
                assertEquals(List.of("deer_adm_misure_2025", "deer_adm_misure_2026"),
                        parts.stream().map(MetaNode::name).toList());
                assertTrue(parts.getFirst().detail().contains("FOR VALUES FROM ('2025-01-01')"),
                        parts.getFirst().detail());
                assertTrue(parts.getFirst().detail().contains("righe"), parts.getFirst().detail());
                String ddl = s.metadata().ddl(parts.get(1)).join();
                assertTrue(ddl.contains("PARTITION OF \"public\".\"deer_adm_misure\""), ddl);

                // Una tabella normale non ha la cartella delle partizioni.
                MetaNode clienti = new MetaNode(MetaKind.TABLE, "clienti", null, "public", null, null, "", false);
                assertTrue(s.metadata().children(clienti).join().stream()
                        .noneMatch(n -> n.folderOf() == MetaKind.PARTITION));

                run(s, admin.detachPartitionSql(parent, parts.get(1)));
                assertEquals(1, s.metadata().children(partFolder).join().size());
                run(s, admin.attachPartitionSql(parent, parts.get(1), "FROM ('2026-01-01') TO ('2027-01-01')"));
                assertEquals(2, s.metadata().children(partFolder).join().size());
            } finally {
                run(s, "DROP TABLE IF EXISTS deer_adm_misure");
            }
        }
    }

    @Test
    void staccareETogliereLaPartizioneLasciaIntattaLOmonimaNelloSchemaDellaMadre(@TempDir Path dir)
            throws Exception {
        URI u = PostgresIntegrationTest.server();
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(
                profile(u), pw, dir)) {
            AdminDialect admin = s.plugin().admin();
            run(s, "CREATE SCHEMA deer_adm_vendita", "CREATE SCHEMA deer_adm_storico");
            try {
                run(s, "CREATE TABLE deer_adm_vendita.ordini (anno int) PARTITION BY RANGE (anno)",
                        "CREATE TABLE deer_adm_storico.anno PARTITION OF deer_adm_vendita.ordini "
                                + "FOR VALUES FROM (2025) TO (2026)",
                        "CREATE TABLE deer_adm_vendita.anno (id int)", "INSERT INTO deer_adm_vendita.anno VALUES (42)");
                MetaNode parent = new MetaNode(MetaKind.TABLE, "ordini", null, "deer_adm_vendita", null, null, "",
                        false);
                MetaNode folder = s.metadata().children(parent).join().stream()
                        .filter(n -> n.folderOf() == MetaKind.PARTITION).findFirst().orElseThrow();
                MetaNode part = s.metadata().children(folder).join().getFirst();
                assertEquals("deer_adm_storico.anno", part.qualifiedName());
                assertEquals(parent, part.partitionParent());
                String ddl = s.metadata().ddl(part).join();
                assertTrue(ddl.contains("CREATE TABLE \"deer_adm_storico\".\"anno\" "
                        + "PARTITION OF \"deer_adm_vendita\".\"ordini\""), ddl);

                run(s, admin.detachPartitionSql(part.partitionParent(), part));
                assertTrue(s.metadata().children(folder).join().isEmpty());
                run(s, admin.attachPartitionSql(parent, part, "FROM (2025) TO (2026)"));
                run(s, admin.dropPartitionSql(part.partitionParent(), part));
                assertTrue(s.metadata().children(folder).join().isEmpty());
                assertEquals("42", s.metadata().query("SELECT id FROM deer_adm_vendita.anno", 1).join()
                        .rows().getFirst().getFirst());
            } finally {
                run(s, "DROP SCHEMA deer_adm_vendita, deer_adm_storico CASCADE");
            }
        }
    }

    @Test
    void estensioniTablespaceEPrivilegiPredefinitiSiLeggono(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(
                profile(u), pw, dir)) {
            AdminDialect admin = s.plugin().admin();
            for (ServerView v : admin.serverViews()) {
                var rows = s.metadata().query(v.sql(), 1000).join();
                assertFalse(rows.columns().isEmpty(), v.id());
                if (v.id().equals(ServerView.EXTENSIONS)) {
                    assertTrue(rows.rows().stream().anyMatch(r -> r.get(0).equals("plpgsql")
                            && !r.get(1).isEmpty()), "plpgsql è installata");
                }
                if (v.id().equals("tablespaces")) {
                    assertTrue(rows.rows().stream().anyMatch(r -> r.get(0).equals("pg_default")));
                }
            }
            // I tipi e i trigger di evento hanno il loro DDL.
            run(s, "DROP TYPE IF EXISTS deer_adm_stato", "CREATE TYPE deer_adm_stato AS ENUM ('aperto', 'chiuso')");
            try {
                MetaNode type = new MetaNode(MetaKind.TYPE, "deer_adm_stato", null, "public", null, null, "", true);
                String ddl = s.metadata().ddl(type).join();
                assertTrue(ddl.contains("AS ENUM") && ddl.contains("'chiuso'"), ddl);
            } finally {
                run(s, "DROP TYPE IF EXISTS deer_adm_stato");
            }
        }
    }

    @Test
    void lAnalisiDegliIndiciTrovaIlDoppioELInutilizzato(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(
                profile(u), pw, dir)) {
            AdminDialect admin = s.plugin().admin();
            run(s, "DROP TABLE IF EXISTS deer_adm_righe", "DROP TABLE IF EXISTS deer_adm_teste",
                    "CREATE TABLE deer_adm_teste (id int primary key)",
                    "CREATE TABLE deer_adm_righe (id int primary key, testa int REFERENCES deer_adm_teste(id), "
                            + "codice text, nota text)",
                    "CREATE INDEX deer_adm_righe_codice ON deer_adm_righe (codice)",
                    "CREATE INDEX deer_adm_righe_codice_bis ON deer_adm_righe (codice)",
                    "CREATE INDEX deer_adm_righe_nota ON deer_adm_righe (nota)");
            try {
                MetaNode righe = new MetaNode(MetaKind.TABLE, "deer_adm_righe", null, "public", null, null, "", false);
                var info = s.metadata().tableInfo(righe).join();
                List<IndexFinding> found = IndexAnalysis.analyze(s.plugin(), List.of(info));
                assertTrue(found.stream().anyMatch(f -> f.kind() == IndexFinding.Kind.DUPLICATE
                        && f.index().equals("deer_adm_righe_codice_bis")), found.toString());
                IndexFinding fk = found.stream().filter(f -> f.kind() == IndexFinding.Kind.FOREIGN_KEY_WITHOUT_INDEX)
                        .findFirst().orElseThrow(() -> new AssertionError(found.toString()));
                assertTrue(fk.script().startsWith("CREATE INDEX"), fk.script());
                var unused = s.metadata().query(admin.unusedIndexes().orElseThrow().sql().replace("?", "'public'"),
                        1000).join();
                assertTrue(unused.rows().stream().anyMatch(r -> r.get(1).equals("deer_adm_righe_nota")),
                        unused.rows().toString());
                assertTrue(unused.rows().stream().noneMatch(r -> r.get(1).equals("deer_adm_righe_pkey")),
                        "la chiave primaria non si propone");
                // Lo script proposto si esegue davvero.
                run(s, fk.script(), found.stream().filter(f -> f.kind() == IndexFinding.Kind.DUPLICATE).findFirst()
                        .orElseThrow().script());
                var again = IndexAnalysis.analyze(s.plugin(), List.of(s.metadata().tableInfo(righe).join()));
                assertTrue(again.isEmpty(), again.toString());
            } finally {
                run(s, "DROP TABLE IF EXISTS deer_adm_righe", "DROP TABLE IF EXISTS deer_adm_teste");
            }
        }
    }

    @Test
    void leQueryLenteVengonoDaPgStatStatementsSeIlServerLaCarica(@TempDir Path dir) throws Exception {
        URI u = PostgresIntegrationTest.server();
        try (Secret pw = PostgresIntegrationTest.password(); DatabaseSession s = PostgresIntegrationTest.open(
                profile(u), pw, dir)) {
            var slow = s.plugin().admin().slowQueries().orElseThrow();
            var loaded = s.metadata().query("SELECT current_setting('shared_preload_libraries')", 1).join();
            assumeTrue(loaded.rows().getFirst().getFirst().contains("pg_stat_statements"),
                    "pg_stat_statements non è in shared_preload_libraries");
            run(s, "DROP EXTENSION IF EXISTS pg_stat_statements");
            var missing = s.metadata().query(slow.precheckSql(), 1).join();
            assertTrue(missing.rows().getFirst().getFirst().contains("pg_stat_statements"));
            run(s, "CREATE EXTENSION pg_stat_statements");
            try {
                assertEquals(null, s.metadata().query(slow.precheckSql(), 1).join().rows().getFirst().getFirst());
                s.metadata().query("SELECT count(*) FROM ordini o JOIN clienti c ON c.id = o.cliente_id", 1).join();
                var rows = s.metadata().query(slow.sql(), 200).join();
                assertEquals(5, rows.columns().size());
                assertFalse(rows.rows().isEmpty());
                Double.parseDouble(rows.rows().getFirst().get(2));
            } finally {
                run(s, "DROP EXTENSION IF EXISTS pg_stat_statements");
            }
        }
    }

    private static String jdbc(URI u) {
        return "jdbc:postgresql://" + u.getHost() + ":" + u.getPort() + u.getPath();
    }

    private static Properties props(String user, String password) {
        Properties p = new Properties();
        p.setProperty("user", user);
        p.setProperty("password", password);
        return p;
    }
}
