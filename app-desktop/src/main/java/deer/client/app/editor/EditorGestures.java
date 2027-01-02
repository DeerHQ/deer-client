package deer.client.app.editor;

import javafx.application.Platform;
import java.util.concurrent.CompletableFuture;
import javafx.scene.layout.VBox;
import javafx.scene.control.TextArea;
import javafx.scene.control.ButtonBar;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.WritingPreferences;
import deer.client.app.widgets.CompletionPopup;
import deer.client.sql.SqlStatement;
import deer.client.sqltools.editing.CodeBlocks;
import deer.client.sqltools.editing.CodeStrings;
import deer.client.sqltools.editing.LineOps;
import deer.client.sqltools.editing.Substitutions;
import deer.client.sqltools.editing.TemplateParameters;
import deer.client.sqltools.editing.Wrapping;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javafx.event.Event;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.GridPane;
import org.fxmisc.richtext.CodeArea;

/**
 * I gesti di scrittura dell'editor: rientro, righe, blocchi (piegare, saltare, avvolgere), segnalibri,
 * macro, sostituzioni automatiche e copia come stringa. Ogni modifica del testo è un solo Annulla.
 */
final class EditorGestures {
    private static final String MATCH = "sql-bracket-match";
    /** Oltre, le funzioni che rileggono il testo a ogni gesto restano spente. */
    private static final int AUTOMATIC_LIMIT = 200_000;
    private static final int MAX_REPEAT = 1000;
    private static final Set<KeyCode> RECORDED = Set.of(KeyCode.UP, KeyCode.DOWN, KeyCode.LEFT, KeyCode.RIGHT,
            KeyCode.HOME, KeyCode.END, KeyCode.PAGE_UP, KeyCode.PAGE_DOWN, KeyCode.BACK_SPACE, KeyCode.DELETE,
            KeyCode.TAB, KeyCode.ENTER, KeyCode.ESCAPE);

    /** Un segnalibro: l'inizio della sua riga e il numero, 0 se non è numerato. */
    private static final class Bookmark {
        private int offset;
        private final int number;

        private Bookmark(int offset, int number) {
            this.offset = offset;
            this.number = number;
        }
    }

    private final SqlEditorTab tab;
    private final AppContext app;
    private final CodeArea code;
    private final EditorWriting writing;
    private final CompletionPopup completion;
    private final List<Bookmark> bookmarks = new ArrayList<>();
    private final List<KeyEvent> macro = new ArrayList<>();
    private final Map<String, SavedMacros.Macro> saved = new LinkedHashMap<>();
    private final SavedMacros savedStore;
    private boolean recording;
    private boolean replaying;
    /** I segni di un testo che sta ancora entrando nell'editor. */
    private String pending;
    private List<int[]> marked = List.of();
    private List<CodeBlocks.Block> blocks = List.of();
    private String blocksText = "";

    EditorGestures(SqlEditorTab tab, AppContext app, CodeArea code, EditorWriting writing,
            CompletionPopup completion) {
        this.tab = tab;
        this.app = app;
        this.code = code;
        this.writing = writing;
        this.completion = completion;
        TemplateLibrary.acceptDrops(code, writing);
        TableAliases.load(app);
        savedStore = new SavedMacros(app.platform().directories().config());
        CompletableFuture.supplyAsync(savedStore::read).thenAccept(read -> Platform.runLater(() -> saved.putAll(read)));
        code.addEventFilter(KeyEvent.ANY, this::record);
        code.addEventFilter(KeyEvent.KEY_PRESSED, this::keys);
        code.addEventFilter(KeyEvent.KEY_TYPED, this::typed);
        code.plainTextChanges().subscribe(c -> moveBookmarks(c.getPosition(), c.getRemoved().length(),
                c.getInserted().length()));
        // Il cursore non resta mai in una riga nascosta: ciò che si tocca si vede.
        code.currentParagraphProperty().addListener((o, a, line) -> javafx.application.Platform.runLater(
                () -> unfold(code.getCurrentParagraph(), code.getCurrentParagraph())));
    }

