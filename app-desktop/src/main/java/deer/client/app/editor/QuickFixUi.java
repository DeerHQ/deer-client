package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.diff.LineDiff;
import deer.client.sqltools.refactor.QuickFixes;
import deer.client.sqltools.refactor.Renaming;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import javafx.geometry.Bounds;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import org.fxmisc.richtext.CodeArea;

/** Alt+Invio, il segno a margine e F2: cambiano solo il testo dell'editor, con un solo Annulla. */
final class QuickFixUi {
    private final SqlEditorTab tab;
    private final CodeArea code;
    private final ContextMenu menu = new ContextMenu();
    private int hintLine = -1;

    QuickFixUi(SqlEditorTab tab, CodeArea code) {
        this.tab = tab;
        this.code = code;
        code.caretPositionProperty().addListener((o, a, b) -> mark(-1));
        code.multiPlainChanges().successionEnds(Duration.ofMillis(300)).subscribe(x -> refresh());
        org.reactfx.EventStreams.valuesOf(code.caretPositionProperty()).successionEnds(Duration.ofMillis(300))
                .subscribe(x -> refresh());
    }

    /** La riga col segno a margine, -1 se non ce n'è. */
    int hintLine() {
        return hintLine;
    }

    private CatalogView view() {
        CatalogCache catalog = tab.catalog();
        return catalog == null ? CatalogView.EMPTY : catalog;
    }

    private QuickFixes fixes() {
        UnaryOperator<String> quote = tab.plugin()
                .<UnaryOperator<String>>map(p -> p::quoteIdentifier)
                .orElse(name -> "\"" + name.replace("\"", "\"\"") + "\"");
        return new QuickFixes(tab.flavor(), view(), quote);
    }

    private void refresh() {
        boolean any = code.isEditable() && fixes().at(code.getText(), code.getCaretPosition()).stream()
                .anyMatch(f -> f.unavailable() == null);
        mark(any ? code.getCurrentParagraph() : -1);
    }

    private void mark(int line) {
        if (line == hintLine) {
            return;
        }
        int old = hintLine;
        hintLine = line;
        for (int changed : new int[] {old, line}) {
            if (changed >= 0 && changed < code.getParagraphs().size()) {
                code.recreateParagraphGraphic(changed);
            }
        }
    }

    /** Le azioni nel punto del cursore. */
    void show() {
        if (!code.isEditable()) {
            return;
        }
        QuickFixes fixes = fixes();
        String text = code.getText();
        List<MenuItem> items = new ArrayList<>();
        for (QuickFixes.Fix fix : fixes.at(text, code.getCaretPosition())) {
            String actionKey = "quickfix.action." + fix.kind().name();
            String label = I18n.t(actionKey);
            if (fix.unavailable() != null) {
                String reasonKey = "quickfix.reason." + fix.unavailable().name();
                MenuItem off = new MenuItem(I18n.t("quickfix.unavailable", label, I18n.t(reasonKey)));
                off.setDisable(true);
                items.add(off);
                continue;
            }
            items.add(action(fix.changesResult() ? I18n.t("quickfix.changesResult", label) : label,
                    () -> confirmAndApply(text, fix.edits(), false)));
            List<QuickFixes.Edit> all = fixes.all(text, fix.kind());
            if (all.size() > fix.edits().size()) {
                String everywhere = I18n.t("quickfix.fixAll", label);
                items.add(action(fix.changesResult() ? I18n.t("quickfix.changesResult", everywhere) : everywhere,
                        () -> confirmAndApply(text, all, false)));
            }
        }
        if (new Renaming(tab.flavor(), view()).target(text, code.getCaretPosition()).isPresent()) {
            items.add(action(I18n.t("quickfix.rename"), this::rename));
        }
        if (items.isEmpty()) {
            MenuItem none = new MenuItem(I18n.t("quickfix.none"));
            none.setDisable(true);
            items.add(none);
        }
        menu.getItems().setAll(items);
        Optional<Bounds> caret = code.getCaretBounds();
        Bounds at = caret.orElseGet(() -> code.localToScreen(code.getBoundsInLocal()));
        menu.show(code, at.getMinX(), caret.isPresent() ? at.getMaxY() : at.getMinY());
    }

