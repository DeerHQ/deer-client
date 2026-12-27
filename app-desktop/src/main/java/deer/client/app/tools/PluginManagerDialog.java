package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.PluginSettings;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.ui.OpenWindows;
import deer.client.db.DatabasePlugin;
import deer.client.engine.plugins.ExternalPlugin;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * La gestione dei plugin: quelli inclusi nell'applicazione e quelli esterni
 * della cartella dei plugin, con versione, stato, motivo del blocco e
 * impronta del firmatario. Da qui l'utente apre la cartella, si fida di un
 * firmatario (dopo averne visto impronta e soggetto), revoca la fiducia e
 * attiva o disattiva un plugin. Le modifiche valgono dal prossimo avvio.
 */
public final class PluginManagerDialog {

    /**
     * Una riga della tabella.
     *
     * @param external il plugin esterno; {@code null} per un database incluso
     * @param builtIn il database incluso; {@code null} per un plugin esterno
     */
    record Row(ExternalPlugin external, DatabasePlugin builtIn) {
        String id() {
            return external != null ? (external.id().isEmpty() ? external.file() : external.id()) : builtIn.id();
        }
    }

    private PluginManagerDialog() {}

    /** Prima i plugin esterni, nell'ordine dei file, poi i database inclusi. */
    static List<Row> rows(AppContext app) {
        List<Row> out = new ArrayList<>();
        app.plugins().external().forEach(e -> out.add(new Row(e, null)));
        for (DatabasePlugin p : app.plugins().all()) {
            if (!app.plugins().isExternal(p.id())) {
                out.add(new Row(null, p));
            }
        }
        return out;
    }

    /** Lo stato da mostrare: caricato, disattivato o bloccato con il motivo. */
    static String state(Row r) {
        if (r.external() == null) {
            return I18n.t("tools.plugins.builtin");
        }
        ExternalPlugin e = r.external();
        String detail = e.why() == null ? e.detail() : ExplanationTexts.text(e.why());
        return switch (e.status()) {
            case LOADED -> e.reason() == ExternalPlugin.Reason.ID_CONFLICT
                    ? I18n.t("tools.plugins.loadedWithWarning", e.detail()) : I18n.t("tools.plugins.loaded");
            case DISABLED -> I18n.t("tools.plugins.disabledState");
            case BLOCKED -> {
                String reason = reason(e.reason());
                yield I18n.t("tools.plugins.blocked", detail.isEmpty() ? reason : reason + " (" + detail + ")");
            }
        };
    }

    /** Il motivo in parole; le chiavi sono scritte per intero perché MessagesTest le trovi. */
    static String reason(ExternalPlugin.Reason reason) {
        if (reason == null) {
            return "";
        }
        return switch (reason) {
            case UNSIGNED -> I18n.t("tools.plugins.reason.unsigned");
            case TAMPERED -> I18n.t("tools.plugins.reason.tampered");
            case PARTIALLY_SIGNED -> I18n.t("tools.plugins.reason.partiallySigned");
            case UNTRUSTED -> I18n.t("tools.plugins.reason.untrusted");
            case INVALID_MANIFEST -> I18n.t("tools.plugins.reason.invalidManifest");
            case INCOMPATIBLE_VERSION -> I18n.t("tools.plugins.reason.incompatibleVersion");
            case DUPLICATE -> I18n.t("tools.plugins.reason.duplicate");
            case ID_CONFLICT -> I18n.t("tools.plugins.reason.idConflict");
            case NO_EXTENSIONS -> I18n.t("tools.plugins.reason.noExtensions");
            case LOAD_FAILED -> I18n.t("tools.plugins.reason.loadFailed");
            case UNREADABLE -> I18n.t("tools.plugins.reason.unreadable");
        };
    }

    private static String yesNo(boolean b) {
        return b ? I18n.t("tools.plugins.yes") : I18n.t("tools.plugins.no");
    }

