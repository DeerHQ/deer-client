package deer.client.sqltools.review;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Un'istruzione SQL estratta dal codice procedurale, resa adatta a chiederne il
 * piano stimato: senza la clausola INTO e con le variabili come parametri.
 */
public final class PlanStatement {
    private static final Set<String> PLANNED = Set.of("SELECT", "INSERT", "UPDATE", "DELETE", "MERGE", "WITH");

    private PlanStatement() {}

    public static Optional<String> of(String sql, Set<String> variables, SqlFlavor flavor) {
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(variables);
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
        if (tokens.isEmpty() || !PLANNED.contains(upper(tokens.getFirst()))) {
            return Optional.empty();
        }
        // Gli intervalli da sostituire, in ordine.
        List<int[]> cuts = new ArrayList<>();
        List<String> puts = new ArrayList<>();
        boolean insert = upper(tokens.getFirst()).equals("INSERT") || upper(tokens.getFirst()).equals("MERGE");
        int binds = 0;
        for (int i = 1; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            String word = upper(t);
            if (!insert && (word.equals("INTO") || word.equals("BULK")) || word.equals("RETURNING")) {
                int end = i + 1;
                while (end < tokens.size() && !upper(tokens.get(end)).equals("FROM")
                        && tokens.get(end).type() != TokenType.SEMICOLON) {
                    end++;
                }
                cuts.add(new int[] {t.start(), end < tokens.size() ? tokens.get(end).start() : sql.length()});
                puts.add("");
                i = end - 1;
            } else if (t.type() == TokenType.IDENTIFIER && names.contains(t.text())
                    && !tokens.get(i - 1).text().equals(".") && !tokens.get(i - 1).text().equals(":")
                    && (i + 1 >= tokens.size() || !tokens.get(i + 1).text().equals("("))) {
                int end = t.end();
                // «rec.campo» è un valore solo.
                while (i + 2 < tokens.size() && tokens.get(i + 1).text().equals(".")) {
                    i += 2;
                    end = tokens.get(i).end();
                }
                cuts.add(new int[] {t.start(), end});
                puts.add(":b" + ++binds);
            }
        }
        StringBuilder out = new StringBuilder(sql);
        for (int i = cuts.size() - 1; i >= 0; i--) {
            out.replace(cuts.get(i)[0], cuts.get(i)[1], puts.get(i));
        }
        return Optional.of(out.toString().replaceFirst("[;\\s]+$", ""));
    }

    private static String upper(Token t) {
        return t.text().toUpperCase(Locale.ROOT);
    }
}