    private WritingPreferences prefs() {
        return WritingPreferences.load(app.platform().directories().config());
    }

    // --- Tasti -----------------------------------------------------------------------------------

    private void keys(KeyEvent e) {
        if (e.isConsumed() || completion.isShowing()) {
            return;
        }
        for (SavedMacros.Macro m : saved.values()) {
            if (!recording && !replaying && !m.shortcut().isEmpty() && is(m.shortcut(), e)) {
                e.consume();
                run(m);
                return;
            }
        }
        if (is("Shortcut+Alt+R", e)) {
            toggleRecording();
        } else if (is("Shortcut+Alt+P", e)) {
            replay();
        } else if (is("Shortcut+Alt+M", e)) {
            TemplateLibrary.show(app, code, writing, tab.plugin());
        } else if (is("Alt+Up", e)) {
            move(true);
        } else if (is("Alt+Down", e)) {
            move(false);
        } else if (is("Alt+Shift+Down", e)) {
            duplicate();
        } else if (is("Shortcut+Alt+W", e)) {
            wrap();
        } else if (is("Shortcut+Shift+B", e)) {
            jumpBlock();
        } else if (is("Shortcut+Alt+J", e)) {
            toggleFold();
        } else if (is("Shortcut+Alt+U", e) && app.platform().os() != deer.client.platform.OperatingSystem.LINUX) {
            unfoldAll();
        } else if (is("Shortcut+F2", e)) {
            toggleBookmark(0);
        } else if (is("F4", e)) {
            nextBookmark(true);
        } else if (is("Shift+F4", e)) {
            nextBookmark(false);
        } else if (e.isShortcutDown() && !e.isShiftDown() && e.getCode().isDigitKey()
                && !e.getCode().isKeypadKey() && !e.getText().equals("0")) {
            int n = e.getCode().getName().charAt(0) - '0';
            if (n < 1 || n > 9) {
                return;
            }
            if (e.isAltDown()) {
                toggleBookmark(n);
            } else {
                jumpBookmark(n);
            }
        } else if (e.getCode() == KeyCode.TAB && !e.isShortcutDown() && !e.isAltDown() && code.isEditable()
                && !writing.snippetActive() && (e.isShiftDown() || code.getSelectedText().indexOf('\n') >= 0)) {
            indent(!e.isShiftDown());
        } else if (e.getCode() == KeyCode.ENTER && !e.isShortcutDown() && !e.isAltDown() && !e.isShiftDown()
                && code.isEditable()) {
            substitute();
            if (!prefs().autoIndent()) {
                return;
            }
            String text = code.getText();
            apply(LineOps.newline(text, code.getSelection().getStart(), code.getSelection().getEnd(),
                    text.length() > AUTOMATIC_LIMIT ? null : tab.flavor()));
            code.requestFollowCaret();
        } else {
            return;
        }
        e.consume();
    }

    private static boolean is(String combination, KeyEvent e) {
        return KeyCombination.keyCombination(combination).match(e);
    }

    private void typed(KeyEvent e) {
        if (!e.isConsumed() && !e.isShortcutDown() && e.getCharacter().length() == 1
                && " (;,".indexOf(e.getCharacter().charAt(0)) >= 0) {
            substitute();
        }
    }

    private void substitute() {
        List<String> rules = prefs().replacements();
        if (rules.isEmpty() || !code.isEditable() || !code.getSelectedText().isEmpty()
                || code.getLength() > AUTOMATIC_LIMIT) {
            return;
        }
        Substitutions.at(code.getText(), code.getCaretPosition(), rules, tab.flavor()).ifPresent(this::apply);
    }

    /** Applica una modifica come un passo solo di Annulla. */
    private void apply(LineOps.Edit edit) {
        if (edit == null || !code.isEditable()) {
            return;
        }
        if (!replaying) {
            code.getUndoManager().preventMerge();
        }
        code.replaceText(edit.start(), edit.end(), edit.replacement());
        code.selectRange(edit.selectionStart(), edit.selectionEnd());
        if (!replaying) {
            code.getUndoManager().preventMerge();
        }
    }

