package deer.client.app.editor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlKeywords;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;

/**
 * Trasforma i token del lexer in stili CSS per RichTextFX. Le parole che il lexer dà come nomi si
 * distinguono da ciò che hanno intorno: un tipo, una funzione, un valore del server o un nome qualunque.
 */
public final class SqlHighlighter {
    private static final String KEYWORD = "sql-keyword";
    private static final String TYPE = "sql-type";
    private static final String FUNCTION = "sql-function";
    private static final String CONSTANT = "sql-constant";
    private static final String STRING = "sql-string";

    /** Quanti corpi {@code $$...$$} uno dentro l'altro si colorano come codice. */
    private static final int BODIES = 3;
    /** Nessuna parola degli insiemi qui sotto è più lunga: oltre non si cerca. */
    private static final int LONGEST = 24;

    /** Parole di comando che per il lexer sono nomi: qui cambiano solo colore. */
    private static final Set<String> MORE_KEYWORDS = Set.of("AFTER", "ANALYZE", "AUTOINCREMENT", "AUTO_INCREMENT",
            "BEFORE", "CALL", "COLLATE", "CONFLICT", "DATABASE", "DEFERRABLE", "DESCRIBE", "EACH", "ELSEIF", "ESCAPE",
            "EXEC", "FOLLOWING", "GENERATED", "IDENTITY", "INSTEAD", "LATERAL", "NOTHING", "PIVOT", "PRAGMA",
            "PRECEDING", "QUALIFY", "SHOW", "SIMILAR", "TABLESPACE", "TEMPORARY", "TOP", "UNBOUNDED", "UNPIVOT",
            "USE", "VACUUM", "WITHOUT");

    /** Tipi che nessuno usa come nome di una colonna. */
    private static final Set<String> TYPES = Set.of("BIGINT", "BIGSERIAL", "BINARY_DOUBLE", "BINARY_FLOAT", "BLOB",
            "BOOLEAN", "BYTEA", "CLOB", "DATETIME", "DATETIME2", "DATETIMEOFFSET", "DECIMAL", "DOUBLE", "FLOAT",
            "FLOAT4", "FLOAT8", "INT", "INT2", "INT4", "INT8", "INTEGER", "JSONB", "LONGBLOB", "LONGTEXT", "MEDIUMINT",
            "MEDIUMTEXT", "NCHAR", "NCLOB", "NUMERIC", "NVARCHAR", "NVARCHAR2", "SERIAL", "SMALLINT", "SMALLSERIAL",
            "TIMESTAMPTZ", "TINYINT", "TINYTEXT", "TSVECTOR", "UNIQUEIDENTIFIER", "VARBINARY", "VARCHAR", "VARCHAR2");

    /** Tipi che sono anche nomi comuni: valgono solo dove può stare un tipo. */
    private static final Set<String> TYPES_IN_PLACE = Set.of("ARRAY", "BINARY", "BIT", "BOOL", "CHAR", "CHARACTER",
            "DATE", "ENUM", "GEOMETRY", "IMAGE", "INET", "INTERVAL", "JSON", "MONEY", "NUMBER", "RAW", "REAL", "STRING",
            "TEXT", "TIME", "TIMESTAMP", "UUID", "XML", "YEAR");

    /** Parole chiave che attaccate a una parentesi sono funzioni: {@code LEFT(nome, 3)}. */
    private static final Set<String> KEYWORD_FUNCTIONS = Set.of("LEFT", "REPLACE", "RIGHT", "TRUNCATE");

    /** Dopo queste un nome seguito da una parentesi è una tabella o un oggetto, non una funzione. */
    private static final Set<String> BEFORE_OBJECT = Set.of("CONSTRAINT", "EXISTS", "INDEX", "INTO", "KEY",
            "RECURSIVE", "REFERENCES", "TABLE", "TYPE", "VIEW", "WITH");

    private SqlHighlighter() {}

    public static StyleSpans<Collection<String>> highlight(String text, SqlFlavor flavor) {
        StyleSpansBuilder<Collection<String>> spans = new StyleSpansBuilder<>();
        if (text.isEmpty()) {
            spans.add(List.of(), 0);
        } else {
            add(spans, text, flavor, BODIES);
        }
        return spans.create();
    }

