package deer.client.app.admin;

import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;

/** I colori di una query DAX o MDX, con le stesse classi dell'editor SQL. */
final class DaxMdxHighlighter {

    private static final Pattern TOKEN = Pattern.compile("(?<COMMENT>(?://|--)[^\\n]*|/\\*.*?(?:\\*/|\\z))"
            + "|(?<STRING>\"(?:[^\"]|\"\")*\"?)"
            + "|(?<QUOTED>'(?:[^']|'')*'?|\\[(?:[^\\]]|\\]\\])*\\]?)"
            + "|(?<NUMBER>\\b\\d+(?:\\.\\d+)?\\b)"
            + "|(?<KEYWORD>(?i)\\b(?:EVALUATE|DEFINE|MEASURE|VAR|RETURN|ORDER|BY|ASC|DESC|START|AT|COLUMN|TABLE|IN|NOT|"
            + "SELECT|FROM|WHERE|WITH|MEMBER|SET|AS|ON|COLUMNS|ROWS|NON|EMPTY|AXIS|CELL|PROPERTIES|TRUE|FALSE)\\b)"
            + "|(?<FUNCTION>\\b[A-Za-z_][\\w.]*(?=\\s*\\())", Pattern.DOTALL);

    private DaxMdxHighlighter() {
    }

    static StyleSpans<Collection<String>> highlight(String text) {
        StyleSpansBuilder<Collection<String>> spans = new StyleSpansBuilder<>();
        Matcher m = TOKEN.matcher(text);
        int last = 0;
        // DOTALL vale per i commenti a blocco; quelli di riga si fermano da sé.
        while (m.find()) {
            String style = m.group("COMMENT") != null ? "sql-comment" : m.group("STRING") != null ? "sql-string"
                    : m.group("QUOTED") != null ? "sql-quoted" : m.group("NUMBER") != null ? "sql-number"
                    : m.group("KEYWORD") != null ? "sql-keyword" : "sql-function";
            spans.add(List.of(), m.start() - last);
            spans.add(List.of(style), m.end() - m.start());
            last = m.end();
        }
        spans.add(List.of(), text.length() - last);
        return spans.create();
    }
}
