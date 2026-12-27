package deer.client.app.tools;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.save.WriteBehind;
import deer.client.updater.UpdateService;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.CheckBox;

/**
 * La casella del controllo automatico degli aggiornamenti nelle preferenze.
 * {@code updates.json} si legge e si scrive in sottofondo: finché la
 * scelta salvata non è arrivata la casella è spenta, e un «OK» non la cambia.
 */
public final class AutoUpdateChoice {
    private final WriteBehind writes;
    private final UpdateService service;
    private final CheckBox box = new CheckBox(I18n.t("updates.autoCheck"));
    /** La scelta salvata, null finché non è letta. */
    private Boolean saved;

    public AutoUpdateChoice(WriteBehind writes, UpdateService service) {
        this.writes = writes;
        this.service = service;
        box.setDisable(true);
        // Una build senza feed non cerca aggiornamenti: non c'è niente da leggere.
        if (service.configured()) {
            Fx.onWhileAlive(FileTurns.submit(writes, service.file(), service::autoCheckEnabled), this,
                    AutoUpdateChoice::arrived, (choice, e) -> { });
        }
    }

    private void arrived(boolean on) {
        saved = on;
        box.setSelected(on);
        box.setDisable(false);
    }

    /** La casella. */
    public CheckBox node() {
        return box;
    }

    /** Salva la scelta in sottofondo, se è cambiata; un errore si mostra. */
    public void save() {
        boolean on = box.isSelected();
        if (saved == null || saved == on) {
            return;
        }
        UpdateService file = service;
        CompletableFuture<Void> written = FileTurns.submit(writes, file.file(), () -> {
            file.setAutoCheck(on);
            return null;
        });
        Fx.on(written, done -> { }, e -> Fx.error(I18n.t("prefs.updates"), e));
    }
}
