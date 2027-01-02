package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.app.features.SqlTemplate;
import deer.client.app.sqleditor.SnippetFiles;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** L'anteprima di un'importazione: che cosa è nuovo, che cosa c'è già, che cosa si salta; si sceglie voce per voce. */
public final class ImportPreviewDialog {
    private ImportPreviewDialog() {}

    /** Come sta una voce rispetto a ciò che c'è. */
    public enum State {
        NEW, EXISTS, SAME
    }

    /** Una voce da importare. */
    public record Item<T>(T value, String name, State state) {}

    /** Lo stato di ogni voce letta: si confronta per nome senza maiuscole, poi per contenuto. */
    public static <T> List<Item<T>> compare(List<T> current, List<T> read, Function<T, String> name,
            Function<T, String> content) {
        List<Item<T>> out = new ArrayList<>();
        for (T value : read) {
            List<T> homonyms = current.stream()
                    .filter(o -> name.apply(o).equalsIgnoreCase(name.apply(value))).toList();
            State state = homonyms.isEmpty() ? State.NEW
                    : homonyms.stream().anyMatch(o -> content.apply(o).equals(content.apply(value))) ? State.SAME
                    : State.EXISTS;
            out.add(new Item<>(value, name.apply(value), state));
        }
        return out;
    }

    /** L'anteprima dei modelli di codice. */
    public static Optional<List<SqlTemplate>> snippets(Window owner, List<SqlTemplate> current,
            SnippetFiles.Report read) {
        return ask(owner, I18n.t("snippets.import"),
                compare(current, read.snippets(), SqlTemplate::name, SqlTemplate::text), skippedLines(read.skipped()));
    }

    /** Le righe del rapporto per le voci saltate. */
    public static List<String> skippedLines(List<SnippetFiles.Skipped> skipped) {
        return skipped.stream().map(s -> {
            String key = "habits.skip." + s.reason().name();
            return I18n.t("habits.skipped", s.name(), I18n.t(key));
        }).toList();
    }

    /**
     * Mostra le voci con una casella ciascuna: le nuove sono spuntate, quelle che ci sono già no.
     *
     * @return le voci scelte, vuoto se si rinuncia
     */
    public static <T> Optional<List<T>> ask(Window owner, String title, List<Item<T>> items, List<String> skipped) {
        VBox rows = new VBox(6);
        List<CheckBox> boxes = new ArrayList<>();
        for (Item<T> item : items) {
            String key = "habits.state." + item.state().name();
            CheckBox box = new CheckBox(item.name() + "  ·  " + I18n.t(key));
            box.setMnemonicParsing(false);
            box.setSelected(item.state() == State.NEW);
            box.setDisable(item.state() == State.SAME);
            boxes.add(box);
            rows.getChildren().add(box);
        }
        for (String line : skipped) {
            Label label = new Label(line);
            label.setWrapText(true);
            rows.getChildren().add(label);
        }
        ScrollPane scroll = A11y.name(new ScrollPane(rows), I18n.t("habits.item"));
        scroll.setPrefViewportWidth(560);
        scroll.setPrefViewportHeight(340);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(title);
        dialog.getDialogPane().setContent(scroll);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().filter(b -> b == ButtonType.OK).isEmpty()) {
            return Optional.empty();
        }
        List<T> chosen = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (boxes.get(i).isSelected()) {
                chosen.add(items.get(i).value());
            }
        }
        return Optional.of(chosen);
    }
}
