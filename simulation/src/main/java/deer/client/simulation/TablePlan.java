package deer.client.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Le righe di una tabella divise tra il motore e il modello, per un
 * modello piccolo che non sa tenere insieme chiavi e riferimenti: il motore
 * assegna chiavi intere o UUID e chiavi esterne, il modello inventa le altre
 * colonne con una risposta vincolata da uno schema JSON. Il risultato passa
 * comunque da {@link RowsValidator}, come ogni risposta.
 */
final class TablePlan {
    /** Le colonne inventate al massimo: oltre, quelle che lo accettano restano nulle. */
    static final int MAX_COLUMNS = 40;
    /** I token stimati di una risposta, al massimo: una tabella larga riceve meno righe. */
    static final int MAX_TOKENS = 2_400;
    /** I caratteri di un testo inventato, al massimo. */
    static final int MAX_TEXT = 60;
    private static final int MAX_INTEGER = 1_000_000;
    private static final String DATE = "20[0-2][0-9]-(0[1-9]|1[0-2])-(0[1-9]|1[0-9]|2[0-8])";
    private static final String TIME = "([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Le righe già nel mondo della tabella che una chiave esterna riferisce. */
    @FunctionalInterface
    interface Parents {
        /** @return i valori delle colonne riferite, riga per riga, o vuoto se la tabella non è nel mondo */
        Optional<List<List<Object>>> of(ForeignKeyDef key);
    }

    private record Link(ForeignKeyDef key, List<List<Object>> parents, boolean unique) {}

    private final String label;
    private final TableInfo info;
    private final List<Map<String, Object>> assigned;
    private final List<ColumnDef> invented;

    private TablePlan(String label, TableInfo info, List<Map<String, Object>> assigned, List<ColumnDef> invented) {
        this.label = label;
        this.info = info;
        this.assigned = assigned;
        this.invented = invented;
    }

    /** Quante righe avrà la tabella: anche meno di quelle chieste, se è larga o se le chiavi non bastano. */
    int rows() {
        return assigned.size();
    }

    /** Le colonne che inventa il modello. */
    List<ColumnDef> invented() {
        return invented;
    }

    /** Vero se c'è qualcosa da chiedere al modello. */
    boolean needsModel() {
        return !assigned.isEmpty() && !invented.isEmpty();
    }

