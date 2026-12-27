package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.engine.PluginRegistry;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** I comandi del monitor delle sessioni, database per database. */
class MetadataSessionSourceTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "oracle     | 12,345                      | true  | true",
            "sqlserver  | 53                          | false | true",
            "postgresql | 123                         | true  | true",
            "mysql      | 42                          | true  | true",
            "clickhouse | 3f2a-11ee                   | true  | false",
            "trino      | 20261212_101500_00001_abcde | true  | false",
            // Un identificatore che il plugin rifiuta spegne i comandi, senza errori.
            "oracle     | 1                           | false | false",
            "postgresql | 1 OR 1=1                    | false | false"})
    void ogniComandoSiAttivaSoloSeIlDatabaseLoPermettePerQuellaSessione(String database, String id, boolean cancel,
            boolean terminate) {
        var plugin = PluginRegistry.load().byId(database).orElseThrow();
        var source = new MetadataSessionSource(null, null, plugin);
        assertEquals(cancel, source.canCancel(id), "annulla");
        assertEquals(terminate, source.canTerminate(id), "termina");
    }
}
