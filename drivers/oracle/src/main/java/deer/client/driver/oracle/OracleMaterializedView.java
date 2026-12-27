package deer.client.driver.oracle;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.DatabasePlugin.SourceSwap;
import deer.client.db.DdlWriter;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Una vista materializzata di Oracle: per cambiarne la query si toglie e si
 * ricrea, e ogni DDL conferma la transazione. Con la vista spariscono
 * indici, vincoli, commenti, trigger, permessi, log e posto nel gruppo di
 * aggiornamento: qui stanno le istruzioni che li rimettono.
 */
final class OracleMaterializedView {
    /** Vero se la vista sta su una tabella che c'era già: toglierla lascia la tabella con tutto ciò che ha. */
    private static final String PREBUILT = "SELECT BUILD_MODE FROM ALL_MVIEWS WHERE OWNER = ? AND MVIEW_NAME = ?";

    /** Gli indici dell'utente: quelli che il server crea con la vista hanno nomi suoi o generati. */
    private static final String INDEXES = "SELECT OWNER, INDEX_NAME FROM ALL_INDEXES WHERE TABLE_OWNER = ? "
            + "AND TABLE_NAME = ? AND GENERATED = 'N' AND INDEX_TYPE NOT IN ('LOB', 'IOT - TOP') "
            + "AND INDEX_NAME NOT LIKE 'I\\_SNAP$\\_%' ESCAPE '\\' AND INDEX_NAME NOT LIKE 'SYS\\_%' ESCAPE '\\' "
            + "ORDER BY INDEX_NAME";

    /**
     * I vincoli dell'utente. La chiave primaria di una vista {@code WITH PRIMARY KEY} la crea il server, come i
     * {@code NOT NULL} copiati dalla tabella. {@code SEARCH_CONDITION} è un {@code LONG}: si legge per ultima.
     */
    private static final String CONSTRAINTS = "SELECT c.CONSTRAINT_NAME, c.CONSTRAINT_TYPE, c.GENERATED, "
            + "(SELECT COUNT(*) FROM ALL_SNAPSHOTS s WHERE s.OWNER = c.OWNER AND s.NAME = c.TABLE_NAME "
            + "AND s.REFRESH_METHOD = 'PRIMARY KEY'), c.INDEX_NAME, c.SEARCH_CONDITION FROM ALL_CONSTRAINTS c "
            + "WHERE c.OWNER = ? AND c.TABLE_NAME = ? AND c.CONSTRAINT_TYPE IN ('P', 'U', 'C', 'R') "
            + "ORDER BY DECODE(c.CONSTRAINT_TYPE, 'P', 1, 'U', 2, 'C', 3, 4), c.CONSTRAINT_NAME";

    /** Il gruppo di aggiornamento scelto dall'utente; quello implicito nasce con la vista. */
    private static final String GROUP = "SELECT ROWNER, RNAME FROM ALL_REFRESH_CHILDREN "
            + "WHERE OWNER = ? AND NAME = ? AND IMPLICIT_DESTROY = 'N'";

    /**
     * La query può nominare le tabelle senza schema: si ricrea con lo schema della vista come corrente. Quello di
     * prima resta nella sessione, in un contesto che ogni utente può scrivere.
     */
    private static final String KEEP_SCHEMA = "CALL DBMS_SESSION.SET_CONTEXT('CLIENTCONTEXT', 'DEER_CLIENT_SCHEMA', "
            + "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'))";
    private static final String BACK_TO_SCHEMA = "BEGIN EXECUTE IMMEDIATE 'ALTER SESSION SET CURRENT_SCHEMA = ' || "
            + "DBMS_ASSERT.ENQUOTE_NAME(SYS_CONTEXT('CLIENTCONTEXT', 'DEER_CLIENT_SCHEMA'), FALSE); END;";

    private OracleMaterializedView() {}

    /** Indici, vincoli, commenti e trigger, ognuno come testo da eseguire. */
    static List<String> details(Connection connection, MetaNode node) throws SQLException {
        List<String> out = new ArrayList<>();
        if (!prebuilt(connection, node)) {
            List<String> constraints = new ArrayList<>();
            Set<String> born = new HashSet<>();
            for (String[] c : rows(connection, CONSTRAINTS, node, 6)) {
                if (ofUser(c[0], c[1], c[2].equals("USER NAME"), !c[3].equals("0"), c[5])) {
                    String ddl = OraclePlugin.metadata(connection, c[1].equals("R") ? "REF_CONSTRAINT" : "CONSTRAINT",
                            c[0], node.schema());
                    constraints.add(ddl);
                    if (c[4] != null && !ddl.contains("USING INDEX \"")) {
                        born.add(c[4]);
                    }
                }
            }
            for (String[] index : rows(connection, INDEXES, node, 2)) {
                // Un indice nato con il suo vincolo torna con lui.
                if (!born.contains(index[1])) {
                    out.add(OraclePlugin.metadata(connection, "INDEX", index[1], index[0]));
                }
            }
            out.addAll(constraints);
        }
        out.add(OraclePlugin.dependentMetadata(connection, "COMMENT", node));
        out.add(OraclePlugin.dependentMetadata(connection, "TRIGGER", node));
        out.removeIf(String::isEmpty);
        return out;
    }

