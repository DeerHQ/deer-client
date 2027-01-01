package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.admin.InstanceAction;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OracleIstanzaTest {
    private static InstanceAction action(String view, String id) {
        return new OraclePlugin().admin().instanceActions(view).stream().filter(a -> a.id().equals(id)).findFirst()
                .orElseThrow();
    }

    @Test
    void unGruppoDiRedoInUsoNonSiElimina() {
        InstanceAction drop = action("instance.redo", "redo.dropGroup");
        assertTrue(drop.refusal().apply(Map.of("STATUS", "CURRENT")).isPresent());
        assertTrue(drop.refusal().apply(Map.of("STATUS", "ACTIVE")).isPresent());
        assertFalse(drop.refusal().apply(Map.of("STATUS", "INACTIVE")).isPresent());
    }

    @Test
    void siEliminaSoloUnDatabaseCollegabileChiusoEScrivendoneIlNome() {
        InstanceAction drop = action("instance.pdbs", "pdb.drop");
        assertTrue(drop.refusal().apply(Map.of("OPEN_MODE", "READ WRITE")).isPresent());
        assertFalse(drop.refusal().apply(Map.of("OPEN_MODE", "MOUNTED")).isPresent());
        assertTrue("NAME".equals(drop.typeToConfirm()));
    }
}
