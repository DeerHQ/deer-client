package deer.client.app.transfer;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/**
 * In quale colonna della griglia va ogni colonna copiata, quando i nomi
 * dell'intestazione non bastano a dirlo: senza chiederlo, i titoli
 * finirebbero nei dati o una colonna si perderebbe in silenzio.
 */
public final class PasteMappingDialog {
    private PasteMappingDialog() {}

    /** Una colonna della griglia, o -1 per non incollare. */
    private record Target(int index, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * L'abbinamento proposto: per nome; se nessun nome corrisponde, per posizione.
     *
     * @param header i nomi delle colonne copiate
     * @param labels i nomi delle colonne della griglia
     * @param visible gli indici delle colonne che si vedono, in ordine
     * @return per ogni colonna copiata l'indice di quella della griglia, o -1
     */
    static List<Integer> proposed(List<String> header, List<String> labels, List<Integer> visible) {
        List<Integer> byName = ClipboardTables.match(header, labels);
        if (byName.stream().anyMatch(i -> i >= 0)) {
            return byName;
        }
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < header.size(); i++) {
            out.add(i < visible.size() ? visible.get(i) : -1);
        }
        return out;
    }

    /**
     * Chiede dove va ogni colonna.
     *
     * @return per ogni colonna copiata l'indice di quella della griglia, o -1; vuoto se si annulla
     */
    public static Optional<List<Integer>> ask(List<String> header, List<String> labels, List<Integer> visible) {
        return ask(I18n.t("paste.map.header"), header, proposed(header, labels, visible), labels, visible);
    }

    /**
     * Chiede se la prima riga è un'intestazione, quando somiglia ai nomi delle colonne ma può essere un dato.
     *
     * @param first la prima riga copiata
     * @return vero se è un'intestazione, falso se è un dato; vuoto se si annulla
     */
    public static Optional<Boolean> askHeader(List<String> first) {
        String shown = first.stream().map(c -> c == null ? "" : shorten(c)).collect(Collectors.joining(" | "));
        ButtonType data = new ButtonType(I18n.t("paste.first.data"), ButtonBar.ButtonData.OK_DONE);
        ButtonType header = new ButtonType(I18n.t("paste.first.header"), ButtonBar.ButtonData.OTHER);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, I18n.t("paste.first.text", shown), data, header,
                ButtonType.CANCEL);
        alert.initOwner(Fx.owner());
        alert.setTitle(I18n.t("paste.map.title"));
        alert.setHeaderText(I18n.t("paste.first.question"));
        alert.setResizable(true);
        return alert.showAndWait().filter(b -> b == data || b == header).map(b -> b == header);
    }

    /**
     * Chiede dove va ogni campo quando le righe copiate ne hanno più delle colonne che li ricevono.
     *
     * @param rows le righe copiate, senza intestazione
     * @param target per ogni campo la colonna in cui andrebbe; quelli in più non ne hanno
     * @param labels i nomi delle colonne della griglia
     * @param visible gli indici delle colonne in cui si può incollare, in ordine
     * @return come {@link #ask(List, List, List)}
     */
    public static Optional<List<Integer>> askExtra(List<List<String>> rows, List<Integer> target,
            List<String> labels, List<Integer> visible) {
        List<String> fields = new ArrayList<>();
        List<Integer> start = new ArrayList<>();
        int width = ClipboardTables.width(rows);
        for (int i = 0; i < width; i++) {
            fields.add(I18n.t("paste.map.field", i + 1, sample(rows, i)));
            start.add(i < target.size() ? target.get(i) : -1);
        }
        return ask(I18n.t("paste.map.extra", width, target.size()), fields, start, labels, visible);
    }

    /** Il primo valore pieno del campo, accorciato: dice quale campo è. */
    private static String sample(List<List<String>> rows, int field) {
        String text = rows.stream().filter(r -> field < r.size() && r.get(field) != null && !r.get(field).isBlank())
                .map(r -> r.get(field)).findFirst().orElse("");
        return shorten(text);
    }

    private static String shorten(String value) {
        String text = value.strip().replaceAll("\\s+", " ");
        return text.length() > 30 ? text.substring(0, 30) + "…" : text;
    }

    private static Optional<List<Integer>> ask(String question, List<String> header, List<Integer> start,
            List<String> labels, List<Integer> visible) {
        List<Target> targets = new ArrayList<>();
        targets.add(new Target(-1, I18n.t("paste.map.skip")));
        for (int i : visible) {
            targets.add(new Target(i, labels.get(i)));
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("paste.map.title"));
        dialog.setHeaderText(question);
        dialog.setResizable(true);
        ButtonType paste = new ButtonType(I18n.t("paste.map.run"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(paste, ButtonType.CANCEL);
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(4);
        grid.setPadding(new Insets(6));
        List<ComboBox<Target>> combos = new ArrayList<>();
        Label problem = new Label();
        problem.setWrapText(true);
        Runnable check = () -> {
            Set<Integer> used = new HashSet<>();
            Optional<Target> twice = combos.stream().map(ComboBox::getValue)
                    .filter(t -> t.index() >= 0 && !used.add(t.index())).findFirst();
            problem.setText(twice.map(t -> I18n.t("paste.map.twice", t.label())).orElse(""));
            dialog.getDialogPane().lookupButton(paste).setDisable(twice.isPresent() || used.isEmpty());
        };
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i) == null ? "" : header.get(i);
            ComboBox<Target> combo = A11y.name(new ComboBox<>(FXCollections.observableArrayList(targets)), name);
            int wanted = start.get(i);
            combo.setValue(targets.stream().filter(t -> t.index() == wanted).findFirst().orElse(targets.getFirst()));
            combo.valueProperty().addListener((o, a, b) -> check.run());
            combos.add(combo);
            grid.addRow(i, new Label(name), combo);
        }
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(Math.min(360, 40 + header.size() * 34));
        VBox box = new VBox(8, scroll, problem);
        box.setPrefWidth(460);
        dialog.getDialogPane().setContent(box);
        check.run();
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != paste) {
            return Optional.empty();
        }
        return Optional.of(combos.stream().map(c -> c.getValue().index()).toList());
    }
}
