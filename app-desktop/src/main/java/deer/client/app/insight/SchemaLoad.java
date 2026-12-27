package deer.client.app.insight;

import deer.client.analysis.graph.Link;
import deer.client.analysis.graph.SchemaGraph;
import deer.client.analysis.graph.SchemaTables;
import deer.client.analysis.graph.VirtualKeys;
import deer.client.app.AppContext;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Carica il modello di uno schema e ne fa il grafo delle chiavi esterne, con quelle virtuali. */
final class SchemaLoad {
    private SchemaLoad() {}

    /** Il modello e il grafo. */
    record Loaded(List<TableInfo> tables, SchemaGraph graph, int virtualLinks) {}

    static CompletableFuture<Loaded> load(AppContext app, DatabaseSession session, String catalog, String schema) {
        return SchemaTables.read(session, catalog, schema).thenApply(tables -> {
            // Le stesse chiavi virtuali della griglia: un solo file, nella cartella dei dati.
            List<Link> virtual = VirtualKeys.read(app.platform().directories().data(), session.profile().id());
            SchemaGraph graph = new SchemaGraph(tables, virtual);
            int used = (int) graph.links().stream().filter(Link::virtual).count();
            return new Loaded(tables, graph, used);
        });
    }

    /** Il titolo dello schema: il nome, o quello della connessione. */
    static String scope(DatabaseSession session, String schema) {
        return schema == null || schema.isEmpty() ? session.profile().name() : session.profile().name() + " · "
                + schema;
    }
}
