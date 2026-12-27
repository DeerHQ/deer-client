package deer.client.simulation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Il contratto con il modello, versionato: che cosa si chiede e in che forma
 * deve tornare la risposta. Nella richiesta ci sono solo lo schema, le chiavi
 * già inventate e, per le risposte a una query, le righe già simulate: mai un
 * dato del database vero.
 *
 * <p>Due richieste:
 * <ul>
 *   <li><b>genera</b>: righe per alcune tabelle. Risposta
 *       {@code {"version": "...", "tables": {"schema.tabella": [{"colonna": valore, ...}, ...]}}};</li>
 *   <li><b>rispondi</b>: il risultato di una query che il mondo locale non sa eseguire.
 *       Risposta {@code {"version": "...", "columns": [...], "rows": [[...], ...]}}.</li>
 * </ul>
 * Per entrambe, se la richiesta non si può soddisfare: {@code {"version": "...", "error": "testo"}}.
 */
public final class SimulationPrompt {
    /** La versione del contratto: cambia con la forma delle richieste o delle risposte. */
    public static final String VERSION = "deer-sim/1";
    private static final ObjectMapper JSON = new ObjectMapper();

    private SimulationPrompt() {}

    /**
     * Istruzioni e richiesta.
     *
     * @param system le istruzioni
     * @param user la richiesta
     * @param schema lo schema JSON della risposta, o {@code null} se il modello non ne riceve uno
     */
    public record Request(String system, String user, String schema) {
        /** Una richiesta senza schema della risposta. */
        public Request(String system, String user) {
            this(system, user, null);
        }
    }

    /** La versione del contratto per una tabella sola, con le chiavi assegnate dal motore. */
    public static final String TABLE_VERSION = "deer-sim-table/1";
    /** Quanto è lungo al massimo un commento nella richiesta per una tabella sola: il contesto è piccolo. */
    private static final int MAX_COMMENT = 120;

    private static final String SYSTEM_TABLE = """
            You invent fictitious but plausible rows for ONE database table, for a SQL client's simulation mode.
            Do not write SQL. Contract %s. Answer with ONE JSON object and nothing else:
            {"rows": [{"<column>": <value>, ...}, ...]}
            Rules:
            - Exactly "rows" rows, each with every column listed in "columns" and no other column.
            - Values match the column type and fit the meaning of the table and column names.
            - Every row is different; invented people, places and companies.
            - Dates are YYYY-MM-DD, timestamps YYYY-MM-DDTHH:MM:SS, times HH:MM:SS.
            - Keys are filled in elsewhere: "key_columns" is only context.
            - Use "seed" to vary the values.
            """;

    private static final String SYSTEM_GENERATE = """
            You generate fictitious but coherent rows for database tables, for a SQL client's simulation mode.
            Contract %s. Answer with ONE JSON object and nothing else, no prose, no code fences:
            {"version": "%s", "tables": {"<table as named in the request>": [{"<column>": <value>, ...}, ...]}}
            Rules:
            - Use exactly the column names given; every NOT NULL column has a value.
            - Values match the column type: integers for integer types, numbers for decimals, true/false for
              booleans, ISO 8601 strings for dates and times (YYYY-MM-DD, YYYY-MM-DDTHH:MM:SS), strings within
              the declared length for text.
            - Primary keys and unique columns are unique within each table.
            - A foreign key value must exist among the rows you generate for the referenced table, or among the
              existing keys listed in the request.
            - Plausible values for the column names and comments; invented people, places and companies.
            - Use the seed in the request to vary values deterministically.
            If you cannot do it, answer {"version": "%s", "error": "<reason>"}.
            """;

    private static final String SYSTEM_ANSWER = """
            You answer a SQL query for a SQL client's simulation mode, as the database would, using ONLY the
            simulated rows given in the request. Contract %s. Answer with ONE JSON object and nothing else:
            {"version": "%s", "columns": ["<result column>", ...], "rows": [[<value>, ...], ...]}
            Columns are the query's result columns, in order, named as the database would name them. Every row
            has one value per column. Counts, sums and joins must agree with the given rows.
            If the query is invalid for the dialect or names unknown tables or columns, answer
            {"version": "%s", "error": "<the error message the database would give>"}.
            """;

