package deer.client.app.repo;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.sqltools.diff.ThreeWayMerge;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * L'unione di due testi: le modifiche in punti diversi sono già unite, per
 * ogni punto cambiato da entrambe le parti si sceglie. Il risultato si
 * corregge a mano e si salva solo con il pulsante.
 */
final class MergeWindow {
    private MergeWindow() {}

    static void show(String name, String base, String mine, String theirs, String mineName, String theirsName,
            Consumer<String> save) {
        List<ThreeWayMerge.Chunk> chunks = ThreeWayMerge.merge(base, mine, theirs);
        List<ThreeWayMerge.Chunk> conflicts = chunks.stream().filter(ThreeWayMerge.Chunk::conflict).toList();
        List<ThreeWayMerge.Choice> choices =
                new ArrayList<>(Arrays.asList(new ThreeWayMerge.Choice[conflicts.size()]));
        TextArea result = A11y.name(new TextArea(), I18n.t("repo.merge.result"));
        result.getStyleClass().add("output");
        Button ok = new Button(I18n.t("repo.merge.save"));
        Runnable update = () -> {
            boolean all = !choices.contains(null);
            ok.setDisable(!all);
            result.setDisable(!all);
            result.setText(all ? ThreeWayMerge.text(chunks, choices) : "");
        };
        VBox list = new VBox(12);
        list.setPadding(new Insets(6));
        list.getChildren().add(new Label(conflicts.isEmpty() ? I18n.t("repo.merge.automatic")
                : I18n.t("repo.merge.conflicts", conflicts.size())));
        for (int i = 0; i < conflicts.size(); i++) {
            int at = i;
            ToggleGroup group = new ToggleGroup();
            RadioButton a = new RadioButton(mineName);
            RadioButton b = new RadioButton(theirsName);
            RadioButton both = new RadioButton(I18n.t("repo.merge.both"));
            for (RadioButton r : List.of(a, b, both)) {
                r.setToggleGroup(group);
            }
            a.setOnAction(e -> choose(choices, at, ThreeWayMerge.Choice.MINE, update));
            b.setOnAction(e -> choose(choices, at, ThreeWayMerge.Choice.THEIRS, update));
            both.setOnAction(e -> choose(choices, at, ThreeWayMerge.Choice.BOTH, update));
            list.getChildren().add(new VBox(4, new Label(I18n.t("repo.merge.conflict", i + 1)),
                    side(mineName, conflicts.get(i).mine()), side(theirsName, conflicts.get(i).theirs()),
                    new HBox(12, a, b, both)));
        }
        ScrollPane scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        SplitPane split = new SplitPane(scroll, result);
        HBox bottom = new HBox(ok);
        bottom.setPadding(new Insets(6));
        Stage stage = RepoViews.window(I18n.t("repo.merge.title", name), new BorderPane(split, null, null, bottom, null),
                1000, 650);
        ok.setOnAction(e -> {
            save.accept(result.getText());
            stage.close();
        });
        update.run();
    }

    private static void choose(List<ThreeWayMerge.Choice> choices, int at, ThreeWayMerge.Choice c, Runnable update) {
        choices.set(at, c);
        update.run();
    }

    private static TextArea side(String name, List<String> lines) {
        TextArea t = A11y.name(new TextArea(String.join("\n", lines)), name);
        t.setEditable(false);
        t.setPrefRowCount(Math.min(8, Math.max(2, lines.size())));
        t.getStyleClass().add("output");
        return t;
    }
}
