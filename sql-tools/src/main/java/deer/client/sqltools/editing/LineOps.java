package deer.client.sqltools.editing;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.List;
import java.util.regex.Pattern;

/** I gesti sulle righe: rientro di blocco, a capo con rientro, spostare e duplicare. */
public final class LineOps {
    /** Un livello di rientro. */
    public static final String INDENT = "    ";
    private static final Pattern OPENER = Pattern.compile(
            "(?i)(\\(|\\b(BEGIN|THEN|ELSE|LOOP|DO|TRY|CATCH|REPEAT|EXCEPTION|CASE|DECLARE))\\s*$");

    /** Il tratto da sostituire, il testo nuovo e la selezione dopo. */
    public record Edit(int start, int end, String replacement, int selectionStart, int selectionEnd) {}

    private LineOps() {}

    private static int lineStart(String text, int at) {
        return at <= 0 ? 0 : text.lastIndexOf('\n', at - 1) + 1;
    }

    private static int lineEnd(String text, int at) {
        int end = text.indexOf('\n', at);
        return end < 0 ? text.length() : end;
    }

    /** L'intervallo delle righe toccate: una selezione che finisce a inizio riga non la comprende. */
    static int[] lines(String text, int from, int to) {
        int start = lineStart(text, from);
        int last = to > from && text.charAt(to - 1) == '\n' ? to - 1 : to;
        return new int[] {start, lineEnd(text, last)};
    }

    /** Rientra le righe toccate; le righe vuote restano vuote. */
    public static Edit indent(String text, int from, int to) {
        return shift(text, from, to, true);
    }

    /** Toglie un livello di rientro (quattro spazi o una tabulazione) dalle righe toccate. */
    public static Edit outdent(String text, int from, int to) {
        return shift(text, from, to, false);
    }

    private static Edit shift(String text, int from, int to, boolean in) {
        int[] r = lines(text, from, to);
        String[] lines = text.substring(r[0], r[1]).split("\n", -1);
        StringBuilder out = new StringBuilder();
        int first = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String changed = line;
            if (in) {
                if (!line.isEmpty() && !line.equals("\r")) {
                    changed = INDENT + line;
                }
            } else if (line.startsWith("\t")) {
                changed = line.substring(1);
            } else {
                int n = 0;
                while (n < INDENT.length() && n < line.length() && line.charAt(n) == ' ') {
                    n++;
                }
                changed = line.substring(n);
            }
            if (i == 0) {
                first = changed.length() - line.length();
            }
            out.append(i > 0 ? "\n" : "").append(changed);
        }
        if (from == to) {
            int caret = Math.max(r[0], from + first);
            return new Edit(r[0], r[1], out.toString(), caret, caret);
        }
        return new Edit(r[0], r[1], out.toString(), r[0], r[0] + out.length());
    }

    /**
     * L'a capo con il rientro atteso: quello della riga, più un livello dopo una parola che apre un blocco.
     * Dentro una stringa o un commento a blocco non aggiunge niente.
     *
     * @param flavor il dialetto; {@code null} per non controllare stringhe e commenti (testi lunghi)
     */
    public static Edit newline(String text, int from, int to, SqlFlavor flavor) {
        String before = text.substring(lineStart(text, from), from);
        int n = 0;
        while (n < before.length() && (before.charAt(n) == ' ' || before.charAt(n) == '\t')) {
            n++;
        }
        String indent = before.substring(0, n);
        int comment = before.indexOf("--");
        String code = comment < 0 ? before : before.substring(0, comment);
        if (OPENER.matcher(code).find()) {
            indent += INDENT;
        }
        if (!indent.isEmpty() && flavor != null && insideLiteral(text.substring(0, from), flavor)) {
            indent = "";
        }
        String inserted = "\n" + indent;
        return new Edit(from, to, inserted, from + inserted.length(), from + inserted.length());
    }

    /** Vero se il testo finisce dentro una stringa, un nome tra virgolette o un commento a blocco non chiusi. */
    static boolean insideLiteral(String head, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(head + "\u0001");
        Token last = tokens.get(tokens.size() - 1);
        return last.text().endsWith("\u0001") && (last.type() == TokenType.STRING
                || last.type() == TokenType.QUOTED_IDENTIFIER
                || last.type() == TokenType.COMMENT && last.text().startsWith("/*"));
    }

    /** Sposta le righe toccate di una riga; {@code null} se sono già al bordo. */
    public static Edit move(String text, int from, int to, boolean up) {
        int[] r = lines(text, from, to);
        if (up ? r[0] == 0 : r[1] == text.length()) {
            return null;
        }
        String block = text.substring(r[0], r[1]);
        int start = up ? lineStart(text, r[0] - 1) : r[0];
        int end = up ? r[1] : lineEnd(text, r[1] + 1);
        String other = up ? text.substring(start, r[0] - 1) : text.substring(r[1] + 1, end);
        String out = up ? block + "\n" + other : other + "\n" + block;
        int delta = up ? start - r[0] : other.length() + 1;
        int max = r[1] + delta;
        return new Edit(start, end, out, Math.min(max, from + delta), Math.min(max, to + delta));
    }

    /** Duplica le righe toccate sotto di sé; la selezione passa alla copia. */
    public static Edit duplicate(String text, int from, int to) {
        int[] r = lines(text, from, to);
        String added = "\n" + text.substring(r[0], r[1]);
        return new Edit(r[1], r[1], added, from + added.length(), to + added.length());
    }
}
