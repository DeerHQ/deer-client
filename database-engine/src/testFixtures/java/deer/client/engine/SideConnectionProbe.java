package deer.client.engine;

import deer.client.db.DatabaseException;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Per le prove fuori da questo pacchetto (i motori veri di
 * {@code drivers:live-tests}): una lettura sulla connessione laterale di una
 * sessione e una sulla connessione dell'editor, per confrontarle.
 */
public final class SideConnectionProbe {
    /** Una lettura su una connessione. */
    @FunctionalInterface
    public interface Read<T> {
        T on(Connection connection) throws SQLException;
    }

    private SideConnectionProbe() {
    }

    /** Legge sulla connessione laterale della sessione, presa in prestito e restituita. */
    public static <T> T onSide(DatabaseSession session, Read<T> read) throws SQLException, DatabaseException {
        try (SideConnection.Lease lease = session.leaseSideConnection()) {
            return read.on(lease.connection());
        }
    }

    /** Legge sulla connessione dell'editor, sul thread della sessione. */
    public static <T> T onEditor(DatabaseSession session, Read<T> read) {
        return session.onConnection(read::on).join();
    }

    /** Quante connessioni laterali la sessione tiene aperte adesso. */
    public static int sideConnectionsOpen(DatabaseSession session) {
        return session.sideConnectionsOpen();
    }
}