    /** Falso per i vincoli che il server crea da sé insieme alla vista. */
    static boolean ofUser(String name, String type, boolean named, boolean byPrimaryKey, String condition) {
        return switch (type) {
            case "P" -> named ? !name.startsWith("SYS_") : !byPrimaryKey;
            case "C" -> named || condition != null
                    && !condition.strip().toUpperCase(Locale.ROOT).endsWith("\" IS NOT NULL");
            default -> true;
        };
    }

    /** Permessi, log della vista e gruppo di aggiornamento, ognuno come testo da eseguire. */
    static List<String> surroundings(Connection connection, MetaNode node) throws SQLException {
        List<String> out = new ArrayList<>();
        if (!prebuilt(connection, node)) {
            out.add(OraclePlugin.dependentMetadata(connection, "OBJECT_GRANT", node));
            out.add(OraclePlugin.dependentMetadata(connection, "MATERIALIZED_VIEW_LOG", node)
                    // Una riga vuota dividerebbe l'istruzione a metà.
                    .replaceAll("\\n\\s*\\n", "\n"));
        }
        for (String[] group : rows(connection, GROUP, node, 2)) {
            out.add("BEGIN DBMS_REFRESH.ADD(name => " + DdlWriter.literal(quote(group[0]) + "." + quote(group[1]))
                    + ", list => " + DdlWriter.literal(quote(node.schema()) + "." + quote(node.name()))
                    + ", lax => TRUE); END;\n/");
        }
        out.removeIf(String::isEmpty);
        return out;
    }

    /**
     * Toglie la vista e la ricrea con {@code source}; se qualcosa non riesce torna {@code original}, con ciò che
     * aveva.
     *
     * @throws ExplainedArgumentException se il testo crea altro, o se manca la definizione da rimettere
     */
    static SourceSwap swap(MetaNode node, String qualified, String source, SourceDefinition original) {
        List<String> before = split(original.text());
        if (!creates(before, node)) {
            throw new ExplainedArgumentException(Explanation.of(OracleProblem.SOURCE_NO_ORIGINAL, node.name()));
        }
        List<String> now = split(source);
        if (!creates(now, node)) {
            throw new ExplainedArgumentException(Explanation.of(OracleProblem.SOURCE_OTHER, qualified));
        }
        return new SourceSwap("DROP MATERIALIZED VIEW " + qualified, now.getFirst(), now.subList(1, now.size()),
                new SourceDefinition(before.getFirst(), before.subList(1, before.size()),
                        List.of(KEEP_SCHEMA, "ALTER SESSION SET CURRENT_SCHEMA = " + quote(node.schema())),
                        List.of(BACK_TO_SCHEMA)));
    }

    /**
     * Le istruzioni del testo. Nella prima, la query della vista, una riga vuota non è una fine: può averla chi
     * l'ha scritta.
     */
    static List<String> split(String script) {
        String text = script == null ? "" : script;
        int start = -1;
        int end = text.length();
        int next = end;
        for (Token t : new SqlLexer(SqlFlavor.ORACLE).tokenize(text)) {
            if (t.type() == TokenType.SEMICOLON || t.type() == TokenType.SLASH_TERMINATOR) {
                end = t.start();
                next = t.end();
                break;
            }
            if (start < 0 && t.significant()) {
                start = t.start();
            }
        }
        List<String> out = new ArrayList<>();
        if (start >= 0) {
            out.add(text.substring(start, end).strip());
        }
        new SqlScriptSplitter(SqlFlavor.ORACLE).split(text.substring(next)).stream().map(SqlStatement::text)
                .forEach(out::add);
        return out;
    }

    /** Vero se la prima istruzione crea proprio la vista {@code node}; senza schema vale quello della vista. */
    private static boolean creates(List<String> statements, MetaNode node) {
        if (statements.isEmpty()) {
            return false;
        }
        List<String> words = new SqlLexer(SqlFlavor.ORACLE).tokenize(statements.getFirst()).stream()
                .filter(Token::significant).map(Token::text).toList();
        int at = 0;
        for (String word : List.of("CREATE", "MATERIALIZED", "VIEW")) {
            if (at >= words.size() || !words.get(at++).equalsIgnoreCase(word)) {
                return false;
            }
        }
        if (words.size() > at + 3 && words.get(at).equalsIgnoreCase("IF")) {
            at += 3;
        }
        List<String> parts = new ArrayList<>();
        while (at < words.size()) {
            parts.add(name(words.get(at)));
            if (at + 1 >= words.size() || !words.get(at + 1).equals(".")) {
                break;
            }
            at += 2;
        }
        return parts.equals(List.of(node.name())) || parts.equals(List.of(node.schema(), node.name()));
    }

    private static boolean prebuilt(Connection connection, MetaNode node) throws SQLException {
        return rows(connection, PREBUILT, node, 1).stream().anyMatch(r -> "PREBUILT".equals(r[0]));
    }

    /** Le righe di una query che riceve schema e nome della vista. */
    private static List<String[]> rows(Connection connection, String sql, MetaNode node, int columns)
            throws SQLException {
        List<String[]> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, node.schema());
            ps.setString(2, node.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String[] row = new String[columns];
                    for (int i = 0; i < columns; i++) {
                        row[i] = rs.getString(i + 1);
                    }
                    out.add(row);
                }
            }
        }
        return out;
    }

    /** Il nome che il server legge: senza virgolette, o in maiuscolo. */
    private static String name(String token) {
        return token.startsWith("\"") && token.length() > 1 ? token.substring(1, token.length() - 1)
                : token.toUpperCase(Locale.ROOT);
    }

    private static String quote(String name) {
        return "\"" + name + "\"";
    }
}
