package deer.client.app.network;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.connections.CredentialKeys;
import deer.client.connections.NetworkProfileStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.NetworkProfile;
import deer.client.core.ProxySettings;
import deer.client.core.Secret;
import deer.client.core.SshSettings;
import java.io.File;
import java.util.List;
import java.util.Optional;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * I profili di rete: configurazioni SSH (con jump host) e proxy con un nome,
 * che più connessioni scelgono. Cambiare un profilo cambia la strada di
 * tutte le connessioni che lo usano; un profilo in uso non si elimina. I
 * segreti (password SSH, passphrase, password del proxy) vanno
 * nell'archivio credenziali sotto le chiavi del profilo.
 */
public final class NetworkProfilesDialog {
    private final AppContext app;
    private final ListView<NetworkProfile> list = new ListView<>();
    private final TextField name = new TextField();
    private final CheckBox sshEnabled = new CheckBox(I18n.t("conn.ssh.enabled"));
    private final TextField sshHost = new TextField();
    private final Spinner<Integer> sshPort = new Spinner<>(0, 65_535, 22);
    private final TextField sshUser = new TextField();
    private final ComboBox<SshSettings.SshAuth> sshAuth = new ComboBox<>(
            FXCollections.observableArrayList(SshSettings.SshAuth.values()));
    private final TextField sshKey = new TextField();
    private final PasswordField sshSecret = new PasswordField();
    private final CheckBox sshSave = new CheckBox(I18n.t("conn.ssh.save"));
    private final JumpHostsEditor jumps = new JumpHostsEditor();
    private final CheckBox proxyEnabled = new CheckBox(I18n.t("conn.proxy.enabled"));
    private final TextField proxyHost = new TextField();
    private final Spinner<Integer> proxyPort = new Spinner<>(0, 65_535, 0);
    private final ProxyFields proxy = new ProxyFields();
    private final Label users = new Label();
    private NetworkProfile current;
    private boolean sshTouched;

    public NetworkProfilesDialog(AppContext app) {
        this.app = app;
    }

    /** Apre la finestra e aspetta che si chiuda. */
    public static void show(AppContext app) {
        new NetworkProfilesDialog(app).dialog().showAndWait();
    }

