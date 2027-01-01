package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.features.SearchHit;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.CatalogIndex;
import deer.client.engine.CatalogRefresh;
import deer.client.engine.DatabaseSession;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * La copia locale del catalogo vista dall'applicazione: che cosa c'è già
 * all'avvio, la rilettura in sottofondo dopo l'apertura, e che cosa è stato
 * verificato in questa esecuzione. Legge e scrive file: mai sul thread
 * dell'interfaccia, salvo dove detto.
 */
public final class LocalCatalog {
    private static final Map<AppContext, LocalCatalog> INSTANCES = Collections.synchronizedMap(
            new java.util.WeakHashMap<>());

    private final AppContext app;
    private final CatalogIndex index;
    private final Map<String, Entry> loaded = new ConcurrentHashMap<>();
    private final Set<String> verified = ConcurrentHashMap.newKeySet();
    private final Set<String> refreshing = ConcurrentHashMap.newKeySet();
    private final Set<String> again = ConcurrentHashMap.newKeySet();

    private record Entry(String fingerprint, CatalogIndex.Snapshot snapshot) {}

    private LocalCatalog(AppContext app) {
        this.app = app;
        this.index = new CatalogIndex(app.platform().directories().data().resolve("catalog-index"));
    }

    public static LocalCatalog of(AppContext app) {
        return INSTANCES.computeIfAbsent(app, LocalCatalog::new);
    }

    private long maxBytes() {
        return app.settings().connections().catalogMegabytes() * 1024L * 1024L;
    }

    /** Vero se la policy e le preferenze permettono la copia. */
    public boolean allowed() {
        return !app.policy().forbidCatalogIndex() && maxBytes() > 0;
    }

    public boolean enabled(String profileId) {
        return allowed() && !index.disabled(profileId);
    }

    public void setEnabled(ConnectionProfile profile, boolean enabled) {
        loaded.remove(profile.id());
        app.background().execute(() -> {
            try {
                index.setDisabled(profile.id(), !enabled);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    public void delete(String profileId) {
        loaded.remove(profileId);
        verified.remove(profileId);
        app.background().execute(() -> {
            try {
                index.delete(profileId);
            } catch (IOException e) {
                // La pulizia all'avvio della ricerca ci riprova.
            }
        });
    }

    /** La copia di questa connessione, se vale ancora per server e utente. Può leggere il disco. */
    public Optional<CatalogIndex.Snapshot> snapshot(ConnectionProfile profile) {
        if (!enabled(profile.id())) {
            if (!allowed()) {
                delete(profile.id());
            }
            return Optional.empty();
        }
        String print = CatalogIndex.fingerprint(profile);
        Entry e = loaded.get(profile.id());
        if (e != null && e.fingerprint().equals(print)) {
            return Optional.of(e.snapshot());
        }
        Optional<CatalogIndex.Snapshot> read = index.load(profile.id(), print);
        read.ifPresent(s -> loaded.put(profile.id(), new Entry(print, s)));
        return read;
    }

    public CompletableFuture<Optional<CatalogIndex.Snapshot>> snapshotLater(ConnectionProfile profile) {
        return CompletableFuture.supplyAsync(() -> snapshot(profile), app.background());
    }

    /** La struttura è cambiata: ciò che c'è torna non verificato. */
    public void unverify(String profileId) {
        verified.remove(profileId);
    }

    /** Rilegge in sottofondo e salva. Richieste insieme non si accavallano. */
    public void refresh(DatabaseSession session) {
        ConnectionProfile profile = session.profile();
        String id = profile.id();
        app.background().execute(() -> {
            if (!enabled(id)) {
                return;
            }
            if (!refreshing.add(id)) {
                again.add(id);
                return;
            }
            try {
                do {
                    CatalogIndex.Snapshot read = CatalogRefresh.run(app.sessions().metadataCache(id),
                            session.metadata(), snapshot(profile).orElse(null));
                    // Intanto può essere stata spenta o la connessione tolta.
                    if (!enabled(id) || app.connections().byId(id).isEmpty()) {
                        return;
                    }
                    String print = CatalogIndex.fingerprint(profile);
                    loaded.put(id, new Entry(print, index.save(id, print, read, maxBytes())));
                    verified.add(id);
                } while (again.remove(id));
            } catch (IOException | deer.client.db.DatabaseException | RuntimeException e) {
                // Resta la copia di prima, segnata come non verificata.
                verified.remove(id);
            } finally {
                refreshing.remove(id);
            }
        });
    }

    /** «Non verificato, dati di…»; vuoto se la copia è stata riletta in questa esecuzione. */
    public String staleNote(String profileId, long savedAt) {
        return verified.contains(profileId) ? "" : ageNote(savedAt, System.currentTimeMillis());
    }

    public static String ageNote(long savedAt, long now) {
        long minutes = Math.max(0, (now - savedAt) / 60_000);
        String key = minutes < 60 ? "catalogIndex.ageMinutes" : minutes < 48 * 60 ? "catalogIndex.ageHours"
                : "catalogIndex.ageDays";
        long amount = minutes < 60 ? minutes : minutes < 48 * 60 ? minutes / 60 : minutes / (24 * 60);
        return I18n.t(key, amount);
    }

    /**
     * Gli oggetti di una copia, per la ricerca: tabelle, viste, colonne e routine.
     */
    public static List<SearchHit> hits(ConnectionProfile profile, CatalogIndex.Snapshot snapshot) {
        List<SearchHit> out = new ArrayList<>();
        for (CatalogIndex.Schema s : snapshot.schemas()) {
            for (TableInfo t : s.tables()) {
                MetaNode n = t.table();
                out.add(new SearchHit(profile, n));
                for (ColumnDef c : t.columns()) {
                    out.add(new SearchHit(profile, new MetaNode(MetaKind.COLUMN, c.name(), n.catalog(), n.schema(),
                            n.name(), null, c.typeName(), true), n.kind()));
                }
            }
            s.routines().forEach(r -> out.add(new SearchHit(profile, r)));
        }
        return out;
    }

    /** Le copie di tutte le connessioni salvate, e intanto via i file di quelle tolte. */
    public Map<ConnectionProfile, CatalogIndex.Snapshot> all() {
        Map<ConnectionProfile, CatalogIndex.Snapshot> out = new java.util.LinkedHashMap<>();
        if (app.connections().recoveryProblem().isEmpty()) {
            Set<String> ids = new java.util.HashSet<>();
            app.connections().all().forEach(p -> ids.add(p.id()));
            try {
                index.prune(ids);
            } catch (IOException e) {
                // Si riprova alla prossima ricerca.
            }
        }
        for (ConnectionProfile p : app.connections().all()) {
            snapshot(p).ifPresent(s -> out.put(p, s));
        }
        return out;
    }
}
