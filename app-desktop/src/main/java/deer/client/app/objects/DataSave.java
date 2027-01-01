package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.CascadeDialog;
import deer.client.app.editor.ResultsView;
import deer.client.app.editor.Toast;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.ControlCharacters;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.engine.BoundStatement;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChecks;
import deer.client.engine.RowConflictException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.TextArea;

/**
 * Salvare le modifiche fatte in una griglia, uguale ovunque si modifichino
 * righe (scheda Dati di una tabella, risultato di un editor SQL): anteprima
 * con «Mostra SQL», esecuzione con
 * {@link DatabaseSession#apply(List, ExecutionOptions)} in una transazione, e
 * conferma esplicita quando la sessione la chiede (ambiente protetto). Una
 * connessione in sola lettura le rifiuta nella sessione stessa.
 */
public final class DataSave {
    private DataSave() {}

    /** Le istruzioni da eseguire, calcolate dalle modifiche in sospeso. */
    @FunctionalInterface
    public interface Statements {
        List<BoundStatement> get() throws DatabaseException;
    }

    /** Le righe com'erano quando la griglia le ha lette, dalle stesse modifiche. */
    @FunctionalInterface
    public interface Checks {
        RowChecks get() throws DatabaseException;
    }

    /** L'effetto a catena delle righe che la griglia sta per eliminare. */
    public static void showCascade(Supplier<CompletableFuture<DatabaseSession>> session, Statements statements) {
        try {
            CascadeDialog.show(session, deletes(statements.get()));
        } catch (DatabaseException | RuntimeException e) {
            Fx.error(I18n.t("cascade.title"), e);
        }
    }

    private static List<BoundStatement> deletes(List<BoundStatement> statements) {
        return statements.stream().filter(s -> s.sql().startsWith("DELETE FROM ")).toList();
    }

    /** Mostra l'SQL delle modifiche, con «Apri nell'editor». */
    public static void showSql(Statements statements, DatabasePlugin plugin, String objectName,
            Consumer<String> openInEditor, Supplier<CompletableFuture<DatabaseSession>> session) {
        String text;
        try {
            List<BoundStatement> st = statements.get();
            text = st.isEmpty() ? "-- " + I18n.t("data.noChanges") : DataEditor.preview(st, plugin::shownLiteral);
        } catch (DatabaseException | RuntimeException e) {
            Fx.error(I18n.t("data.showSql"), e);
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("data.showSql"));
        dialog.setHeaderText(I18n.t("data.showSqlHeader", objectName));
        TextArea area = A11y.name(new TextArea(text), I18n.t("access.sqlPreview"));
        area.setEditable(false);
        area.getStyleClass().add("output");
        area.setPrefSize(720, 320);
        ButtonType open = new ButtonType(I18n.t("object.openInEditor"));
        dialog.getDialogPane().getButtonTypes().addAll(open, ButtonType.CLOSE);
        dialog.getDialogPane().setContent(area);
        if (text.contains("DELETE FROM ")) {
            CascadeDialog.addButton(dialog, () -> showCascade(session, statements));
        }
        dialog.showAndWait().filter(b -> b == open).ifPresent(b -> openInEditor.accept(text));
    }

    /**
     * Salva le modifiche della griglia; poi le dimentica e chiama
     * {@code reload}, che rilegge le righe.
     *
     * @param session la sessione che ha letto le righe: le scritture entrano nella sua transazione. Si chiede
     *     a ogni salvataggio, dal thread dell'interfaccia; se fallisce non si scrive niente
     * @param checks le righe da ritrovare come la griglia le ha lette: se sono cambiate si chiede prima di
     *     sovrascriverle, e con un no le modifiche restano in sospeso
     * @return vero quando il database ha accettato le modifiche, falso se il salvataggio si interrompe
     */
    public static CompletableFuture<Boolean> save(AppContext app, ConnectionProfile profile,
            Supplier<CompletableFuture<DatabaseSession>> session, Statements statements, Checks checks,
            ResultsView data, Runnable reload) {
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        save(app, profile, session, statements, checks, data, reload, false, done);
        return done;
    }

    /** L'anteprima con i letterali del database del profilo; quelli standard se il plugin non c'è. */
    private static String preview(AppContext app, ConnectionProfile profile, List<BoundStatement> st) {
        return app.plugins().byId(profile.driverId()).map(p -> ControlCharacters.statement(p,
                literals -> DataEditor.preview(st, literals))).orElseGet(() -> DataEditor.preview(st));
    }

    private static void save(AppContext app, ConnectionProfile profile,
            Supplier<CompletableFuture<DatabaseSession>> session, Statements statements, Checks checks,
            ResultsView data, Runnable reload, boolean confirmed, CompletableFuture<Boolean> done) {
        String invalid = data.validatePending();
        if (invalid != null) {
            Fx.error(I18n.t("data.save"), invalid);
            done.complete(false);
            return;
        }
        List<BoundStatement> st;
        RowChecks rows;
        try {
            st = statements.get();
            rows = checks == null ? null : checks.get();
        } catch (DatabaseException | RuntimeException e) {
            Fx.error(I18n.t("data.save"), e);
            done.complete(false);
            return;
        }
        if (st.isEmpty()) {
            done.complete(false);
            return;
        }
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(),
                confirmed);
        data.setSaving(true);
        Fx.on(session.get().thenCompose(s -> s.apply(st, rows, options)
                .thenApply(n -> new Saved(s, n))), saved -> {
            data.setSaving(false);
            data.clearChanges();
            done.complete(true);
            reload.run();
            // Un avviso che sparisce da solo: una finestra a ogni salvataggio andrebbe chiusa a mano.
            boolean pending = saved.session().transactionPending();
            Toast.popup(I18n.t("data.savedTitle"), I18n.t("data.saved", saved.count())
                    + (pending ? "\n" + I18n.t("data.savedInTransaction") : ""));
        }, e -> {
            data.setSaving(false);
            if (e instanceof ConfirmationRequiredException c && !confirmed) {
                String question = Fx.message(c) + "\n\n" + preview(app, profile, st);
                if (deletes(st).isEmpty() ? Fx.confirm(I18n.t("editor.confirm.title"), question)
                        : CascadeDialog.confirm(I18n.t("editor.confirm.title"), question, session, deletes(st))) {
                    save(app, profile, session, statements, checks, data, reload, true, done);
                } else {
                    done.complete(false);
                }
                return;
            }
            if (e instanceof RowConflictException c) {
                if (Fx.confirm(I18n.t("data.conflict.title"), Fx.message(c) + "\n\n" + I18n.t("data.conflict.ask"))) {
                    save(app, profile, session, statements, null, data, reload, confirmed, done);
                } else {
                    done.complete(false);
                }
                return;
            }
            Fx.error(I18n.t("data.saveFailed"), e);
            done.complete(false);
        });
    }

    private record Saved(DatabaseSession session, int count) {}
}
