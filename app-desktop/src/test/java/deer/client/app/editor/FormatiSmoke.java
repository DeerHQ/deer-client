package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Settings;
import deer.client.app.ui.Theme;
import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * La parte di {@link GrigliaSmoke} sui formati di «Preferenze › Risultati»: una griglia aperta cambia quando
 * si salvano le preferenze, e il valore letto resta intero.
 */
final class FormatiSmoke {
    private static final String NOTE = "ABCDE12345FGHIJ67890";

    private final Stage owner;
    private final AppContext app;
    private final List<String> failures;
    private final BiConsumer<Stage, String> snapshot;
    private final String base;
    private final Runnable done;
    private final ResultsView view = new ResultsView();
    private final Stage stage = new Stage();

    FormatiSmoke(Stage owner, AppContext app, List<String> failures, BiConsumer<Stage, String> snapshot, String base,
            Runnable done) {
        this.owner = owner;
        this.app = app;
        this.failures = failures;
        this.snapshot = snapshot;
        this.base = base;
        this.done = done;
    }

    void run() {
        view.showSnapshot(List.of(new ColumnInfo("dato", "date", Types.DATE),
                new ColumnInfo("istante", "timestamp", Types.TIMESTAMP),
                new ColumnInfo("nota", "text", Types.VARCHAR),
                new ColumnInfo("testo", "text", Types.VARCHAR)),
                List.of(List.of("2024-02-29", "2025-12-30 15:26:37.675", NOTE, "2024-02-29")), "");
        stage.initOwner(owner);
        stage.setScene(new Scene(view, 900, 300));
        Theme.apply(stage.getScene(), Theme.current());
        stage.show();
        Settings before = app.settings();
        later(() -> {
            check(List.of("2024-02-29", "2025-12-30 15:26:37.675", NOTE, "2024-02-29"), "predefiniti");
            app.updateSettings(before.withResults(new Settings.Results("dd/MM/yyyy", "dd/MM/yyyy HH:mm:ss.SSS", 10)));
            later(() -> {
                // Una data in una colonna di testo resta testo; ogni cella dice al più dieci caratteri.
                check(List.of("29/02/2024", "30/12/2025 15:26:37.675", "ABCDE12345…", "2024-02-29"), "scelti");
                if (!NOTE.equals(view.shownValue(view.shown().getFirst(), 2))) {
                    failures.add("formati: il valore intero è cambiato");
                }
                snapshot.accept(stage, base + "-formati.png");
                app.updateSettings(before);
                wide();
            });
        });
    }

    /** Un testo di 1.500 caratteri: la cella ne riceve 500, e tutti quando la colonna si allarga. */
    private void wide() {
        String text = "i".repeat(1500);
        view.showSnapshot(List.of(new ColumnInfo("lungo", "text", Types.VARCHAR)), List.of(List.of(text)), "");
        later(() -> {
            check(List.of("i".repeat(500) + "…"), "colonna stretta");
            view.gridColumn(0).setPrefWidth(3200);
            later(() -> {
                check(List.of(text), "colonna larga");
                stage.close();
                done.run();
            });
        });
    }

    private void check(List<String> wanted, String what) {
        List<String> cells = new ArrayList<>();
        for (int i = 0; i < wanted.size(); i++) {
            cells.add("");
        }
        for (Node n : view.grid().lookupAll(".table-cell")) {
            if (n instanceof TableCell<?, ?> c && !c.isEmpty() && c.getTableColumn() != null
                    && c.getTableColumn().getUserData() instanceof Integer i && i < cells.size()) {
                String time = c.getGraphic() instanceof Label l && l.getStyleClass().contains("cell-time")
                        ? " " + l.getText() : "";
                cells.set(i, c.getText() + time);
            }
        }
        System.out.println("SMOKE griglia: formati " + what + "=" + cells);
        if (!cells.equals(wanted)) {
            failures.add("formati " + what + ": " + cells + " invece di " + wanted);
        }
    }

    private static void later(Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(0.5));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
