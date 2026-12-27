package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.stage.Stage;

/**
 * Le finestre che guardano se un file c'è, con quel controllo che aspetta
 * {@code go}, e le password trovate nei file.
 */
public final class ControlliFermi {
    private ControlliFermi() {}

    public static Stage drivers(AppContext app, CompletableFuture<Void> go) {
        return DriverManagerDialog.show(app, artifact -> {
            go.join();
            return app.drivers().status(artifact);
        });
    }

    /** @param formatId il formato che propone un file */
    public static Stage importing(AppContext app, String formatId, CompletableFuture<Void> go) {
        return ImportFromToolDialog.open(app, () -> { }, formatId, null, file -> {
            go.join();
            return Files.isRegularFile(file);
        });
    }

    /** Salva la password trovata in un file per quella connessione, come dopo la conferma. */
    public static CompletableFuture<Integer> found(AppContext app, ConnectionProfile profile, Secret password) {
        return FoundPasswords.store(app, List.of(new FoundPasswords.Pending(profile, password)));
    }
}
