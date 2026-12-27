package deer.client.app.editor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import java.util.Collection;
import java.util.List;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;

/** Trasforma i token del lexer in stili CSS per RichTextFX. */
public final class SqlHighlighter {
    private SqlHighlighter() {}

    public static StyleSpans<Collection<String>> highlight(String text, SqlFlavor flavor) {
        StyleSpansBuilder<Collection<String>> spans = new StyleSpansBuilder<>();
        int last = 0;
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            if (t.start() > last) {
                spans.add(List.of(), t.start() - last);
            }
            String style = switch (t.type()) {
                case KEYWORD -> "sql-keyword";
                case STRING -> "sql-string";
                case NUMBER -> "sql-number";
                case COMMENT -> "sql-comment";
                case QUOTED_IDENTIFIER -> "sql-quoted";
                case PARAMETER -> "sql-parameter";
                case SEMICOLON, SLASH_TERMINATOR -> "sql-terminator";
                case OPERATOR -> "sql-operator";
                default -> null;
            };
            spans.add(style == null ? List.of() : List.of(style), t.end() - t.start());
            last = t.end();
        }
        if (last < text.length() || last == 0) {
            spans.add(List.of(), Math.max(0, text.length() - last));
        }
        return spans.create();
    }
}
