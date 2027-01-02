package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.ImportedConnection;
import deer.client.db.admin.NetworkFiles;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** I file di rete del motore: apertura, controllo, salvataggio con copia di riserva e prova di un alias. */
final class NetworkFilesWindow {
    private final NetworkFiles files;
    private final TextArea editor = new TextArea();
    private final Label status = new Label();
    private final Button save = new Button(I18n.t("network.save"));
    private final Button restore = new Button(I18n.t("network.restore"));
    private Stage stage;
    private Path file;
    private Charset charset = StandardCharsets.UTF_8;
    private boolean crlf;
    private String loaded = "";

    private NetworkFilesWindow(NetworkFiles files) {
        this.files = files;
    }

    static void show(AppContext app, ConnectionProfile profile, NetworkFiles files) {
        if (OpenWindows.find(NetworkFilesWindow.class, profile).isPresent()) {
            return;
        }
        NetworkFilesWindow w = new NetworkFilesWindow(files);
        w.build(profile.name());
        OpenWindows.opened(w.stage, w, profile);
    }

    private void build(String name) {
        Button open = new Button(I18n.t("network.open"));
        open.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            File chosen = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, stage);
            if (chosen != null) {
                load(chosen.toPath());
            }
        });
        save.setOnAction(e -> save());
        restore.setOnAction(e -> restore());
        save.setDisable(true);
        restore.setDisable(true);
        TextField alias = new TextField();
        A11y.name(alias, I18n.t("network.alias"));
        alias.setPromptText(I18n.t("network.alias"));
        Button test = new Button(I18n.t("network.test"));
        test.setOnAction(e -> test(alias.getText()));
        A11y.name(editor, I18n.t("network.editor"));
        editor.setStyle("-fx-font-family: monospace;");
        editor.textProperty().addListener((o, a, b) -> check());
        status.setWrapText(true);
        VBox root = new VBox(8, new HBox(8, open, save, restore), editor, new HBox(8, alias, test), status);
        root.setPadding(new Insets(10));
        VBox.setVgrow(editor, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("network.window.title", name), root, 900, 640);
    }

    private void check() {
        int line = files.errorLine(editor.getText());
        status.setText(line == 0 ? I18n.t("network.syntaxOk") : I18n.t("network.syntaxError", line));
    }

    private static Path backup(Path path) {
        return path.resolveSibling(path.getFileName() + ".bak");
    }

    private record Read(String text, Charset charset, boolean crlf, boolean hasBackup) {}

    private void load(Path path) {
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                byte[] bytes = Files.readAllBytes(path);
                Charset used = StandardCharsets.UTF_8;
                String text;
                try {
                    text = used.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                } catch (CharacterCodingException e) {
                    used = StandardCharsets.ISO_8859_1;
                    text = new String(bytes, used);
                }
                return new Read(text.replace("\r\n", "\n"), used, text.contains("\r\n"),
                        Files.exists(backup(path)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), read -> {
            file = path;
            charset = read.charset();
            crlf = read.crlf();
            editor.setText(read.text());
            loaded = editor.getText();
            save.setDisable(false);
            restore.setDisable(!read.hasBackup());
        }, e -> status.setText(Fx.message(e)));
    }

    private boolean confirm(String message) {
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, message, ButtonType.OK, ButtonType.CANCEL);
        alert.initOwner(stage);
        alert.getDialogPane().setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        return alert.showAndWait().filter(b -> b == ButtonType.OK).isPresent();
    }

    private void save() {
        String text = editor.getText();
        // Senza modifiche non si riscrive: il file resta identico byte per byte.
        if (text.equals(loaded)) {
            status.setText(I18n.t("network.unchanged"));
            return;
        }
        String warning = files.errorLine(text) == 0 ? "" : "\n\n" + I18n.t("network.saveBroken");
        Path target = file;
        if (!confirm(I18n.t("network.saveConfirm", target.getFileName(), backup(target).getFileName()) + warning)) {
            return;
        }
        byte[] bytes = (crlf ? text.replace("\n", "\r\n") : text).getBytes(charset);
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.copy(target, backup(target), StandardCopyOption.REPLACE_EXISTING);
                Files.write(target, bytes);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), done -> {
            loaded = text;
            restore.setDisable(false);
            status.setText(I18n.t("network.saved"));
        }, e -> status.setText(Fx.message(e)));
    }

    private void restore() {
        Path target = file;
        if (!confirm(I18n.t("network.restore") + "?")) {
            return;
        }
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.copy(backup(target), target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), done -> {
            load(target);
            status.setText(I18n.t("network.restored"));
        }, e -> status.setText(Fx.message(e)));
    }

    private void test(String alias) {
        ImportedConnection found = files.alias(editor.getText(), alias).orElse(null);
        if (found == null) {
            status.setText(I18n.t("network.noName"));
            return;
        }
        String host = found.host();
        String port = String.valueOf(found.port());
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(host, found.port()), 5000);
                return "network.reachable";
            } catch (ConnectException e) {
                return "network.noListener";
            } catch (IOException | IllegalArgumentException e) {
                return "network.unreachable";
            }
        }), key -> status.setText(I18n.t(key, host, port, found.database())),
                e -> status.setText(Fx.message(e)));
    }
}
