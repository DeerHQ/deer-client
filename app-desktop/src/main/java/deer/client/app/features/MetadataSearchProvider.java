package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BooleanSupplier;

/**
 * La ricerca con le API dei metadati che esistono già ({@code roots},
 * {@code children}, {@code schemaModel}): percorre il catalogo come il
 * navigator su un thread in background, leggendo dalla {@link MetadataCache}
 * del profilo. La prima volta è lenta sui database grandi, ma funziona con
 * ogni driver.
 */
public final class MetadataSearchProvider implements SearchProvider {
    private final AppContext app;

    /** La ricerca sulle connessioni dell'applicazione. */
    public MetadataSearchProvider(AppContext app) {
        this.app = app;
    }

    @Override
    public CompletableFuture<Void> search(ConnectionProfile profile, SearchQuery query, Sink sink) {
        return app.sessions().connect(profile).thenAcceptAsync(session -> {
            try {
                MetadataService md = session.metadata();
                CatalogWalk.run(profile, source(app.sessions().metadataCache(profile.id()), md, sink::cancelled),
                        query, sink);
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            } catch (CompletionException e) {
                throw e;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, app.background());
    }

    /**
     * Le letture della ricerca, dalla cache del profilo: ciò che il navigator
     * o il completamento hanno già letto non si rilegge, e una seconda ricerca
     * non torna al database.
     */
    static CatalogWalk.Source source(MetadataCache cache, MetadataService md) {
        return source(cache, md, () -> false);
    }

    /**
     * Come {@link #source(MetadataCache, MetadataService)}, ma smette di
     * aspettare una lettura quando la ricerca è annullata
     * ({@link CatalogWalk#await}): una ricerca sostituita da una nuova non
     * resta appesa a uno schema grande. La lettura finisce lo stesso e resta
     * nella cache per chi la chiede dopo.
     *
     * @param cancelled vero quando la ricerca è annullata
     */
    static CatalogWalk.Source source(MetadataCache cache, MetadataService md, BooleanSupplier cancelled) {
        return new CatalogWalk.Source() {
            @Override
            public List<MetaNode> roots() {
                return CatalogWalk.await(cache.roots(md), cancelled);
            }

            @Override
            public List<MetaNode> children(MetaNode parent) {
                return CatalogWalk.await(cache.children(md, parent), cancelled);
            }

            @Override
            public List<TableInfo> schemaModel(String catalog, String schema) {
                return CatalogWalk.await(cache.schemaModelWithViews(md, catalog, schema, null), cancelled);
            }
        };
    }
}
