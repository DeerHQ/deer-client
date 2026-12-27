package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.connections.MasterPassword;
import deer.client.core.AdminPolicy;
import java.util.List;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * La scheda «Sicurezza» delle preferenze: la password principale (attivare,
 * cambiare, togliere, bloccare ora) e le restrizioni della policy
 * dell'amministratore, se ci sono.
 */
public final class SecurityPreferencesPage {
    private final AppContext app;
    private final Label state = new Label();
    private final Button enable = new Button(I18n.t("mp.button.enable"));
    private final Button change = new Button(I18n.t("mp.button.change"));
    private final Button disable = new Button(I18n.t("mp.button.disable"));
    private final Button lock = new Button(I18n.t("mp.button.lock"));
    private final Button unlock = new Button(I18n.t("mp.button.unlock"));
    private final VBox root;

    public SecurityPreferencesPage(AppContext app) {
        this.app = app;
        enable.setId("mp-enable");
        change.setId("mp-change");
        disable.setId("mp-disable");
        lock.setId("mp-lock");
        unlock.setId("mp-unlock-now");
        enable.setOnAction(e -> MasterPasswordDialog.run(app, MasterPasswordDialog.Mode.ENABLE, this::refresh));
        change.setOnAction(e -> MasterPasswordDialog.run(app, MasterPasswordDialog.Mode.CHANGE, this::refresh));
        disable.setOnAction(e -> MasterPasswordDialog.run(app, MasterPasswordDialog.Mode.DISABLE, this::refresh));
        lock.setOnAction(e -> {
            master().ifPresent(MasterPassword::lock);
            refresh();
        });
        unlock.setOnAction(e -> {
            master().filter(m -> !m.unlocked()).ifPresent(m -> MasterPasswordDialog.unlockDialog(m).showAndWait());
            refresh();
        });

        Label title = new Label(I18n.t("mp.title"));
        title.getStyleClass().add("section-title");
        Label about = new Label(I18n.t("mp.about"));
        about.setWrapText(true);
        about.getStyleClass().add("muted");
        state.setId("mp-state");
        state.setWrapText(true);
        HBox buttons = new HBox(8, enable, change, disable, lock, unlock);

        Label policyTitle = new Label(I18n.t("admin.policyTitle"));
        policyTitle.getStyleClass().add("section-title");
        root = new VBox(10, title, about, state, buttons, new Separator(), policyTitle, policyNode(app.policy()));
        root.setPadding(new Insets(12));
        refresh();
    }

    public Node node() {
        return root;
    }

    private Optional<MasterPassword> master() {
        return app.credentials().masterPassword();
    }

    /** Aggiorna lo stato e i pulsanti. */
    public void refresh() {
        Optional<MasterPassword> m = master();
        boolean on = m.map(MasterPassword::enabled).orElse(false);
        boolean open = m.map(MasterPassword::unlocked).orElse(false);
        state.setText(m.isEmpty() ? I18n.t("mp.state.unavailable")
                : !on ? I18n.t("mp.state.off")
                : open ? I18n.t("mp.state.unlocked") : I18n.t("mp.state.locked"));
        enable.setDisable(m.isEmpty() || on);
        change.setDisable(!on);
        disable.setDisable(!on);
        lock.setDisable(!on || !open);
        unlock.setDisable(!on || open);
    }

    /** Le restrizioni della policy, i file da cui vengono e i loro errori. */
    static Node policyNode(AdminPolicy p) {
        VBox box = new VBox(4);
        box.setId("admin-policy");
        List<String> rules = AdminGuard.describe(p);
        if (p.sources().isEmpty() && rules.isEmpty()) {
            box.getChildren().add(muted(I18n.t("admin.none")));
        }
        for (var e : p.errors()) {
            Label l = new Label(I18n.t("admin.error", deer.client.app.ExplanationTexts.text(e)));
            l.setWrapText(true);
            l.getStyleClass().add("error-text");
            box.getChildren().add(l);
        }
        for (String r : rules) {
            box.getChildren().add(new Label("• " + r));
        }
        for (String s : p.sources()) {
            box.getChildren().add(muted(I18n.t("admin.source", s)));
        }
        if (!p.sources().isEmpty()) {
            box.getChildren().add(muted(I18n.t("admin.userWritableNote")));
        }
        return box;
    }

    private static Label muted(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("muted");
        return l;
    }
}
