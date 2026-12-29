package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.grid.ValueEditors;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.widgets.RecordView;
import deer.client.core.ConnectionProfile;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DataEditor;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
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
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableRow;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * «Salva» scrive ciò che si vede: una riga duplicata è uguale all'originale anche con un NULL, con i
 * testi {@code [NULL]} e {@code [DEFAULT]} e con valori di cui la griglia ha solo l'inizio; un elenco
 * distingue il NULL dal testo che gli somiglia. Gira su SQLite alla fine del modo «griglia», e da sola con
 * {@code -PsmokeArgs=valori}, anche su PostgreSQL ({@code UiSmoke}).
 */
public final class ValoriCertiSmoke {
    private static final String TABLE = "depositos";
    private static final int LONG_TEXT = 540_000;

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<MetaNode, ObjectEditorTab.Page> openObject;
    private final ConnectionProfile profile;
    private final List<String> failures;
    private final Runnable then;
    private final boolean postgres;
    private final Deque<ButtonType> answers = new ArrayDeque<>();
    private final Timeline dialogs = new Timeline(new KeyFrame(Duration.millis(100), e -> answer()));
    private ResultsView view;

    /**
     * @param failures dove si aggiungono i problemi
     * @param then che cosa fare alla fine, anche se qualcosa non va
     */
    public ValoriCertiSmoke(Stage stage, AppContext app, BiConsumer<MetaNode, ObjectEditorTab.Page> openObject,
            ConnectionProfile profile, List<String> failures, Runnable then) {
        this.stage = stage;
        this.app = app;
        this.openObject = openObject;
        this.profile = profile;
        this.failures = failures;
        this.then = then;
        this.postgres = profile.driverId().equals("postgresql");
    }

    public void run() {
        DuplicaJsonSmoke.run(failures);
        dialogs.setCycleCount(Animation.INDEFINITE);
        dialogs.play();
        if (postgres) {
            // La password vuota del server di prova.
            answers.add(ButtonType.OK);
        }
        String create = postgres
                ? "CREATE TABLE depositos (id SERIAL PRIMARY KEY, codigo TEXT DEFAULT 'auto', nota TEXT DEFAULT 'normal',"
                        + " datos BYTEA)"
                : "CREATE TABLE depositos (id INTEGER PRIMARY KEY, codigo TEXT DEFAULT 'auto',"
                        + " nota TEXT DEFAULT 'normal', datos BLOB)";
        String rows = postgres
                ? "('primero',NULL,decode('abbacc','hex')),('[DEFAULT]','[NULL]',decode('010203','hex')),"
                        + "('tercero',repeat('0',540000),decode(repeat('00',360000),'hex'))"
                : "('primero',NULL,X'ABBACC'),('[DEFAULT]','[NULL]',X'010203'),"
                        + "('tercero',hex(zeroblob(270000)),zeroblob(360000))";
        sql(create, a -> sql("INSERT INTO depositos(codigo,nota,datos) VALUES " + rows, b -> {
            openObject.accept(new MetaNode(MetaKind.TABLE, TABLE, null, postgres ? "public" : null, null, null, "", false),
                    ObjectEditorTab.Page.DATA);
            waitFor(() -> open(TABLE) && view.rowCount() == 3 && view.isEditable(), this::duplicate, "dati di depositos");
        }));
    }

