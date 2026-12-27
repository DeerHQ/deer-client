package deer.client.app.grid;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.BoundStatement;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Le query della griglia sulle chiavi esterne, costruite con il dialetto del
 * plugin e con i valori sempre legati ai segnaposto: le righe di un'altra
 * tabella che puntano alla riga scelta (pannello «Riferimenti») e le
 * descrizioni dei dizionari, lette a blocchi per le righe caricate, mai una
 * query per riga.
 */
public final class ReferenceQueries {
    /** Le chiavi cercate al massimo in una query di dizionario. */
    public static final int LOOKUP_BATCH = 200;
    /** I nomi delle colonne descrittive, in ordine di preferenza. */
    static final List<String> DESCRIPTION_NAMES = List.of("name", "nome", "descrizione", "title");

    private ReferenceQueries() {}

    /** Il nodo di una tabella, per il dialetto. */
    public static MetaNode table(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    /** La condizione con un segnaposto per colonna: {@code a = ? AND b = ?}. */
    static String where(DatabasePlugin plugin, List<String> columns) {
        List<String> parts = new ArrayList<>();
        for (String c : columns) {
            parts.add(plugin.quoteIdentifier(c) + " = ?");
        }
        return String.join(" AND ", parts);
    }

    /**
     * Un valore pronto da legare: una stringa per una colonna {@link Types#OTHER}
     * (un UUID, per esempio) porta con sé il tipo, come nelle modifiche.
     */
    public static Object param(Object value, int jdbcType, String typeName) {
        if (value instanceof String && jdbcType == Types.OTHER) {
            return new BoundStatement.Typed(value, jdbcType, typeName);
        }
        return value;
    }

    /**
     * Le righe di {@code table} le cui {@code columns} valgono {@code values}.
     * Vuoto se un valore è {@code NULL}: nessuna riga punta a una chiave nulla.
     */
    public static Optional<BoundStatement> rows(DatabasePlugin plugin, MetaNode table, List<String> columns,
            List<Object> values, int limit) {
        if (values.size() != columns.size() || values.stream().anyMatch(v -> v == null)) {
            return Optional.empty();
        }
        return Optional.of(new BoundStatement(plugin.dataQuery(table, where(plugin, columns), "", limit), values));
    }

    /** Quante righe di {@code table} hanno {@code columns} uguali a {@code values}; vuoto come {@link #rows}. */
    public static Optional<BoundStatement> count(DatabasePlugin plugin, MetaNode table, List<String> columns,
            List<Object> values) {
        if (values.size() != columns.size() || values.stream().anyMatch(v -> v == null)) {
            return Optional.empty();
        }
        return Optional.of(new BoundStatement(plugin.countQuery(table, where(plugin, columns)), values));
    }

    // ----------------------------------------------------------------- dizionari

    /**
     * La colonna descrittiva da indovinare: la prima colonna di testo che si
     * chiama {@code name}, {@code nome}, {@code descrizione} o {@code title},
     * fuori dalla chiave.
     */
    public static Optional<String> guessDescription(List<ColumnDef> columns, Collection<String> keyColumns) {
        for (String wanted : DESCRIPTION_NAMES) {
            for (ColumnDef c : columns) {
                if (c.name().equalsIgnoreCase(wanted) && isText(c) && keyColumns.stream()
                        .noneMatch(k -> k.equalsIgnoreCase(c.name()))) {
                    return Optional.of(c.name());
                }
            }
        }
        return Optional.empty();
    }

    /** Vero se la colonna contiene testo. */
    public static boolean isText(ColumnDef c) {
        return switch (c.jdbcType()) {
            case Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR,
                    Types.CLOB, Types.NCLOB -> true;
            default -> {
                String t = c.typeName() == null ? "" : c.typeName().toLowerCase(Locale.ROOT);
                yield t.contains("char") || t.contains("text") || t.contains("string");
            }
        };
    }

    /** La chiave di un valore per i dizionari: i numeri senza zeri inutili, il resto come testo. */
    public static String keyText(Object value) {
        if (value == null) {
            return null;
        }
        BigDecimal n = value instanceof Number ? GridValues.number(value) : null;
        return n != null ? n.stripTrailingZeros().toPlainString() : GridValues.text(value);
    }

    /**
     * Le query che leggono le descrizioni delle chiavi date, a blocchi di
     * {@code batch} chiavi, senza doppioni e senza chiavi nulle.
     *
     * @param keys i valori delle colonne chiave, una lista per chiave
     */
    public static List<BoundStatement> lookups(DatabasePlugin plugin, MetaNode target, List<String> keyColumns,
            String descriptionColumn, Collection<List<Object>> keys, int batch) {
        Map<List<String>, List<Object>> distinct = new LinkedHashMap<>();
        for (List<Object> k : keys) {
            if (k.size() == keyColumns.size() && k.stream().noneMatch(v -> v == null)) {
                distinct.putIfAbsent(k.stream().map(ReferenceQueries::keyText).toList(), k);
            }
        }
        List<List<Object>> all = new ArrayList<>(distinct.values());
        List<BoundStatement> out = new ArrayList<>();
        int size = Math.max(1, batch);
        for (int from = 0; from < all.size(); from += size) {
            List<List<Object>> slice = all.subList(from, Math.min(all.size(), from + size));
            List<Object> params = new ArrayList<>();
            slice.forEach(params::addAll);
            out.add(new BoundStatement(plugin.lookupQuery(target, keyColumns, descriptionColumn, slice.size()),
                    params));
        }
        return out;
    }

    /**
     * Le descrizioni lette da una query di {@link #lookups}: per chiave (i
     * testi di {@link #keyText}) la descrizione.
     */
    public static Map<List<String>, Object> descriptions(ExecutionResult.Rows rows, int keyColumns) {
        Map<List<String>, Object> out = new LinkedHashMap<>();
        for (List<Object> r : rows.rows()) {
            if (r.size() > keyColumns) {
                List<String> key = new ArrayList<>(keyColumns);
                for (int i = 0; i < keyColumns; i++) {
                    key.add(keyText(r.get(i)));
                }
                out.putIfAbsent(List.copyOf(key), r.get(keyColumns));
            }
        }
        return out;
    }

    /** I valori distinti e non nulli di una colonna delle righe, come chiavi a una colonna. */
    public static Set<List<Object>> keysOf(List<? extends List<?>> rows, int column) {
        Set<List<Object>> out = new LinkedHashSet<>();
        Set<String> seen = new java.util.HashSet<>();
        for (List<?> r : rows) {
            Object v = column < r.size() ? r.get(column) : null;
            if (v != null && seen.add(keyText(v))) {
                out.add(java.util.Collections.singletonList(v));
            }
        }
        return out;
    }
}
