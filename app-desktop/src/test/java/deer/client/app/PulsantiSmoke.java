package deer.client.app;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.QueryBuilderView;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.model.ModelDesignerWindow;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javafx.animation.PauseTransition;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Cell;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «pulsanti» di {@link UiSmoke}: alle misure predefinite, con la
 * finestra principale a 1400×900, apre il cassetto dei risultati, il Modello, il
 * costruttore di query (anche con il pannello AI) e il
 * confronto di schemi, e fallisce se un pulsante, una casella o un'etichetta ha
 * il testo tagliato o esce dal bordo. Si lancia in una lingua con
 * {@code ./gradlew :app-desktop:uiSmoke -PsmokeArgs="pulsanti de"}.
 */
final class PulsantiSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String language;
    private final String base;
    private final Set<String> findings = new LinkedHashSet<>();
    private final List<Step> steps = new ArrayList<>();
    private int measured;
    private final List<Double> proportions = new ArrayList<>();
    private ResultsView results;

    private record Step(double seconds, Runnable action) {}

    PulsantiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String language,
            String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.language = language;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        stage.setWidth(1400);
        stage.setHeight(900);
        step(0.3, () -> window.openEditor(profile, "SELECT * FROM ordini ORDER BY id", true));
        step(3.0, () -> {
            SqlEditorTab tab = window.currentEditor().orElseThrow();
            results = UiSmoke.findNode(tab.getContent(), ResultsView.class);
            results.showPanel(ResultsView.Panel.VALUE, true);
        });
        step(0.8, () -> {
            drawer("valore-senza-cella");
            // «Nessun valore» non va insieme al NULL di una cella.
            results.lookupAll(".value-text").forEach(n -> {
                if (n instanceof javafx.scene.control.TextArea a && "NULL".equals(a.getPromptText())) {
                    findings.add("valore senza cella: c'è scritto anche NULL");
                }
            });
            selectCell();
        });
        step(0.8, () -> {
            drawer("valore");
            results.showPanel(ResultsView.Panel.GROUP, true);
        });
        step(0.8, () -> {
            var panel = UiSmoke.findNode(results, deer.client.app.grid.GroupingPanel.class);
            panel.setGroupColumns(List.of("cliente_id"));
            panel.setPercentShown(true);
        });
        step(0.5, () -> drawer("raggruppa"));
        for (ResultsView.Panel p : ResultsView.Panel.values()) {
            if (p != ResultsView.Panel.VALUE && p != ResultsView.Panel.GROUP) {
                step(0.2, () -> results.showPanel(p, true));
                step(0.8, () -> {
                    drawer(p.name().toLowerCase(java.util.Locale.ROOT));
                    results.showPanel(p, false);
                });
            }
        }
        ModelDesignerWindow[] designer = new ModelDesignerWindow[1];
        step(0.3, () -> designer[0] = ModelDesignerWindow.show(app));
        step(1.0, () -> {
            check(designer[0].stage().getScene().getRoot(), "modello");
            UiSmoke.snapshot(designer[0].stage(), base + "-pulsanti-" + language + "-modello.png");
            designer[0].stage().close();
        });
        step(0.3, () -> window.openQueryBuilder(profile));
        step(1.5, () -> {
            check(builder(), "costruttore di query");
            UiSmoke.snapshot(stage, base + "-pulsanti-" + language + "-costruttore.png");
            proportions.addAll(proportions());
            window.aiDock().show();
        });
        step(1.5, () -> {
            check(builder(), "costruttore di query con il pannello AI");
            UiSmoke.snapshot(stage, base + "-pulsanti-" + language + "-costruttore-ai.png");
            List<Double> now = proportions();
            for (int i = 0; i < now.size(); i++) {
                if (Math.abs(now.get(i) - proportions.get(i)) > 0.05) {
                    findings.add("costruttore di query: aprendo il pannello AI le parti passano da "
                            + proportions + " a " + now);
                    break;
                }
            }
            window.aiDock().hidePanel();
        });
        step(0.3, () -> window.compareSchemas(profile, null));
        step(1.5, () -> {
            check(UiSmoke.findNode(stage.getScene().getRoot(), SchemaCompareView.class), "confronto di schemi");
            UiSmoke.snapshot(stage, base + "-pulsanti-" + language + "-confronto.png");
        });
        next(0);
    }

    private void step(double wait, Runnable action) {
        steps.add(new Step(wait, action));
    }

    private void next(int i) {
        if (i == steps.size()) {
            end();
            return;
        }
        PauseTransition p = new PauseTransition(Duration.seconds(steps.get(i).seconds()));
        p.setOnFinished(e -> {
            try {
                steps.get(i).action().run();
            } catch (RuntimeException ex) {
                ex.printStackTrace();
                findings.add("errore al passo " + i + ": " + ex);
            }
            next(i + 1);
        });
        p.play();
    }

    @SuppressWarnings("unchecked")
    private void selectCell() {
        TableView<List<Object>> grid = (TableView<List<Object>>) results.lookup(".table-view");
        TableColumn<List<Object>, ?> column = grid.getColumns().stream()
                .filter(c -> Integer.valueOf(2).equals(c.getUserData())).findFirst().orElseThrow();
        grid.getSelectionModel().clearAndSelect(0, column);
    }

    private void drawer(String name) {
        Node drawer = results.lookup(".results-drawer");
        if (drawer == null) {
            findings.add("cassetto non aperto: " + name);
            return;
        }
        check((Parent) drawer, "cassetto › " + name);
        UiSmoke.snapshot(stage, base + "-pulsanti-" + language + "-" + name + ".png");
    }

    private Parent builder() {
        return UiSmoke.findNode(stage.getScene().getRoot(), QueryBuilderView.class);
    }

    /** Dove stanno i divisori del costruttore. */
    private List<Double> proportions() {
        return builder().lookupAll(".split-pane").stream()
                .map(n -> ((SplitPane) n).getDividerPositions()[0]).toList();
    }

    private static void showAll(Node n) {
        if (n instanceof Region) {
            if (!n.visibleProperty().isBound()) {
                n.setVisible(true);
            }
            if (!n.managedProperty().isBound()) {
                n.setManaged(true);
            }
        }
        if (n instanceof javafx.scene.control.TitledPane t) {
            showAll(t.getContent());
        } else if (n instanceof javafx.scene.layout.Pane pane) {
            pane.getChildren().forEach(PulsantiSmoke::showAll);
        }
    }

    private void check(Parent root, String where) {
        if (root == null) {
            findings.add(where + ": non c'è");
            return;
        }
        root.applyCss();
        root.layout();
        walk(root, where);
    }

    private void walk(Node n, String where) {
        // Celle e tabelle mostrano dati e scorrono; così le linguette e il disegno del costruttore.
        if (!n.isVisible() || n instanceof Cell<?> || n instanceof TableView<?>
                || n.getStyleClass().contains("tab-header-area")
                || n.getStyleClass().contains("query-builder-canvas")) {
            return;
        }
        if ((n instanceof ButtonBase || n instanceof Label l && l.getText() != null && !l.getText().isBlank())
                && n.getScene() != null) {
            measure((Labeled) n, where);
        }
        if (n instanceof Parent p) {
            p.getChildrenUnmodifiable().forEach(c -> walk(c, where));
        }
    }

    private void measure(Labeled l, String where) {
        String text = l.getText() == null || l.getText().isBlank() ? l.getAccessibleText() : l.getText();
        String name = l.getClass().getSimpleName() + " «" + text + "»";
        Bounds mine = l.localToScene(l.getLayoutBounds());
        // Un nodo senza misura non si vede.
        if (mine.getWidth() <= 0) {
            return;
        }
        measured++;
        // Un'etichetta accorciata apposta ha il testo intero nel suggerimento; un pulsante no.
        if (l.getText() != null && !l.getText().isBlank() && l.isTextTruncated()
                && (l instanceof ButtonBase || l.getTooltip() == null)) {
            findings.add(where + ": " + name + " tagliato (" + Math.round(l.getWidth()) + " px)");
        }
        for (Parent p = l.getParent(); p != null; p = p.getParent()) {
            if (p instanceof Region r) {
                Bounds room = r.localToScene(r.getLayoutBounds());
                if (mine.getMinX() < room.getMinX() - 1 || mine.getMaxX() > room.getMaxX() + 1) {
                    findings.add(where + ": " + name + " esce dal bordo di "
                            + Math.round(Math.max(room.getMinX() - mine.getMinX(), mine.getMaxX() - room.getMaxX()))
                            + " px (" + r.getClass().getSimpleName() + " " + r.getStyleClass() + ")");
                    break;
                }
            }
        }
    }

    private void end() {
        findings.forEach(f -> System.out.println("PULSANTE " + f));
        System.out.println("SMOKE pulsanti: lingua=" + language + " misurati=" + measured
                + " problemi=" + findings.size());
        UiSmoke.finishSmoke(app, window, findings.isEmpty());
    }
}
