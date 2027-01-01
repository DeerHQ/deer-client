package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.DataSave;
import deer.client.app.transfer.ComputedLookup;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableOrigin;
import deer.client.engine.BoundStatement;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.sql.SingleTableSelect;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Rende modificabile il risultato di un editor SQL quando viene da una sola
 * tabella con una chiave primaria tutta presente tra le colonne. Le regole
 * sono quelle della scheda Dati: istruzioni parametrizzate di
 * {@link DataEditor}, «Mostra SQL», conferma negli ambienti protetti e
 * rifiuto sulle connessioni in sola lettura ({@link DataSave}). Quando non si
 * può, la griglia resta in sola lettura e il suggerimento dice perché.
 */
final class ResultEditing {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabasePlugin plugin;
    private final Supplier<Optional<DatabaseSession>> current;
    private final CatalogCache catalog;
    private final Consumer<String> openSql;

    /**
     * @param current la connessione aperta che l'editor usa adesso
     * @param catalog il catalogo della connessione che ha letto il risultato
     * @param openSql apre un testo SQL in un editor, per «Mostra SQL»
     */
    ResultEditing(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            Supplier<Optional<DatabaseSession>> current, CatalogCache catalog,
            Consumer<String> openSql) {
        this.app = app;
        this.profile = profile;
        this.plugin = plugin;
        this.current = current;
        this.catalog = catalog;
        this.openSql = openSql;
    }

    /**
     * Prova a rendere modificabile il risultato appena mostrato in {@code view}. Senza la tabella che la
     * sessione ha stabilito leggendo ({@link ExecutionResult.Rows#origin()}) resta in sola lettura.
     */
    void attach(ResultsView view, ExecutionResult.Rows rows, DatabaseSession session) {
        String sql = rows.sql();
        view.enableEditing(null);
        // Anche in sola lettura: il resto di un valore grande si rilegge dalla sua riga, se ha una chiave.
        view.setLobLoader(new QueryCellLoader(plugin, this::table, rows, session));
        long shown = view.resultRevision();
        BooleanSupplier currentResult = () -> view.resultRevision() == shown && current.get().orElse(null) == session;
        Optional<SingleTableSelect> source = plugin.singleTableSource(sql);
        String name = source.map(s -> s.schema() == null ? s.table() : s.schema() + "." + s.table()).orElse("");
        if (source.isEmpty() || rows.origin() == null) {
            view.setReadOnlyReason(readOnlyReason(source.isPresent(), rows.origin() != null, Optional.empty(), name));
            return;
        }
        view.setReadOnlyReason(I18n.t(profile.readOnly() ? "data.readOnly.connection" : "data.readOnly.checking"));
        Consumer<Optional<MetaNode>> resolved = node ->
                attachTable(view, sql, session, source.get(), name, node, currentResult);
        if (catalog != null) {
            catalog.whenTable(rows.origin(), plugin.identifierCase(), currentResult, resolved);
        } else {
            resolved.accept(table(rows.origin()));
        }
    }

    private Optional<MetaNode> table(TableOrigin origin) {
        return catalog == null ? CatalogCache.unloaded(origin, plugin.identifierCase(), plugin.usesSchemas())
                : catalog.table(origin, plugin.identifierCase());
    }

    private void attachTable(ResultsView view, String sql, DatabaseSession session, SingleTableSelect source,
            String name, Optional<MetaNode> node, BooleanSupplier currentResult) {
        String reason = readOnlyReason(true, true, node, name);
        view.setReadOnlyReason(reason == null ? I18n.t("data.readOnly.checking") : reason);
        if (node.isEmpty()) {
            return;
        }
        // Anche in sola lettura: chi copia le righe come INSERT non deve scrivere le colonne calcolate.
        tableInfo(session, node.get()).whenComplete((info, error) -> Fx.later(() -> {
            // Nel frattempo il risultato può essere cambiato: si lascia stare.
            if (!currentResult.getAsBoolean()) {
                return;
            }
            if (error == null) {
                ComputedLookup.assigned(session, info).thenAccept(assigned -> Fx.later(() -> {
                    if (currentResult.getAsBoolean()) {
                        view.setComputedColumns(ComputedLookup.ofQuery(plugin, source, info, assigned));
                    }
                }));
            }
            if (reason != null) {
                return;
            }
            if (error != null) {
                view.setReadOnlyReason(I18n.t("data.readOnly.tableNotFound", name) + "\n" + Fx.message(error));
                return;
            }
            enable(view, sql, session, source, info);
        }));
    }

