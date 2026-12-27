package deer.client.connections.importers;

import deer.client.core.ConnectionProfile;
import deer.client.db.ConnectionFileFormat;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.sql.SqlFlavor;
import java.util.List;

/** Un plugin finto: riconosce gli URL e i nomi che gli si danno. */
record FakePlugin(String id, int defaultPort, List<String> urlPrefixes, List<String> knownNames,
        List<ConnectionFileFormat> connectionFileFormats) implements DatabasePlugin {

    static FakePlugin of(String id, int port, String prefix, String... names) {
        return new FakePlugin(id, port, prefix == null ? List.of() : List.of(prefix), List.of(names), List.of());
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
