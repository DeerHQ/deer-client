package deer.client.app.network;

import deer.client.app.I18n;
import deer.client.core.ProxySettings;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;

/**
 * Tipo e autenticazione di un proxy: SOCKS 5 o HTTP {@code CONNECT}, utente
 * e password. La password va nell'archivio credenziali, mai nel file delle
 * connessioni; il campo resta vuoto se c'è già una password salvata, e la
 * cambia solo se l'utente scrive.
 */
public final class ProxyFields {
    final ComboBox<ProxySettings.ProxyType> type = new ComboBox<>(FXCollections.observableArrayList(
            ProxySettings.ProxyType.values()));
    final TextField user = new TextField();
    final PasswordField password = new PasswordField();
    final CheckBox save = new CheckBox(I18n.t("conn.proxy.save"));
    private boolean touched;

    public ProxyFields() {
        type.setId("proxy-type");
        user.setId("proxy-user");
        password.setId("proxy-password");
        type.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(ProxySettings.ProxyType t) {
                return t == null ? "" : t == ProxySettings.ProxyType.HTTP ? "HTTP CONNECT" : "SOCKS 5";
            }

            @Override
            public ProxySettings.ProxyType fromString(String s) {
                return null;
            }
        });
        type.setValue(ProxySettings.ProxyType.SOCKS5);
        password.textProperty().addListener((o, a, b) -> touched = true);
        password.setPromptText(I18n.t("conn.proxy.passwordHint"));
    }

    /** Il tipo di proxy. */
    public Node typeNode() {
        return type;
    }

    /**
     * Aggiunge alla griglia le righe di utente, password e scelta di salvarla.
     *
     * @return la prima riga libera dopo queste
     */
    public int addAuthRows(GridPane g, int row) {
        // Una riga a testa: accanto all'utente, la casella della password tagliava il suo suggerimento.
        g.addRow(row, new Label(I18n.t("conn.user")), user);
        g.addRow(row + 1, new Label(I18n.t("password.label")), password);
        g.add(save, 1, row + 2);
        return row + 3;
    }

    public void fill(ProxySettings p) {
        type.setValue(p.type());
        user.setText(p.user());
        save.setSelected(p.saveSecret());
        password.clear();
        touched = false;
    }

    /** Il proxy, con l'indirizzo dato. */
    public ProxySettings value(boolean enabled, String host, int port) {
        return new ProxySettings(enabled, host, port, type.getValue(), user.getText(), save.isSelected());
    }

    /** Vero se l'utente ha scritto una password. */
    public boolean passwordTouched() {
        return touched;
    }

    public String passwordText() {
        return password.getText();
    }

    public void clearPassword() {
        password.clear();
    }

    public void setDisable(boolean disable) {
        for (Node n : new Node[] {type, user, password, save}) {
            n.setDisable(disable);
        }
    }
}
