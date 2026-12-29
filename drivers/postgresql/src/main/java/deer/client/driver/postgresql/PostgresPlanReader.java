package deer.client.driver.postgresql;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.advisor.PlanPredicate;
import deer.client.db.advisor.PlanSortKey;
import deer.client.db.advisor.PlanStep;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Legge il piano di {@code EXPLAIN (VERBOSE, FORMAT JSON)} e lo porta nella
 * forma del consigliere. Con {@code VERBOSE} il piano dice lo schema di ogni
 * tabella e scrive ogni colonna con l'alias davanti, così le condizioni si
 * leggono senza ambiguità.
 *
 * <p>Una condizione si riduce a una colonna solo quando è un confronto
 * semplice, {@code alias.colonna operatore valore}, o l'uguaglianza tra due
 * colonne di un join. Funzioni, {@code OR}, sottoquery e tutto il resto
 * restano «altro»: per quelle non si propone un indice.
 */
final class PostgresPlanReader {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ID = "\"(?:[^\"]|\"\")+\"|[A-Za-z_][\\w$]*";
    /** Una colonna, magari tra parentesi e con un cast: {@code (o.stato)::text}. */
    private static final String OPERAND = "\\(?(?:(" + ID + ")\\.)?(" + ID + ")\\)?"
            + "(?:::[A-Za-z_][\\w ]*?(?:\\(\\d+(?:,\\d+)?\\))?(?:\\[\\])?)?";
    private static final Pattern COMPARISON = Pattern.compile("^" + OPERAND
            + "\\s*(=|<=|>=|<(?!>)|>)\\s*(?!ANY \\(\\(|ALL )(.+)$", Pattern.DOTALL);
    private static final Pattern COLUMN = Pattern.compile("^" + OPERAND + "$");
    private static final Pattern SORT_KEY = Pattern.compile("^(?:(" + ID + ")\\.)?(" + ID + ")( DESC)?$");

    private PostgresPlanReader() {}

    /**
     * Il piano dal testo JSON di {@code EXPLAIN}.
     *
     * @throws SQLException se il testo non è un piano
     */
    static PlanStep read(String json) throws SQLException {
        try {
            JsonNode root = JSON.readTree(json);
            JsonNode plan = root.isArray() && !root.isEmpty() ? root.get(0).get("Plan") : null;
            if (plan == null) {
                throw new ExplainedSQLException(Explanation.of(PgProblem.NO_PLAN));
            }
            return step(plan, -1);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new ExplainedSQLException(Explanation.of(PgProblem.UNREADABLE_PLAN, e.getOriginalMessage()), e);
        }
    }

    private static PlanStep step(JsonNode n, double gatheredRows) {
        String type = text(n, "Node Type");
        double loops = n.path("Actual Loops").asDouble(1);
        double actualRows = n.path("Actual Rows").asDouble(-1);
        if (gatheredRows >= 0 && loops > 1 && n.path("Parallel Aware").asBoolean()) {
            // Il passo riporta una media arrotondata per processo. Gather conta tutte le righe che riceve.
            actualRows = gatheredRows / loops;
        }
        double rowsForChild = ("Gather".equals(type) || "Gather Merge".equals(type))
                && loops == 1 && text(n, "Filter").isEmpty() ? actualRows : -1;
        List<PlanStep> children = new ArrayList<>();
        for (JsonNode c : n.path("Plans")) {
            // Il conteggio viene solo dal ramo principale, non dai sottopiani.
            children.add(step(c, "Outer".equals(text(c, "Parent Relationship")) ? rowsForChild : -1));
        }
        String table = text(n, "Relation Name");
        PlanStep.Kind kind = switch (type) {
            case "Seq Scan" -> PlanStep.Kind.FULL_SCAN;
            case "Index Scan", "Index Only Scan", "Bitmap Heap Scan" -> PlanStep.Kind.INDEX_SCAN;
            case "Sort", "Incremental Sort" -> PlanStep.Kind.SORT;
            case "Nested Loop" -> PlanStep.Kind.NESTED_LOOP;
            case "Hash Join", "Merge Join" -> PlanStep.Kind.OTHER_JOIN;
            default -> PlanStep.Kind.OTHER;
        };
        String joinText = first(n, "Join Filter", "Hash Cond", "Merge Cond");
        List<PlanSortKey> keys = new ArrayList<>();
        for (JsonNode k : n.path("Sort Key")) {
            keys.add(sortKey(k.asText()));
        }
        boolean disk = "Disk".equals(text(n, "Sort Space Type"));
        long kilobytes = n.path("Sort Space Used").asLong(-1);
        for (JsonNode w : n.path("Workers")) {
            // In un piano parallelo l'ordinamento lo fanno i processi di lavoro, ciascuno col suo spazio.
            if ("Disk".equals(text(w, "Sort Space Type"))) {
                disk = true;
                kilobytes = Math.max(kilobytes, 0) + w.path("Sort Space Used").asLong(0);
            }
        }
        String filter = text(n, "Filter");
        return new PlanStep(kind, type, text(n, "Schema"), table, text(n, "Alias"), text(n, "Index Name"), filter,
                predicates(filter), joinText, predicates(joinText), keys, n.path("Total Cost").asDouble(-1),
                n.path("Plan Rows").asDouble(-1), actualRows, loops, n.path("Rows Removed by Filter").asDouble(-1),
                n.has("Actual Total Time") ? n.path("Actual Total Time").asDouble() * loops : -1,
                disk, kilobytes, children);
    }

