package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.fx;
import static deer.client.app.ProvaFile.pipe;

import deer.client.app.network.NetworkProfilesDialog;
import deer.client.app.privacy.Masking;
import deer.client.app.privacy.MaskingDialog;
import deer.client.app.save.FileFermo;
import deer.client.app.tools.BackupDialog;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.NetworkProfile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.TextField;
import javafx.stage.Stage;

/**
 * I passi di «finestre-ferme» per le connessioni e ciò che le riguarda: esportarle, importarle, eliminarne
 * una, cambiare un profilo di rete o i dati sensibili e preparare un backup con il file fermo non ferma la
 * finestra.
 */
final class ConnessioniFermeSmoke {
    private final AppContext app;
    private final ProvaFile prova;

    ConnessioniFermeSmoke(AppContext app, ProvaFile prova) {
        this.app = app;
        this.prova = prova;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("connessioni-ferme");
        ConnectionProfile p = ConnectionProfile.create("Esportata", "sqlite");
        app.connections().save(p);
        try {
            Path file = dir.resolve("connessioni.json");
            exported(file, p);
            String text = Files.readString(file);
            app.connections().delete(p.id());
            imported(pipe(dir.resolve("ferme.json")), text);
            deleted();
            networks();
            masked(p);
            backup();
        } finally {
            for (ConnectionProfile left : named()) {
                app.connections().delete(left.id());
            }
            fx(() -> {
                MainWindow.windows().getFirst().connectionsChangedForTest();
                return null;
            });
        }
    }

    private void exported(Path file, ConnectionProfile p) throws Exception {
        String title = I18n.t("menu.exportConnections");
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("connessioni: esportazione", () -> MainWindow.exportConnections(app, file));
            prova.check(!Files.exists(file), "l'esportazione non ha aspettato il turno del file");
            fermo.sblocca();
            press(awaitOk(title));
        }
        prova.check(Files.readString(file).contains(p.id()), "la connessione non è nel file esportato");
    }

    private void imported(Path file, String text) throws Exception {
        prova.stuck(file, text, "connessioni: importazione", () -> MainWindow.importConnections(app, file));
        press(awaitOk(I18n.t("conn.import.title")));
        prova.check(!named().isEmpty(), "la connessione importata non c'è");
        prova.check(await(() -> app.connections().read().containsAll(named())),
                "la connessione importata non arriva nel file");
    }

    private void deleted() throws Exception {
        ConnectionProfile p = named().getFirst();
        MainWindow window = MainWindow.windows().getFirst();
        try (FileFermo fermo = new FileFermo(app.writes(), app.connections().file())) {
            prova.responsive("connessioni: eliminazione", () -> {
                Platform.runLater(() -> ((Button) ((DialogPane) ProvaFile.window(I18n.t("conn.deleteTitle"))
                        .getScene().getRoot()).lookupButton(ButtonType.OK)).fire());
                window.deleteConnection(p);
            });
            prova.check(app.connections().byId(p.id()).isEmpty(), "eliminata, ma c'è ancora");
            prova.check(app.connections().read().contains(p), "il file delle connessioni non era fermo");
            fermo.sblocca();
            prova.check(await(() -> !app.connections().read().contains(p)), "eliminata, ma nel file c'è ancora");
        }
    }

    /** Un profilo di rete nuovo, cambiato e tolto dalla memoria mentre il suo file è fermo. */
    private void networks() throws Exception {
        NetworkProfilesDialog window = fx(() -> {
            NetworkProfilesDialog d = new NetworkProfilesDialog(app);
            d.dialog();
            return d;
        });
        try (FileFermo fermo = new FileFermo(app.writes(), app.networkProfiles().file())) {
            prova.responsive("profili di rete: nuovo", window::newProfile);
            prova.responsive("profili di rete: modifica", () -> {
                window.nameField().setText("Ufficio fermo");
                window.saveCurrent();
            });
            prova.check(network(app.networkProfiles()).isPresent(), "il profilo di rete salvato non vale subito");
            prova.check(!Files.exists(app.networkProfiles().file()), "il file dei profili di rete non era fermo");
            fermo.sblocca();
        }
        prova.check(app.writes().drain(Duration.ofSeconds(30)), "il profilo di rete non si scrive");
        NetworkProfileStore read = new NetworkProfileStore(app.networkProfiles().file().getParent());
        read.load();
        prova.check(network(read).isPresent(), "il profilo di rete non arriva nel file");
        app.networkProfiles().drop(network(read).orElseThrow().id());
        app.networkProfiles().save();
    }

    private static Optional<NetworkProfile> network(NetworkProfileStore store) {
        return store.all().stream().filter(n -> n.name().equals("Ufficio fermo")).findFirst();
    }

    /** I dati sensibili segnati in una finestra valgono subito, anche se il loro file è fermo. */
    private void masked(ConnectionProfile p) throws Exception {
        Path file = app.platform().directories().data().resolve("masking.json");
        try (FileFermo fermo = new FileFermo(app.writes(), file)) {
            prova.responsive("dati sensibili: salvataggio", () -> {
                Platform.runLater(() -> {
                    DialogPane pane = (DialogPane) ProvaFile.window(I18n.t("masking.title")).getScene().getRoot();
                    ProvaFile.nodes(pane).filter(n -> n instanceof Button b
                            && I18n.t("masking.addCommon").equals(b.getText())).map(Button.class::cast)
                            .findFirst().orElseThrow().fire();
                    ((Button) pane.lookupButton(ButtonType.OK)).fire();
                });
                MaskingDialog.show(app, p);
            });
            prova.check(Masking.patterns(p.id()).contains("*iban*"), "i dati sensibili segnati non valgono subito");
            prova.check(!Files.exists(file) || !Files.readString(file).contains(p.id()),
                    "il file dei dati sensibili non era fermo");
            fermo.sblocca();
        }
        prova.check(app.writes().drain(Duration.ofSeconds(30)) && Files.readString(file).contains(p.id()),
                "i dati sensibili segnati non arrivano nel file");
        Masking.setPatterns(p.id(), List.of());
    }

    /** La cartella degli strumenti dell'ultima volta arriva dopo la finestra del backup. */
    private void backup() throws Exception {
        ConnectionProfile p = ConnectionProfile.create("Da copiare", "postgresql");
        Path file = app.platform().directories().config().resolve("native-tools.json");
        prova.stuck(pipe(file), "{\"folder\":\"/strumenti\"}", "backup: apertura",
                () -> BackupDialog.show(app, p, false));
        Stage window = ProvaFile.awaitWindow(I18n.t("tools.backup.title", p.name()));
        prova.check(await(() -> fx(() -> ProvaFile.nodes(window.getScene().getRoot())
                .anyMatch(n -> n instanceof TextField f && "/strumenti".equals(f.getText())))),
                "la cartella degli strumenti non compare");
        fx(() -> {
            window.close();
            return null;
        });
        ProvaFile.removePipe(file);
    }

    private List<ConnectionProfile> named() {
        return app.connections().all().stream().filter(c -> c.name().equals("Esportata")).toList();
    }

    private static void press(Button ok) {
        Platform.runLater(ok::fire);
    }
}
