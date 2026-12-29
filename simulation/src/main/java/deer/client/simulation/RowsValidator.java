package deer.client.simulation;

import com.fasterxml.jackson.databind.JsonNode;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Controlla le righe generate dal modello contro lo schema, prima che entrino
 * nel mondo: colonne che esistono, tipi, NOT NULL, chiavi primarie e colonne
 * uniche senza doppioni, chiavi esterne che trovano la riga riferita, nelle
 * righe nuove o nel mondo. Una risposta con anche un solo problema non entra:
 * il motore riprova una volta, poi rifiuta.
 */
final class RowsValidator {
    /** Quanti problemi si riportano al modello e all'utente, al massimo. */
    static final int MAX_PROBLEMS = 20;

    /** Le chiavi già nel mondo, per le chiavi esterne verso tabelle simulate prima. */
    @FunctionalInterface
    interface ParentKeys {
        /**
         * @return i tipi e le tuple delle colonne, o vuoto se la tabella non è nel mondo
         */
        Optional<KeySet> keys(String schema, String table, List<String> columns);
    }

    record KeySet(int[] jdbcTypes, Set<List<String>> values) {}

    /** Le righe valide di una tabella: valori nell'ordine delle colonne, pronti per il mondo. */
    record Table(TableInfo info, List<List<Object>> rows) {}

    private RowsValidator() {}

