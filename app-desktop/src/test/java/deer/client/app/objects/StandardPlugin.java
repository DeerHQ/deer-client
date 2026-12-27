package deer.client.app.objects;

import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.sql.SqlFlavor;

/** Un plugin che usa solo i metodi predefiniti: il dialetto standard delle prove. */
final class StandardPlugin implements DatabasePlugin {
    @Override
    public String id() {
        return "standard";
    }

    @Override
    public String displayName() {
        return "Standard";
    }

    @Override
    public int defaultPort() {
        return 0;
    }

    @Override
    public boolean fileBased() {
        return false;
    }

    @Override
    public SqlFlavor flavor() {
        return SqlFlavor.STANDARD;
    }

    @Override
    public DriverSource driverSource() {
        return new DriverSource.Bundled("x.Driver");
    }

    @Override
    public String jdbcUrl(ConnectionProfile profile) {
        return "jdbc:x";
    }
}