    /** Apre la finestra. */
    public static void show(AppContext app) {
        if (OpenWindows.front(PluginManagerDialog.class)) {
            return;
        }
        TableView<Row> table = A11y.name(JavaFxTexts.placeholder(new TableView<>()), I18n.t("access.pluginsTable"));
        Runnable[] refresh = new Runnable[1];
        table.getColumns().add(column(I18n.t("tools.plugins.id"), Row::id));
        table.getColumns().add(column(I18n.t("tools.plugins.version"),
                r -> r.external() == null ? "" : r.external().version()));
        table.getColumns().add(column(I18n.t("tools.plugins.requires"),
                r -> r.external() == null ? "" : r.external().requires()));
        TableColumn<Row, String> state = column(I18n.t("tools.plugins.state"), PluginManagerDialog::state);
        state.setPrefWidth(220);
        table.getColumns().add(state);
        table.getColumns().add(column(I18n.t("tools.plugins.signer"),
                r -> r.external() == null ? "" : r.external().fingerprint()));
        table.getColumns().add(column(I18n.t("tools.plugins.trusted"), r -> r.external() == null
                || r.external().fingerprint().isEmpty() ? ""
                : yesNo(app.pluginSettings().isTrusted(r.external().fingerprint()))));
        table.getColumns().add(column(I18n.t("tools.plugins.enabled"), r -> r.external() == null
                || r.external().id().isEmpty() ? "" : yesNo(!app.pluginSettings().isDisabled(r.external().id()))));
        table.getColumns().add(column(I18n.t("tools.plugins.databases"), r -> r.external() == null
                ? PluginNames.of(r.builtIn()) : String.join(", ", r.external().databaseIds())));
        table.getColumns().add(column(I18n.t("tools.plugins.file"),
                r -> r.external() == null ? "" : r.external().file()));
        deer.client.app.ui.TableHeaders.keepWhole(table);
        deer.client.app.ui.TableWidths.fill(table);
        refresh[0] = () -> {
            Row selected = table.getSelectionModel().getSelectedItem();
            table.setItems(FXCollections.observableArrayList(rows(app)));
            if (selected != null) {
                table.getItems().stream().filter(r -> r.external() == selected.external()
                        && r.builtIn() == selected.builtIn()).findFirst()
                        .ifPresent(r -> table.getSelectionModel().select(r));
            }
        };
        refresh[0].run();

        Label status = new Label();
        status.getStyleClass().add("muted");
        Button open = new Button(I18n.t("tools.plugins.openFolder"));
        Button trust = new Button(I18n.t("tools.plugins.trust"));
        Button untrust = new Button(I18n.t("tools.plugins.untrust"));
        Button toggle = new Button(I18n.t("tools.plugins.toggle"));
        Runnable buttons = () -> {
            Row r = table.getSelectionModel().getSelectedItem();
            ExternalPlugin e = r == null ? null : r.external();
            boolean signed = e != null && !e.fingerprint().isEmpty();
            boolean trusted = signed && app.pluginSettings().isTrusted(e.fingerprint());
            // Con i plugin vietati dalla policy non si installa e non si attiva niente.
            boolean blocked = AdminGuard.pluginsForbidden();
            trust.setDisable(blocked || !signed || trusted);
            untrust.setDisable(!trusted);
            toggle.setDisable(blocked || e == null || e.id().isEmpty());
        };
        AdminGuard.block(open, AdminGuard.pluginsForbidden());
        AdminGuard.block(trust, AdminGuard.pluginsForbidden());
        AdminGuard.block(toggle, AdminGuard.pluginsForbidden());
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> buttons.run());
        buttons.run();

        open.setOnAction(ev -> {
            Path folder = app.pluginsFolder();
            app.background().execute(() -> {
                try {
                    Files.createDirectories(folder);
                    app.platform().desktop().open(folder);
                } catch (Exception ex) {
                    Fx.error(I18n.t("tools.plugins.openFolder"), ex);
                }
            });
        });
        trust.setOnAction(ev -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (r == null || r.external() == null || r.external().fingerprint().isEmpty()
                    || AdminGuard.pluginsForbidden()) {
                return;
            }
            ExternalPlugin e = r.external();
            if (!Fx.confirm(I18n.t("tools.plugins.trust"), I18n.t("tools.plugins.trustConfirm", e.file(),
                    e.fingerprint(), e.subject()))) {
                return;
            }
            app.updatePluginSettings(app.pluginSettings().withTrusted(e.fingerprint(), e.subject()));
            status.setText(I18n.t("tools.plugins.restart"));
            refresh[0].run();
            buttons.run();
        });
        untrust.setOnAction(ev -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (r == null || r.external() == null || !Fx.confirm(I18n.t("tools.plugins.untrust"),
                    I18n.t("tools.plugins.untrustConfirm", r.external().subject()))) {
                return;
            }
            app.updatePluginSettings(app.pluginSettings().withoutTrusted(r.external().fingerprint()));
            status.setText(I18n.t("tools.plugins.restart"));
            refresh[0].run();
            buttons.run();
        });
        toggle.setOnAction(ev -> {
            Row r = table.getSelectionModel().getSelectedItem();
            if (r == null || r.external() == null || r.external().id().isEmpty()) {
                return;
            }
            String id = r.external().id();
            PluginSettings s = app.pluginSettings();
            app.updatePluginSettings(s.withDisabled(id, !s.isDisabled(id)));
            status.setText(I18n.t("tools.plugins.restart"));
            refresh[0].run();
            buttons.run();
        });

        Label note = new Label(I18n.t("tools.plugins.note", app.pluginsFolder(), AppContext.version()));
        note.setWrapText(true);
        // Nella colonna cresce la tabella, non la nota: senza questo, in una lingua lunga la nota si taglia.
        note.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        note.getStyleClass().add("muted");
        HBox bar = new HBox(8, open, trust, untrust, toggle, status);
        VBox root = new VBox(10, table, bar, note);
        if (AdminGuard.pluginsForbidden()) {
            Label blockedNote = new Label(I18n.t("admin.pluginsForbidden"));
            blockedNote.setWrapText(true);
            root.getChildren().add(1, blockedNote);
        }
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        OpenWindows.opened(ToolWindow.open(I18n.t("tools.plugins.title"), root, 1200, 460), PluginManagerDialog.class);
    }

    static TableColumn<Row, String> column(String title, Function<Row, String> value) {
        TableColumn<Row, String> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        return c;
    }
}
