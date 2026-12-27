package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.grid.BulkEdit;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.transfer.ImportCsvDialog;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.beans.InvalidationListener;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * «Aggiorna i dati», dopo il modo «griglia» e sullo stesso database:
 * F5 e il pulsante della barra rileggono le righe tenendo filtro, ordine,
 * larghezza delle colonne e cella scelta; con modifiche non salvate si chiede,
 * e una modifica cominciata durante la rilettura non si perde; dopo «Importa
 * CSV» la scheda aperta sulla tabella si rilegge da sola; nell'editor SQL F5
 * riesegue la query del risultato, ma mai un'istruzione che scrive.
 */
public final class RiletturaSmoke {
    private static final MetaNode CLIENTI = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<MetaNode, ObjectEditorTab.Page> openObject;
    private final Consumer<String> runInEditor;
    private final ConnectionProfile profile;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    /** Come rispondere ai prossimi dialoghi, in ordine. */
    private final Deque<ButtonBar.ButtonData> answers = new ArrayDeque<>();
    /** Che cosa fare in una finestra prima di rispondere. */
    private Consumer<DialogPane> beforeAnswer = p -> { };
    private final Set<DialogPane> answered = Collections.newSetFromMap(new WeakHashMap<>());
    private final Timeline dialogs = new Timeline(new KeyFrame(Duration.millis(100), e -> answer()));
    private ObjectEditorTab tab;
    private SqlEditorTab editor;
    private ResultsView view;

    public RiletturaSmoke(Stage stage, AppContext app, BiConsumer<MetaNode, ObjectEditorTab.Page> openObject,
            Consumer<String> runInEditor, ConnectionProfile profile, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openObject = openObject;
        this.runInEditor = runInEditor;
        this.profile = profile;
        this.finish = finish;
    }

    public void run() {
        dialogs.setCycleCount(Animation.INDEFINITE);
        dialogs.play();
        openObject.accept(CLIENTI, ObjectEditorTab.Page.DATA);
        waitFor(() -> chosen() instanceof ObjectEditorTab o && o.node().name().equals("clienti")
                && find(o.getContent()) != null && find(o.getContent()).rowCount() == 3, () -> {
                    tab = (ObjectEditorTab) chosen();
                    view = find(tab.getContent());
                    view.clearChanges();
                    tab.dataFilters().whereField().setText("id >= 1");
                    orderBy().setText("nome DESC");
                    tab.loadData();
                    waitFor(() -> names().equals(List.of("Grace", "Alan", "Ada")), this::keepsPlace,
                            "clienti in ordine di nome");
                }, "scheda di clienti");
    }

    // ------------------------------------------------- pagina Dati

    private void keepsPlace() {
        view.gridColumn(column("citta")).setPrefWidth(333);
        view.selectCell(2, column("nome"));
        sql("INSERT INTO clienti (nome, citta) VALUES ('Bruna', 'Bari')", () -> {
            f5();
            check(view.rowCount() > 0, "durante la rilettura la griglia si svuota");
            waitFor(() -> view.rowCount() == 4, () -> {
                kept("F5", List.of("Grace", "Bruna", "Alan", "Ada"), 3);
                sql("DELETE FROM clienti WHERE nome = 'Bruna'", () -> {
                    refreshButton().fire();
                    waitFor(() -> view.rowCount() == 3, () -> {
                        kept("pulsante", List.of("Grace", "Alan", "Ada"), 2);
                        editedMeanwhile();
                    }, "rilettura con il pulsante");
                });
            }, "rilettura con F5");
        });
    }

    /** Righe attese, e filtro, ordine, larghezza e cella scelta come prima: Ada, nella colonna del nome. */
    private void kept(String how, List<String> expected, int row) {
        var cells = view.grid().getSelectionModel().getSelectedCells();
        String cell = cells.size() == 1 ? cells.getFirst().getRow() + "," + cells.getFirst().getTableColumn()
                .getUserData() : cells.size() + " celle";
        double width = view.gridColumn(column("citta")).getWidth();
        System.out.println("SMOKE rilettura: " + how + " righe=" + names() + " cella=" + cell + " larghezza=" + width);
        check(names().equals(expected), how + ": righe " + names());
        check(cell.equals(row + "," + column("nome")), how + ": cella scelta " + cell);
        check(width == 333, how + ": larghezza " + width);
        check(tab.dataFilters().whereField().getText().equals("id >= 1")
                && orderBy().getText().equals("nome DESC"), how + ": filtro o ordine persi");
    }

