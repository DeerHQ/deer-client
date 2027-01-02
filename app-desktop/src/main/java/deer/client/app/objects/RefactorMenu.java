package deer.client.app.objects;

import deer.client.app.I18n;
import deer.client.sql.CodeStructure;
import deer.client.sql.PlsqlRefactor;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.diff.LineDiff;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.VBox;
import org.fxmisc.richtext.CodeArea;

/**
 * «Modifica il codice» sul sorgente PL/SQL. Ogni modifica si vede prima riga
 * per riga e cambia solo il testo nell'editor: salvare resta un'altra scelta.
 */
final class RefactorMenu {
    private final Supplier<CodeArea> editor;
    private final SqlFlavor flavor;

    private RefactorMenu(Supplier<CodeArea> editor, SqlFlavor flavor) {
        this.editor = editor;
        this.flavor = flavor;
    }

    static MenuButton button(Supplier<CodeArea> editor, SqlFlavor flavor) {
        RefactorMenu menu = new RefactorMenu(editor, flavor);
        return new MenuButton(I18n.t("refactor.menu"), null, item("refactor.rename", menu::rename),
                item("refactor.extract", () -> menu.extract(false)),
                item("refactor.function", () -> menu.extract(true)), item("refactor.unused", menu::unused),
                item("refactor.trace", menu::trace), item("refactor.untrace", menu::untrace));
    }

    private static MenuItem item(String key, Runnable run) {
        MenuItem item = new MenuItem(I18n.t(key));
        item.setOnAction(e -> run.run());
        return item;
    }

    private void rename() {
        CodeArea code = editor.get();
        int caret = code.getCaretPosition();
        ask("refactor.rename").ifPresent(name -> apply(c -> c.rename(caret, name)));
    }

    private void extract(boolean function) {
        var selection = editor.get().getSelection();
        String key = function ? "refactor.function" : "refactor.extract";
        ask(key).ifPresent(name -> apply(c -> c.extract(selection.getStart(), selection.getEnd(), name, function)));
    }

    private void unused() {
        PlsqlRefactor code = new PlsqlRefactor(editor.get().getText(), flavor);
        choose("refactor.unused", code.unused(), true, chosen -> apply(c -> code.remove(chosen)));
    }

    private void trace() {
        PlsqlRefactor code = new PlsqlRefactor(editor.get().getText(), flavor);
        choose("refactor.trace", code.traceable(), false, chosen -> apply(c -> code.addTraces(chosen)));
    }

    private void untrace() {
        apply(c -> PlsqlRefactor.removeTraces(editor.get().getText()));
    }

    private static java.util.Optional<String> ask(String key) {
        TextInputDialog dialog = new TextInputDialog();
        dialog.setTitle(I18n.t(key));
        dialog.setHeaderText(null);
        dialog.setContentText(I18n.t("objects.name"));
        return dialog.showAndWait().map(String::strip).filter(s -> !s.isEmpty());
    }

    private static void choose(String key, List<CodeStructure.Node> found, boolean all,
            java.util.function.Consumer<List<CodeStructure.Node>> then) {
        if (found.isEmpty()) {
            message(key, I18n.t("refactor.nothing"));
            return;
        }
        List<CheckBox> boxes = new ArrayList<>();
        for (CodeStructure.Node n : found) {
            CheckBox box = new CheckBox(n.signature() + "  (" + I18n.t("code.line", n.line() + 1) + ")");
            box.setSelected(all);
            box.setMnemonicParsing(false);
            boxes.add(box);
        }
        VBox list = new VBox(6);
        list.getChildren().addAll(boxes);
        ScrollPane scroll = new ScrollPane(list);
        scroll.setPrefSize(420, 260);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t(key));
        dialog.getDialogPane().setContent(scroll);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            List<CodeStructure.Node> chosen = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).isSelected()) {
                    chosen.add(found.get(i));
                }
            }
            if (!chosen.isEmpty()) {
                then.accept(chosen);
            }
        }
    }

    private void apply(Function<PlsqlRefactor, String> change) {
        CodeArea code = editor.get();
        String before = code.getText();
        String after;
        try {
            after = change.apply(new PlsqlRefactor(before, flavor));
        } catch (PlsqlRefactor.Refused e) {
            String key = "refactor.refused." + e.reason().name();
            message("refactor.menu", I18n.t(key));
            return;
        }
        if (after.equals(before)) {
            message("refactor.menu", I18n.t("refactor.nothing"));
            return;
        }
        // Le righe tolte con «-», quelle aggiunte con «+», con qualche riga intorno.
        var rows = LineDiff.compare(before, after).rows();
        StringBuilder diff = new StringBuilder();
        boolean gap = false;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            boolean near = rows.subList(Math.max(0, i - 2), Math.min(rows.size(), i + 3)).stream()
                    .anyMatch(r -> r.kind() != LineDiff.Kind.EQUAL);
            if (!near) {
                gap = true;
                continue;
            }
            if (gap) {
                diff.append("  …\n");
                gap = false;
            }
            switch (row.kind()) {
                case EQUAL -> diff.append("  ").append(row.left()).append('\n');
                case DELETED -> diff.append("- ").append(row.left()).append('\n');
                case INSERTED -> diff.append("+ ").append(row.right()).append('\n');
                case CHANGED -> diff.append("- ").append(row.left()).append("\n+ ").append(row.right()).append('\n');
            }
        }
        TextArea preview = new TextArea(diff.toString());
        preview.setEditable(false);
        preview.getStyleClass().add("mono");
        preview.setPrefColumnCount(80);
        preview.setPrefRowCount(22);
        preview.setAccessibleText(I18n.t("refactor.preview"));
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("refactor.preview"));
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(new VBox(6, new Label(I18n.t("refactor.previewNote")), preview));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.APPLY, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.APPLY && code.getText().equals(before)) {
            code.replaceText(after);
        }
    }

    private static void message(String title, String text) {
        var alert = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.INFORMATION, text);
        alert.setTitle(I18n.t(title));
        alert.setHeaderText(null);
        alert.showAndWait();
    }
}
