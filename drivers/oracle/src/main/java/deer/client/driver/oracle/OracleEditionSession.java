package deer.client.driver.oracle;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;

/** L'edizione di una sessione: quale è, come rimetterla dopo una riconnessione e quando nasce una copia. */
final class OracleEditionSession {
    private static final String CURRENT = "SELECT SYS_CONTEXT('USERENV', 'CURRENT_EDITION_NAME'), "
            + "(SELECT property_value FROM database_properties WHERE property_name = 'DEFAULT_EDITION') FROM dual";

    private OracleEditionSession() {}

    static Optional<String> current(Connection connection) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(CURRENT)) {
            return rs.next() ? Optional.ofNullable(rs.getString(1)) : Optional.empty();
        }
    }

    static Optional<String> restore(Connection connection, Optional<String> schema) throws SQLException {
        try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(CURRENT)) {
            if (!rs.next() || rs.getString(1) == null || rs.getString(1).equals(rs.getString(2))) {
                return schema;
            }
            return Optional.of(restoreBlock(schema, rs.getString(1)));
        }
    }

    /** ALTER SESSION SET EDITION non si può fare in PL/SQL: lo fa DBMS_SESSION, alla fine del blocco. */
    static String restoreBlock(Optional<String> schema, String edition) {
        return "BEGIN\n" + schema.map(s -> "  EXECUTE IMMEDIATE '" + s.replace("'", "''") + "';\n").orElse("")
                + "  DBMS_SESSION.SET_EDITION_DEFERRED('\"" + edition.replace("'", "''") + "\"');\nEND;";
    }

    static Optional<List<String>> copyOnCompile(Connection connection, String sql) throws SQLException {
        var object = OracleCompilationDiagnostics.compiled(sql);
        if (object == null) {
            return Optional.empty();
        }
        try (PreparedStatement st = connection.prepareStatement("SELECT edition_name FROM all_objects WHERE owner = "
                + "NVL(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')) AND object_name = ? AND object_type = ? "
                + "AND edition_name <> SYS_CONTEXT('USERENV', 'CURRENT_EDITION_NAME')")) {
            st.setString(1, object.owner());
            st.setString(2, object.name());
            st.setString(3, object.type());
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? Optional.of(List.of(object.name(), rs.getString(1))) : Optional.empty();
            }
        }
    }
}
