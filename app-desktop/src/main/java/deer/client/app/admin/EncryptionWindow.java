package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.security.DatabaseEncryption;
import deer.client.db.security.KeyInventory;
import deer.client.db.security.KeyKind;
import deer.client.db.security.KeyVault;
import deer.client.db.security.SecurityKey;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.beans.Observable;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Cifratura dei database, chiavi e certificati con i loro avvisi. Creazioni e
 * copie passano da {@link AdminRunDialog}: anteprima con le password coperte,
 * conferma, sola lettura rispettata.
 */
public final class EncryptionWindow {
    private static EncryptionWindow last;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final KeyVault vault;
    private final Consumer<String> openInEditor;
    private final TableView<DatabaseEncryption> databases = new TableView<>();
    private final TableView<SecurityKey> keys = new TableView<>();
    private final Label problems = new Label();
    private final Label status = new Label();
    private final Button create = new Button(I18n.t("admin.keys.new"));
    private final Button copy = new Button(I18n.t("admin.keys.copy"));
    private final Stage stage;
    private String currentDatabase = "";

    private EncryptionWindow(AppContext app, ConnectionProfile profile, KeyVault vault,
            Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.vault = vault;
        this.openInEditor = openInEditor;

        column(databases, "admin.keys.database", 180, DatabaseEncryption::database);
        column(databases, "admin.keys.state", 200, EncryptionWindow::state);
        column(databases, "admin.keys.algorithm", 100, DatabaseEncryption::algorithm);
        column(databases, "admin.keys.protector", 220, d -> d.state() == DatabaseEncryption.State.OFF ? ""
                : d.protector().isEmpty() ? I18n.t("admin.keys.unknown") : d.protector());
        column(keys, "admin.keys.warnings", 240, EncryptionWindow::warnings);
        column(keys, "admin.keys.kind", 140, k -> kind(k.kind()));
        column(keys, "admin.keys.name", 180, SecurityKey::name);
        column(keys, "admin.keys.database", 100, SecurityKey::database);
        column(keys, "admin.keys.expiry", 100, k -> k.expiry() == null ? ""
                : DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(I18n.locale()).format(k.expiry()));
        column(keys, "admin.keys.uses", 220, EncryptionWindow::uses);
        column(keys, "admin.keys.lastCopy", 140, EncryptionWindow::lastCopy);
        column(keys, "admin.keys.algorithm", 100, SecurityKey::algorithm);
        A11y.name(databases, I18n.t("admin.keys.databases"));
        A11y.name(keys, I18n.t("admin.keys.keys"));
        databases.setPlaceholder(new Label(I18n.t("admin.keys.none")));
        keys.setPlaceholder(new Label(I18n.t("admin.keys.none")));
        databases.setPrefHeight(180);
        VBox.setVgrow(keys, Priority.ALWAYS);

        Button refresh = new Button(I18n.t("admin.keys.refresh"));
        refresh.setOnAction(e -> load());
        create.setOnAction(e -> create());
        copy.setOnAction(e -> copy(keys.getSelectionModel().getSelectedItem()));
        copy.setDisable(true);
        keys.getSelectionModel().selectedItemProperty().addListener((o, a, k) -> copy.setDisable(!copyable(k)));
        create.setDisable(profile.readOnly());
        if (profile.readOnly()) {
            create.setTooltip(new Tooltip(I18n.t("objects.readOnlyConnection")));
        }
        Button close = new Button(I18n.t("admin.run.close"));
        close.setCancelButton(true);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox buttons = new HBox(8, refresh, create, copy, spacer, close);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        problems.setWrapText(true);
        status.setWrapText(true);
        status.getStyleClass().add("muted");
        Label note = new Label(I18n.t("admin.keys.filesNote"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        VBox root = new VBox(8, title("admin.keys.databases"), databases, title("admin.keys.keys"), keys, problems,
                note, status, buttons);
        vault.columnProtection().ifPresent(protection -> root.getChildren().add(root.getChildren().size() - 1,
                new ProtectionActions(app, profile, protection, openInEditor, this::load).node()));
        root.setPadding(new Insets(12));
        this.stage = AdminWindows.open(I18n.t("admin.keys.title", profile.name()), root, 980, 720);
        close.setOnAction(e -> stage.hide());
    }

    /** Apre la finestra e legge dal server. */
    static void show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, Consumer<String> editor) {
        plugin.keyVault().ifPresent(vault -> {
            last = new EncryptionWindow(app, profile, vault, editor);
            last.load();
        });
    }

    /** Apre la finestra su un inventario già letto, per le prove. */
    public static EncryptionWindow preview(AppContext app, ConnectionProfile profile, KeyVault vault,
            KeyInventory inventory) {
        last = new EncryptionWindow(app, profile, vault, null);
        last.fill(inventory);
        return last;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** I testi degli avvisi, una riga per chiave, per le prove. */
    public List<String> warningTexts() {
        return keys.getItems().stream().map(EncryptionWindow::warnings).toList();
    }

    private void load() {
        status.setText(I18n.t("admin.keys.loading"));
        CompletableFuture<KeyInventory> read = app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(vault::read);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(read, this::fill, e -> status.setText(Fx.message(e)));
    }

    private void fill(KeyInventory inventory) {
        currentDatabase = inventory.currentDatabase();
        databases.getItems().setAll(inventory.databases());
        keys.getItems().setAll(inventory.keys());
        problems.setText(String.join("\n", inventory.problems().stream().map(deer.client.app.ExplanationTexts::text).toList()));
        status.setText("");
    }

    private static Label title(String key) {
        Label label = new Label(I18n.t(key));
        label.getStyleClass().add("object-form-title");
        return label;
    }

    private static <T> void column(TableView<T> table, String key, double width, Function<T, String> value) {
        TableColumn<T, String> column = new TableColumn<>(I18n.t(key));
        column.setPrefWidth(width);
        column.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
        table.getColumns().add(column);
    }

    private static String state(DatabaseEncryption d) {
        String key = "admin.keys.state." + d.state().name();
        return I18n.t(key, Math.round(d.percent()));
    }

    private static String kind(KeyKind kind) {
        String key = "admin.keys.kind." + kind.name();
        return I18n.t(key);
    }

    private static String warnings(SecurityKey k) {
        List<String> out = new ArrayList<>();
        for (SecurityKey.Warning w : k.warnings(LocalDate.now())) {
            String key = "admin.keys.warning." + w.name();
            out.add(I18n.t(key));
        }
        return String.join(", ", out);
    }

    private static String uses(SecurityKey k) {
        List<String> out = new ArrayList<>();
        for (SecurityKey.Use use : k.uses()) {
            String key = "admin.keys.use." + use.kind().name();
            out.add(I18n.t(key, use.name()));
        }
        return String.join(", ", out);
    }

    private static String lastCopy(SecurityKey k) {
        return switch (k.copy()) {
            case RECORDED -> DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(I18n.locale())
                    .format(k.lastCopy());
            case MISSING -> I18n.t("admin.keys.copy.missing");
            case UNKNOWN -> I18n.t("admin.keys.unknown");
            case NOT_APPLICABLE -> "";
        };
    }

    private boolean copyable(SecurityKey k) {
        return k != null && !profile.readOnly() && (k.kind() == KeyKind.MASTER_KEY
                || k.kind() == KeyKind.CERTIFICATE && k.copy() != SecurityKey.Copy.NOT_APPLICABLE);
    }

    private void create() {
        ComboBox<KeyKind> kind = new ComboBox<>();
        kind.getItems().setAll(KeyKind.values());
        kind.setValue(KeyKind.CERTIFICATE);
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(KeyKind k) {
                return k == null ? "" : kind(k);
            }

            @Override
            public KeyKind fromString(String text) {
                return null;
            }
        });
        TextField database = new TextField(currentDatabase);
        TextField name = new TextField();
        PasswordField password = new PasswordField();
        TextField subject = new TextField();
        TextField expiry = new TextField();
        expiry.setPromptText(LocalDate.now().plusYears(1).toString());
        TextField certificate = new TextField();
        GridPane form = form();
        row(form, 0, "admin.keys.kind", kind);
        row(form, 1, "admin.keys.database", database);
        row(form, 2, "admin.keys.name", name);
        row(form, 3, "admin.keys.password", password);
        row(form, 4, "admin.keys.subject", subject);
        row(form, 5, "admin.keys.expiry", expiry);
        row(form, 6, "admin.keys.byCertificate", certificate);
        Runnable enable = () -> {
            name.setDisable(kind.getValue() == KeyKind.MASTER_KEY);
            subject.setDisable(kind.getValue() != KeyKind.CERTIFICATE);
            expiry.setDisable(kind.getValue() != KeyKind.CERTIFICATE);
            certificate.setDisable(kind.getValue() != KeyKind.SYMMETRIC);
        };
        kind.valueProperty().addListener((o, a, b) -> enable.run());
        enable.run();
        List<Observable> inputs = List.of(kind.valueProperty(), database.textProperty(), name.textProperty(),
                password.textProperty(), subject.textProperty(), expiry.textProperty(), certificate.textProperty());
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.keys.newTitle"),
                I18n.t("admin.keys.passwordNote"), form,
                () -> vault.create(new KeyVault.NewKey(kind.getValue(),
                        database.getText().strip().equalsIgnoreCase(currentDatabase) ? "" : database.getText(),
                        name.getText(), password.getText(), subject.getText(), expiry.getText(),
                        certificate.getText())), inputs), openInEditor, this::load);
    }

    private void copy(SecurityKey key) {
        if (!copyable(key)) {
            return;
        }
        SecurityKey target = key.database().equalsIgnoreCase(currentDatabase)
                ? new SecurityKey(key.kind(), "", key.name(), key.algorithm(), key.expiry(), key.uses(), key.copy(),
                        key.lastCopy())
                : key;
        TextField file = new TextField();
        TextField keyFile = new TextField();
        keyFile.setDisable(key.kind() == KeyKind.MASTER_KEY);
        PasswordField password = new PasswordField();
        GridPane form = form();
        row(form, 0, "admin.keys.file", file);
        row(form, 1, "admin.keys.keyFile", keyFile);
        row(form, 2, "admin.keys.password", password);
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("admin.keys.copyTitle", key.name()),
                I18n.t("admin.keys.filesNote"), form,
                () -> vault.backup(target, file.getText(), keyFile.getText(), password.getText()),
                List.of(file.textProperty(), keyFile.textProperty(), password.textProperty())), openInEditor,
                this::load);
    }

    private static GridPane form() {
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(6);
        return form;
    }

    private static void row(GridPane form, int row, String key, javafx.scene.control.Control control) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(control);
        A11y.name(control, label.getText());
        control.setPrefWidth(360);
        form.addRow(row, label, control);
    }
}
