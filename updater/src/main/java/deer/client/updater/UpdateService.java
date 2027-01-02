package deer.client.updater;

import deer.client.core.JsonFileStore;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La politica dei controlli: quello automatico è acceso solo se la build ha
 * un feed e l'utente non l'ha spento, e non parte più di una volta al giorno.
 * Il controllo a mano parte sempre, se la build è configurata.
 */
public final class UpdateService {
    private static final Logger LOG = LoggerFactory.getLogger(UpdateService.class);

    /** L'intervallo minimo tra due controlli automatici. */
    public static final Duration INTERVAL = Duration.ofDays(1);

    /** Le modifiche del file, una alla volta: la scelta dell'utente e l'ora dell'ultimo controllo. */
    private static final Object EDITS = new Object();

    private final Updater updater;
    private final JsonFileStore<UpdatePreferences> store;
    private final Clock clock;

    /**
     * @param updater chi controlla e scarica
     * @param configDir la cartella di configurazione, dove sta {@code updates.json}
     * @param clock l'orologio, sostituibile nei test
     */
    public UpdateService(Updater updater, Path configDir, Clock clock) {
        this.updater = updater;
        this.store = new JsonFileStore<>(configDir.resolve("updates.json"), UpdatePreferences.class);
        this.clock = clock;
    }

    /** Il file delle preferenze. */
    public Path file() {
        return store.file();
    }

    public Updater updater() {
        return updater;
    }

    /** Vero se la build ha feed e chiave. */
    public boolean configured() {
        return updater.configured();
    }

    /** Le preferenze salvate, o quelle predefinite. */
    public UpdatePreferences preferences() {
        try {
            return store.read().orElse(UpdatePreferences.defaults());
        } catch (IOException e) {
            LOG.warn("updates.json illeggibile: {}", e.getMessage());
            return UpdatePreferences.defaults();
        }
    }

    /** Vero se il controllo automatico è acceso: mai in una build senza feed. */
    public boolean autoCheckEnabled() {
        if (!configured()) {
            return false;
        }
        Boolean choice = preferences().autoCheck();
        // Le release su GitHub non hanno il consenso della build: si cercano da sole solo se richiesto.
        return updater.unsigned() ? Boolean.TRUE.equals(choice) : choice == null || choice;
    }

    /** Accende o spegne il controllo automatico. */
    public void setAutoCheck(boolean on) throws IOException {
        edit(p -> p.withAutoCheck(on));
    }

    /** Non ripropone da sola questa versione; le successive sì. */
    public void skip(Version version) throws IOException {
        edit(p -> p.withSkippedVersion(version.toString()));
    }

    private void edit(UnaryOperator<UpdatePreferences> change) throws IOException {
        synchronized (EDITS) {
            store.write(change.apply(preferences()));
        }
    }

    /** Vero se il controllo automatico è acceso e l'ultimo è di almeno un giorno fa. */
    public boolean automaticCheckDue() {
        if (!autoCheckEnabled()) {
            return false;
        }
        Instant last = preferences().lastCheck();
        Instant now = clock.instant();
        // Un ultimo controllo nel futuro lontano vuol dire un orologio spostato indietro.
        return last == null || !now.isBefore(last.plus(INTERVAL)) || last.isAfter(now.plus(INTERVAL));
    }

    /**
     * Il controllo automatico, se tocca: altrimenti nessuna richiesta di rete.
     *
     * @return vuoto se non era il momento
     */
    public Optional<CheckResult> checkAutomatically() throws IOException, InterruptedException {
        if (!automaticCheckDue()) {
            return Optional.empty();
        }
        CheckResult result = checkNow();
        if (result instanceof CheckResult.Available a
                && a.update().version().toString().equals(preferences().skippedVersion())) {
            return Optional.of(new CheckResult.UpToDate(a.update().current()));
        }
        return Optional.of(result);
    }

    /** Il controllo chiesto dall'utente: segna l'ora anche se fallisce. */
    public CheckResult checkNow() throws IOException, InterruptedException {
        if (!configured()) {
            return new CheckResult.NotConfigured();
        }
        try {
            edit(p -> p.withLastCheck(clock.instant()));
        } catch (IOException e) {
            LOG.warn("Impossibile salvare l'ora del controllo degli aggiornamenti: {}", e.getMessage());
        }
        return updater.check();
    }
}