    private void duplicate() {
        selectAll();
        // La lettura dei valori interi comincia dopo la seconda pressione: su SQLite può finire prima, e allora
        // la seconda è un comando nuovo, che copia la copia.
        ResultsView.LobLoader loader = view.lobLoader();
        CompletableFuture<Void> pressed = new CompletableFuture<>();
        view.setLobLoader((columns, row, column, whole) ->
                pressed.thenCompose(done -> loader.load(columns, row, column, whole)));
        button(I18n.t("grid.duplicateRow")).fire();
        // Una seconda pressione mentre si leggono i valori interi non duplica due volte.
        button(I18n.t("grid.duplicateRow")).fire();
        view.setLobLoader(loader);
        pressed.complete(null);
        waitFor(() -> view.rowCount() == 6, () -> {
            List<RowChange> changes = view.pendingChanges();
            check(changes.size() == 3, "copie: " + changes.size());
            Map<String, Object> first = ((RowChange.Insert) changes.get(0)).values();
            Map<String, Object> second = ((RowChange.Insert) changes.get(1)).values();
            Map<String, Object> third = ((RowChange.Insert) changes.get(2)).values();
            check(first.containsKey("nota") && first.get("nota") == null, "il NULL della riga copiata non si scrive");
            check(DataEditor.isDefault(first.get("id")), "la chiave della copia non è DEFAULT: " + first.get("id"));
            check("[DEFAULT]".equals(text(second, "codigo")) && "[NULL]".equals(text(second, "nota"))
                            && !DataEditor.isDefault(second.get("codigo")),
                    "i testi [DEFAULT] e [NULL] non restano testo: " + second);
            check(String.valueOf(third.get("nota")).length() == LONG_TEXT, "il testo lungo è copiato in parte");
            button("✓ " + I18n.t("data.save")).fire();
            waitFor(() -> view.rowCount() == 6 && !view.hasChanges() && view.isEditable(), () ->
                    sql("SELECT count(*) FROM depositos a JOIN depositos b ON b.id = a.id + 3 AND b.codigo = a.codigo"
                            + " AND b.nota IS NOT DISTINCT FROM a.nota AND b.datos = a.datos", r -> {
                                System.out.println("SMOKE valori: copie uguali=" + r);
                                check(r.equals(List.of(List.of("3"))), "copie uguali all'originale: " + r);
                                choices();
                            }), "salvataggio delle copie");
        }, "copie delle righe");
    }

    /** Il testo di una cella copiata, che tiene il valore letto. */
    private static String text(Map<String, Object> copy, String column) {
        return String.valueOf(copy.get(column));
    }

    /** Un elenco che ha fra i valori i testi {@code [NULL]} e {@code [DEFAULT]}. */
    private void choices() {
        view.features().setEnumValues(Map.of("nota", List.of("normal", "[NULL]", "[DEFAULT]")));
        choose(0, 1, () -> choose(1, 2, () -> choose(4, 3, () -> {
            List<Object> written = view.pendingChanges().stream()
                    .map(c -> ((RowChange.Update) c).newValues().get("nota")).toList();
            check(written.equals(java.util.Arrays.asList("[NULL]", "[DEFAULT]", null)), "scelte dall'elenco: " + written);
            button("✓ " + I18n.t("data.save")).fire();
            waitFor(() -> !view.hasChanges() && view.isEditable(), () ->
                    sql("SELECT nota FROM depositos WHERE id IN (1, 2, 5) ORDER BY id", r -> {
                        System.out.println("SMOKE valori: scelte=" + r);
                        check(r.equals(List.of(List.of("[NULL]"), List.of("[DEFAULT]"), List.of("null"))),
                                "scelte salvate: " + r);
                        view.features().setEnumValues(Map.of());
                        list();
                    }), "salvataggio delle scelte");
        })));
    }

    private void choose(int row, int item, Runnable next) {
        int col = column("nota");
        view.selectCell(row, col);
        edit(row, view.gridColumn(col));
        // La scelta la annuncia la skin dell'elenco: prima di averlo disegnato non si sceglie.
        waitFor(() -> view.grid().lookup(".combo-box") instanceof ComboBox<?> c && c.getSkin() != null, () -> {
            ((ComboBox<?>) view.grid().lookup(".combo-box")).getSelectionModel().select(item);
            later(0.3, next);
        }, "elenco nella cella " + row);
    }

    private <T> void edit(int row, javafx.scene.control.TableColumn<List<Object>, T> column) {
        view.grid().edit(row, column);
    }

    /** «OK» senza toccare nulla lascia la lista com'era. */
    private void list() {
        String text = "{[NULL],prova,\"NULL\",NULL}";
        answers.add(ButtonType.OK);
        Optional<String> out = ValueEditors.editArray(text);
        check(out.equals(Optional.of(text)), "lista confermata senza modifiche: " + out);
        unread();
    }

