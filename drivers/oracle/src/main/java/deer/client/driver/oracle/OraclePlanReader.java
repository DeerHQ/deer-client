package deer.client.driver.oracle;

import deer.client.db.advisor.PlanPredicate;
import deer.client.db.advisor.PlanStep;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Porta le righe di {@code PLAN_TABLE} nella forma del consigliere.
 *
 * <p>Oracle scrive le condizioni con ogni colonna tra virgolette, e con
 * l'alias davanti quando le tabelle sono più di una. Una condizione si riduce
 * a una colonna solo quando è un confronto semplice con un valore, un elenco
 * di valori per la stessa colonna o il confronto con la colonna di un'altra
 * tabella. Funzioni (anche quelle che Oracle aggiunge da sé per convertire un
 * tipo), {@code OR}, {@code CASE} e tutto il resto restano «altro»: per quelle
 * non si propone un indice.
 */
final class OraclePlanReader {
    /**
     * I caratteri delle colonne {@code ACCESS_PREDICATES} e {@code FILTER_PREDICATES}: una condizione che li
     * riempie può essere tagliata a metà. Le colonne contano byte, quindi con lettere accentate i caratteri sono meno.
     */
    private static final int PREDICATE_BYTES = 4000;
    private static final String ID = "\"[^\"]+\"";
    /** Una colonna, magari con l'alias davanti e il segno di un join esterno dietro. */
    private static final String COLUMN_TEXT = "(?:(" + ID + ")\\.)?(" + ID + ")(?:\\(\\+\\))?";
    private static final Pattern COLUMN = Pattern.compile("^" + COLUMN_TEXT + "$");
    private static final Pattern COMPARISON = Pattern.compile("^" + COLUMN_TEXT
            + "\\s*(<=|>=|=|<(?!>)|>)\\s*(?!ANY\\b|ALL\\b|SOME\\b)(.+)$", Pattern.DOTALL);
    /** Un pezzo di testo: un apice raddoppiato ne divide due, e per togliere ciò che c'è dentro basta. */
    private static final Pattern STRING = Pattern.compile("'[^']*+'");
    private static final Pattern CASE = Pattern.compile("\\bCASE\\b");
    private static final Pattern QUALIFIED = Pattern.compile("(" + ID + ")\\.(" + ID + ")");
    private static final Pattern MAP_ROW = Pattern.compile("<row\\b[^>]*>");
    private static final Pattern MAP_OP = Pattern.compile("\\bop=\"(\\d+)\"");
    private static final Pattern MAP_SKIPPED = Pattern.compile("\\bskp=\"1\"");

    private OraclePlanReader() {}

    /**
     * Una riga di {@code PLAN_TABLE}. I testi che mancano sono {@code null}, i numeri che mancano {@code -1}.
     *
     * @param id il numero del passo, 0 per la radice
     * @param parent il passo sopra, -1 per la radice
     * @param alias l'alias con il blocco della query, per esempio {@code "C"@"SEL$1"}
     * @param otherXml le altre notizie del piano, su una riga sola
     */
    record Row(int id, int parent, String operation, String options, String owner, String object, String alias,
            double cost, double rows, String access, String filter, String otherXml, Actual actual) {
        /** Una riga del piano stimato, senza numeri veri. */
        Row(int id, int parent, String operation, String options, String owner, String object, String alias,
                double cost, double rows, String access, String filter, String otherXml) {
            this(id, parent, operation, options, owner, object, alias, cost, rows, access, filter, otherXml, null);
        }
    }

    /**
     * I numeri dell'ultima esecuzione, da {@code V$SQL_PLAN_STATISTICS_ALL}: righe uscite in tutto, ripetizioni,
     * microsecondi, e per chi usa un'area di lavoro se è stata {@code OPTIMAL} e quanta memoria.
     */
    record Actual(double outputRows, double starts, double micros, String execution, double memoryBytes) {}

    /**
     * Il piano dalle sue righe, in ordine di {@code ID}.
     *
     * @return {@code null} se le righe non hanno una radice
     */
    static PlanStep read(List<Row> rows) {
        Set<Integer> skipped = skipped(rows);
        Map<Integer, Row> byId = new LinkedHashMap<>();
        rows.forEach(r -> byId.put(r.id(), r));
        Map<Integer, List<Row>> children = new HashMap<>();
        Row root = null;
        for (Row r : byId.values()) {
            if (skipped.contains(r.id())) {
                continue;
            }
            // Un passo che Oracle non userebbe sparisce: ciò che ha sotto passa al primo che resta sopra.
            Row up = byId.get(r.parent());
            while (up != null && skipped.contains(up.id())) {
                up = byId.get(up.parent());
            }
            if (up != null) {
                children.computeIfAbsent(up.id(), k -> new ArrayList<>()).add(r);
            } else if (root == null) {
                root = r;
            }
        }
        return root == null ? null : step(root, children, false, false);
    }

