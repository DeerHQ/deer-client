package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.grid.BulkEdit;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TablePosition;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;

/**
 * La griglia con {@value #ROWS} righe tutte selezionate, e con migliaia di
 * modifiche: «seleziona tutto» (anche due volte), copia, menu della cella,
 * clic, freccia, ordinamento, filtro, cancellazione, incolla e annulla. Ogni
 * passo costava il quadrato delle righe e fermava la finestra da un secondo a
 * minuti: qui deve stare sotto {@value #LIMIT_MS} ms, un limite largo
 * apposta, e lasciare la selezione e le righe giuste.
 */
final class SelezioneGrandeSmoke {
    private static final int ROWS = 30_000;
    private static final int COLUMNS = 8;
    private static final int CHANGED = 3_000;
    private static final int LIMIT_MS = 3_000;

    private final ResultsView view;
    private final List<String> failures;
    private final Runnable then;
    private final StringBuilder times = new StringBuilder();

    SelezioneGrandeSmoke(ResultsView view, List<String> failures, Runnable then) {
        this.view = view;
        this.failures = failures;
        this.then = then;
    }

    void run() {
        view.setOnServerSort(null);
        view.show(page(0, ROWS), () -> { });
        // Le righe e le intestazioni devono esserci: i clic vanno su celle vere.
        later(() -> {
            all();
            Platform.runLater(this::afterSort);
        });
    }

    private void all() {
        step("tutto", () -> key(KeyCode.A, true));
        check(selected() == ROWS * COLUMNS, "seleziona tutto: celle " + selected());
        step("tutto di nuovo", () -> key(KeyCode.A, true));
        check(selected() == ROWS * COLUMNS, "seleziona tutto due volte: celle " + selected());

        step("copia", () -> key(KeyCode.C, true));
        String text = String.valueOf(Clipboard.getSystemClipboard().getString());
        String[] values = text.split("\n", -1);
        check(values.length == ROWS + 1 && values[0].startsWith("0\t") && values[ROWS - 1].isBlank(),
                "Ctrl+C: righe " + values.length + ", prima «" + values[0] + "»");
        String table = String.valueOf(Clipboard.getSystemClipboard().getHtml());
        check(table.split("<tr>", -1).length == ROWS + 1 && !table.contains("<th>"),
                "Ctrl+C: la tabella HTML deve avere tutte le righe e nessuna intestazione");

        step("menu", () -> view.grid().getContextMenu().show(view.grid(), 200, 200));
        List<String> items = view.grid().getContextMenu().getItems().stream().map(MenuItem::getText).toList();
        check(items.contains(I18n.t("results.copy")) && items.size() > 5, "menu con tutto selezionato: " + items);
        MenuItem withHeader = view.grid().getContextMenu().getItems().stream()
                .filter(item -> I18n.t("results.copyWithHeader").equals(item.getText())).findFirst().orElseThrow();
        step("copia con intestazione", withHeader::fire);
        view.grid().getContextMenu().hide();
        String[] lines = String.valueOf(Clipboard.getSystemClipboard().getString()).split("\n", -1);
        check(lines.length == ROWS + 2 && lines[0].equals("c0\tc1\tc2\tc3\tc4\tc5\tc6\tc7")
                && lines[1].startsWith("0\t") && lines[ROWS].isBlank(),
                "copia di tutto: righe " + lines.length + ", prima «" + lines[0] + "»");
        String html = String.valueOf(Clipboard.getSystemClipboard().getHtml());
        check(html.split("<tr>", -1).length == ROWS + 2, "copia di tutto: la tabella HTML non ha tutte le righe");

        check(html.contains("<th>c0</th>") && html.contains("<th>c7</th>"), "mancano le intestazioni HTML");
        check((lines[0] + "\n" + text).equals(Clipboard.getSystemClipboard().getString()),
                "la copia con intestazione cambia anche i dati");

        step("clic", () -> click(3, 2));
        check(only(3, 2), "un clic con tutto selezionato lascia " + selected() + " celle");

        key(KeyCode.A, true);
        step("freccia", () -> key(KeyCode.UP, false));
        check(only(ROWS - 2, COLUMNS - 1), "una freccia con tutto selezionato lascia " + selected() + " celle");

        key(KeyCode.A, true);
        step("filtro", () -> {
            view.features().setQuickHide(true);
            view.quickFilterField().setText("nota 17");
        });
        check(selected() == 0 && !view.shown().isEmpty() && view.shown().size() < ROWS,
                "filtro con tutto selezionato: celle " + selected() + ", righe " + view.shown().size());
        view.quickFilterField().clear();
        view.features().setQuickHide(false);

        key(KeyCode.A, true);
        // Dopo l'ordinamento la selezione torna, in un turno a parte: la guarda afterSort.
        step("ordina", () -> view.grid().getSortOrder().setAll(List.of(view.gridColumn(1))));
    }

