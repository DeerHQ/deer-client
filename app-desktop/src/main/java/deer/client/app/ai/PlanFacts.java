package deer.client.app.ai;

import deer.client.db.IndexDef;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.QueryFacts;
import deer.client.db.advisor.TableFacts;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Il piano e le tabelle di una query come testo per l'assistente. Le
 * condizioni del piano ripetono i valori scritti nella query; righe di dati e
 * istogrammi delle statistiche non ci sono.
 */
public final class PlanFacts {
    /** I passi al massimo: un piano più lungo si tronca, e lo si dice. */
    static final int MAX_STEPS = 200;

    private PlanFacts() {}

    private static final Pattern LITERAL = Pattern.compile(
            "'(?:[^']|'')*+'|(?<![\\w$\"])\\d++(?:\\.\\d++)?+(?:[eE][+-]?\\d++)?+(?![\\w\"])");

    /**
     * Come {@link #plan(PlanStep)}, senza i valori delle condizioni: quelli scritti nel dialogo dei parametri non
     * stanno nella query che l'utente vede.
     */
    public static String planWithoutValues(PlanStep root) {
        StringBuilder out = new StringBuilder();
        int[] left = {MAX_STEPS};
        step(out, root, 0, left, true);
        return (left[0] < 0 ? out + "[… truncated]" : out.toString()).stripTrailing();
    }

    /**
     * Un messaggio del database senza i valori dei parametri: può citarli anche fuori dagli apici.
     *
     * @param written la query com'è nell'editor
     * @param sent la stessa con i parametri riempiti
     */
    public static String withoutValues(String message, String written, String sent, SqlFlavor flavor) {
        if (written.equals(sent)) {
            return message;
        }
        SqlLexer lexer = new SqlLexer(flavor);
        Set<String> known = lexer.tokenize(written).stream().map(Token::text).collect(Collectors.toSet());
        Set<String> hidden = new HashSet<>();
        for (Token t : lexer.tokenize(sent)) {
            if (t.significant() && t.type() != TokenType.OPERATOR && !known.contains(t.text())) {
                // Il messaggio può ripetere l'SQL o citare il solo valore, con gli apici raddoppiati o no.
                String value = t.text().replaceAll("^\\w?'|'$", "");
                hidden.addAll(List.of(t.text(), value, value.replace("''", "'")));
            }
        }
        String out = message;
        // Prima i più lunghi: togliendo «Mario» da «Mario Rossi» il resto si leggerebbe ancora.
        for (String value : hidden.stream().filter(v -> !v.isBlank())
                .sorted(Comparator.comparingInt(String::length).reversed()).toList()) {
            out = Pattern.compile("(?<!\\w)" + Pattern.quote(value) + "(?!\\w)").matcher(out).replaceAll("?");
        }
        return out;
    }

    /** Il piano, un passo per riga, rientrato secondo l'albero. */
    public static String plan(PlanStep root) {
        StringBuilder out = new StringBuilder();
        int[] left = {MAX_STEPS};
        step(out, root, 0, left, false);
        if (left[0] < 0) {
            out.append("[… truncated]\n");
        }
        return out.toString().stripTrailing();
    }

    private static void step(StringBuilder out, PlanStep s, int depth, int[] left, boolean hide) {
        if (left[0] < 0 || --left[0] < 0) {
            return;
        }
        out.append("  ".repeat(depth)).append(s.operation());
        if (!s.table().isEmpty()) {
            out.append(" on ").append(s.schema().isEmpty() ? "" : s.schema() + ".").append(s.table());
            if (!s.alias().equals(s.table())) {
                out.append(" as ").append(s.alias());
            }
        }
        if (!s.index().isEmpty()) {
            out.append(" using ").append(s.index());
        }
        out.append(" (cost=").append(number(s.cost())).append(", estimated rows=").append(number(s.estimatedRows()));
        if (s.measured()) {
            out.append(", actual rows=").append(number(s.actualRows())).append(", loops=").append(number(s.loops()));
        }
        out.append(')');
        if (!s.joinText().isBlank()) {
            out.append(" join: ").append(condition(s.joinText(), hide));
        }
        if (!s.filterText().isBlank()) {
            out.append(" filter: ").append(condition(s.filterText(), hide));
        }
        out.append('\n');
        for (PlanStep c : s.children()) {
            step(out, c, depth + 1, left, hide);
        }
    }

    /** Righe e indici delle tabelle che il piano legge. */
    public static String tables(QueryFacts facts) {
        StringBuilder out = new StringBuilder();
        for (TableFacts t : facts.tables().values()) {
            String schema = t.table().schema();
            out.append(schema == null || schema.isEmpty() ? "" : schema + ".").append(t.table().name()).append(": ")
                    .append(t.rows() < 0 ? "row count unknown" : "about " + t.rows() + " rows").append('\n');
            if (t.indexes().isEmpty()) {
                out.append("  no indexes\n");
            }
            for (IndexDef i : t.indexes()) {
                out.append("  ").append(i.unique() ? "UNIQUE INDEX " : "INDEX ").append(i.name()).append(" (")
                        .append(String.join(", ", i.columns())).append(')');
                if (!i.predicate().isEmpty()) {
                    out.append(" WHERE ").append(oneLine(i.predicate()));
                }
                out.append('\n');
            }
        }
        return out.toString().stripTrailing();
    }

    private static String condition(String text, boolean hide) {
        return oneLine(hide ? LITERAL.matcher(text).replaceAll("?") : text);
    }

    private static String oneLine(String s) {
        return s.strip().replaceAll("\\s+", " ");
    }

    private static String number(double n) {
        if (n < 0) {
            return "?";
        }
        return n == Math.rint(n) ? String.format(Locale.ROOT, "%.0f", n) : String.format(Locale.ROOT, "%.2f", n);
    }
}
