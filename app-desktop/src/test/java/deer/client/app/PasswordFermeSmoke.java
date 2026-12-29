package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.awaitOk;
import static deer.client.app.ProvaFile.awaitWindow;
import static deer.client.app.ProvaFile.fx;

import deer.client.ai.AiConfig;
import deer.client.ai.ProviderPreset;
import deer.client.app.ai.AiPreferencesPage;
import deer.client.app.ai.AiSettings;
import deer.client.app.ai.mcp.McpPreferencesPage;
import deer.client.app.ai.mcp.McpService;
import deer.client.app.network.RouteSecretsPrompt;
import deer.client.app.nosql.NoSqlWorkbench;
import deer.client.app.tools.BackupDialog;
import deer.client.app.tools.ControlliFermi;
import deer.client.app.transfer.LocalEngine;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.engine.DatabaseSession;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.scene.control.ButtonType;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Labeled;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * I passi di «finestre-ferme» per ciò che si cerca prima di aprire una
 * connessione: con l'archivio delle password fermo la finestra
 * risponde, l'apertura si annulla e le domande arrivano una alla volta.
 */
final class PasswordFermeSmoke {
    private final AppContext app;
    private final ProvaFile prova;
    private final String password = UUID.randomUUID().toString();
    private int port;

    PasswordFermeSmoke(AppContext app, ProvaFile prova) {
        this.app = app;
        this.prova = prova;
    }

