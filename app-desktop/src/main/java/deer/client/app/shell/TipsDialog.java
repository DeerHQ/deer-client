package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/** Una decina di suggerimenti d'uso, da scorrere uno alla volta. */
public final class TipsDialog {
    private TipsDialog() {}

    /** I testi dei suggerimenti, già tradotti. */
    public static List<String> tips() {
        return List.of(I18n.t("tips.palette"), I18n.t("tips.runStatement"), I18n.t("tips.completion"),
                I18n.t("tips.templates"), I18n.t("tips.history"), I18n.t("tips.console"), I18n.t("tips.scripts"),
                I18n.t("tips.navigation"), I18n.t("tips.pending"), I18n.t("tips.search"), I18n.t("tips.tasks"),
                I18n.t("tips.shortcuts"), I18n.t("tips.scriptCommands"), I18n.t("tips.dryRun"));
    }

    /** Apre la finestra dal primo suggerimento. */
    public static void show() {
        List<String> tips = tips();
        int[] index = {0};
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("tips.title"));
        dialog.setGraphic(Icons.get(Icon.INFO, 24));
        // Tutti i testi stanno uno sull'altro e se ne vede uno: la finestra nasce alta quanto il più
        // lungo nella lingua scelta, e sfogliando non taglia niente e non cambia misura.
        List<Label> texts = tips.stream().map(TipsDialog::tipLabel).toList();
        StackPane content = new StackPane();
        content.getChildren().setAll(texts);
        dialog.getDialogPane().setContent(content);
        ButtonType previous = new ButtonType(I18n.t("tips.previous"), ButtonBar.ButtonData.BACK_PREVIOUS);
        ButtonType next = new ButtonType(I18n.t("tips.next"), ButtonBar.ButtonData.NEXT_FORWARD);
        dialog.getDialogPane().getButtonTypes().addAll(previous, next, ButtonType.CLOSE);
        Runnable update = () -> {
            dialog.setHeaderText(I18n.t("tips.header", index[0] + 1, tips.size()));
            texts.forEach(t -> t.setVisible(false));
            texts.get(index[0]).setVisible(true);
        };
        Button prev = (Button) dialog.getDialogPane().lookupButton(previous);
        Button nxt = (Button) dialog.getDialogPane().lookupButton(next);
        prev.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            index[0] = (index[0] + tips.size() - 1) % tips.size();
            update.run();
            e.consume();
        });
        nxt.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            index[0] = (index[0] + 1) % tips.size();
            update.run();
            e.consume();
        });
        update.run();
        dialog.showAndWait();
    }

    private static Label tipLabel(String tip) {
        Label text = new Label(tip);
        text.setWrapText(true);
        text.setPrefWidth(440);
        text.setMinHeight(Region.USE_PREF_SIZE);
        text.setMaxWidth(Double.MAX_VALUE);
        text.getStyleClass().add("tip-text");
        StackPane.setAlignment(text, Pos.TOP_LEFT);
        return text;
    }
}
