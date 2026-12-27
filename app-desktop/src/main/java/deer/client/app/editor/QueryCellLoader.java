package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.grid.CellReader;
import deer.client.app.grid.UnreachableValue;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableOrigin;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ValueFormatter;
import deer.client.sql.SingleTableSelect;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Rilegge intero il valore di una cella nel risultato di una query. Si
 * può quando la query legge una sola tabella e la chiave è tutta nel
 * risultato, come per modificarlo ({@link ResultEditing}); vale anche su una
 * connessione in sola lettura. La tabella e la chiave si cercano solo quando
 * un valore serve.
 */
final class QueryCellLoader implements ResultsView.LobLoader {
    private final DatabasePlugin plugin;
    private final Function<TableOrigin, Optional<MetaNode>> resolver;
    private final String sql;
    private final TableOrigin origin;
    private final DatabaseSession session;

    /** @param rows il risultato: senza la tabella che la lettura ha letto non si rilegge niente */
    QueryCellLoader(DatabasePlugin plugin, Function<TableOrigin, Optional<MetaNode>> resolver,
            ExecutionResult.Rows rows, DatabaseSession session) {
        this.plugin = plugin;
        this.resolver = resolver;
        this.sql = rows.sql();
        this.origin = rows.origin();
        this.session = session;
    }

    @Override
    public CompletableFuture<Object> load(List<ColumnInfo> columns, List<Object> row, int column,
            boolean whole) {
        Optional<SingleTableSelect> source = plugin.singleTableSource(sql);
        Optional<MetaNode> node = source.isEmpty() || origin == null ? Optional.empty() : resolver.apply(origin);
        if (node.isEmpty() || node.get().kind() != MetaKind.TABLE) {
            return unreachable();
        }
        try {
            return session.metadata().tableInfo(node.get())
                    .thenCompose(info -> read(source.get(), info, columns, row, column, whole));
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private CompletableFuture<Object> read(SingleTableSelect source, TableInfo info, List<ColumnInfo> columns,
            List<Object> row, int column, boolean whole) {
        DataEditor editor = new DataEditor(plugin, info);
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        ResultTableBinding binding = ResultTableBinding.bind(source, labels, info, editor.keyColumns(),
                plugin.identifierCase());
        String name = binding.labelToColumn().get(labels.get(column));
        if (!binding.editable() || name == null) {
            return unreachable();
        }
        Map<String, Object> key = new LinkedHashMap<>();
        for (String label : binding.keyLabels()) {
            Object value = row.get(labels.indexOf(label));
            if (ValueFormatter.isPreview(value)) {
                return unreachable();
            }
            key.put(binding.labelToColumn().get(label), value);
        }
        Object known = row.get(column);
        return CellReader.read(session, editor, name, columns.get(column).jdbcType(), key, whole).thenApply(value -> {
            if (!continues(known, value)) {
                // Cambiato dopo la query, o in una transazione aperta: non è il valore della riga che si vede.
                throw new UnreachableValue(I18n.t("grid.value.onlyStart"));
            }
            return value;
        });
    }

    private static CompletableFuture<Object> unreachable() {
        return CompletableFuture.failedFuture(new UnreachableValue(I18n.t("grid.value.onlyStart")));
    }

    /** Vero se {@code value} comincia con ciò che la griglia ha già, {@code known}. */
    static boolean continues(Object known, Object value) {
        return switch (known) {
            case ValueFormatter.Binary k when value instanceof byte[] v -> v.length == k.length()
                    && Arrays.equals(k.head(), 0, k.head().length, v, 0, k.head().length);
            case ValueFormatter.Binary k -> value instanceof ValueFormatter.Binary v && v.length() == k.length()
                    && v.head().length >= k.head().length
                    && Arrays.equals(k.head(), 0, k.head().length, v.head(), 0, k.head().length);
            case String k when ValueFormatter.isPreview(k) -> value instanceof String v
                    && v.regionMatches(0, k, 0, ValueFormatter.LOB_PREVIEW);
            case null, default -> true;
        };
    }
}
