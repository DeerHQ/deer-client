package deer.client.sqltools.diff;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.List;
import java.util.Locale;

/**
 * La forma di uno script con cui confrontare le righe, tolto ciò che si è scelto di ignorare. Il
 * numero di righe resta quello del testo; le stringhe e i nomi fra virgolette non si toccano.
 */
public final class SqlNormalizer {
    private SqlNormalizer() {}

    public record Ignore(boolean spaces, boolean letterCase, boolean comments) {}

    public static List<String> lines(String text, SqlFlavor flavor, Ignore ignore) {
        StringBuilder out = new StringBuilder(text.length());
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            String s = t.text();
            if (ignore.comments() && t.type() == TokenType.COMMENT) {
                s = "\n".repeat((int) s.chars().filter(c -> c == '\n').count());
                out.append(s.isEmpty() ? " " : s);
            } else if (ignore.spaces() && t.type() == TokenType.WHITESPACE) {
                out.append("\n".repeat((int) s.chars().filter(c -> c == '\n').count()));
            } else {
                boolean word = t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER;
                out.append(ignore.letterCase() && word ? s.toLowerCase(Locale.ROOT) : s);
                if (ignore.spaces()) {
                    // Un separatore fisso: «a=1» e «a = 1» diventano uguali, «a b» e «ab» no.
                    out.append(' ');
                }
            }
        }
        List<String> lines = LineDiff.lines(out.toString());
        return ignore.spaces() || ignore.comments() ? lines.stream().map(String::stripTrailing).toList() : lines;
    }

    /**
     * Il confronto dei due testi con le righe originali, deciso sulla forma normalizzata.
     */
    public static LineDiff.Result compare(String left, String right, SqlFlavor flavor, Ignore ignore) {
        List<String> a = LineDiff.lines(left);
        List<String> b = LineDiff.lines(right);
        LineDiff.Result found = LineDiff.compare(pad(lines(left, flavor, ignore), a.size()),
                pad(lines(right, flavor, ignore), b.size()));
        return new LineDiff.Result(found.rows().stream().map(r -> new LineDiff.Row(r.kind(), r.leftLine(),
                r.rightLine(), r.left() == null ? null : a.get(r.leftLine()),
                r.right() == null ? null : b.get(r.rightLine()))).toList(), found.deleted(), found.inserted());
    }

    private static List<String> pad(List<String> lines, int size) {
        List<String> out = new java.util.ArrayList<>(lines);
        while (out.size() < size) {
            out.add("");
        }
        return out.subList(0, size);
    }
}