    /**
     * I passi di un piano adattivo che oggi non si usano. {@code PLAN_TABLE} tiene insieme le due strade possibili;
     * quale vale lo dice la mappa dei passi in {@code OTHER_XML}, la stessa che segue {@code DBMS_XPLAN}.
     */
    private static Set<Integer> skipped(List<Row> rows) {
        Set<Integer> out = new HashSet<>();
        for (Row r : rows) {
            int at = r.otherXml() == null ? -1 : r.otherXml().indexOf("<display_map>");
            if (at < 0) {
                continue;
            }
            Matcher m = MAP_ROW.matcher(r.otherXml()).region(at, r.otherXml().length());
            while (m.find()) {
                Matcher op = MAP_OP.matcher(m.group());
                if (op.find() && MAP_SKIPPED.matcher(m.group()).find()) {
                    out.add(Integer.valueOf(op.group(1)));
                }
            }
        }
        return out;
    }

    private static PlanStep step(Row r, Map<Integer, List<Row>> children, boolean partOfTable, boolean firstRows) {
        String options = r.options() == null ? "" : r.options();
        // Chi si ferma alle prime righe (ROWNUM, FETCH FIRST) abbassa anche la stima di ciò che legge: poche righe
        // non vuol dire filtro selettivo. Sotto un ordinamento o un raggruppamento servono di nuovo tutte.
        boolean first = switch (r.operation()) {
            case "COUNT" -> firstRows || options.equals("STOPKEY");
            case "SORT", "HASH", "WINDOW" -> false;
            default -> firstRows;
        };
        // Con le partizioni scelte dal filtro la lettura tocca solo una parte della tabella, e quanta non si sa.
        boolean part = r.operation().startsWith("PARTITION") ? partOfTable || !options.equals("ALL") : partOfTable;
        List<PlanStep> below = new ArrayList<>();
        for (Row c : children.getOrDefault(r.id(), List.of())) {
            below.add(step(c, children, part, first));
        }
        boolean table = r.operation().equals("TABLE ACCESS") || r.operation().equals("MAT_VIEW ACCESS");
        boolean full = table && (options.equals("FULL") || options.equals("STORAGE FULL"));
        PlanStep.Kind kind = switch (r.operation()) {
            case "TABLE ACCESS", "MAT_VIEW ACCESS" -> full
                    ? partOfTable || firstRows ? PlanStep.Kind.OTHER : PlanStep.Kind.FULL_SCAN
                    : options.startsWith("BY ") && options.contains("INDEX") ? PlanStep.Kind.INDEX_SCAN
                            : PlanStep.Kind.OTHER;
            case "INDEX" -> PlanStep.Kind.INDEX_SCAN;
            case "SORT" -> options.startsWith("ORDER BY") ? PlanStep.Kind.SORT : PlanStep.Kind.OTHER;
            case "NESTED LOOPS" -> PlanStep.Kind.NESTED_LOOP;
            case "HASH JOIN", "MERGE JOIN" -> PlanStep.Kind.OTHER_JOIN;
            default -> PlanStep.Kind.OTHER;
        };
        boolean join = kind == PlanStep.Kind.NESTED_LOOP || kind == PlanStep.Kind.OTHER_JOIN;
        String filter = join ? "" : text(r.filter());
        String on = join ? both(r.access(), r.filter()) : "";
        Actual a = r.actual();
        double loops = a == null || a.starts() < 1 ? 1 : a.starts();
        return new PlanStep(kind, options.isEmpty() ? r.operation() : r.operation() + " " + options,
                table ? r.owner() : "", table ? r.object() : "", table ? alias(r.alias()) : "",
                r.operation().equals("INDEX") ? r.object() : "", filter, predicates(filter), on, predicates(on),
                List.of(), r.cost(), r.rows(), a == null || a.outputRows() < 0 ? -1 : a.outputRows() / loops, loops, -1,
                a == null || a.micros() < 0 ? -1 : a.micros() / 1000,
                a != null && a.execution() != null && !a.execution().equals("OPTIMAL"),
                a == null || a.memoryBytes() < 0 ? -1 : (long) (a.memoryBytes() / 1024), below);
    }

