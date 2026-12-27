package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.nodes;

import deer.client.app.ai.ModelloFermo;
import deer.client.app.tools.ControlliFermi;
import deer.client.connections.importers.DbeaverFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.scene.Parent;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

/**
 * I passi di «finestre-ferme» per i controlli sui file: gestione dei driver, importazione e modello sul
 * computer si aprono e rispondono mentre il controllo è fermo, e mostrano la risposta quando arriva.
 */
final class ControlliFermiSmoke {
    private final AppContext app;
    private final ProvaFile prova;

    ControlliFermiSmoke(AppContext app, ProvaFile prova) {
        this.app = app;
        this.prova = prova;
    }

    void steps() throws Exception {
        drivers();
        importing();
        localModel();
    }

    private void drivers() throws Exception {
        CompletableFuture<Void> go = new CompletableFuture<>();
        prova.responsive("gestione dei driver", () -> ControlliFermi.drivers(app, go), () -> go.complete(null));
        Stage window = awaitWindow(I18n.t("tools.drivers.title"));
        TableView<?> table = fx(() -> (TableView<?>) nodes(window.getScene().getRoot())
                .filter(TableView.class::isInstance).findFirst().orElseThrow());
        int rows = fx(() -> table.getItems().size());
        prova.check(rows > 1 && states(table).stream().allMatch(I18n.t("tools.drivers.checking")::equals),
                "prima della risposta gli stati sono " + states(table));
        List<String> names = names(table);
        // L'ordine scelto dall'utente, contrario a quello di partenza: la scelta deve restare sullo stesso driver.
        fx(() -> {
            sortByName(table, names.getFirst().compareToIgnoreCase(names.getLast()) < 0);
            table.getSelectionModel().select(1);
            return null;
        });
        List<String> sorted = names(table);
        prova.check(!sorted.equals(names), "la tabella non si è ordinata: " + sorted);
        go.complete(null);
        prova.check(await(() -> states(table).stream().allMatch(I18n.t("tools.drivers.missing")::equals)),
                "dopo la risposta gli stati sono " + states(table));
        prova.check(names(table).equals(sorted), "la risposta ha cambiato le righe o l'ordine: " + names(table));
        prova.check(fx(() -> table.getSelectionModel().getSelectedIndices().equals(List.of(1))),
                "la risposta ha cambiato il driver scelto: " + fx(() -> table.getSelectionModel().getSelectedIndices()));
        close(window);
    }

    private List<String> states(TableView<?> table) throws Exception {
        return column(table, "tools.drivers.state");
    }

    private List<String> names(TableView<?> table) throws Exception {
        return column(table, "tools.drivers.artifact");
    }

    private static List<String> column(TableView<?> table, String title) throws Exception {
        return fx(() -> {
            var column = find(table, title);
            return java.util.stream.IntStream.range(0, table.getItems().size())
                    .mapToObj(i -> String.valueOf(column.getCellData(i))).toList();
        });
    }

    private static <T> TableColumn<T, ?> find(TableView<T> table, String title) {
        return table.getColumns().stream().filter(c -> I18n.t(title).equals(c.getText())).findFirst().orElseThrow();
    }

    private static <T> void sortByName(TableView<T> table, boolean descending) {
        TableColumn<T, ?> name = find(table, "tools.drivers.artifact");
        name.setSortType(descending ? TableColumn.SortType.DESCENDING : TableColumn.SortType.ASCENDING);
        table.getSortOrder().add(name);
    }

    /** Il file proposto non sostituisce ciò che l'utente ha scritto, né vale per un altro formato. */
    private void importing() throws Exception {
        String home = System.getProperty("user.home");
        Path fake = Files.createTempDirectory("deer-importa");
        Path usual = new DbeaverFormat().defaultLocation(fake).orElseThrow();
        Files.createDirectories(usual.getParent());
        Files.writeString(usual, "{}");
        System.setProperty("user.home", fake.toString());
        try {
            CompletableFuture<Void> go = new CompletableFuture<>();
            prova.responsive("importazione", () -> ControlliFermi.importing(app, DbeaverFormat.ID, go),
                    () -> go.complete(null));
            Stage window = awaitWindow(I18n.t("importTool.title"));
            TextField path = path(window);
            prova.check(fx(path::getText).isEmpty(), "il file si propone prima di sapere se c'è");
            go.complete(null);
            prova.check(await(() -> fx(path::getText).equals(usual.toString())),
                    "il file di DBeaver non si propone: " + fx(path::getText));
            close(window);

            CompletableFuture<Void> late = new CompletableFuture<>();
            fx(() -> ControlliFermi.importing(app, DbeaverFormat.ID, late));
            Stage second = awaitWindow(I18n.t("importTool.title"));
            TextField typed = path(second);
            fx(() -> {
                typed.setText("scritto-a-mano.json");
                return null;
            });
            late.complete(null);
            ProvaFile.sleep(0.5);
            prova.check(fx(typed::getText).equals("scritto-a-mano.json"),
                    "la proposta ha tolto il file scritto dall'utente: " + fx(typed::getText));
            close(second);

            CompletableFuture<Void> other = new CompletableFuture<>();
            fx(() -> ControlliFermi.importing(app, DbeaverFormat.ID, other));
            Stage third = awaitWindow(I18n.t("importTool.title"));
            ComboBox<?> format = fx(() -> (ComboBox<?>) nodes(third.getScene().getRoot())
                    .filter(ComboBox.class::isInstance).findFirst().orElseThrow());
            fx(() -> {
                format.getSelectionModel().selectNext();
                return null;
            });
            other.complete(null);
            ProvaFile.sleep(0.5);
            prova.check(!fx(path(third)::getText).equals(usual.toString()),
                    "il file di DBeaver si propone per un altro formato");
            close(third);
        } finally {
            System.setProperty("user.home", home);
        }
    }

    /** Il modello sul computer, nelle preferenze AI. */
    private void localModel() throws Exception {
        CompletableFuture<Void> go = new CompletableFuture<>();
        CompletableFuture<Parent> shown = new CompletableFuture<>();
        prova.responsive("modello sul computer", () -> shown.complete(ModelloFermo.pane(app, go)),
                () -> go.complete(null));
        Parent pane = shown.get(60, TimeUnit.SECONDS);
        String looking = I18n.t("ai.local.looking");
        prova.check(says(pane, looking), "prima della risposta non dice che sta guardando");
        go.complete(null);
        prova.check(await(() -> !says(pane, looking)), "la risposta sul modello non arriva");
    }

    private static boolean says(Parent pane, String text) throws Exception {
        return fx(() -> nodes(pane).anyMatch(n -> n instanceof Label l && text.equals(l.getText())));
    }

    private static TextField path(Stage window) throws Exception {
        return fx(() -> (TextField) nodes(window.getScene().getRoot()).filter(TextField.class::isInstance)
                .filter(n -> I18n.t("importTool.file").equals(n.getAccessibleText())).findFirst().orElseThrow());
    }

    private static void close(Stage window) throws Exception {
        fx(() -> {
            window.close();
            return null;
        });
    }
}
