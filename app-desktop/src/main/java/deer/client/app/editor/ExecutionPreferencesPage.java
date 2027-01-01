package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.ExecutionPreferences;
import java.nio.file.Path;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.layout.GridPane;

/**
 * La pagina «Esecuzione» delle preferenze: soglie degli avvisi prima di
 * eseguire, limite proposto alle letture e notifica delle query lunghe. Si
 * salva in {@code execution.json} con l'OK delle preferenze.
 */
public final class ExecutionPreferencesPage {
    private final AppContext app;
    private final Path config;
    private final Spinner<Integer> affected;
    private final Spinner<Integer> tableRows;
    private final Spinner<Integer> limit;
    private final Spinner<Integer> longSeconds;
    private final Spinner<Integer> blockingSeconds;
    private final CheckBox desktop = new CheckBox(I18n.t("exec.prefs.desktop"));
    private final GridPane grid = new GridPane();

    public ExecutionPreferencesPage(AppContext app) {
        this.app = app;
        this.config = app.platform().directories().config();
        ExecutionPreferences p = ExecutionPreferences.load(config);
        affected = spinner(0, Integer.MAX_VALUE, clamp(p.affectedRowsWarning()), 1000);
        tableRows = spinner(0, Integer.MAX_VALUE, clamp(p.tableRowsWarning()), 10_000);
        limit = spinner(1, 10_000_000, p.selectLimit(), 100);
        longSeconds = spinner(0, 86_400, p.longQuerySeconds(), 5);
        blockingSeconds = spinner(0, 3600, p.blockingThreshold(), 1);
        desktop.setSelected(p.desktop());
        grid.setHgap(10);
        grid.setVgap(8);
        grid.getStyleClass().addAll("form-grid", "prefs-page");
        javafx.scene.layout.ColumnConstraints labels = new javafx.scene.layout.ColumnConstraints();
        labels.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        grid.getColumnConstraints().add(labels);
        row(0, I18n.t("exec.prefs.affected"), affected);
        hint(1, I18n.t("exec.prefs.affectedHint"));
        row(2, I18n.t("exec.prefs.tableRows"), tableRows);
        row(3, I18n.t("exec.prefs.limit"), limit);
        hint(4, I18n.t("exec.prefs.tableRowsHint"));
        row(5, I18n.t("exec.prefs.longQuery"), longSeconds);
        grid.add(desktop, 1, 6);
        hint(7, I18n.t("exec.prefs.longQueryHint"));
        row(8, I18n.t("exec.prefs.blocking"), blockingSeconds);
        hint(9, I18n.t("exec.prefs.blockingHint"));
    }

    private static int clamp(long v) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, v));
    }

    private static Spinner<Integer> spinner(int min, int max, int value, int step) {
        Spinner<Integer> s = new Spinner<>(min, max, Math.max(min, Math.min(max, value)), step);
        s.setEditable(true);
        s.setPrefWidth(150);
        return s;
    }

    private void row(int r, String text, Spinner<Integer> spinner) {
        Label label = new Label(text);
        label.setLabelFor(spinner);
        grid.addRow(r, label, spinner);
    }

    private void hint(int r, String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setMaxWidth(440);
        l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        l.getStyleClass().add("prefs-hint");
        grid.add(l, 1, r);
    }

    /** @return il contenuto della pagina */
    public Node node() {
        return grid;
    }

    /** Salva le scelte in sottofondo; un errore di scrittura si mostra e non ferma le altre preferenze. */
    public void save() {
        Fx.on(ExecutionPreferences.save(app.writes(), config, new ExecutionPreferences(affected.getValue(),
                tableRows.getValue(), limit.getValue(), longSeconds.getValue(), desktop.isSelected(),
                blockingSeconds.getValue())),
                done -> { }, e -> Fx.error(I18n.t("exec.prefs.title"), e));
    }
}