    /** L'utente cambia una cella mentre le righe arrivano: la modifica resta, le righe nuove no. */
    private void editedMeanwhile() {
        f5();
        change();
        later(1.5, () -> {
            check(view.changeCount() == 1 && view.rowCount() == 3, "la modifica fatta durante la rilettura si è persa");
            unsaved();
        });
    }

    private void unsaved() {
        answers.add(ButtonBar.ButtonData.CANCEL_CLOSE);
        f5();
        check(answers.isEmpty(), "con modifiche non salvate F5 non chiede");
        check(view.changeCount() == 1, "dopo «Annulla» la modifica si è persa");
        file("nome;citta\nDora;Pisa\n", first -> {
            // L'importazione riesce, ma la griglia con una modifica in sospeso non si rilegge.
            answers.add(ButtonBar.ButtonData.OK_DONE);
            answers.add(ButtonBar.ButtonData.OK_DONE);
            ImportCsvDialog.importFile(app, profile, CLIENTI, first);
            waitFor(answers::isEmpty, () -> later(1, () -> {
                check(view.changeCount() == 1 && view.rowCount() == 3,
                        "l'importazione ha riletto una griglia con modifiche in sospeso");
                answers.add(ButtonBar.ButtonData.OK_DONE);
                f5();
                check(answers.isEmpty(), "F5 non chiede per la modifica in sospeso");
                waitFor(() -> view.rowCount() == 4 && !view.hasChanges(), this::imports, "rilettura dopo il sì");
            }), "prima importazione");
        });
    }

    /** Senza filtro né ordine le pagine si leggono per chiave, dove il motore lo permette. */
    private void imports() {
        tab.dataFilters().whereField().setText("colonna_che_non_esiste = 1");
        slow();
        tab.loadData();
        locked();
        waitFor(view::isEditable, this::unfiltered, "dopo un filtro sbagliato le righe rimaste si modificano ancora");
    }

    /** Mentre arrivano altre righe quelle mostrate non si modificano: la modifica si perderebbe. */
    private void locked() {
        check(view.rowCount() > 0, "mentre si legge con un altro filtro la griglia si svuota");
        change();
        check(!view.isEditable() && !view.hasChanges(), "si modifica una riga che sta per sparire");
    }

    private void unfiltered() {
        check(view.rowCount() == 4, "dopo un filtro sbagliato restano le righe di prima: " + view.rowCount());
        tab.dataFilters().whereField().clear();
        orderBy().clear();
        slow();
        tab.loadData();
        locked();
        waitFor(() -> view.rowCount() == 4 && names().getFirst().equals("Ada"), () -> {
            view.selectCell(1, column("nome"));
            neverEmpty();
        }, "clienti senza filtro");
    }

    /** Nemmeno per un momento le righe spariscono, anche se a metà strada si cambia modo di leggere le pagine. */
    private void neverEmpty() {
        boolean[] emptied = new boolean[1];
        InvalidationListener watch = o -> emptied[0] |= view.grid().getColumns().isEmpty();
        view.grid().getColumns().addListener(watch);
        sql("UPDATE clienti SET nome = 'Dora B' WHERE nome = 'Dora'", () -> {
            f5();
            waitFor(() -> names().contains("Dora B"), () -> {
                view.grid().getColumns().removeListener(watch);
                System.out.println("SMOKE rilettura: pagine per chiave, griglia svuotata=" + emptied[0]);
                check(!emptied[0], "rileggendo le pagine per chiave la griglia si svuota");
                importsAnother();
            }, "rilettura senza filtro");
        });
    }

    private void importsAnother() {
        // Due colonne con lo stesso nome: conta quella scelta, non la prima che si chiama così.
        file("nome;nome\nEnea;Roma\n", second -> {
            beforeAnswer = this::chooseSecondName;
            answers.add(ButtonBar.ButtonData.OK_DONE);
            answers.add(ButtonBar.ButtonData.OK_DONE);
            ImportCsvDialog.importFile(app, profile, CLIENTI, second);
            waitFor(() -> answers.isEmpty() && names().contains("Enea"), () -> {
                var cells = view.grid().getSelectionModel().getSelectedCells();
                System.out.println("SMOKE rilettura: dopo l'importazione righe=" + names() + " celle=" + cells.size());
                check(cells.size() == 1 && cells.getFirst().getRow() == 1, "dopo l'importazione cella scelta persa");
                check("Roma".equals(cityOf("Enea")), "colonne omonime: la città di Enea è " + cityOf("Enea"));
                inEditor();
            }, "la griglia aperta non mostra le righe importate");
        });
    }

