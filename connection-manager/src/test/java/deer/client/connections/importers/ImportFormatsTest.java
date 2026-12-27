package deer.client.connections.importers;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabasePlugin;
import deer.client.db.ImportedConnection;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImportFormatsTest {
    private static ConnectionFileFormat format(String id) {
        return new ConnectionFileFormat() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public String displayName() {
                return id;
            }

            @Override
            public List<String> filePatterns() {
                return List.of("*");
            }

            @Override
            public List<ImportedConnection> parse(String content) {
                return List.of();
            }
        };
    }

    @Test
    void iFormatiDeiPluginSeguonoQuelliGenericiSenzaDoppioni() {
        DatabasePlugin p = new FakePlugin("alfa", 1, List.of(), List.of(),
                List.of(format("passwords-alfa"), format(DbeaverFormat.ID)));
        List<String> ids = ImportFormats.all(List.of(p)).stream().map(ConnectionFileFormat::id).toList();
        assertEquals(List.of(DbeaverFormat.ID, DataGripFormat.ID, "passwords-alfa"), ids);
    }
}
