package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.editor.Toast;
import deer.client.app.readonly.ReadOnlyNotice;
import deer.client.app.ui.A11y;
import deer.client.app.ui.DialogWork;
import deer.client.app.ui.PlainCodeArea;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.SqlComment;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlWrites;
import deer.client.sql.StatementKind;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import javafx.beans.Observable;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;

/**
 * La finestra di un'azione che cambia il database: un modulo facoltativo
 * (nome, opzioni), l'anteprima dell'SQL che si aggiorna mentre si scrive, e
 * i pulsanti «Esegui», «Apri nell'editor SQL» e «Annulla». L'anteprima vale
 * come conferma; negli ambienti protetti, e per ciò che elimina, «Esegui» ne
 * chiede una che nomina la connessione. Le istruzioni si eseguono una alla
 * volta, fino al primo errore, che si legge nella finestra: si chiude solo a
 * lavoro riuscito. Su una connessione in sola lettura l'esecuzione non c'è:
 * resta l'editor.
 */
public final class SqlActionDialog {
    private static final Pattern REMOVES = Pattern.compile("\\b(DELETE|DROP|TRUNCATE)\\b",
            Pattern.CASE_INSENSITIVE);

    private SqlActionDialog() {}

    /**
     * Una richiesta.
     *
     * @param title titolo della finestra
     * @param header testo sopra il modulo
     * @param form il modulo, o {@code null}
     * @param sql l'SQL da mostrare ed eseguire, ricalcolato quando cambia una delle dipendenze
     * @param dependencies i valori del modulo da cui dipende l'SQL
     * @param swap per chi toglie e ricrea un oggetto: le istruzioni da eseguire, senza dividere l'SQL
     *     mostrato, e quella per tornare indietro; altrimenti {@code null}
     * @param whole vero se le istruzioni riescono tutte insieme o non cambiano nulla
     */
    public record Request(String title, String header, Node form, Supplier<String> sql,
            List<Observable> dependencies, DatabasePlugin.SourceSwap swap, boolean whole) {
        /** Copia le dipendenze. */
        public Request {
            dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
        }

        /** Una richiesta che si esegue dividendo l'SQL mostrato; le istruzioni restano fatte una per una. */
        public Request(String title, String header, Node form, Supplier<String> sql, List<Observable> dependencies) {
            this(title, header, form, sql, dependencies, null, false);
        }

        /** Toglie e ricrea un oggetto; si mostra tutto lo script, con le impostazioni della sessione. */
        static Request swap(String title, String header, DatabasePlugin.SourceSwap swap) {
            return new Request(title, header, null, swap::script, List.of(), swap, false);
        }

        /** La stessa richiesta, da eseguire tutta o niente. */
        Request whole(boolean on) {
            return new Request(title, header, form, sql, dependencies, swap, on);
        }

        /** Una richiesta senza modulo, con l'SQL già scritto. */
        public static Request of(String title, String header, String sql) {
            return new Request(title, header, null, () -> sql, List.of());
        }
    }