    /**
     * Prepara le righe di una tabella.
     *
     * @param label il nome della tabella nella richiesta
     * @param table la tabella come la descrive il catalogo
     * @param wanted le righe chieste dall'utente
     * @param seed il seme, per gli UUID
     * @param parents le righe delle tabelle riferite
     */
    static TablePlan of(String label, TableInfo table, int wanted, long seed, Parents parents) {
        TableInfo info = keyNotNull(table);
        Map<String, ColumnDef> columns = new LinkedHashMap<>();
        info.columns().forEach(c -> columns.put(lower(c.name()), c));
        List<List<String>> unique = uniqueSets(info);
        Set<String> taken = new LinkedHashSet<>();
        Set<String> empty = new LinkedHashSet<>();
        Set<String> loose = new LinkedHashSet<>();
        List<Link> links = new ArrayList<>();
        List<ForeignKeyDef> self = new ArrayList<>();
        boolean noRows = false;
        Set<String> foreign = new HashSet<>();
        info.foreignKeys().forEach(fk -> foreign.addAll(lower(fk.columns())));
        // Gli insiemi unici che nessun numero progressivo può distinguere: li distinguono i padri.
        List<List<String>> byParents = unique.stream().filter(u -> u.stream().noneMatch(c -> !foreign.contains(c)
                && countable(columns.get(c)))).toList();
        for (ForeignKeyDef fk : info.foreignKeys()) {
            List<String> cols = lower(fk.columns());
            if (cols.isEmpty() || cols.size() != fk.refColumns().size() || !columns.keySet().containsAll(cols)) {
                continue;
            }
            if (toItself(info, fk)) {
                self.add(fk);
                continue;
            }
            Optional<List<List<Object>>> rows = parents.of(fk);
            if (rows.isEmpty()) {
                // La tabella riferita non è (ancora) nel mondo: le sue chiavi intere saranno 1, 2, 3…
                if (cols.size() == 1 && RowsValidator.integral(columns.get(cols.getFirst()).jdbcType())) {
                    loose.addAll(cols);
                }
                continue;
            }
            List<List<Object>> usable = rows.get().stream().filter(r -> r.stream().allMatch(Objects::nonNull)).toList();
            if (usable.isEmpty()) {
                List<String> nullable = cols.stream().filter(c -> columns.get(c).nullable()).toList();
                noRows |= nullable.isEmpty();
                empty.addAll(nullable);
                continue;
            }
            links.add(new Link(fk, usable, byParents.stream().anyMatch(u -> u.stream()
                    .anyMatch(cols::contains))));
            taken.addAll(cols);
        }
        empty.removeAll(taken);
        loose.removeAll(taken);
        loose.removeAll(empty);
        taken.addAll(empty);
        taken.addAll(loose);
        Set<String> counters = counters(columns, unique, taken);
        taken.addAll(counters);
        List<ForeignKeyDef> trees = new ArrayList<>();
        for (ForeignKeyDef fk : self) {
            List<String> cols = lower(fk.columns());
            if (cols.stream().noneMatch(taken::contains) && taken.containsAll(lower(fk.refColumns()))) {
                trees.add(fk);
                taken.addAll(cols);
                continue;
            }
            for (String c : cols) {
                if (columns.get(c).nullable() && taken.add(c)) {
                    empty.add(c);
                }
            }
        }
        List<ColumnDef> invented = invented(info, taken);
        int limit = noRows ? 0 : invented.isEmpty() ? wanted : Math.min(wanted, Math.max(1, MAX_TOKENS
                / invented.stream().mapToInt(c -> 12 + c.name().length() / 3).sum()));

        List<Map<String, Object>> rows = new ArrayList<>();
        List<Set<List<String>>> seen = new ArrayList<>();
        unique.forEach(u -> seen.add(new HashSet<>()));
        for (int i = 0; rows.size() < limit && i < limit * 50; i++) {
            int number = rows.size() + 1;
            Map<String, Object> row = new LinkedHashMap<>();
            empty.forEach(c -> row.put(c, null));
            for (String c : loose) {
                row.put(c, (long) number);
            }
            for (String c : counters) {
                row.put(c, uuid(columns.get(c)) ? UUID.nameUUIDFromBytes((label + "." + c + "#" + seed + "#"
                        + number).getBytes(StandardCharsets.UTF_8)).toString() : (Object) (long) number);
            }
            if (!link(row, links, i, columns)) {
                continue;
            }
            for (ForeignKeyDef fk : trees) {
                tree(row, rows, fk, columns);
            }
            if (fresh(row, unique, seen, columns)) {
                rows.add(row);
            }
        }
        return new TablePlan(label, info, List.copyOf(rows), invented);
    }

    /**
     * La tabella con le colonne della chiave primaria NOT NULL. SQLite dà per
     * annullabile {@code TEXT PRIMARY KEY}, ma una chiave nulla
     * {@link RowsValidator} la rifiuta: al modello non si lascia scriverla.
     */
    private static TableInfo keyNotNull(TableInfo t) {
        List<String> key = lower(t.primaryKey());
        List<ColumnDef> columns = t.columns().stream().map(c -> !c.nullable() || !key.contains(lower(c.name())) ? c
                : new ColumnDef(c.name(), c.typeName(), c.jdbcType(), c.size(), c.scale(), false, c.defaultValue(),
                        c.autoIncrement(), c.comment(), c.ordinal(), c.generated(), c.generation())).toList();
        return new TableInfo(t.table(), columns, t.primaryKey(), t.foreignKeys(), t.indexes(), t.comment(),
                t.binaryTextOrder(), t.primaryKeyName());
    }

    /** Le colonne uniche insieme: la chiave primaria e gli indici unici, in minuscolo. */
    private static List<List<String>> uniqueSets(TableInfo info) {
        List<List<String>> out = new ArrayList<>();
        if (!info.primaryKey().isEmpty()) {
            out.add(lower(info.primaryKey()));
        }
        for (IndexDef ix : info.indexes()) {
            if (ix.uniqueEverywhere() && !ix.columns().isEmpty() && !out.contains(lower(ix.columns()))) {
                out.add(lower(ix.columns()));
            }
        }
        return out;
    }