    private static void add(StyleSpansBuilder<Collection<String>> spans, String text, SqlFlavor flavor, int bodies) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(text);
        // Gli ultimi due token significativi: bastano a capire che cos'è una parola.
        Token before = null;
        Token beforeThat = null;
        // Il primo token del nome qualificato in corso, preceduto da questo: in «INTO a.b (» è INTO.
        Token beforeName = null;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type() == TokenType.STRING && bodies > 0 && isBody(t, before)) {
                addBody(spans, t.text(), flavor, bodies - 1);
            } else {
                String style = style(tokens, i, before, beforeThat, beforeName, flavor);
                spans.add(style == null ? List.of() : List.of(style), t.end() - t.start());
            }
            if (t.significant()) {
                boolean name = t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER;
                if (!is(t, ".") && !(name && is(before, "."))) {
                    beforeName = name ? beforeName : t;
                }
                beforeThat = before;
                before = t;
            }
        }
    }

    private static String style(List<Token> tokens, int i, Token before, Token beforeThat, Token beforeName,
            SqlFlavor flavor) {
        Token t = tokens.get(i);
        return switch (t.type()) {
            case KEYWORD -> keyword(tokens, i, before);
            case IDENTIFIER -> name(tokens, i, before, beforeThat, beforeName, flavor);
            case STRING -> STRING;
            case NUMBER -> "sql-number";
            case COMMENT -> "sql-comment";
            case QUOTED_IDENTIFIER -> "sql-quoted";
            case PARAMETER -> "sql-parameter";
            case SEMICOLON, SLASH_TERMINATOR -> "sql-terminator";
            case OPERATOR -> "sql-operator";
            default -> null;
        };
    }

    private static String keyword(List<Token> tokens, int i, Token before) {
        if (is(before, ".")) {
            // In «ordini.type» è una colonna.
            return null;
        }
        String word = tokens.get(i).text().toUpperCase(Locale.ROOT);
        if (word.equals("NULL") || word.equals("TRUE") || word.equals("FALSE")) {
            return CONSTANT;
        }
        boolean call = KEYWORD_FUNCTIONS.contains(word) && i + 1 < tokens.size() && is(tokens.get(i + 1), "(");
        return call ? FUNCTION : KEYWORD;
    }

    private static String name(List<Token> tokens, int i, Token before, Token beforeThat, Token beforeName,
            SqlFlavor flavor) {
        Token t = tokens.get(i);
        Token next = next(tokens, i);
        boolean qualified = is(before, ".");
        if (!qualified && !is(next, ".") && t.end() - t.start() <= LONGEST) {
            String word = t.text().toUpperCase(Locale.ROOT);
            if (TYPES.contains(word) || TYPES_IN_PLACE.contains(word) && typePlace(before, beforeThat, next)) {
                return TYPE;
            }
            if (MORE_KEYWORDS.contains(word)) {
                return KEYWORD;
            }
            if (SqlKeywords.isServerValue(word, flavor)) {
                return CONSTANT;
            }
        }
        boolean call = is(next, "(") && !(beforeName != null && beforeName.type() == TokenType.KEYWORD
                && BEFORE_OBJECT.contains(beforeName.text().toUpperCase(Locale.ROOT)));
        return call ? FUNCTION : null;
    }

    /** Dopo il nome di una colonna, dopo {@code ::}, in {@code CAST(x AS date)} e in {@code DATE '2026-01-31'}. */
    private static boolean typePlace(Token before, Token beforeThat, Token next) {
        if (next != null && next.type() == TokenType.STRING) {
            return true;
        }
        if (before == null) {
            return false;
        }
        return switch (before.type()) {
            case IDENTIFIER, QUOTED_IDENTIFIER -> true;
            case OPERATOR -> is(before, ":") && is(beforeThat, ":");
            case KEYWORD -> before.text().equalsIgnoreCase("AS") && (is(next, ")") || is(next, "("));
            default -> false;
        };
    }

    private static Token next(List<Token> tokens, int i) {
        for (int j = i + 1; j < tokens.size(); j++) {
            if (tokens.get(j).significant()) {
                return tokens.get(j);
            }
        }
        return null;
    }

    private static boolean is(Token t, String symbol) {
        return t != null && t.type() == TokenType.OPERATOR && t.text().equals(symbol);
    }

    /** Vero per il corpo di una funzione o di un blocco PostgreSQL: {@code AS $$...$$} e {@code DO $$...$$}. */
    private static boolean isBody(Token t, Token before) {
        return t.text().startsWith("$") && before != null && before.type() == TokenType.KEYWORD
                && (before.text().equalsIgnoreCase("AS") || before.text().equalsIgnoreCase("DO"));
    }

    /** Il corpo si colora come codice; i segni {@code $tag$} restano una stringa. */
    private static void addBody(StyleSpansBuilder<Collection<String>> spans, String body, SqlFlavor flavor,
            int bodies) {
        int tag = body.indexOf('$', 1) + 1;
        boolean closed = body.length() >= 2 * tag && body.endsWith(body.substring(0, tag));
        int end = closed ? body.length() - tag : body.length();
        spans.add(List.of(STRING), tag);
        if (end > tag) {
            add(spans, body.substring(tag, end), flavor, bodies);
        }
        if (closed) {
            spans.add(List.of(STRING), tag);
        }
    }
}
