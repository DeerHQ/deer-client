package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.debug.DebugGutter;
import deer.client.app.debug.DebugLauncher;
import deer.client.app.editor.CodeAssist;
import deer.client.app.editor.SqlHighlighter;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.PlainCodeArea;
import deer.client.app.widgets.CompletionPopup;
import deer.client.core.ConnectionProfile;
import deer.client.db.CompileError;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.engine.MetadataService;
import deer.client.sql.CodeStructure;
import deer.client.sql.RoutineSignature;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.scene.control.Button;
import javafx.animation.PauseTransition;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.control.ToolBar;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.fxmisc.richtext.event.MouseOverTextEvent;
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
    /** Un testo da salvare da solo: tutto l'oggetto, oppure la specifica o il corpo. */
    private static final class Part {
        private final CodeArea code;
        private final CodeAssist assist = new CodeAssist();
        private CompletionPopup completion;
        private String loaded = "";
        /** Le righe, da 0, con un punto di interruzione. */
        private java.util.Set<Integer> breakpoints = new java.util.HashSet<>();

        private Part(CodeArea code) {
            this.code = code;
        }
    }

    /** Un errore di compilazione e la parte in cui sta, con la riga contata da lì. */
    private record Found(Part part, CompileError error) {}

    private final List<Part> parts = new ArrayList<>();
    private final TabPane tabs = new TabPane();
    private final SplitPane split = new SplitPane();
    private final CodeOutline outline = new CodeOutline(this::jump);
    private final Label signature = new Label();
    private deer.client.app.editor.RoutineCatalog server;
    private final PauseTransition analyze = new PauseTransition(javafx.util.Duration.millis(300));
    private final Tooltip hover = new Tooltip();
    private final Button swapPart = new Button(I18n.t("code.specBody"));
    private final Label state = new Label();
    private final deer.client.app.repo.WorkingBanner banner;
    private final Button save = Icons.with(new Button(I18n.t("objects.saveSource")), Icon.SAVE);
    private final Button reload = Icons.with(new Button(I18n.t("nav.refresh")), Icon.REFRESH);
    private final ListView<Found> errors = new ListView<>();
    private DatabasePlugin.SourceDefinition definition = DatabasePlugin.SourceDefinition.of("");
    private boolean loading;
    /** Vero mentre si rilegge la definizione prima di salvare: il testo da salvare è già preso. */
    private boolean saving;
    /** Vero se l'oggetto è stato eliminato o rinominato mentre qui c'era un testo non salvato. */
    private boolean gone;

    /** Sola lettura, o un altro database: il testo salvato senza database andrebbe in quello del profilo. */
    private boolean locked() {
        return profile.readOnly() || plugin.inOtherDatabase(profile, node);
    }

    SourcePage(AppContext app, ConnectionProfile profile, MetaNode node, DatabasePlugin plugin,
            Supplier<CompletableFuture<MetadataService>> metadata, Consumer<String> openSql, Runnable saved) {
        this.app = app;
        this.profile = profile;
        this.node = node;
        this.server = new deer.client.app.editor.RoutineCatalog(app, profile, this::serverLoaded);
        this.plugin = plugin;
        this.metadata = metadata;
        this.openSql = openSql;
        this.saved = saved;
        getStyleClass().add("object-source");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> {
            updateState();
            analyze.playFromStart();
        });
        analyze.setOnFinished(e -> outline.show(structure().roots()));
        signature.getStyleClass().add("mono");
        save.setOnAction(e -> save());
        save.setDisable(true);
        reload.setOnAction(e -> {
            if (!isDirty() || Fx.confirm(I18n.t("objects.sourceTitle"), I18n.t("objects.discardSource"))) {
                load(false);
            }
        });
        Button copy = Icons.with(new Button(I18n.t("results.copy")), Icon.COPY);
        copy.setOnAction(e -> {
            ClipboardContent c = new ClipboardContent();
            c.putString(current().code.getText());
            Clipboard.getSystemClipboard().setContent(c);
        });
        Button open = Icons.with(new Button(I18n.t("object.openInEditor")), Icon.SQL_EDITOR);
        open.setOnAction(e -> openSql.accept(current().code.getText()));
        state.getStyleClass().add("muted");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        swapPart.setTooltip(new Tooltip("F4"));
        swapPart.setOnAction(e -> swapPart());
        Button declaration = new Button(I18n.t("code.declaration"));
        declaration.setTooltip(new Tooltip("F12"));
        declaration.setOnAction(e -> goToDeclaration(current(), current().code.getCaretPosition()));
        ToolBar bar = new ToolBar(save, reload, copy, open, declaration, swapPart, spacer, state);
        if (plugin.flavor().slashTerminator() && !locked()) {
            bar.getItems().add(bar.getItems().indexOf(spacer),
                    RefactorMenu.button(() -> current().code, plugin.flavor()));
        }
        if (locked()) {
            bar.getItems().remove(save);
        } else if (plugin.supportsCompileOptions(node.kind())) {
            Button compile = new Button(I18n.t("code.compile"));
            compile.setOnAction(e -> compile());
            bar.getItems().add(5, compile);
        }
        if (debuggable()) {
            Button debug = Icons.with(new Button(I18n.t("debug.start")), Icon.RUN);
            debug.setDisable(debugForbidden());
            debug.setOnAction(e -> debug());
            bar.getItems().add(bar.getItems().indexOf(state) - 1, debug);
        }
        banner = new deer.client.app.repo.WorkingBanner(app, profile, node);
        setTop(new VBox(bar, banner));
        setUpErrors();
        setBottom(new VBox(errors, signature));
        addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.F4 && parts.size() > 1 && !e.isShortcutDown()) {
                swapPart();
                e.consume();
            }
        });
        split.getItems().addAll(outline, new VBox());
        split.setDividerPositions(0.25);
        SplitPane.setResizableWithParent(outline, false);
        setCenter(split);
        layoutParts(1);
    }

    private Part newPart() {
        CodeArea code = A11y.name(deer.client.app.QuietCaret.install(new PlainCodeArea()), I18n.t("access.sourceCode"));
        Part part = new Part(code);
        code.getStyleClass().add("sql-editor");
        code.setParagraphGraphicFactory(LineNumberFactory.get(code));
        code.setEditable(!locked());
        code.textProperty().addListener((o, a, b) -> {
            if (!b.isEmpty()) {
                highlight(part);
            }
            updateState();
            analyze.playFromStart();
        });
        code.caretPositionProperty().addListener((o, a, b) -> showSignature(part));
        part.completion = new CompletionPopup(code);
        part.completion.setProvider(caret -> {
            var out = new java.util.ArrayList<>(part.assist.completions(code.getText(), plugin.flavor(), caret));
            out.addAll(server.completions(part.assist.structure(code.getText(), plugin.flavor()), code.getText(),
                    caret, here(), java.util.List.of()));
            return out;
        });
        code.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.SPACE && e.isControlDown() && !locked()) {
                part.completion.show();
                e.consume();
            } else if (e.getCode() == KeyCode.F12) {
                goToDeclaration(part, code.getCaretPosition());
                e.consume();
            }
        });
        code.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.isShortcutDown()) {
                var hit = code.hit(e.getX(), e.getY());
                if (goToDeclaration(part, hit.getCharacterIndex().orElse(hit.getInsertionIndex()))) {
                    e.consume();
                }
            }
        });
        if (debuggable() && !debugForbidden()) {
            addBreakpoints(part);
        }
        code.setMouseOverTextDelay(Duration.ofMillis(600));
        code.addEventHandler(MouseOverTextEvent.MOUSE_OVER_TEXT_BEGIN, e -> part.assist
                .hover(code.getText(), plugin.flavor(), e.getCharacterIndex()).ifPresent(text -> {
                    hover.setText(text);
                    hover.show(code, e.getScreenPosition().getX() + 8, e.getScreenPosition().getY() + 12);
                }));
        code.addEventHandler(MouseOverTextEvent.MOUSE_OVER_TEXT_END, e -> hover.hide());
        return part;
    }

    /** L'elenco degli errori di compilazione, sotto il testo; nascosto finché è vuoto. */
    private void setUpErrors() {
        A11y.name(errors, I18n.t("objects.compileErrors"));
        errors.setPrefHeight(130);
        errors.setCellFactory(list -> {
            ListCell<Found> cell = new ListCell<>() {
                @Override
                protected void updateItem(Found found, boolean empty) {
                    super.updateItem(found, empty);
                    setText(empty || found == null ? null : describe(found));
                }
            };
            // Anche un secondo clic sulla stessa voce riporta alla riga.
            cell.setOnMouseClicked(e -> goTo(cell.getItem()));
            return cell;
        });
        errors.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                goTo(errors.getSelectionModel().getSelectedItem());
            }
        });
        showErrors(List.of());
    }

    private String describe(Found found) {
        CompileError error = found.error();
        if (error.line() == 0) {
            return error.text();
        }
        String at = I18n.t("objects.compileErrorAt", String.valueOf(error.line()),
                String.valueOf(Math.max(1, error.column())), error.text());
        return parts.size() < 2 ? at
                : I18n.t(parts.indexOf(found.part()) == 0 ? "code.spec" : "code.body") + " · " + at;
    }

    private void showErrors(List<Found> found) {
        errors.getItems().setAll(found);
        errors.setVisible(!found.isEmpty());
        errors.setManaged(!found.isEmpty());
    }

    /** Porta il cursore dove il motore ha trovato l'errore, se ha detto dove. */
    private void goTo(Found found) {
        if (found == null || found.error().line() == 0
                || found.error().line() > found.part().code.getParagraphs().size()) {
            return;
        }
        if (parts.size() > 1) {
            tabs.getSelectionModel().select(parts.indexOf(found.part()));
        }
        CodeArea code = found.part().code;
        int line = found.error().line() - 1;
        code.moveTo(line, Math.min(Math.max(0, found.error().column() - 1), code.getParagraphLength(line)));
        code.requestFollowCaret();
        code.requestFocus();
    }

    private void highlight(Part part) {
        StyleSpans<Collection<String>> spans = SqlHighlighter.highlight(part.code.getText(), plugin.flavor());
        if (!dirty(part)) {
            // Dopo una modifica le posizioni del motore non valgono più: resta solo l'elenco.
            for (Found found : errors.getItems()) {
                if (found.part() == part) {
                    spans = underline(part.code, spans, found.error());
                }
            }
        }
        part.code.setStyleSpans(0, spans);
    }

    private static StyleSpans<Collection<String>> underline(CodeArea code, StyleSpans<Collection<String>> spans,
            CompileError error) {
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
            List<String> both = new ArrayList<>(a);
            both.addAll(b);
            return both;
        });
    }

    /** Il testo letto dal database, con le parti una dopo l'altra. */
    private String loadedText() {
        return parts.stream().map(p -> p.loaded).collect(java.util.stream.Collectors.joining());
    }

    /** Chiede al motore se l'oggetto è rimasto con errori, e li mostra sulla parte giusta. */
    private void readErrors() {
        String shown = loadedText();
        Fx.on(metadata.get().thenCompose(md -> md.read(c -> plugin.compileErrors(c, node, shown))), found -> {
            if (loading || !shown.equals(loadedText())) {
                return;
            }
            showErrors(found.stream().map(this::locate).toList());
            for (Part part : parts) {
                if (!part.code.getText().isEmpty()) {
                    highlight(part);
                }
            }
            updateState();
        }, e -> org.slf4j.LoggerFactory.getLogger(SourcePage.class)
                .warn("Errori di compilazione non letti: {}", e.getMessage()));
    }

    /** Dalla riga nel testo intero alla parte che la contiene, con la riga contata da lì. */
    private Found locate(CompileError error) {
        int line = error.line();
        for (Part part : parts) {
            int lines = (int) part.loaded.chars().filter(c -> c == '\n').count();
            if (line <= lines || part == parts.getLast()) {
                return new Found(part, new CompileError(line, error.column(), error.text()));
            }
            line -= lines;
        }
        return new Found(parts.getFirst(), error);
    }

    private boolean debuggable() {
        return plugin.debugger().isPresent()
                && (node.kind() == deer.client.db.MetaKind.FUNCTION || node.kind() == deer.client.db.MetaKind.PROCEDURE
                        || node.triggerTable() != null
                        || node.kind() == deer.client.db.MetaKind.PACKAGE
                                && plugin.debugger().get().debugsPackages());
    }

    private boolean debugForbidden() {
        return DebugLauncher.forbidden(profile) || profile.readOnly();
    }

    /** I punti di interruzione di una parte (F9 o clic sul margine); in PROD sono spenti, scorciatoie comprese. */
    private void addBreakpoints(Part part) {
        DebugGutter.install(part.code, line -> part.breakpoints.contains(line), line -> toggleBreakpoint(part, line));
        part.code.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.F9) {
                toggleBreakpoint(part, part.code.getCurrentParagraph());
                e.consume();
            } else if (e.getCode() == KeyCode.F5 && !e.isShiftDown()) {
                debug();
                e.consume();
            }
        });
    }

    private static void toggleBreakpoint(Part part, int line) {
        part.breakpoints = DebugGutter.toggled(part.breakpoints, line);
        DebugGutter.refresh(part.code);
    }

    private void debug() {
        if (loading || gone) {
            return;
        }
        if (isDirty()) {
            Fx.info(I18n.t("debug.title"), I18n.t("debug.saveFirst"));
            return;
        }
        Part part = current();
        DebugLauncher.launch(app, getScene().getWindow(), profile, plugin, node, part.code.getText(),
                part.breakpoints);
    }

    /** Un'area sola, o le due schede di specifica e corpo. */
    private void layoutParts(int count) {
        if (parts.size() == count) {
            return;
        }
        parts.clear();
        tabs.getTabs().clear();
        for (int i = 0; i < count; i++) {
            parts.add(newPart());
        }
        double divider = split.getDividerPositions()[0];
        if (count == 1) {
            split.getItems().set(1, new VirtualizedScrollPane<>(parts.getFirst().code));
        } else {
            tabs.getTabs().addAll(
                    new Tab(I18n.t("code.spec"), new VirtualizedScrollPane<>(parts.get(0).code)),
                    new Tab(I18n.t("code.body"), new VirtualizedScrollPane<>(parts.get(1).code)));
            split.getItems().set(1, tabs);
        }
        split.setDividerPositions(divider);
        swapPart.setVisible(count > 1);
        swapPart.setManaged(count > 1);
    }

    private Part current() {
        return parts.get(parts.size() > 1 ? Math.max(0, tabs.getSelectionModel().getSelectedIndex()) : 0);
    }

    private CodeStructure structure() {
        Part part = current();
        return part.assist.structure(part.code.getText(), plugin.flavor());
    }

    private void jump(CodeStructure.Node target) {
        moveTo(current().code, target.start());
    }

    private static void moveTo(CodeArea code, int offset) {
        code.moveTo(Math.min(offset, code.getLength()));
        code.showParagraphAtCenter(code.getCurrentParagraph());
        code.requestFocus();
    }

    private void serverLoaded() {
        if (!parts.isEmpty()) {
            showSignature(current());
        }
    }

    private void showSignature(Part part) {
        CodeArea code = part.code;
        int caret = Math.min(code.getCaretPosition(), code.getLength());
        String local = part.assist.signature(code.getText(), plugin.flavor(), caret);
        signature.setText(!local.isEmpty() ? local : server.signature(
                part.assist.structure(code.getText(), plugin.flavor()), caret, here(), java.util.List.of()));
    }

    private deer.client.app.editor.RoutineCatalog.Place here() {
        return new deer.client.app.editor.RoutineCatalog.Place(node.catalog(), node.schema());
    }

    private boolean goToDeclaration(Part part, int index) {
        var found = part.assist.structure(part.code.getText(), plugin.flavor()).declarationAt(index);
        found.ifPresent(n -> moveTo(part.code, n.start()));
        return found.isPresent();
    }

    /** Dalla specifica al corpo e viceversa, sulla stessa routine se c'è. */
    private void swapPart() {
        Part from = current();
        int caret = from.code.getCaretPosition();
        CodeStructure.Node here = null;
        for (CodeStructure.Node top : structure().roots()) {
            for (CodeStructure.Node n : top.children()) {
                if (n.routine() && n.start() <= caret) {
                    here = n;
                }
            }
        }
        tabs.getSelectionModel().select(1 - tabs.getSelectionModel().getSelectedIndex());
        Part to = current();
        String name = here == null ? null : here.name();
        for (CodeStructure.Node top : structure().roots()) {
            for (CodeStructure.Node n : top.children()) {
                if (n.name().equalsIgnoreCase(name)) {
                    moveTo(to.code, n.start());
                    return;
                }
            }
        }
        to.code.requestFocus();
    }

    /** Vero se un testo è diverso da quello letto dal database. */
    boolean isDirty() {
        return !loading && parts.stream().anyMatch(SourcePage::dirty);
    }

    private static boolean dirty(Part part) {
        return !part.code.getText().equals(part.loaded);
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
        load(false);
    }

    /** I testi come si mostrano: uno, o specifica e corpo. */
    private List<String> split(String text) {
        String all = text == null ? "" : text.strip() + "\n";
        return CodeStructure.specAndBody(all, plugin.flavor());
    }

    private void load(boolean keepEdits) {
        loading = true;
        banner.refresh();
        showErrors(List.of());
        if (!keepEdits) {
            parts.forEach(p -> p.breakpoints.clear());
            parts.forEach(p -> p.code.replaceText("-- " + I18n.t("nav.loading")));
        }
        Fx.on(readDefinition(), read -> {
            definition = read;
            List<String> texts = split(read.text());
            boolean same = texts.size() == parts.size();
            layoutParts(texts.size());
            for (int i = 0; i < texts.size(); i++) {
                Part part = parts.get(i);
                // Dopo aver salvato una parte, le modifiche non salvate dell'altra restano.
                if (keepEdits && same && dirty(part)) {
                    continue;
                }
                part.loaded = texts.get(i);
                part.breakpoints.clear();
                part.code.replaceText(part.loaded);
                part.code.moveTo(0);
            }
            loading = false;
            updateState();
            readErrors();
        }, e -> {
            layoutParts(1);
            Part part = parts.getFirst();
            part.loaded = SqlComment.text("✗ " + Fx.message(e));
            part.code.replaceText(part.loaded);
            loading = false;
            updateState();
        });
    }

    private void updateState() {
        boolean dirty = !loading && !parts.isEmpty() && dirty(current());
        save.setDisable(!dirty || saving || gone);
        state.setText(gone ? I18n.t("objects.sourceGone") : isDirty() ? I18n.t("objects.sourceModified")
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
        Part part = current();
        if (Callers.routine(node) && RoutineSignature.changed(part.loaded, part.code.getText(), plugin.flavor())) {
            // La firma cambia: si dice prima chi chiama l'oggetto.
            saving(true);
            Fx.on(Callers.describe(app, profile, plugin, node), callers -> {
                saving(false);
                save(part, header() + "\n" + callers);
            }, e -> {
                saving(false);
                Fx.error(I18n.t("objects.sourceTitle"), e);
            });
        } else {
            save(part, header());
        }
    }

    private void save(Part part, String header) {
        int index = parts.indexOf(part);
        String text = part.code.getText();
        boolean drop = plugin.replacesSourceByDrop(node.kind());
        // Prima si rilegge: per accorgersi di chi ha cambiato l'oggetto e, dove lo si toglie, per rimetterlo.
        // Senza DDL transazionale, quella già caricata serve a recuperare un oggetto tolto da un salvataggio.
        DatabasePlugin.SourceDefinition before = definition;
        saving(true);
        var current = readDefinition();
        if (drop && !plugin.transactionalDdl()) {
            current = current.exceptionally(e -> before);
        }
        Fx.on(current, original -> {
            saving(false);
            List<String> server = split(original.text());
            String now = server.size() == parts.size() ? server.get(index)
                    : original.text() == null ? "" : original.text();
            if (!now.strip().equals(part.loaded.strip()) && !overwrite(part, index, now, text)) {
                return;
            }
            try {
                if (drop) {
                    show(SqlActionDialog.Request.swap(title(), header,
                            plugin.sourceSwap(node, text, original).orElseThrow()), part);
                } else {
                    // Più definizioni insieme: tutto o niente, dove il motore lo permette.
                    show(SqlActionDialog.Request.of(title(), header, plugin.replaceSourceSql(node, text))
                            .whole(plugin.transactionalDdl()), part);
                }
            } catch (IllegalArgumentException e) {
                Fx.error(I18n.t("objects.sourceTitle"), e);
            }
        }, e -> {
            saving(false);
            Fx.error(I18n.t("objects.sourceTitle"), e);
        });
    }

    /** L'oggetto è cambiato sul server: si confronta e si sceglie. Vero se si salva comunque. */
    private boolean overwrite(Part part, int index, String server, String mine) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.initOwner(Fx.owner());
        alert.setTitle(title());
        alert.setHeaderText(I18n.t("code.changed"));
        alert.setResizable(true);
        HBox both = new HBox(8, side("code.changed.server", server), side("code.changed.mine", mine));
        alert.getDialogPane().setContent(both);
        ButtonType keep = new ButtonType(I18n.t("code.changed.overwrite"), ButtonBar.ButtonData.OTHER);
        ButtonType fresh = new ButtonType(I18n.t("code.changed.reload"), ButtonBar.ButtonData.OTHER);
        alert.getButtonTypes().setAll(keep, fresh, ButtonType.CANCEL);
        ButtonType chosen = alert.showAndWait().orElse(ButtonType.CANCEL);
        if (chosen == fresh && parts.indexOf(part) == index) {
            part.loaded = part.code.getText();
            load(true);
        }
        return chosen == keep;
    }

    private static VBox side(String key, String text) {
        TextArea area = A11y.name(new TextArea(text), I18n.t(key));
        area.setEditable(false);
        area.getStyleClass().add("mono");
        area.setPrefSize(420, 320);
        VBox.setVgrow(area, Priority.ALWAYS);
        VBox box = new VBox(4, new Label(I18n.t(key)), area);
        HBox.setHgrow(box, Priority.ALWAYS);
        return box;
    }

    /** Le opzioni di compilazione, con quelle del server come punto di partenza. */
    private void compile() {
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("ddl")) {
            return;
        }
        Fx.on(metadata.get().thenCompose(md -> md.compileSettings(node)), read -> {
            var now = read.orElse(new DatabasePlugin.CompileOptions(2, false, false, true, false));
            ComboBox<Integer> level = A11y.name(new ComboBox<>(), I18n.t("code.compile.level"));
            level.getItems().addAll(0, 1, 2, 3);
            level.setValue(now.optimizeLevel());
            CheckBox debug = new CheckBox(I18n.t("code.compile.debug"));
            debug.setSelected(now.debug());
            CheckBox warnings = new CheckBox(I18n.t("code.compile.warnings"));
            warnings.setSelected(now.warnings());
            CheckBox scope = new CheckBox(I18n.t("code.compile.plscope"));
            scope.setSelected(now.identifiers());
            CheckBox nativeCode = new CheckBox(I18n.t("code.compile.native"));
            nativeCode.setSelected(now.nativeCode());
            VBox form = new VBox(6, new Label(I18n.t("code.compile.level")), level, debug, warnings, scope,
                    nativeCode);
            SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("code.compile"),
                    node.qualifiedName(), form, () -> plugin.compileSql(node, new DatabasePlugin.CompileOptions(
                            level.getValue(), nativeCode.isSelected(), debug.isSelected(), warnings.isSelected(),
                            scope.isSelected())),
                    List.of(level.valueProperty(), debug.selectedProperty(), warnings.selectedProperty(),
                            scope.selectedProperty(), nativeCode.selectedProperty())), openSql, saved);
        }, e -> Fx.error(I18n.t("code.compile"), e));
    }

    /** Durante l'attesa non si scrive, non si salva di nuovo e non si ricarica: si perderebbe ciò che cambia. */
    private void saving(boolean on) {
        saving = on;
        parts.forEach(p -> p.code.setEditable(!on && !locked()));
        reload.setDisable(on || gone);
        updateState();
    }

    private String title() {
        return I18n.t("objects.sourceTitle");
    }

    private String header() {
        return I18n.t("objects.saveSourceHeader", node.qualifiedName());
    }

    private void show(SqlActionDialog.Request request, Part part) {
        SqlActionDialog.show(app, profile, request, openSql, () -> {
            part.loaded = part.code.getText();
            load(true);
            saved.run();
            banner.saved();
        });
    }
}
