package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Secret;
import deer.client.db.DbProblem;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleSpec;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Le istruzioni di amministrazione scritte per MySQL e MariaDB, senza server. */
class MySqlAmministrazioneTest {
    private final AdminDialect admin = new MySqlPlugin().admin();
    private final MetaNode table = new MetaNode(MetaKind.TABLE, "ordini", "negozio", null, null, null, "", false);

    @Test
    void laPasswordSiMascheraNellAnteprimaENeiMessaggi() {
        String pw = "Prova-123-non-vera";
        List<AdminStatement> st = admin.createRole(new RoleSpec("lettore", "%", true, Set.of(), "", -1, List.of(),
                Secret.of(pw)));
        AdminStatement withSecret = st.stream().filter(AdminStatement::hasSecret).findFirst().orElseThrow();
        assertTrue(withSecret.sql().contains(pw), "al server la password arriva come letterale");
        assertTrue(st.stream().noneMatch(s -> s.shown().contains(pw)), st.toString());
        assertTrue(withSecret.shown().contains(AdminStatement.MASK), withSecret.shown());
        assertEquals("errore: " + AdminStatement.MASK, withSecret.scrub("errore: " + pw));
        assertFalse(String.valueOf(st).contains(pw), "toString non ripete il segreto");
    }

    /** Il modulo si riempie un campo alla volta: senza password dice che cosa manca, e non si rompe. */
    @Test
    void unUtenteNuovoSenzaPasswordDiceCheManca() {
        for (AdminDialect each : List.of(admin, new MariaDbPlugin().admin())) {
            RoleSpec user = new RoleSpec("lettore", "%", true, Set.of("ACCOUNT LOCK"), "", 2, List.of(), null);
            var problem = assertThrows(ExplainedArgumentException.class, () -> each.createRole(user));
            assertEquals(DbProblem.PASSWORD_REQUIRED.italian(), problem.getMessage());
            assertEquals(1, each.createRole(new RoleSpec("lettori", "", false, Set.of(), "", -1, List.of(), null))
                    .size(), "un ruolo non ha password");
        }
    }

    @Test
    void grantRevokeEDrop() {
        RoleInfo r = new RoleInfo("lettore", "%", true, Set.of(), "", -1, List.of());
        assertTrue(admin.grant(table, "SELECT", r).sql().startsWith("GRANT SELECT ON "), admin.grant(table, "SELECT", r).sql());
        assertTrue(admin.revoke(table, "SELECT", r).sql().startsWith("REVOKE SELECT ON "));
        assertFalse(admin.dropRole(r).isEmpty());
        assertTrue(admin.tablePrivileges().contains("SELECT"));
    }

    @Test
    void ogniManutenzioneDellaTabellaNominaLaTabella() {
        List<MaintenanceTask> tasks = admin.maintenanceTasks(MaintenanceScope.TABLE);
        assertFalse(tasks.isEmpty());
        for (MaintenanceTask t : tasks) {
            List<String> sql = admin.maintenanceSql(t, Set.copyOf(t.options()), table);
            assertFalse(sql.isEmpty(), t.id());
            assertTrue(String.join("\n", sql).toLowerCase(java.util.Locale.ROOT).contains("ordini"), sql.toString());
        }
    }

    @Test
    void partizioniEQueryLente() {
        assertTrue(admin.partitions().isPresent());
        assertEquals(true, admin.partitions().orElseThrow().canCreate());
        assertTrue(admin.slowQueries().isPresent());
        assertTrue(admin.unusedIndexes().isPresent());
        assertTrue(new MariaDbPlugin().admin().supportsRoles());
        String sql = admin.createPartitionSql(table, "p2026", "VALUES LESS THAN (2027)");
        assertTrue(sql.startsWith("ALTER TABLE `negozio`.`ordini` ADD PARTITION"), sql);
    }
}
