package deer.client.engine.discovery;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.sql.SqlFlavor;
import java.util.List;

/** Un plugin finto con i tratti che gli si danno. */
record FakePlugin(String id, int defaultPort, List<String> urlPrefixes, List<String> knownNames,
        List<String> dockerImages, List<String> fileExtensions, List<Integer> discoveryPorts)
        implements DatabasePlugin {

    static FakePlugin server(String id, int port, String... images) {
        return new FakePlugin(id, port, List.of("jdbc:" + id + ":"), List.of(id), List.of(images), List.of(),
                List.of(port));
    }

    static FakePlugin file(String id, String... extensions) {
        return new FakePlugin(id, 0, List.of("jdbc:" + id + ":"), List.of(id), List.of(), List.of(extensions),
                List.of());
    }

    @Override
    public String displayName() {
        return "Finto " + id;
    }

    @Override
    public boolean fileBased() {
        return defaultPort == 0;
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.STANDARD;
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Bundled("esempio.Driver");
    }

    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        return "jdbc:" + id + "://" + profile.host();
    }
}
