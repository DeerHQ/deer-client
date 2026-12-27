package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.shell.HomePage;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.collections.ListChangeListener;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «visual» di {@link UiSmoke}, per {@code :app-desktop:visualCheck}:
 * fotografa la finestra principale, l'editor con i risultati, le preferenze e
 * la finestra della connessione, nel tema chiaro e in quello scuro, e le
 * confronta con le schermate di riferimento ({@link VisualCheck}). Con
 * {@code -Dvisual.update=true} ({@code visualUpdate}) le schermate nuove
 * diventano i riferimenti.
 */
final class VisualSmoke {
    static final List<String> THEMES = List.of("light", "dark");

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Path out;
    private final Path ref;
    private final boolean update;
    private final List<String> failures = new ArrayList<>();
    private final List<String> shots = new ArrayList<>();

    VisualSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.out = Path.of(System.getProperty("visual.out", "build/visual"));
        this.ref = Path.of(System.getProperty("visual.ref", "src/test/resources/visual"));
        this.update = Boolean.getBoolean("visual.update");
    }

    /**
     * Da chiamare prima di creare la finestra principale. Toglie alle schermate
     * ciò che non dipende dall'interfaccia: l'ora e il giorno (saluto e
     * suggerimento della pagina iniziale) e il puntatore vero, che passando
     * sopra un bottone lo evidenzierebbe.
     */
    static void prepare() {
        HomePage.useClock(Clock.fixed(Instant.parse("2026-01-15T10:00:00Z"), ZoneOffset.UTC));
        Window.getWindows().addListener((ListChangeListener<Window>) c -> {
            while (c.next()) {
                c.getAddedSubList().forEach(VisualSmoke::ignoreMouse);
            }
        });
    }

    private static void ignoreMouse(Window w) {
        if (w.getScene() != null) {
            w.getScene().getRoot().setMouseTransparent(true);
        }
        w.sceneProperty().addListener((o, a, scene) -> {
            if (scene != null) {
                scene.getRoot().setMouseTransparent(true);
            }
        });
    }

    void run() {
        if (System.getenv("DEER_CLIENT_HOME") == null) {
            // Senza una cartella di prova l'app userebbe i dati veri dell'utente.
            fail("manca DEER_CLIENT_HOME: preparala con scripts/smoke-home.py");
            end();
            return;
        }
        try {
            Files.createDirectories(out);
        } catch (IOException e) {
            fail("cartella " + out + ": " + e);
        }
        later(1.0, () -> bothThemes(stage, "main", () -> {
            window.openEditor(profile, "SELECT c.nome, c.citta, COUNT(o.id) AS ordini\nFROM clienti c\n"
                    + "LEFT JOIN ordini o ON o.cliente_id = c.id\nGROUP BY c.nome, c.citta\nORDER BY c.nome", true);
            waitRows(System.currentTimeMillis() + 20_000, () -> bothThemes(stage, "editor", this::preferences));
        }));
    }

    private void waitRows(long deadline, Runnable then) {
        boolean ready = window.currentEditor().map(SqlEditorTab::mainResults)
                .map(r -> !r.loadedRows().isEmpty()).orElse(false);
        if (ready) {
            later(0.8, then);
        } else if (System.currentTimeMillis() > deadline) {
            fail("editor: nessun risultato");
            then.run();
        } else {
            later(0.2, () -> waitRows(deadline, then));
        }
    }

    private void preferences() {
        modal(window::preferences, "preferences", this::connection);
    }

    private void connection() {
        // Un percorso fisso al posto di quello della cartella di prova, che cambia da una macchina all'altra.
        ConnectionProfile shown = new ConnectionProfile(profile.id(), profile.name(), profile.driverId(), profile.host(),
                profile.port(), "negozio.db", profile.user(), profile.customUrl(), profile.properties(),
                profile.environment(), profile.folder(), profile.readOnly(), profile.autoCommit(),
                profile.savePassword(), profile.options());
        modal(() -> window.editConnection(shown), "connection", this::end);
    }

    /** Apre una finestra modale, la fotografa nei due temi dal ciclo annidato e la chiude. */
    private void modal(Runnable open, String name, Runnable then) {
        Window owner = stage;
        later(1.2, () -> {
            Stage dialog = null;
            for (Window w : List.copyOf(Window.getWindows())) {
                if (w != owner && w instanceof Stage s && s.isShowing() && s.getScene() != null) {
                    dialog = s;
                }
            }
            if (dialog == null) {
                fail(name + ": la finestra non si apre");
                later(0.1, then);
                return;
            }
            Stage d = dialog;
            bothThemes(d, name, () -> {
                d.close();
                later(0.5, then);
            });
        });
        Platform.runLater(open);
    }

    /** Fotografa la finestra nel tema chiaro e poi in quello scuro, e torna al chiaro. */
    private void bothThemes(Stage target, String name, Runnable then) {
        shoot(target, name, 0, then);
    }

    private void shoot(Stage target, String name, int i, Runnable then) {
        if (i >= THEMES.size()) {
            Theme.install("light");
            later(0.3, then);
            return;
        }
        String theme = THEMES.get(i);
        Theme.install(theme);
        later(0.6, () -> {
            target.getScene().getRoot().applyCss();
            target.getScene().getRoot().layout();
            String file = name + "-" + theme + ".png";
            Path actual = out.resolve(file);
            try {
                UiSmoke.snapshot(target, actual.toString());
                shots.add(file);
                if (update) {
                    Files.createDirectories(ref);
                    Files.copy(actual, ref.resolve(file), StandardCopyOption.REPLACE_EXISTING);
                    System.out.println("SMOKE visual " + file + ": riferimento aggiornato");
                } else if (!Files.exists(ref.resolve(file))) {
                    fail(file + ": riferimento mancante (lancia :app-desktop:visualUpdate)");
                } else {
                    VisualCheck.Result r = VisualCheck.compare(VisualCheck.read(ref.resolve(file)),
                            VisualCheck.read(actual), out.resolve(name + "-" + theme + "-diff.png"));
                    String ratio = String.format(Locale.ROOT, "%.3f%%", r.ratio() * 100);
                    System.out.println("SMOKE visual " + file + ": diversi=" + r.different() + " (" + ratio + ")"
                            + (r.sizeMismatch() ? " dimensioni diverse" : ""));
                    if (!r.passed()) {
                        fail(file + ": " + (r.sizeMismatch() ? "dimensioni diverse" : ratio + " di pixel diversi")
                                + ", vedi " + name + "-" + theme + "-diff.png");
                    }
                }
            } catch (IOException | RuntimeException e) {
                fail(file + ": " + e);
            }
            shoot(target, name, i + 1, then);
        });
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE visual ✗ " + what);
    }

    private void end() {
        System.out.println("SMOKE visual: schermate=" + shots.size() + " problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
