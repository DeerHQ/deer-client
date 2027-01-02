package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.security.ColumnProtection;
import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Control;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/** I comandi della finestra di cifratura sulle colonne protette e sulla cifratura del database. */
final class ProtectionActions {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ColumnProtection protection;
    private final Consumer<String> openInEditor;
    private final Runnable reload;
    private final Button plain = new Button();
    private final Button keys = new Button(I18n.t("admin.protect.keys"));
    private final Button encrypt = new Button(I18n.t("admin.protect.encrypt"));
    private final Button database = new Button(I18n.t("admin.protect.tde"));
    private String keyStore = "";

    ProtectionActions(AppContext app, ConnectionProfile profile, ColumnProtection protection,
            Consumer<String> openInEditor, Runnable reload) {
        this.app = app;
        this.profile = profile;
        this.protection = protection;
        this.openInEditor = openInEditor;
        this.reload = reload;
    }

    VBox node() {
        plain.setOnAction(e -> togglePlain());
        keys.setOnAction(e -> columnKeys());
        encrypt.setOnAction(e -> encryptColumn());
        database.setOnAction(e -> encryptDatabase());
        database.setDisable(profile.readOnly());
        CheckBox enclave = new CheckBox(I18n.t("admin.protect.enclave"));
        enclave.setDisable(true);
        Label why = new Label(I18n.t("admin.protect.enclaveWhy"));
        why.setWrapText(true);
        why.getStyleClass().add("muted");
        refresh();
        return new VBox(6, new HBox(8, plain, keys, encrypt, database), enclave, why);
    }

    private void refresh() {
        boolean on = ProtectedRead.active(profile.id());
        plain.setText(I18n.t(on ? "admin.protect.stop" : "admin.protect.start"));
        // Chiavi e cifratura vogliono il file di chiavi, cioè la lettura in chiaro accesa.
        keys.setDisable(!on || profile.readOnly() || keyStore.isEmpty());
        encrypt.setDisable(!on || profile.readOnly());
    }

    private void togglePlain() {
        if (ProtectedRead.active(profile.id())) {
            if (ProtectedRead.stop(app, profile)) {
                refresh();
            }
            return;
        }
        Fx.on(app.inBackground(() -> ProtectedRead.savedPassword(app, profile)), this::askKeyStore,
                e -> Fx.error(I18n.t("admin.protect.start"), e));
    }

    private void askKeyStore(char[] saved) {
        TextField file = new TextField(keyStore);
        Button browse = new Button(I18n.t("admin.protect.browse"));
        browse.setOnAction(e -> {
            File chosen = FileDialogs.open(FileDialogs.Kind.OTHER, new FileChooser(),
                    browse.getScene().getWindow());
            if (chosen != null) {
                file.setText(chosen.getAbsolutePath());
            }
        });
        PasswordField password = new PasswordField();
        password.setText(new String(saved));
        GridPane form = form();
        row(form, 0, "admin.protect.keyStore", file);
        form.add(browse, 2, 0);
        row(form, 1, "admin.keys.password", password);
        Label note = new Label(I18n.t("admin.protect.note"));
        note.setWrapText(true);
        note.setMaxWidth(480);
        if (confirmed("admin.protect.start", new VBox(8, form, note)) && !file.getText().isBlank()
                && !password.getText().isEmpty()) {
            keyStore = file.getText().strip();
            if (ProtectedRead.start(app, profile, protection, keyStore, password.getText().toCharArray())) {
                refresh();
            }
        }
    }

    /** Esegue sul server, su una connessione laterale della sessione. */
    private <T> CompletableFuture<T> onServer(ConnectionProfile target, Work<T> work) {
        return app.sessions().connect(target).thenCompose(s -> s.readAside(work::run));
    }

