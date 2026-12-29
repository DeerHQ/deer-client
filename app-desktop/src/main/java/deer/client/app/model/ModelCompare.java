package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.ModelSchema;
import deer.client.app.features.DdlScript;
import deer.client.app.features.PluginDdlDialect;
import deer.client.app.features.SchemaComparison;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.TableDifference;
import deer.client.core.Explanation;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.ViewColumnUsage;
import java.util.ArrayList;
import java.util.List;

/**
 * Il confronto tra il modello e un database, con lo stesso motore del
 * confronto di schemi ({@link SchemaComparison}): il modello è la sorgente,
 * il database la destinazione. Le tabelle lette dal catalogo si riportano
 * prima ai tipi del modello ({@link ModelSchema#alignForCompare}), così un
 * {@code int4} letto da un database e un {@code integer} del modello sono la
 * stessa cosa. Lo script di allineamento crea le tabelle che mancano con il
 * DDL del modello (padri prima dei figli, chiavi esterne comprese) e cambia
 * le altre con le istruzioni del plugin; le tabelle che il modello non ha si
 * tolgono solo se richiesto, altrimenti restano commentate.
 */
public final class ModelCompare {
    private ModelCompare() {}

    /**
     * L'esito.
     *
     * @param result le differenze, tabella per tabella
     * @param script lo script che porta il database al modello, vuoto se sono uguali
     * @param rejected ciò che il motore rifiuta delle tabelle da creare: con qualcosa qui lo script non si esegue
     * @param typeLimits i limiti dei tipi del modello che il motore non applica
     */
    public record Comparison(SchemaComparison.Result result, String script, List<Explanation> rejected,
            List<Explanation> typeLimits) {
        /** Vero se il database è come il modello. */
        public boolean isEmpty() {
            return result.differences().isEmpty();
        }
    }

    /**
     * Confronta il modello con le tabelle lette dal database.
     *
     * @param database le tabelle dello schema, meglio se con gli indici
     * @param catalog il catalogo del database, o {@code null}
     * @param schema lo schema del database, o {@code null}
     * @param includeDrops vero per togliere davvero le tabelle che il modello non ha
     */
    public static Comparison compare(DataModel model, List<TableInfo> database, DatabasePlugin plugin, String catalog,
            String schema, boolean includeDrops) {
        return compare(model, database, plugin, catalog, schema, includeDrops, List.of());
    }

    static Comparison compare(DataModel model, List<TableInfo> database, DatabasePlugin plugin, String catalog,
            String schema, boolean includeDrops, List<ViewColumnUsage> views) {
        List<TableInfo> wanted = ModelSchema.tables(model, plugin, catalog, schema);
        List<TableInfo> tables = database.stream().filter(t -> t.table().kind() == MetaKind.TABLE).toList();
        List<TableInfo> actual = ModelSchema.alignForCompare(tables, wanted, plugin);
        // Un motore senza commenti (SQLite) li perde: allora non contano.
        MetaNode probe = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
        boolean comments = plugin.commentSql(probe, "x").isPresent();
        SchemaComparison.Options options = new SchemaComparison.Options(true, !comments, true);
        SchemaComparison.Result result = SchemaComparison.compare(wanted, actual, options);
        List<TableInfo> added = result.tables().stream().filter(t -> t.change() == Change.ADDED)
                .map(TableDifference::source).toList();
        List<TableDifference> others = result.tables().stream().filter(t -> t.change() != Change.ADDED).toList();
        StringBuilder script = new StringBuilder();
        if (!added.isEmpty()) {
            script.append(ModelSchema.createScript(added, plugin));
        }
        List<String> rest = SchemaComparison.migration(new SchemaComparison.Result(others, options, views),
                new PluginDdlDialect(plugin), schema, catalog, schema, includeDrops);
        if (!rest.isEmpty()) {
            if (!script.isEmpty()) {
                script.append('\n');
            }
            script.append(DdlScript.join(new ArrayList<>(rest)));
        }
        return new Comparison(result, script.toString(), ModelSchema.rejected(added, plugin),
                ModelSchema.typeLimits(model, plugin));
    }
}