    /** Le colonne numerate 1, 2, 3… (o con un UUID diverso per riga): una per ogni insieme unico che ne ha. */
    private static Set<String> counters(Map<String, ColumnDef> columns, List<List<String>> unique,
            Set<String> taken) {
        Set<String> out = new LinkedHashSet<>();
        columns.forEach((name, c) -> {
            if (c.autoIncrement() && !taken.contains(name) && RowsValidator.integral(c.jdbcType())) {
                out.add(name);
            }
        });
        for (List<String> set : unique) {
            if (set.stream().anyMatch(out::contains)) {
                continue;
            }
            set.stream().filter(n -> !taken.contains(n) && countable(columns.get(n))).findFirst().ifPresent(out::add);
        }
        return out;
    }

    /** Le colonne per il modello: quelle NOT NULL, poi le altre fino a {@link #MAX_COLUMNS}, nell'ordine della tabella. */
    private static List<ColumnDef> invented(TableInfo info, Set<String> taken) {
        List<ColumnDef> free = info.columns().stream().filter(c -> !taken.contains(lower(c.name()))).toList();
        long room = MAX_COLUMNS - free.stream().filter(c -> !c.nullable()).count();
        List<ColumnDef> out = new ArrayList<>();
        for (ColumnDef c : free) {
            if (!c.nullable() || room-- > 0) {
                out.add(c);
            }
        }
        return List.copyOf(out);
    }

    /**
     * Sceglie la riga riferita da ogni chiave esterna. Quelle dentro una
     * chiave unica prendono combinazioni sempre diverse; le altre si ripetono
     * in modo irregolare, così un padre ha più figli e un altro nessuno.
     */
    private static boolean link(Map<String, Object> row, List<Link> links, int i, Map<String, ColumnDef> columns) {
        long rest = i;
        int first = -1;
        for (Link l : links) {
            int size = l.parents().size();
            int at;
            if (l.unique()) {
                int digit = (int) (rest % size);
                rest /= size;
                at = first < 0 ? digit : (digit + first) % size;
                first = first < 0 ? digit : first;
            } else {
                at = (int) ((long) i * (i + 1) / 2 % size);
            }
            if (!choose(row, l, at, columns)) {
                return false;
            }
        }
        return true;
    }

    /** Mette nella riga le chiavi del padre {@code at}, o del primo dopo di lui che va d'accordo con ciò che c'è. */
    private static boolean choose(Map<String, Object> row, Link l, int at, Map<String, ColumnDef> columns) {
        List<String> cols = lower(l.key().columns());
        for (int k = 0; k < l.parents().size(); k++) {
            List<Object> parent = l.parents().get((at + k) % l.parents().size());
            boolean agrees = true;
            for (int c = 0; c < cols.size(); c++) {
                String col = cols.get(c);
                Object there = row.get(col);
                int type = columns.get(col).jdbcType();
                agrees &= there == null || RowsValidator.canonical(type, there)
                        .equals(RowsValidator.canonical(type, parent.get(c)));
            }
            if (agrees) {
                for (int c = 0; c < cols.size(); c++) {
                    row.putIfAbsent(cols.get(c), parent.get(c));
                }
                return true;
            }
        }
        List<String> open = cols.stream().filter(c -> row.get(c) == null).toList();
        if (open.stream().noneMatch(c -> columns.get(c).nullable())) {
            return false;
        }
        open.forEach(c -> row.put(c, null));
        return true;
    }

    /** Una chiave esterna verso la stessa tabella: un albero, con la prima riga come radice. */
    private static void tree(Map<String, Object> row, List<Map<String, Object>> rows, ForeignKeyDef fk,
            Map<String, ColumnDef> columns) {
        List<String> cols = lower(fk.columns());
        List<String> refs = lower(fk.refColumns());
        int number = rows.size() + 1;
        boolean root = number == 1;
        boolean nullable = cols.stream().allMatch(c -> columns.get(c).nullable());
        Map<String, Object> parent = root ? row : rows.get(number / 2 - 1);
        for (int c = 0; c < cols.size(); c++) {
            row.put(cols.get(c), root && nullable ? null : parent.get(refs.get(c)));
        }
    }

