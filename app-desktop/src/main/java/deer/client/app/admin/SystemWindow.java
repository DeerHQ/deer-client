package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.network.RouteSecretsPrompt;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.engine.NetworkRoute;
import deer.client.engine.SystemProbe;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.util.Duration;
import deer.client.app.tools.AdminGuard;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Il sistema del server di database, letto via SSH con comandi fissi mostrati all'utente. */
final class SystemWindow {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ComboBox<SystemProbe> probe = new ComboBox<>();
    private final Label command = new Label();
    private final TextField search = new TextField();
    private final TextArea output = new TextArea();
    private final Label status = new Label();
    private final Button read = new Button(I18n.t("system.read"));
    private CompletableFuture<NetworkRoute> route;
    private String full = "";
    private Stage stage;
    private final ToggleButton follow = new ToggleButton(I18n.t("system.follow"));
    private final Timeline every = new Timeline(new KeyFrame(Duration.seconds(3), e -> {
        if (!read.isDisabled()) {
            read();
        }
    }));

    private SystemWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    /** Perché la lettura del sistema è spenta per questa connessione; {@code null} se è attiva. */
    static String offReason(ConnectionProfile profile) {
        if (AdminGuard.policy().forbidSystemAccess()) {
            return I18n.t("system.off.policy");
        }
        return Boolean.parseBoolean(profile.properties().get("deer.systemAccess")) ? null
                : I18n.t("system.off.connection");
    }

    static void show(AppContext app, ConnectionProfile profile) {
        if (offReason(profile) != null) {
            return;
        }
        if (OpenWindows.find(SystemWindow.class, profile).isPresent()) {
            return;
        }
        SystemWindow w = new SystemWindow(app, profile);
        w.build();
        OpenWindows.opened(w.stage, w, profile);
    }

