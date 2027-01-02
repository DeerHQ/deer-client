package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.connections.ConnectionGroups;
import deer.client.connections.ConnectionGroups.Group;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;

/** Gruppi di connessioni: nome, colore, connessioni e il loro ordine. Si salva a ogni modifica. */
public final class ConnectionGroupsDialog {
    private final AppContext app;
    private final ConnectionGroups store;
    private final ListView<Group> groups = new ListView<>();
    private final ListView<ConnectionProfile> members = new ListView<>();
    private final ListView<ConnectionProfile> others = new ListView<>();
    private final TextField name = new TextField();
    private final ColorPicker color = new ColorPicker(Color.web("#3b82f6"));
    private boolean updating;

    private ConnectionGroupsDialog(AppContext app) {
        this.app = app;
        this.store = new ConnectionGroups(app.platform().directories().config());
    }

    public static Stage show(AppContext app) {
        ConnectionGroupsDialog d = new ConnectionGroupsDialog(app);
        Stage stage = ToolWindow.open(I18n.t("group.title"), d.build(), 900, 520);
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return d.store.all();
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }), all -> d.groups.getItems().setAll(all), e -> Fx.error(I18n.t("group.title"), e));
        return stage;
    }

    private BorderPane build() {
        groups.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(Group g, boolean empty) {
                super.updateItem(g, empty);
                setText(empty || g == null ? null : g.name());
                setGraphic(empty || g == null ? null : new Circle(5, Color.web(g.color())));
            }
        });
        for (ListView<ConnectionProfile> list : List.of(members, others)) {
            list.setCellFactory(l -> new ListCell<>() {
                @Override
                protected void updateItem(ConnectionProfile p, boolean empty) {
                    super.updateItem(p, empty);
                    setText(empty || p == null ? null : p.name() + " · " + p.environment().name());
                }
            });
        }
        A11y.name(groups, I18n.t("group.list"));
        A11y.name(members, I18n.t("group.members"));
        A11y.name(others, I18n.t("group.others"));
        A11y.name(name, I18n.t("group.name"));
        A11y.name(color, I18n.t("group.color"));
        name.setPromptText(I18n.t("group.name"));

        groups.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> display(b));
        name.setOnAction(e -> rename());
        name.focusedProperty().addListener((o, a, b) -> {
            if (!b) {
                rename();
            }
        });
        color.setOnAction(e -> current().ifPresent(g -> replace(new Group(g.name(),
                hex(color.getValue()), g.members()))));

        Button add = button("group.new", () -> {
            String base = I18n.t("group.newName");
            String free = base;
            for (int i = 2; taken(free); i++) {
                free = base + " " + i;
            }
            groups.getItems().add(new Group(free, "#3b82f6", List.of()));
            groups.getSelectionModel().selectLast();
            save();
        });
        Button delete = button("group.delete", () -> current().ifPresent(g -> {
            if (Fx.confirm(I18n.t("group.title"), I18n.t("group.deleteConfirm", g.name()))) {
                groups.getItems().remove(g);
                save();
            }
        }));
        Button groupUp = button("group.up", () -> moveGroup(-1));
        Button groupDown = button("group.down", () -> moveGroup(1));
        Button shared = button("shared.title", () -> SharedServers.show(app));
        Button include = button("group.add", () -> edit(ids -> {
            ConnectionProfile p = others.getSelectionModel().getSelectedItem();
            if (p != null) {
                ids.add(p.id());
            }
        }));
        Button exclude = button("group.remove", () -> edit(ids -> {
            ConnectionProfile p = members.getSelectionModel().getSelectedItem();
            if (p != null) {
                ids.remove(p.id());
            }
        }));
        Button up = button("group.up", () -> moveMember(-1));
        Button down = button("group.down", () -> moveMember(1));

        VBox left = new VBox(6, new Label(I18n.t("group.list")), groups, new HBox(6, add, delete),
                new HBox(6, groupUp, groupDown, shared));
        VBox middle = new VBox(6, new HBox(6, name, color), new Label(I18n.t("group.members")), members,
                new HBox(6, exclude, up, down));
        VBox right = new VBox(6, new Label(I18n.t("group.others")), others, include);
        HBox all = new HBox(12, left, middle, right);
        for (VBox box : List.of(left, middle, right)) {
            HBox.setHgrow(box, Priority.ALWAYS);
        }
        VBox.setVgrow(groups, Priority.ALWAYS);
        VBox.setVgrow(members, Priority.ALWAYS);
        VBox.setVgrow(others, Priority.ALWAYS);
        BorderPane root = new BorderPane(all);
        root.setPadding(new Insets(10));
        display(null);
        return root;
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static String hex(Color c) {
        return String.format("#%02x%02x%02x", Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255),
                Math.round(c.getBlue() * 255));
    }

    private java.util.Optional<Group> current() {
        return java.util.Optional.ofNullable(groups.getSelectionModel().getSelectedItem());
    }

    private boolean taken(String n) {
        return groups.getItems().stream().anyMatch(g -> g.name().equalsIgnoreCase(n));
    }

    private void display(Group g) {
        updating = true;
        name.setDisable(g == null);
        color.setDisable(g == null);
        name.setText(g == null ? "" : g.name());
        if (g != null) {
            color.setValue(Color.web(g.color()));
        }
        List<ConnectionProfile> all = app.sqlConnections();
        List<String> ids = g == null ? List.of() : g.members();
        members.getItems().setAll(ids.stream()
                .flatMap(id -> all.stream().filter(p -> p.id().equals(id))).toList());
        others.getItems().setAll(g == null ? List.of() : all.stream().filter(p -> !ids.contains(p.id())).toList());
        updating = false;
    }

    private void rename() {
        current().ifPresent(g -> {
            String n = name.getText().strip();
            if (!updating && !n.isEmpty() && !n.equals(g.name()) && (n.equalsIgnoreCase(g.name()) || !taken(n))) {
                replace(new Group(n, g.color(), g.members()));
            }
        });
    }

    private void replace(Group next) {
        int i = groups.getSelectionModel().getSelectedIndex();
        if (i >= 0) {
            groups.getItems().set(i, next);
            groups.getSelectionModel().select(i);
            display(next);
            save();
        }
    }

    private void edit(java.util.function.Consumer<List<String>> change) {
        current().ifPresent(g -> {
            List<String> ids = new ArrayList<>(g.members());
            change.accept(ids);
            replace(new Group(g.name(), g.color(), ids));
        });
    }

    private void moveMember(int by) {
        ConnectionProfile p = members.getSelectionModel().getSelectedItem();
        if (p == null) {
            return;
        }
        edit(ids -> {
            int i = ids.indexOf(p.id());
            if (i >= 0 && i + by >= 0 && i + by < ids.size()) {
                Collections.swap(ids, i, i + by);
            }
        });
        members.getSelectionModel().select(p);
    }

    private void moveGroup(int by) {
        int i = groups.getSelectionModel().getSelectedIndex();
        if (i >= 0 && i + by >= 0 && i + by < groups.getItems().size()) {
            Collections.swap(groups.getItems(), i, i + by);
            groups.getSelectionModel().select(i + by);
            save();
        }
    }

    /** Le scritture in fila, nell'ordine in cui sono chieste. */
    private CompletableFuture<Void> writing = CompletableFuture.completedFuture(null);

    private void save() {
        List<Group> all = List.copyOf(groups.getItems());
        writing = writing.exceptionally(e -> null).thenRunAsync(() -> {
            try {
                store.save(all);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
        Fx.on(writing, ok -> { }, e -> Fx.error(I18n.t("group.title"), e));
    }
}
