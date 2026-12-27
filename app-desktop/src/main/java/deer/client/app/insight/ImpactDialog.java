package deer.client.app.insight;

import deer.client.analysis.impact.Finding;
import deer.client.analysis.impact.ImpactAnalysis;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.editor.FavoritesUi;
import deer.client.app.features.SqlTemplate;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.stage.Modality;
import javafx.stage.Stage;

/**
 * L'analisi d'impatto di una tabella o di una colonna: che cosa la usa nel
 * database (dal catalogo, o «probabile» se trovato solo nel testo), le chiavi
 * esterne, gli indici, gli script della cartella e i modelli SQL salvati.
 */
public final class ImpactDialog {
    private final TableView<Finding> table = A11y.name(new TableView<>(), I18n.t("impact.results"));
    private final Label status = new Label();
    private Stage stage;
    private volatile boolean done;

    private ImpactDialog() {}

    /** Apre l'analisi in una finestra. */
    public static ImpactDialog show(AppContext app, ConnectionProfile profile, ImpactTarget target) {
        ImpactDialog d = new ImpactDialog();
        d.open(app, profile, target, null);
        return d;
    }

    /**
     * Prima di togliere una colonna: mostra l'analisi e chiama {@code proceed}
     * solo se l'utente sceglie di toglierla lo stesso.
     */
    public static ImpactDialog beforeDrop(AppContext app, ConnectionProfile profile, ImpactTarget target,
            Runnable proceed) {
        ImpactDialog d = new ImpactDialog();
        d.open(app, profile, target, proceed);
        return d;
    }

    /** Vero quando l'analisi è finita, bene o male. */
    boolean done() {
        return done;
    }

    /** La finestra aperta, per le prove. */
    Stage stage() {
        return stage;
    }

    /** Le voci trovate, per le prove. */
    List<Finding> findings() {
        return List.copyOf(table.getItems());
    }

