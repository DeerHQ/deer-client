package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.transfer.PasteTableDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Copia e incolla fra due griglie con gli appunti del sistema: Ctrl+C
 * nel risultato di una query, Ctrl+V nella pagina Dati di una tabella e
 * «Salva»; poi si rilegge dal database. Spazi, tabulazioni, a capo, vuoti e
 * NULL arrivano come sono; con nomi diversi si chiede dove vanno le colonne.
 */
public final class CopiaGriglieSmoke {
    private static final String RECOPIE = "SELECT 1 AS id, '  A   4  ' AS code, 'ligne  2' AS adresse"
            + " UNION ALL SELECT 2,'A 4','deuxième  É'"
            + " UNION ALL SELECT 3,'A' || char(9) || '4','臺北' || char(13) || '台北'"
            + " UNION ALL SELECT 4,'ABC  ', 'ligne' || char(10) || '3' UNION ALL SELECT 5,'ABC', ''"
            + " UNION ALL SELECT 6,'   ', NULL";
    private static final String RUBRICA = "SELECT 41 AS id, 'adresse' AS code, 'code' AS adresse"
            + " UNION ALL SELECT 42, 'B4', 'Rue Bleue' UNION ALL SELECT 43, 'D6', 'Place Verte'";

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<MetaNode, ObjectEditorTab.Page> openObject;
    private final Consumer<String> runInEditor;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    private final List<String> dialogs = new ArrayList<>();
    private final Set<DialogPane> answered = Collections.newSetFromMap(new WeakHashMap<>());
    private final Timeline answers = new Timeline(new KeyFrame(Duration.millis(100), e -> answer()));
    private List<List<String>> expected;

    public CopiaGriglieSmoke(Stage stage, AppContext app, BiConsumer<MetaNode, ObjectEditorTab.Page> openObject,
            Consumer<String> runInEditor, ConnectionProfile profile, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openObject = openObject;
        this.runInEditor = runInEditor;
        this.profile = profile;
        this.finish = finish;
    }

    public void run() {
        answers.setCycleCount(Animation.INDEFINITE);
        answers.play();
        sql("CREATE TABLE recopie(id INTEGER PRIMARY KEY, code TEXT, adresse TEXT)", a ->
                sql("CREATE TABLE rubrica(num TEXT PRIMARY KEY, libelle TEXT, localite TEXT)", b ->
                        sql("SELECT id, quote(code), quote(adresse) FROM (" + RECOPIE + ")", r -> {
                            expected = r;
                            copy(RECOPIE, 6, () -> paste("recopie", 6, this::sameNames));
                        })));
    }

    private void sameNames() {
        check(dialogs.isEmpty(), "stessi nomi: si apre " + dialogs);
        sql("SELECT id, quote(code), quote(adresse) FROM recopie ORDER BY id", r -> {
            check(r.equals(expected), "valori incollati: " + r);
            PasteTableDialog.show(app, profile, null, null, () -> { });
            waitFor(() -> dialogs.size() == 1, () -> newTable(40), "finestra della tabella nuova");
        });
    }

    /** La tabella si crea in background: si aspetta che ci siano le righe. */
    private void newTable(int left) {
        app.sessions().connect(profile).thenCompose(s -> s.execute("SELECT id, quote(code), quote(adresse) FROM appunti"
                + " ORDER BY id", new ExecutionOptions(200, 200, true))).whenComplete((r, e) -> Platform.runLater(() -> {
                    List<List<String>> rows = e == null ? texts(r) : List.of();
                    if (rows.size() < 6 && left > 0) {
                        later(0.25, () -> newTable(left - 1));
                        return;
                    }
                    check(rows.equals(expected), "tabella nuova: " + rows + " " + e);
                    dialogs.clear();
                    copy(RUBRICA, 3, () -> paste("rubrica", 3, this::otherNames));
                }));
    }

    private void otherNames() {
        check(dialogs.equals(List.of(I18n.t("paste.map.header"))), "nomi diversi: finestre " + dialogs);
        sql("SELECT num, libelle, localite FROM rubrica ORDER BY num", r -> {
            check(r.equals(List.of(List.of("41", "adresse", "code"), List.of("42", "B4", "Rue Bleue"),
                    List.of("43", "D6", "Place Verte"))), "rubrica: " + r);
            end();
        });
    }

