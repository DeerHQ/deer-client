package deer.client.app.sync;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Notifications;
import deer.client.connections.CredentialService;
import deer.client.connections.MasterPasswordCrypto;
import deer.client.core.ConnectionProfile;
import deer.client.core.Secret;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Il collante tra il profilo e l'app aperta: le cartelle, la passphrase
 * nell'archivio del sistema, le connessioni che dopo l'importazione chiedono
 * una password, e la sincronizzazione automatica.
 */
public final class ProfileSync {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileSync.class);
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static ScheduledExecutorService timer;

    private ProfileSync() {}

    /** Le cartelle dell'app. */
    public static ProfileStores.Dirs dirs(AppContext app) {
        var directories = app.platform().directories();
        return new ProfileStores.Dirs(directories.config(), directories.data(), directories.portable());
    }

    /**
     * Le connessioni che, su questo computer, non hanno la password salvata
     * che si aspettano (password, tunnel SSH, proxy): alla prima apertura la
     * chiederanno.
     *
     * @param ids gli identificativi delle connessioni da controllare
     * @return i nomi
     */
    public static List<String> needingPassword(AppContext app, Collection<String> ids) {
        List<String> out = new ArrayList<>();
        CredentialService cred = app.credentials();
        for (String id : ids) {
            ConnectionProfile p = app.connections().byId(id).orElse(null);
            if (p == null) {
                continue;
            }
            try {
                boolean missing = p.savePassword() && !cred.hasStoredSecret(p.credentialKey());
                var ssh = p.options().ssh();
                if (ssh != null && ssh.enabled() && ssh.saveSecret()
                        && !cred.hasStoredSecret(deer.client.connections.CredentialKeys.forConnection(p).ssh())) {
                    missing = true;
                }
                var proxy = p.options().proxy();
                if (proxy != null && proxy.enabled() && proxy.saveSecret() && !proxy.user().isBlank()
                        && !cred.hasStoredSecret(deer.client.connections.CredentialKeys.forConnection(p).proxy())) {
                    missing = true;
                }
                if (missing) {
                    out.add(p.name());
                }
            } catch (deer.client.platform.CredentialException e) {
                out.add(p.name());
            }
        }
        return out;
    }

    /** La passphrase della cartella, dall'archivio del sistema; vuota se non c'è. */
    public static Optional<char[]> passphrase(AppContext app) {
        try {
            return app.credentials().secret(SyncSettings.PASSPHRASE_KEY).map(s -> {
                try (s) {
                    return s.chars();
                }
            });
        } catch (deer.client.platform.CredentialException e) {
            LOG.warn("Passphrase della sincronizzazione non letta: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /** Salva la passphrase nell'archivio del sistema, o la toglie se {@code null}. */
    public static void rememberPassphrase(AppContext app, char[] passphrase) throws IOException {
        try {
            if (passphrase == null) {
                app.credentials().forgetSecret(SyncSettings.PASSPHRASE_KEY);
            } else {
                try (Secret s = Secret.of(passphrase)) {
                    app.credentials().rememberSecret(SyncSettings.PASSPHRASE_KEY, s, true);
                }
            }
        } catch (deer.client.platform.CredentialException e) {
            throw new IOException(deer.client.app.Fx.message(e), e);
        }
    }

    /**
     * Sincronizza con le scelte salvate. Non sul thread dell'interfaccia.
     *
     * @throws IOException se la cartella non c'è, o i file sono cifrati e la passphrase manca
     */
    public static SyncEngine engine(AppContext app, SyncSettings settings) throws IOException {
        if (!settings.enabled()) {
            throw new IOException(I18n.t("profile.sync.noFolder"));
        }
        char[] pass = null;
        if (settings.encrypted()) {
            pass = passphrase(app).orElseThrow(() -> new IOException(I18n.t("profile.sync.noPassphrase")));
        }
        return new SyncEngine(dirs(app), Path.of(settings.folder()), settings.machineName(), pass,
                MasterPasswordCrypto.DEFAULT_ITERATIONS);
    }

    /**
     * Accende la sincronizzazione automatica: all'avvio e ogni
     * {@value SyncSettings#AUTO_MINUTES} minuti, se scelta nelle impostazioni.
     * Prende ciò che è cambiato altrove e avvisa dei conflitti nuovi; non
     * chiede mai niente all'utente.
     */
    public static synchronized void startAuto(AppContext app, Runnable connectionsChanged) {
        if (timer != null) {
            return;
        }
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "sincronizzazione-profilo");
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(() -> autoOnce(app, connectionsChanged), 20,
                SyncSettings.AUTO_MINUTES * 60L, TimeUnit.SECONDS);
    }

    private static void autoOnce(AppContext app, Runnable connectionsChanged) {
        SyncSettings s = SyncSettings.load(app.platform().directories().config());
        if (!s.enabled() || !s.auto()) {
            return;
        }
        // Con la password principale bloccata la passphrase non si legge senza chiedere: si aspetta il giro dopo.
        if (s.encrypted() && app.credentials().masterPassword().map(m -> m.enabled() && !m.unlocked()).orElse(false)) {
            return;
        }
        try {
            SyncEngine.Report r = run(app, () -> engine(app, s).sync());
            if (r == null) {
                return;
            }
            Fx.later(() -> {
                ProfileReload.after(app, r.categories(), connectionsChanged);
                if (!r.newConflicts().isEmpty()) {
                    Notifications.notify(Notifications.Level.WARNING, I18n.t("profile.sync.title"),
                            I18n.t("profile.sync.conflictsNotice", r.newConflicts().size()));
                } else if (!r.applied().isEmpty()) {
                    Notifications.add(Notifications.Level.INFO, I18n.t("profile.sync.title"),
                            I18n.t("profile.sync.appliedNotice", r.applied().size()));
                }
            });
        } catch (IOException | RuntimeException e) {
            LOG.warn("Sincronizzazione automatica non riuscita: {}", e.getMessage());
        }
    }

    /** Un'operazione che sincronizza. */
    public interface SyncCall {
        SyncEngine.Report call() throws IOException;
    }

    /**
     * Esegue una sincronizzazione, una alla volta: se ce n'è già una in corso
     * restituisce {@code null}.
     */
    public static SyncEngine.Report run(AppContext app, SyncCall call) throws IOException {
        if (!RUNNING.compareAndSet(false, true)) {
            return null;
        }
        try {
            // La sincronizzazione legge e scrive i file: prima quelli ancora in scrittura. Mai dal
            // thread JavaFX, che non aspetta un file.
            app.writes().drain(java.time.Duration.ofSeconds(5));
            return app.withWorkspaceFiles(call::call);
        } finally {
            RUNNING.set(false);
        }
    }
}