    /** Le condizioni di un filtro o di un join: i confronti uniti da {@code AND}. */
    static List<PlanPredicate> predicates(String condition) {
        List<PlanPredicate> out = new ArrayList<>();
        if (condition == null || condition.isBlank()) {
            return out;
        }
        String whole = unwrap(condition.strip());
        // Gli AND di un CASE non dividono la condizione, e una condizione tagliata non si sa come finisce.
        if (CASE.matcher(STRING.matcher(whole).replaceAll("''")).find()
                || condition.getBytes(java.nio.charset.StandardCharsets.UTF_8).length >= PREDICATE_BYTES - 4) {
            return List.of(PlanPredicate.other());
        }
        if (split(whole, " OR ").size() > 1) {
            return List.of(sameColumn(whole));
        }
        for (String part : split(whole, " AND ")) {
            String p = unwrap(part.strip());
            if (split(p, " OR ").size() > 1) {
                out.add(sameColumn(p));
            } else if (split(p, " AND ").size() > 1) {
                out.addAll(predicates(p));
            } else {
                out.addAll(comparison(p));
            }
        }
        return out;
    }

    /** Un {@code IN} con un elenco: Oracle lo scrive {@code ("STATO"='A' OR "STATO"='B')}. */
    private static PlanPredicate sameColumn(String condition) {
        PlanPredicate first = null;
        for (String part : split(condition, " OR ")) {
            List<PlanPredicate> one = comparison(unwrap(part.strip()));
            if (one.size() != 1 || one.getFirst().kind() != PlanPredicate.Kind.EQUALITY
                    || (first != null && !first.equals(one.getFirst()))) {
                return PlanPredicate.other();
            }
            first = one.getFirst();
        }
        return first;
    }

    private static List<PlanPredicate> comparison(String p) {
        Matcher m = COMPARISON.matcher(p);
        if (!m.matches()) {
            return List.of(PlanPredicate.other());
        }
        PlanPredicate.Kind kind = m.group(3).equals("=") ? PlanPredicate.Kind.EQUALITY : PlanPredicate.Kind.RANGE;
        PlanPredicate left = new PlanPredicate(name(m.group(1)), name(m.group(2)), kind);
        String value = STRING.matcher(m.group(4).strip()).replaceAll("''");
        if (value.indexOf('"') < 0) {
            return List.of(left);
        }
        // A destra c'è un'altra colonna: serve un indice solo se è di un'altra tabella.
        if (left.alias().isEmpty()) {
            return List.of(PlanPredicate.other());
        }
        Matcher q = QUALIFIED.matcher(value);
        while (q.find()) {
            if (name(q.group(1)).equals(left.alias())) {
                return List.of(PlanPredicate.other());
            }
        }
        if (q.replaceAll("").indexOf('"') >= 0) {
            return List.of(PlanPredicate.other());
        }
        Matcher right = COLUMN.matcher(value);
        // Un join: la stessa condizione vale per la colonna dell'altra tabella.
        return right.matches() ? List.of(left, new PlanPredicate(name(right.group(1)), name(right.group(2)), kind))
                : List.of(left);
    }

    /** Le parti di una condizione divise da {@code word} fuori da parentesi, testi e nomi tra virgolette. */
    private static List<String> split(String s, String word) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int from = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && s.startsWith(word, i)) {
                out.add(s.substring(from, i));
                from = i + word.length();
                i = from - 1;
            }
        }
        out.add(s.substring(from));
        return out;
    }

    /** Toglie le parentesi che racchiudono tutta la condizione. */
    private static String unwrap(String s) {
        String out = s;
        while (out.length() >= 2 && out.charAt(0) == '(' && closes(out) == out.length() - 1) {
            out = out.substring(1, out.length() - 1).strip();
        }
        return out;
    }

    /** Dove si chiude la parentesi aperta al primo carattere. */
    private static int closes(String s) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        return -1;
    }

    /** L'alias senza il blocco della query: {@code "C"@"SEL$1"}, o {@code C@SEL$1} nelle versioni meno recenti. */
    static String alias(String text) {
        if (text == null) {
            return "";
        }
        if (text.startsWith("\"")) {
            int end = text.indexOf('"', 1);
            return end < 0 ? "" : text.substring(1, end);
        }
        int at = text.lastIndexOf('@');
        return at < 0 ? text : text.substring(0, at);
    }

    private static String both(String access, String filter) {
        String a = text(access);
        String f = text(filter);
        // Le condizioni di un join stanno in una colonna o nell'altra: insieme valgono come se le unisse un AND.
        return a.isEmpty() ? f : f.isEmpty() || f.equals(a) ? a : "(" + a + ") AND (" + f + ")";
    }

    private static String text(String s) {
        return s == null ? "" : s.strip();
    }

    /** Un nome senza le virgolette, che in Oracle non possono farne parte. */
    private static String name(String id) {
        return id == null ? "" : id.substring(1, id.length() - 1);
    }
}
