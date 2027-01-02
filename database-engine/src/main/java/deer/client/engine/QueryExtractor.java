package deer.client.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;

/**
 * Le istruzioni leggibili dentro la definizione di una vista o di una routine,
 * per chiederne il piano. Quelle che dipendono da variabili non daranno un
 * piano: l'analisi le elenca con il motivo.
 */
public final class QueryExtractor {
    private static final Set<String> STARTS = Set.of("SELECT", "WITH", "INSERT", "UPDATE", "DELETE", "MERGE");
    private static final Set<String> BEFORE = Set.of(";", "BEGIN", "THEN", "ELSE", "LOOP", "AS", "IS", "DO", "$$");

    private QueryExtractor() {}

    /** La query di una definizione di vista: ciò che segue il primo AS fuori dalle parentesi. */
    public static String viewQuery(String ddl, SqlFlavor flavor) {
        List<Token> t = tokens(ddl, flavor);
        int depth = 0;
        for (int i = 0; i + 1 < t.size(); i++) {
            String w = t.get(i).text().toUpperCase(Locale.ROOT);
            if (w.equals("(")) {
                depth++;
            } else if (w.equals(")")) {
                depth--;
            } else if (depth == 0 && w.equals("AS")) {
                String body = ddl.substring(t.get(i).end()).strip();
                int cut = body.indexOf(';');
                return cut < 0 ? body : body.substring(0, cut).strip();
            }
        }
        return "";
    }

    /** Le istruzioni sui dati nel corpo di una routine o di un trigger, senza la clausola INTO. */
    public static List<String> statements(String source, SqlFlavor flavor) {
        // Il corpo fra i dollari di PostgreSQL è un letterale solo: si legge il suo contenuto.
        int open = source.indexOf("$$");
        int close = source.lastIndexOf("$$");
        if (close > open && open >= 0) {
            return statements(source.substring(open + 2, close), flavor);
        }
        List<Token> t = tokens(source, flavor);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < t.size(); i++) {
            if (!STARTS.contains(upper(t.get(i))) || (i > 0 && !BEFORE.contains(upper(t.get(i - 1))))) {
                continue;
            }
            int depth = 0;
            int end = i;
            while (end < t.size() && !(depth == 0 && (t.get(end).text().equals(";") || upper(t.get(end)).equals("END")
                    && (end + 1 >= t.size() || t.get(end + 1).text().equals(";"))))) {
                depth += t.get(end).text().equals("(") ? 1 : t.get(end).text().equals(")") ? -1 : 0;
                end++;
            }
            out.add(withoutInto(source, t.subList(i, end)));
            i = end;
        }
        return out;
    }

    /** SELECT a INTO v FROM t in una routine: il piano è quello senza INTO. */
    private static String withoutInto(String source, List<Token> t) {
        int from = t.getFirst().start();
        int to = t.getLast().end();
        if (upper(t.getFirst()).equals("SELECT")) {
            int into = -1;
            for (int i = 1; i < t.size(); i++) {
                String w = upper(t.get(i));
                if (w.equals("INTO") && into < 0) {
                    into = i;
                } else if (w.equals("FROM") && into >= 0) {
                    return source.substring(from, t.get(into).start()) + source.substring(t.get(i).start(), to);
                }
            }
        }
        return source.substring(from, to);
    }

    private static String upper(Token t) {
        return t.text().toUpperCase(Locale.ROOT);
    }

    private static List<Token> tokens(String sql, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
    }
}