    @FunctionalInterface
    private interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    private void columnKeys() {
        TextField alias = new TextField("dc_chiave_master");
        TextField master = new TextField("CMK_DeerClient");
        TextField column = new TextField("CEK_DeerClient");
        GridPane form = form();
        row(form, 0, "admin.protect.alias", alias);
        row(form, 1, "admin.protect.masterKey", master);
        row(form, 2, "admin.protect.columnKey", column);
        if (!confirmed("admin.protect.keys", form)) {
            return;
        }
        String[] names = {alias.getText().strip(), master.getText().strip(), column.getText().strip()};
        String store = keyStore;
        CompletableFuture<char[]> password = app.inBackground(() -> ProtectedRead.savedPassword(app, profile));
        Fx.on(password.thenCompose(p -> onServer(profile,
                c -> protection.createKeys(c, store, p, names[0], names[1], names[2]))),
                statements -> AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                        I18n.t("admin.protect.keys"), I18n.t("admin.protect.keysNote"), null, () -> statements,
                        List.of()), openInEditor, reload),
                e -> Fx.error(I18n.t("admin.protect.keys"), e));
    }

    private void encryptColumn() {
        Fx.on(onServer(profile, protection::columnKeys), this::encryptColumn,
                e -> Fx.error(I18n.t("admin.protect.encrypt"), e));
    }

    private void encryptColumn(List<String> keyNames) {
        TextField schema = new TextField("dbo");
        TextField table = new TextField();
        TextField column = new TextField();
        ComboBox<String> key = new ComboBox<>();
        key.getItems().setAll(keyNames);
        if (!keyNames.isEmpty()) {
            key.setValue(keyNames.getFirst());
        }
        CheckBox deterministic = new CheckBox(I18n.t("admin.protect.deterministic"));
        deterministic.setSelected(true);
        GridPane form = form();
        row(form, 0, "admin.protect.schema", schema);
        row(form, 1, "admin.protect.table", table);
        row(form, 2, "admin.protect.column", column);
        row(form, 3, "admin.protect.columnKey", key);
        form.add(deterministic, 1, 4);
        Label limits = new Label(I18n.t("admin.protect.limits"));
        limits.setWrapText(true);
        limits.setMaxWidth(560);
        TextArea script = new TextArea();
        script.setEditable(false);
        script.setPrefRowCount(8);
        A11y.name(script, I18n.t("objects.sqlPreview"));
        Label status = new Label();
        status.setWrapText(true);
        status.setMaxWidth(560);
        Button estimate = new Button(I18n.t("admin.protect.estimate"));
        Button run = new Button(I18n.t("objects.run"));
        Button cancel = new Button(I18n.t("admin.run.stop"));
        run.setDisable(true);
        cancel.setDisable(true);
        ColumnProtection.Column[] ready = {null};
        AtomicBoolean cancelled = new AtomicBoolean();
        for (var property : List.of(schema.textProperty(), table.textProperty(), column.textProperty(),
                key.valueProperty(), deterministic.selectedProperty())) {
            property.addListener(o -> run.setDisable(true));
        }
        estimate.setOnAction(e -> {
            if (key.getValue() == null) {
                status.setText(I18n.t("admin.protect.noKey"));
                return;
            }
            var chosen = new ColumnProtection.Column(schema.getText().strip(), table.getText().strip(),
                    column.getText().strip(), key.getValue(), deterministic.isSelected());
            status.setText(I18n.t("admin.keys.loading"));
            Fx.on(onServer(profile, c -> protection.estimate(c, chosen)), result -> {
                ready[0] = chosen;
                script.setText(result.script());
                status.setText(I18n.t("admin.protect.cost", result.rows(), result.extraBytes() / 1024,
                        result.seconds()));
                run.setDisable(false);
            }, error -> status.setText(Fx.message(error)));
        });
        run.setOnAction(e -> {
            if (deer.client.app.readonly.ReadOnlyNotice.blocked("admin")
                    || !Fx.confirm(I18n.t("admin.protect.encrypt"),
                            deer.client.app.objects.SqlActionDialog.confirmRun(app, profile) + "\n\n"
                                    + script.getText() + "\n\n" + I18n.t("admin.protect.backupFirst"))) {
                return;
            }
            ColumnProtection.Column chosen = ready[0];
            run.setDisable(true);
            estimate.setDisable(true);
            cancel.setDisable(false);
            cancelled.set(false);
            long[] reached = {0};
            Fx.on(onServer(profile, c -> protection.encrypt(c, chosen, rows -> {
                reached[0] = rows;
                Platform.runLater(() -> status.setText(I18n.t("admin.protect.copied", rows)));
            }, cancelled::get)), rows -> {
                status.setText(I18n.t("admin.protect.done", rows));
                estimate.setDisable(false);
                cancel.setDisable(true);
            }, error -> {
                status.setText(I18n.t("admin.protect.stopped", reached[0], Fx.message(error)));
                estimate.setDisable(false);
                cancel.setDisable(true);
            });
        });
        cancel.setOnAction(e -> cancelled.set(true));
        VBox box = new VBox(8, form, limits, script, new HBox(8, estimate, run, cancel), status);
        Dialog<ButtonType> dialog = dialog("admin.protect.encrypt", box, ButtonType.CLOSE);
        dialog.setOnHidden(e -> cancelled.set(true));
        dialog.show();
    }

    private void encryptDatabase() {
        TextField name = new TextField();
        TextField certificate = new TextField();
        TextField file = new TextField();
        TextField keyFile = new TextField();
        PasswordField password = new PasswordField();
        ComboBox<ConnectionProfile> test = new ComboBox<>();
        test.getItems().setAll(app.connections().all().stream()
                .filter(p -> p.driverId().equals(profile.driverId()) && !p.id().equals(profile.id())
                        && !p.readOnly()).toList());
        test.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String text) {
                return null;
            }
        });
        GridPane form = form();
        row(form, 0, "admin.keys.database", name);
        row(form, 1, "admin.keys.byCertificate", certificate);
        row(form, 2, "admin.protect.testServer", test);
        row(form, 3, "admin.keys.file", file);
        row(form, 4, "admin.keys.keyFile", keyFile);
        row(form, 5, "admin.keys.password", password);
        Label note = new Label(I18n.t("admin.protect.tdeNote"));
        note.setWrapText(true);
        note.setMaxWidth(560);
        Label status = new Label();
        status.setWrapText(true);
        status.setMaxWidth(560);
        Button verify = new Button(I18n.t("admin.protect.verify"));
        Button enable = new Button(I18n.t("admin.protect.enable"));
        enable.setDisable(true);
        for (var property : List.of(certificate.textProperty(), file.textProperty(), keyFile.textProperty())) {
            property.addListener(o -> enable.setDisable(true));
        }
        Dialog<ButtonType> dialog = dialog("admin.protect.tde",
                new VBox(8, note, form, new HBox(8, verify, enable), status), ButtonType.CLOSE);
        verify.setOnAction(e -> {
            ConnectionProfile target = test.getValue();
            if (target == null || certificate.getText().isBlank() || file.getText().isBlank()
                    || keyFile.getText().isBlank() || password.getText().isEmpty()
                    || deer.client.app.readonly.ReadOnlyNotice.blocked("admin")
                    || !Fx.confirm(I18n.t("admin.protect.verify"),
                            deer.client.app.objects.SqlActionDialog.confirmRun(app, target) + "\n\n"
                                    + I18n.t("admin.protect.verifyNote"))) {
                return;
            }
            String cert = certificate.getText().strip();
            String from = file.getText().strip();
            String privateKey = keyFile.getText().strip();
            char[] secret = password.getText().toCharArray();
            status.setText(I18n.t("admin.keys.loading"));
            Fx.on(onServer(profile, c -> protection.thumbprint(c, cert))
                    .thenCompose(print -> onServer(target,
                            c -> protection.verifyCopy(c, from, privateKey, secret, print))), ok -> {
                status.setText(I18n.t(ok ? "admin.protect.verified" : "admin.protect.notVerified"));
                enable.setDisable(!ok);
            }, error -> status.setText(Fx.message(error)));
        });
        enable.setOnAction(e -> {
            String db = name.getText().strip();
            if (!db.isEmpty()) {
                var statements = protection.encryptDatabase(db, certificate.getText().strip());
                dialog.close();
                AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.protect.tde"),
                        I18n.t("admin.protect.tdeNote"), null, () -> statements, List.of()), openInEditor, reload);
            }
        });
        dialog.show();
    }

    private Dialog<ButtonType> dialog(String titleKey, javafx.scene.Node content, ButtonType... buttons) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(plain.getScene().getWindow());
        dialog.setTitle(I18n.t(titleKey));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(buttons);
        dialog.setResizable(true);
        return dialog;
    }

    private boolean confirmed(String titleKey, javafx.scene.Node content) {
        return dialog(titleKey, content, ButtonType.OK, ButtonType.CANCEL).showAndWait()
                .filter(b -> b == ButtonType.OK).isPresent();
    }

    private static GridPane form() {
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        return form;
    }

    private static void row(GridPane form, int row, String key, Control control) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(control);
        A11y.name(control, label.getText());
        control.setPrefWidth(320);
        form.add(label, 0, row);
        form.add(control, 1, row);
    }
}
