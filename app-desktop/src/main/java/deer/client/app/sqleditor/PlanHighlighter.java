package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * L'evidenziazione del piano di esecuzione come testo: costi, righe e tempi,
 * le letture complete (che di solito costano), quelle per indice e i join. Dà
 * anche la struttura dei nodi del piano, per andarci con un clic. Lavora sul
 * testo, quindi vale per i piani di ogni motore che li scrive come righe.
 */
public final class PlanHighlighter {
    /** Lettura completa di una tabella. */
    public static final String FULL_SCAN = "plan-scan-full";
    /** Lettura per indice. */
    public static final String INDEX_SCAN = "plan-scan-index";
    /** Join. */
    public static final String JOIN = "plan-join";
    /** Altre operazioni: ordinamenti, aggregazioni, limiti. */
    public static final String OPERATION = "plan-op";
    /** Costi. */
    public static final String COST = "plan-cost";
    /** Righe stimate o vere. */
    public static final String ROWS = "plan-rows";
    /** Tempi. */
    public static final String TIME = "plan-time";

    private static final List<Rule> RULES = List.of(
            new Rule(Pattern.compile("(?i)\\b(Parallel )?Seq Scan\\b|\\bTABLE ACCESS (STORAGE )?FULL\\b|\\bFULL SCAN\\b"
                    + "|\\bSCAN TABLE\\b|(?-i:(?<![A-Za-z] )\\bSCAN\\b)|\\bTable Scan\\b"
                    + "|\\bFULL TABLE SCAN\\b|\\bTABLE SCAN\\b"), FULL_SCAN),
            new Rule(Pattern.compile("(?i)\\b(Parallel )?(Index Only Scan|Index Scan|Bitmap Index Scan|Bitmap Heap Scan)\\b"
                    + "|\\bINDEX (RANGE|UNIQUE|FULL|FAST FULL|SKIP) SCAN( DESCENDING)?\\b|\\bTABLE ACCESS BY (INDEX )?ROWID( BATCHED)?\\b"
                    + "|\\bSEARCH\\b.*?\\bUSING\\b( COVERING| INTEGER PRIMARY KEY)?( INDEX)?\\b|\\bIndex Seek\\b"), INDEX_SCAN),
            new Rule(Pattern.compile("(?i)\\b(Nested Loops?( (Left|Right|Anti|Semi) Join)?|Hash (Left |Right |Full |Anti |Semi )?Join"
                    + "|Merge (Left |Right |Full )?Join|NESTED LOOPS( OUTER| ANTI| SEMI)?|HASH JOIN( OUTER| ANTI| SEMI| RIGHT OUTER)?"
                    + "|MERGE JOIN( OUTER| CARTESIAN)?)\\b"), JOIN),
            new Rule(Pattern.compile("(?i)\\b(Sort|HashAggregate|GroupAggregate|Aggregate|Hash|Limit|Materialize|Gather( Merge)?"
                    + "|Unique|Append|Result|SORT (ORDER BY|GROUP BY|AGGREGATE|UNIQUE)|HASH GROUP BY|VIEW|COUNT STOPKEY"
                    + "|USE TEMP B-TREE( FOR [A-Z ]+)?|CO-ROUTINE|SUBQUERY|WindowAgg|CTE Scan|Subquery Scan|Function Scan"
                    + "|Values Scan)\\b"), OPERATION),
            new Rule(Pattern.compile("(?i)\\bcost=[0-9.]+(\\.\\.[0-9.]+)?|\\bCost\\s*[:=]\\s*[0-9.]+"), COST),
            new Rule(Pattern.compile("(?i)\\brows=[0-9]+|\\bloops=[0-9]+|\\bwidth=[0-9]+|\\bRows Removed by [A-Za-z ]+: [0-9]+"),
                    ROWS),
            new Rule(Pattern.compile("(?i)\\bactual time=[0-9.]+\\.\\.[0-9.]+|\\b(Planning|Execution) Time: [0-9.]+ ms"), TIME));

    private record Rule(Pattern pattern, String style) {}

    /**
     * Un pezzo evidenziato.
     *
     * @param start inizio nel testo
     * @param end fine
     * @param style la classe di stile
     */
    public record Span(int start, int end, String style) {}

    /**
     * Un nodo del piano, per la struttura.
     *
     * @param label l'operazione, accorciata
     * @param line la riga, da 0
     * @param depth il rientro, per l'albero
     * @param style la classe dell'operazione
     */
    public record Node(String label, int line, int depth, String style) {}

    private PlanHighlighter() {}

    /**
     * I pezzi da evidenziare, senza sovrapposizioni, nell'ordine del testo.
     *
     * @param text il piano come testo
     * @return i pezzi
     */
    public static List<Span> spans(String text) {
        List<Span> out = new ArrayList<>();
        boolean[] taken = new boolean[text.length()];
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(text);
            while (m.find()) {
                if (m.end() <= m.start()) {
                    continue;
                }
                boolean free = true;
                for (int i = m.start(); i < m.end(); i++) {
                    if (taken[i]) {
                        free = false;
                        break;
                    }
                }
                if (!free) {
                    continue;
                }
                int end = m.end();
                // Una lettura per indice si ferma alla riga: SEARCH ... USING INDEX non va oltre.
                int nl = text.indexOf('\n', m.start());
                if (nl >= 0 && nl < end) {
                    end = nl;
                }
                for (int i = m.start(); i < end; i++) {
                    taken[i] = true;
                }
                out.add(new Span(m.start(), end, rule.style()));
            }
        }
        out.sort(java.util.Comparator.comparingInt(Span::start));
        return out;
    }

    /**
     * I nodi del piano: le righe che cominciano con un'operazione.
     *
     * @param text il piano come testo
     * @return i nodi, nell'ordine delle righe
     */
    public static List<Node> nodes(String text) {
        List<Node> out = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        List<Span> spans = spans(text);
        int offset = 0;
        for (int line = 0; line < lines.length; line++) {
            String l = lines[line];
            int lineStart = offset;
            int lineEnd = offset + l.length();
            offset = lineEnd + 1;
            Span first = null;
            for (Span s : spans) {
                if (s.start() >= lineStart && s.start() < lineEnd && !s.style().equals(COST)
                        && !s.style().equals(ROWS) && !s.style().equals(TIME)) {
                    first = s;
                    break;
                }
            }
            if (first == null) {
                continue;
            }
            int depth = 0;
            while (depth < l.length() && " |-`>*".indexOf(l.charAt(depth)) >= 0) {
                depth++;
            }
            String label = l.substring(first.start() - lineStart).strip();
            int paren = label.indexOf("  (");
            if (paren < 0) {
                paren = label.indexOf(" (cost=");
            }
            if (paren > 0) {
                label = label.substring(0, paren);
            }
            label = label.replaceAll("\\s*\\|.*$", "").strip();
            if (label.length() > 90) {
                label = label.substring(0, 89) + "…";
            }
            out.add(new Node(label, line, depth, first.style()));
        }
        return out;
    }
}
