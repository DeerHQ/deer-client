package deer.client.app.insight;

import deer.client.analysis.growth.GrowthSettings;
import deer.client.app.automation.FileQueue;
import java.util.concurrent.CompletableFuture;

/**
 * L'interruttore di «Crescita» fuori dal thread JavaFX: lettura e
 * scritture di {@code growth.json} nella stessa coda, così arrivano
 * nell'ordine dei clic. Sta a parte dalla finestra perché il lavoro in coda
 * non la catturi.
 */
final class GrowthSwitch {
    private GrowthSwitch() {}

    static CompletableFuture<Boolean> read(FileQueue files, GrowthSettings settings, String profileId) {
        return files.submit(() -> settings.isEnabled(profileId));
    }

    static CompletableFuture<Void> write(FileQueue files, GrowthSettings settings, String profileId, boolean on) {
        return files.submit(() -> {
            settings.setEnabled(profileId, on);
            return null;
        });
    }
}
