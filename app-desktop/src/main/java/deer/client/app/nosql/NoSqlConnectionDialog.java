package deer.client.app.nosql;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.nosql.NoSqlConnection;
import deer.client.db.nosql.NoSqlPlugin;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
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
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * Il profilo di un motore non SQL: server, porta, database, utente, password
 * (nell'archivio del sistema, mai nel profilo), sola lettura, un indirizzo
 * scritto a mano senza password, proprietà del driver e TLS (solo percorsi
 * di file). La prova apre e chiude una connessione con i valori scritti.
 */
public final class NoSqlConnectionDialog {

    /** Il profilo e la password scritta; {@code passwordChanged} falso se non è stata toccata. */
    public record Result(ConnectionProfile profile, Secret password, boolean passwordChanged) {}

    private final AppContext app;
    private final ConnectionProfile original;
    private final ComboBox<NoSqlPlugin> engine = new ComboBox<>();
    private final TextField name = new TextField();
    private final ComboBox<Environment> environment = new ComboBox<>(
            FXCollections.observableArrayList(Environment.values()));
    private final TextField folder = new TextField();
    private final TextField host = new TextField();
    private final Spinner<Integer> port = new Spinner<>(0, 65_535, 0);
    private final TextField database = new TextField();
    private final TextField user = new TextField();
    private final PasswordField password = new PasswordField();
    private final CheckBox savePassword = new CheckBox(I18n.t("conn.savePassword"));
    private final CheckBox readOnly = new CheckBox(I18n.t("conn.readOnly"));
    private final TextField url = new TextField();
    private final TextArea properties = new TextArea();
    private final ComboBox<SslMode> sslMode = new ComboBox<>(FXCollections.observableArrayList(SslMode.values()));
    private final TextField ca = new TextField();
    private final TextField cert = new TextField();
    private final TextField key = new TextField();
    private final Label testResult = new Label();
    private final VBox fields = new VBox(10);
    private final ScrollPane fieldsScroll = new ScrollPane(fields);
    private boolean passwordTouched;

    private NoSqlConnectionDialog(AppContext app, ConnectionProfile original) {
        this.app = app;
        this.original = original;
    }

    public static Optional<Result> show(AppContext app, ConnectionProfile profile) {
        return new NoSqlConnectionDialog(app, profile).run();
    }

    private Optional<Result> run() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        boolean existing = app.connections().byId(original.id()).isPresent();
        dialog.setTitle(I18n.t("nosql.conn.title"));
        deer.client.app.ui.DialogHeader.install(dialog, existing ? Icon.DATABASE : Icon.NEW_CONNECTION,
                I18n.t(existing ? "nosql.conn.edit" : "nosql.conn.new"), I18n.t("nosql.conn.subtitle"));
        dialog.getDialogPane().getStyleClass().add("connection-dialog");
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().setContent(form());
        fill();
        // Con «Avanzate» e «TLS» aperte i campi scorrono: la prova e i pulsanti restano sullo schermo.
        deer.client.app.shell.WindowFit.limit(dialog, fieldsScroll, fields);
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            String problem = validate();
            if (problem != null) {
                Fx.error(I18n.t("conn.invalid"), problem);
                e.consume();
            }
        });
        Optional<ButtonType> answer = dialog.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            password.clear();
            return Optional.empty();
        }
        Result r = new Result(build(), Secret.of(password.getText()), passwordTouched);
        password.clear();
        return Optional.of(r);
    }

    private VBox form() {
        engine.setItems(FXCollections.observableArrayList(app.noSql().all()));
        engine.setCellFactory(l -> engineCell());
        engine.setButtonCell(engineCell());
        engine.valueProperty().addListener((o, a, b) -> adapt(a));
        port.setEditable(true);
        port.setPrefWidth(110);
        password.textProperty().addListener((o, a, b) -> passwordTouched = true);
        url.setPromptText(I18n.t("nosql.conn.urlHint"));
        properties.setPromptText(I18n.t("nosql.conn.propertiesHint"));
        properties.setPrefRowCount(3);
        sslMode.setButtonCell(sslCell());
        sslMode.setCellFactory(l -> sslCell());
        Button test = Icons.with(new Button(I18n.t("conn.test")), Icon.CHECK);
        test.setOnAction(e -> test());
        testResult.setWrapText(true);
        testResult.setMaxWidth(460);

        GridPane main = grid();
        int r = 0;
        main.addRow(r++, new Label(I18n.t("nosql.conn.engine")), engine);
        main.addRow(r++, new Label(I18n.t("conn.name")), name);
        main.addRow(r++, new Label(I18n.t("conn.environment")), environment);
        main.addRow(r++, new Label(I18n.t("conn.folder")), folder);
        main.addRow(r++, new Label(I18n.t("conn.host")), new HBox(6, host, new Label(I18n.t("conn.port")), port));
        HBox.setHgrow(host, Priority.ALWAYS);
        main.addRow(r++, new Label(I18n.t("nosql.conn.database")), database);
        main.addRow(r++, new Label(I18n.t("conn.user")), user);
        main.addRow(r++, new Label(I18n.t("password.label")), password);
        main.add(new HBox(16, savePassword, readOnly), 1, r++);
        main.getStyleClass().addAll("form-grid", "form-card");

        GridPane advanced = grid();
        advanced.addRow(0, new Label(I18n.t("nosql.conn.url")), url);
        advanced.addRow(1, new Label(I18n.t("nosql.conn.properties")), properties);
        advanced.getStyleClass().add("form-grid");
        TitledPane advancedPane = new TitledPane(I18n.t("conn.advanced"), advanced);
        advancedPane.setExpanded(!original.customUrl().isEmpty() || !original.properties().isEmpty());
        advancedPane.getStyleClass().add("card-pane");

        GridPane tls = grid();
        tls.addRow(0, new Label(I18n.t("nosql.conn.tlsMode")), sslMode);
        tls.addRow(1, new Label(I18n.t("nosql.conn.tlsCa")), fileRow(ca));
        tls.addRow(2, new Label(I18n.t("nosql.conn.tlsCert")), fileRow(cert));
        tls.addRow(3, new Label(I18n.t("nosql.conn.tlsKey")), fileRow(key));
        tls.getStyleClass().add("form-grid");
        TitledPane tlsPane = new TitledPane("TLS", tls);
        tlsPane.setExpanded(original.options().ssl().mode() != SslMode.DEFAULT);
        tlsPane.getStyleClass().add("card-pane");

        Label note = new Label(I18n.t("nosql.conn.note"));
        note.setWrapText(true);
        // Dentro lo scorrimento l'altezza si chiede senza larghezza: senza questa la nota conterebbe una riga sola.
        note.setPrefWidth(600);
        note.getStyleClass().add("muted");
        HBox testRow = new HBox(10, test, testResult);
        fields.getChildren().setAll(main, advancedPane, tlsPane, note);
        fieldsScroll.setId("nosql-fields");
        fieldsScroll.setFitToWidth(true);
        fieldsScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(fieldsScroll, Priority.ALWAYS);
        VBox box = new VBox(10, fieldsScroll, testRow);
        box.setPadding(new Insets(8));
        box.setPrefWidth(640);
        A11y.form(box);
        return box;
    }

    private HBox fileRow(TextField field) {
        Button browse = Icons.only(new Button(), Icon.FOLDER, I18n.t("conn.browse"));
        browse.setOnAction(e -> {
            File f = FileDialogs.open(FileDialogs.Kind.OTHER, new FileChooser(), Fx.owner());
            if (f != null) {
                field.setText(f.getAbsolutePath());
            }
        });
        HBox.setHgrow(field, Priority.ALWAYS);
        return new HBox(6, field, browse);
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        return g;
    }

    private ListCell<NoSqlPlugin> engineCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(NoSqlPlugin p, boolean empty) {
                super.updateItem(p, empty);
                setText(empty || p == null ? null : p.displayName());
            }
        };
    }

    private ListCell<SslMode> sslCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(SslMode m, boolean empty) {
                super.updateItem(m, empty);
                setText(empty || m == null ? null : switch (m) {
                    case DEFAULT -> I18n.t("nosql.conn.tlsDefault");
                    case DISABLE -> I18n.t("nosql.conn.tlsOff");
                    case REQUIRE -> I18n.t("nosql.conn.tlsRequire");
                    case VERIFY_CA -> I18n.t("nosql.conn.tlsVerifyCa");
                    case VERIFY_FULL -> I18n.t("nosql.conn.tlsVerifyFull");
                });
            }
        };
    }

    /**
     * La porta dopo la scelta del motore: la sua, se non c'era o era ancora
     * quella proposta dal motore di prima ({@code previous}); una scritta a mano resta.
     */
    static int portFor(int current, int previous, int next) {
        return current == 0 || current == previous ? next : current;
    }

    private void adapt(NoSqlPlugin previous) {
        NoSqlPlugin p = engine.getValue();
        if (p == null) {
            return;
        }
        port.getValueFactory().setValue(portFor(port.getValue() == null ? 0 : port.getValue(),
                previous == null ? 0 : previous.defaultPort(), p.defaultPort()));
        database.setPromptText(p.databaseHint());
        host.setPromptText("localhost");
    }

    private void fill() {
        engine.setValue(app.noSql().byId(original.driverId()).orElse(engine.getItems().isEmpty() ? null
                : engine.getItems().getFirst()));
        name.setText(original.name());
        environment.setValue(original.environment());
        folder.setText(original.folder());
        host.setText(original.host());
        port.getValueFactory().setValue(portFor(original.port(), 0,
                engine.getValue() == null ? 0 : engine.getValue().defaultPort()));
        database.setText(original.database());
        user.setText(original.user());
        savePassword.setSelected(original.savePassword());
        readOnly.setSelected(original.readOnly());
        url.setText(original.customUrl());
        StringBuilder props = new StringBuilder();
        original.properties().forEach((k, v) -> props.append(k).append('=').append(v).append('\n'));
        properties.setText(props.toString().strip());
        SslSettings ssl = original.options().ssl();
        sslMode.setValue(ssl.mode());
        ca.setText(ssl.caCertificate());
        cert.setText(ssl.clientCertificate());
        key.setText(ssl.clientKey());
        passwordTouched = false;
        adapt(engine.getValue());
    }

    /** Le proprietà scritte una per riga, {@code chiave=valore}. */
    static Map<String, String> parseProperties(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : text.split("\\R")) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            int eq = l.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException(I18n.t("nosql.conn.badProperty", l));
            }
            out.put(l.substring(0, eq).strip(), l.substring(eq + 1).strip());
        }
        return out;
    }

    private String validate() {
        if (engine.getValue() == null) {
            return I18n.t("nosql.conn.noEngine");
        }
        try {
            Map<String, String> props = parseProperties(properties.getText());
            for (String k : props.keySet()) {
                if (k.toLowerCase(java.util.Locale.ROOT).contains("password")
                        || k.toLowerCase(java.util.Locale.ROOT).contains("secret")) {
                    return I18n.t("nosql.conn.secretProperty", k);
                }
            }
        } catch (IllegalArgumentException e) {
            return Fx.message(e);
        }
        return null;
    }

    private ConnectionProfile build() {
        SslSettings ssl = new SslSettings(sslMode.getValue(), ca.getText(), cert.getText(), key.getText());
        return new ConnectionProfile(original.id(), name.getText(), engine.getValue().id(), host.getText(),
                port.getValue() == null ? 0 : port.getValue(), database.getText(), user.getText(), url.getText(),
                parseProperties(properties.getText()), environment.getValue(), folder.getText(), readOnly.isSelected(),
                true, savePassword.isSelected(), original.options().withSsl(ssl));
    }

    /** Apre e chiude una connessione con i valori scritti, in background. */
    private void test() {
        String problem = validate();
        if (problem != null) {
            testResult.setText(problem);
            return;
        }
        ConnectionProfile p = app.policy().apply(build());
        NoSqlPlugin plugin = engine.getValue();
        Optional<Secret> typed = passwordTouched ? Optional.of(Secret.of(password.getText())) : Optional.empty();
        testResult.setText(I18n.t("nosql.working"));
        // Anche l'archivio delle password del sistema, che può fermarsi, si legge in background.
        CompletableFuture<String> f = app.inBackground(() -> {
            try (Secret pw = typed.isPresent() ? typed.get()
                    : app.credentials().password(original).orElse(Secret.of(""));
                    NoSqlConnection c = plugin.open(p, pw)) {
                return c.serverVersion();
            }
        });
        Fx.on(f, v -> testResult.setText(I18n.t("nosql.conn.testOk", v)), e -> testResult.setText(Fx.message(e)));
    }
}
