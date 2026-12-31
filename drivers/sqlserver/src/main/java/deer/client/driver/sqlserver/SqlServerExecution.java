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
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/**
 * Il limite di righe nella sintassi di SQL Server, le righe stimate di una
 * tabella e quelle che una modifica toccherebbe.
 */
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

    /**
     * L'istruzione con il punto e virgola finale, se contiene un {@code MERGE}
     * che ne è privo. Il testo di un {@code CREATE} o di un {@code ALTER} resta
     * com'è: il server conserva il sorgente così come arriva.
     *
     * @param sql l'istruzione
     * @return il testo per il server
     */
    static String terminated(String sql) {
        if (sql == null || !MERGE.matcher(sql).find()) {
            return sql;
        }
        List<Token> tokens = new SqlLexer(SqlFlavor.SQLSERVER).tokenize(sql).stream().filter(Token::significant)
                .toList();
        if (tokens.isEmpty() || tokens.getLast().type() == TokenType.SEMICOLON
                || List.of("CREATE", "ALTER").contains(tokens.getFirst().text().toUpperCase(Locale.ROOT))
                || tokens.stream().noneMatch(t -> t.text().equalsIgnoreCase("MERGE"))) {
            return sql;
        }
        // A capo, perché dopo un commento di riga farebbe parte del commento.
        return sql + "\n;";
    }

    private static final Pattern MERGE = Pattern.compile("(?i)\\bMERGE\\b");

    /** Una riga del piano di {@code SET SHOWPLAN_ALL}: operatore fisico, tipo e righe stimate. */
    record PlanRow(String physicalOp, String type, Double estimateRows) {}

    /** Gli operatori che scrivono: le loro righe stimate sono quelle toccate. */
    private static final List<String> WRITE_OPERATORS = List.of("DELETE", "UPDATE", "MERGE");

    /**
     * Le righe che un {@code UPDATE}, {@code DELETE} o {@code MERGE} toccherebbe,
     * dal piano stimato di {@code SET SHOWPLAN_ALL ON}: l'istruzione non si
     * esegue. L'impostazione si spegne sempre, anche dopo un errore.
     *
     * @param connection una connessione a parte, non quella dell'editor
     * @param sql l'istruzione
     * @return la stima, vuota se il piano non la dà
     * @throws SQLException se il piano non si legge
     */
    static OptionalLong affectedRows(Connection connection, String sql) throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("SET SHOWPLAN_ALL ON");
            try {
                List<PlanRow> rows = new ArrayList<>();
                if (st.execute(terminated(DatabasePlugin.stripTerminator(sql)))) {
                    try (ResultSet rs = st.getResultSet()) {
                        while (rs.next()) {
                            double est = rs.getDouble("EstimateRows");
                            rows.add(new PlanRow(rs.getString("PhysicalOp"), rs.getString("Type"),
                                    rs.wasNull() ? null : est));
                        }
                    }
                }
                return affectedRows(rows);
            } finally {
                st.execute("SET SHOWPLAN_ALL OFF");
            }
        }
    }

    /**
     * Le righe toccate secondo il piano: quelle del primo operatore che scrive
     * ({@code Clustered Index Delete}, {@code Table Update}, ...), cioè la
     * tabella dell'istruzione e non quelle toccate a cascata; se manca, quelle
     * della riga dell'istruzione.
     *
     * @param plan le righe del piano, in ordine
     * @return la stima arrotondata, vuota se il piano non la dà
     */
    static OptionalLong affectedRows(List<PlanRow> plan) {
        Double statement = null;
        for (PlanRow r : plan) {
            String type = r.type() == null ? "" : r.type().toUpperCase(Locale.ROOT);
            String op = r.physicalOp() == null ? "" : r.physicalOp().toUpperCase(Locale.ROOT);
            if (statement == null && WRITE_OPERATORS.contains(type)) {
                statement = r.estimateRows();
            }
            if (r.estimateRows() != null && WRITE_OPERATORS.stream().anyMatch(w -> op.endsWith(" " + w))) {
                return OptionalLong.of(Math.round(Math.max(0, r.estimateRows())));
            }
        }
        return statement == null ? OptionalLong.empty() : OptionalLong.of(Math.round(Math.max(0, statement)));
    }
}
