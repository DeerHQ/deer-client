package deer.client.engine;

import deer.client.db.admin.RuleProbe;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Esegue la prova di un predicato dentro una transazione che si annulla sempre, con un limite di tempo. */
public final class RuleProbeRun {
    private RuleProbeRun() {}

    /** Vero se la tabella ha righe e il predicato non ne lascia nessuna. Non sul thread dell'interfaccia. */
    public static boolean blocksAll(Connection connection, RuleProbe probe, int seconds) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            String predicate = probe.predicateQuery() == null ? null
                    : first(connection, probe.predicateQuery(), seconds);
            if (number(connection, probe.total(), seconds) == 0) {
                return false;
            }
            return number(connection, probe.visible().apply(predicate), seconds) == 0;
        } finally {
            try {
                connection.rollback();
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        }
    }

    private static long number(Connection connection, String sql, int seconds) throws SQLException {
        return Long.parseLong(first(connection, sql, seconds));
    }

    private static String first(Connection connection, String sql, int seconds) throws SQLException {
        // Il predicato è testo dell'utente: una sola istruzione.
        if (SchemaScript.tokens(sql).contains(";")) {
            throw new SQLException(";");
        }
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setQueryTimeout(seconds);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }
}
