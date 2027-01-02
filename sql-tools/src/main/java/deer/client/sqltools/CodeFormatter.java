package deer.client.sqltools;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sql.TsqlChecker;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * La formattazione che dimostra di non aver cambiato il codice: oltre
 * all'SQL di {@link SqlFormatter} formatta i blocchi PL/SQL e T-SQL e T-SQL, rispetta le
 * zone escluse dai commenti {@code -- @formatter:off} e {@code on} (o
 * {@code deer-format:off}) e cambia, se chiesto, le sole maiuscole. Alla
 * fine confronta i simboli prima e dopo: se non può dimostrare che sono gli
 * stessi, lascia il testo originale e dice dove si è fermata.
 */
public final class CodeFormatter {
    /** Perché il testo, o un suo blocco, è rimasto com'era. */
    public enum Reason {
        /** Un testo, un nome o un commento non chiuso. */
        INCOMPLETE,
        /** Parentesi che non tornano. */
        UNBALANCED,
        /** Un blocco che il formattatore non riconosce. */
        UNRECOGNIZED,
        /** Il risultato non si dimostra uguale all'originale. */
        NOT_PROVEN
    }

    /** Dove il formattatore si è fermato: la riga, da 1. */
    public record Problem(int line, Reason reason) {}

    /** Il testo formattato e che cosa è rimasto com'era. */
    public record Result(String text, List<Problem> problems) {}

    /** Gli operatori di due simboli: uno spazio nel mezzo li spezzerebbe. */
    static final Set<String> COMPOUND = Set.of(":=", "=>", "<=", ">=", "<>", "!=", "^=", "~=", "||", "..", "**",
            "<<", ">>", "::");
    private static final Pattern MARKER = Pattern.compile(
            "^(?:--|/\\*)\\s*(?:@formatter|deer-format)\\s*:\\s*(off|on)\\b", Pattern.CASE_INSENSITIVE);

    private final FormatOptions options;

    public CodeFormatter(FormatOptions options) {
        this.options = options;
    }