    /** Se un valore non si legge intero si chiede, e con un sì la copia mostra che prende il predefinito. */
    private void unread() {
        view.setLobLoader(null);
        view.grid().getSelectionModel().clearSelection();
        view.selectCell(5, column("codigo"));
        answers.add(ButtonType.CANCEL);
        button(I18n.t("grid.duplicateRow")).fire();
        waitFor(answers::isEmpty, () -> later(0.3, () -> {
            check(!view.hasChanges(), "con «Annulla» la riga si copia lo stesso");
            answers.add(ButtonType.OK);
            button(I18n.t("grid.duplicateRow")).fire();
            waitFor(view::hasChanges, () -> {
                Map<String, Object> copy = ((RowChange.Insert) view.pendingChanges().getFirst()).values();
                check(DataEditor.isDefault(copy.get("nota")) && DataEditor.isDefault(copy.get("datos"))
                        && "tercero".equals(text(copy, "codigo")), "copia di valori non letti: " + copy);
                view.clearChanges();
                if (postgres) {
                    special();
                } else {
                    recordField();
                }
            }, "copia dopo il sì");
        }), "domanda per un valore non letto");
    }

    private void recordField() {
        view.selectCell(0, column("codigo"));
        view.lookupAll(".toggle-button").stream().filter(n -> n instanceof ToggleButton t
                && I18n.t("results.record").equals(t.getText())).map(ToggleButton.class::cast).findFirst()
                .orElseThrow().fire();
        int note = column("nota");
        waitFor(() -> recordFieldRow(note).isPresent(), () -> {
            recordFieldRow(note).orElseThrow().fireEvent(new MouseEvent(MouseEvent.MOUSE_CLICKED, 0, 0, 0, 0,
                    MouseButton.PRIMARY, 2, false, false, false, false, false, false, false, false, false, false, null));
            var area = (TextArea) view.lookup(".value-viewer").lookup(".text-area");
            check("[NULL]".equals(area.getText()), "il pannello non mostra la nota del record");
            area.setText("Torino");
            button(I18n.t("widgets.value.apply")).fire();
            button("✓ " + I18n.t("data.save")).fire();
            waitFor(() -> !view.hasChanges() && view.isEditable(), () ->
                    sql("SELECT codigo, nota FROM depositos WHERE id = 1", r -> {
                        check(r.equals(List.of(List.of("primero", "Torino"))), "campo del record salvato: " + r);
                        end();
                    }), "salvataggio del campo del record");
        }, "campo nota nella vista Record");
    }

    private Optional<Node> recordFieldRow(int column) {
        return view.lookupAll(".record-view .table-row-cell").stream().filter(n -> n instanceof TableRow<?> row
                && row.getItem() instanceof RecordView.Field f && f.index() == column).findFirst();
    }

    /** Un enum e un array veri di PostgreSQL che hanno {@code [NULL]} fra i valori. */
    private void special() {
        sql("CREATE TYPE stato_sede AS ENUM ('Aperta','[NULL]','Chiusa')", a -> sql(
                "CREATE TABLE speciali(id integer PRIMARY KEY, nota stato_sede, parole text[])", b -> sql(
                "INSERT INTO speciali VALUES (1, 'Aperta', ARRAY['[NULL]','prova','NULL',NULL])", c -> {
                    openObject.accept(new MetaNode(MetaKind.TABLE, "speciali", null, "public", null, null, "", false),
                            ObjectEditorTab.Page.DATA);
                    waitFor(() -> open("speciali") && view.rowCount() == 1 && view.isEditable()
                            && view.features().enumValues(column("nota")).size() == 3, () -> choose(0, 1, () -> {
                                answers.add(ButtonType.OK);
                                String list = ValueEditors.editArray(String.valueOf(view.shown().getFirst()
                                        .get(column("parole")))).orElse("");
                                view.applyEdits(List.of(new ResultsView.CellEdit(view.shown().getFirst(),
                                        column("parole"), list.replace("prova", "nuova"))));
                                button("✓ " + I18n.t("data.save")).fire();
                                waitFor(() -> !view.hasChanges() && view.isEditable(), this::specialSaved,
                                        "salvataggio di enum e array");
                            }), "dati di speciali");
                })));
    }