    private void afterSort() {
        check(selected() == ROWS * COLUMNS, "ordinando con tutto selezionato restano " + selected() + " celle");
        view.grid().getSelectionModel().clearSelection();
        view.grid().getSelectionModel().selectRange(5, view.gridColumn(0), 7, view.gridColumn(0));
        step("pagina in mezzo", () -> view.append(page(ROWS, 200)));
        check(selected() == 0, "una pagina in mezzo lascia selezionate celle che nessuno ha scelto: " + selected());
        view.grid().getSortOrder().clear();
        edits();
        System.out.println("SMOKE griglia: " + ROWS + " righe selezionate:" + times);
        then.run();
    }

    // --------------------------------------------------------------- modifiche

    private void edits() {
        view.show(page(0, ROWS), () -> { });
        view.enableEditing(new ResultsView.Editing(Set.of(1, 2, 3), Set.of(), List.of("c0"),
                () -> java.util.concurrent.CompletableFuture.completedFuture(false), () -> { }));
        List<List<Object>> before = List.copyOf(view.loadedRows());

        key(KeyCode.A, true);
        step("cancella tutto", () -> key(KeyCode.DELETE, false));
        check(view.changeCount() == ROWS, "cancella tutto: modifiche " + view.changeCount());
        step("annulla", () -> view.features().undo());
        check(view.changeCount() == 0, "annulla di cancella tutto: modifiche " + view.changeCount());

        view.grid().getSelectionModel().clearSelection();
        view.grid().getSelectionModel().selectRange(0, view.gridColumn(2), CHANGED - 1, view.gridColumn(2));
        step("scrivi", () -> view.features().bulkEdit(BulkEdit.set("nuovo")));
        check(view.changeCount() == CHANGED && view.pendingChanges().size() == CHANGED
                && "nuovo".equals(view.shownValue(view.shown().getFirst(), 2)),
                "modifica in blocco: modifiche " + view.changeCount());
        view.features().undo();

        StringBuilder text = new StringBuilder();
        for (int i = 0; i < CHANGED; i++) {
            text.append(i).append("\tincollata ").append(i).append("\tx\ty\n");
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(text.toString());
        Clipboard.getSystemClipboard().setContent(content);
        step("incolla", () -> key(KeyCode.V, true));
        List<List<Object>> pasted = List.copyOf(view.loadedRows());
        check(pasted.size() == ROWS + CHANGED, "incolla: righe " + pasted.size());
        step("annulla incolla", () -> view.features().undo());
        check(same(before, view.loadedRows()), "annulla di un incolla: righe " + view.rowCount());
        step("ripeti incolla", () -> view.features().redo());
        check(same(pasted, view.loadedRows()), "ripeti di un incolla: righe " + view.rowCount());

        // Tolte da sole due righe incollate, una in mezzo: tornano al loro posto.
        view.grid().getSelectionModel().clearSelection();
        view.grid().getSelectionModel().select(ROWS, view.gridColumn(0));
        view.grid().getSelectionModel().select(ROWS + 10, view.gridColumn(0));
        key(KeyCode.DELETE, false);
        check(view.rowCount() == ROWS + CHANGED - 2, "cancella due righe nuove: righe " + view.rowCount());
        view.features().undo();
        check(same(pasted, view.loadedRows()), "annulla di due righe nuove cancellate: ordine diverso");

        step("dimentica", view::clearChanges);
        check(same(before, view.loadedRows()), "dimenticare le modifiche toglie righe lette: righe " + view.rowCount());
        view.enableEditing(null);
        view.showMessage("");
    }

    /** Le stesse righe nello stesso ordine, per identità. */
    private static boolean same(List<List<Object>> expected, List<List<Object>> actual) {
        if (expected.size() != actual.size()) {
            return false;
        }
        for (int i = 0; i < expected.size(); i++) {
            if (expected.get(i) != actual.get(i)) {
                return false;
            }
        }
        return true;
    }

    private static ExecutionResult.Rows page(int from, int count) {
        List<ColumnInfo> columns = new ArrayList<>();
        columns.add(new ColumnInfo("c0", "int4", Types.INTEGER));
        for (int c = 1; c < COLUMNS; c++) {
            columns.add(new ColumnInfo("c" + c, "text", Types.VARCHAR));
        }
        List<List<Object>> rows = new ArrayList<>(count);
        for (int r = from; r < from + count - 1; r++) {
            Object[] row = new Object[COLUMNS];
            row[0] = r;
            for (int c = 1; c < COLUMNS; c++) {
                row[c] = "nota " + (r * 31L + c) % 997;
            }
            rows.add(new ArrayList<>(Arrays.asList(row)));
        }
        // L'ultima ha solo NULL: per equals è una riga nuova ancora vuota, e non va scambiata con quella.
        rows.add(new ArrayList<>(Arrays.asList(new Object[COLUMNS])));
        return new ExecutionResult.Rows("", StatementKind.QUERY, java.time.Duration.ofMillis(1), List.of(), columns,
                rows, false);
    }

    // ------------------------------------------------------------------ gesti

    private int selected() {
        return view.grid().getSelectionModel().getSelectedCells().size();
    }

    private boolean only(int row, int column) {
        if (selected() != 1) {
            return false;
        }
        TablePosition<?, ?> at = view.grid().getSelectionModel().getSelectedCells().getFirst();
        return at.getRow() == row && at.getTableColumn() == view.gridColumn(column)
                && view.grid().getFocusModel().getFocusedCell().getRow() == row;
    }

    private void key(KeyCode code, boolean shortcut) {
        boolean mac = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac");
        Event.fireEvent(view.grid(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, false, shortcut && !mac, false,
                shortcut && mac));
    }

    private void click(int row, int column) {
        TableColumn<?, ?> wanted = view.gridColumn(column);
        Node cell = view.grid().lookupAll(".table-cell").stream()
                .filter(n -> n instanceof TableCell<?, ?> c && c.getIndex() == row && c.getTableColumn() == wanted)
                .findFirst().orElse(null);
        if (cell == null) {
            failures.add("selezione grande: la cella da cliccare non è in vista");
            return;
        }
        var at = cell.localToScene(4, 4);
        var screen = cell.localToScreen(4, 4);
        for (var type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
            cell.fireEvent(new MouseEvent(type, at.getX(), at.getY(), screen.getX(), screen.getY(),
                    MouseButton.PRIMARY, 1, false, false, false, false, type == MouseEvent.MOUSE_PRESSED, false, false,
                    false, false, true, null));
        }
    }

    private void step(String name, Runnable action) {
        long start = System.nanoTime();
        action.run();
        double ms = (System.nanoTime() - start) / 1e6;
        times.append(String.format(Locale.ROOT, " %s %.0f ms;", name, ms));
        check(ms < LIMIT_MS, String.format(Locale.ROOT, "«%s» ferma la finestra %.0f ms con %d righe", name, ms, ROWS));
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add("selezione grande: " + what);
        }
    }

    private static void later(Runnable r) {
        var pause = new javafx.animation.PauseTransition(javafx.util.Duration.seconds(0.4));
        pause.setOnFinished(e -> r.run());
        pause.play();
    }
}
