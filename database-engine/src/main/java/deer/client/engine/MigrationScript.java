package deer.client.engine;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Lo script DDL che porta lo schema di destinazione a essere come quello di
 * origine, da un {@link SchemaDiffResult}, nella sintassi del plugin di
 * destinazione. Le istruzioni vengono dai metodi DDL del plugin
 * ({@link DatabasePlugin#addColumnSql}, {@link DatabasePlugin#alterColumnSql},
 * {@link DatabasePlugin#dropTableSql}...): dove il dialetto non permette una
 * modifica, lo script contiene il commento del plugin che lo spiega.
 *
 * <p>L'ordine evita gli errori di dipendenza: prima si tolgono chiavi esterne
 * e indici che non servono più, poi le tabelle in più (quelle che puntano
 * prima di quelle puntate), poi si creano le tabelle nuove (quelle puntate
 * prima), si cambiano colonne e chiavi primarie, e alla fine si aggiungono
 * indici e chiavi esterne. Lo script non si esegue da solo: va letto prima,
 * perché togliere colonne e tabelle cancella dati.
 */
public final class MigrationScript {
    private MigrationScript() {}

    /**
     * Lo script per la destinazione. Le tabelle nuove si creano nello schema
     * delle tabelle di destinazione confrontate, se ce ne sono; altrimenti
     * senza schema, cioè in quello corrente della connessione.
     */
    public static String generate(SchemaDiffResult diff, DatabasePlugin target) {
        MetaNode any = Stream.concat(diff.changed().stream().map(d -> d.target().table()),
                diff.removed().stream().map(TableInfo::table)).findFirst().orElse(null);
        return generate(diff, target, any == null ? null : any.catalog(), any == null ? null : any.schema());
    }

    /**
     * Lo script per la destinazione, con le tabelle nuove create in
     * {@code catalog} e {@code schema}.
     *
     * @param catalog catalogo delle tabelle nuove, o {@code null}
     * @param schema schema delle tabelle nuove, o {@code null} per quello corrente
     */
    public static String generate(SchemaDiffResult diff, DatabasePlugin target, String catalog, String schema) {
        StringBuilder out = new StringBuilder(SqlComment.of(ScriptNote.MIGRATION, target.displayName()))
                .append('\n');
        if (diff.isEmpty()) {
            return out.append(SqlComment.of(ScriptNote.SAME_SCHEMAS)).append('\n').toString();
        }
        List<String> block = new ArrayList<>();

        for (SchemaDiffResult.TableDiff d : diff.changed()) {
            for (ForeignKeyDef fk : d.removedForeignKeys()) {
                block.add(target.dropForeignKeySql(d.target().table(), fk));
            }
            for (IndexDef index : d.removedIndexes()) {
                // Un indice che qui non si può ricreare com'è resta quello che c'è: lo dice il commento più sotto.
                if (d.addedIndexes().stream().anyMatch(i -> i.name().equalsIgnoreCase(index.name())
                        && i.detail() != null && !i.detail().writableBy(target.id()))) {
                    continue;
                }
                block.add(target.dropIndexSql(d.target().table(), index.name()));
            }
        }
        section(out, SqlComment.of(ScriptNote.DROP_KEYS_AND_INDEXES), block);

        for (TableInfo t : dependencyOrder(diff.removed()).reversed()) {
            block.add(target.dropTableSql(t.table()));
        }
        section(out, SqlComment.of(ScriptNote.DROP_TABLES), block);

        for (TableInfo t : dependencyOrder(diff.added())) {
            block.add(target.createTableSql(retarget(t, catalog, schema)).strip());
        }
        section(out, SqlComment.of(ScriptNote.NEW_TABLES), block);

        for (SchemaDiffResult.TableDiff d : diff.changed()) {
            MetaNode node = d.target().table();
            if (d.primaryKeyChanged() && !d.target().primaryKey().isEmpty()) {
                block.add(target.dropPrimaryKeySql(node, ""));
            }
            for (ColumnDef c : d.addedColumns()) {
                block.add(target.addColumnSql(node, c));
            }
            for (SchemaDiffResult.ColumnChange change : d.changedColumns()) {
                ColumnDef wanted = renamed(change.source(), change.target().name());
                String sql = target.alterColumnSql(node, change.target(), wanted);
                if (!sql.isBlank()) {
                    block.add(sql);
                }
            }
            for (ColumnDef c : d.removedColumns()) {
                block.add(target.dropColumnSql(node, c.name()));
            }
            if (d.primaryKeyChanged() && !d.source().primaryKey().isEmpty()) {
                block.add(target.addPrimaryKeySql(node, d.source().primaryKey()));
            }
            for (IndexDef index : d.addedIndexes()) {
                block.add(target.createIndexSql(node, retarget(index, d.source().table().schema(),
                        schema(node, schema))));
            }
            section(out, SqlComment.of(ScriptNote.TABLE, node.qualifiedName()), block);
        }

        for (SchemaDiffResult.TableDiff d : diff.changed()) {
            for (ForeignKeyDef fk : d.addedForeignKeys()) {
                block.add(target.addForeignKeySql(d.target().table(),
                        retarget(fk, d.source().table().schema(), schema(d.target().table(), schema))));
            }
        }
        section(out, SqlComment.of(ScriptNote.NEW_FOREIGN_KEYS), block);
        return out.toString();
    }

    private static String schema(MetaNode node, String fallback) {
        return node.schema() != null ? node.schema() : fallback;
    }

    private static void section(StringBuilder out, String comment, List<String> statements) {
        if (statements.isEmpty()) {
            return;
        }
        out.append('\n').append(comment).append('\n');
        for (String s : statements) {
            out.append(s.strip()).append('\n');
        }
        statements.clear();
    }

    private static ColumnDef renamed(ColumnDef c, String name) {
        return new ColumnDef(name, c.typeName(), c.jdbcType(), c.size(), c.scale(), c.nullable(), c.defaultValue(),
                c.autoIncrement(), c.comment(), c.ordinal(), c.generated(), c.generation());
    }

    /** La tabella dell'origine spostata nello schema di destinazione, con le sue chiavi esterne. */
    private static TableInfo retarget(TableInfo t, String catalog, String schema) {
        MetaNode node = new MetaNode(MetaKind.TABLE, t.table().name(), catalog, schema, null, null, t.table().detail(),
                false);
        List<ForeignKeyDef> fks = t.foreignKeys().stream().map(fk -> retarget(fk, t.table().schema(), schema))
                .toList();
        List<IndexDef> indexes = t.indexes().stream().map(i -> retarget(i, t.table().schema(), schema)).toList();
        return new TableInfo(node, t.columns(), t.primaryKey(), fks, indexes, t.comment());
    }

    private static IndexDef retarget(IndexDef index, String from, String to) {
        return index.detail() == null ? index : index.withDetail(index.detail().moved(from, to));
    }

    /** Una chiave esterna verso lo schema confrontato punta allo schema di destinazione. */
    private static ForeignKeyDef retarget(ForeignKeyDef fk, String sourceSchema, String targetSchema) {
        if (fk.refSchema() == null || Objects.equals(fk.refSchema(), sourceSchema)) {
            return new ForeignKeyDef(fk.name(), fk.columns(), targetSchema, fk.refTable(), fk.refColumns(),
                    fk.onUpdate(), fk.onDelete());
        }
        return fk;
    }

    /** Le tabelle con quelle puntate prima di quelle che puntano; i cicli restano nell'ordine dato. */
    static List<TableInfo> dependencyOrder(List<TableInfo> tables) {
        Map<String, TableInfo> byName = new LinkedHashMap<>();
        tables.forEach(t -> byName.putIfAbsent(t.table().name().toLowerCase(Locale.ROOT), t));
        List<TableInfo> out = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        boolean progress = true;
        while (out.size() < byName.size() && progress) {
            progress = false;
            for (var e : byName.entrySet()) {
                if (done.contains(e.getKey())) {
                    continue;
                }
                boolean ready = e.getValue().foreignKeys().stream()
                        .map(fk -> fk.refTable().toLowerCase(Locale.ROOT))
                        .allMatch(ref -> ref.equals(e.getKey()) || !byName.containsKey(ref) || done.contains(ref));
                if (ready) {
                    done.add(e.getKey());
                    out.add(e.getValue());
                    progress = true;
                }
            }
        }
        byName.forEach((k, t) -> {
            if (!done.contains(k)) {
                out.add(t);
            }
        });
        return out;
    }
}
