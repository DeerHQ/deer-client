package deer.client.app;

import deer.client.app.features.QueryLogEntry;
import deer.client.app.features.QueryLogView;
import deer.client.app.ui.Theme;
import deer.client.history.QueryHistory;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.scene.Scene;
import javafx.scene.control.TableView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * «Cronologia» e log delle query con istruzioni da un milione di caratteri,
 * come gli {@code INSERT} di un dump. JavaFX misurava ogni istruzione intera a
 * ogni disegno e la finestra restava ferma per secondi: qui ogni passo
 * deve stare sotto {@value #LIMIT_MS} ms, un limite largo apposta, e la query
 * scelta dalla cronologia deve arrivare intera.
 */
public final class CronologiaLungaSmoke {
    private static final int QUERIES = 20;
    private static final int LIMIT_MS = 2_500;
    /** Fotogrammi dopo che le righe ci sono in cui si aspetta il loro disegno. */
    private static final int FRAMES = 4;

    private final AppContext app;
    private final List<String> failures;
    private final Runnable then;
    private final StringBuilder times = new StringBuilder();
    /** Una riga sola: per il log è tutta «prima riga». */
    private final String sql = "INSERT INTO clienti (nome, citta) VALUES " + "('Ada', 'Londra'), ".repeat(50_000)
            + "('Alan', 'Manchester')";
    private final List<String> inserted = new ArrayList<>();

    public CronologiaLungaSmoke(AppContext app, List<String> failures, Runnable then) {
        this.app = app;
        this.failures = failures;
        this.then = then;
    }

    public void run() {
        QueryHistory history = app.history().orElseThrow();
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                for (int i = 0; i < QUERIES; i++) {
                    history.add("smoke-sqlite", "Negozio", sql, 1, true, null);
                }
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, app.background()), done -> log(), e -> {
            failures.add("cronologia lunga: " + e);
            then.run();
        });
    }

    private void log() {
        QueryLogView view = new QueryLogView(e -> { });
        Stage window = new Stage();
        Scene scene = new Scene(view, 900, 500);
        Theme.apply(scene, "light");
        window.setScene(scene);
        window.show();
        step("log", () -> {
            for (int i = 0; i < QUERIES; i++) {
                view.add(QueryLogEntry.ok(Instant.now(), "Negozio", sql, Duration.ofMillis(1), 1));
            }
        }, () -> view.entries().size() == QUERIES, () -> {
            window.close();
            history();
        });
    }

    private void history() {
        step("cronologia", () -> HistoryDialog.show(app, inserted::add, (p, s) -> {}),
                () -> table() != null && table().getItems().size() >= QUERIES, () -> {
                    TableView<?> table = table();
                    if (table == null) {
                        end();
                        return;
                    }
                    step("scelta", () -> {
                        table.getSelectionModel().select(0);
                        KeyEvent enter = new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false,
                                false, false);
                        // Due volte: la seconda arriva mentre si legge ancora il testo intero.
                        table.fireEvent(enter);
                        table.fireEvent(enter);
                    }, () -> table() == null, this::end);
                });
    }

    private void end() {
        check(inserted.equals(List.of(sql)), "la query scelta non arriva intera, e una volta sola: caratteri "
                + inserted.stream().map(String::length).toList());
        System.out.println("SMOKE griglia: " + QUERIES + " query da " + sql.length() + " caratteri:" + times);
        then.run();
    }

    /** La tabella della finestra «Cronologia», se è aperta. */
    private static TableView<?> table() {
        for (Window w : Window.getWindows()) {
            if (w instanceof Stage s && I18n.t("history.title").equals(s.getTitle())
                    && s.getScene().getRoot().lookup(".table-view") instanceof TableView<?> t) {
                return t;
            }
        }
        return null;
    }

    /** Fa un passo, aspetta che sia finito e disegnato, e misura il fermo più lungo del thread JavaFX. */
    private void step(String what, Runnable action, BooleanSupplier ready, Runnable next) {
        long start = System.nanoTime();
        action.run();
        new AnimationTimer() {
            private long last = start;
            private long longest;
            private int frames;

            @Override
            public void handle(long now) {
                long t = System.nanoTime();
                longest = Math.max(longest, t - last);
                last = t;
                boolean late = t - start > 30_000_000_000L;
                if (!late && !ready.getAsBoolean() || !late && ++frames <= FRAMES) {
                    return;
                }
                stop();
                long ms = longest / 1_000_000;
                times.append(' ').append(what).append(' ').append(ms).append(" ms;");
                check(!late, what + ": non finisce");
                check(ms < LIMIT_MS, what + ": la finestra resta ferma " + ms + " ms");
                next.run();
            }
        }.start();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add("cronologia lunga: " + what);
        }
    }
}
