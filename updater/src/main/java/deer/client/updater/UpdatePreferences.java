package deer.client.updater;

import java.time.Instant;

/**
 * Le preferenze degli aggiornamenti, in {@code updates.json} nella cartella
 * di configurazione: stanno a parte da {@code settings.json} perché le legge
 * anche chi non ha l'interfaccia.
 *
 * @param autoCheck controllo automatico; {@code null} per il predefinito,
 *     acceso solo se la build ha un feed
 * @param lastCheck l'ultimo controllo, automatico o a mano; {@code null} se mai
 */
public record UpdatePreferences(Boolean autoCheck, Instant lastCheck, String skippedVersion) {

    /** Nessuna scelta e nessun controllo. */
    public UpdatePreferences(Boolean autoCheck, Instant lastCheck) {
        this(autoCheck, lastCheck, null);
    }

    public static UpdatePreferences defaults() {
        return new UpdatePreferences(null, null, null);
    }

    /** Con il controllo automatico acceso o spento. */
    public UpdatePreferences withAutoCheck(boolean on) {
        return new UpdatePreferences(on, lastCheck, skippedVersion);
    }

    /** Con l'ultimo controllo fatto adesso. */
    public UpdatePreferences withLastCheck(Instant when) {
        return new UpdatePreferences(autoCheck, when, skippedVersion);
    }

    public UpdatePreferences withSkippedVersion(String version) {
        return new UpdatePreferences(autoCheck, lastCheck, version);
    }
}