    // --- Righe e blocchi -------------------------------------------------------------------------

    void indent(boolean in) {
        String text = code.getText();
        int from = code.getSelection().getStart();
        int to = code.getSelection().getEnd();
        apply(in ? LineOps.indent(text, from, to) : LineOps.outdent(text, from, to));
    }

    void move(boolean up) {
        apply(LineOps.move(code.getText(), code.getSelection().getStart(), code.getSelection().getEnd(), up));
        code.requestFollowCaret();
    }

    void duplicate() {
        apply(LineOps.duplicate(code.getText(), code.getSelection().getStart(), code.getSelection().getEnd()));
        code.requestFollowCaret();
    }

    void wrap() {
        List<Wrapping.Wrap> offered = Wrapping.forFlavor(tab.flavor());
        ChoiceDialog<Wrapping.Wrap> dialog = new ChoiceDialog<>(offered.getFirst(), offered);
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("gestures.wrap"));
        dialog.setHeaderText(I18n.t("gestures.wrap.header"));
        dialog.showAndWait().ifPresent(w -> apply(Wrapping.apply(code.getText(), code.getSelection().getStart(),
                code.getSelection().getEnd(), w)));
    }

    private List<CodeBlocks.Block> blocks() {
        String text = code.getText();
        if (!text.equals(blocksText)) {
            blocksText = text;
            blocks = CodeBlocks.find(text, tab.flavor());
        }
        return blocks;
    }

    void jumpBlock() {
        CodeBlocks.jump(blocks(), code.getCaretPosition()).ifPresent(at -> {
            code.moveTo(at);
            code.requestFollowCaret();
        });
    }

    /** Evidenzia l'apertura e la chiusura del blocco sotto il cursore. */
    void paintBlock() {
        int length = code.getLength();
        for (int[] r : marked) {
            if (r[1] <= length) {
                restyle(r[0], r[1], false);
            }
        }
        marked = List.of();
        int caret = code.getCaretPosition();
        if (length > AUTOMATIC_LIMIT / 2 || !prefs().blockMatch() || !code.getText(Math.max(0, caret - 1),
                Math.min(length, caret + 1)).chars().anyMatch(Character::isLetter)) {
            return;
        }
        CodeBlocks.at(blocks(), caret).ifPresent(b -> {
            marked = List.of(new int[] {b.openStart(), b.openEnd()}, new int[] {b.closeStart(), b.closeEnd()});
            marked.forEach(r -> restyle(r[0], r[1], true));
        });
    }

    private void restyle(int from, int to, boolean add) {
        for (int i = from; i < to; i++) {
            List<String> styles = new ArrayList<>(code.getStyleOfChar(i));
            boolean changed = add ? styles.add(MATCH) : styles.remove(MATCH);
            if (changed) {
                code.setStyle(i, i + 1, styles);
            }
        }
    }

    // --- Piegare ---------------------------------------------------------------------------------

    boolean folded(int line) {
        return line + 1 < code.getParagraphs().size() && code.isFolded(line + 1) && !code.isFolded(line);
    }

    private List<CodeBlocks.Fold> folds() {
        List<int[]> statements = tab.script().model().statements().stream()
                .map(s -> new int[] {s.start(), s.end()}).toList();
        return CodeBlocks.folds(code.getText(), tab.flavor(), statements);
    }

    /** Apre la piega della riga del cursore, o chiude il blocco più piccolo che la contiene. */
    void toggleFold() {
        int line = code.getCurrentParagraph();
        if (folded(line)) {
            code.unfoldParagraphs(line);
        } else {
            folds().stream().filter(f -> f.first() <= line && f.last() >= line)
                    .min(java.util.Comparator.comparingInt((CodeBlocks.Fold f) -> -f.first())
                            .thenComparingInt(CodeBlocks.Fold::last))
                    .ifPresent(f -> {
                        code.moveTo(f.first(), 0);
                        code.foldParagraphs(f.first(), f.last());
                    });
        }
        tab.refreshGutter();
    }

    void unfold(int first, int last) {
        int end = Math.min(last, code.getParagraphs().size() - 1);
        boolean changed = false;
        for (int line = Math.max(0, first); line <= end; line++) {
            if (code.isFolded(line)) {
                int header = line;
                while (header > 0 && code.isFolded(header)) {
                    header--;
                }
                code.unfoldParagraphs(header);
                changed = true;
            }
        }
        if (changed) {
            tab.refreshGutter();
        }
    }

    void unfoldAll() {
        unfold(0, code.getParagraphs().size() - 1);
    }

    /** Rende visibile ciò che sta per essere eseguito. */
    void reveal(List<SqlStatement> statements) {
        for (SqlStatement s : statements) {
            if (s.end() <= code.getLength()) {
                unfold(paragraph(s.start()), paragraph(s.end()));
            }
        }
    }

    // --- Segnalibri ------------------------------------------------------------------------------

    private int paragraph(int offset) {
        return code.offsetToPosition(offset, org.fxmisc.richtext.model.TwoDimensional.Bias.Forward).getMajor();
    }

    private void moveBookmarks(int at, int removed, int inserted) {
        for (Bookmark b : bookmarks) {
            if (b.offset >= at + removed && (removed > 0 || b.offset >= at)) {
                b.offset += inserted - removed;
            } else if (b.offset > at) {
                b.offset = at;
            }
        }
    }

    private Optional<Bookmark> bookmarkOn(int line) {
        return bookmarks.stream().filter(b -> paragraph(Math.min(b.offset, code.getLength())) == line).findFirst();
    }

    /** Il segno nel margine della riga, o vuoto. */
    String gutterMark(int line) {
        String mark = bookmarkOn(line).map(b -> b.number == 0 ? "◆" : Integer.toString(b.number)).orElse("");
        return folded(line) ? mark + "▸" : mark;
    }

    void toggleBookmark(int number) {
        int line = code.getCurrentParagraph();
        Optional<Bookmark> here = bookmarkOn(line);
        here.ifPresent(bookmarks::remove);
        if (number > 0) {
            bookmarks.removeIf(b -> b.number == number);
        }
        if (here.isEmpty() || here.get().number != number) {
            bookmarks.add(new Bookmark(code.getAbsolutePosition(line, 0), number));
        }
        tab.refreshGutter();
        tab.markedChanged();
    }

    private void jumpBookmark(int number) {
        bookmarks.stream().filter(b -> b.number == number).findFirst()
                .ifPresent(b -> goTo(paragraph(Math.min(b.offset, code.getLength()))));
    }

    void nextBookmark(boolean forward) {
        List<Integer> lines = bookmarks.stream().map(b -> paragraph(Math.min(b.offset, code.getLength())))
                .sorted().toList();
        if (lines.isEmpty()) {
            return;
        }
        int now = code.getCurrentParagraph();
        goTo(forward ? lines.stream().filter(l -> l > now).findFirst().orElse(lines.getFirst())
                : lines.reversed().stream().filter(l -> l < now).findFirst().orElse(lines.getLast()));
    }

    private void goTo(int line) {
        code.moveTo(line, 0);
        code.requestFollowCaret();
    }

    /** Segnalibri ({@code b3=1}) e pieghe ({@code f3-8}), da conservare con la scheda. */
    String marks() {
        if (pending != null) {
            return pending;
        }
        List<String> out = new ArrayList<>();
        for (Bookmark b : bookmarks) {
            out.add("b" + paragraph(Math.min(b.offset, code.getLength())) + "=" + b.number);
        }
        int lines = code.getParagraphs().size();
        for (int line = 0; line < lines; line++) {
            if (folded(line)) {
                int last = line;
                while (last + 1 < lines && code.isFolded(last + 1)) {
                    last++;
                }
                out.add("f" + line + "-" + last);
            }
        }
        return String.join(";", out);
    }

    void restore(String marks) {
        pending = marks == null || marks.isEmpty() ? null : marks;
        if (!tab.loading()) {
            loaded();
        }
    }

    /** Il testo è entrato tutto: si rimettono i segni. */
    void loaded() {
        if (pending == null) {
            return;
        }
        int lines = code.getParagraphs().size();
        for (String mark : pending.split(";")) {
            try {
                String[] parts = mark.substring(1).split("[=-]");
                int line = Integer.parseInt(parts[0]);
                int value = Integer.parseInt(parts[1]);
                if (line < 0 || line >= lines) {
                    continue;
                }
                if (mark.startsWith("b")) {
                    bookmarks.add(new Bookmark(code.getAbsolutePosition(line, 0), value));
                } else if (value > line && value < lines) {
                    code.foldParagraphs(line, value);
                }
            } catch (RuntimeException e) {
                // Un segno scritto male si salta: gli altri restano.
                org.slf4j.LoggerFactory.getLogger(EditorGestures.class).debug("segno ignorato: {}", mark, e);
            }
        }
        pending = null;
        tab.refreshGutter();
    }

    // --- Macro -----------------------------------------------------------------------------------

    /** Si registrano solo tasti che scrivono o muovono: nessuna scorciatoia che esegua qualcosa. */
    private void record(KeyEvent e) {
        if (!recording || replaying) {
            return;
        }
        if (e.getEventType() == KeyEvent.KEY_TYPED) {
            if (!e.isShortcutDown() && !e.isMetaDown() && (!e.isControlDown() || e.isAltDown())) {
                macro.add(e);
            }
        } else if (e.getEventType() == KeyEvent.KEY_PRESSED && RECORDED.contains(e.getCode())
                && !(e.getCode() == KeyCode.ENTER && (e.isShortcutDown() || e.isAltDown() || e.isControlDown()))) {
            macro.add(e);
        }
    }

    void toggleRecording() {
        recording = !recording;
        if (recording) {
            macro.clear();
        }
        writing.message(I18n.t(recording ? "gestures.macro.recording" : "gestures.macro.recorded"));
    }

    void replay() {
        if (recording || macro.isEmpty()) {
            writing.message(I18n.t("gestures.macro.none"));
            return;
        }
        TextInputDialog dialog = new TextInputDialog("1");
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("gestures.macro.replay"));
        dialog.setHeaderText(I18n.t("gestures.macro.times", MAX_REPEAT));
        dialog.showAndWait().ifPresent(answer -> {
            try {
                replay(Math.clamp(Integer.parseInt(answer.strip()), 1, MAX_REPEAT));
            } catch (NumberFormatException e) {
                writing.message(I18n.t("gestures.macro.times", MAX_REPEAT));
            }
        });
    }

    void replay(int times) {
        completion.hide();
        replaying = true;
        try {
            writing.oneStep(() -> {
                for (int i = 0; i < times; i++) {
                    for (KeyEvent event : List.copyOf(macro)) {
                        Event.fireEvent(code, event.copyFor(code, code));
                    }
                }
            });
        } finally {
            replaying = false;
        }
        code.requestFollowCaret();
    }

    private void run(SavedMacros.Macro m) {
        macro.clear();
        macro.addAll(m.keys());
        replay(1);
    }

    /** Salva l'ultima macro registrata con un nome e, se si vuole, una scorciatoia. */
    private void saveMacro() {
        if (recording || macro.isEmpty()) {
            writing.message(I18n.t("gestures.macro.none"));
            return;
        }
        TextField name = new TextField();
        TextField shortcut = new TextField();
        shortcut.setPromptText("Shortcut+Alt+1");
        GridPane form = new GridPane(8, 8);
        form.addRow(0, new Label(I18n.t("gestures.macro.name")), name);
        form.addRow(1, new Label(I18n.t("gestures.macro.shortcut")), shortcut);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("gestures.macro.save"));
        dialog.getDialogPane().setContent(form);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK || name.getText().isBlank()) {
            return;
        }
        String keys = shortcut.getText().strip();
        if (!keys.isEmpty() && !validShortcut(keys)) {
            writing.message(I18n.t("gestures.macro.badShortcut"));
            return;
        }
        saved.put(name.getText().strip(), new SavedMacros.Macro(name.getText().strip(), keys, List.copyOf(macro)));
        store();
    }

    /** Senza Ctrl, Cmd o Alt la scorciatoia ruberebbe un tasto che scrive. */
    private static boolean validShortcut(String keys) {
        try {
            KeyCombination.keyCombination(keys);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return keys.matches("(?i).*(Shortcut|Ctrl|Alt|Meta)\\+.*");
    }

    private void store() {
        List<SavedMacros.Macro> all = List.copyOf(saved.values());
        Fx.on(CompletableFuture.runAsync(() -> savedStore.write(all)), v -> { },
                e -> writing.message(Fx.message(e)));
    }

    private void savedMacros() {
        if (saved.isEmpty()) {
            writing.message(I18n.t("gestures.macro.noSaved"));
            return;
        }
        List<SavedMacros.Macro> all = List.copyOf(saved.values());
        ChoiceDialog<SavedMacros.Macro> dialog = new ChoiceDialog<>(all.getFirst(), all);
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("gestures.macro.saved"));
        dialog.setHeaderText(null);
        ButtonType delete = new ButtonType(I18n.t("gestures.macro.delete"), ButtonBar.ButtonData.LEFT);
        dialog.getDialogPane().getButtonTypes().add(delete);
        dialog.setResultConverter(button -> {
            if (button == delete) {
                saved.remove(dialog.getSelectedItem().name());
                store();
            }
            return button == ButtonType.OK ? dialog.getSelectedItem() : null;
        });
        dialog.showAndWait().ifPresent(this::run);
    }

    private void aliases() {
        Fx.on(TableAliases.load(app), lines -> {
            TextArea text = new TextArea(String.join("\n", lines));
            text.setPrefRowCount(8);
            Dialog<ButtonType> dialog = new Dialog<>();
            dialog.initOwner(Fx.owner());
            dialog.setTitle(I18n.t("gestures.aliases"));
            Label hint = new Label(I18n.t("gestures.aliases.hint"));
            hint.setLabelFor(text);
            dialog.getDialogPane().setContent(new VBox(6, hint, text));
            dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
                Fx.on(TableAliases.save(app, text.getText()), v -> { }, e -> writing.message(Fx.message(e)));
            }
        }, e -> writing.message(Fx.message(e)));
    }

    // --- Stringhe e modelli ----------------------------------------------------------------------

    private void copyAs(CodeStrings.Language language) {
        String text = code.getSelectedText().isEmpty() ? code.getText() : code.getSelectedText();
        ClipboardContent content = new ClipboardContent();
        content.putString(CodeStrings.toCode(text, language));
        Clipboard.getSystemClipboard().setContent(content);
    }

    private void pasteFromCode() {
        String clip = Clipboard.getSystemClipboard().getString();
        String sql = clip == null ? "" : CodeStrings.fromCode(clip);
        if (sql.isEmpty()) {
            writing.message(I18n.t("gestures.paste.none"));
        } else if (code.isEditable()) {
            code.replaceSelection(sql);
        }
    }

    /** Chiede una volta ogni parametro {@code <nome, tipo, valore>} della selezione, o di tutto il testo. */
    private void fillParameters() {
        boolean all = code.getSelectedText().isEmpty();
        String text = all ? code.getText() : code.getSelectedText();
        if (TemplateParameters.find(text).isEmpty()) {
            writing.message(I18n.t("gestures.template.none"));
            return;
        }
        int from = all ? 0 : code.getSelection().getStart();
        int to = all ? code.getLength() : code.getSelection().getEnd();
        askParameters(text).ifPresent(values -> {
            String filled = TemplateParameters.fill(text, values);
            apply(new LineOps.Edit(from, to, filled, from, from + filled.length()));
        });
    }

    /** I valori dei parametri di un modello, quello proposto già scritto; vuoto se si annulla. */
    static Optional<Map<String, String>> askParameters(String text) {
        Dialog<Map<String, String>> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("gestures.template.fill"));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.setPadding(new Insets(8));
        Map<String, TextField> fields = new LinkedHashMap<>();
        for (TemplateParameters.Parameter p : TemplateParameters.find(text)) {
            Label label = new Label(p.name() + " (" + p.type() + ")");
            TextField field = new TextField(p.value());
            field.setPrefColumnCount(28);
            label.setLabelFor(field);
            grid.addRow(fields.size(), label, field);
            fields.put(p.name(), field);
        }
        deer.client.app.shell.WindowFit.scrolling(dialog, grid);
        javafx.application.Platform.runLater(
                () -> fields.values().stream().findFirst().ifPresent(TextField::requestFocus));
        dialog.setResultConverter(button -> {
            if (button != ButtonType.OK) {
                return null;
            }
            Map<String, String> values = new LinkedHashMap<>();
            fields.forEach((name, field) -> values.put(name, field.getText()));
            return values;
        });
        return dialog.showAndWait();
    }

    // --- Menu ------------------------------------------------------------------------------------

    Menu menu() {
        Menu copy = new Menu(I18n.t("gestures.copyAs"));
        for (CodeStrings.Language language : CodeStrings.Language.values()) {
            MenuItem item = new MenuItem(language.label());
            item.setOnAction(e -> copyAs(language));
            copy.getItems().add(item);
        }
        return new Menu(I18n.t("gestures.menu"), null,
                item("gestures.indent", "Tab", () -> indent(true)),
                item("gestures.outdent", "Shift+Tab", () -> indent(false)),
                item("gestures.moveUp", "Alt+Up", () -> move(true)),
                item("gestures.moveDown", "Alt+Down", () -> move(false)),
                item("gestures.duplicate", "Alt+Shift+Down", this::duplicate),
                new SeparatorMenuItem(),
                item("gestures.wrap", "Shortcut+Alt+W", this::wrap),
                item("gestures.jumpBlock", "Shortcut+Shift+B", this::jumpBlock),
                item("gestures.fold", "Shortcut+Alt+J", this::toggleFold),
                item("gestures.unfoldAll", app.platform().os() == deer.client.platform.OperatingSystem.LINUX ? null
                        : "Shortcut+Alt+U", this::unfoldAll),
                new SeparatorMenuItem(),
                item("gestures.bookmark", "Shortcut+F2", () -> toggleBookmark(0)),
                item("gestures.bookmark.next", "F4", () -> nextBookmark(true)),
                item("gestures.bookmark.previous", "Shift+F4", () -> nextBookmark(false)),
                new SeparatorMenuItem(),
                item("gestures.macro.record", "Shortcut+Alt+R", this::toggleRecording),
                item("gestures.macro.replay", "Shortcut+Alt+P", this::replay),
                item("gestures.macro.save", null, this::saveMacro),
                item("gestures.macro.saved", null, this::savedMacros),
                new SeparatorMenuItem(),
                copy,
                item("gestures.paste", null, this::pasteFromCode),
                item("gestures.template.fill", null, this::fillParameters),
                item("gestures.library", "Shortcut+Alt+M",
                        () -> TemplateLibrary.show(app, code, writing, tab.plugin())),
                item("gestures.aliases", null, this::aliases));
    }

    private static MenuItem item(String key, String accelerator, Runnable action) {
        MenuItem item = new MenuItem(I18n.t(key));
        if (accelerator != null) {
            item.setAccelerator(KeyCombination.keyCombination(accelerator));
        }
        item.setOnAction(e -> action.run());
        return item;
    }
}
