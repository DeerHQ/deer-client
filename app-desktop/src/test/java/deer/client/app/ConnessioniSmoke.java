package deer.client.app;

import deer.client.app.network.ChangePasswordDialog;
import deer.client.app.network.CommandConfirm;
import deer.client.app.network.ConnectionCommandsPane;
import deer.client.app.network.JumpHostsEditor;
import deer.client.app.network.NetworkProfilesDialog;
import deer.client.app.network.PasswordPresets;
import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionHooks;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.NetworkProfile;
import deer.client.db.DatabasePlugin;
import deer.client.engine.DatabaseSession;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javafx.animation.PauseTransition;
import javafx.scene.Scene;
import javafx.scene.control.Dialog;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputControl;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «connessioni2» di {@link UiSmoke}: apre ogni finestra nuova delle
 * connessioni e la usa sui dati di prova. Comandi prima e dopo la
 * connessione (approvati, eseguiti davvero con l'apertura e la chiusura
 * della connessione SQLite di prova), conferma di un comando, scheda dei
 * comandi con i modelli della password, jump host, profili di rete,
 * password scaduta, importazione da DBeaver, ricerca dei database locali,
 * scelta del driver, password principale.
 */
final class ConnessioniSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile sqlite;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private Path temp;

    ConnessioniSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile sqlite, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.sqlite = sqlite;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        try {
            temp = Files.createTempDirectory("deer-connessioni2");
        } catch (IOException e) {
            failures.add("cartella temporanea: " + e);
            end();
            return;
        }
        later(1.0, this::commands);
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> {
            try {
                r.run();
            } catch (RuntimeException ex) {
                ex.printStackTrace();
                throw ex;
            }
        });
        p.play();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private static void hide(Dialog<?> d) {
        Window w = d.getDialogPane().getScene().getWindow();
        if (w != null) {
            w.hide();
        }
    }

    private void shot(Window w, String name) {
        if (w instanceof Stage s) {
            UiSmoke.snapshot(s, base + "-" + name + ".png");
        }
    }

    /** I comandi prima e dopo: approvati, si eseguono all'apertura e alla chiusura della connessione vera. */
    private void commands() {
        String id = UUID.randomUUID().toString();
        Path before = temp.resolve("prima");
        Path after = temp.resolve("dopo");
        ConnectionHooks hooks = new ConnectionHooks(ConnectionCommand.of("touch '" + before + "'"),
                ConnectionCommand.of("touch '" + after + "'"), null);
        ConnectionProfile p = sqlite.withId(id).withName("Con comandi")
                .withOptions(sqlite.options().withHooks(hooks));
        List<CommandConfirm.Pending> pending = CommandConfirm.pending(app, p);
        System.out.println("SMOKE comandi da approvare=" + pending.size());
        check(pending.size() == 2, "i comandi nuovi non chiedono l'approvazione");
        Dialog<?> confirm = CommandConfirm.build(p.name(), pending.getFirst());
        confirm.show();
        later(0.5, () -> {
            TextArea text = (TextArea) confirm.getDialogPane().lookup("#cmd-confirm-text");
            check(text != null && text.getText().contains("touch"), "la conferma non mostra il comando");
            shot(confirm.getDialogPane().getScene().getWindow(), "conferma");
            hide(confirm);
            for (CommandConfirm.Pending c : pending) {
                app.commandApprovals().approve(c.kind(), p.id(), c.command());
            }
            app.saveApprovals();
            check(CommandConfirm.pending(app, p).isEmpty(), "l'approvazione non si ricorda");
            ConnectionProfile changed = p.withOptions(p.options().withHooks(new ConnectionHooks(
                    ConnectionCommand.of("touch '" + before + "' && true"), hooks.afterDisconnect(), null)));
            check(CommandConfirm.pending(app, changed).size() == 1, "un comando cambiato non si chiede di nuovo");
            CompletableFuture<DatabaseSession> f = app.sessions().connect(p);
            f.whenComplete((s, e) -> javafx.application.Platform.runLater(() -> {
                System.out.println("SMOKE apertura con comandi: errore=" + (e == null ? "" : Fx.message(e))
                        + " prima=" + Files.exists(before) + " dopo=" + Files.exists(after));
                check(e == null && Files.exists(before) && !Files.exists(after),
                        "il comando prima della connessione non è stato eseguito");
                app.sessions().disconnect(p.id());
                later(1.5, () -> {
                    System.out.println("SMOKE chiusura con comandi: dopo=" + Files.exists(after));
                    check(Files.exists(after), "il comando dopo la disconnessione non è stato eseguito");
                    commandsPane();
                });
            }));
        });
    }

    /** La scheda dei comandi: un modello del gestore di segreti riempie il comando della password. */
    private void commandsPane() {
        ConnectionCommandsPane pane = new ConnectionCommandsPane();
        Stage s = new Stage();
        s.initOwner(stage);
        s.setScene(new Scene(new javafx.scene.layout.StackPane(pane.node()), 640, 460));
        s.getScene().getStylesheets().setAll(stage.getScene().getStylesheets());
        pane.fill(ConnectionHooks.NONE);
        s.show();
        later(0.4, () -> {
            @SuppressWarnings("unchecked")
            var presets = (javafx.scene.control.ComboBox<PasswordPresets.Preset>) s.getScene().getRoot()
                    .lookup("#cmd-presets");
            presets.setValue(PasswordPresets.all().getFirst());
            String cmd = pane.hooks().credentialCommand().command();
            System.out.println("SMOKE modello password=«" + cmd + "» problema=" + pane.validate());
            check(cmd.startsWith("op read") && pane.validate() != null, "il modello della password non funziona");
            ((TextInputControl) s.getScene().getRoot().lookup("#cmd-password"))
                    .setText("op read \"op://Prove/negozio/password\"");
            check(pane.validate() == null && pane.passwordFromCommand(), "il comando completo non è accettato");
            UiSmoke.snapshot(s, base + "-comandi.png");
            s.close();
            jumpHosts();
        });
    }

    private void jumpHosts() {
        Dialog<deer.client.core.SshHop> d = JumpHostsEditor.build(null);
        d.show();
        later(0.4, () -> {
            check(d.getDialogPane().lookup("#jump-host") != null, "la finestra del jump host non si apre");
            shot(d.getDialogPane().getScene().getWindow(), "jump");
            hide(d);
            networkProfiles();
        });
    }

    /** Profili di rete: se ne crea uno, lo si salva, e una connessione lo usa. */
    private void networkProfiles() {
        NetworkProfilesDialog manager = new NetworkProfilesDialog(app);
        Dialog<?> d = manager.dialog();
        d.show();
        later(0.5, () -> {
            manager.newProfile();
            manager.nameField().setText("Ufficio");
            manager.fillSsh("bastione.example.invalid", "ada");
            boolean saved = manager.saveCurrent();
            NetworkProfile net = app.networkProfiles().all().stream().filter(n -> n.name().equals("Ufficio"))
                    .findFirst().orElse(null);
            System.out.println("SMOKE profilo di rete: salvato=" + saved + " ssh="
                    + (net == null ? "" : net.ssh().host()));
            check(saved && net != null && net.ssh().host().equals("bastione.example.invalid"),
                    "il profilo di rete non si salva");
            if (net != null) {
                try {
                    var r = app.networkProfiles().resolve(sqlite.withOptions(ConnectionOptions.DEFAULTS
                            .withNetworkProfile(net.id())));
                    check(r.profile().options().ssh().host().equals("bastione.example.invalid"),
                            "la connessione non prende la strada del profilo di rete");
                } catch (IOException e) {
                    failures.add("profilo di rete: " + e.getMessage());
                }
            }
            shot(d.getDialogPane().getScene().getWindow(), "reti");
            hide(d);
            expiredPassword();
        });
    }

    private void expiredPassword() {
        DatabasePlugin plugin = app.plugins().all().stream().filter(DatabasePlugin::canChangeExpiredPassword)
                .findFirst().orElse(null);
        System.out.println("SMOKE plugin che cambiano la password scaduta="
                + app.plugins().all().stream().filter(DatabasePlugin::canChangeExpiredPassword)
                        .map(DatabasePlugin::displayName).toList());
        if (plugin == null) {
            failures.add("nessun plugin sa cambiare una password scaduta");
            importDbeaver();
            return;
        }
        ConnectionProfile p = ConnectionProfile.create("Scaduta", plugin.id());
        p = new ConnectionProfile(p.id(), "Scaduta", plugin.id(), "db.example.invalid", 0, "x", "ada", "",
                java.util.Map.of(), p.environment(), "", false, true, false);
        Dialog<?> d = ChangePasswordDialog.build(plugin, p);
        d.show();
        later(0.4, () -> {
            String shown = ((TextArea) d.getDialogPane().lookup("#expired-sql")).getText();
            System.out.println("SMOKE password scaduta: «" + shown + "»");
            check(!shown.isBlank() && !shown.contains("ada-nuova"), "la finestra non mostra come si cambia");
            shot(d.getDialogPane().getScene().getWindow(), "scaduta");
            hide(d);
            importDbeaver();
        });
    }

    private void importDbeaver() {
        Path file = temp.resolve("data-sources.json");
        try {
            Files.writeString(file, """
                    {"folders":{},"connections":{"pg-1":{"provider":"postgresql","driver":"postgres-jdbc",
                    "name":"Vendite da DBeaver","configuration":{"host":"db.example.invalid","port":"5432",
                    "database":"vendite","user":"app","type":"dev"}}}}
                    """);
        } catch (IOException e) {
            failures.add("file DBeaver: " + e);
        }
        Stage s = deer.client.app.tools.ImportFromToolDialog.open(app, () -> { }, "dbeaver", file);
        later(2.0, () -> {
            TableView<?> table = (TableView<?>) s.getScene().getRoot().lookup(".table-view");
            int rows = table == null ? 0 : table.getItems().size();
            System.out.println("SMOKE importa da DBeaver: righe=" + rows);
            check(rows == 1, "l'importazione da DBeaver non mostra la connessione");
            UiSmoke.snapshot(s, base + "-importa.png");
            s.close();
            discovery();
        });
    }

    private void discovery() {
        try {
            Files.writeString(temp.resolve(".env"), "DATABASE_URL=postgres://app@127.0.0.1:5432/vendite\n");
            Files.createFile(temp.resolve("prove.sqlite"));
        } catch (IOException e) {
            failures.add("cartella da cercare: " + e);
        }
        Stage s = deer.client.app.tools.DiscoveryDialog.open(app, () -> { }, temp);
        later(3.0, () -> {
            TableView<?> table = (TableView<?>) s.getScene().getRoot().lookup(".table-view");
            int rows = table == null ? 0 : table.getItems().size();
            System.out.println("SMOKE trova database locali: proposte=" + rows);
            check(rows >= 2, "la ricerca dei database locali non trova il file e l'URL");
            UiSmoke.snapshot(s, base + "-scopri.png");
            s.close();
            driverChooser();
        });
    }

    private void driverChooser() {
        String url = "jdbc:postgresql://db.example.invalid/vendite";
        List<DatabasePlugin> candidates = app.plugins().candidatesForUrl(url);
        System.out.println("SMOKE driver per " + url + "="
                + candidates.stream().map(DatabasePlugin::displayName).toList());
        check(candidates.size() >= 2, "un URL con più driver possibili non offre la scelta");
        Dialog<?> d = deer.client.app.tools.DriverChooserDialog.build(url, candidates);
        d.show();
        later(0.4, () -> {
            shot(d.getDialogPane().getScene().getWindow(), "driver");
            hide(d);
            masterPassword();
        });
    }

    private void masterPassword() {
        Dialog<?> d = deer.client.app.tools.MasterPasswordDialog.unlockDialog(
                app.credentials().masterPassword().orElseThrow());
        d.show();
        Stage s = new Stage();
        s.initOwner(stage);
        s.setScene(new Scene(new javafx.scene.layout.StackPane(
                new deer.client.app.tools.SecurityPreferencesPage(app).node()), 640, 420));
        s.show();
        later(0.5, () -> {
            check(d.getDialogPane().lookup("#mp-unlock") != null, "la finestra della password principale non si apre");
            check(s.getScene().getRoot().lookup("#mp-state") != null, "la pagina Sicurezza non si apre");
            UiSmoke.snapshot(s, base + "-sicurezza.png");
            hide(d);
            s.close();
            end();
        });
    }

    private void end() {
        System.out.println("SMOKE connessioni2: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