    /** Le condizioni di un filtro o di un join: i confronti uniti da {@code AND}. */
    static List<PlanPredicate> predicates(String condition) {
        List<PlanPredicate> out = new ArrayList<>();
        if (condition == null || condition.isBlank()) {
            return out;
        }
        for (String part : conjuncts(unwrap(condition.strip()))) {
            String p = unwrap(part.strip());
            Matcher m = COMPARISON.matcher(p);
            if (!m.matches() || topLevel(p, " OR ") >= 0 || topLevel(p, " AND ") >= 0) {
                out.add(PlanPredicate.other());
                continue;
            }
            PlanPredicate.Kind kind = m.group(3).equals("=") ? PlanPredicate.Kind.EQUALITY
                    : PlanPredicate.Kind.RANGE;
            out.add(new PlanPredicate(name(m.group(1)), name(m.group(2)), kind));
            Matcher right = COLUMN.matcher(m.group(4).strip());
            if (right.matches() && right.group(1) != null) {
                // Un join: la stessa condizione vale per la colonna dell'altra tabella.
                out.add(new PlanPredicate(name(right.group(1)), name(right.group(2)), kind));
            }
        }
        return out;
    }

    /** Una chiave di ordinamento; un'espressione, o un ordine dei {@code NULL} non predefinito, resta senza colonna. */
    static PlanSortKey sortKey(String text) {
        Matcher m = SORT_KEY.matcher(text.strip());
        if (!m.matches()) {
            return new PlanSortKey("", "", text.contains(" DESC"));
        }
        return new PlanSortKey(name(m.group(1)), name(m.group(2)), m.group(3) != null);
    }

    /** Le parti di una condizione unite da {@code AND} al primo livello; la condizione intera se c'è un {@code OR}. */
    private static List<String> conjuncts(String condition) {
        if (topLevel(condition, " OR ") >= 0) {
            return List.of(condition);
        }
        List<String> out = new ArrayList<>();
        String rest = condition;
        for (int at = topLevel(rest, " AND "); at >= 0; at = topLevel(rest, " AND ")) {
            out.add(rest.substring(0, at));
            rest = rest.substring(at + 5);
        }
        out.add(rest);
        return out;
    }

    /** La posizione di {@code word} fuori da parentesi e da testi tra apici, o -1. */
    private static int topLevel(String s, String word) {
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
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && s.startsWith(word, i)) {
                return i;
            }
        }
        return -1;
    }

    /** Toglie le parentesi che racchiudono tutta la condizione. */
    private static String unwrap(String s) {
        while (s.length() >= 2 && s.charAt(0) == '(' && closes(s) == s.length() - 1) {
            s = s.substring(1, s.length() - 1).strip();
        }
        return s;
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

    /** Un identificatore senza le virgolette. */
    private static String name(String id) {
        if (id == null) {
            return "";
        }
        return id.startsWith("\"") ? id.substring(1, id.length() - 1).replace("\"\"", "\"") : id;
    }

    private static String first(JsonNode n, String... fields) {
        for (String f : fields) {
            String v = text(n, f);
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? "" : v.asText();
    }
}