    /** Vero se la riga non ripete un insieme unico già assegnato per intero; in quel caso lo segna. */
    private static boolean fresh(Map<String, Object> row, List<List<String>> unique, List<Set<List<String>>> seen,
            Map<String, ColumnDef> columns) {
        List<List<String>> tuples = new ArrayList<>();
        for (int u = 0; u < unique.size(); u++) {
            List<String> tuple = null;
            if (unique.get(u).stream().allMatch(c -> row.get(c) != null)) {
                tuple = unique.get(u).stream().map(c -> RowsValidator.canonical(columns.get(c).jdbcType(),
                        row.get(c))).toList();
                if (seen.get(u).contains(tuple)) {
                    return false;
                }
            }
            tuples.add(tuple);
        }
        for (int u = 0; u < tuples.size(); u++) {
            if (tuples.get(u) != null) {
                seen.get(u).add(tuples.get(u));
            }
        }
        return true;
    }

    /** Lo schema JSON della risposta: tante righe quante servono, ogni colonna con il suo tipo. */
    String schema() {
        ObjectNode row = JSON.createObjectNode().put("type", "object");
        ObjectNode fields = row.putObject("properties");
        ArrayNode required = row.putArray("required");
        for (ColumnDef c : invented) {
            ObjectNode type = type(c);
            if (c.nullable()) {
                ObjectNode either = JSON.createObjectNode();
                either.putArray("anyOf").add(type).addObject().put("type", "null");
                type = either;
            }
            fields.set(c.name(), type);
            required.add(c.name());
        }
        ObjectNode root = JSON.createObjectNode().put("type", "object");
        root.putObject("properties").putObject("rows").put("type", "array").put("minItems", rows())
                .put("maxItems", rows()).set("items", row);
        root.putArray("required").add("rows");
        return root.toString();
    }

    private static ObjectNode type(ColumnDef c) {
        ObjectNode n = JSON.createObjectNode();
        if (RowsValidator.integral(c.jdbcType())) {
            int max = switch (c.jdbcType()) {
                case Types.TINYINT -> 100;
                case Types.SMALLINT -> 30_000;
                default -> MAX_INTEGER;
            };
            return n.put("type", "integer").put("minimum", 0).put("maximum", max);
        }
        if (uuid(c)) {
            return n.put("type", "string").put("format", "uuid");
        }
        return switch (c.jdbcType()) {
            case Types.BIT, Types.BOOLEAN -> n.put("type", "boolean");
            // Numeri con poche cifre: senza limite il vincolo accetta anche numeri lunghissimi.
            case Types.NUMERIC, Types.DECIMAL -> wholeNumber(c) ? n.put("type", "integer").put("minimum", 0)
                    .put("maximum", c.size() < 6 ? (int) Math.pow(10, c.size()) - 1 : MAX_INTEGER)
                    : n.put("type", "number");
            case Types.REAL, Types.FLOAT, Types.DOUBLE -> n.put("type", "number");
            case Types.DATE -> n.put("type", "string").put("pattern", "^" + DATE + "$");
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> n.put("type", "string").put("pattern", "^" + TIME + "$");
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> n.put("type", "string").put("pattern",
                    "^" + DATE + "T" + TIME + "$");
            default -> n.put("type", "string").put("minLength", 1).put("maxLength", maxText(c));
        };
    }

    private static int maxText(ColumnDef c) {
        return SimulationPrompt.textual(c) && c.size() > 0 ? Math.min(c.size(), MAX_TEXT) : MAX_TEXT;
    }

