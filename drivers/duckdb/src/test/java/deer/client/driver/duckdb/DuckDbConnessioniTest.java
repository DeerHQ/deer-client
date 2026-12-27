package deer.client.driver.duckdb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Come DuckDB si riconosce: URL, nomi degli altri strumenti, estensioni dei file. */
class DuckDbConnessioniTest {
    @Test
    void duckDbSiRiconosceDaUrlNomiEFile() {
        var plugin = new DuckDbPlugin();
        assertTrue(plugin.acceptsUrl("jdbc:duckdb:/tmp/x.duckdb"));
        assertTrue(plugin.knownNames().containsAll(List.of("duckdb", "duckdb_jdbc")));
        assertEquals(List.of("duckdb", "ddb"), plugin.fileExtensions());
        assertTrue(plugin.discoveryPorts().isEmpty());
    }
}