    void steps() throws Exception {
        Path dir = Files.createTempDirectory("password-ferme");
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = free.getLocalPort();
        }
        // Il driver H2 è nell'applicazione, non tra le dipendenze delle prove.
        Object server = Class.forName("org.h2.tools.Server").getMethod("createTcpServer", String[].class).invoke(null,
                (Object) new String[] {"-tcpPort", String.valueOf(port), "-ifNotExists", "-baseDir", dir.toString()});
        server.getClass().getMethod("start").invoke(server);
        try {
            opened();
            cancelled();
            questions();
            tested();
            driver();
            noSql();
            backup(dir);
            saved();
            found();
            networkSecrets();
            assistantKey();
            refusedKey();
            agentToken();
        } finally {
            ArchivioFermo.sblocca();
            server.getClass().getMethod("stop").invoke(server);
        }
    }

    /** Una connessione al server H2 della prova, con la password salvata. */
    private ConnectionProfile protectedProfile(String name) throws Exception {
        ConnectionProfile p = new ConnectionProfile(UUID.randomUUID().toString(), name, "h2", "", 0, "", "ada",
                "jdbc:h2:tcp://127.0.0.1:" + port + "/protetto", Map.of(), Environment.DEV, "", false, true, true);
        try (Secret secret = Secret.of(password)) {
            app.platform().credentials().store(p.credentialKey(), secret);
        }
        return p;
    }

    /** Mentre l'archivio è fermo la connessione si sta aprendo, e chiederla di nuovo non la apre due volte. */
    private void opened() throws Exception {
        ConnectionProfile p = protectedProfile("Con la password salvata");
        SessionManager sessions = app.sessions();
        List<CompletableFuture<DatabaseSession>> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        ArchivioFermo.ferma();
        prova.responsive("connessione: password salvata", () -> asked.add(sessions.connect(p)), ArchivioFermo::sblocca,
                () -> {
                    prova.check(fx(() -> sessions.isConnecting(p.id())), "non si vede che la connessione si apre");
                    prova.check(fx(() -> sessions.connect(p)) == asked.getFirst(),
                            "chiesta due volte, la connessione si apre due volte");
                    prova.check(!asked.getFirst().isDone(), "la connessione non ha aspettato la password");
                });
        ArchivioFermo.sblocca();
        asked.getFirst().get(30, TimeUnit.SECONDS);
        prova.check(fx(() -> sessions.isOpen(p.id())), "con la password salvata la connessione non si apre");
        fx(() -> sessions.disconnect(p.id()));
    }

    /** Annullata mentre l'archivio è fermo, finisce subito; quando risponde non chiede più la password. */
    private void cancelled() throws Exception {
        ConnectionProfile p = unsaved("Annullata");
        List<CompletableFuture<DatabaseSession>> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        ArchivioFermo.ferma();
        prova.responsive("connessione: annullata", () -> asked.add(app.sessions().connect(p)), ArchivioFermo::sblocca,
                () -> {
                    prova.check(fx(() -> app.sessions().cancelConnect(p.id())), "l'apertura non si annulla");
                    prova.check(asked.getFirst().isDone(), "annullata, aspetta ancora l'archivio");
                    prova.check(fx(() -> !app.sessions().isConnecting(p.id())), "annullata, si sta ancora aprendo");
                });
        ArchivioFermo.sblocca();
        prova.check(SessionManager.cancelled(asked.getFirst().handle((s, e) -> e).get()), "non risulta annullata");
        ProvaFile.sleep(0.5);
        app.questions().ask(() -> null).get(30, TimeUnit.SECONDS);
        prova.check(fx(() -> prompts().isEmpty()), "annullata, chiede ancora la password");
    }

    /** Due connessioni aperte insieme chiedono la password una alla volta. */
    private void questions() throws Exception {
        ConnectionProfile first = unsaved("Prima");
        ConnectionProfile second = unsaved("Seconda");
        List<CompletableFuture<DatabaseSession>> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        prova.responsive("connessione: due domande", () -> {
            asked.add(app.sessions().connect(first));
            asked.add(app.sessions().connect(second));
        });
        for (int i = 0; i < 2; i++) {
            Stage prompt = awaitWindow(I18n.t("password.title"));
            ProvaFile.sleep(0.3);
            prova.check(fx(() -> prompts().size() == 1), "due domande insieme: " + fx(() -> prompts().size()));
            press(prompt, ButtonType.CANCEL);
            prova.check(await(() -> fx(() -> !prompt.isShowing())), "la domanda non si chiude");
        }
        for (CompletableFuture<DatabaseSession> f : asked) {
            prova.check(SessionManager.cancelled(f.handle((s, e) -> e).get(30, TimeUnit.SECONDS)),
                    "senza password l'apertura non finisce annullata");
        }
    }

    /** «Prova la connessione» con la password salvata. */
    private void tested() throws Exception {
        ConnectionProfile p = protectedProfile("Da provare");
        Platform.runLater(() -> ConnectionDialog.show(app, p));
        Stage window = awaitWindow(I18n.t("conn.title"));
        Button test = fx(() -> ProvaFile.button(window, Button.class, I18n.t("conn.test")));
        ArchivioFermo.ferma();
        prova.responsive("connessione: prova", test::fire, ArchivioFermo::sblocca,
                () -> prova.check(fx(() -> says(window, I18n.t("conn.testing"))), "non si vede che la prova è in corso"));
        ArchivioFermo.sblocca();
        prova.check(await(() -> fx(() -> says(window, "✓ "))), "la prova della connessione non riesce");
        press(window, ButtonType.CANCEL);
    }

    /** Il driver che manca si cerca sul disco in background; poi si chiede se scaricarlo. */
    private void driver() throws Exception {
        if (LocalEngine.unavailable(app).isPresent()) {
            return;
        }
        List<LocalEngine.Engine> ready = new java.util.concurrent.CopyOnWriteArrayList<>();
        prova.responsive("driver: motore locale", () -> LocalEngine.whenReady(app, ready::add));
        Stage consent = awaitWindow(I18n.t("driver.title", PluginNames.of(LocalEngine.find(app).orElseThrow()
                .plugin())));
        press(consent, ButtonType.CANCEL);
        prova.check(await(() -> fx(() -> !consent.isShowing())) && ready.isEmpty(),
                "senza il consenso il motore locale risulta pronto");
    }

    /** Una connessione non SQL: qui non c'è un server, e finito di aspettare lo dice. */
    private void noSql() throws Exception {
        ConnectionProfile p = new ConnectionProfile(UUID.randomUUID().toString(), "Chiavi", "redis", "127.0.0.1", 1,
                "0", "", "", Map.of(), Environment.DEV, "", false, true, true);
        NoSqlWorkbench workbench = MainWindow.windows().getFirst().noSqlWorkbench();
        ArchivioFermo.ferma();
        prova.responsive("connessione non SQL: password", () -> workbench.open(p), ArchivioFermo::sblocca,
                () -> prova.check(fx(() -> workbench.opening(p.id())), "non si vede che la connessione si apre"));
        ArchivioFermo.sblocca();
        Stage error = awaitWindow(I18n.t("connect.failed", p.name()));
        press(error, ButtonType.OK);
        prova.check(await(() -> fx(() -> !workbench.opening(p.id()))), "fallita, risulta ancora in apertura");
    }

    /** Il backup aspetta la password in background, poi lancia lo strumento. */
    private void backup(Path dir) throws Exception {
        if (!dir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return;
        }
        Path tool = dir.resolve("pg_dump");
        // Come quello vero scrive il file chiesto: una copia vuota non vale.
        Files.writeString(tool, """
                #!/bin/sh
                for a in "$@"; do case "$a" in --file=*) f="${a#--file=}";; esac; done
                echo "copia finta" > "$f"
                echo copia finta
                """);
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwxr-xr-x"));
        ConnectionProfile p = new ConnectionProfile(UUID.randomUUID().toString(), "Da salvare", "postgresql",
                "127.0.0.1", 1, "negozio", "ada", "", Map.of(), Environment.DEV, "", false, true, true);
        fx(() -> {
            BackupDialog.show(app, p, false);
            return null;
        });
        Stage window = awaitWindow(I18n.t("tools.backup.title", p.name()));
        Button run = fx(() -> ProvaFile.button(window, Button.class, I18n.t("tools.backup.run")));
        prova.check(await(() -> fx(() -> !run.isDisabled())), "il backup non si può avviare");
        fx(() -> {
            List<TextField> fields = ProvaFile.nodes(window.getScene().getRoot()).filter(TextField.class::isInstance)
                    .map(TextField.class::cast).toList();
            fields.get(0).setText(dir.toString());
            fields.get(1).setText(dir.resolve("copia.dump").toString());
            return null;
        });
        ArchivioFermo.ferma();
        prova.responsive("backup: password salvata", run::fire, ArchivioFermo::sblocca);
        ArchivioFermo.sblocca();
        // Per questa connessione l'archivio non ha una password: la si chiede.
        Stage prompt = awaitWindow(I18n.t("password.title"));
        press(prompt, ButtonType.OK);
        prova.check(await(() -> fx(() -> says(window, I18n.t("tools.backup.ok", dir.resolve("copia.dump"))))),
                "il backup non finisce");
        prova.check(fx(() -> ProvaFile.nodes(window.getScene().getRoot()).anyMatch(n -> n instanceof TextArea t
                && t.getText().contains("copia finta"))), "l'uscita dello strumento non si vede");
        interruptedBackup(tool, window, run);
    }

    /** Il file scritto a mano c'è già: senza un sì non si tocca, e la password non si chiede nemmeno. */
    private void replaceAsked(Path copy, Button run) throws Exception {
        String question = I18n.t("tools.backup.replace", copy);
        // Se la domanda si apre già nel fire, la prova deve poter rispondere prima che il pulsante ritorni.
        Platform.runLater(run::fire);
        press(awaitDialog(question), ButtonType.CANCEL);
        prova.check(await(() -> fx(() -> !run.isDisabled())), "dopo il no il backup non si può riavviare");
        prova.check(ProvaFile.window(I18n.t("password.title")) == null, "dopo il no il backup va avanti");
        prova.check(Files.readString(copy).equals("copia buona"), "dopo il no il file è cambiato");
    }

    /** La domanda con quel testo: il titolo è lo stesso della finestra del backup. */
    private Stage awaitDialog(String text) throws Exception {
        java.util.concurrent.atomic.AtomicReference<Stage> found = new java.util.concurrent.atomic.AtomicReference<>();
        prova.check(await(() -> fx(() -> {
            javafx.stage.Window.getWindows().stream().filter(w -> w instanceof Stage s && s.isShowing()
                    && s.getScene().getRoot() instanceof DialogPane d && text.equals(d.getContentText()))
                    .map(Stage.class::cast).findFirst().ifPresent(found::set);
            return found.get() != null;
        })), "manca la domanda: " + text);
        return found.get();
    }

    /** Con lo strumento a metà, «Annulla» e la chiusura della finestra lasciano la copia di prima. */
    private void interruptedBackup(Path tool, Stage window, Button run) throws Exception {
        Path copy = Files.writeString(tool.resolveSibling("copia.dump"), "copia buona");
        Path part = copy.resolveSibling("copia.dump.part");
        Files.writeString(tool, """
                #!/bin/sh
                for a in "$@"; do case "$a" in --file=*) f="${a#--file=}";; esac; done
                echo "a metà" > "$f"
                while :; do echo ancora; sleep 0.05; done
                """);
        Button cancel = fx(() -> ProvaFile.button(window, Button.class, I18n.t("export.cancel")));
        replaceAsked(copy, run);
        for (boolean close : new boolean[] {false, true}) {
            Platform.runLater(run::fire);
            press(awaitDialog(I18n.t("tools.backup.replace", copy)), ButtonType.OK);
            press(awaitWindow(I18n.t("password.title")), ButtonType.OK);
            prova.check(await(() -> Files.exists(part) && Files.size(part) > 0), "lo strumento non scrive a parte");
            prova.check(Files.readString(copy).equals("copia buona"), "la copia cambia mentre lo strumento scrive");
            fx(() -> {
                if (close) {
                    window.close();
                } else {
                    cancel.fire();
                }
                return null;
            });
            String said = I18n.t("tools.backup.cancelled") + " " + I18n.t("tools.backup.left.previous", copy);
            prova.check(await(() -> fx(() -> says(window, said))), "annullato, la finestra non dice che cosa resta");
            prova.check(Files.readString(copy).equals("copia buona") && !Files.exists(part),
                    "annullato, sul disco resta altro: chiusura=" + close);
        }
    }

    /**
     * Una connessione salvata e poi eliminata con l'archivio fermo: la password
     * vale subito, e nell'archivio arriva, o se ne va, quando risponde.
     */
    private void saved() throws Exception {
        ConnectionProfile p = unsaved("Salvata adesso");
        MainWindow window = MainWindow.windows().getFirst();
        ArchivioFermo.ferma();
        prova.responsive("connessione: salvataggio", () -> {
            try (Secret secret = Secret.of(password)) {
                app.saveConnection(p, secret, true);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, ArchivioFermo::sblocca, () -> {
            CompletableFuture<DatabaseSession> open = fx(() -> app.sessions().connect(p));
            open.get(30, TimeUnit.SECONDS);
            prova.check(fx(() -> app.sessions().disconnect(p.id())), "la connessione non si chiude");
            prova.check(app.writes().unfinished(Object.class).stream().map(app::writeName)
                    .anyMatch(app.credentials().store().displayName()::equals),
                    "alla chiusura non si aspetta l'archivio: " + app.writes().unfinished(Object.class));
        });
        ArchivioFermo.sblocca();
        settled();
        prova.check(password.equals(stored(p.credentialKey())), "la password non arriva nell'archivio");

        ArchivioFermo.ferma();
        prova.responsive("connessione: eliminazione con la password", () -> {
            Platform.runLater(() -> press(ProvaFile.window(I18n.t("conn.deleteTitle")), ButtonType.OK));
            window.deleteConnection(p);
        }, ArchivioFermo::sblocca, () -> prova.check(!app.credentials().hasSecret(p.credentialKey()),
                "eliminata, la password c'è ancora"));
        ArchivioFermo.sblocca();
        settled();
        prova.check(stored(p.credentialKey()) == null, "la password resta nell'archivio");
    }

    /** Il segreto di un profilo di rete tolto dalla sua finestra. */
    private void networkSecrets() throws Exception {
        String key = "prova:segreto";
        ArchivioFermo.ferma();
        prova.responsive("profilo di rete: segreto", () -> {
            try (Secret secret = Secret.of("segreto")) {
                RouteSecretsPrompt.store(app, key, secret, true, "net.saveFailed");
            }
        }, ArchivioFermo::sblocca);
        ArchivioFermo.sblocca();
        settled();
        prova.check("segreto".equals(stored(key)), "il segreto non arriva nell'archivio");
        fx(() -> {
            try (Secret none = Secret.of("")) {
                RouteSecretsPrompt.store(app, key, none, true, "net.saveFailed");
            }
            return null;
        });
        settled();
        prova.check(stored(key) == null, "il segreto vuoto resta nell'archivio");
    }

    private void assistantKey() throws Exception {
        String key = AiConfig.credentialKey(ProviderPreset.OPENAI);
        ArchivioFermo.ferma();
        prova.responsive("assistente: chiave", () -> {
            try (Secret secret = Secret.of("chiave di prova")) {
                AiSettings.setKey(app, ProviderPreset.OPENAI, secret);
            }
        }, ArchivioFermo::sblocca, () -> prova.check(AiSettings.hasStoredKey(app, ProviderPreset.OPENAI),
                "la chiave non vale subito"));
        ArchivioFermo.sblocca();
        settled();
        prova.check("chiave di prova".equals(stored(key)), "la chiave non arriva nell'archivio");
        fx(() -> {
            AiSettings.clearKey(app, ProviderPreset.OPENAI);
            return null;
        });
        settled();
        prova.check(stored(key) == null, "la chiave cancellata resta nell'archivio");
    }

    /** Le password trovate in un file si salvano senza fermare la finestra, e si contano solo quelle salvate. */
    private void found() throws Exception {
        ConnectionProfile p = unsaved("Trovata in un file");
        List<CompletableFuture<Integer>> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        ArchivioFermo.ferma();
        prova.responsive("connessioni: password di un file", () -> {
            try (Secret secret = Secret.of(password)) {
                asked.add(ControlliFermi.found(app, p, secret));
            }
        }, ArchivioFermo::sblocca, () -> prova.check(!asked.getFirst().isDone(), "contata prima di essere salvata"));
        ArchivioFermo.sblocca();
        prova.check(asked.getFirst().get(30, TimeUnit.SECONDS) == 1, "la password salvata non si conta");
        prova.check(password.equals(stored(p.credentialKey())), "la password del file non arriva nell'archivio");

        ArchivioFermo.rifiuta(true);
        CompletableFuture<Integer> refused = fx(() -> {
            try (Secret secret = Secret.of("un'altra")) {
                return ControlliFermi.found(app, p, secret);
            }
        });
        prova.check(refused.get(30, TimeUnit.SECONDS) == 0, "la password rifiutata si conta");
        closeError("found.passwords.title");
        ArchivioFermo.rifiuta(false);
        fx(() -> app.saveCredentials(app.credentials().forgetting(p))).get(30, TimeUnit.SECONDS);
    }

    /** Se l'archivio rifiuta la chiave, o non la toglie, la pagina delle preferenze non dice il contrario. */
    private void refusedKey() throws Exception {
        AiPreferencesPage page = fx(() -> new AiPreferencesPage(app));
        List<Node> nodes = fx(() -> ProvaFile.nodes(((ScrollPane) page.node()).getContent()).toList());
        fx(() -> {
            nodes.stream().filter(ComboBox.class::isInstance).map(n -> (ComboBox<?>) n)
                    .filter(c -> c.getItems().contains(Optional.of(ProviderPreset.OPENAI))).findFirst().orElseThrow()
                    .getSelectionModel().select(1 + ProviderPreset.OPENAI.ordinal());
            return null;
        });
        String missing = I18n.t("ai.prefs.keyMissing");
        String saved = I18n.t("ai.prefs.keyStored", CredentialStoreNames.of(app.credentials().store()));
        prova.check(shows(nodes, missing), "all'inizio la pagina non dice che la chiave manca");

        ArchivioFermo.rifiuta(true);
        typeKey(nodes);
        awaitOk(I18n.t("ai.prefs.title"));
        prova.check(shows(nodes, missing), "rifiutata, la chiave risulta salvata");
        closeError("ai.prefs.title");

        ArchivioFermo.rifiuta(false);
        typeKey(nodes);
        settled();
        prova.check(shows(nodes, saved), "la chiave salvata non risulta");

        ArchivioFermo.rifiuta(true);
        press(nodes, "ai.prefs.clearKey");
        awaitOk(I18n.t("ai.prefs.title"));
        prova.check(shows(nodes, saved), "la chiave rimasta nell'archivio risulta cancellata");
        closeError("ai.prefs.title");

        ArchivioFermo.rifiuta(false);
        press(nodes, "ai.prefs.clearKey");
        settled();
        prova.check(shows(nodes, missing), "la chiave cancellata risulta ancora");
    }

    private static void typeKey(List<Node> nodes) throws Exception {
        fx(() -> {
            nodes.stream().filter(PasswordField.class::isInstance).map(PasswordField.class::cast).findFirst()
                    .orElseThrow().setText("chiave di prova");
            return null;
        });
        press(nodes, "ai.prefs.saveKey");
    }

    private static void press(List<Node> nodes, String text) {
        // Dopo, non adesso: l'errore che ne segue ferma chi lo mostra finché non lo si chiude.
        Platform.runLater(nodes.stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> I18n.t(text).equals(b.getText())).findFirst().orElseThrow()::fire);
    }

    /** Vero quando una scritta della pagina è quella. */
    private static boolean shows(List<Node> nodes, String text) throws Exception {
        return await(() -> fx(() -> nodes.stream().anyMatch(n -> n instanceof Label l && text.equals(l.getText()))));
    }

    private void closeError(String title) throws Exception {
        Stage error = awaitWindow(I18n.t(title));
        press(error, ButtonType.OK);
        prova.check(await(() -> fx(() -> !error.isShowing())), "l'errore non si chiude");
    }

    /** Il token per gli agenti si crea e si copia senza fermare la finestra. */
    private void agentToken() throws Exception {
        McpPreferencesPage page = fx(() -> new McpPreferencesPage(app));
        Button copy = fx(() -> ProvaFile.nodes(((ScrollPane) page.node()).getContent())
                .filter(n -> n instanceof Button b && I18n.t("mcp.prefs.copyToken").equals(b.getText()))
                .map(Button.class::cast).findFirst().orElseThrow());
        ArchivioFermo.ferma();
        prova.responsive("agenti: token", copy::fire, ArchivioFermo::sblocca);
        ArchivioFermo.sblocca();
        prova.check(await(() -> {
            String token = stored(McpService.TOKEN_KEY);
            return token != null && fx(() -> token.equals(Clipboard.getSystemClipboard().getString()));
        }), "il token non arriva negli appunti");
        fx(() -> {
            Clipboard.getSystemClipboard().clear();
            return null;
        });
    }

    /** Ciò che c'è nell'archivio, non ciò che il servizio delle password sa già; {@code null} se manca. */
    private String stored(String key) throws Exception {
        try (Secret s = app.credentials().store().read(key).orElse(null)) {
            return s == null ? null : s.reveal();
        }
    }

    private void settled() throws Exception {
        prova.check(app.writes().drain(Duration.ofSeconds(30)), "le scritture non finiscono");
        fx(() -> null);
    }

    /** Una connessione al server della prova senza password salvata. */
    private ConnectionProfile unsaved(String name) {
        return new ConnectionProfile(UUID.randomUUID().toString(), name, "h2", "", 0, "", "ada",
                "jdbc:h2:tcp://127.0.0.1:" + port + "/protetto", Map.of(), Environment.DEV, "", false, true, true);
    }

    private static List<Window> prompts() {
        return Window.getWindows().stream().filter(w -> w instanceof Stage s
                && I18n.t("password.title").equals(s.getTitle())).toList();
    }

    private static boolean says(Stage window, String text) {
        return ProvaFile.nodes(window.getScene().getRoot()).anyMatch(n -> n instanceof Labeled l && l.getText() != null
                && l.getText().startsWith(text)
                || n instanceof javafx.scene.control.TextArea a && a.getText().startsWith(text));
    }

    private static void press(Stage dialog, ButtonType type) {
        Platform.runLater(() -> ((Button) ((DialogPane) dialog.getScene().getRoot()).lookupButton(type)).fire());
    }
}
