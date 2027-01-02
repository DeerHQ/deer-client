package deer.client.app;

import deer.client.app.shell.FileDialogs;
import deer.client.db.admin.NetworkFiles;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;

/** Compila l'URL di una connessione da una directory LDAP o da un pacchetto wallet, senza scriverlo a mano. */
final class OracleAddresses {
    private OracleAddresses() {}

    private static NetworkFiles files(AppContext app, String driverId) {
        return app.plugins().byId(driverId).flatMap(p -> p.admin().networkFiles()).orElse(null);
    }

    static void ldap(AppContext app, String driverId, TextField url) {
        NetworkFiles files = files(app, driverId);
        if (files == null) {
            return;
        }
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        List<TextField> fields = new java.util.ArrayList<>();
        for (String key : List.of("server", "port", "base", "name")) {
            TextField field = new TextField(key.equals("port") ? "389" : "");
            String text = "conn.ldap." + key;
            Label label = new Label(I18n.t(text));
            label.setLabelFor(field);
            grid.addRow(fields.size(), label, field);
            fields.add(field);
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(url.getScene().getWindow());
        dialog.setTitle(I18n.t("conn.fromLdap"));
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().filter(b -> b == ButtonType.OK).isPresent()
                && fields.stream().noneMatch(f -> f.getText().isBlank())
                && fields.get(1).getText().strip().matches("[0-9]{1,5}")) {
            url.setText(files.ldapUrl(fields.get(0).getText().strip(),
                    Integer.parseInt(fields.get(1).getText().strip()), fields.get(2).getText().strip(),
                    fields.get(3).getText().strip()));
        }
    }

    static void wallet(AppContext app, String driverId, TextField url,
            java.util.function.BiConsumer<java.util.Map<String, String>, String> useStore) {
        NetworkFiles files = files(app, driverId);
        if (files == null) {
            return;
        }
        var window = url.getScene().getWindow();
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("ZIP", "*.zip"));
        File zip = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, window);
        if (zip == null) {
            return;
        }
        // La cartella la sceglie l'utente: il pacchetto contiene le chiavi della connessione.
        File folder = FileDialogs.directory(FileDialogs.Kind.OTHER, new DirectoryChooser(), window);
        if (folder == null) {
            return;
        }
        Fx.on(app.inBackground(() -> files.aliases(extract(zip.toPath(), folder.toPath()))), aliases -> {
            if (aliases.isEmpty()) {
                Fx.info(I18n.t("conn.fromWallet"), I18n.t("conn.wallet.badZip"));
                return;
            }
            ChoiceDialog<String> choice = new ChoiceDialog<>(aliases.getFirst(), aliases);
            choice.initOwner(window);
            choice.setTitle(I18n.t("conn.fromWallet"));
            choice.setHeaderText(I18n.t("conn.wallet.alias"));
            choice.showAndWait().ifPresent(alias -> {
                url.setText(files.walletUrl(folder.getAbsolutePath(), alias));
                askPassword(app, files, folder.toPath(), useStore);
            });
        }, e -> Fx.error(I18n.t("conn.fromWallet"), e));
    }

    /** Un ewallet.p12 si apre con la password; il wallet SSO no, e si dice perché. */
    private static void askPassword(AppContext app, NetworkFiles files, Path folder,
            java.util.function.BiConsumer<java.util.Map<String, String>, String> useStore) {
        Fx.on(app.inBackground(() -> files.walletStore(folder.toString())), store -> {
            if (store.isEmpty()) {
                useStore.accept(store, "");
                if (Files.exists(folder.resolve("cwallet.sso"))) {
                    Fx.info(I18n.t("conn.fromWallet"), I18n.t("conn.wallet.sso"));
                }
                return;
            }
            PasswordField password = new PasswordField();
            Label label = new Label(I18n.t("conn.wallet.password"));
            label.setLabelFor(password);
            Dialog<ButtonType> dialog = new Dialog<>();
            dialog.setTitle(I18n.t("conn.fromWallet"));
            dialog.getDialogPane().setContent(new javafx.scene.layout.HBox(8, label, password));
            dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
            if (dialog.showAndWait().filter(b -> b == ButtonType.OK).isEmpty() || password.getText().isEmpty()) {
                useStore.accept(java.util.Map.of(), "");
                return;
            }
            String secret = password.getText();
            Fx.on(app.inBackground(() -> opens(folder.resolve("ewallet.p12"), secret.toCharArray())), ok -> {
                if (ok) {
                    useStore.accept(store, secret);
                } else {
                    Fx.info(I18n.t("conn.fromWallet"), I18n.t("conn.wallet.badPassword"));
                }
            }, e -> Fx.error(I18n.t("conn.fromWallet"), e));
        }, e -> Fx.error(I18n.t("conn.fromWallet"), e));
    }

    /** Vero se il file PKCS12 si apre con le classi del JDK e ha qualcosa dentro. */
    static boolean opens(Path wallet, char[] password) {
        try (InputStream in = Files.newInputStream(wallet)) {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(in, password);
            return store.size() > 0;
        } catch (IOException | GeneralSecurityException e) {
            return false;
        }
    }

    /** Estrae i soli file, senza sottocartelle; restituisce il testo di tnsnames.ora. */
    private static String extract(Path zip, Path folder) {
        try (InputStream raw = Files.newInputStream(zip); ZipInputStream in = new ZipInputStream(raw)) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                String name = e.getName();
                if (!e.isDirectory() && name.matches("[A-Za-z0-9_.-]+") && !name.startsWith(".")) {
                    Files.copy(in, folder.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Path names = folder.resolve("tnsnames.ora");
            return Files.exists(names) ? Files.readString(names, StandardCharsets.ISO_8859_1) : "";
        } catch (IOException x) {
            throw new UncheckedIOException(x);
        }
    }
}
