package deer.client.app.transfer;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.AppContext;
import deer.client.app.ui.A11y;
import deer.client.db.MetaNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.VBox;

/**
 * Le colonne di un testo a larghezza fissa: si segnano con un clic nell'anteprima, o si scrivono le posizioni.
 */
final class FixedWidthDialog {
    private static final int LINES = 20;

    private FixedWidthDialog() {}

    /** Chiede le colonne; vuoto se si rinuncia. */
    static Optional<ImportCsvDialog.Source> show(AppContext app, MetaNode table, ImportCsvDialog.Source source) {
        String title = I18n.t("import.title", table.qualifiedName());
        var charset = source.charset() == null ? StandardCharsets.UTF_8 : source.charset();
        TextArea sample = A11y.name(new TextArea(), I18n.t("import.fixed.preview"));
        sample.setEditable(false);
        sample.setStyle("-fx-font-family: monospace;");
        sample.setPrefSize(720, 300);
        // Solo l'inizio del file, letto fuori dal thread dell'interfaccia.
        Fx.on(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try (BufferedReader in = Files.newBufferedReader(source.file(), charset)) {
                return String.join("\n", in.lines().limit(LINES).toList());
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, app.background()), sample::setText, e -> Fx.error(title, e));
        TextField positions = A11y.name(new TextField(), I18n.t("import.fixed.positions"));
        sample.setOnMouseClicked(e -> {
            String text = sample.getText();
            int caret = Math.min(sample.getCaretPosition(), text.length());
            int column = text.codePointCount(text.lastIndexOf('\n', caret - 1) + 1, caret);
            TreeSet<Integer> marks = new TreeSet<>(parse(positions.getText()));
            if (column > 0 && !marks.remove(column)) {
                marks.add(column);
            }
            positions.setText(String.join(", ", marks.stream().map(String::valueOf).toList()));
        });
        Label help = new Label(I18n.t("import.fixed.help"));
        help.setWrapText(true);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setResizable(true);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().setContent(new VBox(8, help, sample, new Label(I18n.t("import.fixed.positions")),
                positions));
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return Optional.empty();
        }
        return Optional.of(new ImportCsvDialog.Source(source.file(), '\0', null, source.charset(), null,
                parse(positions.getText())));
    }

    /** Le posizioni scritte, in ordine; ciò che non è un numero si ignora. */
    static List<Integer> parse(String text) {
        TreeSet<Integer> out = new TreeSet<>();
        for (String part : text.split("[^0-9]+")) {
            if (!part.isEmpty() && part.length() < 7 && Integer.parseInt(part) > 0) {
                out.add(Integer.parseInt(part));
            }
        }
        return new ArrayList<>(out);
    }
}
