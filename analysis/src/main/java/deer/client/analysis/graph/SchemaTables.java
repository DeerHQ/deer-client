package deer.client.analysis.graph;

import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Legge le tabelle da cui nasce uno {@link SchemaGraph}. */
public final class SchemaTables {
    private SchemaTables() {}

    /**
     * Le tabelle di uno schema o di un catalogo, con colonne, chiavi e gli indici disponibili. Senza
     * né l'uno né l'altro, nei motori che al posto degli schemi hanno più
     * cataloghi (MySQL, MariaDB), legge un catalogo alla volta: una lettura
     * sola non direbbe di quale catalogo è una tabella, e darebbe a due
     * tabelle omonime le stesse chiavi.
     */
    public static CompletableFuture<List<TableInfo>> read(DatabaseSession session, String catalog, String schema) {
        MetadataService md;
        try {
            md = session.metadata();
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        DatabasePlugin plugin = session.plugin();
        if (catalog != null || schema != null || plugin.usesSchemas() || !plugin.usesCatalogs()) {
            return md.read(connection -> plugin.schemaModelForAnalysis(connection, catalog, schema));
        }
        return md.roots().thenCompose(roots -> {
            CompletableFuture<List<TableInfo>> all = CompletableFuture.completedFuture(new ArrayList<>());
            for (MetaNode root : roots) {
                if (root.kind() == MetaKind.CATALOG) {
                    all = all.thenCompose(before -> md.read(connection ->
                            plugin.schemaModelForAnalysis(connection, root.catalog(), null))
                            .thenApply(tables -> {
                                before.addAll(tables);
                                return before;
                            }));
                }
            }
            return all;
        });
    }
}