    /** Nella finestra d'importazione dà a «citta» la seconda colonna del file. */
    private void chooseSecondName(DialogPane pane) {
        List<ComboBox<?>> combos = pane.lookupAll(".combo-box").stream().filter(ComboBox.class::isInstance)
                .<ComboBox<?>>map(n -> (ComboBox<?>) n).toList();
        combos.get(column("citta")).getSelectionModel().select(2);
        System.out.println("SMOKE rilettura: colonne scelte=" + combos.stream().map(ComboBox::getValue).toList());
        beforeAnswer = p -> { };
    }

    private String cityOf(String name) {
        return String.valueOf(view.shown().get(names().indexOf(name)).get(column("citta")));
    }

    // ------------------------------------------------- editor SQL

    private void inEditor() {
        String query = "SELECT id, nome FROM clienti ORDER BY nome";
        runInEditor.accept(query);
        waitFor(() -> chosen() instanceof SqlEditorTab e && e.mainResults().rowCount() == 5, () -> {
            editor = (SqlEditorTab) chosen();
            view = editor.mainResults();
            view.gridColumn(1).setPrefWidth(222);
            view.selectCell(1, 1);
            sql("INSERT INTO clienti (nome) VALUES ('Zoe')", () -> {
                f5();
                check(view.rowCount() > 0, "editor: durante la rilettura la griglia si svuota");
                waitFor(() -> view.rowCount() == 6, () -> {
                    var cells = view.grid().getSelectionModel().getSelectedCells();
                    System.out.println("SMOKE rilettura: editor righe=" + names() + " celle=" + cells.size());
                    check(cells.size() == 1 && cells.getFirst().getRow() == 1, "editor: cella scelta persa");
                    check(view.gridColumn(1).getWidth() == 222, "editor: larghezza persa");
                    check(editor.code().getText().equals(query),
                            "editor: il testo è cambiato");
                    neverWrites();
                }, "editor: rilettura con F5");
            });
        }, "editor: primo risultato");
    }

    /** Un'istruzione che scrive e restituisce righe non si ripete con F5. */
    private void neverWrites() {
        runInEditor.accept("INSERT INTO clienti (nome) VALUES ('Una') RETURNING id, nome");
        waitFor(() -> chosen() instanceof SqlEditorTab e && e != editor && e.mainResults().rowCount() == 1, () -> {
            f5();
            later(1, () -> app.sessions().connect(profile).thenCompose(s -> s.execute(
                    "SELECT id FROM clienti WHERE nome = 'Una'", new ExecutionOptions(200, 200, true)))
                    .whenComplete((r, e) -> Platform.runLater(() -> {
                        int rows = r instanceof deer.client.db.ExecutionResult.Rows found ? found.rows().size() : -1;
                        System.out.println("SMOKE rilettura: scritture dopo F5=" + rows);
                        check(rows == 1, "F5 ha ripetuto un INSERT … RETURNING: " + rows);
                        // Le righe aggiunte non restano, e la chiusura non chiede della transazione aperta.
                        rollback(this::capped);
                    })));
        }, "editor: INSERT … RETURNING");
    }

    // ------------------------------------------------- tetto di righe

    /** Con un ordine scelto la griglia si ferma a 5.000 righe, lo dice e sa rileggere senza tetto. */
    private void capped() {
        sql("CREATE TABLE molte AS WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 6234) "
                + "SELECT i AS id, 'riga ' || i AS nome FROM n", () -> {
            openObject.accept(new MetaNode(MetaKind.TABLE, "molte", null, null, null, null, "", false),
                    ObjectEditorTab.Page.DATA);
            waitFor(() -> chosen() instanceof ObjectEditorTab o && o.node().name().equals("molte")
                    && find(o.getContent()) != null && find(o.getContent()).rowCount() == 200, () -> {
                        tab = (ObjectEditorTab) chosen();
                        view = find(tab.getContent());
                        orderBy().setText("id DESC");
                        tab.loadData();
                        waitFor(() -> view.rowCount() == 200 && lastId() == 6035, () -> {
                            button("grid.loadAll").fire();
                            waitFor(() -> view.rowCount() >= 5000 && !view.pageInFlight(), () -> later(0.5,
                                    this::liftCap), "molte righe fino al tetto");
                        }, "molte righe in ordine");
                    }, "scheda di molte righe");
        });
    }

