package deer.client.app.restore;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.engine.RestoreCopy;
import deer.client.engine.RestorePreview;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Le copie di ripristino di una connessione: scelte, elenco, confronto e script. */
public final class RestoreDialog {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    /** Righe cambiate da altri mostrate, e scegliibili, al massimo. */
    private static final int SHOWN = 500;

    private RestoreDialog() {}

    /**
     * La finestra delle copie.
     *
     * @param app l'applicazione
     * @param open apre lo script nell'editor, senza eseguirlo
     */
    public static void show(AppContext app, BiConsumer<ConnectionProfile, String> open) {
        RestoreService service = app.restore();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("restore.title"));
        ChoiceBox<ConnectionProfile> connection = A11y.name(new ChoiceBox<>(), I18n.t("history.connection"));
        connection.getItems().setAll(app.sqlConnections());
        connection.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        CheckBox enabled = new CheckBox(I18n.t("restore.enabled"));
        Spinner<Integer> rows = number("restore.maxRows", 1, 1_000_000);
        Spinner<Integer> space = number("restore.maxSpace", 1, 2_000);
        Spinner<Integer> days = number("restore.days", 1, 365);
        Button save = new Button(I18n.t("restore.saveChoices"));
        ListView<RestoreCopy> list = A11y.name(new ListView<>(), I18n.t("restore.copies"));
        list.setPlaceholder(new Label(I18n.t("restore.empty")));
        list.setPrefSize(700, 220);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(RestoreCopy item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : describe(item));
            }
        });
        Button restore = new Button(I18n.t("restore.action"));
        restore.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        Button delete = new Button(I18n.t("restore.delete"));
        Button deleteAll = new Button(I18n.t("restore.deleteAll"));
        Runnable load = () -> {
            ConnectionProfile p = connection.getValue();
            if (p == null) {
                return;
            }
            Fx.on(CompletableFuture.supplyAsync(() -> Loaded.of(service, p.id()), app.background()), loaded -> {
                if (p.equals(connection.getValue())) {
                    enabled.setSelected(loaded.choice().enabled());
                    rows.getValueFactory().setValue(loaded.choice().maxRows());
                    space.getValueFactory().setValue(loaded.choice().maxMegabytes());
                    days.getValueFactory().setValue(loaded.choice().days());
                    list.getItems().setAll(loaded.copies());
                }
            }, e -> Fx.error(I18n.t("restore.title"), e));
        };
        connection.valueProperty().addListener((o, a, b) -> load.run());
        save.setOnAction(e -> {
            ConnectionProfile p = connection.getValue();
            if (p == null) {
                return;
            }
            var choice = new RestoreService.Choice(enabled.isSelected(), rows.getValue(), space.getValue(),
                    days.getValue());
            Fx.on(CompletableFuture.runAsync(() -> service.choose(p.id(), choice), app.background()),
                    v -> load.run(), x -> Fx.error(I18n.t("restore.title"), x));
        });
        restore.setOnAction(e -> restore(app, list.getSelectionModel().getSelectedItem(), (p, script) -> {
            dialog.close();
            open.accept(p, script);
        }));
        delete.setOnAction(e -> {
            ConnectionProfile p = connection.getValue();
            if (p != null && Fx.confirm(I18n.t("restore.delete"), I18n.t("restore.deleteConfirm"))) {
                delete(app, p.id(), load);
            }
        });
        deleteAll.setOnAction(e -> {
            if (Fx.confirm(I18n.t("restore.deleteAll"), I18n.t("restore.deleteConfirm"))) {
                delete(app, null, load);
            }
        });
        Label limits = new Label(I18n.t("restore.limits"));
        limits.setWrapText(true);
        limits.setMaxWidth(700);
        VBox box = new VBox(8, connection, enabled, field("restore.maxRows", rows), field("restore.maxSpace", space),
                field("restore.days", days), save, limits, list, new HBox(8, restore, delete, deleteAll));
        if (service.forbidden()) {
            enabled.setDisable(true);
            save.setDisable(true);
            box.getChildren().addFirst(new Label(I18n.t("restore.forbidden")));
        }
        dialog.getDialogPane().setContent(box);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        if (!connection.getItems().isEmpty()) {
            connection.setValue(connection.getItems().getFirst());
        }
        dialog.show();
    }

    /**
     * «Rimetti com'era…» dalla cronologia: la copia della stessa istruzione più vicina a quell'ora.
     *
     * @param app l'applicazione
     * @param connectionId la connessione della voce
     * @param sql l'istruzione della voce
     * @param at quando è stata eseguita
     * @param open apre lo script nell'editor
     */
    public static void fromHistory(AppContext app, String connectionId, String sql, Instant at,
            BiConsumer<ConnectionProfile, String> open) {
        Fx.on(CompletableFuture.supplyAsync(() -> find(app.restore(), connectionId, sql, at), app.background()),
                found -> found.ifPresentOrElse(copy -> restore(app, copy, open),
                        () -> Fx.error(I18n.t("restore.action"), I18n.t("restore.noCopy"))),
                e -> Fx.error(I18n.t("restore.action"), e));
    }

    private static Optional<RestoreCopy> find(RestoreService service, String connectionId, String sql, Instant at) {
        String wanted = plain(sql);
        return service.copies(connectionId).stream()
                .filter(c -> plain(c.sql()).equals(wanted))
                .filter(c -> Duration.between(Instant.ofEpochMilli(c.at()), at).abs().toMinutes() < 10)
                .min(Comparator.comparing(c -> Duration.between(Instant.ofEpochMilli(c.at()), at).abs()));
    }

    private static String plain(String sql) {
        String s = sql.strip();
        return s.endsWith(";") ? s.substring(0, s.length() - 1).strip() : s;
    }

    private static void restore(AppContext app, RestoreCopy copy, BiConsumer<ConnectionProfile, String> open) {
        ConnectionProfile profile = app.sqlConnections().stream()
                .filter(p -> p.id().equals(copy.connectionId())).findFirst().orElse(null);
        if (profile == null) {
            return;
        }
        var plugin = app.plugins().byId(profile.driverId()).orElse(null);
        if (plugin == null) {
            return;
        }
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.restorePreview(copy)),
                preview -> compare(preview).ifPresent(chosen -> {
                    String script = preview.script(plugin, chosen);
                    if (script.isBlank()) {
                        Fx.error(I18n.t("restore.action"), I18n.t("restore.nothing"));
                    } else {
                        open.accept(profile, script);
                    }
                }), e -> Fx.error(I18n.t("restore.action"), e));
    }

    /** Il confronto: le righe cambiate da altri sono segnate e restano fuori finché non si scelgono. */
    private static Optional<Set<Integer>> compare(RestorePreview preview) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("restore.action"));
        long restorable = preview.rows().stream().filter(r -> r.state() == RestorePreview.State.RESTORABLE).count();
        long already = preview.rows().stream().filter(r -> r.state() == RestorePreview.State.ALREADY).count();
        long changed = preview.rows().size() - restorable - already;
        Label summary = new Label(I18n.t("restore.summary", restorable, changed, already));
        VBox others = new VBox(4);
        List<CheckBox> boxes = new ArrayList<>();
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < preview.rows().size() && boxes.size() < SHOWN; i++) {
            var row = preview.rows().get(i);
            if (row.state() != RestorePreview.State.CHANGED) {
                continue;
            }
            String text = I18n.t("restore.changedRow", values(preview, row.before()),
                    row.current() == null ? "-" : values(preview, row.current()));
            CheckBox box = new CheckBox(text);
            box.setMnemonicParsing(false);
            boxes.add(box);
            positions.add(i);
        }
        others.getChildren().addAll(boxes);
        ScrollPane scroll = A11y.name(new ScrollPane(others), I18n.t("restore.changed"));
        scroll.setPrefViewportHeight(boxes.isEmpty() ? 0 : 200);
        scroll.setPrefViewportWidth(700);
        Label limits = new Label(I18n.t("restore.limits"));
        limits.setWrapText(true);
        limits.setMaxWidth(700);
        dialog.getDialogPane().setContent(new VBox(8, summary, scroll, limits));
        ButtonType prepare = new ButtonType(I18n.t("restore.prepare"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(prepare, ButtonType.CANCEL);
        return dialog.showAndWait().filter(b -> b == prepare).map(b -> {
            Set<Integer> chosen = new HashSet<>();
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).isSelected()) {
                    chosen.add(positions.get(i));
                }
            }
            return chosen;
        });
    }

    private static String values(RestorePreview preview, List<Object> row) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < row.size() && out.length() < 200; i++) {
            Object v = row.get(i);
            out.append(i == 0 ? "" : ", ").append(preview.columns().get(i)).append('=')
                    .append(v instanceof byte[] b ? "[" + b.length + " byte]" : String.valueOf(v));
        }
        return out.length() > 200 ? out.substring(0, 200) + "…" : out.toString();
    }

    private static String describe(RestoreCopy c) {
        String sql = c.sql().replaceAll("\\s+", " ");
        return TIME.format(Instant.ofEpochMilli(c.at())) + "  " + c.table() + " (" + c.before().size() + ")  "
                + (sql.length() > 100 ? sql.substring(0, 100) + "…" : sql);
    }

    private static Spinner<Integer> number(String key, int min, int max) {
        Spinner<Integer> s = A11y.name(new Spinner<>(min, max, min), I18n.t(key));
        s.setEditable(true);
        return s;
    }

    private static HBox field(String key, Spinner<Integer> spinner) {
        return new HBox(8, new Label(I18n.t(key)), spinner);
    }

    private static void delete(AppContext app, String connectionId, Runnable then) {
        Fx.on(CompletableFuture.runAsync(() -> app.restore().delete(connectionId), app.background()),
                v -> then.run(), e -> Fx.error(I18n.t("restore.title"), e));
    }

    private record Loaded(RestoreService.Choice choice, List<RestoreCopy> copies) {
        static Loaded of(RestoreService service, String id) {
            return new Loaded(service.choice(id), service.copies(id));
        }
    }
}
