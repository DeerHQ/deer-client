package deer.client.app.sqleditor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.DatabasePlugin;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

class SetSchemaSqlTest {
    @Test
    void ogniPluginDaIlSuoComandoPerLoSchemaAttivo() {
        Map<String, Optional<String>> sql = new HashMap<>();
        for (DatabasePlugin p : ServiceLoader.load(DatabasePlugin.class)) {
            sql.put(p.id(), p.setSchemaSql("vendite"));
        }
        assertEquals(Optional.of("SET search_path TO \"vendite\""), sql.get("postgresql"));
        assertEquals(Optional.of("ALTER SESSION SET CURRENT_SCHEMA = \"vendite\""), sql.get("oracle"));
        assertEquals(Optional.of("USE `vendite`"), sql.get("mysql"));
        assertEquals(Optional.of("USE `vendite`"), sql.get("mariadb"));
        assertEquals(Optional.of("SET SCHEMA \"vendite\""), sql.get("h2"));
        assertEquals(Optional.of("USE \"vendite\""), sql.get("duckdb"));
        assertEquals(Optional.empty(), sql.get("sqlite"));
        assertEquals(Optional.empty(), sql.get("sqlserver"));
    }
}
