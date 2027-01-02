package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.tools.RmanRun;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.backup.DataPump;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/** Per uno script di RMAN: l'elenco di ciò che si perde e il pulsante che lo avvia dopo la conferma. */
final class RmanScriptExtras {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final DataPump pump;
    private final ButtonType run = new ButtonType(I18n.t("instance.rman.run"), ButtonBar.ButtonData.OTHER);
    private final Label title = new Label(I18n.t("instance.rman.lost"));
    private final TextArea lost = new TextArea();
    private String shown = "";
    private int round;

    RmanScriptExtras(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
        this.pump = app.plugins().byId(profile.driverId()).flatMap(DatabasePlugin::dataPump).orElse(null);
        lost.setEditable(false);
        lost.setPrefRowCount(6);
        A11y.name(lost, title.getText());
        visible(false);
    }

    /** Aggiunge l'elenco al contenuto e, per le connessioni abilitate, il pulsante di avvio. */
    void install(Dialog<ButtonType> dialog, VBox content) {
        content.getChildren().addAll(title, lost);
        if (pump != null && InstanceWindow.offReason(profile) == null) {
            dialog.getDialogPane().getButtonTypes().add(0, run);
        }
    }

    /** Chiamato a ogni nuovo testo dello script. */
    void update(Dialog<ButtonType> dialog, String script) {
        boolean rman = pump != null && pump.runsWithRman(script);
        var button = dialog.getDialogPane().lookupButton(run);
        if (button != null) {
            button.setVisible(rman);
            button.setManaged(rman);
        }
        var query = rman ? pump.lossQuery(script) : java.util.Optional.<String>empty();
        int mine = ++round;
        shown = "";
        lost.clear();
        visible(query.isPresent());
        if (query.isEmpty()) {
            return;
        }
        var rows = app.sessions().connect(profile).thenComposeAsync(s -> {
            try {
                return s.metadata().query(query.get(), 500);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(rows, r -> {
            if (mine == round) {
                shown = r.rows().isEmpty() ? I18n.t("instance.rman.lostNone")
                        : String.join("\n", r.rows().stream().map(x -> String.join("  ", x.stream()
                                .map(String::valueOf).toList())).toList());
                lost.setText(shown);
            }
        }, e -> {
            if (mine == round) {
                shown = Fx.message(e);
                lost.setText(shown);
            }
        });
    }

    /** Se la finestra si è chiusa con «Avvia», apre l'esecuzione con RMAN. */
    void closed(Dialog<ButtonType> dialog, String script) {
        if (dialog.getResult() == run) {
            RmanRun.open(app, profile, pump, script + "\n", shown);
        }
    }

    private void visible(boolean on) {
        title.setVisible(on);
        title.setManaged(on);
        lost.setVisible(on);
        lost.setManaged(on);
    }
}
