package deer.client.app.network;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.SshHop;
import deer.client.core.SshSettings;
import java.io.File;
import java.util.List;
import java.util.Optional;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * La catena dei jump host di un tunnel SSH: server intermedi da
 * attraversare in ordine prima del server SSH, ognuno con la sua
 * autenticazione (password, chiave, agente). I segreti non si scrivono qui:
 * si chiedono alla prima apertura, e si salvano nell'archivio del sistema se
 * l'utente lo sceglie. La chiave di ogni server si controlla in
 * {@code known_hosts} come quella del server del tunnel.
 */
public final class JumpHostsEditor {
    private final ListView<SshHop> list = new ListView<>();
    private final Button add = Icons.with(new Button(I18n.t("conn.jump.add")), Icon.ADD);
    private final Button edit = new Button(I18n.t("conn.jump.edit"));
    private final Button remove = Icons.with(new Button(I18n.t("conn.jump.remove")), Icon.TRASH);
    private final Button up = new Button("↑");
    private final Button down = new Button("↓");

    public JumpHostsEditor() {
        list.setId("jump-hosts");
        list.setPrefHeight(90);
        list.setAccessibleText(I18n.t("conn.jump.title"));
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(SshHop h, boolean empty) {
                super.updateItem(h, empty);
                setText(empty || h == null ? null : describe(h));
            }
        });
        add.setOnAction(e -> ask(null).ifPresent(h -> list.getItems().add(h)));
        edit.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                ask(list.getItems().get(i)).ifPresent(h -> list.getItems().set(i, h));
            }
        });
        remove.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                list.getItems().remove(i);
            }
        });
        up.setOnAction(e -> move(-1));
        down.setOnAction(e -> move(1));
        up.setAccessibleText(I18n.t("conn.jump.up"));
        down.setAccessibleText(I18n.t("conn.jump.down"));
    }

    /** La descrizione di un jump host nella lista. */
    public static String describe(SshHop h) {
        String auth = switch (h.auth()) {
            case KEY -> I18n.t("conn.ssh.authKey");
            case AGENT -> I18n.t("conn.ssh.authAgent");
            case PASSWORD -> I18n.t("conn.ssh.authPassword");
        };
        return h.user() + "@" + h.host() + ":" + h.effectivePort() + " · " + auth;
    }

    private void move(int delta) {
        int i = list.getSelectionModel().getSelectedIndex();
        int j = i + delta;
        if (i < 0 || j < 0 || j >= list.getItems().size()) {
            return;
        }
        SshHop h = list.getItems().remove(i);
        list.getItems().add(j, h);
        list.getSelectionModel().select(j);
    }

    /** Il componente: la lista e i pulsanti. */
    public Node node() {
        Label hint = new Label(I18n.t("conn.jump.note"));
        hint.setWrapText(true);
        hint.getStyleClass().add("muted");
        return new VBox(6, list, new HBox(6, add, edit, remove, up, down), hint);
    }

    public void setHops(List<SshHop> hops) {
        list.getItems().setAll(hops);
    }

    public List<SshHop> hops() {
        return List.copyOf(list.getItems());
    }

    public void setDisable(boolean disable) {
        for (Node n : new Node[] {list, add, edit, remove, up, down}) {
            n.setDisable(disable);
        }
    }

    /** Il problema da mostrare prima di salvare, o {@code null}. */
    public String validate() {
        for (SshHop h : list.getItems()) {
            if (h.host().isBlank() || h.user().isBlank()) {
                return I18n.t("conn.err.ssh");
            }
            if (h.auth() == SshSettings.SshAuth.KEY && h.privateKey().isBlank()) {
                return I18n.t("conn.err.sshKey");
            }
        }
        return null;
    }

    private static Optional<SshHop> ask(SshHop start) {
        return build(start).showAndWait();
    }

    /** La finestra di un jump host, non ancora mostrata. */
    public static Dialog<SshHop> build(SshHop start) {
        SshHop h = start == null ? new SshHop("", 22, "", SshSettings.SshAuth.PASSWORD, "", false) : start;
        TextField host = new TextField(h.host());
        host.setId("jump-host");
        Spinner<Integer> port = new Spinner<>(0, 65_535, h.effectivePort());
        port.setEditable(true);
        port.setPrefWidth(100);
        TextField user = new TextField(h.user());
        user.setId("jump-user");
        ComboBox<SshSettings.SshAuth> auth = new ComboBox<>(FXCollections.observableArrayList(
                SshSettings.SshAuth.values()));
        auth.setValue(h.auth());
        auth.setConverter(new javafx.util.StringConverter<>() {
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
        TextField key = new TextField(h.privateKey());
        Button browse = Icons.only(new Button(), Icon.FOLDER, I18n.t("conn.browse"));
        browse.setOnAction(e -> {
            File f = FileDialogs.open(FileDialogs.Kind.OTHER, new FileChooser(), Fx.owner());
            if (f != null) {
                key.setText(f.getAbsolutePath());
            }
        });
        CheckBox save = new CheckBox(I18n.t("conn.ssh.save"));
        save.setSelected(h.saveSecret());
        Runnable adapt = () -> {
            key.setDisable(auth.getValue() != SshSettings.SshAuth.KEY);
            browse.setDisable(auth.getValue() != SshSettings.SshAuth.KEY);
            save.setDisable(auth.getValue() == SshSettings.SshAuth.AGENT);
        };
        auth.valueProperty().addListener((o, a, b) -> adapt.run());
        adapt.run();
        HBox.setHgrow(host, Priority.ALWAYS);
        HBox.setHgrow(key, Priority.ALWAYS);
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        g.addRow(0, new Label(I18n.t("conn.host")), new HBox(6, host, new Label(I18n.t("conn.port")), port));
        g.addRow(1, new Label(I18n.t("conn.user")), user);
        g.addRow(2, new Label(I18n.t("conn.ssh.auth")), auth);
        g.addRow(3, new Label(I18n.t("conn.ssh.key")), new HBox(6, key, browse));
        g.add(save, 1, 4);
        Dialog<SshHop> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("conn.jump.title"));
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResultConverter(b -> b == ButtonType.OK ? new SshHop(host.getText(),
                port.getValue() == null ? 0 : port.getValue(), user.getText(), auth.getValue(), key.getText(),
                save.isSelected()) : null);
        return dialog;
    }
}
