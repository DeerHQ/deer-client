package deer.client.driver.oracle;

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

/** Gli errori lasciati nel catalogo da un CREATE PL/SQL riuscito con avvisi. */
final class OracleCompilationDiagnostics {
    private static final int COMPLETED_WITH_WARNING = 17110;
    private static final Set<String> TYPES = Set.of("PROCEDURE", "FUNCTION", "PACKAGE", "TRIGGER", "TYPE");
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
                    String position = rows.getInt(1) + ":" + rows.getInt(2);
                    messages.add(new ServerMessage(ServerMessage.Kind.WARNING,
                            position + " " + rows.getString(3).stripTrailing()));
                }
            }
        }
        return messages;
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

    private record PlSqlObject(String owner, String name, String type) {}

    /** Tiene conto di commenti, nomi tra virgolette e dello schema indicato nel DDL. */
    private static PlSqlObject createdObject(String sql) {
        List<Token> tokens = new SqlLexer(SqlFlavor.ORACLE).tokenize(sql).stream().filter(Token::significant).toList();
        if (!word(tokens, 0).equals("CREATE")) {
            return null;
        }
        int index = word(tokens, 1).equals("OR") && word(tokens, 2).equals("REPLACE") ? 3 : 1;
        switch (word(tokens, index)) {
            case "EDITIONABLE", "NONEDITIONABLE" -> index++;
            default -> { }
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
