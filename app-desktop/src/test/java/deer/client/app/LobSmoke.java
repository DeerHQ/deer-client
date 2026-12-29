package deer.client.app;

import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.stage.Stage;

/**
 * BLOB e CLOB letti su richiesta nella scheda Dati. Si lancia con
 * {@code -PsmokeArgs="lob"}: crea un database H2 (che dà localizzatori veri)
 * con due tabelle uguali, {@code DOC} con la chiave primaria e
 * {@code DOC_SENZA_CHIAVE} senza, ognuna con {@code lob.righe} righe (200) da
 * un CLOB e un BLOB di {@code lob.kib} KiB (256). Poi apre la scheda Dati:
 * <ul>
 * <li>con la chiave i LOB grandi arrivano come segnaposto con la dimensione, e
 * il contenuto arriva nel pannello del valore quando si sceglie la cella; un
 * LOB corto si legge con la riga;</li>
 * <li>senza chiave i LOB si leggono subito, come sempre;</li>
 * <li>nella tabella {@code TESTI} un testo su più righe e uno più lungo dell'anteprima si modificano nel
 * pannello, partendo dal valore intero.</li>
 * </ul>
 * Scrive righe {@code LOB <misura> <valore>}: {@code lettura_subito_ms} e
 * {@code lettura_su_richiesta_ms} sono la sola lettura di una pagina con
 * tutte le righe, nei due modi; {@code pagina_ms} è il tempo
 * dall'apertura della scheda alle righe nella griglia (connessione compresa,
 * la prima volta), {@code valore_*_ms} dalla scelta della cella al contenuto
 * nel pannello.
 */
final class LobSmoke {
    private static final int ROWS = Integer.getInteger("lob.righe", 200);
    private static final int KIB = Integer.getInteger("lob.kib", 256);

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final List<String> failures = new ArrayList<>();
    private ConnectionProfile h2;

    LobSmoke(Stage stage, AppContext app, MainWindow window) {
        this.stage = stage;
        this.app = app;
        this.window = window;
    }

    void run() {
        try {
            Path dir = Files.createTempDirectory("deer-lob-smoke");
            // Senza utente: con un utente l'apertura chiederebbe la password.
            h2 = new ConnectionProfile("smoke-h2-lob", "Documenti (H2)", "h2", "", 0, dir.resolve("doc").toString(),
                    "", "", Map.of(), Environment.DEV, "Prove", false, true, false,
                    ConnectionOptions.DEFAULTS);
        } catch (java.io.IOException e) {
            failures.add("cartella temporanea: " + e.getMessage());
            end();
            return;
        }
        int size = KIB * 1024;
        String fill = " SELECT x, 'doc ' || x, REPEAT('a', " + size + "), STRINGTOUTF8(REPEAT('b', " + size
                + ")) FROM SYSTEM_RANGE(1, " + ROWS + ")";
        List<String> setup = List.of(
                "CREATE TABLE doc (id INTEGER PRIMARY KEY, nome VARCHAR(40), nota CLOB, allegato BLOB)",
                "INSERT INTO doc VALUES (0, 'corto', 'breve', X'CAFE')",
                "INSERT INTO doc" + fill,
                "CREATE TABLE doc_senza_chiave (id INTEGER, nome VARCHAR(40), nota CLOB, allegato BLOB)",
                "INSERT INTO doc_senza_chiave" + fill,
                "CREATE TABLE testi (id INTEGER PRIMARY KEY, nome VARCHAR(40), lungo VARCHAR(200000), righe VARCHAR(40))",
                "INSERT INTO testi VALUES (1, 'testi', REPEAT('c', 100000), 'uno' || CHAR(10) || 'due'), "
                        + "(2, 'altro', 'x', 'y'), "
                        + "(3, 'windows', 'x', 'uno' || CHAR(13) || CHAR(10) || 'due'), "
                        + "(4, 'controlli', 'x', 'uno' || CHAR(7) || 'due')");
        long t0 = System.nanoTime();
        Fx.on(app.sessions().connect(h2).thenCompose(s -> execute(s, setup, 0)).thenApplyAsync(s -> {
            // La sola lettura di una pagina, mediana di 7. Su un altro thread: quello della sessione non può aspettarsi.
            ExecutionOptions page = new ExecutionOptions(500, ROWS + 1, false);
            print("lettura_subito_ms", read(s, page));
            print("lettura_su_richiesta_ms", read(s, page.withLazyLobs(true)));
            return s;
        }), s -> {
            print("preparazione_ms", (System.nanoTime() - t0) / 1e6);
            open("DOC", "con_chiave", () -> withKey(() -> open("DOC_SENZA_CHIAVE", "senza_chiave", () -> withoutKey(
                    () -> open("TESTI", "testi", this::texts)))));
        }, e -> {
            failures.add("preparazione: " + Fx.message(e));
            end();
        });
    }

