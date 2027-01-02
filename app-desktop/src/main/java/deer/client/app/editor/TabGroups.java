package deer.client.app.editor;

import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.control.ListCell;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.input.MouseEvent;

/**
 * I due gruppi di schede affiancati. Il secondo si vede solo se ha schede; la
 * scheda scelta è quella del gruppo attivo, l'ultimo che ha avuto il fuoco o un
 * clic. Le schede si spostano dal menu o trascinando la linguetta sull'altro
 * gruppo.
 */
public final class TabGroups extends SplitPane {
    private static final String JOINED = "deer.joined";
    /** Quanto va mosso il puntatore perché sia un trascinamento e non un clic. */
    private static final double DRAG = 24;

    private final TabGroup first;
    private final TabGroup second;
    private final JoinedTabs<Tab> tabs;
    private final ReadOnlyObjectWrapper<Tab> selected = new ReadOnlyObjectWrapper<>();
    private TabGroup active;
    private Consumer<Tab> shown = tab -> { };
    private double divider = 0.5;

    public TabGroups(Function<Tab, Node> focusTarget) {
        first = new TabGroup(focusTarget);
        second = new TabGroup(focusTarget);
        active = first;
        tabs = new JoinedTabs<>(first.pane.getTabs(), second.pane.getTabs(), () -> active.pane.getTabs());
        getStyleClass().add("editor-groups");
    }

