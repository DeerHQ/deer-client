package deer.client.app;

import deer.client.app.network.CommandConfirm;
import deer.client.app.network.RouteSecretsPrompt;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.connections.CredentialKeys;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.IsolationLevel;
import deer.client.core.ProxySettings;
import deer.client.core.SshSettings;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.engine.PluginRegistry;
import deer.client.engine.RouteSecrets;
import java.io.File;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/** Crea o modifica un profilo di connessione, con la prova della connessione. */
final class ConnectionDialog {

    /** Il profilo e la password scritta, vuota se l'utente non l'ha toccata. */
    record Result(ConnectionProfile profile, Secret password, boolean passwordChanged) {}

    private final AppContext app;
    private final ConnectionProfile original;
    private final ComboBox<DatabasePlugin> driver = new ComboBox<>();
    /**
     * Vero se il driver di una connessione salvata non c'è, per esempio con il suo plugin disattivato: resta
     * il suo finché non se ne sceglie un altro.
     */
    private final boolean driverMissing;
    private final Label driverMissingNote = new Label();
    private final TextField name = new TextField();
    private final TextField folder = new TextField();
    private final ComboBox<Environment> environment = new ComboBox<>(
            FXCollections.observableArrayList(Environment.values()));
    private final TextField host = new TextField();
    private final Spinner<Integer> port = new Spinner<>(0, 65_535, 0);
    private final TextField database = new TextField();
    private final Button browse = Icons.only(new Button(), Icon.FOLDER, I18n.t("conn.browse"));
    private final CheckBox oracleSid = new CheckBox(I18n.t("conn.oracleSid"));
    private final Label oracleEditionLabel = new Label(I18n.t("conn.oracleEdition"));
    private final TextField oracleEdition = new TextField();
    private final Button ldapButton = new Button(I18n.t("conn.fromLdap"));
    private final Button walletButton = new Button(I18n.t("conn.fromWallet"));
    private final CheckBox adminActions = new CheckBox(I18n.t("conn.adminActions"));
    private final CheckBox systemAccess = new CheckBox(I18n.t("conn.systemAccess"));
    /** Il ruolo amministrativo di Oracle: vuoto, «sysdba» o «sysoper». */
    private final javafx.scene.control.ComboBox<String> oracleRole = new javafx.scene.control.ComboBox<>(
            javafx.collections.FXCollections.observableArrayList("", "sysdba", "sysoper", "sysasm"));
    private final Label oracleRoleLabel = new Label(I18n.t("conn.oracleRole"));
    private final TextField user = new TextField();
    private SignInPane signIn;
    /** La password del wallet scelto, fino al salvataggio. */
    private String walletPassword;
    private final PasswordField password = new PasswordField();
    private final CheckBox savePassword = new CheckBox(I18n.t("conn.savePassword"));
    private final CheckBox readOnly = new CheckBox(I18n.t("conn.readOnly"));
    private final CheckBox autoCommit = new CheckBox("Auto-commit");
    private final TextField customUrl = new TextField();
    private boolean choosingUrlDriver;
    private final TextArea properties = new TextArea();
    private final Label databaseLabel = new Label();
    private final Label hostLabel = new Label(I18n.t("conn.host"));
    /** L'esito di «Prova la connessione»: su una riga sua, a capo, e si può copiare. */
    private final TextArea testResult = new TextArea();
    /** La porta predefinita dell'ultimo motore scelto: finché il campo ha questa, segue il motore. */
    private int defaultPortShown;
    private boolean passwordTouched;
    // Scheda SSH
    private final CheckBox sshEnabled = new CheckBox(I18n.t("conn.ssh.enabled"));
    private final TextField sshHost = new TextField();
    private final Spinner<Integer> sshPort = new Spinner<>(0, 65_535, 22);
    private final TextField sshUser = new TextField();
    private final ComboBox<SshSettings.SshAuth> sshAuth = new ComboBox<>(
            FXCollections.observableArrayList(SshSettings.SshAuth.values()));
    private final TextField sshKey = new TextField();
    private final PasswordField sshSecret = new PasswordField();
    private final Label sshSecretLabel = new Label();
    private final CheckBox sshSave = new CheckBox(I18n.t("conn.ssh.save"));
    private boolean sshSecretTouched;
    // Scheda proxy
    private final CheckBox proxyEnabled = new CheckBox(I18n.t("conn.proxy.enabled"));
    private final TextField proxyHost = new TextField();
    private final Spinner<Integer> proxyPort = new Spinner<>(0, 65_535, 1080);
    // Scheda SSL
    private final ComboBox<SslMode> sslMode = new ComboBox<>(FXCollections.observableArrayList(SslMode.values()));
    private final TextField sslCa = new TextField();
    private final TextField sslCert = new TextField();
    private final TextField sslKey = new TextField();
    // Scheda avvio
    private final TextArea bootstrap = new TextArea();
    private final TextField defaultCatalog = new TextField();
    private final TextField defaultSchema = new TextField();
    private final Spinner<Integer> keepAlive = new Spinner<>(0, 86_400, 0);
    private final CheckBox autoReconnect = new CheckBox(I18n.t("conn.startup.reconnect"));
    private final ComboBox<IsolationLevel> isolation = new ComboBox<>(
            FXCollections.observableArrayList(IsolationLevel.values()));
    private final CheckBox smartCommit = new CheckBox(I18n.t("conn.startup.smart"));
    private final Spinner<Integer> connectTimeout = new Spinner<>(0,
            ConnectionOptions.MAX_CONNECT_TIMEOUT_SECONDS, 0);
    private final Spinner<Integer> statementTimeout = new Spinner<>(ConnectionOptions.NO_STATEMENT_TIMEOUT,
            ConnectionOptions.MAX_STATEMENT_TIMEOUT_SECONDS, 0, 30);
    private final ComboBox<ConnectionOptions.EditorConnection> editorConnection = new ComboBox<>(
            FXCollections.observableArrayList(ConnectionOptions.EditorConnection.values()));
    // Comandi, jump host, proxy con password e profilo di rete (pacchetto network)
    private final deer.client.app.network.ConnectionCommandsPane commands =
            new deer.client.app.network.ConnectionCommandsPane();
    private final deer.client.app.network.JumpHostsEditor jumpHosts = new deer.client.app.network.JumpHostsEditor();
    private final deer.client.app.network.ProxyFields proxyAuth = new deer.client.app.network.ProxyFields();
    private final ComboBox<deer.client.core.NetworkProfile> networkProfile = new ComboBox<>();
    // Scheda driver
    private final javafx.scene.control.ListView<String> driverJars = new javafx.scene.control.ListView<>();
    private final TextField driverClass = new TextField();

