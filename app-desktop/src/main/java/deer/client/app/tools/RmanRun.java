package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.connections.NetworkProfileStore;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.backup.DataPump;
import deer.client.engine.NativeCommand;
import deer.client.engine.NativeToolRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;

/** Avvia lo script con l'RMAN installato dall'utente: collegamento e script passano dallo standard input. */
public final class RmanRun {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DataPump pump;
    private final TextField folder = new TextField();
    private final CheckBox sysdba = new CheckBox("SYSDBA");
    private final Button run = new Button(I18n.t("backup.rman.run"));
    private final Button stop = new Button(I18n.t("backup.rman.stop"));
    private final HBox bar;
    private NativeToolRunner runner;
    private String losses = "";

    RmanRun(AppContext app, ConnectionProfile profile, DataPump pump) {
        this.app = app;
        this.profile = profile;
        this.pump = pump;
        A11y.name(folder, I18n.t("backup.rman.folder"));
        folder.setPrefColumnCount(24);
        String home = System.getenv("ORACLE_HOME");
        folder.setText(home == null ? "" : Path.of(home, "bin").toString());
        stop.setDisable(true);
        bar = new HBox(8, new Label(I18n.t("backup.rman.folder")), folder, sysdba, run, stop);
    }

    /** La finestra che avvia uno script di ripristino già scritto; la conferma elenca ciò che si perde. */
    public static void open(AppContext app, ConnectionProfile profile, DataPump pump, String script, String losses) {
        RmanRun rman = new RmanRun(app, profile, pump);
        rman.losses = losses.isEmpty() ? "" : "\n\n" + I18n.t("instance.rman.lost") + "\n"
                + losses.lines().limit(20).collect(java.util.stream.Collectors.joining("\n"));
        rman.sysdba.setSelected(true);
        var statements = List.of(deer.client.db.admin.AdminStatement.of(script));
        var dialog = AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("backup.rman.run"), "",
                rman.bar(), () -> statements, List.of(),
                new AdminRunDialog.Extras(() -> "", () -> false, null, false)), null, null);
        rman.attach(dialog, () -> script);
    }

    Node bar() {
        return bar;
    }

    void show(boolean on) {
        bar.setVisible(on);
        bar.setManaged(on);
    }

    void attach(AdminRunDialog dialog, Supplier<String> script) {
        stop.setOnAction(e -> {
            if (runner != null) {
                runner.cancel();
            }
        });
        dialog.stage().addEventHandler(javafx.stage.WindowEvent.WINDOW_HIDDEN, e -> stop.fire());
        run.setDisable(profile.readOnly());
        run.setOnAction(e -> {
            if (deer.client.app.readonly.ReadOnlyNotice.blocked("admin")) {
                return;
            }
            String text;
            try {
                text = script.get();
            } catch (IllegalArgumentException x) {
                dialog.append(I18n.t("backup.pump.fill"));
                return;
            }
            String title = I18n.t("backup.rman.run");
            if (Fx.confirm(title, deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n" + text
                    + losses)) {
                start(dialog, title, text);
            }
        });
    }

    private void start(AdminRunDialog dialog, String title, String script) {
        String chosen = folder.getText().strip();
        DatabasePlugin plugin;
        NetworkProfileStore.Resolved road;
        try {
            plugin = app.connectionFactory().plugin(profile);
            road = app.networkProfiles().resolve(profile);
        } catch (IOException | DatabaseException x) {
            Fx.error(title, x);
            return;
        }
        run.setDisable(true);
        Fx.on(BackupDialog.secrets(app, profile, plugin, road, () -> dialog.stage().isShowing()), needed -> {
            if (needed.isEmpty() || !dialog.stage().isShowing()) {
                needed.ifPresent(BackupDialog.Needed::close);
                run.setDisable(false);
                return;
            }
            var secret = needed.get();
            NativeToolRunner started = new NativeToolRunner();
            runner = started;
            stop.setDisable(false);
            dialog.holdInterruptible(true);
            var done = app.inBackground(() -> {
                Path exe = NativeCommand.locate("rman", chosen.isEmpty() ? null : Path.of(chosen))
                        .orElseThrow(() -> new IOException(I18n.t("tools.backup.notFound", "rman")));
                return new Launch(exe, app.connectionFactory().route(road.profile(), secret.route()));
            }).thenCompose(launch -> {
                try {
                    String password = new String(secret.password().chars());
                    String input = pump.rmanConnect(plugin.jdbcUrl(launch.route().effectiveProfile()),
                            profile.user(), secret.password().chars(), sysdba.isSelected()) + ";\n" + script
                            + "EXIT;\n";
                    return started.start(List.of(launch.exe().toString()), input, line -> {
                        // RMAN riecheggia ciò che legge: la password non deve comparire.
                        String safe = password.isEmpty() ? line : line.replace(password, "***");
                        Fx.later(() -> dialog.append(safe));
                    }).whenComplete((code, x) -> launch.route().close());
                } catch (DatabaseException | RuntimeException x) {
                    launch.route().close();
                    return java.util.concurrent.CompletableFuture.failedFuture(x);
                }
            }).whenComplete((code, x) -> secret.close());
            Fx.on(done, code -> {
                finish(dialog);
                dialog.append(I18n.t(code == 0 ? "backup.rman.ok" : "backup.rman.failed", code));
            }, x -> {
                finish(dialog);
                Fx.error(title, x);
            });
        }, x -> {
            run.setDisable(false);
            Fx.error(title, x);
        });
    }

    private record Launch(Path exe, deer.client.engine.NetworkRoute route) {}

    private void finish(AdminRunDialog dialog) {
        dialog.holdInterruptible(false);
        run.setDisable(false);
        stop.setDisable(true);
    }
}