    private void specialSaved() {
        sql("SELECT nota::text, array_to_json(parole)::text FROM speciali", r -> {
            System.out.println("SMOKE valori: enum e array=" + r);
            check(r.equals(List.of(List.of("[NULL]", "[\"[NULL]\",\"nuova\",\"NULL\",null]"))), "enum e array: " + r);
            sql("DROP TABLE speciali", a -> sql("DROP TYPE stato_sede", b -> end()));
        });
    }

    private void end() {
        dialogs.stop();
        sql("DROP TABLE depositos", r -> {
            System.out.println("SMOKE valori: problemi=" + failures);
            then.run();
        });
    }

    // ------------------------------------------------------------------ attrezzi

    private void selectAll() {
        var selection = view.grid().getSelectionModel();
        selection.clearSelection();
        for (int i = 0; i < view.rowCount(); i++) {
            selection.select(i, view.gridColumn(column("codigo")));
        }
    }

    private int column(String label) {
        for (int i = 0; i < view.columns().size(); i++) {
            if (view.columns().get(i).label().equals(label)) {
                return i;
            }
        }
        throw new IllegalStateException("colonna " + label);
    }

    private Button button(String text) {
        return view.lookupAll(".button").stream().filter(n -> n instanceof Button b && text.equals(b.getText()))
                .map(Button.class::cast).findFirst().orElseThrow();
    }

    private boolean open(String table) {
        view = null;
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (var t : ((TabPane) n).getTabs()) {
                if (t instanceof ObjectEditorTab o && o.node().name().equals(table) && o.getContent() != null) {
                    view = find(o.getContent());
                }
            }
        }
        return view != null;
    }

    private static ResultsView find(Node node) {
        if (node instanceof ResultsView r) {
            return r;
        }
        List<Node> children = new ArrayList<>();
        if (node instanceof TabPane tabs) {
            tabs.getTabs().forEach(t -> children.add(t.getContent()));
        } else if (node instanceof Parent p) {
            children.addAll(p.getChildrenUnmodifiable());
        }
        return children.stream().map(ValoriCertiSmoke::find).filter(r -> r != null).findFirst().orElse(null);
    }

    private void answer() {
        for (Window w : List.copyOf(Window.getWindows())) {
            if (!answers.isEmpty() && w.isShowing() && w.getScene() != null
                    && w.getScene().getRoot() instanceof DialogPane pane) {
                Button b = (Button) pane.lookupButton(answers.peek());
                if (b != null) {
                    answers.poll();
                    b.fire();
                    return;
                }
            }
        }
    }

    private void sql(String text, Consumer<List<List<String>>> next) {
        app.sessions().connect(profile).thenCompose(s -> s.execute(text, new ExecutionOptions(200, 200, true))
                        // I valori interi si leggono da un'altra connessione: vede solo ciò che è confermato.
                        .thenCompose(r -> s.transactionPending() ? s.commit().thenApply(c -> r)
                                : CompletableFuture.completedFuture(r)))
                .whenComplete((r, e) -> Platform.runLater(() -> {
                    if (e != null) {
                        failures.add("valori: " + text + ": " + e);
                        dialogs.stop();
                        then.run();
                        return;
                    }
                    next.accept(r instanceof ExecutionResult.Rows rows ? rows.rows().stream()
                            .map(row -> row.stream().map(String::valueOf).toList()).toList() : List.of());
                }));
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add("valori: " + what);
        }
    }

    private static void later(double seconds, Runnable action) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> Platform.runLater(action));
        p.play();
    }

    private void waitFor(BooleanSupplier condition, Runnable next, String what) {
        waitFor(condition, next, what, 200);
    }

    private void waitFor(BooleanSupplier condition, Runnable next, String what, int left) {
        if (condition.getAsBoolean()) {
            next.run();
        } else if (left == 0) {
            failures.add("valori: tempo scaduto: " + what);
            System.out.println("SMOKE valori: problemi=" + failures);
            dialogs.stop();
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, next, what, left - 1));
        }
    }
}
