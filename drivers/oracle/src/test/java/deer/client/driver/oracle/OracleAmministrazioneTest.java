package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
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

/** Le istruzioni di amministrazione scritte per Oracle, senza server. */
class OracleAmministrazioneTest {
    private final AdminDialect admin = new OraclePlugin().admin();
    private final MetaNode table = new MetaNode(MetaKind.TABLE, "ordini", null, "VENDITE", null, null, "", false);

    @Test
    void laPasswordSiMascheraNellAnteprimaENeiMessaggi() {
        String pw = "Prova-123-non-vera";
        List<AdminStatement> st = admin.createRole(new RoleSpec("lettore", "", true, Set.of(), "", -1, List.of(),
                Secret.of(pw)));
        AdminStatement withSecret = st.stream().filter(AdminStatement::hasSecret).findFirst().orElseThrow();
        assertTrue(withSecret.sql().contains(pw), "al server la password arriva come letterale");
        assertTrue(st.stream().noneMatch(s -> s.shown().contains(pw)), st.toString());
        assertTrue(withSecret.shown().contains(AdminStatement.MASK), withSecret.shown());
        assertEquals("errore: " + AdminStatement.MASK, withSecret.scrub("errore: " + pw));
        assertFalse(String.valueOf(st).contains(pw), "toString non ripete il segreto");
    }

    @Test
    void grantRevokeEDrop() {
        RoleInfo r = new RoleInfo("lettore", "", true, Set.of(), "", -1, List.of());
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
        // SQL_TEXT si ferma a 1000 caratteri.
        assertTrue(admin.slowQueries().orElseThrow().sql().contains("sql_fulltext"));
        String sql = admin.dropPartitionSql(table, new MetaNode(MetaKind.PARTITION, "P2026", null, "VENDITE", "ordini",
                null, "", true));
        assertTrue(sql.contains("DROP PARTITION"), sql);
    }
}
