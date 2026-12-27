package deer.client.driver.sqlserver;

import deer.client.db.DatabasePlugin;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/** Il limite di righe nella sintassi di SQL Server e le righe stimate di una tabella. */
final class SqlServerExecution {
    private SqlServerExecution() {}

    /**
     * Limita una lettura: con un {@code ORDER BY} fuori dalle parentesi
     * aggiunge {@code OFFSET 0 ROWS FETCH NEXT n ROWS ONLY}, altrimenti mette
     * {@code TOP (n)} dopo la prima {@code SELECT} fuori dalle parentesi.
     *
     * @param select la lettura
     * @param limit le righe massime
     * @return la lettura limitata
     */
    static String limitQuery(String select, int limit) {
        String sql = DatabasePlugin.stripTerminator(select);
        int n = Math.max(1, limit);
        List<Token> tokens = new SqlLexer(SqlFlavor.SQLSERVER).tokenize(sql).stream().filter(Token::significant)
                .toList();
        int depth = 0;
        int firstSelect = -1;
        boolean orderBy = false;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.text().equals("(")) {
                depth++;
            } else if (t.text().equals(")")) {
                depth--;
            } else if (depth == 0 && word(t).equals("SELECT") && firstSelect < 0) {
                firstSelect = i;
            } else if (depth == 0 && word(t).equals("ORDER") && i + 1 < tokens.size()
                    && word(tokens.get(i + 1)).equals("BY")) {
                orderBy = true;
            }
        }
        if (orderBy) {
            return sql + "\nOFFSET 0 ROWS FETCH NEXT " + n + " ROWS ONLY";
        }
        if (firstSelect < 0) {
            return "SELECT TOP (" + n + ") * FROM (\n" + sql + "\n) AS q";
        }
        int after = firstSelect;
        if (after + 1 < tokens.size() && (word(tokens.get(after + 1)).equals("DISTINCT")
                || word(tokens.get(after + 1)).equals("ALL"))) {
            after++;
        }
        int at = tokens.get(after).end();
        return sql.substring(0, at) + " TOP (" + n + ")" + sql.substring(at);
    }

    private static String word(Token t) {
        return t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER
                ? t.text().toUpperCase(Locale.ROOT) : "";
    }

    static OptionalLong tableRows(Connection connection, String qualified) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("SELECT SUM(p.rows) FROM sys.partitions p "
                + "WHERE p.object_id = OBJECT_ID(?) AND p.index_id IN (0, 1)")) {
            ps.setString(1, qualified);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long n = rs.getLong(1);
                    return rs.wasNull() ? OptionalLong.empty() : OptionalLong.of(n);
                }
            }
        }
        return OptionalLong.empty();
    }
}
