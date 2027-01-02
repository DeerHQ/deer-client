package deer.client.db.admin;

import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * I vincoli e i trigger di una tabella con il loro stato, le istruzioni che lo cambiano e la ricerca delle righe
 * che violano un vincolo. I metodi che scrivono SQL non lo eseguono e non mettono il punto e virgola.
 */
public interface ConstraintSupport {

    /** Il tipo di vincolo; l'ordine è quello in cui riattivarli, la chiave prima di chi vi punta. */
    enum Kind {
        PRIMARY_KEY("PRIMARY KEY"), UNIQUE("UNIQUE"), CHECK("CHECK"), FOREIGN_KEY("FOREIGN KEY");

        private final String sql;

        Kind(String sql) {
            this.sql = sql;
        }

        /** Le parole SQL. */
        public String sql() {
            return sql;
        }
    }

    /** Come il motore tratta i {@code NULL} in un vincolo di unicità. */
    enum NullRule {
        /** Una riga con un {@code NULL} in una colonna qualunque non conta. */
        ANY_NULL_IGNORED,
        /** Non conta solo la riga con tutte le colonne {@code NULL}. */
        ALL_NULL_IGNORED,
        /** I {@code NULL} sono uguali fra loro. */
        NULLS_EQUAL
    }

    /**
     * Un vincolo.
     *
     * @param condition l'espressione di un {@code CHECK}, senza la parola; vuota per gli altri
     * @param refSchema lo schema della tabella puntata da una chiave esterna
     * @param enabled vero se il server lo applica alle righe nuove
     * @param validated vero se il server sa che anche le righe già presenti lo rispettano
     */
    record Constraint(String name, Kind kind, List<String> columns, String condition, String refSchema,
            String refTable, List<String> refColumns, boolean enabled, boolean validated) {
        /** Copia le liste. */
        public Constraint {
            columns = List.copyOf(columns);
            refColumns = List.copyOf(refColumns);
            condition = condition == null ? "" : condition;
        }

        /** Un {@code CHECK} o un {@code UNIQUE} da aggiungere. */
        public static Constraint added(String name, Kind kind, List<String> columns, String condition) {
            return new Constraint(name, kind, columns, condition, null, null, List.of(), true, true);
        }
    }

    /** Un trigger con il suo stato. */
    record Trigger(String schema, String name, boolean enabled) {}

    /** Quello che la pagina mostra. */
    record State(List<Constraint> constraints, List<Trigger> triggers) {}

    /** Legge vincoli e trigger della tabella; la connessione resta aperta. */
    State read(Connection connection, MetaNode table) throws SQLException;

    /** Il plugin del motore. */
    DatabasePlugin plugin();

    /** Riabilita; con {@code check} verifica anche le righe presenti. Vuoto se il motore non lo fa. */
    default Optional<String> enableSql(MetaNode table, Constraint constraint, boolean check) {
        return Optional.empty();
    }

    /** Disabilita. */
    default Optional<String> disableSql(MetaNode table, Constraint constraint) {
        return Optional.empty();
    }

    /** Verifica le righe presenti di un vincolo attivo ma non verificato. */
    default Optional<String> validateSql(MetaNode table, Constraint constraint) {
        return Optional.empty();
    }

    /** Abilita o disabilita un trigger. */
    default Optional<String> triggerSql(MetaNode table, Trigger trigger, boolean enable) {
        return Optional.empty();
    }

    /** Aggiunge un {@code CHECK} o un {@code UNIQUE}. */
    default String addSql(MetaNode table, Constraint c) {
        String body = c.kind() == Kind.CHECK ? "CHECK (" + c.condition() + ")"
                : c.kind().sql() + " (" + quoted(c.columns(), "") + ")";
        return "ALTER TABLE " + plugin().qualified(table) + " ADD "
                + (c.name().isEmpty() ? "" : "CONSTRAINT " + plugin().quoteIdentifier(c.name()) + " ") + body;
    }

    /** Toglie un vincolo. */
    default String dropSql(MetaNode table, Constraint c) {
        return "ALTER TABLE " + plugin().qualified(table) + " DROP CONSTRAINT " + plugin().quoteIdentifier(c.name());
    }

    /** La regola dei {@code NULL} nei vincoli di unicità. */
    default NullRule nullRule() {
        return NullRule.ANY_NULL_IGNORED;
    }

