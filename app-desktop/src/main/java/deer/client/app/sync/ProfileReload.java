package deer.client.app.sync;

import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.Settings;
import deer.client.app.editor.FavoritesUi;
import deer.client.app.features.SqlTemplate;
import deer.client.app.features.SqlTemplates;
import deer.client.app.objects.VirtualKeyFiles;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.Keymap;
import deer.client.app.shell.ShellPrefs;
import deer.client.app.shell.ShellSettings;
import deer.client.connections.ConnectionStore;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dopo un'importazione o una sincronizzazione, l'app aperta rilegge i file
 * cambiati: connessioni, preferenze, scorciatoie e barra, snippet,
 * preferite, chiavi virtuali. Dashboard e workspace si leggono già dal disco
 * a ogni apertura. Lingua e tema scelti altrove valgono dal prossimo avvio,
 * come quando si cambiano nelle preferenze.
 *
 * <p>I file si leggono fuori dal thread JavaFX, ognuno nella sua coda, e
 * passano in memoria quando arrivano. Ciò che l'utente cambia intanto
 * vince su ciò che si è letto ({@link ThreeWay}), e allora il file si riscrive
 * con tutti e due.
 */
public final class ProfileReload {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileReload.class);
    /** L'ultima rilettura chiesta: quella dopo comincia quando la memoria ha già i suoi valori. */
    private static CompletableFuture<Void> last = CompletableFuture.completedFuture(null);

    private ProfileReload() {}

    /**
     * Rilegge le categorie cambiate, dopo le riletture già chieste. Da
     * qualunque thread.
     *
     * @param connectionsChanged chi ridisegna il navigator dopo le connessioni; sul thread dell'interfaccia.
     *     Resta in memoria finché la lettura non finisce: non deve catturare una finestra
     * @return finisce quando tutto è in memoria; un file illeggibile va nel log e lascia i valori di prima
     */
    public static synchronized CompletableFuture<Void> after(AppContext app, Set<ProfileCategory> changed,
            Runnable connectionsChanged) {
        last = last.handle((done, e) -> null).thenComposeAsync(v -> reload(app, changed, connectionsChanged),
                Fx::later);
        return last;
    }

    private static CompletableFuture<Void> reload(AppContext app, Set<ProfileCategory> changed,
            Runnable connectionsChanged) {
        List<CompletableFuture<Void>> parts = new ArrayList<>();
        if (changed.contains(ProfileCategory.CONNECTIONS)) {
            parts.add(connections(app, connectionsChanged));
        }
        if (changed.contains(ProfileCategory.PREFERENCES)) {
            parts.add(preferences(app));
        }
        if (changed.contains(ProfileCategory.KEYMAP) || changed.contains(ProfileCategory.TOOLBAR)) {
            parts.add(shell(app));
        }
        if (changed.contains(ProfileCategory.SNIPPETS)) {
            parts.add(app.templatesLoading().thenComposeAsync(t -> snippets(app, t), Fx::later));
        }
        if (changed.contains(ProfileCategory.FAVORITES)) {
            FavoritesUi.reload(app);
        }
        if (changed.contains(ProfileCategory.VIRTUAL_KEYS)) {
            parts.add(virtualKeys(app));
        }
        return CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new));
    }

    /** Legge il file nella sua coda, dopo le scritture già chieste, e passa ciò che ha letto alla memoria. */
    private static <T> CompletableFuture<Void> part(AppContext app, Path file, FileTurns.Step<T> read,
            Consumer<T> apply) {
        return FileTurns.submit(app.writes(), file, read).thenAcceptAsync(apply, Fx::later).exceptionally(e -> {
            LOG.warn("Profilo: {} non riletto: {}", file.getFileName(), Fx.message(e));
            return null;
        });
    }

    private static CompletableFuture<Void> connections(AppContext app, Runnable connectionsChanged) {
        ConnectionStore store = app.connections();
        List<ConnectionProfile> before = store.all();
        return part(app, store.file(), store::read, read -> {
            List<ConnectionProfile> now = store.all();
            if (now.equals(before)) {
                store.replace(read);
            } else {
                store.replaceUnsaved(ThreeWay.list(before, now, read, ConnectionProfile::id));
                logged(store.file(), FileTurns.submit(app.writes(), store.file(), () -> {
                    store.save();
                    return null;
                }));
            }
            if (connectionsChanged != null) {
                connectionsChanged.run();
            }
        });
    }

    private static CompletableFuture<Void> preferences(AppContext app) {
        Settings before = app.settings();
        Path file = app.platform().directories().config().resolve("settings.json");
        return part(app, file, () -> new JsonFileStore<>(file, Settings.class).read(),
                read -> read.ifPresent(s -> app.updateSettings(merged(before, app.settings(), s.normalized()))));
    }

    private static CompletableFuture<Void> shell(AppContext app) {
        ShellPrefs before = ShellSettings.current().get();
        Path file = app.platform().directories().config().resolve(ShellSettings.FILE_NAME);
        return part(app, file, () -> new JsonFileStore<>(file, ShellPrefs.class).read()
                .orElse(ShellPrefs.defaults()).normalized(), read -> {
            ShellPrefs now = ShellSettings.current().get();
            Map<String, String> shortcuts = ThreeWay.map(before.shortcuts(), now.shortcuts(), read.shortcuts());
            Keymap.load(shortcuts);
            ShellSettings.current().update(p -> p.withShortcuts(shortcuts)
                    .withToolbar(ThreeWay.pick(before.toolbar(), now.toolbar(), read.toolbar())));
        });
    }

    private static CompletableFuture<Void> snippets(AppContext app, SqlTemplates templates) {
        Path config = app.platform().directories().config();
        List<SqlTemplate> before = templates.all();
        return part(app, templates.file(), () -> new SqlTemplates(config).all(), read -> {
            List<SqlTemplate> now = templates.all();
            templates.setAll(ThreeWay.list(before, now, read, SqlTemplate::name));
            if (!now.equals(before)) {
                logged(templates.file(), app.saveTemplates());
            }
        });
    }

    /** Se il file non è ancora stato aperto non c'è niente da aggiornare: chi lo aprirà leggerà quello nuovo. */
    private static CompletableFuture<Void> virtualKeys(AppContext app) {
        Path data = app.platform().directories().data();
        Optional<Map<String, VirtualKeyStore.Entry>> early = VirtualKeyStore.loaded(data)
                .map(VirtualKeyStore::entries);
        record Keys(VirtualKeyStore store, Map<String, VirtualKeyStore.Entry> before,
                Map<String, VirtualKeyStore.Entry> read) {}
        return part(app, data.resolve(VirtualKeyStore.FILE_NAME), () -> {
            VirtualKeyStore store = VirtualKeyStore.loaded(data).orElse(null);
            return store == null ? null : new Keys(store, early.orElseGet(store::entries), store.read());
        }, keys -> {
            if (keys == null) {
                return;
            }
            Map<String, VirtualKeyStore.Entry> now = keys.store().entries();
            keys.store().replaceInMemory(ThreeWay.map(keys.before(), now, keys.read()));
            if (!now.equals(keys.before())) {
                logged(keys.store().file(), VirtualKeyFiles.save(app.writes(), keys.store()));
            }
        });
    }

    private static void logged(Path file, CompletableFuture<?> write) {
        write.whenComplete((done, e) -> {
            if (e != null) {
                LOG.warn("Profilo: {} non scritto: {}", file.getFileName(), Fx.message(e));
            }
        });
    }

    /** Le preferenze lette, con la finestra e i percorsi di questo computer e ciò che l'utente ha cambiato intanto. */
    static Settings merged(Settings before, Settings now, Settings read) {
        return new Settings(ThreeWay.pick(before.theme(), now.theme(), read.theme()),
                ThreeWay.pick(before.language(), now.language(), read.language()),
                ThreeWay.pick(before.fetchSize(), now.fetchSize(), read.fetchSize()),
                ThreeWay.pick(before.pageSize(), now.pageSize(), read.pageSize()),
                ThreeWay.pick(before.showSystemObjects(), now.showSystemObjects(), read.showSystemObjects()),
                now.width(), now.height(), now.maximized(), now.navigatorDivider(), now.recentFiles(),
                now.scriptsFolder(), ThreeWay.pick(before.editor(), now.editor(), read.editor()),
                ThreeWay.pick(before.format(), now.format(), read.format()),
                ThreeWay.pick(before.results(), now.results(), read.results()),
                ThreeWay.pick(before.layout(), now.layout(), read.layout()),
                ThreeWay.pick(before.connections(), now.connections(), read.connections()));
    }
}
