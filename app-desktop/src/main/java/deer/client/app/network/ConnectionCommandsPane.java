package deer.client.app.network;

import deer.client.app.I18n;
import deer.client.core.ConnectionCommand;
import deer.client.core.ConnectionHooks;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * La scheda «Comandi» della finestra della connessione: il comando da
 * eseguire prima di connettersi (per esempio una VPN o un port-forward),
 * quello dopo la disconnessione e quello che stampa la password, ognuno con
 * il suo tempo massimo; i primi due con la porta da aspettare. Il testo si
 * esegue solo dopo che l'utente lo ha approvato ({@link CommandConfirm}).
 */
public final class ConnectionCommandsPane {
    private final Editor before = new Editor("before", true);
    private final Editor after = new Editor("after", true);
    private final Editor password = new Editor("password", false);
    private final ComboBox<PasswordPresets.Preset> presets = new ComboBox<>();

    /** I campi di un comando. */
    private static final class Editor {
        final TextArea command = new TextArea();
        final Spinner<Integer> timeout = new Spinner<>(0, ConnectionCommand.MAX_TIMEOUT_SECONDS, 0);
        final TextField waitHost = new TextField();
        final Spinner<Integer> waitPort = new Spinner<>(0, 65_535, 0);
        final boolean canWait;

        Editor(String id, boolean canWait) {
            this.canWait = canWait;
            command.setId("cmd-" + id);
            command.setPrefRowCount(2);
            command.setWrapText(true);
            timeout.setEditable(true);
            timeout.setPrefWidth(100);
            waitPort.setEditable(true);
            waitPort.setPrefWidth(100);
            waitHost.setPromptText("127.0.0.1");
            waitHost.setPrefColumnCount(12);
        }

        void fill(ConnectionCommand c) {
            command.setText(c.command());
            timeout.getValueFactory().setValue(c.timeoutSeconds());
            waitHost.setText(c.waitHost());
            waitPort.getValueFactory().setValue(c.waitPort());
        }

        ConnectionCommand value() {
            return new ConnectionCommand(command.getText(), clamp(timeout.getValue(),
                    ConnectionCommand.MAX_TIMEOUT_SECONDS), canWait ? waitHost.getText() : "",
                    canWait ? clamp(waitPort.getValue(), 65_535) : 0);
        }

        Node node() {
            VBox box = new VBox(4, command, new HBox(6, new Label(I18n.t("conn.cmd.timeout")), timeout,
                    new Label(I18n.t("conn.startup.seconds"))));
            // Su una riga sola con il tempo massimo le etichette tradotte non ci stanno.
            if (canWait) {
                box.getChildren().add(new HBox(6, new Label(I18n.t("conn.cmd.waitPort")), waitHost, waitPort));
            }
            return box;
        }
    }

    private static int clamp(Integer v, int max) {
        return v == null ? 0 : Math.max(0, Math.min(max, v));
    }

    /** Il contenuto della scheda. */
    public Node node() {
        presets.getItems().setAll(PasswordPresets.all());
        presets.setPromptText(I18n.t("conn.cmd.preset"));
        presets.setId("cmd-presets");
        presets.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(PasswordPresets.Preset p) {
                return p == null ? "" : p.name();
            }

            @Override
            public PasswordPresets.Preset fromString(String s) {
                return null;
            }
        });
        presets.valueProperty().addListener((o, a, b) -> {
            if (b != null) {
                password.command.setText(b.template());
                password.command.requestFocus();
            }
        });
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(10);
        ColumnConstraints c0 = new ColumnConstraints(130);
        ColumnConstraints c1 = new ColumnConstraints();
        c1.setHgrow(Priority.ALWAYS);
        g.getColumnConstraints().addAll(c0, c1);
        int r = 0;
        g.addRow(r++, wrap(I18n.t("conn.cmd.before")), before.node());
        g.addRow(r++, wrap(I18n.t("conn.cmd.after")), after.node());
        g.addRow(r++, wrap(I18n.t("conn.cmd.password")), new VBox(4, presets, password.node()));
        Label note = new Label(I18n.t("conn.cmd.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        g.add(note, 1, r);
        g.getStyleClass().add("form-grid");
        g.setPadding(new Insets(8, 4, 4, 4));
        return g;
    }

    private static Label wrap(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        return l;
    }

    /** Riempie i campi. */
    public void fill(ConnectionHooks hooks) {
        before.fill(hooks.beforeConnect());
        after.fill(hooks.afterDisconnect());
        password.fill(hooks.credentialCommand());
    }

    /** I comandi scritti. */
    public ConnectionHooks hooks() {
        return new ConnectionHooks(before.value(), after.value(), password.value());
    }

    /** Vero se c'è un comando della password: allora il campo Password non serve. */
    public boolean passwordFromCommand() {
        return !password.command.getText().isBlank();
    }

    /** Il campo del comando della password, per chi deve reagire quando cambia. */
    public TextArea passwordCommandField() {
        return password.command;
    }

    /** Il problema da mostrare prima di salvare, o {@code null}. */
    public String validate() {
        if (PasswordPresets.Preset.hasPlaceholders(password.command.getText())) {
            return I18n.t("conn.cmd.placeholders");
        }
        return null;
    }
}
