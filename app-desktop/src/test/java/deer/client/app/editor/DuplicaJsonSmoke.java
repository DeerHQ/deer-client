package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.engine.ValueFormatter;
import deer.client.sql.StatementKind;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import javafx.scene.control.MenuItem;
import javafx.stage.WindowEvent;

/** Un documento JSON che il driver dà in byte, come H2, si duplica senza che il controllo lo rifiuti. */
final class DuplicaJsonSmoke {
    private DuplicaJsonSmoke() {}

    /** Sul thread JavaFX, in una vista sua. */
    static void run(List<String> failures) {
        byte[] json = "{\"forma\":[true,null,89]}".getBytes(StandardCharsets.UTF_8);
        ResultsView view = new ResultsView();
        view.show(new ExecutionResult.Rows("", StatementKind.QUERY, Duration.ZERO, List.of(),
                List.of(new ColumnInfo("ID", "INTEGER", Types.INTEGER), new ColumnInfo("DATO", "JSON", Types.OTHER)),
                List.of(List.of(1, new ValueFormatter.Binary(json, json.length))), false), () -> { });
        view.enableEditing(new ResultsView.Editing(Set.of(1), Set.of(0), List.of("ID"),
                () -> java.util.concurrent.CompletableFuture.completedFuture(false), () -> { }));
        view.selectCell(0, 0);
        var menu = view.grid().getContextMenu();
        menu.getOnShowing().handle(new WindowEvent(menu, WindowEvent.WINDOW_SHOWING));
        menu.getItems().stream().filter(i -> I18n.t("grid.duplicateRow").equals(i.getText())).findFirst()
                .ifPresentOrElse(MenuItem::fire, () -> failures.add("manca «Duplica riga» nel menu"));
        String problem = view.validatePending();
        System.out.println("SMOKE valori: JSON in byte duplicato, righe=" + view.rowCount() + " controllo=" + problem);
        if (view.rowCount() != 2 || problem != null) {
            failures.add("JSON in byte duplicato: righe " + view.rowCount() + ", " + problem);
        }
        // Ciò che si scrive a mano si controlla ancora.
        view.applyEdits(List.of(new ResultsView.CellEdit(view.shown().getLast(), 1, "{rotto")));
        if (view.validatePending() == null) {
            failures.add("un JSON scritto male non si ferma più");
        }
        view.release();
    }
}