    // ------------------------------------------------------------------ attrezzi

    private void copy(String query, int rows, Runnable then) {
        runInEditor.accept(query);
        waitFor(() -> chosen() instanceof SqlEditorTab e && e.mainResults().rowCount() == rows, () -> {
            var grid = ((SqlEditorTab) chosen()).mainResults().grid();
            grid.getSelectionModel().selectAll();
            press(grid, KeyCode.C);
            then.run();
        }, "risultato da copiare");
    }

    private void paste(String table, int rows, Runnable then) {
        openObject.accept(new MetaNode(MetaKind.TABLE, table, null, null, null, null, "", false),
                ObjectEditorTab.Page.DATA);
        waitFor(() -> chosen() instanceof ObjectEditorTab o && o.node().name().equals(table)
                && find(o.getContent()) != null && find(o.getContent()).isEditable(), () -> {
                    ResultsView view = find(((ObjectEditorTab) chosen()).getContent());
                    press(view.grid(), KeyCode.V);
                    System.out.println("SMOKE copia: incollate in " + table + " righe=" + view.rowCount());
                    check(view.rowCount() == rows, table + ": righe incollate " + view.rowCount());
                    save(view).fire();
                    waitFor(() -> !view.hasChanges(), then, "salvataggio di " + table);
                }, "griglia di " + table);
    }

    private static void press(Node node, KeyCode key) {
        node.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", key, false, true, false, false));
    }

    private static Button save(ResultsView view) {
        return view.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> ("✓ " + I18n.t("data.save")).equals(b.getText())).findFirst().orElseThrow();
    }

    private Tab chosen() {
        return stage.getScene().getRoot().lookupAll(".tab-pane").stream().map(TabPane.class::cast)
                .map(p -> p.getSelectionModel().getSelectedItem())
                .filter(t -> t instanceof ObjectEditorTab || t instanceof SqlEditorTab).findFirst().orElse(null);
    }

    private static ResultsView find(Node node) {
        if (node instanceof ResultsView r) {
            return r;
        }
        if (node instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                ResultsView r = find(c);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    private static List<List<String>> texts(ExecutionResult r) {
        return r instanceof ExecutionResult.Rows rows
                ? rows.rows().stream().map(l -> l.stream().map(String::valueOf).toList()).toList() : List.of();
    }

    private void sql(String text, Consumer<List<List<String>>> then) {
        // Con la conferma: le griglie leggono la struttura da un'altra connessione, e la chiusura non deve chiedere.
        app.sessions().connect(profile).thenCompose(s -> s.execute(text, new ExecutionOptions(200, 200, true))
                .thenCompose(r -> s.commit().thenApply(done -> r)))
                .whenComplete((r, e) -> Platform.runLater(() -> {
                    check(e == null, text + ": " + e);
                    then.accept(e == null ? texts(r) : List.of());
                }));
    }

    /** Conferma ogni finestra, e tiene i loro titoli. */
    private void answer() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (w.isShowing() && w.getScene() != null && w.getScene().getRoot() instanceof DialogPane pane
                    && answered.add(pane)) {
                dialogs.add(pane.getHeaderText());
                System.out.println("SMOKE copia: finestra «" + pane.getHeaderText() + "»");
                for (ButtonType t : pane.getButtonTypes()) {
                    if (t.getButtonData() == ButtonBar.ButtonData.OK_DONE) {
                        Platform.runLater(((Button) pane.lookupButton(t))::fire);
                    }
                }
            }
        }
    }

    private void end() {
        answers.stop();
        System.out.println("SMOKE copia: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void waitFor(BooleanSupplier condition, Runnable then, String what) {
        poll(condition, 60, then, what);
    }

    private void poll(BooleanSupplier condition, int left, Runnable then, String what) {
        later(0.25, () -> {
            if (condition.getAsBoolean()) {
                then.run();
            } else if (left <= 0) {
                failures.add("tempo scaduto: " + what);
                end();
            } else {
                poll(condition, left - 1, then, what);
            }
        });
    }

    private void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        // Fuori dall'animazione, perché incollare può aprire una finestra e aspettarne la risposta.
        p.setOnFinished(e -> Platform.runLater(r));
        p.play();
    }
}
