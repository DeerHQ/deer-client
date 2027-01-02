package deer.client.app.debug;

import deer.client.app.I18n;
import deer.client.db.debug.RoutineDebugger;
import deer.client.db.debug.RoutineDebugger.DebugObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** La scelta degli oggetti da ricompilare: ogni istruzione si legge prima di confermarla. */
final class DebugCompileDialog {
    private DebugCompileDialog() {}

    /** Le istruzioni scelte; vuoto se si rinuncia o non se ne sceglie nessuna. */
    static Optional<List<String>> choose(Window owner, RoutineDebugger debugger, String headerKey, String actionKey,
            List<DebugObject> objects, boolean debug, List<DebugObject> selected) {
        Label what = new Label(I18n.t(headerKey));
        what.setWrapText(true);
        what.setMaxWidth(560);
        VBox boxes = new VBox(4);
        List<CheckBox> checks = new ArrayList<>();
        for (DebugObject object : objects) {
            if (object.debug() == debug) {
                continue;
            }
            CheckBox box = new CheckBox(debugger.compileSql(object, debug));
            box.setMnemonicParsing(false);
            box.setSelected(selected.contains(object));
            checks.add(box);
            boxes.getChildren().add(box);
        }
        ScrollPane scroll = new ScrollPane(boxes);
        scroll.setPrefViewportHeight(200);
        scroll.setPrefViewportWidth(560);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(I18n.t("debug.title"));
        dialog.initOwner(owner);
        ButtonType run = new ButtonType(I18n.t(actionKey), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().setContent(new VBox(8, what, scroll));
        dialog.getDialogPane().getButtonTypes().addAll(run, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != run) {
            return Optional.empty();
        }
        List<String> out = checks.stream().filter(CheckBox::isSelected).map(CheckBox::getText).toList();
        return out.isEmpty() ? Optional.empty() : Optional.of(out);
    }
}
