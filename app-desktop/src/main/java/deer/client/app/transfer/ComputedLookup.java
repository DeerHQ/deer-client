package deer.client.app.transfer;

import deer.client.app.I18n;
import deer.client.app.editor.ResultTableBinding;
import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.sql.SingleTableSelect;
import deer.client.transfer.ComputedColumns;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Trova nel catalogo le colonne calcolate dal database, che l'SQL generato non deve scrivere. */
public final class ComputedLookup {
    private static final Logger LOG = LoggerFactory.getLogger(ComputedLookup.class);

    private ComputedLookup() {}

    /** Non si sa quali colonne siano calcolate: l'SQL lo dice in un commento. */
    public static ComputedColumns unknown() {
        return found(columns -> Optional.empty());
    }

    private static ComputedColumns found(Function<List<ColumnInfo>, Optional<Set<Integer>>> finder) {
        return new ComputedColumns(finder, I18n.t("grid.sql.computedUnknown"));
    }

    /** @param matching gli indici delle colonne del risultato che vengono da una colonna accettata */
    private static ComputedColumns found(BiFunction<List<ColumnInfo>, Predicate<ColumnDef>, Set<Integer>> matching,
            AssignedColumns assigned) {
        return new ComputedColumns(columns -> Optional.of(matching.apply(columns,
                c -> c.generated() || assigned.never().contains(c.name()))), I18n.t("grid.sql.computedUnknown"),
                columns -> matching.apply(columns, c -> assigned.identity().contains(c.name())), assigned.insert(),
                I18n.t("grid.sql.identityRefused"));
    }

    /** Le colonne a cui il valore lo assegna il server; nessuna se il catalogo non risponde. */
    public static CompletableFuture<AssignedColumns> assigned(DatabaseSession session, TableInfo table) {
        return session.assignedColumns(table).exceptionally(e -> {
            LOG.debug("Chiavi identity non lette: {}", e.getMessage());
            return AssignedColumns.NONE;
        });
    }

    /** Le righe di una tabella, con i nomi delle sue colonne. */
    public static ComputedColumns ofTable(TableInfo table, AssignedColumns assigned) {
        return found((columns, accepted) -> {
            Set<Integer> out = new HashSet<>();
            for (int i = 0; i < columns.size(); i++) {
                if (table.column(columns.get(i).label()).filter(accepted).isPresent()) {
                    out.add(i);
                }
            }
            return out;
        }, assigned);
    }

    /**
     * Il risultato di una query su una sola tabella. Una colonna letta con un altro nome resta: chi
     * l'ha rinominata la vuole scrivere in un'altra colonna.
     */
    public static ComputedColumns ofQuery(DatabasePlugin plugin, SingleTableSelect source, TableInfo table,
            AssignedColumns assigned) {
        return found((columns, accepted) -> {
            List<String> labels = columns.stream().map(ColumnInfo::label).toList();
            ResultTableBinding binding = ResultTableBinding.bind(source, labels, table, List.of(),
                    plugin.identifierCase());
            Set<Integer> out = new HashSet<>(binding.columnsWhere(labels, table, accepted));
            out.removeIf(i -> !labels.get(i).equalsIgnoreCase(binding.labelToColumn().get(labels.get(i))));
            return out;
        }, assigned);
    }

    /** Come {@link #excluding}, aspettando il catalogo: non sul thread JavaFX. */
    public static ExportOptions exclude(ExportOptions options, ExportFormat format, DatabaseSession session,
            MetaNode table, String sql) {
        return excluding(options, format, session, table, sql).join();
    }

    /**
     * Le opzioni di un export con le colonne calcolate della tabella da togliere. Il catalogo si legge solo per
     * gli {@code INSERT}; se non risponde l'export si fa lo stesso, e il file dice che non si sa.
     *
     * @param table la tabella esportata, o {@code null} per cercarla in {@code sql}
     * @param sql la query, se {@code table} è {@code null}
     */
    public static CompletableFuture<ExportOptions> excluding(ExportOptions options, ExportFormat format,
            DatabaseSession session, MetaNode table, String sql) {
        if (format != ExportFormat.SQL_INSERT) {
            return CompletableFuture.completedFuture(options);
        }
        CompletableFuture<Optional<TableInfo>> read = table != null ? session.tableInfo(table)
                : session.sourceTable(sql);
        return read.thenCompose(info -> info.isEmpty() ? CompletableFuture.completedFuture(unknown())
                : assigned(session, info.get()).thenApply(assigned -> table != null ? ofTable(info.get(), assigned)
                        : session.plugin().singleTableSource(sql)
                                .map(source -> ofQuery(session.plugin(), source, info.get(), assigned))
                                .orElseGet(ComputedLookup::unknown))).exceptionally(e -> {
            LOG.debug("Colonne calcolate non lette: {}", e.getMessage());
            return unknown();
        }).thenApply(options::withComputedColumns);
    }
}