    private void build() {
        probe.getItems().setAll(java.util.Arrays.stream(SystemProbe.values())
                .filter(x -> x != SystemProbe.SAMPLE).toList());
        A11y.name(probe, I18n.t("system.probe"));
        probe.setOnAction(e -> command.setText(I18n.t("system.command", probe.getValue().command())));
        probe.getSelectionModel().selectFirst();
        command.setText(I18n.t("system.command", probe.getValue().command()));
        A11y.name(search, I18n.t("system.search"));
        search.setPromptText(I18n.t("system.search"));
        search.textProperty().addListener((o, a, b) -> filter());
        A11y.name(output, I18n.t("system.output"));
        output.setEditable(false);
        output.setStyle("-fx-font-family: monospace;");
        read.setOnAction(e -> read());
        status.setWrapText(true);
        every.setCycleCount(Timeline.INDEFINITE);
        follow.setOnAction(e -> {
            if (follow.isSelected()) {
                read();
                every.play();
            } else {
                every.stop();
            }
        });
        Button everywhere = new Button(I18n.t("system.searchAll"));
        everywhere.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> probe.getValue().whole() == null || search.getText().isBlank(),
                probe.valueProperty(), search.textProperty()));
        everywhere.setOnAction(e -> searchAll());
        Button session = new Button(I18n.t("system.session"));
        session.disableProperty().bind(probe.valueProperty().isNotEqualTo(SystemProbe.PROCESSES));
        session.setOnAction(e -> session());
        Button trend = new Button(I18n.t("system.trend"));
        trend.setOnAction(e -> SystemTrend.show(profile, () -> route()
                .thenComposeAsync(r -> app.inBackground(() -> r.run(SystemProbe.SAMPLE)), app.background())));
        Button crontab = new Button(I18n.t("system.crontab"));
        crontab.setOnAction(e -> CrontabEditor.show(app, profile, this::route));
        VBox root = new VBox(8, new HBox(8, probe, read, follow, search, everywhere),
                new HBox(8, session, trend, crontab), command, output, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(output, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("system.window.title", profile.name()), root, 900, 600);
        stage.setOnHidden(e -> {
            every.stop();
            if (route != null) {
                route.thenAcceptAsync(NetworkRoute::close, app.background());
            }
        });
    }

    private void filter() {
        String wanted = search.getText().toLowerCase(java.util.Locale.ROOT);
        output.setText(wanted.isEmpty() ? full : String.join("\n",
                full.lines().filter(l -> l.toLowerCase(java.util.Locale.ROOT).contains(wanted)).toList()));
    }

    /** La strada si apre al primo uso, dopo aver chiesto i segreti che mancano, e resta fino alla chiusura. */
    private CompletableFuture<NetworkRoute> open() {
        return app.inBackground(() -> {
            try {
                return app.networkProfiles().resolve(profile);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).thenCompose(resolved -> {
            if (!resolved.profile().options().ssh().enabled()) {
                return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("system.noSsh")));
            }
            return RouteSecretsPrompt.obtain(app, resolved, stage::isShowing).thenCompose(secrets -> {
                if (secrets.isEmpty()) {
                    return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("connect.cancelled")));
                }
                return app.inBackground(() -> {
                    try (var s = secrets.get()) {
                        return app.connectionFactory().route(resolved.profile(), s);
                    }
                });
            });
        });
    }

    private CompletableFuture<NetworkRoute> route() {
        if (route == null || route.isCompletedExceptionally()) {
            route = open();
        }
        return route;
    }

    private void searchAll() {
        SystemProbe chosen = probe.getValue();
        String wanted = search.getText();
        follow.setSelected(false);
        every.stop();
        status.setText("");
        Fx.on(route().thenComposeAsync(r -> app.inBackground(() -> r.search(chosen, wanted)), app.background()),
                reading -> {
                    full = reading.output();
                    output.setText(full);
                    status.setText(reading.exit() == 0 ? "" : I18n.t("system.failed", reading.exit(),
                            reading.error()));
                }, e -> status.setText(Fx.message(e)));
    }

    /** Dal processo della riga del cursore alla sessione del database. */
    private void session() {
        String text = output.getText();
        int at = Math.min(output.getCaretPosition(), text.length());
        int start = text.lastIndexOf('\n', at - 1) + 1;
        int end = text.indexOf('\n', at);
        String[] words = text.substring(start, end < 0 ? text.length() : end).strip().split("\\s+");
        var plugin = RoleEditor.plugin(app, profile);
        var sql = words[0].matches("\\d{1,18}") && plugin.isPresent()
                ? plugin.get().admin().processSessionQuery(Long.parseLong(words[0]))
                : java.util.Optional.<String>empty();
        if (sql.isEmpty()) {
            status.setText(I18n.t("system.session.none"));
            return;
        }
        var rows = app.sessions().connect(profile).thenComposeAsync(s -> {
            try {
                return s.metadata().query(sql.get(), 20);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }, app.background());
        Fx.on(rows, found -> {
            StringBuilder out = new StringBuilder();
            found.rows().forEach(r -> {
                for (int i = 0; i < found.columns().size(); i++) {
                    out.append(found.columns().get(i)).append(": ").append(r.get(i) == null ? "" : r.get(i))
                            .append('\n');
                }
                out.append('\n');
            });
            if (out.isEmpty()) {
                status.setText(I18n.t("system.session.none"));
                return;
            }
            var alert = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.INFORMATION);
            alert.initOwner(stage);
            alert.setHeaderText(I18n.t("system.session") + " " + words[0]);
            TextArea area = new TextArea(out.toString());
            area.setEditable(false);
            area.setWrapText(true);
            A11y.name(area, I18n.t("system.session"));
            alert.getDialogPane().setContent(area);
            alert.show();
        }, e -> status.setText(Fx.message(e)));
    }

    private void read() {
        SystemProbe chosen = probe.getValue();
        route();
        read.setDisable(true);
        status.setText("");
        Fx.on(route.thenComposeAsync(r -> app.inBackground(() -> r.run(chosen)), app.background()), reading -> {
            read.setDisable(false);
            full = reading.output();
            filter();
            status.setText(reading.exit() == 0 ? "" : I18n.t("system.failed", reading.exit(), reading.error()));
        }, e -> {
            read.setDisable(false);
            status.setText(Fx.message(e));
        });
    }
}
