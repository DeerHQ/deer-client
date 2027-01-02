package deer.client.driver.oracle;

import deer.client.db.CompileError;
import deer.client.db.MetaNode;
import deer.client.db.ServerMessage;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Gli errori lasciati nel catalogo da un CREATE riuscito con avvisi: PL/SQL e viste FORCE. */
final class OracleCompilationDiagnostics {
    private static final int COMPLETED_WITH_WARNING = 17110;
    private static final Set<String> TYPES = Set.of("PROCEDURE", "FUNCTION", "PACKAGE", "TRIGGER", "TYPE",
            "VIEW");
    private static final String ERRORS = """
            SELECT line, position, text
            FROM all_errors
            WHERE owner = COALESCE(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'))
              AND name = ? AND type = ? AND attribute = 'ERROR'
            ORDER BY sequence
            FETCH FIRST 50 ROWS ONLY
            """;

    private OracleCompilationDiagnostics() {}

    static List<ServerMessage> read(Connection connection, String sql, SQLWarning first) throws SQLException {
        if (!completedWithWarning(first)) {
            return List.of();
        }
        PlSqlObject object = createdObject(sql);
        if (object == null) {
            return List.of();
        }
        List<ServerMessage> messages = new ArrayList<>();
        try (var statement = connection.prepareStatement(ERRORS)) {
            statement.setString(1, object.owner());
            statement.setString(2, object.name());
            statement.setString(3, object.type());
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    // La riga si conta nell'istruzione eseguita, quella che si vede nell'editor.
                    CompileError at = placed(sql, object.type(), rows.getInt(1), rows.getInt(2), rows.getString(3));
                    String position = at.line() == 0 ? "" : at.line() + ":" + at.column() + " ";
                    messages.add(new ServerMessage(ServerMessage.Kind.WARNING, position + at.text()));
                }
            }
        }
        return messages;
    }

    private static final String ERRORS_OF_NODE = """
            SELECT type, line, position, text
            FROM all_errors
            WHERE owner = COALESCE(?, SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'))
              AND name = ? AND (type = ? OR type = ?) AND attribute = 'ERROR'
            ORDER BY type, sequence
            FETCH FIRST 200 ROWS ONLY
            """;

    /** Gli errori che il catalogo ha per l'oggetto, con le righe del testo mostrato. */
    static List<CompileError> read(Connection connection, MetaNode node, String source) throws SQLException {
        String type = switch (node.kind()) {
            case PROCEDURE, FUNCTION, PACKAGE, TRIGGER, TYPE, VIEW -> node.kind().name();
            case MATERIALIZED_VIEW -> "MATERIALIZED VIEW";
            default -> null;
        };
        if (type == null) {
            return List.of();
        }
        List<CompileError> out = new ArrayList<>();
        try (var statement = connection.prepareStatement(ERRORS_OF_NODE)) {
            statement.setString(1, node.schema());
            statement.setString(2, node.name());
            statement.setString(3, type);
            statement.setString(4, type + " BODY");
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    out.add(placed(source, rows.getString(1), rows.getInt(2), rows.getInt(3), rows.getString(4)));
                }
            }
        }
        return out;
    }

    /**
     * Porta la posizione del catalogo nel testo mostrato. Oracle conta le righe dalla parola che dice il tipo
     * ({@code PROCEDURE}), e per un trigger dal suo blocco ({@code DECLARE} o {@code BEGIN}): prima possono
     * esserci commenti, il {@code CREATE} o la specifica del package.
     */
    static CompileError placed(String source, String type, int line, int column, String text) {
        int first = line < 1 ? 0 : firstLine(source, type);
        return first < 1 ? new CompileError(0, 0, text) : new CompileError(first + line - 1, column, text);
    }

    private static int firstLine(String source, String type) {
        List<Token> tokens = new SqlLexer(SqlFlavor.ORACLE).tokenize(source).stream().filter(Token::significant)
                .toList();
        for (int i = 0; i < tokens.size(); i++) {
            if (!word(tokens, i).equals("CREATE")) {
                continue;
            }
            PlSqlObject object = createdObject(tokens.subList(i, tokens.size()));
            if (object == null || !object.type().equals(type)) {
                continue;
            }
            int at = i;
            String start = type.equals("TRIGGER") ? null : type.split(" ")[0];
            while (at < tokens.size() && !(start == null ? Set.of("DECLARE", "BEGIN").contains(word(tokens, at))
                    : word(tokens, at).equals(start))) {
                at++;
            }
            return at == tokens.size() ? 0
                    : 1 + (int) source.substring(0, tokens.get(at).start()).chars().filter(c -> c == '\n').count();
        }
        return 0;
    }

    private static boolean completedWithWarning(SQLWarning first) {
        SQLWarning warning = first;
        for (int i = 0; warning != null && i < ServerMessage.MAX_WARNINGS; i++, warning = warning.getNextWarning()) {
            if (warning.getErrorCode() == COMPLETED_WITH_WARNING) {
                return true;
            }
        }
        return false;
    }

    record PlSqlObject(String owner, String name, String type) {}

    /** L'oggetto che l'istruzione compila, con CREATE OR REPLACE o ALTER … COMPILE; {@code null} se nessuno. */
    static PlSqlObject compiled(String sql) {
        List<Token> tokens = new SqlLexer(SqlFlavor.ORACLE).tokenize(sql).stream().filter(Token::significant)
                .toList();
        if (word(tokens, 0).equals("ALTER")) {
            if (tokens.stream().noneMatch(t -> t.text().equalsIgnoreCase("COMPILE"))) {
                return null;
            }
            String type = word(tokens, 1);
            boolean body = tokens.stream().anyMatch(t -> t.text().equalsIgnoreCase("BODY"));
            String name = identifier(tokens, 2);
            if (!TYPES.contains(type) || name == null) {
                return null;
            }
            String object = body ? type + " BODY" : type;
            if (word(tokens, 3).equals(".")) {
                String qualified = identifier(tokens, 4);
                return qualified == null ? null : new PlSqlObject(name, qualified, object);
            }
            return new PlSqlObject(null, name, object);
        }
        return word(tokens, 1).equals("OR") ? createdObject(tokens) : null;
    }

    /** Tiene conto di commenti, nomi tra virgolette e dello schema indicato nel DDL. */
    private static PlSqlObject createdObject(String sql) {
        return createdObject(new SqlLexer(SqlFlavor.ORACLE).tokenize(sql).stream().filter(Token::significant)
                .toList());
    }

    private static PlSqlObject createdObject(List<Token> tokens) {
        if (!word(tokens, 0).equals("CREATE")) {
            return null;
        }
        int index = word(tokens, 1).equals("OR") && word(tokens, 2).equals("REPLACE") ? 3 : 1;
        // Anche FORCE e NO FORCE: è così che una vista nasce con errori.
        while (Set.of("EDITIONABLE", "NONEDITIONABLE", "NO", "FORCE", "EDITIONING").contains(word(tokens, index))) {
            index++;
        }
        String type = word(tokens, index++);
        if (!TYPES.contains(type)) {
            return null;
        }
        if ((type.equals("PACKAGE") || type.equals("TYPE")) && word(tokens, index).equals("BODY")) {
            type += " BODY";
            index++;
        }
        String name = identifier(tokens, index);
        if (name == null) {
            return null;
        }
        if (word(tokens, index + 1).equals(".")) {
            String qualifiedName = identifier(tokens, index + 2);
            return qualifiedName == null ? null : new PlSqlObject(name, qualifiedName, type);
        }
        return new PlSqlObject(null, name, type);
    }

    private static String word(List<Token> tokens, int index) {
        return index < tokens.size() ? tokens.get(index).text().toUpperCase(Locale.ROOT) : "";
    }

    private static String identifier(List<Token> tokens, int index) {
        if (index >= tokens.size()) {
            return null;
        }
        Token token = tokens.get(index);
        return switch (token.type()) {
            case IDENTIFIER, KEYWORD -> token.text().toUpperCase(Locale.ROOT);
            case QUOTED_IDENTIFIER -> token.text().substring(1, token.text().length() - 1).replace("\"\"", "\"");
            default -> null;
        };
    }
}