    public Result format(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql);
        Problem broken = incomplete(sql, tokens);
        if (broken != null) {
            return new Result(sql, List.of(broken));
        }
        if (options.caseOnly()) {
            return new Result(restoreExcluded(sql, recase(tokens), flavor), List.of());
        }
        List<Problem> problems = new ArrayList<>();
        String out = once(sql, flavor, problems);
        if (!sameSymbols(sql, out, flavor) || !out.equals(once(out, flavor, new ArrayList<>()))) {
            int line = Math.max(1, firstDifference(sql, out, flavor));
            return new Result(sql, List.of(new Problem(line, Reason.NOT_PROVEN)));
        }
        return new Result(out, List.copyOf(problems));
    }

    private String once(String sql, SqlFlavor flavor, List<Problem> problems) {
        if (flavor.equals(SqlFlavor.SQLSERVER)
                && TsqlChecker.batches(sql).stream().anyMatch(b -> TsqlBlockFormatter.procedural(b.text()))) {
            return restoreExcluded(sql, tsql(sql, problems), flavor);
        }
        // I blocchi si formattano in PL/SQL; quelli degli altri dialetti restano come sono.
        SqlFormatter formatter = new SqlFormatter(options, !flavor.slashTerminator() ? null : (block, start) -> {
            try {
                return new PlSqlFormatter(options, block, flavor).format();
            } catch (PlSqlFormatter.Unrecognized e) {
                problems.add(new Problem(line(sql, start) + line(block, e.position) - 1, Reason.UNRECOGNIZED));
                return block;
            }
        });
        return restoreExcluded(sql, formatter.format(sql, flavor), flavor);
    }

    /** Lotto per lotto: le righe GO restano come sono, i lotti senza codice procedurale vanno all'SQL. */
    private String tsql(String sql, List<Problem> problems) {
        StringBuilder out = new StringBuilder(sql);
        List<TsqlChecker.Batch> batches = TsqlChecker.batches(sql);
        List<Problem> found = new ArrayList<>();
        for (int i = batches.size() - 1; i >= 0; i--) {
            TsqlChecker.Batch batch = batches.get(i);
            String text = batch.text();
            if (text.isBlank()) {
                continue;
            }
            String body = text.strip();
            int from = batch.start() + text.indexOf(body);
            String formatted = body;
            if (TsqlBlockFormatter.procedural(body)) {
                try {
                    formatted = new TsqlBlockFormatter(options, body).format();
                } catch (PlSqlFormatter.Unrecognized e) {
                    found.addFirst(new Problem(line(sql, from) + line(body, e.position) - 1, Reason.UNRECOGNIZED));
                }
            } else {
                formatted = new SqlFormatter(options).format(body, SqlFlavor.SQLSERVER);
            }
            out.replace(from, from + body.length(), formatted);
        }
        problems.addAll(found);
        return out.toString();
    }

    private static int line(String text, int position) {
        int line = 1;
        for (int i = 0; i < Math.min(position, text.length()); i++) {
            if (text.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static Problem incomplete(String sql, List<Token> tokens) {
        List<Integer> open = new ArrayList<>();
        for (Token t : tokens) {
            String s = t.text();
            boolean cut = switch (t.type()) {
                case STRING -> s.length() < 2 || !(s.endsWith("'") || s.endsWith("$"));
                case QUOTED_IDENTIFIER -> s.length() < 2
                        || !(s.endsWith("\"") || s.endsWith("`") || s.endsWith("]"));
                case COMMENT -> s.startsWith("/*") && (s.length() < 4 || !s.endsWith("*/"));
                default -> false;
            };
            if (cut) {
                return new Problem(line(sql, t.start()), Reason.INCOMPLETE);
            }
            if (t.type() == TokenType.OPERATOR && s.equals("(")) {
                open.add(t.start());
            } else if (t.type() == TokenType.OPERATOR && s.equals(")")) {
                if (open.isEmpty()) {
                    return new Problem(line(sql, t.start()), Reason.UNBALANCED);
                }
                open.removeLast();
            }
        }
        return open.isEmpty() ? null : new Problem(line(sql, open.getLast()), Reason.UNBALANCED);
    }

    /** Le parole con le maiuscole scelte, tutto il resto com'è. */
    private String recase(List<Token> tokens) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            boolean unknown = i > 0 && tokens.get(i - 1).type() == TokenType.UNKNOWN
                    || i + 1 < tokens.size() && tokens.get(i + 1).type() == TokenType.UNKNOWN;
            boolean dotted = i > 0 && tokens.get(i - 1).text().equals(".")
                    || i + 1 < tokens.size() && tokens.get(i + 1).text().equals(".");
            if (unknown) {
                out.append(t.text());
            } else if (t.type() == TokenType.KEYWORD && !dotted) {
                out.append(options.keywordCase().apply(t.text()));
            } else if (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER) {
                out.append(options.identifierCase().apply(t.text()));
            } else {
                out.append(t.text());
            }
        }
        return out.toString();
    }

    /** Rimette com'era ciò che sta fra un commento che spegne e quello che riaccende. */
    private static String restoreExcluded(String original, String formatted, SqlFlavor flavor) {
        List<int[]> before = zones(original, flavor);
        if (before.isEmpty()) {
            return formatted;
        }
        List<int[]> after = zones(formatted, flavor);
        if (before.size() != after.size()) {
            return original;
        }
        StringBuilder out = new StringBuilder(formatted);
        for (int i = before.size() - 1; i >= 0; i--) {
            out.replace(after.get(i)[0], after.get(i)[1], original.substring(before.get(i)[0], before.get(i)[1]));
        }
        return out.toString();
    }

    /** Le zone escluse: dall'inizio della riga del commento «off» alla fine del commento «on». */
    private static List<int[]> zones(String text, SqlFlavor flavor) {
        List<int[]> zones = new ArrayList<>();
        int from = -1;
        for (Token t : new SqlLexer(flavor).tokenize(text)) {
            if (t.type() != TokenType.COMMENT) {
                continue;
            }
            var m = MARKER.matcher(t.text());
            if (!m.find()) {
                continue;
            }
            boolean off = m.group(1).toLowerCase(Locale.ROOT).equals("off");
            if (off && from < 0) {
                from = t.start();
                while (from > 0 && (text.charAt(from - 1) == ' ' || text.charAt(from - 1) == '\t')) {
                    from--;
                }
            } else if (!off && from >= 0) {
                zones.add(new int[] {from, t.end()});
                from = -1;
            }
        }
        if (from >= 0) {
            zones.add(new int[] {from, text.length()});
        }
        return zones;
    }

    /**
     * Vero se i due testi hanno gli stessi simboli nello stesso ordine: le
     * parole a meno di maiuscole, il resto identico.
     */
    public static boolean sameSymbols(String before, String after, SqlFlavor flavor) {
        return firstDifference(before, after, flavor) == 0;
    }

    /** La riga, nel primo testo, del primo simbolo diverso; 0 se non ce ne sono. */
    private static int firstDifference(String before, String after, SqlFlavor flavor) {
        List<Token> a = symbols(before, flavor);
        List<Token> b = symbols(after, flavor);
        for (int i = 0; i < Math.max(a.size(), b.size()); i++) {
            if (i >= a.size() || i >= b.size()) {
                return line(before, i < a.size() ? a.get(i).start() : before.length());
            }
            Token x = a.get(i);
            Token y = b.get(i);
            boolean word = x.type() == TokenType.KEYWORD || x.type() == TokenType.IDENTIFIER;
            boolean same = x.type() == y.type() && (word ? x.text().equalsIgnoreCase(y.text())
                    : x.text().stripTrailing().equals(y.text().stripTrailing()));
            if (same && i > 0 && COMPOUND.contains(a.get(i - 1).text() + x.text())) {
                same = (a.get(i - 1).end() == x.start()) == (b.get(i - 1).end() == y.start());
            }
            if (!same) {
                return line(before, x.start());
            }
        }
        return 0;
    }

    private static List<Token> symbols(String text, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(text).stream().filter(t -> t.type() != TokenType.WHITESPACE).toList();
    }
}
