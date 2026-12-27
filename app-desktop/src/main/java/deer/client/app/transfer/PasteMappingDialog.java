package deer.client.app.transfer;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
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
        List<Target> targets = new ArrayList<>();
        targets.add(new Target(-1, I18n.t("paste.map.skip")));
        for (int i : visible) {
            targets.add(new Target(i, labels.get(i)));
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("paste.map.title"));
        dialog.setHeaderText(I18n.t("paste.map.header"));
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
        List<Integer> start = proposed(header, labels, visible);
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
