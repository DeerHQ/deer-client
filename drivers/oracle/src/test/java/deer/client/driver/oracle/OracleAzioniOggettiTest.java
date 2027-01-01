package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SequenceOptions;
import java.math.BigInteger;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleAzioniOggettiTest {
    private final OraclePlugin plugin = new OraclePlugin();

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, null, "HR", null, null, "", false);
    }

    @Test
    void laPasswordDelDatabaseLinkNonCompareNellAnteprima() {
        var statement = ((OracleAdmin) plugin.admin()).databaseLinkForm().statements().apply(Map.of("name", "altro",
                "user", "scott", "password", "segretissima", "address", "db:1521/x", "public", "false")).getFirst();
        assertTrue(statement.sql().contains("segretissima"));
        assertFalse(statement.shown().contains("segretissima"));
        assertFalse(statement.toString().contains("segretissima"));
    }

    @Test
    void laVistaMaterializzataNonSiRinomina() {
        assertFalse(plugin.supportsRename(node(MetaKind.MATERIALIZED_VIEW, "MV")));
        assertTrue(plugin.supportsRename(node(MetaKind.TABLE, "T")));
    }

    @Test
    void ilPurgeValeSoloPerLeTabelle() {
        assertEquals("DROP TABLE \"HR\".\"T\" PURGE;", plugin.purgeDropSql(node(MetaKind.TABLE, "T"), false));
        assertEquals("DROP VIEW \"HR\".\"V\";", plugin.purgeDropSql(node(MetaKind.VIEW, "V"), false));
    }

    @Test
    void laSequenzaPortaLeSueOpzioni() {
        var options = new SequenceOptions(BigInteger.ONE, BigInteger.TEN, BigInteger.ZERO, false);
        assertEquals("ALTER SEQUENCE \"HR\".\"S\" MINVALUE 1 MAXVALUE 10 NOCACHE NOCYCLE;",
                plugin.alterSequenceSql(node(MetaKind.SEQUENCE, "S"), null, options));
        assertEquals("ALTER SEQUENCE \"HR\".\"S\" RESTART START WITH 42;",
                plugin.restartSequenceSql(node(MetaKind.SEQUENCE, "S"), BigInteger.valueOf(42)));
    }
}
