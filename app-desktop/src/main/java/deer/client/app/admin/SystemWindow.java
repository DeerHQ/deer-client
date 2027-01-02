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

    private SystemWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    static void show(AppContext app, ConnectionProfile profile) {
        if (OpenWindows.find(SystemWindow.class, profile).isPresent()) {
            return;
        }
        SystemWindow w = new SystemWindow(app, profile);
        w.build();
        OpenWindows.opened(w.stage, w, profile);
    }

    private void build() {
        probe.getItems().setAll(SystemProbe.values());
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
        VBox root = new VBox(8, new HBox(8, probe, read, search), command, output, status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(output, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("system.window.title", profile.name()), root, 900, 600);
        stage.setOnHidden(e -> {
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

    private void read() {
        SystemProbe chosen = probe.getValue();
        if (route == null || route.isCompletedExceptionally()) {
            route = open();
        }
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