    /**
     * Mostra la finestra.
     *
     * @param openInEditor apre l'SQL in un editor della connessione, o {@code null}
     * @param done chiamato sul thread JavaFX dopo un'esecuzione riuscita
     */
    public static void show(AppContext app, ConnectionProfile profile, Request request, Consumer<String> openInEditor,
            Runnable done) {
        SqlFlavor flavor = flavor(app, profile);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(request.title());
        dialog.setHeaderText(request.header());
        dialog.setResizable(true);
        CodeArea preview = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sqlPreview"));
        preview.setEditable(false);
        preview.getStyleClass().addAll("sql-editor", "object-sql-preview");
        preview.setWrapText(false);
        VirtualizedScrollPane<CodeArea> scroll = new VirtualizedScrollPane<>(preview);
        scroll.setPrefSize(640, 200);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        Label previewLabel = new Label(I18n.t("objects.sqlPreview"));
        previewLabel.getStyleClass().add("object-form-title");
        VBox box = new VBox(10);
        box.getStyleClass().add("object-action");
        if (request.form() != null) {
            box.getChildren().add(request.form());
        }
        box.getChildren().addAll(previewLabel, scroll);
        if (profile.readOnly()) {
            Label ro = new Label(I18n.t("objects.readOnlyConnection"));
            ro.getStyleClass().add("muted");
            box.getChildren().add(ro);
        }
        dialog.getDialogPane().setContent(box);
        // Se il modulo ha un testo da scrivere («Rinomina», «Crea …»), si comincia da lì.
        Node first = request.form() == null ? null : request.form().lookup(".text-input");
        if (first != null) {
            Fx.focusOnShow(dialog, first);
        }
        ButtonType run = new ButtonType(I18n.t("objects.run"), ButtonBar.ButtonData.OK_DONE);
        ButtonType editor = new ButtonType(I18n.t("object.openInEditor"), ButtonBar.ButtonData.LEFT);
        if (!profile.readOnly()) {
            dialog.getDialogPane().getButtonTypes().add(run);
        }
        if (openInEditor != null) {
            dialog.getDialogPane().getButtonTypes().add(editor);
        }
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CANCEL);
        // L'SQL fermato a metà: non si riesegue finché non cambia.
        String[] partial = {null};
        ShownValue<String> shown = new ShownValue<>(() -> safe(request.sql()), request.dependencies(), sql -> {
            preview.replaceText(sql);
            if (!sql.isEmpty()) {
                preview.setStyleSpans(0, SqlHighlighter.highlight(sql, flavor));
            }
            Node runButton = dialog.getDialogPane().lookupButton(run);
            if (runButton != null) {
                runButton.setDisable(sql.equals(partial[0]) || statements(sql, flavor).isEmpty());
            }
            Node editorButton = dialog.getDialogPane().lookupButton(editor);
            if (editorButton != null) {
                editorButton.setDisable(sql.isBlank());
            }
        });
        DialogWork work = new DialogWork(dialog, box, request.form(), List.of(run, editor), shown::refresh);
        if (dialog.getDialogPane().lookupButton(run) instanceof Button b) {
            b.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
                // La finestra si chiude solo a lavoro riuscito.
                e.consume();
                // Il testo mostrato: è quello che si conferma e che parte, anche se intanto il modulo cambia da solo.
                String sql = shown.get();
                DatabasePlugin.SourceSwap swap = request.swap();
                List<String> statements = swap == null ? statements(sql, flavor) : swap.statements();
                boolean commits = commitsPending(app, profile, statements);
                if (blocked(statements) || (commits || needsConfirmation(profile, statements))
                        && !Fx.confirm(request.title(), confirmRun(app, profile)
                                + (commits ? "\n\n" + I18n.t("editor.commitsPending") : "") + "\n\n" + sql)) {
                    return;
                }
                SqlRun script = swap == null ? new SqlRun(statements, options(app), request.whole())
                        : new SqlRun(swap, options(app));
                var task = app.tasks().start(request.title(), script::cancel);
                work.start(() -> {
                    if (task.cancellable()) {
                        task.cancel();
                    } else {
                        script.cancel();
                    }
                });
                var connection = app.sessions().connect(profile);
                Fx.on(ValidityWatch.around(connection, changesSchema(statements, flavor),
                        () -> script.start(connection)), n -> {
                    task.done(script.outcome());
                    work.succeeded();
                    succeeded(request.title(), script, done);
                }, error -> {
                    task.failed(error);
                    // Premere di nuovo «Esegui» ripeterebbe le istruzioni già eseguite.
                    // Chi toglie e ricrea si può rifare da capo.
                    partial[0] = swap == null && script.executed() > 0 ? sql : null;
                    work.failed(Fx.cancelled(error) ? "" : Fx.message(error)
                            + (partial[0] == null ? "" : "\n" + I18n.t("sqlaction.partial")));
                    // La definizione di prima non c'è più nel database: resta in un editor.
                    if (script.originalLost() && openInEditor != null) {
                        openInEditor.accept(swap.restore().script());
                    }
                });
            });
        }
        // Non dal valore di showAndWait: la finestra può tornare dopo essere stata nascosta.
        dialog.setOnHidden(e -> {
            if (dialog.getResult() == editor && openInEditor != null) {
                openInEditor.accept(shown.get());
            }
        });
        dialog.showAndWait();
    }

    /**
     * Vero se l'anteprima non basta e serve una conferma che nomina la connessione: negli ambienti protetti
     * sempre, altrove se un'istruzione elimina oggetti o righe.
     */
    static boolean needsConfirmation(ConnectionProfile profile, List<String> statements) {
        return profile.environment().isProtected() || statements.stream().anyMatch(SqlActionDialog::removes);
    }

    /** La domanda della conferma: nomina la connessione, il suo ambiente e il database. */
    public static String confirmRun(AppContext app, ConnectionProfile profile) {
        String database = app.sessions().session(profile.id()).map(DatabaseSession::databaseName)
                .orElse(profile.database());
        return database.isBlank() ? I18n.t("objects.confirmRun", profile.name(), profile.environment())
                : I18n.t("objects.confirmRunIn", profile.name(), profile.environment(), database);
    }

    /** Vero se la sessione ha modifiche in sospeso e una delle istruzioni le confermerebbe da sola. */
    private static boolean commitsPending(AppContext app, ConnectionProfile profile, List<String> statements) {
        return app.sessions().session(profile.id())
                .filter(s -> statements.stream().anyMatch(s::commitsPending)).isPresent();
    }

    private static boolean removes(String statement) {
        StatementKind kind = SqlClassifier.classify(statement);
        // Un DELETE con WHERE è una modifica come le altre, e di un blocco procedurale non si sa che cosa fa.
        return kind == StatementKind.DESTRUCTIVE || kind != StatementKind.DDL && REMOVES.matcher(statement).find();
    }

    /**
     * Esegue le istruzioni dello script, già confermate dall'utente, una alla
     * volta sulla sessione della connessione; si ferma al primo errore e lo
     * mostra. Le righe di solo commento non si eseguono.
     */
    public static void execute(AppContext app, ConnectionProfile profile, String title, String sql, Runnable done) {
        execute(app, profile, title, sql, done, executed -> { });
    }

    /**
     * Come {@link #execute(AppContext, ConnectionProfile, String, String, Runnable)}, per chi deve sapere anche
     * dove si è fermato lo script.
     *
     * @param done chiamato sul thread JavaFX dopo un'esecuzione riuscita
     * @param failed riceve, prima che si legga l'errore, quante istruzioni erano già riuscite
     * @return falso se non c'era niente da eseguire o l'utente ha detto di no: nessuno dei due sarà chiamato
     */
    public static boolean execute(AppContext app, ConnectionProfile profile, String title, String sql, Runnable done,
            IntConsumer failed) {
        List<String> statements = statements(sql, flavor(app, profile));
        if (statements.isEmpty() || blocked(statements) || commitsPending(app, profile, statements)
                && !Fx.confirm(title, confirmRun(app, profile) + "\n\n" + I18n.t("editor.commitsPending"))) {
            return false;
        }
        SqlRun script = new SqlRun(statements, options(app));
        var connection = app.sessions().connect(profile);
        Fx.on(ValidityWatch.around(connection, changesSchema(statements, flavor(app, profile)),
                () -> script.start(connection)), n -> succeeded(title, script, done), e -> {
            failed.accept(script.executed());
            Fx.error(title, e);
        });
        return true;
    }

    private static boolean changesSchema(List<String> statements, SqlFlavor flavor) {
        return statements.stream().anyMatch(s -> deer.client.engine.DataChange.changesSchema(s, flavor));
    }

    /** L'esito è un avviso che sparisce da solo e resta nel centro notifiche. */
    private static void succeeded(String title, SqlRun script, Runnable done) {
        Toast.show(title, script.outcome());
        if (done != null) {
            done.run();
        }
    }

    /** Con «Solo lettura» acceso lo dice, e non si comincia. */
    private static boolean blocked(List<String> statements) {
        return statements.stream().anyMatch(SqlWrites::writes) && ReadOnlyNotice.blocked("ddl");
    }

    private static ExecutionOptions options(AppContext app) {
        return new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), true);
    }

    /** Le istruzioni dello script senza quelle fatte solo di commenti. */
    static List<String> statements(String sql, SqlFlavor flavor) {
        return new SqlScriptSplitter(flavor).split(sql).stream().map(st -> st.text().strip())
                .filter(t -> !t.isEmpty() && !t.lines().allMatch(l -> l.isBlank() || l.strip().startsWith("--")))
                .toList();
    }

    private static SqlFlavor flavor(AppContext app, ConnectionProfile profile) {
        return app.plugins().byId(profile.driverId()).map(p -> p.flavor()).orElse(SqlFlavor.STANDARD);
    }

    private static String safe(Supplier<String> sql) {
        try {
            String s = sql.get();
            return s == null ? "" : s;
        } catch (RuntimeException e) {
            return SqlComment.text(Fx.message(e));
        }
    }
}