    /**
     * Valida la risposta di generazione.
     *
     * @param root l'oggetto JSON della risposta
     * @param requested le tabelle chieste, con il nome usato nella richiesta
     * @param world le chiavi del mondo
     * @param maxRows le righe massime accettate per tabella
     * @return le righe valide, per tabella, nell'ordine della richiesta
     * @throws JsonReply.Invalid con l'elenco dei problemi
     */
    static Map<String, Table> validate(JsonNode root, Map<String, TableInfo> requested, ParentKeys world,
            int maxRows) throws JsonReply.Invalid {
        Optional<String> declared = JsonReply.error(root);
        if (declared.isPresent()) {
            throw new JsonReply.Invalid(SimulationProblem.MODEL_REFUSED, declared.get());
        }
        JsonNode tables = root.get("tables");
        if (tables == null || !tables.isObject()) {
            throw new JsonReply.Invalid(SimulationProblem.NO_TABLES);
        }
        List<Explanation> problems = new ArrayList<>();
        Map<String, JsonNode> byName = new HashMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = tables.properties().iterator(); it.hasNext();) {
            Map.Entry<String, JsonNode> e = it.next();
            byName.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
        }
        Map<String, Table> out = new LinkedHashMap<>();
        for (Map.Entry<String, TableInfo> e : requested.entrySet()) {
            JsonNode rows = byName.get(e.getKey().toLowerCase(Locale.ROOT));
            if (rows == null) {
                rows = byName.get(e.getValue().table().name().toLowerCase(Locale.ROOT));
            }
            if (rows == null || !rows.isArray()) {
                problems.add(Explanation.of(SimulationProblem.NO_ROWS, e.getKey()));
                continue;
            }
            if (rows.size() > maxRows) {
                problems.add(Explanation.of(SimulationProblem.TOO_MANY_TABLE_ROWS, e.getKey(), rows.size(),
                        maxRows));
                continue;
            }
            out.put(e.getKey(), new Table(e.getValue(), rows(e.getKey(), e.getValue(), rows, problems)));
        }
        for (Table t : out.values()) {
            unique(t, problems);
            foreignKeys(t, out, world, problems);
        }
        if (!problems.isEmpty()) {
            throw new JsonReply.Invalid(problems.subList(0, Math.min(problems.size(), MAX_PROBLEMS)));
        }
        return out;
    }

    private static List<List<Object>> rows(String name, TableInfo info, JsonNode rows, List<Explanation> problems) {
        Map<String, ColumnDef> columns = new HashMap<>();
        for (ColumnDef c : info.columns()) {
            columns.put(c.name().toLowerCase(Locale.ROOT), c);
        }
        List<List<Object>> out = new ArrayList<>();
        long nextId = 1;
        int index = 0;
        for (JsonNode row : rows) {
            index++;
            if (!row.isObject()) {
                problems.add(Explanation.of(SimulationProblem.ROW_NOT_OBJECT, name, index));
                continue;
            }
            Map<String, JsonNode> given = new HashMap<>();
            for (Iterator<Map.Entry<String, JsonNode>> it = row.properties().iterator(); it.hasNext();) {
                Map.Entry<String, JsonNode> f = it.next();
                String key = f.getKey().toLowerCase(Locale.ROOT);
                if (!columns.containsKey(key)) {
                    problems.add(Explanation.of(SimulationProblem.UNKNOWN_COLUMN, name, index, f.getKey()));
                    continue;
                }
                given.put(key, f.getValue());
            }
            List<Object> values = new ArrayList<>(info.columns().size());
            for (ColumnDef c : info.columns()) {
                JsonNode v = given.get(c.name().toLowerCase(Locale.ROOT));
                Object value;
                try {
                    value = v == null || v.isNull() ? null : coerce(c, v);
                } catch (IllegalArgumentException ex) {
                    problems.add(Explanation.of(SimulationProblem.BAD_VALUE, name, index, c.name(),
                            Explanation.detail(ex)));
                    values.add(null);
                    continue;
                }
                if (value == null && c.autoIncrement() && integral(c.jdbcType())) {
                    value = nextId;
                }
                if (value == null && !c.nullable()) {
                    problems.add(Explanation.of(SimulationProblem.NULL_VALUE, name, index, c.name()));
                }
                if (value instanceof Long l && c.autoIncrement()) {
                    nextId = Math.max(nextId, l + 1);
                }
                values.add(value);
            }
            out.add(values);
        }
        return out;
    }

    /** Il valore nel tipo della colonna; fallisce con il motivo se non è compatibile. */
    static Object coerce(ColumnDef c, JsonNode v) {
        int type = c.jdbcType();
        if (integral(type)) {
            if (v.isIntegralNumber() || v.isNumber() && v.decimalValue().stripTrailingZeros().scale() <= 0) {
                return exactLong(v.decimalValue());
            }
            if (v.isTextual()) {
                try {
                    return exactLong(new BigDecimal(new BigInteger(v.asText().strip())));
                } catch (NumberFormatException e) {
                    // sotto
                }
            }
            throw rejected(SimulationProblem.NOT_INTEGER, v);
        }
        switch (type) {
            case Types.BIT, Types.BOOLEAN -> {
                if (v.isBoolean()) {
                    return v.booleanValue();
                }
                if (v.isIntegralNumber() && (v.intValue() == 0 || v.intValue() == 1)) {
                    return v.intValue() == 1;
                }
                if (v.isTextual() && Set.of("true", "false").contains(v.asText().toLowerCase(Locale.ROOT))) {
                    return Boolean.parseBoolean(v.asText());
                }
                throw rejected(SimulationProblem.NOT_BOOLEAN, v);
            }
            case Types.REAL, Types.FLOAT, Types.DOUBLE, Types.NUMERIC, Types.DECIMAL -> {
                BigDecimal d;
                if (v.isNumber()) {
                    d = v.decimalValue();
                } else if (v.isTextual()) {
                    try {
                        d = new BigDecimal(v.asText().strip());
                    } catch (NumberFormatException e) {
                        throw rejected(SimulationProblem.NOT_NUMBER, v);
                    }
                } else {
                    throw rejected(SimulationProblem.NOT_NUMBER, v);
                }
                if ((type == Types.NUMERIC || type == Types.DECIMAL) && c.scale() == 0 && c.size() > 0
                        && d.stripTrailingZeros().scale() <= 0) {
                    return exactLong(d);
                }
                return d.doubleValue();
            }
            case Types.DATE -> {
                return temporal(v, SimulationProblem.NOT_DATE, s -> LocalDate.parse(s.length() > 10
                        ? s.substring(0, 10) : s).toString());
            }
            case Types.TIME, Types.TIME_WITH_TIMEZONE -> {
                return temporal(v, SimulationProblem.NOT_TIME, RowsValidator::time);
            }
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> {
                return temporal(v, SimulationProblem.NOT_TIMESTAMP, RowsValidator::timestamp);
            }
            default -> {
                if (!v.isValueNode()) {
                    // Un oggetto o una lista per una colonna JSON o di un tipo che non si conosce: il testo JSON.
                    return v.toString();
                }
                String s = v.asText();
                boolean text = type == Types.CHAR || type == Types.VARCHAR || type == Types.NCHAR
                        || type == Types.NVARCHAR;
                if (text && c.size() > 0 && s.length() > c.size()) {
                    throw rejected(SimulationProblem.TEXT_TOO_LONG, s.length(), c.size());
                }
                return s;
            }
        }
    }

    /** L'intero come lo tiene il mondo, in 64 bit: uno più grande cambierebbe valore e segno. */
    private static long exactLong(BigDecimal d) {
        try {
            return d.longValueExact();
        } catch (ArithmeticException e) {
            throw rejected(SimulationProblem.INTEGER_TOO_LARGE, d);
        }
    }

    private static String time(String s) {
        try {
            return LocalTime.parse(s).toString();
        } catch (DateTimeParseException e) {
            return OffsetTime.parse(s).toString();
        }
    }

    private static String timestamp(String s) {
        String t = s.length() > 10 && s.charAt(10) == ' ' ? s.substring(0, 10) + "T" + s.substring(11) : s;
        try {
            return LocalDateTime.parse(t).toString();
        } catch (DateTimeParseException e) {
            try {
                return OffsetDateTime.parse(t).toString();
            } catch (DateTimeParseException e2) {
                return LocalDate.parse(t).atStartOfDay().toString();
            }
        }
    }

    private static ExplainedArgumentException rejected(SimulationProblem problem, Object... args) {
        return new ExplainedArgumentException(Explanation.of(problem, args));
    }

    private static String temporal(JsonNode v, SimulationProblem problem,
            java.util.function.UnaryOperator<String> parse) {
        if (!v.isTextual()) {
            throw rejected(problem, v);
        }
        try {
            return parse.apply(v.asText().strip());
        } catch (DateTimeParseException e) {
            throw rejected(problem, v);
        }
    }

    static boolean integral(int jdbcType) {
        return jdbcType == Types.TINYINT || jdbcType == Types.SMALLINT || jdbcType == Types.INTEGER
                || jdbcType == Types.BIGINT;
    }

    /** La forma con cui si confrontano le chiavi, conservando il testo delle colonne non numeriche. */
    static String canonical(int jdbcType, Object value) {
        if (value == null) {
            return null;
        }
        String s = value instanceof Boolean b ? (b ? "1" : "0") : value.toString();
        return switch (jdbcType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.REAL, Types.FLOAT,
                    Types.DOUBLE, Types.NUMERIC, Types.DECIMAL, Types.BIT, Types.BOOLEAN -> canonicalNumber(s);
            default -> s;
        };
    }

    private static String canonicalNumber(String s) {
        try {
            return new BigDecimal(s.strip()).stripTrailingZeros().toPlainString();
        } catch (NumberFormatException e) {
            return s;
        }
    }

    private static int[] positions(TableInfo info, List<String> columns) {
        int[] out = new int[columns.size()];
        for (int i = 0; i < columns.size(); i++) {
            out[i] = -1;
            for (int j = 0; j < info.columns().size(); j++) {
                if (info.columns().get(j).name().equalsIgnoreCase(columns.get(i))) {
                    out[i] = j;
                }
            }
        }
        return out;
    }

    static KeySet keySet(TableInfo info, List<List<Object>> rows, List<String> columns) {
        int[] positions = positions(info, columns);
        int[] types = jdbcTypes(info, positions);
        return new KeySet(types, new HashSet<>(tuples(rows, positions, types)));
    }

    private static int[] jdbcTypes(TableInfo info, int[] positions) {
        return Arrays.stream(positions).map(p -> p < 0 ? Types.NULL : info.columns().get(p).jdbcType()).toArray();
    }

    /** Le tuple delle colonne con il tipo di confronto indicato; quelle con valori nulli sono escluse. */
    private static List<List<String>> tuples(List<List<Object>> rows, int[] pos, int[] types) {
        List<List<String>> out = new ArrayList<>();
        for (List<Object> row : rows) {
            List<String> t = new ArrayList<>(pos.length);
            boolean nulls = false;
            for (int i = 0; i < pos.length; i++) {
                int p = pos[i];
                String v = p < 0 ? null : canonical(types[i], row.get(p));
                nulls |= v == null;
                t.add(v);
            }
            if (!nulls) {
                out.add(t);
            }
        }
        return out;
    }

    private static void unique(Table t, List<Explanation> problems) {
        String name = t.info().table().name();
        List<List<String>> keys = new ArrayList<>();
        if (!t.info().primaryKey().isEmpty()) {
            keys.add(t.info().primaryKey());
            int[] pos = positions(t.info(), t.info().primaryKey());
            for (List<Object> row : t.rows()) {
                for (int p : pos) {
                    if (p >= 0 && row.get(p) == null) {
                        problems.add(Explanation.of(SimulationProblem.NULL_KEY, name));
                        return;
                    }
                }
            }
        }
        for (IndexDef ix : t.info().indexes()) {
            if (ix.uniqueEverywhere() && !ix.columns().isEmpty()) {
                keys.add(ix.columns());
            }
        }
        for (List<String> cols : keys) {
            int[] pos = positions(t.info(), cols);
            Set<List<String>> seen = new HashSet<>();
            for (List<String> tuple : tuples(t.rows(), pos, jdbcTypes(t.info(), pos))) {
                if (!seen.add(tuple)) {
                    problems.add(Explanation.of(SimulationProblem.REPEATED_VALUE, name, tuple, cols));
                    break;
                }
            }
        }
    }

    private static void foreignKeys(Table t, Map<String, Table> batch, ParentKeys world, List<Explanation> problems) {
        for (ForeignKeyDef fk : t.info().foreignKeys()) {
            Optional<KeySet> parent = Optional.empty();
            for (Table other : batch.values()) {
                if (other.info().table().name().equalsIgnoreCase(fk.refTable()) && (fk.refSchema() == null
                        || fk.refSchema().isBlank() || TableKey.schemaOf(other.info()).equalsIgnoreCase(
                                fk.refSchema()))) {
                    parent = Optional.of(keySet(other.info(), other.rows(), fk.refColumns()));
                }
            }
            if (parent.isEmpty()) {
                parent = world.keys(fk.refSchema(), fk.refTable(), fk.refColumns());
            }
            if (parent.isEmpty()) {
                // La tabella riferita non è simulata (oltre il limite delle tabelle collegate): non si controlla.
                continue;
            }
            KeySet keys = parent.get();
            int[] pos = positions(t.info(), fk.columns());
            // Nel confronto della chiave esterna conta il tipo della colonna riferita.
            int[] types = pos.length == keys.jdbcTypes().length ? keys.jdbcTypes() : jdbcTypes(t.info(), pos);
            for (List<String> tuple : tuples(t.rows(), pos, types)) {
                if (!keys.values().contains(tuple)) {
                    problems.add(Explanation.of(SimulationProblem.NO_PARENT, t.info().table().name(), fk
                            .columns(), tuple, fk.refTable()));
                    break;
                }
            }
        }
    }
}
