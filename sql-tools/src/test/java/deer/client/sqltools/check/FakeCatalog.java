package deer.client.sqltools.check;

import deer.client.sqltools.CatalogView;
import deer.client.sqltools.ColumnRef;
import deer.client.sqltools.TableRef;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Un catalogo in memoria per le prove: tabelle, colonne, colonne con NULL e indici. */
final class FakeCatalog implements CatalogView {
    private final Map<String, List<TableRef>> tables = new LinkedHashMap<>();
    private final Map<String, List<ColumnRef>> columns = new HashMap<>();
    private final Map<String, Set<String>> notNull = new HashMap<>();
    private final Map<String, Set<String>> indexed = new HashMap<>();

    /** Una tabella nello schema predefinito (chiave vuota) con le sue colonne. */
    FakeCatalog table(String schema, String name, String... cols) {
        String key = schema == null ? "" : schema;
        tables.computeIfAbsent(key, k -> new ArrayList<>()).add(new TableRef(schema, name, TableRef.Kind.TABLE));
        List<ColumnRef> list = new ArrayList<>();
        for (String c : cols) {
            list.add(new ColumnRef(c, "text"));
        }
        columns.put(key(schema, name), list);
        return this;
    }

    /** Una tabella di cui si sa solo il nome: le colonne non sono ancora arrivate. */
    FakeCatalog onlyName(String schema, String name) {
        tables.computeIfAbsent(schema == null ? "" : schema, k -> new ArrayList<>())
                .add(new TableRef(schema, name, TableRef.Kind.TABLE));
        return this;
    }

    FakeCatalog notNull(String table, String... cols) {
        notNull.put(key(null, table), Set.of(cols));
        return this;
    }

    FakeCatalog indexed(String table, String... cols) {
        indexed.put(key(null, table), Set.of(cols));
        return this;
    }

    private static String key(String schema, String name) {
        return (schema == null ? "" : schema.toLowerCase(Locale.ROOT)) + "." + name.toLowerCase(Locale.ROOT);
    }

    @Override
    public List<String> schemas() {
        return List.copyOf(tables.keySet());
    }

    @Override
    public List<TableRef> tables(String schemaOrNull) {
        return loadedTables(schemaOrNull).orElse(List.of());
    }

    @Override
    public List<ColumnRef> columns(TableRef table) {
        return loadedColumns(table).orElse(List.of());
    }

    @Override
    public Optional<List<TableRef>> loadedTables(String schemaOrNull) {
        return Optional.ofNullable(tables.get(schemaOrNull == null ? "" : schemaOrNull));
    }

    @Override
    public List<String> loadedSchemas() {
        return List.copyOf(tables.keySet());
    }

    @Override
    public Optional<List<ColumnRef>> loadedColumns(TableRef table) {
        return Optional.ofNullable(columns.get(key(table.schema(), table.name())));
    }

    @Override
    public Optional<Boolean> nullable(TableRef table, String column) {
        Set<String> nn = notNull.get(key(table.schema(), table.name()));
        return nn == null ? Optional.empty() : Optional.of(!nn.contains(column));
    }

    @Override
    public Optional<Boolean> indexed(TableRef table, String column) {
        Set<String> ix = indexed.get(key(table.schema(), table.name()));
        return ix == null ? Optional.empty() : Optional.of(ix.contains(column));
    }
}
