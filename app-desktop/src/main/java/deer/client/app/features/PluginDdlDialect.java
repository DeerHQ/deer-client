package deer.client.app.features;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.sql.SqlLexer;
import deer.client.sql.TokenType;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Il dialetto DDL del database vero: passa ogni operazione ai metodi del
 * plugin ({@link DatabasePlugin#addColumnSql}, {@link DatabasePlugin#alterColumnSql}
 * e gli altri), che conoscono la sintassi e i limiti del motore. Dove il
 * motore non sa fare una modifica, il plugin risponde con un commento che lo
 * spiega, e il commento resta nello script. Per i commenti di tabelle e
 * colonne, il progettista aggiunge l'avviso se il plugin restituisce vuoto.
 */
public final class PluginDdlDialect extends GenericDdlDialect {
    private final DatabasePlugin plugin;

    /** Il dialetto del plugin. */
    public PluginDdlDialect(DatabasePlugin plugin) {
        super(plugin::quoteIdentifier);
        this.plugin = plugin;
    }

    /** Il dialetto del database del profilo; quello standard se il plugin non c'è. */
    public static DdlDialect forProfile(AppContext app, ConnectionProfile profile) {
        return app.plugins().byId(profile.driverId()).<DdlDialect>map(PluginDdlDialect::new)
                .orElseGet(GenericDdlDialect::new);
    }

    @Override
    public String qualified(TableRef table) {
        return plugin.qualified(node(table));
    }

    @Override
    public List<String> createTable(TableSpec table) {
        List<ColumnDef> columns = new ArrayList<>();
        for (int i = 0; i < table.columns().size(); i++) {
            columns.add(column(table.columns().get(i), i + 1));
        }
        List<ForeignKeyDef> fks = table.foreignKeys().stream().map(PluginDdlDialect::foreignKey).toList();
        TableInfo info = new TableInfo(node(table.table()), columns, table.primaryKey(), fks, List.of(), "");
        List<String> out = new ArrayList<>(split(plugin.createTableSql(info)));
        for (IndexSpec index : table.indexes()) {
            out.addAll(createIndex(table.table(), index));
        }
        if (!table.comment().isBlank()) {
            out.addAll(tableComment(table.table(), table.comment()));
        }
        for (ColumnSpec c : table.columns()) {
            if (!c.comment().isBlank()) {
                out.addAll(columnComment(table.table(), c.name(), c.comment()));
            }
        }
        return out;
    }

    @Override
    public List<String> dropTable(TableRef table) {
        return split(plugin.dropTableSql(node(table)));
    }

    @Override
    public boolean dropTableAppliesDeleteActions() {
        return plugin.dropTableAppliesDeleteActions();
    }

    /** Come «Rinomina» nel navigator: la tabella resta nel suo catalogo e nel suo schema. */
    @Override
    public List<String> renameTable(TableRef table, String newName) {
        return split(plugin.renameSql(node(table), newName));
    }

    @Override
    public List<String> addColumn(TableRef table, ColumnSpec column) {
        return split(plugin.addColumnSql(node(table), column(column, 0)));
    }

    @Override
    public List<String> dropColumn(TableRef table, String column) {
        return split(plugin.dropColumnSql(node(table), column));
    }

    @Override
    public List<String> alterColumn(TableRef table, ColumnSpec before, ColumnSpec after) {
        // Il nome lo cambia renameColumn: qui la colonna ha già il nome nuovo.
        ColumnDef current = column(before, 0);
        ColumnDef wanted = column(after, 0);
        current = new ColumnDef(wanted.name(), current.typeName(), current.jdbcType(), current.size(),
                current.scale(), current.nullable(), current.defaultValue(), current.autoIncrement(),
                current.comment(), 0, current.generated(), current.generation());
        return split(plugin.alterColumnSql(node(table), current, wanted));
    }

    @Override
    public boolean writesAutoIncrement(ColumnSpec before, ColumnSpec after, boolean onlyKey) {
        return plugin.writesAutoIncrement(before == null ? null : column(before, 0), column(after, 0), onlyKey);
    }

    @Override
    public boolean writesComputed(ColumnSpec column) {
        return plugin.writesComputed(column(column, 0));
    }

    @Override
    public boolean recreatesColumn(ColumnSpec before, ColumnSpec after, Collection<String> retyped) {
        return plugin.recreatesColumn(column(before, 0), column(after, 0), retyped);
    }

    @Override
    public List<String> renameColumn(TableRef table, String oldName, String newName) {
        return split(plugin.renameColumnSql(node(table), oldName, newName));
    }

    @Override
    public List<String> addPrimaryKey(TableRef table, List<String> columns) {
        return split(plugin.addPrimaryKeySql(node(table), columns));
    }

    @Override
    public List<String> dropPrimaryKey(TableRef table) {
        return dropPrimaryKey(table, null);
    }

    @Override
    public List<String> dropPrimaryKey(TableRef table, String constraintName) {
        return split(plugin.dropPrimaryKeySql(node(table), constraintName));
    }

    @Override
    public boolean canCreateIndex(IndexSpec index) {
        return index.detail() == null || index.detail().writableBy(plugin.id());
    }

    @Override
    public List<String> createIndex(TableRef table, IndexSpec index) {
        return split(plugin.createIndexSql(node(table), index.toDef()));
    }

    @Override
    public List<String> dropIndex(TableRef table, IndexSpec index) {
        return split(plugin.dropIndexSql(node(table), index.name()));
    }

    @Override
    public boolean altersForeignKeys() {
        return plugin.altersForeignKeys();
    }

    @Override
    public boolean referencesMissingTables() {
        return plugin.referencesMissingTables();
    }

    @Override
    public boolean qualifiesReferences() {
        return plugin.qualifiesReferences();
    }

    @Override
    public List<String> rejectedForeignKey(TableRef table, ForeignKeySpec foreignKey) {
        TableInfo info = new TableInfo(node(table), List.of(), List.of(), List.of(foreignKey(foreignKey)), List.of(),
                "");
        return plugin.rejectedIn(info).stream().map(SqlComment::of).toList();
    }

    @Override
    public List<String> addForeignKey(TableRef table, ForeignKeySpec foreignKey) {
        return split(plugin.addForeignKeySql(node(table), foreignKey(foreignKey)));
    }

    @Override
    public List<String> dropForeignKey(TableRef table, ForeignKeySpec foreignKey) {
        return split(plugin.dropForeignKeySql(node(table), foreignKey(foreignKey)));
    }

    @Override
    public List<String> tableComment(TableRef table, String comment) {
        return plugin.commentSql(node(table), comment).map(List::of)
                .orElseGet(() -> unsupportedComment(qualified(table)));
    }

    @Override
    public List<String> columnComment(TableRef table, String column, String comment) {
        return plugin.columnCommentSql(node(table), column, comment).map(List::of)
                .orElseGet(() -> unsupportedComment(qualified(table) + "." + quote(column)));
    }

    private static List<String> unsupportedComment(String object) {
        return List.of(SqlComment.text(I18n.t("features.ddl.unsupportedComment", object)));
    }

    private static MetaNode node(TableRef t) {
        return new MetaNode(MetaKind.TABLE, t.name(), blankToNull(t.catalog()), blankToNull(t.schema()), null, null,
                "", false);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** La colonna del progettista come la vede il motore; il tipo arriva già completo di lunghezza. */
    private ColumnDef column(ColumnSpec c, int ordinal) {
        boolean nullable = !c.notNull() && (!c.primaryKey() || plugin.nullablePrimaryKeys());
        return new ColumnDef(c.name(), c.fullType(), Types.OTHER, 0, 0, nullable,
                c.defaultValue().isBlank() ? null : c.defaultValue(), c.autoIncrement(), c.comment(), ordinal,
                c.generated(), c.generation());
    }

    private static ForeignKeyDef foreignKey(ForeignKeySpec fk) {
        return new ForeignKeyDef(fk.name() == null ? "" : fk.name(), fk.columns(), blankToNull(fk.refSchema()),
                fk.refTable(), fk.refColumns(), action(fk.onUpdate()), action(fk.onDelete()));
    }

    private static String action(String a) {
        return a == null || a.isBlank() ? "NO ACTION" : a.strip().toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * Divide le istruzioni sui punti e virgola del dialetto e conserva il
     * testo tra i token, comprese le righe vuote nei valori testuali.
     */
    List<String> split(String sql) {
        List<String> out = new ArrayList<>();
        SqlLexer.Cursor token = new SqlLexer(plugin.flavor()).cursor(sql, 0);
        int start = -1;
        while (token.next()) {
            if (token.type() == TokenType.WHITESPACE) {
                continue;
            }
            if (token.type() == TokenType.SEMICOLON) {
                if (start >= 0) {
                    out.add(sql.substring(start, token.start()).stripTrailing());
                    start = -1;
                }
            } else if (start < 0) {
                if (token.type() == TokenType.COMMENT && sql.startsWith("--", token.start())) {
                    out.add(sql.substring(token.start(), token.end()).stripTrailing());
                } else {
                    start = token.start();
                }
            }
        }
        if (start >= 0) {
            out.add(sql.substring(start).stripTrailing());
        }
        return out;
    }
}
