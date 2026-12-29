package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.RenamedObjects;
import deer.client.app.objects.SqlActionDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Un progettista e la tabella vera su cui lavora. Applica gli script del
 * {@link TableDesigner} e lo tiene allineato a ciò che il database ha dopo:
 * il nome nuovo di una tabella rinominata, una tabella appena creata, uno
 * script fermato a metà, un DDL annullato con la sua transazione. Così
 * «Applica» non propone mai istruzioni già eseguite, e non cerca la tabella
 * dove non è più.
 */
public final class AppliedDesign {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final Runnable changed;
    private final BiConsumer<DatabaseSession, DatabaseSession.TransactionChange> transactionListener =
            this::transactionChanged;
    private TableDesigner designer;

    /** Dov'era il progettista prima di una transazione ancora aperta; {@code null} se non c'è niente in sospeso. */
    private Start undo;
    /** I nomi che le colonne avevano in {@link #undo}. */
    private FormerNames names = FormerNames.UNCHANGED;

    /** Da dove partiva il progettista: la tabella, e la struttura o {@code null} se era nuova. */
    private record Start(TableRef table, TableSpec original) {}

    /**
     * @param changed chiamato dopo ogni script riuscito, per esempio per rileggere il navigator
     */
    public AppliedDesign(AppContext app, ConnectionProfile profile, Runnable changed) {
        this.app = app;
        this.profile = profile;
        this.changed = changed;
    }

    /** Il progettista di una tabella nuova; vedi {@link TableDesigner#create}. */
    public TableDesigner create(String catalog, String schema, Consumer<String> onOpenInEditor) {
        designer = TableDesigner.create(app, profile, catalog, schema, this::apply, onOpenInEditor);
        return designer;
    }

    /** Il progettista di una tabella esistente; vedi {@link TableDesigner#edit}. */
    public CompletableFuture<TableDesigner> edit(MetaNode table, Consumer<String> onOpenInEditor) {
        return TableDesigner.edit(app, profile, table, this::apply, onOpenInEditor).thenApply(d -> designer = d);
    }

    /**
     * Esegue il DDL del progettista dopo averlo mostrato: un'istruzione alla
     * volta, fermandosi al primo errore. La conferma dell'utente vale anche per
     * le istruzioni che il motore considera distruttive.
     */
    private void apply(String ddl) {
        String title = I18n.t("tools.applyTitle");
        if (!Fx.confirm(title, I18n.t("tools.applyText", profile.name()) + "\n\n" + ddl)) {
            return;
        }
        TableSpec wanted = designer.currentSpec();
        Start before = new Start(designer.target(), designer.original());
        designer.setApplying(true);
        if (!SqlActionDialog.execute(app, profile, title, ddl, () -> applied(before, wanted),
                executed -> stopped(before, wanted, executed))) {
            designer.setApplying(false);
        }
    }

    private void applied(Start before, TableSpec wanted) {
        // Prima di rileggere: da qui «Applica» non può ripetere ciò che è già fatto, nemmeno se la lettura fallisce.
        designer.follow(wanted.withColumns(wanted.columns().stream().map(c -> c.withOriginalName(c.name())).toList()),
                wanted);
        designer.setApplying(false);
        rememberPending(before);
        names = names.applied(wanted);
        if (before.original() != null) {
            Map<String, String> columns = new HashMap<>();
            wanted.columns().stream().filter(c -> c.originalName() != null && !c.originalName().equals(c.name()))
                    .forEach(c -> columns.put(c.originalName(), c.name()));
            RenamedObjects.renamed(app, profile, before.table().toNode(), wanted.table().name(), columns);
        }
        changed.run();
        read(List.of(wanted.table()), designer::follow);
    }

    /** Lo script si è fermato: se qualcosa è rimasto fatto, il progettista tiene solo ciò che manca. */
    private void stopped(Start before, TableSpec wanted, int executed) {
        designer.setApplying(false);
        if (executed == 0) {
            return;
        }
        rememberPending(before);
        renamedSoFar(before, wanted);
        changed.run();
        // Il nome di prima per primo: se la rinomina non è riuscita, quello nuovo può essere di un'altra tabella.
        read(before.original() == null || before.table().equals(wanted.table()) ? List.of(wanted.table())
                : List.of(before.table(), wanted.table()), now -> {
                    TableDiff.Progress progress = designer.progress(before.original(), wanted, now, executed);
                    names = names.stopped(before.original(), wanted, now, progress);
                    designer.resume(now, progress);
                });
    }

    /** Uno script fermato dopo la rinomina della tabella: note e chiavi virtuali la seguono lo stesso. */
    private void renamedSoFar(Start before, TableSpec wanted) {
        if (before.original() != null && !before.table().equals(wanted.table())) {
            read(List.of(before.table(), wanted.table()), now -> RenamedObjects.renamed(app, profile,
                    before.table().toNode(), now.table().name(), Map.of()));
        }
    }

    /** Legge la prima delle tabelle che c'è, con la sessione che ha eseguito lo script. */
    private void read(List<TableRef> tables, Consumer<TableSpec> found) {
        Fx.on(app.sessions().connect(profile).thenCompose(s -> first(s, new ArrayList<>(tables))),
                info -> info.map(TableSpec::fromTableInfo).ifPresent(found),
                e -> Fx.error(I18n.t("nav.editTable"), e));
    }

    private static CompletableFuture<Optional<TableInfo>> first(DatabaseSession session, List<TableRef> tables) {
        CompletableFuture<Optional<TableInfo>> read = session.tableInfo(tables.removeFirst().toNode());
        return tables.isEmpty() ? read : read.exceptionally(e -> Optional.empty())
                .thenCompose(t -> t.isPresent() ? CompletableFuture.completedFuture(t) : first(session, tables));
    }

    // ------------------------------------------------------------ transazione aperta

    /** Con il commit manuale il DDL si può ancora annullare: si tiene da parte dov'era il progettista. */
    private void rememberPending(Start before) {
        if (undo == null && app.sessions().session(profile.id()).filter(DatabaseSession::transactionPending)
                .isPresent()) {
            undo = before;
            names = FormerNames.UNCHANGED;
            app.sessions().addTransactionListener(transactionListener);
        }
    }

    private void transactionChanged(DatabaseSession session, DatabaseSession.TransactionChange change) {
        if (!session.profile().id().equals(profile.id()) || session.transactionPending()) {
            return;
        }
        Start back = undo;
        undo = null;
        app.sessions().removeTransactionListener(transactionListener);
        if (back == null || change != DatabaseSession.TransactionChange.UNDONE) {
            return;
        }
        // Non basta ricordare com'era: dove il DDL si conferma da sé, come su MySQL, il rollback non lo annulla.
        List<TableRef> tables = new ArrayList<>(List.of(designer.target()));
        if (back.original() != null && !back.table().equals(designer.target())) {
            tables.addFirst(back.table());
        }
        Fx.on(first(session, tables).exceptionally(e -> Optional.empty()), info -> {
            if (info.isPresent()) {
                designer.undone(TableSpec.fromTableInfo(info.get()), back.original(), names);
            } else if (back.original() == null) {
                designer.createAgain(back.table());
            }
        }, e -> { });
    }
}
