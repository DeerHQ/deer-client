package deer.client.driver.oracle;

import deer.client.db.CompileError;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Un sorgente Java nel database: il testo che lo ricrea e i suoi errori, sulle righe di quel testo. */
final class OracleJavaSource {
    private OracleJavaSource() {}

    static String read(Connection connection, MetaNode node, String name) throws SQLException {
        StringBuilder out = new StringBuilder("CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED " + name + " AS\n");
        try (PreparedStatement ps = connection.prepareStatement("SELECT text FROM all_source WHERE owner = ? "
                + "AND name = ? AND type = 'JAVA SOURCE' ORDER BY line")) {
            ps.setString(1, node.schema());
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String line = rs.getString(1);
                    line = line == null ? "" : line.stripTrailing();
                    out.append(line).append('\n');
                }
            }
        }
        return out.toString();
    }

    static List<CompileError> errors(Connection connection, MetaNode node) throws SQLException {
        List<CompileError> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("SELECT line, position, text FROM all_errors "
                + "WHERE owner = ? AND name = ? AND type = 'JAVA SOURCE' AND attribute = 'ERROR' "
                + "ORDER BY sequence")) {
            ps.setString(1, node.schema());
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    // La prima riga del testo mostrato è l'istruzione di creazione.
                    int line = rs.getInt(1);
                    out.add(new CompileError(line == 0 ? 0 : line + 1, rs.getInt(2), rs.getString(3)));
                }
            }
        }
        return out;
    }
}
