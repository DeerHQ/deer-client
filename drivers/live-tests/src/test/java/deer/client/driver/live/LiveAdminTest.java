package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.Secret;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.IndexAnalysis;
import deer.client.db.admin.IndexFinding;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.RoleFeatures;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleSpec;
import deer.client.db.admin.ServerView;
import deer.client.engine.DatabaseSession;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * L'amministrazione sul motore vero: ogni query che il dialetto dichiara si
 * esegue davvero, un utente si crea, riceve un privilegio e si toglie, e la
 * manutenzione di una tabella gira. Ciò che il dialetto del motore non
 * dichiara si salta, e la prova lo dice.
 */
@Tag(LiveEngine.TAG)
class LiveAdminTest {
    private static final String TABLE = "dc_adm_conti";
    private static final String CHILD = "dc_adm_figli";
    private static final String ROLE = "dc_adm_utente";
    private static final String GROUP = "dc_adm_ruolo";
    // Un nome a sé: su SQL Server togliere un utente lascia il suo login.
    private static final String MEMBER = "dc_adm_membro";
    private static final String ENGINE_MEMBER = "dc_adm_motore";
    // Un altro utente per i ruoli del motore: il login lasciato da una prova non deve fermarne un'altra.
    private static final String GRANTEE = "dc_adm_permessi";

    private static int run(DatabaseSession s, List<AdminStatement> statements) {
        return s.admin().run(statements, true, line -> {}).join();
    }

    private static void createTable(LiveEngine engine, DatabaseSession s) {
        LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
        run(s, AdminStatement.of(List.of(engine.ddl("CREATE TABLE \"" + TABLE
                + "\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(50))"))));
    }