    private static MenuItem action(String label, Runnable run) {
        MenuItem item = new MenuItem(label);
        item.setMnemonicParsing(false);
        item.setOnAction(e -> run.run());
        return item;
    }

    /** F2 sul nome sotto il cursore. */
    void rename() {
        String text = code.getText();
        int caret = code.getCaretPosition();
        Renaming renaming = new Renaming(tab.flavor(), view());
        Optional<String> old = renaming.target(text, caret);
        if (!code.isEditable() || old.isEmpty()) {
            warn(I18n.t("quickfix.rename.notHere"));
            return;
        }
        TextInputDialog dialog = new TextInputDialog(old.get());
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("quickfix.rename.title"));
        dialog.setHeaderText(I18n.t("quickfix.rename.header", old.get()));
        Optional<String> name = dialog.showAndWait().map(String::strip);
        if (name.isEmpty() || name.get().equals(old.get())) {
            return;
        }
        if (!Renaming.validName(name.get())) {
            warn(I18n.t("quickfix.rename.invalid", name.get()));
            return;
        }
        renaming.rename(text, caret, name.get()).ifPresent(result -> {
            if (result.ambiguous()) {
                warn(I18n.t("quickfix.rename.ambiguous"));
            } else {
                confirmAndApply(text, result.edits(), result.conflict());
            }
        });
    }

    private static void warn(String message) {
        Alert alert = new Alert(Alert.AlertType.INFORMATION, message, ButtonType.OK);
        alert.initOwner(Fx.owner());
        alert.setTitle(I18n.t("quickfix.rename.title"));
        alert.setHeaderText(null);
        alert.showAndWait();
    }

    /** Con più di un punto, o con un nome in conflitto, prima si vedono le differenze. */
    private void confirmAndApply(String before, List<QuickFixes.Edit> edits, boolean conflict) {
        if (edits.isEmpty() || !code.getText().equals(before)) {
            return;
        }
        if (edits.size() > 1 || conflict) {
            StringBuilder diff = new StringBuilder();
            for (LineDiff.Row row : LineDiff.compare(before, QuickFixes.apply(before, edits)).rows()) {
                if (row.kind() != LineDiff.Kind.EQUAL) {
                    if (row.leftLine() >= 0) {
                        diff.append(row.leftLine() + 1).append(" - ").append(row.left()).append('\n');
                    }
                    if (row.rightLine() >= 0) {
                        diff.append(row.rightLine() + 1).append(" + ").append(row.right()).append('\n');
                    }
                }
            }
            TextArea view = new TextArea(diff.toString());
            view.setEditable(false);
            view.setPrefSize(640, 320);
            view.setStyle("-fx-font-family: monospace;");
            deer.client.app.ui.A11y.name(view, I18n.t("quickfix.preview.title"));
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "", ButtonType.OK, ButtonType.CANCEL);
            alert.initOwner(Fx.owner());
            alert.setTitle(I18n.t("quickfix.preview.title"));
            alert.setHeaderText(conflict ? I18n.t("quickfix.rename.conflict") : I18n.t("quickfix.preview.title"));
            alert.getDialogPane().setContent(view);
            alert.setResizable(true);
            if (alert.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
                return;
            }
        }
        apply(edits);
    }

    private void apply(List<QuickFixes.Edit> edits) {
        int caret = code.getCaretPosition();
        code.getUndoManager().preventMerge();
        var change = code.createMultiChange(edits.size());
        // Dalla fine: le posizioni delle modifiche che restano non si spostano.
        edits.stream().sorted(Comparator.comparingInt(QuickFixes.Edit::start)
                        .thenComparingInt(QuickFixes.Edit::end).reversed())
                .forEach(e -> change.replaceTextAbsolutely(e.start(), e.end(), e.text()));
        change.commit();
        code.getUndoManager().preventMerge();
        code.moveTo(Math.min(caret, code.getLength()));
        code.requestFocus();
    }
}