    private void liftCap() {
        System.out.println("SMOKE rilettura: tetto, righe=" + view.rowCount() + " riga=" + view.summaryDetailText());
        check(view.rowCount() == 5000 && lastId() == 1235, "tetto: righe " + view.rowCount() + " ultima " + lastId());
        check(view.summaryDetailText().contains(I18n.t("results.cap.reached", 5000)), "il tetto non si vede: "
                + view.summaryDetailText());
        check(!button("grid.loadAll").isVisible(), "al tetto resta «Carica tutte»");
        button("results.cap.lift").fire();
        waitFor(() -> view.rowCount() == 200, () -> {
            button("grid.loadAll").fire();
            waitFor(() -> view.rowCount() == 6234, () -> {
                System.out.println("SMOKE rilettura: senza tetto, ultima=" + lastId() + " riga="
                        + view.summaryDetailText());
                check(lastId() == 1 && !view.summaryDetailText().contains(I18n.t("results.cap.reached", 5000)),
                        "senza tetto: ultima " + lastId() + " " + view.summaryDetailText());
                rollback(this::end);
            }, "tutte le righe senza tetto");
        }, "rilettura senza tetto");
    }

    private long lastId() {
        return ((Number) view.shown().getLast().get(column("id"))).longValue();
    }

    /** Il pulsante della griglia con quel testo; anche nascosto. */
    private Button button(String key) {
        return view.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> I18n.t(key).equals(b.getText())).findFirst().orElseThrow();
    }

    private void rollback(Runnable then) {
        app.sessions().connect(profile).thenCompose(DatabaseSession::rollback)
                .whenComplete((done, x) -> Platform.runLater(then));
    }

    // ------------------------------------------------- aiuti

    private Tab chosen() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            Tab t = ((TabPane) n).getSelectionModel().getSelectedItem();
            if (t instanceof ObjectEditorTab || t instanceof SqlEditorTab) {
                return t;
            }
        }
        return null;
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

    private int column(String label) {
        for (int i = 0; i < view.columns().size(); i++) {
            if (view.columns().get(i).label().equalsIgnoreCase(label)) {
                return i;
            }
        }
        return -1;
    }

    private List<String> names() {
        int nome = column("nome");
        return view.shown().stream().map(r -> String.valueOf(r.get(nome))).toList();
    }

    /** Preme F5 come fa la finestra: con la scorciatoia della voce del menu. */
    private void f5() {
        stage.getScene().getAccelerators().get(new KeyCodeCombination(KeyCode.F5)).run();
    }

    private TextField orderBy() {
        return tab.getContent().lookupAll(".data-bar .text-field").stream().map(TextField.class::cast)
                .filter(f -> f != tab.dataFilters().whereField()).findFirst().orElseThrow();
    }

    private Button refreshButton() {
        return tab.getContent().lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getTooltip() != null && b.getTooltip().getText().equals(I18n.t("menu.refreshData")))
                .findFirst().orElseThrow();
    }

    private void change() {
        view.selectCell(0, column("citta"));
        view.features().bulkEdit(BulkEdit.affix("[", "]"));
    }

    /**
     * Tiene occupata la sessione: la lettura chiesta subito dopo aspetta il suo turno. Senza, SQLite può
     * aver già risposto quando la scheda va a vedere, e di una lettura in corso non resta niente da provare.
     */
    private void slow() {
        sql("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 10000000) "
                + "SELECT count(*) FROM n", () -> { });
    }

    /** Un'altra mano cambia la tabella; poi si va avanti. */
    private void sql(String text, Runnable then) {
        app.sessions().connect(profile).thenCompose(s -> s.execute(text, new ExecutionOptions(200, 200, true)))
                .whenComplete((r, e) -> Platform.runLater(() -> {
                    check(e == null, text + ": " + e);
                    then.run();
                }));
    }

    private void file(String text, Consumer<Path> then) {
        CompletableFuture.supplyAsync(() -> {
            try {
                return Files.writeString(Files.createTempFile("deer-rilettura", ".csv"), text);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).whenComplete((f, e) -> Platform.runLater(() -> then.accept(f)));
    }

    /** Risponde ai dialoghi attesi. Gira anche mentre un dialogo aspetta. */
    private void answer() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (answers.isEmpty() || !w.isShowing() || w.getScene() == null
                    || !(w.getScene().getRoot() instanceof DialogPane pane) || !answered.add(pane)) {
                continue;
            }
            beforeAnswer.accept(pane);
            ButtonBar.ButtonData wanted = answers.poll();
            for (ButtonType t : pane.getButtonTypes()) {
                if (t.getButtonData() == wanted) {
                    System.out.println("SMOKE rilettura: dialogo «" + pane.getHeaderText() + "» → " + t.getText());
                    Platform.runLater(((Button) pane.lookupButton(t))::fire);
                }
            }
        }
    }

    private void end() {
        dialogs.stop();
        System.out.println("SMOKE rilettura: problemi=" + failures);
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
        // Fuori dall'animazione, perché F5 può aprire una domanda e aspettarne la risposta.
        p.setOnFinished(e -> Platform.runLater(r));
        p.play();
    }
}