    private static java.util.concurrent.CompletableFuture<DatabaseSession> execute(DatabaseSession s,
            List<String> sql, int i) {
        if (i >= sql.size()) {
            return java.util.concurrent.CompletableFuture.completedFuture(s);
        }
        return s.execute(sql.get(i), ExecutionOptions.DEFAULT.confirm()).thenCompose(r -> execute(s, sql, i + 1));
    }

    private static double read(DatabaseSession s, ExecutionOptions options) {
        List<Double> times = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            long t0 = System.nanoTime();
            s.execute("SELECT id, nome, nota, allegato FROM doc ORDER BY id", options).join();
            times.add((System.nanoTime() - t0) / 1e6);
        }
        return times.stream().sorted().toList().get(times.size() / 2);
    }

    private void open(String table, String name, Runnable then) {
        long t0 = System.nanoTime();
        window.openObject(h2, new MetaNode(MetaKind.TABLE, table, null, "PUBLIC", null, null, "", false),
                ObjectEditorTab.Page.DATA);
        until(() -> grid(table) != null, "dati di " + table + " non caricati", () -> {
            print(name + ".pagina_ms", (System.nanoTime() - t0) / 1e6);
            print(name + ".righe", grid(table).getItems().size());
            // La struttura può arrivare dopo i dati, e senza chiave fa rileggere: si aspetta che tutto sia fermo.
            frames(120, then);
        });
    }

    /** Con la chiave: segnaposto nella griglia, contenuto nel pannello quando si sceglie la cella. */
    private void withKey(Runnable then) {
        TableView<List<Object>> grid = grid("DOC");
        List<Object> small = row(grid, 0);
        List<Object> big = row(grid, 1);
        check("breve".equals(small.get(2)), "un CLOB corto si legge con la riga: " + kind(small.get(2)));
        check(kind(small.get(3)).equals("Binary"), "un BLOB corto si legge con la riga: " + kind(small.get(3)));
        check(kind(big.get(2)).equals("Lob"), "un CLOB grande è un segnaposto: " + kind(big.get(2)));
        check(kind(big.get(3)).equals("Lob"), "un BLOB grande è un segnaposto: " + kind(big.get(3)));
        System.out.println("LOB con_chiave.celle nota=" + brief(big.get(2)) + " allegato=" + brief(big.get(3)));
        Parent view = results(grid);
        view.lookupAll(".toggle-button").stream().map(t -> (ToggleButton) t)
                .filter(t -> I18n.t("results.valuePanel").equals(t.getText()) && !t.isSelected())
                .forEach(ToggleButton::fire);
        frames(5, () -> {
            int index = grid.getItems().indexOf(big);
            long t0 = System.nanoTime();
            grid.getSelectionModel().clearAndSelect(index, column(grid, 2));
            TextArea area = area(view);
            String notice = area.getPromptText();
            check(I18n.t("grid.lob.loading").equals(notice) || area.getText().length() > 0,
                    "il pannello dice che sta leggendo: «" + notice + "»");
            // Il valore riletto è intero, non l'anteprima: dal pannello si può modificare.
            int expected = KIB * 1024;
            until(() -> area.getText().length() >= expected, "il CLOB non è arrivato nel pannello", () -> {
                print("con_chiave.valore_clob_ms", (System.nanoTime() - t0) / 1e6);
                print("con_chiave.valore_clob_caratteri", area.getText().length());
                check(area.getText().startsWith("aaaa"), "il contenuto del CLOB");
                long t1 = System.nanoTime();
                grid.getSelectionModel().clearAndSelect(index, column(grid, 3));
                until(() -> area.getText().contains("62 62"), "il BLOB non è arrivato nel pannello", () -> {
                    print("con_chiave.valore_blob_ms", (System.nanoTime() - t1) / 1e6);
                    // Tornando sulla cella il valore c'è già: nessuna rilettura.
                    grid.getSelectionModel().clearAndSelect(index, column(grid, 2));
                    check(area.getText().length() >= expected, "il CLOB già letto si rivede subito");
                    then.run();
                });
            });
        });
    }

    /** Senza chiave non si saprebbe rileggere: i LOB arrivano subito, come sempre. */
    private void withoutKey(Runnable then) {
        // I dati partono prima della struttura: se arrivano con i segnaposto, la struttura li fa rileggere.
        until(() -> {
            TableView<List<Object>> grid = grid("DOC_SENZA_CHIAVE");
            return grid != null && row(grid, 1).get(2) instanceof String;
        }, "senza chiave il CLOB non si legge subito", () -> {
            List<Object> big = row(grid("DOC_SENZA_CHIAVE"), 1);
            check(big.get(2) instanceof String s && s.startsWith("aaaa"), "il contenuto del CLOB senza chiave");
            check(kind(big.get(3)).equals("Binary"), "senza chiave il BLOB si legge subito: " + kind(big.get(3)));
            then.run();
        });
    }

    /** Una modifica dalla cella non taglia il testo: né gli a capo, né ciò che sta oltre l'anteprima. */
    private void texts() {
        TableView<List<Object>> grid = grid("TESTI");
        deer.client.app.editor.ResultsView view = (deer.client.app.editor.ResultsView) results(grid);
        int index = grid.getItems().indexOf(row(grid, 1));
        check(((String) row(grid, 1).get(2)).length() < 100_000, "la griglia ha solo l'anteprima del testo lungo");
        edit(grid, index, 3);
        frames(20, () -> {
            if (UiSmoke.findNode(view, deer.client.app.widgets.ValueViewer.class) == null) {
                failures.add("il pannello del valore non si è aperto");
                grid.requestFocus();
                failures.add("modifiche in sospeso: " + view.pendingChanges());
                view.clearChanges();
                end();
                return;
            }
            TextArea area = area(view);
            check("uno\ndue".equals(area.getText()), "il testo su più righe è nel pannello: «" + area.getText() + "»");
            check(area.isEditable(), "il testo su più righe si modifica nel pannello");
            check(grid.lookupAll(".text-field").isEmpty(), "nessuna casella a una riga nella griglia");
            grid.requestFocus();
            check(!view.hasChanges(), "aprire e lasciare la cella non è una modifica: " + view.pendingChanges());
            edit(grid, index, 2);
            until(() -> area.getText().length() == 100_000, "il testo lungo non è arrivato intero", () -> {
                check(area.isEditable(), "il testo intero si modifica");
                area.appendText("fine");
                view.lookupAll(".button").stream().map(b -> (javafx.scene.control.Button) b)
                        .filter(b -> I18n.t("widgets.value.apply").equals(b.getText()))
                        .forEach(javafx.scene.control.Button::fire);
                // I valori letti, che servono a trovare la riga, restano l'anteprima: conta quello nuovo.
                String whole = "c".repeat(100_000) + "fine";
                check(view.pendingChanges().stream().anyMatch(c -> c instanceof deer.client.engine.RowChange.Update u
                        && u.newValues().values().stream().map(String::valueOf).toList().equals(List.of(whole))),
                        "la modifica da salvare ha il testo intero");
                view.clearChanges();
                lineEnds(grid, view, area);
            });
        });
    }

    /** Gli a capo di Windows restano tali, e un testo con caratteri di controllo non si modifica. */
    private void lineEnds(TableView<List<Object>> grid, deer.client.app.editor.ResultsView view, TextArea area) {
        edit(grid, grid.getItems().indexOf(row(grid, 3)), 3);
        until(() -> "uno\ndue".equals(area.getText()), "il testo con gli a capo di Windows", () -> {
            area.appendText("\ntre");
            view.lookupAll(".button").stream().map(b -> (javafx.scene.control.Button) b)
                    .filter(b -> I18n.t("widgets.value.apply").equals(b.getText()))
                    .forEach(javafx.scene.control.Button::fire);
            check(view.pendingChanges().toString().contains("uno\r\ndue\r\ntre"), "gli a capo restano quelli di Windows: "
                    + view.pendingChanges());
            view.clearChanges();
            edit(grid, grid.getItems().indexOf(row(grid, 4)), 3);
            until(() -> "unodue".equals(area.getText()), "il testo con un carattere di controllo", () -> {
                check(!area.isEditable(), "un testo che l'area non tiene intero non si modifica");
                check(view.lookupAll(".value-problem").stream().anyMatch(n -> I18n.t("widgets.value.controls")
                        .equals(((javafx.scene.control.Label) n).getText())), "il motivo si legge sotto il valore");
                view.clearChanges();
                end();
            });
        });
    }

    private static void edit(TableView<List<Object>> grid, int index, int col) {
        grid.getSelectionModel().clearAndSelect(index, column(grid, col));
        editCell(grid, index, column(grid, col));
    }

    private static <T> void editCell(TableView<List<Object>> grid, int index, TableColumn<List<Object>, T> column) {
        grid.edit(index, column);
    }

    private void end() {
        System.out.println("LOB esito=" + (failures.isEmpty() ? "OK" : "FALLITA " + failures));
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    // ------------------------------------------------------------- utilità

    private static String brief(Object value) {
        String s = String.valueOf(value);
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    private static String kind(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    private static List<Object> row(TableView<List<Object>> grid, int id) {
        for (List<Object> r : grid.getItems()) {
            if (r.getFirst() instanceof Number n && n.intValue() == id) {
                return r;
            }
        }
        throw new IllegalStateException("riga " + id + " non trovata");
    }

    private static TableColumn<List<Object>, ?> column(TableView<List<Object>> grid, int index) {
        return grid.getColumns().stream().filter(c -> Integer.valueOf(index).equals(c.getUserData())).findFirst()
                .orElseThrow();
    }

    /** La griglia della scheda Dati della tabella: quella visibile, con le righe, il cui nome dice la tabella. */
    @SuppressWarnings("unchecked")
    private TableView<List<Object>> grid(String table) {
        for (Node n : stage.getScene().getRoot().lookupAll(".results .table-view")) {
            if (n instanceof TableView<?> t && t.isVisible() && t.getItems().size() > 1
                    && t.getItems().getFirst() instanceof List<?> first && first.size() == 4) {
                TableView<List<Object>> grid = (TableView<List<Object>>) t;
                String found = grid.getItems().stream().anyMatch(r -> "corto".equals(r.get(1))) ? "DOC"
                        : grid.getItems().stream().anyMatch(r -> "testi".equals(r.get(1))) ? "TESTI"
                        : "DOC_SENZA_CHIAVE";
                if (found.equals(table)) {
                    return grid;
                }
            }
        }
        return null;
    }

    private static Parent results(Node grid) {
        Node n = grid;
        while (n != null && !(n instanceof deer.client.app.editor.ResultsView)) {
            n = n.getParent();
        }
        if (n == null) {
            throw new IllegalStateException("la griglia non sta in una ResultsView");
        }
        return (Parent) n;
    }

    private static TextArea area(Parent view) {
        deer.client.app.widgets.ValueViewer viewer = UiSmoke.findNode(view, deer.client.app.widgets.ValueViewer.class);
        return (TextArea) viewer.lookup(".text-area");
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private static void print(String name, double value) {
        System.out.printf(Locale.ROOT, "LOB %s %.2f%n", name, value);
    }

    private static void frames(int n, Runnable then) {
        new AnimationTimer() {
            private int seen;

            @Override
            public void handle(long now) {
                if (++seen >= n) {
                    stop();
                    then.run();
                }
            }
        }.start();
    }

    private void until(BooleanSupplier condition, String timeout, Runnable then) {
        long deadline = System.nanoTime() + 90_000_000_000L;
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (condition.getAsBoolean()) {
                    stop();
                    then.run();
                } else if (System.nanoTime() > deadline) {
                    stop();
                    failures.add(timeout);
                    end();
                }
            }
        }.start();
    }
}