    /**
     * La richiesta di righe per alcune tabelle.
     *
     * @param tables le tabelle da riempire, con il nome che il modello deve usare nella risposta
     * @param existingKeys per le tabelle già nel mondo e riferite da una chiave esterna: le chiavi esistenti
     * @param settings righe per tabella e seme
     * @param problems gli errori della risposta precedente, per la seconda prova; vuoti alla prima
     */
    public static Request generate(Map<String, TableInfo> tables, Map<String, List<List<Object>>> existingKeys,
            SimulationSettings settings, List<String> problems) {
        ObjectNode root = JSON.createObjectNode();
        root.put("rows_per_table", settings.rowsPerTable());
        root.put("seed", settings.seed());
        ObjectNode t = root.putObject("tables");
        tables.forEach((name, info) -> t.set(name, describe(info)));
        if (!existingKeys.isEmpty()) {
            ObjectNode keys = root.putObject("existing_keys");
            existingKeys.forEach((name, rows) -> keys.set(name, JSON.valueToTree(rows)));
        }
        return new Request(SYSTEM_GENERATE.formatted(VERSION, VERSION, VERSION), json(root) + rejected(problems));
    }

    /**
     * La richiesta di righe per una tabella sola, per un modello con poco contesto.
     *
     * @param name il nome della tabella
     * @param info la tabella
     * @param invented le colonne da inventare; le altre le riempie il motore
     * @param rows quante righe
     * @param seed il seme
     * @param schema lo schema JSON della risposta
     * @param problems gli errori della risposta precedente; vuoti alla prima
     */
    static Request table(String name, TableInfo info, List<ColumnDef> invented, int rows, long seed, String schema,
            List<String> problems) {
        ObjectNode root = JSON.createObjectNode();
        root.put("table", name);
        if (!info.comment().isBlank()) {
            root.put("comment", shortened(info.comment()));
        }
        root.put("rows", rows);
        root.put("seed", seed);
        ArrayNode cols = root.putArray("columns");
        for (ColumnDef c : invented) {
            ObjectNode col = cols.addObject().put("name", c.name()).put("type", type(c));
            if (c.nullable()) {
                col.put("nullable", true);
            }
            if (!c.comment().isBlank()) {
                col.put("comment", shortened(c.comment()));
            }
        }
        ArrayNode keys = root.putArray("key_columns");
        // Per nome: il piano può aver reso NOT NULL una colonna della chiave.
        List<String> asked = invented.stream().map(ColumnDef::name).toList();
        info.columns().stream().map(ColumnDef::name).filter(c -> !asked.contains(c)).limit(40).forEach(keys::add);
        return new Request(SYSTEM_TABLE.formatted(TABLE_VERSION), root + rejected(problems), schema);
    }

    private static String shortened(String comment) {
        return comment.length() <= MAX_COMMENT ? comment : comment.substring(0, MAX_COMMENT);
    }