    /** La finestra, non ancora mostrata. */
    public Dialog<ButtonType> dialog() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("net.title"));
        dialog.setHeaderText(I18n.t("net.header"));
        dialog.setResizable(true);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.getDialogPane().setContent(content());
        reload(null);
        return dialog;
    }

    private Node content() {
        list.setId("net-list");
        list.setPrefWidth(200);
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(NetworkProfile p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.name());
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> edit(b));
        Button add = Icons.with(new Button(I18n.t("net.new")), Icon.ADD);
        add.setId("net-new");
        add.setOnAction(e -> newProfile());
        Button delete = Icons.with(new Button(I18n.t("net.delete")), Icon.TRASH);
        delete.setOnAction(e -> deleteCurrent());
        Button save = Icons.with(new Button(I18n.t("net.save")), Icon.CHECK);
        save.setId("net-save");
        save.setOnAction(e -> saveCurrent());
        name.setId("net-name");
        sshHost.setId("net-ssh-host");
        sshUser.setId("net-ssh-user");
        proxyHost.setId("net-proxy-host");
        sshPort.setEditable(true);
        proxyPort.setEditable(true);
        sshPort.setPrefWidth(100);
        proxyPort.setPrefWidth(100);
        proxyPort.setMinWidth(90);
        sshAuth.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(SshSettings.SshAuth a) {
                return a == null ? "" : switch (a) {
                    case KEY -> I18n.t("conn.ssh.authKey");
                    case AGENT -> I18n.t("conn.ssh.authAgent");
                    case PASSWORD -> I18n.t("conn.ssh.authPassword");
                };
            }

            @Override
            public SshSettings.SshAuth fromString(String s) {
                return null;
            }
        });
        sshSecret.textProperty().addListener((o, a, b) -> sshTouched = true);
        sshEnabled.selectedProperty().addListener((o, a, b) -> adapt());
        proxyEnabled.selectedProperty().addListener((o, a, b) -> adapt());
        sshAuth.valueProperty().addListener((o, a, b) -> adapt());
        Button browse = Icons.only(new Button(), Icon.FOLDER, I18n.t("conn.browse"));
        browse.setOnAction(e -> {
            File f = FileDialogs.open(FileDialogs.Kind.OTHER, new FileChooser(), Fx.owner());
            if (f != null) {
                sshKey.setText(f.getAbsolutePath());
            }
        });
        HBox.setHgrow(sshHost, Priority.ALWAYS);
        HBox.setHgrow(sshKey, Priority.ALWAYS);
        HBox.setHgrow(proxyHost, Priority.ALWAYS);
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        ColumnConstraints c0 = new ColumnConstraints(130);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(c0, c1);
        int r = 0;
        g.addRow(r++, new Label(I18n.t("conn.name")), name);
        g.add(sshEnabled, 1, r++);
        g.addRow(r++, new Label(I18n.t("conn.host")), new HBox(6, sshHost, new Label(I18n.t("conn.port")), sshPort));
        g.addRow(r++, new Label(I18n.t("conn.user")), sshUser);
        g.addRow(r++, new Label(I18n.t("conn.ssh.auth")), sshAuth);
        g.addRow(r++, new Label(I18n.t("conn.ssh.key")), new HBox(6, sshKey, browse));
        g.addRow(r++, new Label(I18n.t("conn.ssh.password")), sshSecret);
        g.add(sshSave, 1, r++);
        g.addRow(r++, new Label(I18n.t("conn.jump.title")), jumps.node());
        g.add(proxyEnabled, 1, r++);
        g.addRow(r++, new Label(I18n.t("conn.proxy.host")), new HBox(6, proxy.typeNode(), proxyHost,
                new Label(I18n.t("conn.port")), proxyPort));
        r = proxy.addAuthRows(g, r);
        users.setWrapText(true);
        users.getStyleClass().add("muted");
        users.setId("net-users");
        g.add(users, 1, r++);
        g.add(save, 1, r);
        javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane(g);
        scroll.setFitToWidth(true);
        scroll.setPrefSize(560, 520);
        VBox left = new VBox(6, list, new HBox(6, add, delete));
        VBox.setVgrow(list, Priority.ALWAYS);
        HBox box = new HBox(12, left, scroll);
        HBox.setHgrow(scroll, Priority.ALWAYS);
        box.setPadding(new Insets(6));
        return box;
    }

    private void adapt() {
        boolean on = sshEnabled.isSelected() && current != null;
        boolean agent = sshAuth.getValue() == SshSettings.SshAuth.AGENT;
        for (Node n : new Node[] {sshHost, sshPort, sshUser, sshAuth}) {
            n.setDisable(!on);
        }
        sshKey.setDisable(!on || sshAuth.getValue() != SshSettings.SshAuth.KEY);
        sshSecret.setDisable(!on || agent);
        sshSave.setDisable(!on || agent);
        jumps.setDisable(!on);
        boolean p = proxyEnabled.isSelected() && current != null;
        proxyHost.setDisable(!p);
        proxyPort.setDisable(!p);
        proxy.setDisable(!p);
    }

    private void reload(String select) {
        list.getItems().setAll(app.networkProfiles().all());
        Optional<NetworkProfile> sel = list.getItems().stream().filter(p -> p.id().equals(select)).findFirst();
        if (sel.isPresent()) {
            list.getSelectionModel().select(sel.get());
        } else if (!list.getItems().isEmpty()) {
            list.getSelectionModel().selectFirst();
        } else {
            edit(null);
        }
    }

    private void edit(NetworkProfile p) {
        current = p;
        NetworkProfile v = p == null ? NetworkProfile.create("") : p;
        name.setText(p == null ? "" : v.name());
        SshSettings s = v.ssh();
        sshEnabled.setSelected(s.enabled());
        sshHost.setText(s.host());
        sshPort.getValueFactory().setValue(s.effectivePort());
        sshUser.setText(s.user());
        sshAuth.setValue(s.auth());
        sshKey.setText(s.privateKey());
        sshSave.setSelected(s.saveSecret());
        sshSecret.clear();
        sshTouched = false;
        jumps.setHops(s.jumpHosts());
        ProxySettings px = v.proxy();
        proxyEnabled.setSelected(px.enabled());
        proxyHost.setText(px.host());
        proxyPort.getValueFactory().setValue(px.port());
        proxy.fill(px);
        List<ConnectionProfile> using = p == null ? List.of()
                : NetworkProfileStore.users(p.id(), app.connections().all());
        users.setText(using.isEmpty() ? I18n.t("net.unused")
                : I18n.t("net.used", String.join(", ", using.stream().map(ConnectionProfile::name).toList())));
        adapt();
    }

    /** Crea un profilo nuovo e lo seleziona. */
    public void newProfile() {
        NetworkProfile p = NetworkProfile.create(I18n.t("net.defaultName"));
        app.networkProfiles().keep(p);
        app.saveNetworkProfiles();
        reload(p.id());
    }

    /** Il profilo scritto nei campi. */
    NetworkProfile built() {
        Integer sp = sshPort.getValue();
        Integer pp = proxyPort.getValue();
        SshSettings ssh = new SshSettings(sshEnabled.isSelected(), sshHost.getText(), sp == null ? 0 : sp,
                sshUser.getText(), sshAuth.getValue(), sshKey.getText(), sshSave.isSelected(), jumps.hops());
        return new NetworkProfile(current.id(), name.getText(), ssh, proxy.value(proxyEnabled.isSelected(),
                proxyHost.getText(), pp == null ? 0 : pp));
    }

    /** Il problema che impedisce di salvare, o {@code null}. */
    String validate(NetworkProfile p) {
        if (p.ssh().enabled() && (p.ssh().host().isBlank() || p.ssh().user().isBlank())) {
            return I18n.t("conn.err.ssh");
        }
        if (p.ssh().enabled() && p.ssh().auth() == SshSettings.SshAuth.KEY && p.ssh().privateKey().isBlank()) {
            return I18n.t("conn.err.sshKey");
        }
        if (p.proxy().enabled() && p.proxy().host().isBlank()) {
            return I18n.t("conn.err.proxy");
        }
        return jumps.validate();
    }

    /**
     * Salva il profilo selezionato, con i segreti scritti.
     *
     * @return vero se salvato
     */
    public boolean saveCurrent() {
        if (current == null) {
            return false;
        }
        NetworkProfile p = built();
        String problem = validate(p);
        if (problem != null) {
            Fx.error(I18n.t("conn.invalid"), problem);
            return false;
        }
        app.networkProfiles().keep(p);
        app.saveNetworkProfiles();
        CredentialKeys.RouteKeys keys = CredentialKeys.forNetwork(p);
        if (sshTouched) {
            try (Secret s = Secret.of(sshSecret.getText())) {
                RouteSecretsPrompt.store(app, keys.ssh(), s, p.ssh().saveSecret(), "net.saveFailed");
            }
        }
        if (proxy.passwordTouched()) {
            try (Secret s = Secret.of(proxy.passwordText())) {
                RouteSecretsPrompt.store(app, keys.proxy(), s, p.proxy().saveSecret(), "net.saveFailed");
            }
        }
        sshSecret.clear();
        proxy.clearPassword();
        reload(p.id());
        return true;
    }

    private void deleteCurrent() {
        if (current == null) {
            return;
        }
        List<ConnectionProfile> using = NetworkProfileStore.users(current.id(), app.connections().all());
        if (!using.isEmpty()) {
            Fx.error(I18n.t("net.inUseTitle"), I18n.t("net.used", String.join(", ",
                    using.stream().map(ConnectionProfile::name).toList())));
            return;
        }
        if (!Fx.confirm(I18n.t("net.delete"), I18n.t("net.deleteConfirm", current.name()))) {
            return;
        }
        for (String key : CredentialKeys.all(current)) {
            app.saveCredentials(app.credentials().forgettingSecret(key), "net.saveFailed");
        }
        app.networkProfiles().drop(current.id());
        app.saveNetworkProfiles();
        reload(null);
    }

    /** Per le prove: il nome nel campo. */
    public TextField nameField() {
        return name;
    }

    /** Per le prove: i campi del server SSH. */
    public void fillSsh(String host, String user) {
        sshEnabled.setSelected(true);
        sshHost.setText(host);
        sshUser.setText(user);
        sshAuth.setValue(SshSettings.SshAuth.AGENT);
    }
}