    /** Costruisce le disposizioni dei due gruppi; va chiamato una volta, prima di aggiungere schede. */
    public void install(Predicate<Tab> close, Path configDir, Consumer<Tab> onShown, Consumer<Tab> onAdded) {
        shown = onShown;
        for (TabGroup group : java.util.List.of(first, second)) {
            EditorTabsLayout layout = group.layout(close, configDir);
            group.pane.getProperties().put(JOINED, tabs);
            group.pane.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
                if (b != null) {
                    shown.accept(b);
                }
                if (group == active) {
                    selected.set(b);
                }
            });
            group.pane.getTabs().addListener((ListChangeListener<Tab>) change -> {
                while (change.next()) {
                    change.getAddedSubList().forEach(onAdded);
                }
                arrange();
            });
            group.pane.focusWithinProperty().addListener((o, a, b) -> {
                if (b) {
                    activate(group);
                }
            });
            trackDrag(group, layout);
        }
        getItems().add(first.layout());
    }

    /** Le schede di tutti e due i gruppi; ciò che si aggiunge in coda va al gruppo attivo. */
    public ObservableList<Tab> getTabs() {
        return tabs;
    }

    /** Le schede di tutta la finestra che ha la scheda data. */
    @SuppressWarnings("unchecked")
    static java.util.List<Tab> allOpen(Tab tab) {
        TabPane pane = tab.getTabPane();
        Object joined = pane == null ? null : pane.getProperties().get(JOINED);
        return joined == null ? java.util.List.of() : (java.util.List<Tab>) joined;
    }

    public Tab selected() {
        return active.pane.getSelectionModel().getSelectedItem();
    }

    public ReadOnlyObjectProperty<Tab> selectedProperty() {
        return selected.getReadOnlyProperty();
    }

    /** Sceglie la scheda e rende attivo il suo gruppo. */
    public void select(Tab tab) {
        TabGroup group = groupOf(tab);
        if (group != null) {
            group.pane.getSelectionModel().select(tab);
            activate(group);
        }
    }

    /** Il {@link TabPane} del gruppo attivo. */
    public TabPane activePane() {
        return active.pane;
    }

    /** Il primo gruppo: per le prove. */
    public TabPane primaryPane() {
        return first.pane;
    }

    /** La scheda visibile in un gruppo, 0 o 1; {@code null} se è vuoto. */
    public Tab shownIn(int group) {
        return (group == 0 ? first : second).pane.getSelectionModel().getSelectedItem();
    }

    public int groupNumber(Tab tab) {
        return second.pane.getTabs().contains(tab) ? 1 : 0;
    }

    /** Aggiunge a un gruppo preciso: per rimettere la sessione. */
    public void add(int group, Tab tab) {
        tabs.part(group).add(tab);
    }

    /** Porta la scheda nell'altro gruppo, con il suo contenuto, e la sceglie. */
    public void move(Tab tab) {
        TabGroup from = groupOf(tab);
        if (from == null) {
            return;
        }
        TabGroup to = from == first ? second : first;
        from.pane.getTabs().remove(tab);
        to.pane.getTabs().add(tab);
        select(tab);
    }

    public double divider() {
        return getDividers().isEmpty() ? divider : getDividerPositions()[0];
    }

    public void divider(double position) {
        if (position > 0.05 && position < 0.95) {
            divider = position;
            if (!getDividers().isEmpty()) {
                setDividerPositions(position);
            }
        }
    }

    @Override
    public void requestFocus() {
        active.pane.requestFocus();
    }

    private TabGroup groupOf(Tab tab) {
        return first.pane.getTabs().contains(tab) ? first : second.pane.getTabs().contains(tab) ? second : null;
    }

    private void activate(TabGroup group) {
        if (!group.pane.getTabs().isEmpty()) {
            active = group;
            selected.set(group.pane.getSelectionModel().getSelectedItem());
        }
    }

    private void arrange() {
        TabGroup other = active == first ? second : first;
        if (active.pane.getTabs().isEmpty()) {
            active = other.pane.getTabs().isEmpty() ? first : other;
            selected.set(active.pane.getSelectionModel().getSelectedItem());
        }
        boolean two = !second.pane.getTabs().isEmpty();
        if (two && getItems().size() == 1) {
            getItems().add(second.layout());
            setDividerPositions(divider);
        } else if (!two && getItems().size() == 2) {
            divider = getDividerPositions()[0];
            getItems().remove(second.layout());
        }
        if (two && first.pane.getTabs().isEmpty()) {
            // Dopo l'avviso in corso: un gruppo solo sta sempre nel primo.
            Platform.runLater(this::collapse);
        }
    }

    private void collapse() {
        if (!first.pane.getTabs().isEmpty() || second.pane.getTabs().isEmpty()) {
            return;
        }
        Tab chosen = second.pane.getSelectionModel().getSelectedItem();
        java.util.List<Tab> moving = java.util.List.copyOf(second.pane.getTabs());
        second.pane.getTabs().clear();
        first.pane.getTabs().addAll(moving);
        select(chosen);
    }

    private void trackDrag(TabGroup group, Node layout) {
        Object[] pressed = new Object[3];
        layout.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            activate(group);
            pressed[0] = dragged(e.getTarget(), layout);
            pressed[1] = e.getScreenX();
            pressed[2] = e.getScreenY();
        });
        layout.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            Object what = pressed[0];
            pressed[0] = null;
            if (what == null
                    || Math.hypot(e.getScreenX() - (double) pressed[1], e.getScreenY() - (double) pressed[2]) < DRAG) {
                return;
            }
            // La linguetta premuta è diventata la scelta del suo gruppo.
            Tab tab = what instanceof Tab t ? t : group.pane.getSelectionModel().getSelectedItem();
            if (tab != null && droppedOnOther(group, e.getScreenX(), e.getScreenY())) {
                Platform.runLater(() -> move(tab));
            }
        });
    }

    /** La scheda sotto il puntatore: una voce della vista a righe o dell'elenco, o la linguetta. */
    private static Object dragged(Object target, Node top) {
        for (Node n = target instanceof Node node ? node : null; n != null && n != top; n = n.getParent()) {
            if (n.getUserData() instanceof Tab tab) {
                return tab;
            }
            if (n instanceof ListCell<?> cell && cell.getItem() instanceof Tab tab) {
                return tab;
            }
            if (n.getStyleClass().contains("tab")) {
                return Boolean.TRUE;
            }
        }
        return null;
    }

    private boolean droppedOnOther(TabGroup from, double x, double y) {
        if (getItems().size() == 2) {
            Node other = (from == first ? second : first).layout();
            return other.localToScreen(other.getBoundsInLocal()).contains(x, y);
        }
        // Con un gruppo solo il secondo nasce lasciando la linguetta sul bordo destro, sotto le linguette.
        Bounds area = localToScreen(getBoundsInLocal());
        return area.contains(x, y) && x > area.getMaxX() - area.getWidth() / 4 && y > area.getMinY() + 60;
    }
}
