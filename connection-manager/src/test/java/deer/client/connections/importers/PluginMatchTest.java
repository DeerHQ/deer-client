package deer.client.connections.importers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.DatabasePlugin;
import java.util.List;
import org.junit.jupiter.api.Test;

class PluginMatchTest {
    private final FakePlugin alfa = FakePlugin.of("alfa", 6000, "jdbc:alfa:", "alfa", "alfaql");
    private final FakePlugin generic = FakePlugin.of(PluginMatch.GENERIC_ID, 0, "jdbc:");
    private final List<DatabasePlugin> plugins = List.of(generic, alfa);

    @Test
    void ilGenericoValeSoloSeNessunAltroRiconosceUnUrlJdbc() {
        assertEquals(List.of(alfa), PluginMatch.forUrl(plugins, "JDBC:ALFA://h/d"));
        assertEquals(List.of(generic), PluginMatch.forUrl(plugins, "jdbc:altro://h/d"));
        assertEquals(List.of(), PluginMatch.forUrl(plugins, "altro://h/d"));
        assertEquals(List.of(), PluginMatch.forName(plugins, "generic"));
    }

    @Test
    void unUrlNonJdbcSiRiconosceDalloSchema() {
        assertEquals(List.of(alfa), PluginMatch.forUrl(plugins, "alfaql+driver://u@h:1/d"));
        assertEquals(List.of(alfa), PluginMatch.forUrl(plugins, "alfa://h"));
    }
}