    /**
     * Unisce la risposta del modello alle chiavi assegnate, nella forma che
     * {@link RowsValidator} controlla. Un testo che ripete un valore unico
     * riceve un numero in coda.
     *
     * @param reply la risposta, o {@code null} se al modello non c'era niente da chiedere
     */
    JsonNode merge(JsonNode reply) throws JsonReply.Invalid {
        JsonNode given = reply == null ? null : reply.get("rows");
        if (needsModel() && (given == null || !given.isArray() || given.isEmpty())) {
            throw new JsonReply.Invalid(SimulationProblem.NO_ROWS, label);
        }
        int count = needsModel() ? Math.min(given.size(), rows()) : rows();
        List<ObjectNode> merged = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ObjectNode row = JSON.createObjectNode();
            if (needsModel()) {
                if (!(given.get(i) instanceof ObjectNode values)) {
                    throw new JsonReply.Invalid(SimulationProblem.ROW_NOT_OBJECT, label, i + 1);
                }
                values.properties().forEach(f -> {
                    if (!assigned.getFirst().containsKey(lower(f.getKey()))) {
                        row.set(f.getKey(), f.getValue());
                    }
                });
            }
            assigned.get(i).forEach((name, value) -> row.set(name, JSON.valueToTree(value)));
            merged.add(row);
        }
        Map<String, ColumnDef> columns = new LinkedHashMap<>();
        info.columns().forEach(c -> columns.put(lower(c.name()), c));
        uniqueSets(info).forEach(set -> distinct(merged, set, columns));
        ObjectNode root = JSON.createObjectNode();
        ArrayNode rows = root.putObject("tables").putArray(label);
        merged.forEach(rows::add);
        return root;
    }

    private void distinct(List<ObjectNode> rows, List<String> set, Map<String, ColumnDef> columns) {
        Optional<ColumnDef> text = invented.stream().filter(c -> set.contains(lower(c.name()))
                && SimulationPrompt.textual(c)).reduce((a, b) -> b);
        if (text.isEmpty()) {
            return;
        }
        String column = text.get().name();
        Set<List<String>> seen = new HashSet<>();
        for (ObjectNode row : rows) {
            JsonNode value = row.get(column);
            if (value == null || !value.isTextual()) {
                continue;
            }
            for (int n = 2; !seen.add(tuple(row, set, columns)) && n <= rows.size() + 1; n++) {
                row.put(column, numbered(value.asText(), n, text.get().size()));
            }
        }
    }

    private static List<String> tuple(ObjectNode row, List<String> set, Map<String, ColumnDef> columns) {
        List<String> out = new ArrayList<>();
        row.properties().forEach(f -> {
            String name = lower(f.getKey());
            ColumnDef column = columns.get(name);
            if (column != null && set.contains(name)) {
                out.add(name + "=" + RowsValidator.canonical(column.jdbcType(), f.getValue().asText()));
            }
        });
        out.sort(null);
        return out;
    }

    /** Il testo con un numero in coda, prima della chiocciola in un indirizzo, senza passare la lunghezza. */
    static String numbered(String text, int n, int max) {
        int at = text.indexOf('@');
        String head = at > 0 ? text.substring(0, at) : text;
        String tail = (at > 0 ? "" : " ") + n + (at > 0 ? text.substring(at) : "");
        int room = max <= 0 ? head.length() : Math.min(head.length(), max - tail.length());
        if (room > 0) {
            return head.substring(0, room) + tail;
        }
        String number = Integer.toString(n);
        int left = Math.clamp((long) max - number.length(), 0, text.length());
        return text.substring(0, left) + number;
    }

    private static boolean toItself(TableInfo info, ForeignKeyDef fk) {
        return fk.refTable().equalsIgnoreCase(info.table().name()) && (fk.refSchema() == null
                || fk.refSchema().isBlank() || fk.refSchema().equalsIgnoreCase(TableKey.schemaOf(info)));
    }

    /** Vero se la colonna c'è e si può numerare; un indice può avere anche espressioni. */
    private static boolean countable(ColumnDef c) {
        return c != null && (uuid(c) || wholeNumber(c));
    }

    private static boolean uuid(ColumnDef c) {
        return c.typeName().equalsIgnoreCase("uuid") || c.typeName().equalsIgnoreCase("uniqueidentifier");
    }

    /** Vero per gli interi, anche per quelli che il motore chiama NUMBER(10) o NUMERIC(10, 0). */
    private static boolean wholeNumber(ColumnDef c) {
        return RowsValidator.integral(c.jdbcType()) || (c.jdbcType() == Types.NUMERIC || c.jdbcType()
                == Types.DECIMAL) && c.scale() == 0 && c.size() > 0;
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static List<String> lower(List<String> names) {
        return names.stream().map(TablePlan::lower).toList();
    }
}