    @Test
    void ogniElencoDelServerDichiaratoSiLegge() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            AdminDialect admin = s.plugin().admin();
            createTable(engine, s);
            // Lo schema, o il catalogo nei motori senza schemi: è il parametro delle query per schema.
            String scope = engine.schema() != null ? engine.schema() : engine.catalog();
            Map<String, Query> queries = new LinkedHashMap<>();
            for (ServerView v : admin.serverViews()) {
                queries.put("elenco " + v.id(), new Query(v.sql(), List.of()));
            }
            for (ObjectFolder f : admin.serverFolders()) {
                queries.put("cartella " + f.label().message(), new Query(f.sql(), List.of()));
            }
            admin.unusedIndexes().ifPresent(u -> queries.put("indici inutilizzati", new Query(u.sql(),
                    List.of(scope))));
            admin.indexUsage().ifPresent(u -> queries.put("uso degli indici", new Query(u.sql(), List.of(scope))));
            admin.partitions().ifPresent(p -> {
                queries.put("tabella partizionata", new Query(p.partitionedSql(), List.of(scope, TABLE)));
                queries.put("partizioni", new Query(p.partitionsSql(), List.of(scope, TABLE)));
            });
            admin.slowQueries().filter(q -> !q.precheckSql().isBlank())
                    .ifPresent(q -> queries.put("controllo delle query lente", new Query(q.precheckSql(), List.of())));
            try {
                assumeTrue(!queries.isEmpty(), engine.id() + ": il dialetto non dichiara elenchi del server");
                List<String> failed = new ArrayList<>();
                for (var q : queries.entrySet()) {
                    try {
                        s.metadata().read((java.sql.Connection c) -> q.getValue().run(c)).join();
                    } catch (java.util.concurrent.CompletionException e) {
                        failed.add(q.getKey() + ": " + e.getCause().getMessage());
                    }
                }
                assertTrue(failed.isEmpty(), String.join("\n", failed));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /** Una query dell'amministrazione con i suoi parametri di testo. */
    private record Query(String sql, List<String> parameters) {
        /** La esegue e conta le righe: conta che il server la accetti. */
        int run(java.sql.Connection connection) throws java.sql.SQLException {
            try (var ps = connection.prepareStatement(sql)) {
                for (int i = 0; i < parameters.size(); i++) {
                    ps.setString(i + 1, parameters.get(i));
                }
                int n = 0;
                try (var rs = ps.executeQuery()) {
                    while (rs.next() && n < 50) {
                        n++;
                    }
                }
                return n;
            }
        }
    }

    @Test
    void leSessioniDelServerSiElencano() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            List<List<String>> sessions = s.metadata().sessions().join();
            assumeTrue(!sessions.isEmpty(), engine.id() + ": il plugin non elenca le sessioni");
            assertTrue(sessions.stream().anyMatch(row -> row.stream().anyMatch(v -> v != null
                    && v.equalsIgnoreCase(engine.profile().user()))), "manca la sessione della prova: " + sessions);
        }
    }

    @Test
    void unUtenteSiCreaRiceveUnPrivilegioESiToglie() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            AdminDialect admin = s.plugin().admin();
            assumeTrue(admin.supportsRoles(), engine.id() + ": utenti e ruoli non si gestiscono da qui");
            RoleFeatures features = admin.roleFeatures();
            String host = features.host() ? "%" : "";
            createTable(engine, s);
            for (RoleInfo old : s.metadata().read(admin::roles).join()) {
                if (old.name().equalsIgnoreCase(ROLE)) {
                    run(s, admin.dropRole(old));
                }
            }
            // Togliere l'utente non toglie il suo login del server: la prova pulisce quello che crea,
            // mai uno che c'era già.
            boolean loginBefore = engine.hasServerLogin(s, ROLE);
            try (Secret pw = Secret.of(randomPassword())) {
                List<AdminStatement> create = admin.createRole(new RoleSpec(ROLE, host, true, Set.of(), "", -1,
                        List.of(), features.password() ? pw : null));
                assertFalse(create.isEmpty());
                run(s, create);
                RoleInfo info = s.metadata().read(admin::roles).join().stream()
                        .filter(r -> r.name().equalsIgnoreCase(ROLE)).findFirst().orElseThrow();
                assertTrue(info.canLogin(), info.toString());

                if (!admin.tablePrivileges().isEmpty()) {
                    assertTrue(admin.tablePrivileges().contains("SELECT"), admin.tablePrivileges().toString());
                    MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                    run(s, List.of(admin.grant(table, "SELECT", info)));
                    var granted = s.metadata().read(c -> admin.privilegesOf(c, engine.catalog(), engine.schema(),
                            info)).join();
                    assertTrue(granted.stream().anyMatch(p -> p.object().equalsIgnoreCase(TABLE)
                            && p.privilege().equals("SELECT")), granted.toString());
                    run(s, List.of(admin.revoke(table, "SELECT", info)));
                    var after = s.metadata().read(c -> admin.privilegesOf(c, engine.catalog(), engine.schema(),
                            info)).join();
                    assertTrue(after.stream().noneMatch(p -> p.object().equalsIgnoreCase(TABLE)), after.toString());
                }
                run(s, admin.dropRole(info));
                assertTrue(s.metadata().read(admin::roles).join().stream()
                        .noneMatch(r -> r.name().equalsIgnoreCase(ROLE)));
            } finally {
                if (!loginBefore) {
                    engine.dropServerLogin(s, ROLE);
                }
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /** Un ruolo si vede come ruolo già prima di avere un membro, e si assegna al primo. */
    @Test
    void unRuoloAppenaCreatoSiAssegnaAlPrimoUtente() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            AdminDialect admin = s.plugin().admin();
            RoleFeatures features = admin.roleFeatures();
            assumeTrue(admin.supportsRoles() && features.rolesWithoutLogin() && features.membership(),
                    engine.id() + ": niente ruoli da assegnare");
            dropRoles(s, admin);
            try (Secret pw = Secret.of(randomPassword())) {
                run(s, admin.createRole(new RoleSpec(GROUP, "", false, Set.of(), "", -1, List.of(), null)));
                run(s, admin.createRole(new RoleSpec(MEMBER, features.host() ? "%" : "", true, Set.of(), "", -1,
                        List.of(), features.password() ? pw : null)));
                RoleInfo group = role(s, admin, GROUP);
                assertFalse(group.canLogin(), group.toString());
                assertEquals(Set.of(), group.options());
                RoleInfo user = role(s, admin, MEMBER);
                assertTrue(user.canLogin(), user.toString());
                run(s, admin.alterRole(user, member(user, List.of(group.displayName()))));
                user = role(s, admin, MEMBER);
                assertEquals(List.of(group.displayName()), user.memberOf());
                assertFalse(role(s, admin, GROUP).canLogin());
                run(s, admin.alterRole(user, member(user, List.of())));
                assertEquals(List.of(), role(s, admin, MEMBER).memberOf());
            } finally {
                dropRoles(s, admin);
            }
        }
    }

    /** Un ruolo fornito dal motore si elenca, si assegna e resta quando si cambia altro. */
    @Test
    void unRuoloDelMotoreRestaDopoUnaModifica() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            AdminDialect admin = s.plugin().admin();
            RoleFeatures features = admin.roleFeatures();
            assumeTrue(admin.supportsRoles() && features.membership() && features.password(),
                    engine.id() + ": niente ruoli da assegnare");
            List<String> builtIn = s.metadata().read(admin::builtInRoles).join();
            assumeTrue(!builtIn.isEmpty(), engine.id() + ": nessun ruolo fornito dal motore");
            String given = List.of("CONNECT", "pg_monitor", "db_datareader").stream().filter(builtIn::contains)
                    .findFirst().orElseThrow();
            dropRoles(s, admin);
            try (Secret pw = Secret.of(randomPassword()); Secret other = Secret.of(randomPassword())) {
                run(s, admin.createRole(new RoleSpec(ENGINE_MEMBER, features.host() ? "%" : "", true, Set.of(), "", -1,
                        List.of(given), pw)));
                RoleInfo user = role(s, admin, ENGINE_MEMBER);
                assertTrue(user.memberOf().contains(given), user.toString());
                run(s, admin.alterRole(user, new RoleSpec(user.name(), user.host(), true, user.options(),
                        user.validUntil(), user.connectionLimit(), user.memberOf(), other)));
                assertEquals(user.memberOf(), role(s, admin, ENGINE_MEMBER).memberOf());
            } finally {
                dropRoles(s, admin);
            }
        }
    }

    /** Cambiare un'altra cosa non tocca un ruolo del motore; i permessi concessi si rileggono. */
    @Test
    void unRuoloDelMotoreRestaEIPermessiSiRileggono() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            AdminDialect admin = s.plugin().admin();
            assumeTrue(!admin.permissionLevels().isEmpty(), engine.id() + ": niente permessi da qui");
            dropRoles(s, admin);
            createTable(engine, s);
            List<String> builtIn = s.metadata().read(admin::builtInRoles).join();
            String role = builtIn.stream().filter(r -> r.equals("CONNECT") || r.equals("db_datareader")
                    || r.equals("pg_monitor")).findFirst().orElseThrow();
            boolean loginBefore = engine.hasServerLogin(s, GRANTEE);
            try (Secret pw = Secret.of(randomPassword())) {
                run(s, admin.createRole(new RoleSpec(GRANTEE, "", true, Set.of(), "", -1, List.of(role), pw)));
                RoleInfo user = role(s, admin, GRANTEE);
                // Cambia solo la password.
                run(s, admin.alterRole(user, new RoleSpec(user.name(), user.host(), true, user.options(),
                        user.validUntil(), user.connectionLimit(), user.memberOf(), pw)));
                assertTrue(role(s, admin, GRANTEE).memberOf().contains(role));
                MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                var on = new deer.client.db.admin.Securable(deer.client.db.admin.PermissionLevel.OBJECT,
                        table.schema(), table.name(), "");
                run(s, List.of(admin.permission(deer.client.db.admin.PermissionAction.GRANT, on, "SELECT",
                        user.name(), false)));
                var granted = s.metadata().read(admin::permissions).join().permissions();
                assertTrue(granted.stream().anyMatch(p -> p.grantee().equals(user.name())
                        && p.on().name().equalsIgnoreCase(TABLE)), granted.toString());
                run(s, List.of(admin.permission(deer.client.db.admin.PermissionAction.REVOKE, on, "SELECT",
                        user.name(), false)));
                assertTrue(s.metadata().read(admin::permissions).join().permissions().stream()
                        .noneMatch(p -> p.grantee().equals(user.name()) && p.on().name().equalsIgnoreCase(TABLE)));
            } finally {
                dropRoles(s, admin);
                if (!loginBefore) {
                    engine.dropServerLogin(s, GRANTEE);
                }
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    private static RoleSpec member(RoleInfo user, List<String> of) {
        return new RoleSpec(user.name(), user.host(), true, user.options(), user.validUntil(),
                user.connectionLimit(), of, null);
    }

    private static RoleInfo role(DatabaseSession s, AdminDialect admin, String name) throws Exception {
        return s.metadata().read(admin::roles).join().stream().filter(r -> r.name().equalsIgnoreCase(name))
                .findFirst().orElseThrow();
    }

    private static void dropRoles(DatabaseSession s, AdminDialect admin) throws Exception {
        for (RoleInfo old : s.metadata().read(admin::roles).join()) {
            if (old.name().equalsIgnoreCase(MEMBER) || old.name().equalsIgnoreCase(ENGINE_MEMBER)
                    || old.name().equalsIgnoreCase(GRANTEE)
                    || old.name().equalsIgnoreCase(GROUP)) {
                run(s, admin.dropRole(old));
            }
        }
    }

    @Test
    void ogniManutenzioneDiUnaTabellaSiEsegue() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            AdminDialect admin = s.plugin().admin();
            List<MaintenanceTask> tasks = admin.maintenanceTasks(MaintenanceScope.TABLE);
            assumeTrue(!tasks.isEmpty(), engine.id() + ": il dialetto non dichiara manutenzione delle tabelle");
            createTable(engine, s);
            try {
                MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                List<String> failed = new ArrayList<>();
                for (MaintenanceTask task : tasks) {
                    if (engine.maintenanceRefusedOnNewTable().contains(task.id())) {
                        continue;
                    }
                    List<String> sql = admin.maintenanceSql(task, Set.of(), table);
                    assertFalse(sql.isEmpty(), task.id());
                    try {
                        assertEquals(sql.size(), run(s, AdminStatement.of(sql)), task.id());
                    } catch (java.util.concurrent.CompletionException e) {
                        failed.add(task.id() + " (" + String.join(" ", sql) + "): " + e.getCause().getMessage());
                    }
                }
                assertTrue(failed.isEmpty(), String.join("\n", failed));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /**
     * Le proposte dell'analisi si eseguono tutte, e la volta dopo non ne nasce
     * il contrario: un indice appena consigliato per una chiave esterna non ha
     * letture, ma non si propone di toglierlo.
     */
    @Test
    void lAnalisiDegliIndiciNonProponeDiTogliereQuelloDiUnaChiaveEsterna() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            assumeTrue(s.plugin().admin().unusedIndexes().isPresent(), engine.id() + ": niente statistiche d'uso");
            createTable(engine, s);
            LiveEngine.attempt(s, "DROP TABLE \"" + CHILD + "\"");
            try {
                run(s, AdminStatement.of(List.of(
                        engine.ddl("CREATE TABLE \"" + CHILD + "\" (\"id\" INTEGER PRIMARY KEY, \"ref\" INTEGER, "
                                + "\"nome\" VARCHAR(50), CONSTRAINT \"dc_adm_fk\" FOREIGN KEY (\"ref\") REFERENCES \""
                                + TABLE + "\" (\"id\"))"),
                        "CREATE INDEX \"dc_adm_nome\" ON \"" + CHILD + "\" (\"nome\")")));
                // Dove il motore non fa da sé l'indice della chiave, la prima analisi lo propone.
                List<String> first = analysis(engine, s);
                // MariaDB parte con performance_schema spento, e allora l'elenco è vuoto.
                assumeTrue(!first.isEmpty(), engine.id() + ": il server non tiene le statistiche d'uso");
                assertTrue(first.stream().anyMatch(q -> q.startsWith("DROP INDEX") && q.contains("dc_adm_nome")),
                        "il controllo: l'altro indice si propone: " + first);
                assertTrue(first.stream().noneMatch(q -> q.startsWith("DROP INDEX") && !q.contains("dc_adm_nome")),
                        first.toString());
                run(s, AdminStatement.of(first));
                assertEquals(List.of(), analysis(engine, s), "la seconda analisi non disfa la prima");
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + CHILD + "\"");
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /** Le istruzioni proposte per le due tabelle della prova, come le scrive la finestra. */
    private static List<String> analysis(LiveEngine engine, DatabaseSession s) throws Exception {
        List<TableInfo> tables = List.of(s.metadata().tableInfo(engine.node(MetaKind.TABLE, TABLE)).join(),
                s.metadata().tableInfo(engine.node(MetaKind.TABLE, CHILD)).join());
        String scope = engine.schema() != null ? engine.schema() : engine.catalog();
        List<IndexFinding> unused = s.metadata().read((java.sql.Connection c) -> {
            List<IndexFinding> out = new ArrayList<>();
            try (var ps = c.prepareStatement(s.plugin().admin().unusedIndexes().orElseThrow().sql())) {
                ps.setString(1, scope);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        if (rs.getString(1).equals(CHILD)) {
                            out.add(IndexAnalysis.unused(s.plugin(), engine.node(MetaKind.TABLE, CHILD),
                                    rs.getString(2), rs.getString(3)));
                        }
                    }
                }
            }
            return out;
        }).join();
        return IndexAnalysis.withUnused(tables, IndexAnalysis.analyze(s.plugin(), tables), unused).stream()
                .map(IndexFinding::script).toList();
    }

    /** Una password nuova a ogni corsa, non prevedibile; con maiuscola, minuscola, cifra e segno. */
    private static char[] randomPassword() {
        byte[] bytes = new byte[12];
        new SecureRandom().nextBytes(bytes);
        return ("Dc-" + HexFormat.of().formatHex(bytes) + "-Aa1").toCharArray();
    }
}
