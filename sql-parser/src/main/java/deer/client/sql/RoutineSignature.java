package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** La firma di una routine: ciò che sta prima del corpo, per sapere se un salvataggio la cambia. */
public final class RoutineSignature {
    private RoutineSignature() {}

    /** Vero se i due sorgenti hanno un'intestazione diversa; spazi, commenti e maiuscole non contano. */
    public static boolean changed(String before, String after, SqlFlavor flavor) {
        return !header(before, flavor).equals(header(after, flavor));
    }

    static List<String> header(String source, SqlFlavor flavor) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        for (Token t : new SqlLexer(flavor).tokenize(source)) {
            if (!t.significant()) {
                continue;
            }
            String word = t.type() == TokenType.STRING || t.type() == TokenType.QUOTED_IDENTIFIER ? t.text()
                    : t.text().toUpperCase(Locale.ROOT);
            if (out.isEmpty() && (word.equals("CREATE") || word.equals("ALTER") || word.equals("OR")
                    || word.equals("REPLACE"))) {
                continue;
            }
            if (word.equals("(")) {
                depth++;
            } else if (word.equals(")")) {
                depth--;
            } else if (depth == 0 && (word.equals("IS") || word.equals("BEGIN")
                    || word.equals("AS") && !afterVariable(out))) {
                break;
            }
            out.add(word);
        }
        return out;
    }

    /** In T-SQL «@a AS int» dichiara un parametro: quell'AS non apre il corpo. */
    private static boolean afterVariable(List<String> out) {
        int n = out.size();
        return n > 0 && out.get(n - 1).startsWith("@") || n > 1 && out.get(n - 2).equals("@");
    }
}
