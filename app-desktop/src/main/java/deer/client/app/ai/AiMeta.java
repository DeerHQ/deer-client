package deer.client.app.ai;

import deer.client.app.AppContext;
import deer.client.app.PluginNames;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** Il catalogo per le funzioni AI: sempre dalla connessione dei metadati, in sola lettura. */
public final class AiMeta {
    private AiMeta() {}

    /** Il plugin di una connessione. */
    public static Optional<DatabasePlugin> plugin(AppContext app, ConnectionProfile profile) {
        return profile == null ? Optional.empty() : app.plugins().byId(profile.driverId());
    }

    /** Il nome del dialetto della connessione, come lo dà il plugin. */
    public static String dialect(AppContext app, ConnectionProfile profile) {
        return plugin(app, profile).map(PluginNames::dialect).orElse("SQL");
    }

    /** Il servizio dei metadati della connessione, che si apre se serve. */
    public static CompletableFuture<MetadataService> metadata(AppContext app, ConnectionProfile profile) {
        if (profile == null) {
            return CompletableFuture.failedFuture(new DatabaseException(deer.client.app.I18n.t("ai.noConnection")));
        }
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                MetadataService md = s.metadata();
                md.setShowSystemObjects(app.settings().showSystemObjects());
                return CompletableFuture.completedFuture(md);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    /**
     * Il nodo di una tabella dato lo schema scritto dall'utente o dal modello:
     * nei database con cataloghi e senza schemi il nome va nel catalogo. Il
     * tipo è sempre tabella, anche per una vista: quello vero lo dà {@link #tableInfo}.
     */
    public static MetaNode tableNode(DatabasePlugin plugin, String schema, String table) {
        String s = schema == null || schema.isBlank() ? null : schema.strip();
        boolean catalogOnly = plugin != null && !plugin.usesSchemas() && plugin.usesCatalogs();
        return new MetaNode(MetaKind.TABLE, table.strip(), catalogOnly ? s : null, catalogOnly ? null : s, null, null,
                "", false);
    }

    /** La struttura di una tabella o vista, con il tipo che ha nel catalogo. */
    public static CompletableFuture<TableInfo> tableInfo(AppContext app, ConnectionProfile profile, String schema,
            String table) {
        MetaNode node = tableNode(plugin(app, profile).orElse(null), schema, table);
        return metadata(app, profile).thenCompose(md -> md.tableOrViewInfo(node));
    }
}
