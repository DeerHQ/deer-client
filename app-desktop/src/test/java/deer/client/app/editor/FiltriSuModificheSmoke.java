package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.sql.Types;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;
import javafx.stage.WindowEvent;

/** «Filtra» nei risultati di una query guarda le celle come si vedono, con le modifiche in sospeso. */
final class FiltriSuModificheSmoke {
    private FiltriSuModificheSmoke() {}

    /** Sul thread JavaFX, in una vista sua. */
    static void run(List<String> failures) {
        // Testo: la cella modificata resta tra quelle con il suo valore nuovo.
        expect(failures, 1, "Sud", "zona = 'Sud'", List.of(1, 3));
        // Numero scritto a mano: si confronta come numero, non come testo.
        expect(failures, 2, "70", "pezzi ≥ 70", List.of(1, 3));
        expect(failures, 2, "70", "pezzi < 70", List.of(2));
        expect(failures, 2, "70", "pezzi ≠ 70", List.of(2, 3));
    }

    private static void expect(List<String> failures, int column, String written, String filter, List<Integer> ids) {
        ResultsView view = new ResultsView();
        view.show(new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ZERO, List.of(),
                List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER), new ColumnInfo("zona", "TEXT", Types.VARCHAR),
                        new ColumnInfo("pezzi", "INTEGER", Types.INTEGER)),
                List.of(List.of(1, "Nord", 0), List.of(2, "Nord", 50), List.of(3, "Sud", 100)), false), () -> { });
        view.enableEditing(new ResultsView.Editing(Set.of(1, 2), Set.of(), List.of("id"),
                () -> java.util.concurrent.CompletableFuture.completedFuture(false), () -> { }));
        view.applyEdits(List.of(new ResultsView.CellEdit(view.shown().getFirst(), column, written)));
        view.selectCell(0, column);
        var menu = view.grid().getContextMenu();
        menu.getOnShowing().handle(new WindowEvent(menu, WindowEvent.WINDOW_SHOWING));
        List<MenuItem> filters = menu.getItems().stream().filter(i -> I18n.t("grid.filter.menu").equals(i.getText()))
                .map(Menu.class::cast).findFirst().orElseThrow().getItems();
        filters.stream().filter(i -> filter.equals(i.getText())).findFirst().ifPresentOrElse(MenuItem::fire,
                () -> failures.add("manca il filtro «" + filter + "»: " + filters.stream().map(MenuItem::getText).toList()));
        List<Object> shown = view.shown().stream().map(List::getFirst).toList();
        System.out.println("SMOKE griglia: filtro su una modifica «" + filter + "» righe=" + shown);
        if (!shown.equals(ids)) {
            failures.add("«" + filter + "» su una cella modificata mostra " + shown);
        }
        view.release();
    }
}