    /**
     * Lo schema JSON della risposta a una query: le colonne, se si conoscono, e righe di valori semplici.
     *
     * @param columns le colonne della SELECT, o vuoto se non si ricavano dal testo
     */
    static String answerSchema(Optional<List<String>> columns) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode choices = root.putArray("anyOf");
        ObjectNode result = choices.addObject().put("type", "object");
        ObjectNode fields = result.putObject("properties");
        ObjectNode row = JSON.createObjectNode().put("type", "array").put("minItems", 1);
        if (columns.isPresent()) {
            fields.putObject("columns").set("const", JSON.valueToTree(columns.get()));
            row.put("minItems", columns.get().size()).put("maxItems", columns.get().size());
        } else {
            fields.putObject("columns").put("type", "array").put("minItems", 1).putObject("items")
                    .put("type", "string");
        }
        ArrayNode value = row.putObject("items").putArray("anyOf");
        for (String t : List.of("string", "number", "boolean", "null")) {
            value.addObject().put("type", t);
        }
        fields.putObject("rows").put("type", "array").put("maxItems", COMPACT_ANSWER_ROWS).set("items", row);
        result.putArray("required").add("columns").add("rows");
        ObjectNode error = choices.addObject().put("type", "object");
        error.putObject("properties").putObject("error").put("type", "string").put("maxLength", 300);
        error.putArray("required").add("error");
        return root.toString();
    }

    /** Le righe al massimo nella risposta a una query di un modello con poco contesto. */
    static final int COMPACT_ANSWER_ROWS = 100;

    /** La richiesta di {@link #answer(String, String, Map, List)} con lo schema della risposta e senza spazi. */
    static Request answer(String dialect, String sql, Map<String, WorldTableRows> world, List<String> problems,
            String schema) {
        return new Request(SYSTEM_ANSWER.formatted(VERSION, VERSION, VERSION), question(dialect, sql, world)
                + rejected(problems), schema);
    }

    /**
     * La richiesta di rispondere a una query con le righe simulate.
     *
     * @param dialect il dialetto della query
     * @param sql la query
     * @param world le righe simulate delle tabelle che la query nomina, per nome
     * @param problems gli errori della risposta precedente; vuoti alla prima
     */
    public static Request answer(String dialect, String sql, Map<String, WorldTableRows> world,
            List<String> problems) {
        return new Request(SYSTEM_ANSWER.formatted(VERSION, VERSION, VERSION), json(question(dialect, sql, world))
                + rejected(problems));
    }

    private static ObjectNode question(String dialect, String sql, Map<String, WorldTableRows> world) {
        ObjectNode root = JSON.createObjectNode();
        root.put("dialect", dialect);
        root.put("query", sql);
        ObjectNode t = root.putObject("tables");
        world.forEach((name, rows) -> {
            ObjectNode n = t.putObject(name);
            n.set("columns", JSON.valueToTree(rows.columns()));
            n.set("rows", JSON.valueToTree(rows.rows()));
        });
        return root;
    }

    /** I problemi della risposta precedente, in fondo alla richiesta; niente se non ce ne sono. */
    private static String rejected(List<String> problems) {
        if (problems.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("\n\nYour previous answer was rejected:\n");
        problems.stream().limit(20).forEach(p -> text.append("- ").append(p).append('\n'));
        return text.append("Answer again, fixing every problem.").toString();
    }

    /**
     * Le righe simulate di una tabella, da mettere nella richiesta.
     *
     * @param columns i nomi delle colonne
     * @param rows le righe, valori nell'ordine delle colonne
     */
    public record WorldTableRows(List<String> columns, List<List<Object>> rows) {}

    /** Lo schema di una tabella, senza dati: colonne, chiave primaria, chiavi esterne, unicità, commenti. */
    static ObjectNode describe(TableInfo info) {
        ObjectNode n = JSON.createObjectNode();
        if (!info.comment().isBlank()) {
            n.put("comment", info.comment());
        }
        ArrayNode cols = n.putArray("columns");
        for (ColumnDef c : info.columns()) {
            ObjectNode col = cols.addObject();
            col.put("name", c.name());
            col.put("type", type(c));
            col.put("nullable", c.nullable());
            if (c.autoIncrement()) {
                col.put("auto_increment", true);
            }
            if (!c.comment().isBlank()) {
                col.put("comment", c.comment());
            }
        }
        if (!info.primaryKey().isEmpty()) {
            n.set("primary_key", JSON.valueToTree(info.primaryKey()));
        }
        ArrayNode fks = n.putArray("foreign_keys");
        for (ForeignKeyDef fk : info.foreignKeys()) {
            ObjectNode f = fks.addObject();
            f.set("columns", JSON.valueToTree(fk.columns()));
            f.put("references", (fk.refSchema() == null || fk.refSchema().isBlank() ? "" : fk.refSchema() + ".")
                    + fk.refTable());
            f.set("referenced_columns", JSON.valueToTree(fk.refColumns()));
        }
        ArrayNode unique = n.putArray("unique");
        for (IndexDef ix : info.indexes()) {
            if (ix.uniqueEverywhere() && !ix.columns().equals(info.primaryKey())) {
                unique.add(JSON.valueToTree(ix.columns()));
            }
        }
        return n;
    }

    private static String type(ColumnDef c) {
        return c.typeName() + (c.size() > 0 && c.size() < 1_000_000 && textual(c) ? "(" + c.size() + ")" : "");
    }

    static boolean textual(ColumnDef c) {
        return switch (c.jdbcType()) {
            case java.sql.Types.CHAR, java.sql.Types.VARCHAR, java.sql.Types.NCHAR, java.sql.Types.NVARCHAR -> true;
            default -> false;
        };
    }

    private static String json(Object node) {
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