    private void open(AppContext app, ConnectionProfile profile, ImpactTarget target, Runnable proceed) {
        table.getColumns().add(column(I18n.t("impact.col.category"), f -> category(f.category()), 150));
        table.getColumns().add(column(I18n.t("impact.col.name"), Finding::name, 240));
        table.getColumns().add(column(I18n.t("impact.col.type"), Finding::type, 120));
        TableColumn<Finding, String> certainty = column(I18n.t("impact.col.certainty"),
                f -> I18n.t(f.certain() ? "impact.certain" : "impact.probable"), 90);
        certainty.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                getStyleClass().remove("impact-probable");
                Finding f = empty || getTableRow() == null ? null : getTableRow().getItem();
                if (f != null && !f.certain()) {
                    getStyleClass().add("impact-probable");
                }
            }
        });
        table.getColumns().add(certainty);
        table.getColumns().add(column(I18n.t("impact.col.detail"), f -> detail(f) + (f.lines().isEmpty() ? ""
                : "  " + I18n.t("impact.lines", f.lines().stream().limit(10).map(String::valueOf)
                        .collect(Collectors.joining(", ")))), 380));
        table.setPlaceholder(new Label(I18n.t("impact.searching")));
        status.getStyleClass().addAll("tool-status", "status-message");
        status.setText(I18n.t("impact.searching"));
        status.setWrapText(true);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, spacer);
        Label note = new Label(I18n.t("impact.note"));
        note.setWrapText(true);
        BorderPane root = new BorderPane(table, note, null, new javafx.scene.layout.VBox(6, status, buttons), null);
        BorderPane.setMargin(note, new Insets(0, 0, 8, 0));
        BorderPane.setMargin(table, new Insets(0, 0, 8, 0));
        root.setPadding(new Insets(12));
        String title = I18n.t(target.isColumn() ? "impact.titleColumn" : "impact.titleTable", target.label());
        if (target.isColumn()) {
            // Dall'elenco al grafico: da dove viene la colonna e fin dove arriva.
            Button lineage = new Button(I18n.t("impact.lineage"));
            lineage.setOnAction(e -> LineageWindow.show(app, null, profile, target.catalog(), target.schema(),
                    target.table(), target.column()));
            buttons.getChildren().add(0, lineage);
        }
        if (proceed == null) {
            Button close = new Button(I18n.t("an.close"));
            close.setCancelButton(true);
            buttons.getChildren().add(close);
            stage = AnalysisStyles.window(title, root, 980, 560);
            close.setOnAction(e -> stage.close());
        } else {
            Button drop = new Button(I18n.t("impact.dropAnyway"));
            Button cancel = new Button(I18n.t("an.cancel"));
            cancel.setCancelButton(true);
            cancel.setDefaultButton(true);
            buttons.getChildren().addAll(drop, cancel);
            stage = new Stage();
            stage.initModality(Modality.WINDOW_MODAL);
            if (Fx.owner() != null) {
                stage.initOwner(Fx.owner());
            }
            Scene scene = new Scene(root, 980, 560);
            AnalysisStyles.style(scene);
            stage.setScene(scene);
            stage.setTitle(title);
            drop.setOnAction(e -> {
                stage.close();
                proceed.run();
            });
            cancel.setOnAction(e -> stage.close());
            stage.show();
        }
        var scripts = app.scriptsFolder();
        // Modelli e preferite si aspettano senza fermare l'interfaccia; la connessione si chiede su di lei.
        CompletableFuture<List<Finding>> work = app.templatesLoading()
                .thenCombine(FavoritesUi.load(app),
                        (templates, favorites) -> savedSql(templates.all(), favorites.forConnection(profile.id())))
                .thenComposeAsync(saved -> app.sessions().connect(profile).thenCompose(
                        s -> ImpactAnalysis.analyze(s, target, scripts, saved)), Fx::later);
        Fx.on(work, found -> {
            done = true;
            table.getItems().setAll(found);
            table.setPlaceholder(new Label(I18n.t("impact.nothing")));
            long probable = found.stream().filter(f -> !f.certain()).count();
            status.setText(found.isEmpty() ? I18n.t("impact.nothing")
                    : I18n.t("impact.summary", found.size(), probable));
        }, e -> {
            done = true;
            table.setPlaceholder(new Label(I18n.t("impact.failed", Fx.message(e))));
            status.setText(I18n.t("impact.failed", Fx.message(e)));
        });
    }

    /**
     * I testi SQL salvati in cui cercare: i modelli e le query preferite della
     * connessione (sue e per tutte), per nome; le preferite hanno un nome che
     * le distingue dai modelli.
     */
    static Map<String, String> savedSql(List<SqlTemplate> templates, List<FavoriteQueries.Favorite> favorites) {
        Map<String, String> saved = new LinkedHashMap<>();
        templates.forEach(t -> saved.put(t.name(), t.text()));
        favorites.forEach(f -> saved.put(I18n.t("impact.favorite", f.name()), f.sql()));
        return saved;
    }

    /** La spiegazione della voce nella lingua dell'interfaccia. */
    static String detail(Finding f) {
        return switch (f.detail()) {
            case Finding.Technical t -> t.text();
            case Finding.Reason r -> ExplanationTexts.text(r.explanation());
        };
    }

    private static String category(Finding.Category c) {
        return switch (c) {
            case OBJECT -> I18n.t("impact.cat.object");
            case FOREIGN_KEY -> I18n.t("impact.cat.fk");
            case INDEX -> I18n.t("impact.cat.index");
            case SCRIPT -> I18n.t("impact.cat.script");
            case SAVED_SQL -> I18n.t("impact.cat.saved");
            case LINEAGE -> I18n.t("impact.cat.lineage");
        };
    }

    private static TableColumn<Finding, String> column(String title, java.util.function.Function<Finding, String> fn,
            double width) {
        TableColumn<Finding, String> c = new TableColumn<>(title);
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(fn.apply(v.getValue())));
        c.setPrefWidth(width);
        return c;
    }
}
