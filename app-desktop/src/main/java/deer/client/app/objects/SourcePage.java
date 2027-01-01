package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.debug.DebugGutter;
import deer.client.app.debug.DebugLauncher;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.PlainCodeArea;
import deer.client.core.ConnectionProfile;
import deer.client.db.CompileError;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.engine.MetadataService;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ToolBar;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;
import org.fxmisc.richtext.model.StyleSpans;
import org.fxmisc.richtext.model.StyleSpansBuilder;

/**
 * La pagina Sorgente di una vista, procedura, funzione, trigger o package:
 * il testo della definizione, modificabile, con l'evidenziazione della
 * sintassi. «Salva» chiede al plugin le istruzioni che sostituiscono la
 * definizione ({@link DatabasePlugin#replaceSourceSql}), le mostra e le esegue
 * dopo la conferma. Se il motore ha creato l'oggetto con errori di compilazione,
 * li elenca sotto il testo: un clic porta alla riga. Su una connessione in sola lettura «Salva» non c'è.
 */
final class SourcePage extends BorderPane {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode node;
    private final DatabasePlugin plugin;
    private final Supplier<CompletableFuture<MetadataService>> metadata;
    private final Consumer<String> openSql;
    /** Dopo un salvataggio riuscito: il resto della scheda mostra ancora l'oggetto di prima. */
    private final Runnable saved;
    private final CodeArea code = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sourceCode"));
    private final Label state = new Label();
    private final Button save = Icons.with(new Button(I18n.t("objects.saveSource")), Icon.SAVE);
    private final Button reload = Icons.with(new Button(I18n.t("nav.refresh")), Icon.REFRESH);
    private final ListView<CompileError> errors = new ListView<>();
    private String loaded = "";
    private DatabasePlugin.SourceDefinition definition = DatabasePlugin.SourceDefinition.of("");
    private boolean loading;
    /** Vero mentre si rilegge la definizione prima di salvare: il testo da salvare è già preso. */
    private boolean saving;
    /** Vero se l'oggetto è stato eliminato o rinominato mentre qui c'era un testo non salvato. */
    private boolean gone;
    /** Le righe, da 0, con un punto di interruzione. */
    private java.util.Set<Integer> breakpoints = new java.util.HashSet<>();

    /** Sola lettura, o un altro database: il testo salvato senza database andrebbe in quello del profilo. */
    private boolean locked() {
        return profile.readOnly() || plugin.inOtherDatabase(profile, node);
    }

