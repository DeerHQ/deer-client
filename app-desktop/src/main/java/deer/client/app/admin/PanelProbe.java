package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.ServerPanel;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.MenuItem;

/** Spegne, col motivo, la voce di ciò che sul server non c'è. */
final class PanelProbe {
    private PanelProbe() {}

    static void check(AppContext app, ConnectionProfile p, ServerPanel panel, MenuItem entry) {
        // Aprire un menu non deve far partire un collegamento: si guarda solo se c'è già.
        var session = app.sessions().session(p.id());
        if (panel.probe() == null || session.isEmpty()) {
            return;
        }
        var read = CompletableFuture.completedFuture(session.get()).thenComposeAsync(s -> {
            try {
                return s.metadata().query(panel.probe(), 1);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        // Con un errore (di solito un permesso) la voce resta: la finestra lo dice per esteso.
        Fx.on(read, rows -> {
            if (rows.rows().isEmpty() && panel.absent() == null) {
                entry.setVisible(false);
            } else if (rows.rows().isEmpty()) {
                entry.setDisable(true);
                entry.setText(entry.getText() + " — " + ExplanationTexts.text(panel.absent()));
            }
        }, e -> { });
    }
}
