package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.backup.ServerBackup;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Il backup fatto dal server: scelte, controlli prima di partire, istruzione mostrata, avanzamento. */
public final class ServerBackupDialog {
    private ServerBackupDialog() {}

    /** Apre la finestra. */
    public static AdminRunDialog show(AppContext app, ConnectionProfile profile, ServerBackup backup) {
        ComboBox<String> database = combo("backup.server.database");
        database.setValue(profile.database());
        ComboBox<ServerBackup.Type> type = new ComboBox<>();
        type.getItems().setAll(ServerBackup.Type.values());
        type.setValue(ServerBackup.Type.FULL);
        type.setConverter(named("backup.server.type."));
        A11y.name(type, I18n.t("backup.server.type"));
        ComboBox<String> part = combo("backup.server.part");
        ComboBox<String> folder = combo("backup.server.folder");
        folder.setEditable(true);
        TextField destination = new TextField();
        A11y.name(destination, I18n.t("backup.server.destination"));
        destination.setPrefColumnCount(48);
        TextField credential = new TextField();
        A11y.name(credential, I18n.t("backup.server.credential"));
        ComboBox<String> certificate = combo("backup.server.certificate");
        CheckBox copyOnly = new CheckBox(I18n.t("backup.server.copyOnly"));
        CheckBox compression = new CheckBox(I18n.t("backup.server.compression"));
        CheckBox checksum = new CheckBox(I18n.t("backup.server.checksum"));
        checksum.setSelected(true);
        CheckBox verify = new CheckBox(I18n.t("backup.server.verify"));
        verify.setSelected(true);
        Label information = new Label(I18n.t("backup.server.onServer"));
        information.setWrapText(true);
        ServerBackup.Overview[] known = {null};
        SimpleIntegerProperty loaded = new SimpleIntegerProperty();

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(6);
        form.addRow(0, new Label(I18n.t("backup.server.database")), database);
        form.addRow(1, new Label(I18n.t("backup.server.type")), new HBox(6, type, part));
        form.addRow(2, new Label(I18n.t("backup.server.folder")), folder);
        form.addRow(3, new Label(I18n.t("backup.server.destination")), destination);
        form.addRow(4, new Label(I18n.t("backup.server.credential")), credential);
        form.addRow(5, new Label(I18n.t("backup.server.certificate")), certificate);
        Button save = new Button(I18n.t("backup.server.save"));
        VBox root = new VBox(6, form, new HBox(12, copyOnly, compression, checksum, verify), information, save);

        java.util.function.Supplier<ServerBackup.Request> request = () -> new ServerBackup.Request(
                value(database), type.getValue(), value(part), destination.getText().strip(), credential.getText(),
                copyOnly.isSelected(), compression.isSelected(), checksum.isSelected(), value(certificate),
                verify.isSelected());
        java.util.function.Supplier<List<AdminStatement>> statements = () -> {
            ServerBackup.Request r = request.get();
            List<String> problems = known[0] == null ? List.of()
                    : backup.problems(known[0], r).stream().map(ExplanationTexts::text).toList();
            if (!problems.isEmpty()) {
                throw new IllegalArgumentException(String.join("\n", problems));
            }
            if (r.database().isBlank() || r.destination().isBlank()) {
                throw new IllegalArgumentException(I18n.t("backup.server.fill"));
            }
            return backup.statements(r);
        };
        AdminRunDialog.Extras extras = new AdminRunDialog.Extras(() -> "", () -> true, () -> {
            String name = value(database);
            return app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> backup.percent(c, name)))
                    .thenApply(p -> p.map(n -> I18n.t("backup.server.progress", n)).orElse(""));
        }, true);
        AdminRunDialog dialog = AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("backup.server.title", profile.name()), null, root, statements,
                List.of(database.valueProperty(), type.valueProperty(), part.valueProperty(),
                        destination.textProperty(), credential.textProperty(), certificate.valueProperty(),
                        copyOnly.selectedProperty(), compression.selectedProperty(), checksum.selectedProperty(),
                        verify.selectedProperty(), loaded), extras), null, null);
        save.setOnAction(e -> DataPumpDialog.save(app, dialog.previewText(), "backup.sql"));

        Runnable suggest = () -> {
            String base = value(folder).strip();
            String name = value(database) + "_" + type.getValue().name().toLowerCase(Locale.ROOT) + "_"
                    + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                    + (type.getValue() == ServerBackup.Type.LOG ? ".trn" : ".bak");
            if (!base.isEmpty()) {
                String slash = base.contains("\\") ? "\\" : "/";
                destination.setText(base.endsWith(slash) ? base + name : base + slash + name);
            }
        };
        Runnable parts = () -> {
            boolean file = type.getValue() == ServerBackup.Type.FILE;
            boolean group = type.getValue() == ServerBackup.Type.FILEGROUP;
            part.setDisable(!file && !group);
            part.getItems().setAll(known[0] == null || !file && !group ? List.of()
                    : file ? known[0].files() : known[0].filegroups());
        };
        Runnable load = () -> {
            String name = value(database);
            known[0] = null;
            Fx.on(app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> backup.overview(c, name))), o -> {
                if (!name.equals(value(database))) {
                    return;
                }
                known[0] = o;
                // L'elenco cambia senza toccare la scelta: rifarlo qui richiamerebbe questa lettura.
                if (database.getItems().isEmpty()) {
                    database.getItems().setAll(o.databases());
                }
                certificate.getItems().setAll(o.certificates());
                certificate.getItems().addFirst("");
                folder.getItems().setAll(o.folders());
                if (value(folder).isEmpty() && !o.folders().isEmpty()) {
                    folder.setValue(o.folders().getFirst());
                }
                information.setText(I18n.t("backup.server.onServer") + "\n"
                        + I18n.t("backup.server.information", o.sizeMegabytes(), o.edition()));
                parts.run();
                suggest.run();
                loaded.set(loaded.get() + 1);
            }, e -> information.setText(Fx.message(e)));
        };
        database.valueProperty().addListener((o, a, b) -> load.run());
        type.valueProperty().addListener((o, a, b) -> {
            parts.run();
            suggest.run();
        });
        folder.valueProperty().addListener((o, a, b) -> suggest.run());
        parts.run();
        load.run();
        return dialog;
    }

    static ComboBox<String> combo(String key) {
        ComboBox<String> box = new ComboBox<>();
        A11y.name(box, I18n.t(key));
        box.setPrefWidth(320);
        return box;
    }

    static String value(ComboBox<String> box) {
        String v = box.isEditable() ? box.getEditor().getText() : box.getValue();
        return v == null ? "" : v;
    }

    static <E extends Enum<E>> StringConverter<E> named(String prefix) {
        return new StringConverter<>() {
            @Override
            public String toString(E value) {
                if (value == null) {
                    return "";
                }
                String key = prefix + value.name();
                return I18n.t(key);
            }

            @Override
            public E fromString(String text) {
                return null;
            }
        };
    }
}
