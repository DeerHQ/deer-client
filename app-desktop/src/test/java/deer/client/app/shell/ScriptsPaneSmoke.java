package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il pannello degli script vero, con una lettura della cartella che
 * resta ferma finché la prova non la lascia finire: intanto l'interfaccia
 * risponde e l'albero di prima si vede; poi restano cartelle aperte e
 * selezione, anche dopo «Nuovo script» e «Rinomina» dalle loro finestre.
 */
public final class ScriptsPaneSmoke {
    private final AppContext app;
    private final Consumer<Boolean> done;
    private final List<String> failures = new ArrayList<>();
    private final List<Path> opened = new ArrayList<>();
    private volatile CountDownLatch gate = new CountDownLatch(0);
    private Path dir;
    private ScriptsPane pane;
    private Stage stage;
    /** {@link #answer} ha trovato la domanda e risposto. */
    private boolean answered;

    public ScriptsPaneSmoke(AppContext app, Consumer<Boolean> done) {
        this.app = app;
        this.done = done;
    }

    public void run() throws IOException {
        dir = Files.createTempDirectory(Files.createDirectories(app.scriptsFolder()), "pannello-");
        Files.createDirectories(dir.resolve("cartella"));
        Files.writeString(dir.resolve("cartella/a.sql"), "SELECT 1;\n");
        Files.writeString(dir.resolve("uno.sql"), "SELECT 1;\n");
        pane = new ScriptsPane(app, opened::add, (root, superseded) -> {
            ScriptFolder.Node listing = ScriptFolder.scan(root, superseded);
            try {
                gate.await();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return listing;
        });
        stage = new Stage();
        stage.setScene(new Scene(pane, 400, 500));
        stage.show();
        await("primo elenco", () -> item(dir) != null, this::slowRefresh);
    }

    private void slowRefresh() {
        item(dir).setExpanded(true);
        item(dir.resolve("cartella")).setExpanded(true);
        tree().getSelectionModel().select(item(dir.resolve("uno.sql")));
        try {
            Files.writeString(dir.resolve("aaa.sql"), "SELECT 1;\n");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        gate = new CountDownLatch(1);
        pane.refresh();
        Platform.runLater(() -> {
            check(item(dir.resolve("aaa.sql")) == null, "la lettura ferma è già nell'albero");
            check(uno(), "durante la lettura l'albero di prima non c'è più");
            gate.countDown();
            await("elenco nuovo", () -> item(dir.resolve("aaa.sql")) != null, () -> {
                check(uno(), "dopo la lettura selezione=" + selected());
                check(item(dir.resolve("cartella")).isExpanded(), "dopo la lettura la cartella è chiusa");
                System.out.println("SMOKE script: lettura lenta, selezione=" + selected());
                newScript();
            });
        });
    }

    private boolean uno() {
        return dir.resolve("uno.sql").equals(selected());
    }

    private void newScript() {
        answered = false;
        answer("nuovo-298");
        pane.newScript();
        // Un doppio clic mentre si cerca il nome: la domanda è una sola. Se il nome c'era già, qui la
        // domanda ha avuto risposta e un altro clic ne chiederebbe un'altra, giustamente.
        boolean searching = !answered;
        if (searching) {
            pane.newScript();
        }
        Path created = dir.resolve("nuovo-298.sql");
        await("script creato", () -> item(created) != null, () -> {
            check(questions() == 0, "due clic su «Nuovo script» hanno aperto due domande");
            check(created.equals(selected()), "dopo la creazione selezione=" + selected());
            check(opened.equals(List.of(created)), "script aperti=" + opened);
            check(item(dir.resolve("cartella")).isExpanded(), "dopo la creazione la cartella è chiusa");
            System.out.println("SMOKE script: creato, selezione=" + selected() + " doppio clic=" + searching);
            rename();
        });
    }

    private void rename() {
        tree().getSelectionModel().select(item(dir.resolve("cartella")));
        answer("rinominata");
        tree().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.F2, false, false, false, false));
        Path renamed = dir.resolve("rinominata");
        await("cartella rinominata", () -> item(renamed) != null, () -> {
            check(renamed.equals(selected()), "dopo la rinomina selezione=" + selected());
            check(item(renamed).isExpanded(), "dopo la rinomina la cartella è chiusa");
            System.out.println("SMOKE script: rinominata, selezione=" + selected());
            finish();
        });
    }

    private void finish() {
        stage.close();
        System.out.println("SMOKE script: problemi=" + failures);
        deer.client.app.repo.RepoSmoke.run(failures);
        done.accept(failures.isEmpty());
    }

    /** Scrive {@code name} nella prossima finestra che chiede un nome e preme «OK». */
    private void answer(String name) {
        answer(name, 0);
    }

    /** La domanda arriva quando il nome da proporre è trovato, fuori dal thread JavaFX: si aspetta. */
    private void answer(String name, int attempt) {
        PauseTransition p = new PauseTransition(Duration.millis(50));
        p.setOnFinished(e -> Platform.runLater(() -> {
            List<DialogPane> asking = asking();
            if (!asking.isEmpty()) {
                answered = true;
                DialogPane d = asking.getLast();
                ((TextField) d.lookup(".text-field")).setText(name);
                ((javafx.scene.control.Button) d.lookupButton(ButtonType.OK)).fire();
            } else if (attempt == 200) {
                throw new IllegalStateException("nessuna finestra chiede un nome: " + I18n.t("scripts.name"));
            } else {
                answer(name, attempt + 1);
            }
        }));
        p.play();
    }

    private static List<DialogPane> asking() {
        return List.copyOf(Window.getWindows()).stream()
                .filter(w -> w.getScene() != null && w.getScene().getRoot() instanceof DialogPane d
                        && d.lookup(".text-field") instanceof TextField)
                .map(w -> (DialogPane) w.getScene().getRoot()).toList();
    }

    private static int questions() {
        return asking().size();
    }

    private void await(String what, BooleanSupplier ready, Runnable then) {
        await(what, ready, then, 0);
    }

    private void await(String what, BooleanSupplier ready, Runnable then, int attempt) {
        if (ready.getAsBoolean()) {
            then.run();
        } else if (attempt == 200) {
            failures.add("mai arrivato: " + what);
            gate.countDown();
            finish();
        } else {
            PauseTransition p = new PauseTransition(Duration.millis(50));
            p.setOnFinished(e -> Platform.runLater(() -> await(what, ready, then, attempt + 1)));
            p.play();
        }
    }

    private void check(boolean ok, String problem) {
        if (!ok) {
            failures.add(problem);
        }
    }

    @SuppressWarnings("unchecked")
    private TreeView<ScriptFolder.Entry> tree() {
        return (TreeView<ScriptFolder.Entry>) pane.lookup(".tree-view");
    }

    private Path selected() {
        TreeItem<ScriptFolder.Entry> item = tree().getSelectionModel().getSelectedItem();
        return item == null ? null : item.getValue().path();
    }

    private TreeItem<ScriptFolder.Entry> item(Path p) {
        TreeView<ScriptFolder.Entry> tree = tree();
        return tree == null || tree.getRoot() == null ? null : find(tree.getRoot(), p);
    }

    private static TreeItem<ScriptFolder.Entry> find(TreeItem<ScriptFolder.Entry> item, Path p) {
        if (item.getValue().path().equals(p)) {
            return item;
        }
        return item.getChildren().stream().map(c -> find(c, p)).filter(java.util.Objects::nonNull).findFirst()
                .orElse(null);
    }
}