    /** Le query che trovano le righe che violano il vincolo: nessuna riga vuol dire che si può applicare. */
    default List<String> violationQueries(MetaNode table, Constraint c) {
        String from = plugin().qualified(table);
        switch (c.kind()) {
            case CHECK -> {
                // Con un NULL la condizione è «sconosciuta» e il vincolo passa: anche NOT lo è.
                return List.of("SELECT * FROM " + from + " WHERE NOT (" + c.condition() + "\n)");
            }
            case FOREIGN_KEY -> {
                MetaNode ref = new MetaNode(table.kind(), c.refTable(), table.catalog(), c.refSchema(), null, null,
                        "", false);
                StringBuilder match = new StringBuilder();
                for (int i = 0; i < c.columns().size(); i++) {
                    match.append(i == 0 ? "" : " AND ").append("p.")
                            .append(plugin().quoteIdentifier(c.refColumns().get(i))).append(" = c.")
                            .append(plugin().quoteIdentifier(c.columns().get(i)));
                }
                return List.of("SELECT c.* FROM " + from + " c WHERE "
                        + each(c.columns(), "c.", " IS NOT NULL", " AND ") + " AND NOT EXISTS (SELECT 1 FROM "
                        + plugin().qualified(ref) + " p WHERE " + match + ")");
            }
            default -> {
                String list = quoted(c.columns(), "");
                String filter = switch (c.kind() == Kind.PRIMARY_KEY ? NullRule.ANY_NULL_IGNORED : nullRule()) {
                    case ANY_NULL_IGNORED -> " WHERE " + each(c.columns(), "", " IS NOT NULL", " AND ");
                    case ALL_NULL_IGNORED -> " WHERE " + each(c.columns(), "", " IS NOT NULL", " OR ");
                    case NULLS_EQUAL -> "";
                };
                String duplicates = "SELECT " + list + ", COUNT(*) AS occurrences FROM " + from + filter
                        + " GROUP BY " + list + " HAVING COUNT(*) > 1";
                return c.kind() == Kind.PRIMARY_KEY ? List.of(duplicates,
                        "SELECT * FROM " + from + " WHERE " + each(c.columns(), "", " IS NULL", " OR "))
                        : List.of(duplicates);
            }
        }
    }

    private String quoted(List<String> columns, String prefix) {
        return columns.stream().map(n -> prefix + plugin().quoteIdentifier(n)).collect(Collectors.joining(", "));
    }

    private String each(List<String> columns, String prefix, String suffix, String separator) {
        return "(" + columns.stream().map(n -> prefix + plugin().quoteIdentifier(n) + suffix)
                .collect(Collectors.joining(separator)) + ")";
    }

    /**
     * Legge i vincoli da una query con una riga per colonna, nell'ordine: nome, tipo ({@code P U C R}), colonna,
     * condizione, schema puntato, tabella puntata, colonna puntata, attivo (0/1), verificato (0/1).
     */
    static List<Constraint> constraints(Connection connection, String sql, Object... args) throws SQLException {
        Map<String, Constraint> found = new LinkedHashMap<>();
        try (PreparedStatement ps = prepare(connection, sql, args); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                // Nell'ordine delle colonne: la condizione di Oracle è un LONG.
                String name = rs.getString(1);
                String type = rs.getString(2).strip();
                String column = rs.getString(3);
                String condition = rs.getString(4);
                String refSchema = rs.getString(5);
                String refTable = rs.getString(6);
                String refColumn = rs.getString(7);
                boolean enabled = rs.getInt(8) == 1;
                boolean validated = rs.getInt(9) == 1;
                Kind kind = switch (type) {
                    case "P" -> Kind.PRIMARY_KEY;
                    case "U" -> Kind.UNIQUE;
                    case "C" -> Kind.CHECK;
                    default -> Kind.FOREIGN_KEY;
                };
                Constraint before = found.get(name);
                List<String> columns = new ArrayList<>(before == null ? List.of() : before.columns());
                List<String> refColumns = new ArrayList<>(before == null ? List.of() : before.refColumns());
                if (column != null) {
                    columns.add(column);
                }
                if (refColumn != null) {
                    refColumns.add(refColumn);
                }
                found.put(name, new Constraint(name, kind, columns, condition, refSchema, refTable, refColumns,
                        enabled, validated));
            }
        }
        return List.copyOf(found.values());
    }

    /** Legge i trigger da una query con schema, nome e attivo (0/1). */
    static List<Trigger> triggers(Connection connection, String sql, Object... args) throws SQLException {
        List<Trigger> out = new ArrayList<>();
        try (PreparedStatement ps = prepare(connection, sql, args); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new Trigger(rs.getString(1), rs.getString(2), rs.getInt(3) == 1));
            }
        }
        return out;
    }

    private static PreparedStatement prepare(Connection connection, String sql, Object[] args) throws SQLException {
        PreparedStatement ps = connection.prepareStatement(sql);
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
        return ps;
    }
}