    /** Perché il risultato non si modifica, prima di guardare la chiave; {@code null} se forse si può. */
    private String readOnlyReason(boolean singleTable, boolean located, Optional<MetaNode> node, String name) {
        if (profile.readOnly()) {
            return I18n.t("data.readOnly.connection");
        }
        if (!singleTable) {
            return I18n.t("data.readOnly.notSingleTable");
        }
        if (!located) {
            return I18n.t("data.readOnly.originUnknown", name);
        }
        if (node.isEmpty()) {
            return I18n.t("data.readOnly.tableNotFound", name);
        }
        return node.get().kind() == MetaKind.TABLE ? null : I18n.t("data.readOnly.notTable", name);
    }

    private void enable(ResultsView view, String sql, DatabaseSession session, SingleTableSelect src, TableInfo info) {
        DataEditor editor = new DataEditor(plugin, info);
        String name = info.table().qualifiedName();
        view.setTableKeys(info);
        if (info.primaryKey().isEmpty() || !editor.canUpdateRows()) {
            view.setReadOnlyReason(I18n.t("data.readOnly.noKey", name));
            return;
        }
        List<String> labels = view.columns().stream().map(ColumnInfo::label).toList();
        ResultTableBinding binding = ResultTableBinding.bind(src, labels, info, editor.keyColumns(),
                plugin.identifierCase());
        if (!binding.editable()) {
            view.setReadOnlyReason(I18n.t("data.readOnly.keyMissing", name,
                    String.join(", ", binding.missingKeyColumns())));
            return;
        }
        view.setReadOnlyReason(null);
        view.setColumnDefinitions(info.columns());
        DataSave.Statements statements = () -> statements(view, editor, binding);
        view.enableEditing(new ResultsView.Editing(binding.editableColumns(),
                binding.columnsWhere(labels, info, editor::filledByDatabase), binding.keyLabels(),
                () -> DataSave.save(app, profile, () -> stillCurrent(session), statements,
                        () -> editor.checks(translated(view, binding)), view, () -> rerun(view, sql, session)),
                () -> DataSave.showSql(statements, session.plugin(), name, openSql, () -> stillCurrent(session)),
                binding.twins(labels), binding.columnsWhere(labels, info, c -> c.defaultValue() != null)));
        view.setCascadeAction(() -> DataSave.showCascade(() -> stillCurrent(session), statements));
    }

    /**
     * La sessione che ha letto le righe, se l'editor la usa ancora: con una connessione per editor la
     * transazione è la sua, non quella condivisa del profilo (ADR 0007). Se è cambiata, le righe mostrate
     * vengono da un'altra transazione e vanno rilette prima di scrivere.
     */
    private CompletableFuture<DatabaseSession> stillCurrent(DatabaseSession session) {
        if (current.get().filter(s -> s == session).isPresent()) {
            return CompletableFuture.completedFuture(session);
        }
        return CompletableFuture.failedFuture(new DatabaseException(I18n.t("data.sessionChanged")));
    }

    private static List<BoundStatement> statements(ResultsView view, DataEditor editor, ResultTableBinding binding)
            throws DatabaseException {
        List<RowChange> pending = view.pendingChanges();
        for (RowChange change : pending) {
            Optional<String> column = binding.conflict(change);
            if (column.isPresent()) {
                throw new DatabaseException(I18n.t("data.alias.conflict", column.get()));
            }
        }
        return editor.statements(translated(view, binding));
    }

    private static List<RowChange> translated(ResultsView view, ResultTableBinding binding) {
        return view.pendingChanges().stream().map(binding::translate).toList();
    }

    /** Dopo il salvataggio rilegge la query, così la griglia mostra ciò che c'è davvero. */
    private void rerun(ResultsView view, String sql, DatabaseSession session) {
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), false)
                .withLocateTable(true);
        Fx.on(session.execute(sql, options), result -> {
            if (result instanceof ExecutionResult.Rows rows) {
                view.show(rows, deer.client.app.grid.ResultPager.cursor(session, rows.cursor()),
                        e -> Fx.error(I18n.t("results.more"), e));
                attach(view, rows, session);
            }
        }, e -> Fx.error(I18n.t("results.more"), e));
    }

    /** La struttura della tabella, dal servizio dei metadati della sessione. */
    private static CompletableFuture<TableInfo> tableInfo(DatabaseSession session,
            MetaNode node) {
        try {
            return session.metadata().tableInfo(node);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