    SourcePage(AppContext app, ConnectionProfile profile, MetaNode node, DatabasePlugin plugin,
            Supplier<CompletableFuture<MetadataService>> metadata, Consumer<String> openSql, Runnable saved) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.plugin = plugin;
        this.metadata = metadata;
        this.openSql = openSql;
        this.saved = saved;
        getStyleClass().add("object-source");
        code.getStyleClass().add("sql-editor");
        code.setParagraphGraphicFactory(LineNumberFactory.get(code));
        code.setEditable(!locked());
        code.textProperty().addListener((o, a, b) -> {
            if (!b.isEmpty()) {
                highlight();
            }
            updateState();
        });
        save.setOnAction(e -> save());
        save.setDisable(true);
        reload.setOnAction(e -> {
            if (!isDirty() || Fx.confirm(I18n.t("objects.sourceTitle"), I18n.t("objects.discardSource"))) {
                load();
            }
        });
        Button copy = Icons.with(new Button(I18n.t("results.copy")), Icon.COPY);
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(code.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        Button open = Icons.with(new Button(I18n.t("object.openInEditor")), Icon.SQL_EDITOR);
        open.setOnAction(e -> openSql.accept(code.getText()));
        state.getStyleClass().add("muted");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        ToolBar bar = new ToolBar(save, reload, copy, open, spacer, state);
        if (locked()) {
            bar.getItems().remove(save);
        }
        if (plugin.debugger().isPresent()
                && (node.kind() == deer.client.db.MetaKind.FUNCTION || node.kind() == deer.client.db.MetaKind.PROCEDURE)) {
            addDebug(bar);
        }
        setTop(bar);
        setCenter(new VirtualizedScrollPane<>(code));
        A11y.name(errors, I18n.t("objects.compileErrors"));
        errors.setPrefHeight(130);
        errors.setCellFactory(list -> {
            ListCell<CompileError> cell = new ListCell<>() {
                @Override
                protected void updateItem(CompileError error, boolean empty) {
                    super.updateItem(error, empty);
                    setText(empty || error == null ? null : error.line() == 0 ? error.text()
                            : I18n.t("objects.compileErrorAt", String.valueOf(error.line()),
                                    String.valueOf(Math.max(1, error.column())), error.text()));
                }
            };
            // Anche un secondo clic sulla stessa voce riporta alla riga.
            cell.setOnMouseClicked(e -> goTo(cell.getItem()));
            return cell;
        });
        errors.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                goTo(errors.getSelectionModel().getSelectedItem());
            }
        });
    }

    /** Porta il cursore dove il motore ha trovato l'errore, se ha detto dove. */
    private void goTo(CompileError error) {
        if (error == null || error.line() == 0 || error.line() > code.getParagraphs().size()) {
            return;
        }
        int line = error.line() - 1;
        code.moveTo(line, Math.min(Math.max(0, error.column() - 1), code.getParagraphLength(line)));
        code.requestFollowCaret();
        code.requestFocus();
    }

    private void highlight() {
        StyleSpans<Collection<String>> spans = SqlHighlighter.highlight(code.getText(), plugin.flavor());
        if (!isDirty()) {
            // Dopo una modifica le posizioni del motore non valgono più: resta solo l'elenco.
            for (CompileError error : errors.getItems()) {
                spans = underline(spans, error);
            }
        }
        code.setStyleSpans(0, spans);
    }

    private StyleSpans<Collection<String>> underline(StyleSpans<Collection<String>> spans, CompileError error) {
        if (error.line() == 0 || error.line() > code.getParagraphs().size()) {
            return spans;
        }
        int line = error.line() - 1;
        int length = code.getParagraphLength(line);
        int column = Math.min(Math.max(0, error.column() - 1), Math.max(0, length - 1));
        if (length == 0) {
            return spans;
        }
        int start = code.getAbsolutePosition(line, column);
        int end = code.getAbsolutePosition(line, length);
        StyleSpansBuilder<Collection<String>> mark = new StyleSpansBuilder<>();
        mark.add(List.of(), start);
        mark.add(List.of("sql-error"), end - start);
        mark.add(List.of(), code.getLength() - end);
        return spans.overlay(mark.create(), (a, b) -> {
            if (b.isEmpty() || a.containsAll(b)) {
                return a;
            }
            List<String> both = new java.util.ArrayList<>(a);
            both.addAll(b);
            return both;
        });
    }

    /** Chiede al motore se l'oggetto è rimasto con errori, e li mostra. */
    private void readErrors() {
        String shown = loaded;
        Fx.on(metadata.get().thenCompose(md -> md.read(c -> plugin.compileErrors(c, node, shown))), found -> {
            if (!shown.equals(loaded) || loading) {
                return;
            }
            errors.getItems().setAll(found);
            setBottom(found.isEmpty() ? null : errors);
            if (!code.getText().isEmpty()) {
                highlight();
            }
            updateState();
        }, e -> org.slf4j.LoggerFactory.getLogger(SourcePage.class)
                .warn("Errori di compilazione non letti: {}", e.getMessage()));
    }

    /** «Debug» e i punti di interruzione (F9 o clic sul margine); in PROD è spento, scorciatoie comprese. */
    private void addDebug(ToolBar bar) {
        Button debug = Icons.with(new Button(I18n.t("debug.start")), Icon.RUN);
        boolean forbidden = DebugLauncher.forbidden(profile) || profile.readOnly();
        debug.setDisable(forbidden);
        debug.setOnAction(e -> debug());
        bar.getItems().add(bar.getItems().indexOf(state) - 1, debug);
        if (forbidden) {
            return;
        }
        DebugGutter.install(code, line -> breakpoints.contains(line), this::toggleBreakpoint);
        code.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.F9) {
                toggleBreakpoint(code.getCurrentParagraph());
                e.consume();
            } else if (e.getCode() == javafx.scene.input.KeyCode.F5 && !e.isShiftDown()) {
                debug();
                e.consume();
            }
        });
    }

    private void toggleBreakpoint(int line) {
        breakpoints = DebugGutter.toggled(breakpoints, line);
        DebugGutter.refresh(code);
    }

    private void debug() {
        if (loading || gone) {
            return;
        }
        if (isDirty()) {
            Fx.info(I18n.t("debug.title"), I18n.t("debug.saveFirst"));
            return;
        }
        DebugLauncher.launch(app, getScene().getWindow(), profile, plugin, node, code.getText(), breakpoints);
    }

    /** Vero se il testo è diverso da quello letto dal database. */
    boolean isDirty() {
        return !loading && !code.getText().equals(loaded);
    }

    private CompletableFuture<DatabasePlugin.SourceDefinition> readDefinition() {
        // Il confronto prima del DROP vede anche il DDL ancora in sospeso nella sessione di scrittura.
        if (plugin.transactionalDdl() && plugin.replacesSourceByDrop(node.kind())) {
            return app.sessions().connect(profile).thenCompose(s -> s.sourceDefinition(node));
        }
        return metadata.get().thenCompose(md -> md.definition(node));
    }

    /** Legge la definizione dal database. */
    void load() {
        loading = true;
        errors.getItems().clear();
        setBottom(null);
        breakpoints.clear();
        code.replaceText("-- " + I18n.t("nav.loading"));
        Fx.on(readDefinition(), read -> {
            definition = read;
            String text = read.text();
            loaded = text == null ? "" : text.strip() + "\n";
            code.replaceText(loaded);
            code.moveTo(0);
            loading = false;
            updateState();
            readErrors();
        }, e -> {
            loaded = SqlComment.text("✗ " + Fx.message(e));
            code.replaceText(loaded);
            loading = false;
            updateState();
        });
    }

    private void updateState() {
        boolean dirty = isDirty();
        save.setDisable(!dirty || saving || gone);
        state.setText(gone ? I18n.t("objects.sourceGone") : dirty ? I18n.t("objects.sourceModified")
                : errors.getItems().isEmpty() ? "" : I18n.t("objects.sourceInvalid", errors.getItems().size()));
    }

    /** L'oggetto non c'è più con questo nome: il testo resta da copiare, e «Salva» e «Aggiorna» si spengono. */
    void objectGone() {
        gone = true;
        reload.setDisable(true);
        updateState();
    }

    private void save() {
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("ddl")) {
            return;
        }
        String text = code.getText();
        String sql;
        try {
            sql = plugin.replaceSourceSql(node, text);
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("objects.sourceTitle"), e);
            return;
        }
        if (!plugin.replacesSourceByDrop(node.kind())) {
            // Più definizioni insieme: tutto o niente, dove il motore lo permette.
            show(SqlActionDialog.Request.of(title(), header(), sql).whole(plugin.transactionalDdl()));
            return;
        }
        // Prima di togliere l'oggetto serve la definizione attuale. Senza DDL transazionale, quella già caricata
        // può servire a recuperare un oggetto tolto da un salvataggio precedente.
        DatabasePlugin.SourceDefinition before = definition;
        saving(true);
        var current = readDefinition();
        if (!plugin.transactionalDdl()) {
            current = current.exceptionally(e -> before);
        }
        Fx.on(current, original -> {
            saving(false);
            DatabasePlugin.SourceSwap swap;
            try {
                swap = plugin.sourceSwap(node, text, original).orElseThrow();
            } catch (IllegalArgumentException e) {
                Fx.error(I18n.t("objects.sourceTitle"), e);
                return;
            }
            show(SqlActionDialog.Request.swap(title(), header(), swap));
        }, e -> {
            saving(false);
            Fx.error(I18n.t("objects.sourceTitle"), e);
        });
    }

    /** Durante l'attesa non si scrive, non si salva di nuovo e non si ricarica: si perderebbe ciò che cambia. */
    private void saving(boolean on) {
        saving = on;
        code.setEditable(!on && !locked());
        reload.setDisable(on || gone);
        updateState();
    }

    private String title() {
        return I18n.t("objects.sourceTitle");
    }

    private String header() {
        return I18n.t("objects.saveSourceHeader", node.qualifiedName());
    }

    private void show(SqlActionDialog.Request request) {
        SqlActionDialog.show(app, profile, request, openSql, () -> {
            load();
            saved.run();
        });
    }
}