    private ConnectionDialog(AppContext app, ConnectionProfile original) {
        this.app = app;
        this.original = original;
        this.driverMissing = app.connections().byId(original.id()).isPresent()
                && app.plugins().byId(original.driverId()).isEmpty();
    }

    static Optional<Result> show(AppContext app, ConnectionProfile profile) {
        return new ConnectionDialog(app, profile).run();
    }

    private Optional<Result> run() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("conn.title"));
        boolean existing = app.connections().byId(original.id()).isPresent();
        deer.client.app.ui.DialogHeader.install(dialog, existing ? Icon.DATABASE : Icon.NEW_CONNECTION,
                I18n.t(existing ? "conn.edit" : "conn.new"),
                I18n.t(existing ? "conn.subtitle.edit" : "conn.subtitle.new"));
        dialog.setResizable(true);
        dialog.getDialogPane().getStyleClass().add("connection-dialog");
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().setContent(form());
        fill();
        Button ok = (Button) dialog.getDialogPane().lookupButton(ButtonType.OK);
        ok.addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            if (!chooseDriverForUrl()) {
                e.consume();
                return;
            }
            String problem = validate();
            if (problem != null) {
                Fx.error(I18n.t("conn.invalid"), problem);
                e.consume();
            }
        });
        // Su uno schermo basso la misura del contenuto può non starci già all'apertura.
        deer.client.app.shell.WindowFit.onOpen(dialog);
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            password.clear();
            sshSecret.clear();
            proxyAuth.clearPassword();
            signIn.discard();
            if (walletPassword != null) {
                app.credentials().forgetSessionSecret(CredentialKeys.wallet(original.id()));
                walletPassword = null;
            }
            return Optional.empty();
        }
        ConnectionProfile built = build();
        CredentialKeys.RouteKeys keys = CredentialKeys.forConnection(built);
        if (sshSecretTouched) {
            try (Secret secret = Secret.of(sshSecret.getText())) {
                RouteSecretsPrompt.store(app, keys.ssh(), secret, built.options().ssh().saveSecret(),
                        "conn.saveFailed");
            }
        }
        sshSecret.clear();
        if (proxyAuth.passwordTouched()) {
            try (Secret secret = Secret.of(proxyAuth.passwordText())) {
                RouteSecretsPrompt.store(app, keys.proxy(), secret, built.options().proxy().saveSecret(),
                        "conn.saveFailed");
            }
        }
        proxyAuth.clearPassword();
        signIn.keepSecret(built, true);
        keepWalletPassword(built, built.savePassword());
        walletPassword = null;
        Result r = new Result(built, Secret.of(password.getText()), passwordTouched);
        password.clear();
        return Optional.of(r);
    }

    private VBox form() {
        driver.setItems(FXCollections.observableArrayList(app.plugins().all()));
        driver.setCellFactory(l -> pluginCell());
        driver.setButtonCell(pluginCell());
        if (driverMissing) {
            driver.setPromptText(I18n.t("conn.driverMissing", original.driverId()));
        }
        driverMissingNote.setId("conn-driver-missing");
        driverMissingNote.setText(I18n.t("conn.driverMissing.note", original.driverId()));
        driverMissingNote.getStyleClass().add("notify-warning");
        driverMissingNote.setWrapText(true);
        driverMissingNote.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        driverMissingNote.visibleProperty().bind(driver.valueProperty().isNull());
        driverMissingNote.managedProperty().bind(driverMissingNote.visibleProperty());
        driver.valueProperty().addListener((o, a, b) -> adaptToDriver());
        port.setEditable(true);
        port.setPrefWidth(110);
        browse.setOnAction(e -> chooseFile());
        password.textProperty().addListener((o, a, b) -> passwordTouched = true);
        properties.setPromptText(I18n.t("conn.propertiesHint"));
        properties.setPrefRowCount(3);
        customUrl.setPromptText("jdbc:… (" + I18n.t("conn.customUrlHint") + ")");
        // Un URL incollato che appartiene a un altro driver: si propone quello, e se sono più d'uno si chiede.
        customUrl.focusedProperty().addListener((o, a, focused) -> {
            if (!focused) {
                chooseDriverForUrl();
            }
        });
        commands.passwordCommandField().textProperty().addListener((o, a, b) -> adaptToDriver());
        customUrl.textProperty().addListener((o, a, b) -> adaptToDriver());
        Button test = Icons.with(new Button(I18n.t("conn.test")), Icon.CHECK);
        test.setOnAction(e -> test());
        testResult.setWrapText(true);
        testResult.setEditable(false);
        testResult.setPrefRowCount(3);
        testResult.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        A11y.name(testResult, I18n.t("conn.test"));
        testResult.visibleProperty().bind(testResult.textProperty().isNotEmpty());
        testResult.managedProperty().bind(testResult.visibleProperty());
        // La finestra cresce quando compare l'esito, così le schede non si accorciano; se lo schermo
        // non basta scorre il contenuto delle schede, e OK e Annulla restano visibili.
        testResult.visibleProperty().addListener((o, a, shown) -> {
            if (shown && testResult.getScene() != null
                    && testResult.getScene().getWindow() instanceof javafx.stage.Stage stage && !stage.isMaximized()) {
                deer.client.app.shell.WindowFit.grow(stage, testResult.prefHeight(-1) + 12);
            }
        });

        GridPane main = grid();
        int r = 0;
        main.addRow(r++, new Label(I18n.t("conn.driver")), driver);
        if (driverMissing) {
            main.add(driverMissingNote, 1, r++);
        }
        main.addRow(r++, new Label(I18n.t("conn.name")), name);
        main.addRow(r++, new Label(I18n.t("conn.environment")), environment);
        main.addRow(r++, new Label(I18n.t("conn.folder")), folder);
        main.addRow(r++, hostLabel, new HBox(6, host, new Label(I18n.t("conn.port")), port));
        HBox.setHgrow(host, Priority.ALWAYS);
        HBox.setHgrow(database, Priority.ALWAYS);
        main.addRow(r++, databaseLabel, new HBox(6, database, browse));
        main.add(oracleSid, 1, r++);
        A11y.name(oracleEdition, I18n.t("conn.oracleEdition"));
        main.addRow(r++, oracleEditionLabel, oracleEdition);
        oracleRole.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(String role) {
                return role == null || role.isEmpty() ? I18n.t("conn.oracleRole.none")
                        : role.toUpperCase(java.util.Locale.ROOT);
            }

            @Override
            public String fromString(String text) {
                return "";
            }
        });
        oracleRole.setValue("");
        deer.client.app.ui.A11y.name(oracleRole, I18n.t("conn.oracleRole"));
        oracleRoleLabel.managedProperty().bind(oracleRoleLabel.visibleProperty());
        oracleRole.visibleProperty().bind(oracleRoleLabel.visibleProperty());
        oracleRole.managedProperty().bind(oracleRoleLabel.visibleProperty());
        oracleRoleLabel.setVisible(false);
        main.addRow(r++, oracleRoleLabel, oracleRole);
        main.add(adminActions, 1, r++);
        main.add(systemAccess, 1, r++);
        main.addRow(r++, new Label(I18n.t("conn.user")), user);
        main.addRow(r++, new Label(I18n.t("password.label")), password);
        // Le tre caselle vanno a capo invece di tagliarsi, nelle lingue con le parole lunghe.
        javafx.scene.layout.FlowPane options = new javafx.scene.layout.FlowPane(16, 6, savePassword, readOnly,
                autoCommit);
        // La larghezza della colonna dei campi nella finestra di partenza: l'altezza si calcola su questa.
        options.setPrefWrapLength(500);
        for (CheckBox box : java.util.List.of(savePassword, readOnly, autoCommit)) {
            box.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        }
        main.add(options, 1, r++);

        GridPane advanced = grid();
        advanced.addRow(0, new Label(I18n.t("conn.jdbcUrl")), customUrl);
        ldapButton.setOnAction(e -> OracleAddresses.ldap(app, driverId(), customUrl));
        walletButton.setOnAction(e -> OracleAddresses.wallet(app, driverId(), customUrl, this::useWallet));
        advanced.add(new HBox(6, ldapButton, walletButton), 2, 0);
        advanced.addRow(1, new Label(I18n.t("conn.properties")), properties);
        TitledPane advancedPane = new TitledPane(I18n.t("conn.advanced"), advanced);
        advancedPane.setExpanded(false);

        main.getStyleClass().addAll("form-grid", "form-card");
        advanced.getStyleClass().add("form-grid");

        advancedPane.getStyleClass().add("card-pane");
        signIn = new SignInPane(app, original.id(), this::build);
        signIn.kindBox().valueProperty().addListener((o, a, b) -> adaptToDriver());
        VBox principal = new VBox(12, main, advancedPane);
        principal.setPadding(new Insets(12, 2, 4, 2));
        javafx.scene.control.TabPane tabs = new javafx.scene.control.TabPane(
                tab(I18n.t("conn.tab.main"), principal),
                tab(I18n.t("conn.tab.signIn"), signIn.node()),
                tab("SSH", sshTab()),
                tab("Proxy", proxyTab()),
                tab("SSL", sslTab()),
                tab(I18n.t("conn.tab.commands"), commands.node()),
                tab(I18n.t("conn.tab.startup"), startupTab()),
                tab(I18n.t("conn.tab.driver"), driverTab()));
        tabs.setTabClosingPolicy(javafx.scene.control.TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getStyleClass().add("connection-tabs");
        A11y.name(tabs, I18n.t("access.connectionTabs"));
        VBox box = new VBox(12, tabs, test, testResult);
        box.setPadding(new Insets(4));
        box.setPrefWidth(720);
        return box;
    }

    private static javafx.scene.control.Tab tab(String title, javafx.scene.Node content) {
        javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane(content);
        scroll.setFitToWidth(true);
        return new javafx.scene.control.Tab(title, scroll);
    }

    private javafx.scene.Node sshTab() {
        sshPort.setEditable(true);
        sshPort.setPrefWidth(110);
        sshAuth.setCellFactory(l -> authCell());
        sshAuth.setButtonCell(authCell());
        sshAuth.valueProperty().addListener((o, a, b) -> adaptSsh());
        sshEnabled.selectedProperty().addListener((o, a, b) -> adaptSsh());
        sshSecret.textProperty().addListener((o, a, b) -> sshSecretTouched = true);
        Button chooseKey = Icons.only(new Button(), Icon.FOLDER, I18n.t("conn.browse"));
        chooseKey.setOnAction(e -> chooseInto(sshKey, false));
        HBox.setHgrow(sshHost, Priority.ALWAYS);
        HBox.setHgrow(sshKey, Priority.ALWAYS);
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, new Label(I18n.t("net.choose")), networkRow());
        g.add(sshEnabled, 1, r++);
        g.addRow(r++, new Label(I18n.t("conn.host")), new HBox(6, sshHost, new Label(I18n.t("conn.port")), sshPort));
        g.addRow(r++, new Label(I18n.t("conn.user")), sshUser);
        g.addRow(r++, new Label(I18n.t("conn.ssh.auth")), sshAuth);
        g.addRow(r++, new Label(I18n.t("conn.ssh.key")), new HBox(6, sshKey, chooseKey));
        g.addRow(r++, sshSecretLabel, sshSecret);
        g.add(sshSave, 1, r++);
        g.addRow(r++, new Label(I18n.t("conn.jump.title")), jumpHosts.node());
        Label note = new Label(I18n.t("conn.ssh.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        g.add(note, 1, r);
        g.getStyleClass().add("form-grid");
        g.setPadding(new Insets(8, 4, 4, 4));
        return g;
    }

    private ListCell<SshSettings.SshAuth> authCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(SshSettings.SshAuth a, boolean empty) {
                super.updateItem(a, empty);
                setText(empty || a == null ? null : switch (a) {
                    case KEY -> I18n.t("conn.ssh.authKey");
                    case AGENT -> I18n.t("conn.ssh.authAgent");
                    case PASSWORD -> I18n.t("conn.ssh.authPassword");
                });
            }
        };
    }

    /** La scelta del profilo di rete condiviso, con il pulsante che apre la loro gestione. */
    private HBox networkRow() {
        networkProfile.setId("conn-network-profile");
        networkProfile.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(deer.client.core.NetworkProfile n) {
                return n == null || n.id().isEmpty() ? I18n.t("net.none") : n.name();
            }

            @Override
            public deer.client.core.NetworkProfile fromString(String s) {
                return null;
            }
        });
        networkProfile.valueProperty().addListener((o, a, b) -> adaptSsh());
        Button manage = new Button(I18n.t("net.manage"));
        manage.setOnAction(e -> {
            String selected = selectedNetwork();
            deer.client.app.network.NetworkProfilesDialog.show(app);
            loadNetworks(selected);
        });
        return new HBox(6, networkProfile, manage);
    }

    private void loadNetworks(String select) {
        java.util.List<deer.client.core.NetworkProfile> items = new java.util.ArrayList<>();
        items.add(new deer.client.core.NetworkProfile("", I18n.t("net.none"), null, null));
        items.addAll(app.networkProfiles().all());
        networkProfile.getItems().setAll(items);
        networkProfile.setValue(items.stream().filter(n -> n.id().equals(select)).findFirst()
                .orElse(items.getFirst()));
    }

    private String selectedNetwork() {
        return networkProfile.getValue() == null ? "" : networkProfile.getValue().id();
    }

    /**
     * Se l'URL scritto a mano appartiene a un altro driver, lo propone; se
     * più plugin lo sanno aprire chiede quale ({@link deer.client.app.tools.DriverChooserDialog}).
     * Restituisce falso se la scelta è ancora aperta o è stata annullata.
     */
    private boolean chooseDriverForUrl() {
        // La domanda può togliere il fuoco al campo URL e richiamare questo metodo.
        if (choosingUrlDriver) {
            return false;
        }
        String url = customUrl.getText().strip();
        DatabasePlugin current = driver.getValue();
        // Il driver mancante e JDBC generico si cambiano dall'elenco: l'URL può essere quello di un altro plugin.
        if (url.isEmpty() || (driverMissing && current == null)
                || (current != null && (PluginRegistry.GENERIC_ID.equals(current.id()) || current.acceptsUrl(url)))
                || deer.client.core.ClearSecrets.inUrl(url)) {
            return true;
        }
        java.util.List<DatabasePlugin> candidates = app.plugins().candidatesForUrl(url);
        if (candidates.isEmpty() || (current != null && candidates.contains(current))) {
            return true;
        }
        choosingUrlDriver = true;
        try {
            Optional<DatabasePlugin> chosen = deer.client.app.tools.DriverChooserDialog.choose(app, url, candidates);
            chosen.ifPresent(p -> driver.getSelectionModel().select(p));
            return chosen.isPresent();
        } finally {
            choosingUrlDriver = false;
        }
    }

    private void adaptSsh() {
        boolean shared = !selectedNetwork().isEmpty();
        // Con un profilo di rete, SSH e proxy sono i suoi: i campi della connessione non contano.
        sshEnabled.setDisable(shared);
        proxyEnabled.setDisable(shared);
        boolean proxyOn = proxyEnabled.isSelected() && !shared;
        proxyHost.setDisable(!proxyOn);
        proxyPort.setDisable(!proxyOn);
        proxyAuth.setDisable(!proxyOn);
        boolean on = sshEnabled.isSelected() && !shared;
        jumpHosts.setDisable(!on);
        boolean key = sshAuth.getValue() == SshSettings.SshAuth.KEY;
        boolean agent = sshAuth.getValue() == SshSettings.SshAuth.AGENT;
        for (javafx.scene.Node n : new javafx.scene.Node[] {sshHost, sshPort, sshUser, sshAuth, sshSecret, sshSave}) {
            n.setDisable(!on);
        }
        sshKey.setDisable(!on || !key);
        // Con l'agente SSH le chiavi e le loro passphrase restano all'agente.
        sshSecret.setDisable(!on || agent);
        sshSave.setDisable(!on || agent);
        sshSecretLabel.setText(key ? I18n.t("conn.ssh.passphrase") : I18n.t("conn.ssh.password"));
    }

    private javafx.scene.Node proxyTab() {
        proxyPort.setEditable(true);
        proxyPort.setPrefWidth(110);
        proxyEnabled.selectedProperty().addListener((o, a, b) -> adaptSsh());
        HBox.setHgrow(proxyHost, Priority.ALWAYS);
        GridPane g = grid();
        g.add(proxyEnabled, 1, 0);
        g.addRow(1, new Label(I18n.t("conn.proxy.host")), new HBox(6, proxyAuth.typeNode(), proxyHost,
                new Label(I18n.t("conn.port")), proxyPort));
        int row = proxyAuth.addAuthRows(g, 2);
        Label note = new Label(I18n.t("conn.proxy.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        g.add(note, 1, row);
        g.getStyleClass().add("form-grid");
        g.setPadding(new Insets(8, 4, 4, 4));
        return g;
    }

    private javafx.scene.Node sslTab() {
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, new Label(I18n.t("conn.ssl.mode")), sslMode);
        g.addRow(r++, new Label(I18n.t("conn.ssl.ca")), fileRow(sslCa));
        g.addRow(r++, new Label(I18n.t("conn.ssl.cert")), fileRow(sslCert));
        g.addRow(r++, new Label(I18n.t("conn.ssl.key")), fileRow(sslKey));
        Label note = new Label(I18n.t("conn.ssl.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        g.add(note, 1, r);
        g.getStyleClass().add("form-grid");
        g.setPadding(new Insets(8, 4, 4, 4));
        return g;
    }

    private HBox fileRow(TextField field) {
        Button choose = Icons.only(new Button(), Icon.FOLDER, I18n.t("conn.browse"));
        choose.setOnAction(e -> chooseInto(field, false));
        HBox.setHgrow(field, Priority.ALWAYS);
        return new HBox(6, field, choose);
    }

    private void chooseInto(TextField field, boolean jar) {
        FileChooser chooser = new FileChooser();
        if (jar) {
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JAR", "*.jar"));
        }
        File f = FileDialogs.open(FileDialogs.Kind.OTHER, chooser, Fx.owner());
        if (f != null) {
            field.setText(f.getAbsolutePath());
        }
    }

    private javafx.scene.Node startupTab() {
        bootstrap.setPromptText(I18n.t("conn.startup.queriesHint"));
        bootstrap.setPrefRowCount(4);
        keepAlive.setEditable(true);
        keepAlive.setPrefWidth(110);
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, new Label(I18n.t("conn.startup.queries")), bootstrap);
        g.addRow(r++, new Label(I18n.t("conn.startup.catalog")), defaultCatalog);
        g.addRow(r++, new Label(I18n.t("conn.startup.schema")), defaultSchema);
        g.addRow(r++, new Label(I18n.t("conn.startup.keepAlive")), new HBox(6, keepAlive,
                new Label(I18n.t("conn.startup.seconds"))));
        g.add(autoReconnect, 1, r++);
        g.addRow(r++, new Label(I18n.t("conn.startup.isolation")), isolation);
        g.add(smartCommit, 1, r++);
        connectTimeout.setEditable(true);
        connectTimeout.setPrefWidth(110);
        g.addRow(r++, new Label(I18n.t("conn.startup.connectTimeout")), new HBox(6, connectTimeout,
                new Label(I18n.t("conn.startup.connectTimeoutHint"))));
        statementTimeout.setEditable(true);
        statementTimeout.setPrefWidth(110);
        int longest = app.policy().maxStatementSeconds();
        if (longest > 0) {
            // La policy impone un limite: non si può né superare né spegnere.
            statementTimeout.setValueFactory(
                    new javafx.scene.control.SpinnerValueFactory.IntegerSpinnerValueFactory(0, longest, 0, 30));
        }
        g.addRow(r++, new Label(I18n.t("conn.startup.statementTimeout")), new HBox(6, statementTimeout,
                new Label(longest > 0 ? I18n.t("conn.startup.statementTimeoutPolicy", longest)
                        : I18n.t("conn.startup.statementTimeoutHint"))));
        editorConnection.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(ConnectionOptions.EditorConnection c) {
                return c == null ? "" : SessionManager.label(c);
            }

            @Override
            public ConnectionOptions.EditorConnection fromString(String text) {
                return null;
            }
        });
        if (editorConnection.getValue() == null) {
            editorConnection.setValue(ConnectionOptions.EditorConnection.DEFAULT);
        }
        g.addRow(r++, new Label(I18n.t("conn.startup.editorConnection")), editorConnection);
        g.getStyleClass().add("form-grid");
        g.setPadding(new Insets(8, 4, 4, 4));
        return g;
    }

    private javafx.scene.Node driverTab() {
        driverJars.setPrefHeight(120);
        Button add = Icons.with(new Button(I18n.t("conn.driver.addJar")), Icon.ADD);
        add.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JAR", "*.jar"));
            var files = FileDialogs.openMany(FileDialogs.Kind.OTHER, chooser, Fx.owner());
            if (files != null) {
                files.forEach(f -> driverJars.getItems().add(f.getAbsolutePath()));
            }
        });
        Button remove = Icons.with(new Button(I18n.t("conn.driver.removeJar")), Icon.TRASH);
        remove.setOnAction(e -> driverJars.getItems().removeAll(
                java.util.List.copyOf(driverJars.getSelectionModel().getSelectedItems())));
        Button manage = new Button(I18n.t("conn.driver.manage"));
        manage.setOnAction(e -> deer.client.app.tools.DriverManagerDialog.show(app));
        driverClass.setPromptText("com.example.jdbc.Driver");
        GridPane g = grid();
        int r = 0;
        g.addRow(r++, new Label(I18n.t("conn.driver.jars")), new VBox(6, driverJars, new HBox(6, add, remove)));
        g.addRow(r++, new Label(I18n.t("conn.driver.class")), driverClass);
        Label note = new Label(I18n.t("conn.driver.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        g.add(note, 1, r++);
        g.add(manage, 1, r);
        g.getStyleClass().add("form-grid");
        g.setPadding(new Insets(8, 4, 4, 4));
        return g;
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        // Larga almeno 130 px, di più quando un'etichetta tradotta lo chiede: a cederle posto è la colonna
        // dei campi, che parte stretta e cresce fin dove c'è spazio (la finestra è larga 720 px).
        javafx.scene.layout.ColumnConstraints c0 = new javafx.scene.layout.ColumnConstraints();
        c0.setMinWidth(130);
        javafx.scene.layout.ColumnConstraints c1 = new javafx.scene.layout.ColumnConstraints();
        c1.setPrefWidth(400);
        c1.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(c0, c1);
        return g;
    }

    private ListCell<DatabasePlugin> pluginCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(DatabasePlugin p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : PluginNames.of(p)
                        + (p.driverSource() instanceof DriverSource.Download ? " — " + I18n.t("conn.driverDownload") : ""));
            }
        };
    }

    private void fill() {
        ConnectionProfile p = original;
        if (!driverMissing) {
            driver.getSelectionModel().select(app.plugins().byId(p.driverId())
                    .orElse(app.plugins().all().getFirst()));
        }
        name.setText(p.name());
        folder.setText(p.folder());
        environment.getSelectionModel().select(p.environment());
        host.setText(p.host());
        port.getValueFactory().setValue(p.port());
        database.setText(p.database());
        user.setText(p.user());
        savePassword.setSelected(p.savePassword());
        readOnly.setSelected(p.readOnly());
        autoCommit.setSelected(p.autoCommit());
        customUrl.setText(p.customUrl());
        oracleSid.setSelected(Boolean.parseBoolean(p.properties().getOrDefault("deer.oracle.sid", "false")));
        oracleEdition.setText(p.properties().getOrDefault("oracle.jdbc.editionName", ""));
        adminActions.setSelected(Boolean.parseBoolean(p.properties().get("deer.adminActions")));
        oracleRole.setValue(p.properties().getOrDefault("internal_logon", ""));
        systemAccess.setSelected(Boolean.parseBoolean(p.properties().get("deer.systemAccess")));
        StringBuilder props = new StringBuilder();
        p.properties().forEach((k, v) -> {
            if (!k.equals("deer.oracle.sid") && !k.equals("deer.adminActions") && !k.equals("internal_logon")
                    && !k.equals("deer.systemAccess")
                    && !k.equals("oracle.jdbc.editionName")) {
                props.append(k).append('=').append(v).append('\n');
            }
        });
        properties.setText(props.toString());
        ConnectionOptions o = p.options();
        sshEnabled.setSelected(o.ssh().enabled());
        sshHost.setText(o.ssh().host());
        sshPort.getValueFactory().setValue(o.ssh().effectivePort());
        sshUser.setText(o.ssh().user());
        sshAuth.setValue(o.ssh().auth());
        sshKey.setText(o.ssh().privateKey());
        sshSave.setSelected(o.ssh().saveSecret());
        proxyEnabled.setSelected(o.proxy().enabled());
        proxyHost.setText(o.proxy().host());
        proxyPort.getValueFactory().setValue(o.proxy().effectivePort());
        proxyAuth.fill(o.proxy());
        jumpHosts.setHops(o.ssh().jumpHosts());
        commands.fill(o.hooks());
        signIn.fill(o.signIn());
        loadNetworks(o.networkProfile());
        sslMode.setValue(o.ssl().mode());
        sslCa.setText(o.ssl().caCertificate());
        sslCert.setText(o.ssl().clientCertificate());
        sslKey.setText(o.ssl().clientKey());
        bootstrap.setText(String.join("\n", o.bootstrapQueries()));
        defaultCatalog.setText(o.defaultCatalog());
        defaultSchema.setText(o.defaultSchema());
        keepAlive.getValueFactory().setValue(o.keepAliveSeconds());
        autoReconnect.setSelected(o.autoReconnect());
        isolation.setValue(o.isolation());
        smartCommit.setSelected(o.smartCommit());
        connectTimeout.getValueFactory().setValue(o.connectTimeoutSeconds());
        statementTimeout.getValueFactory().setValue(app.policy().maxStatementSeconds() > 0
                ? Math.max(0, Math.min(app.policy().maxStatementSeconds(), o.statementTimeoutSeconds()))
                : o.statementTimeoutSeconds());
        editorConnection.setValue(o.editorConnection());
        driverJars.getItems().setAll(o.driverJars());
        driverClass.setText(o.driverClass());
        adaptSsh();
        passwordTouched = false;
        sshSecretTouched = false;
        adaptToDriver();
    }

    private void adaptToDriver() {
        DatabasePlugin p = driver.getValue();
        if (p == null) {
            // Con il driver che manca ogni campo si può leggere e correggere.
            browse.setVisible(false);
            oracleSid.setVisible(oracleSid.isSelected());
            showEdition(!oracleEdition.getText().isEmpty());
            oracleRoleLabel.setVisible(!oracleRole.getValue().isEmpty());
            databaseLabel.setText(I18n.t("conn.database"));
            return;
        }
        boolean file = p.fileBased();
        boolean credentials = p.usesCredentials(customUrl.getText());
        host.setDisable(file);
        port.setDisable(file);
        hostLabel.setDisable(file);
        user.setDisable(!credentials);
        // Con il comando della password, la password la stampa il comando: il campo non serve.
        signIn.offer(p.signInKinds());
        password.setDisable(!credentials || commands.passwordFromCommand() || signIn.token());
        savePassword.setDisable(!credentials || commands.passwordFromCommand() || signIn.token());
        browse.setVisible(file);
        oracleSid.setVisible(p.id().equals("oracle"));
        showEdition(p.id().equals("oracle"));
        oracleRoleLabel.setVisible(p.id().equals("oracle"));
        databaseLabel.setText(file ? I18n.t("conn.file") : p.id().equals("oracle") ? I18n.t("conn.service")
                : I18n.t("conn.database"));
        if (!file) {
            port.getValueFactory().setValue(followingPort(port.getValue(), defaultPortShown, p.defaultPort()));
            defaultPortShown = p.defaultPort();
        }
        // Il driver personalizzato vuole l'URL scritto a mano: server, porta e database non servono.
        boolean custom = p.driverSource() instanceof DriverSource.LocalJars;
        if (custom) {
            host.setDisable(true);
            port.setDisable(true);
            hostLabel.setDisable(true);
            database.setDisable(true);
        } else {
            database.setDisable(false);
        }
    }

    /**
     * La porta quando cambia il motore: un campo vuoto, o con la porta
     * predefinita del motore di prima, prende quella nuova; una porta scritta
     * a mano resta.
     */
    static int followingPort(int current, int previousDefault, int newDefault) {
        return current == 0 || current == previousDefault ? newDefault : current;
    }

    private void chooseFile() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter("SQLite", "*.db", "*.sqlite",
                "*.sqlite3", "*.db3"), new FileChooser.ExtensionFilter("*", "*.*"));
        File f = FileDialogs.save(FileDialogs.Kind.OTHER, chooser, Fx.owner());
        if (f != null) {
            database.setText(f.getAbsolutePath());
            if (name.getText().isBlank() || name.getText().equals("Connessione")) {
                name.setText(f.getName());
            }
        }
    }

    private String validate() {
        if (driver.getValue() == null && !driverMissing) {
            return I18n.t("conn.err.driver");
        }
        if (name.getText().isBlank()) {
            return I18n.t("conn.err.name");
        }
        if (customUrl.getText().isBlank() && database.getText().isBlank()) {
            return fileBased() ? I18n.t("conn.err.file") : I18n.t("conn.err.database");
        }
        if (deer.client.core.ClearSecrets.inUrl(customUrl.getText())) {
            return I18n.t("conn.err.urlPassword");
        }
        // Le proprietà si salvano in chiaro nel file delle connessioni: una password non ci va.
        java.util.List<String> secret = deer.client.core.ClearSecrets.secretProperties(propertyMap());
        if (!secret.isEmpty()) {
            return I18n.t("conn.err.propertyPassword", String.join(", ", secret));
        }
        for (String jar : driverJars.getItems()) {
            if (deer.client.core.RemotePaths.isRemote(jar)) {
                return I18n.t("conn.err.remoteJar", jar);
            }
        }
        if (sshEnabled.isSelected() && (sshHost.getText().isBlank() || sshUser.getText().isBlank())) {
            return I18n.t("conn.err.ssh");
        }
        if (sshEnabled.isSelected() && sshAuth.getValue() == SshSettings.SshAuth.KEY && sshKey.getText().isBlank()) {
            return I18n.t("conn.err.sshKey");
        }
        if (proxyEnabled.isSelected() && proxyHost.getText().isBlank()) {
            return I18n.t("conn.err.proxy");
        }
        String other = commands.validate();
        if (other == null && sshEnabled.isSelected()) {
            other = jumpHosts.validate();
        }
        if (other != null) {
            return other;
        }
        if (!selectedNetwork().isEmpty() && app.networkProfiles().byId(selectedNetwork()).isEmpty()) {
            return I18n.t("net.missing");
        }
        if ((sshEnabled.isSelected() || proxyEnabled.isSelected() || !selectedNetwork().isEmpty())
                && fileBased()) {
            return I18n.t("conn.err.networkFile");
        }
        if (driver.getValue() != null && driver.getValue().driverSource() instanceof DriverSource.LocalJars
                && (driverJars.getItems().isEmpty() || driverClass.getText().isBlank()
                        || customUrl.getText().isBlank())) {
            return I18n.t("conn.err.custom");
        }
        return null;
    }

    /** Vero se il motore scelto lavora su un file; di un driver che manca non si sa, e vale come un server. */
    private boolean fileBased() {
        return driver.getValue() != null && driver.getValue().fileBased();
    }

    /** Le proprietà del file di chiavi del wallet vanno nel profilo, la password nell'archivio credenziali. */
    private void useWallet(Map<String, String> store, String secret) {
        Map<String, String> props = propertyMap();
        props.keySet().removeIf(k -> k.startsWith("javax.net.ssl."));
        props.putAll(store);
        properties.setText(props.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .collect(java.util.stream.Collectors.joining("\n")));
        walletPassword = store.isEmpty() ? null : secret;
    }

    private void keepWalletPassword(ConnectionProfile p, boolean persist) {
        if (walletPassword == null) {
            return;
        }
        try (Secret typed = Secret.of(walletPassword)) {
            var change = app.credentials().rememberingSecret(CredentialKeys.wallet(p.id()), typed, persist);
            if (persist) {
                app.saveCredentials(change, "conn.saveFailed");
            }
        }
    }

    /** Il motore scelto; se il driver manca e non se n'è scelto un altro, quello di prima. */
    private String driverId() {
        return driver.getValue() == null ? original.driverId() : driver.getValue().id();
    }

    /** Le proprietà scritte nel campo, una per riga come {@code nome=valore}. */
    private Map<String, String> propertyMap() {
        Map<String, String> props = new LinkedHashMap<>();
        for (String line : properties.getText().split("\\R")) {
            int eq = line.indexOf('=');
            if (eq > 0) {
                props.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
            }
        }
        return props;
    }

    private ConnectionProfile build() {
        // Una proprietà con una password vuota passa il controllo, ma non serve salvarla.
        Map<String, String> props = new LinkedHashMap<>(
                deer.client.core.ClearSecrets.withoutSecretProperties(propertyMap()));
        if (oracleSid.isSelected() && (driver.getValue() == null || driverId().equals("oracle"))) {
            props.put("deer.oracle.sid", "true");
        }
        if (oracleEdition.isVisible() && !oracleEdition.getText().isBlank()) {
            props.put("oracle.jdbc.editionName", oracleEdition.getText().strip());
        }
        if (oracleRoleLabel.isVisible() && !oracleRole.getValue().isEmpty()) {
            props.put("internal_logon", oracleRole.getValue());
        }
        if (adminActions.isSelected()) {
            props.put("deer.adminActions", "true");
        }
        if (systemAccess.isSelected()) {
            props.put("deer.systemAccess", "true");
        }
        Integer portValue = port.getValue();
        return new ConnectionProfile(original.id(), name.getText(), driverId(), host.getText(),
                portValue == null ? 0 : portValue, database.getText(), user.getText(), customUrl.getText(), props,
                environment.getValue(), folder.getText(), readOnly.isSelected(), autoCommit.isSelected(),
                savePassword.isSelected(), options());
    }

    private static int value(Spinner<Integer> spinner) {
        Integer v = spinner.getValue();
        return v == null ? 0 : v;
    }

    private ConnectionOptions options() {
        SshSettings ssh = new SshSettings(sshEnabled.isSelected(), sshHost.getText(), value(sshPort),
                sshUser.getText(), sshAuth.getValue(), sshKey.getText(), sshSave.isSelected(), jumpHosts.hops());
        ProxySettings proxy = proxyAuth.value(proxyEnabled.isSelected(), proxyHost.getText(), value(proxyPort));
        SslSettings ssl = new SslSettings(sslMode.getValue(), sslCa.getText(), sslCert.getText(), sslKey.getText());
        return ConnectionOptions.DEFAULTS.withSsh(ssh).withProxy(proxy).withSsl(ssl)
                .withStartup(java.util.List.of(bootstrap.getText().split("\\R")), defaultCatalog.getText(),
                        defaultSchema.getText())
                .withKeepAlive(value(keepAlive), autoReconnect.isSelected())
                .withIsolation(isolation.getValue())
                .withSmartCommit(smartCommit.isSelected())
                .withDriver(java.util.List.copyOf(driverJars.getItems()), driverClass.getText())
                .withConnectTimeout(Math.min(ConnectionOptions.MAX_CONNECT_TIMEOUT_SECONDS,
                        Math.max(0, value(connectTimeout))))
                .withStatementTimeout(Math.max(ConnectionOptions.NO_STATEMENT_TIMEOUT,
                        Math.min(ConnectionOptions.MAX_STATEMENT_TIMEOUT_SECONDS, value(statementTimeout))))
                .withEditorConnection(editorConnection.getValue())
                .withHooks(commands.hooks())
                .withNetworkProfile(selectedNetwork())
                .withSignIn(signIn.value());
    }

    private void test() {
        if (!chooseDriverForUrl()) {
            return;
        }
        String problem = validate();
        if (problem != null) {
            testResult.setText("✗ " + problem);
            return;
        }
        DatabasePlugin plugin = driver.getValue();
        if (plugin == null) {
            testResult.setText("✗ " + I18n.t("conn.driverMissing.note", original.driverId()));
            return;
        }
        ConnectionProfile p = build();
        // La prova segue la stessa strada dell'apertura: policy, profilo di rete, comandi approvati, segreti.
        deer.client.connections.NetworkProfileStore.Resolved route;
        try {
            route = app.networkProfiles().resolve(app.policy().apply(p));
        } catch (java.io.IOException e) {
            testResult.setText("✗ " + Fx.message(e));
            return;
        }
        testResult.setText(I18n.t("conn.testing"));
        signIn.keepSecret(p, false);
        keepWalletPassword(p, false);
        ConnectionProfile target = route.profile();
        DriverSource source = plugin.driverSource(p);
        // Ciò che c'è scritto ora: intanto la finestra può cambiare. Con un profilo di rete la strada è la sua.
        boolean ownRoute = route.network() == null;
        Secret typed = Secret.of(password.getText());
        Secret ssh = ownRoute && sshSecretTouched ? Secret.of(sshSecret.getText()) : null;
        Secret proxy = ownRoute && proxyAuth.passwordTouched() ? Secret.of(proxyAuth.passwordText()) : null;
        boolean saved = !passwordTouched && p.savePassword();
        // I segreti della strada scritti qui valgono per questa prova: non si richiedono.
        Map<String, Secret> written = new HashMap<>();
        if (ssh != null) {
            written.put(route.keys().ssh(), ssh);
        }
        if (proxy != null) {
            written.put(route.keys().proxy(), proxy);
        }
        BooleanSupplier wanted = testResult.getScene().getWindow()::isShowing;
        // Disco e archivio delle password si leggono fuori dal thread JavaFX.
        Fx.on(DriverReady.ensure(app, plugin, source, wanted)
                .thenCompose(ready -> ready || !(source instanceof DriverSource.Download)
                        ? CommandConfirm.approved(app, target, wanted) : CompletableFuture.completedFuture(false))
                .thenCompose(approved -> approved ? RouteSecretsPrompt.obtain(app, route, written, wanted)
                        : CompletableFuture.completedFuture(Optional.<RouteSecrets>empty()))
                .thenCompose(base -> base.isEmpty()
                        ? CompletableFuture.completedFuture("✗ " + I18n.t("connect.cancelled"))
                        : app.inBackground(() -> tested(target, base.get(), saved ? stored(p, typed) : typed)))
                .whenComplete((result, e) -> Stream.of(typed, ssh, proxy).filter(Objects::nonNull)
                        .forEach(Secret::close)),
                testResult::setText, e -> testResult.setText("✗ " + Fx.message(e)));
    }

    /** Prova ad aprire la connessione e dice com'è andata; chiude i segreti. */
    private String tested(ConnectionProfile target, RouteSecrets secrets, Secret pw)
            throws deer.client.db.DatabaseException {
        try (pw; secrets) {
            return "✓ " + app.connectionFactory().testRoute(target, pw, secrets,
                    new deer.client.engine.ConnectAttempt());
        }
    }

    /** La password salvata; se non c'è, o non si legge, quella scritta nella finestra. */
    private Secret stored(ConnectionProfile p, Secret typed) {
        try {
            return app.credentials().password(p).orElse(typed);
        } catch (deer.client.platform.CredentialException e) {
            return typed;
        }
    }

    private void showEdition(boolean on) {
        ldapButton.setVisible(on);
        ldapButton.setManaged(on);
        walletButton.setVisible(on);
        walletButton.setManaged(on);
        oracleEditionLabel.setVisible(on);
        oracleEditionLabel.setManaged(on);
        oracleEdition.setVisible(on);
        oracleEdition.setManaged(on);
    }
}
