package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Connessione, pagine e navigator sul motore vero: il driver si carica (e si
 * scarica, se è di quelli su richiesta), una query torna a pagine, e una
 * tabella appena creata si trova scendendo dalla radice del navigator, con le
 * sue colonne.
 */
@Tag(LiveEngine.TAG)
class LiveNavigatorTest {
    private static final String TABLE = "dc_nav_conti";

    @Test
    void siCollegaLeggeAPagineETrovaLaTabellaNelNavigator() throws Exception {
        LiveEngine engine = LiveEngine.require();
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            s.execute(engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(50))"),
                    ExecutionOptions.DEFAULT).join();
            try {
                for (int i = 1; i <= 5; i++) {
                    s.execute("INSERT INTO \"" + TABLE + "\" (\"id\", \"nome\") VALUES (" + i + ", 'n" + i + "')",
                            ExecutionOptions.DEFAULT).join();
                }
                MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                var page = (ExecutionResult.Rows) s.execute(s.plugin().dataQuery(table, "",
                        s.plugin().quoteIdentifier("id"), 100), new ExecutionOptions(100, 2, false)).join();
                assertEquals(2, page.rows().size());
                assertTrue(page.hasMore());
                assertEquals(2, s.fetchMore(2).join().rows().size());

                var md = s.metadata();
                var queue = new ArrayDeque<MetaNode>(md.roots().join());
                List<String> seen = new ArrayList<>();
                MetaNode found = null;
                int visited = 0;
                while (found == null && !queue.isEmpty() && visited++ < 300) {
                    MetaNode node = queue.poll();
                    seen.add(node.kind() + ":" + node.name());
                    if (node.kind() == MetaKind.TABLE && node.name().equalsIgnoreCase(TABLE)) {
                        found = node;
                    } else if (onThePath(engine, node)) {
                        queue.addAll(md.children(node).join());
                    }
                }
                assertTrue(found != null, "il navigator non mostra " + TABLE + ": " + seen);
                List<String> columns = md.columns(found).join().stream().map(n -> n.name().toLowerCase()).toList();
                assertEquals(List.of("id", "nome"), columns);
                assertFalse(md.ddl(found).join().isBlank());
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /** Una vista materializzata sta in una cartella sola, la sua dove c'è. */
    @Test
    void unaVistaMaterializzataStaInUnaCartellaSola() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("postgresql", "cockroachdb", "oracle", "clickhouse").contains(engine.id()),
                "il motore non ha viste materializzate");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            LiveEngine.attempt(s, "DROP MATERIALIZED VIEW dc_navigatore_riepilogo");
            LiveEngine.attempt(s, "DROP TABLE dc_navigatore_riepilogo");
            LiveEngine.attempt(s, "DROP TABLE dc_navigatore_ordini");
            boolean clickhouse = engine.id().equals("clickhouse");
            try {
                s.execute(clickhouse ? "CREATE TABLE dc_navigatore_ordini (id Int32) ENGINE = MergeTree ORDER BY id"
                        : "CREATE TABLE dc_navigatore_ordini (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
                s.execute("CREATE MATERIALIZED VIEW dc_navigatore_riepilogo "
                        + (clickhouse ? "ENGINE = MergeTree ORDER BY id " : "") + "AS SELECT id FROM dc_navigatore_ordini",
                        ExecutionOptions.DEFAULT).join();
                var md = s.metadata();
                List<String> where = new ArrayList<>();
                for (MetaNode folder : md.children(new MetaNode(engine.schema() == null ? MetaKind.CATALOG
                        : MetaKind.SCHEMA, engine.schema(), engine.catalog(), engine.schema(), null, null, "", false))
                        .join()) {
                    for (MetaNode n : md.children(folder).join()) {
                        if (n.name().equalsIgnoreCase("dc_navigatore_riepilogo")) {
                            where.add(folder.folderOf() + " " + n.kind());
                        }
                    }
                }
                // CockroachDB non ha la cartella: restano tra le viste.
                assertEquals(List.of(engine.id().equals("cockroachdb") ? "VIEW MATERIALIZED_VIEW"
                        : "MATERIALIZED_VIEW MATERIALIZED_VIEW"), where);
            } finally {
                LiveEngine.attempt(s, "DROP MATERIALIZED VIEW dc_navigatore_riepilogo");
                LiveEngine.attempt(s, "DROP TABLE dc_navigatore_riepilogo");
                LiveEngine.attempt(s, "DROP TABLE dc_navigatore_ordini");
            }
        }
    }

    /** Colonne di un motore e i tipi che il navigator ne mostra. */
    private static final Map<String, List<String>> TYPES = Map.of(
            "postgresql", List.of("a serial, b bool, c timestamptz, d numeric(12,2), e numeric, f varchar(80), "
                    + "g varchar, h text, i char(3), j bit(8), k varbit(5), l numeric(12), m int[], n jsonb, o uuid, "
                    + "p numeric(20,2)[]",
                    "serial NOT NULL, bool, timestamptz, numeric(12,2), numeric, varchar(80), varchar, text, bpchar(3), "
                    + "bit(8), varbit(5), numeric(12), _int4, jsonb, uuid, _numeric"),
            "mysql", List.of("a int, b decimal(12,2), c varchar(80), d tinytext, e enum('uno','due'), f datetime, "
                    + "g decimal(8,2) unsigned, h varbinary(16), i bigint unsigned",
                    "INT, DECIMAL(12,2), VARCHAR(80), TINYTEXT, ENUM, DATETIME, DECIMAL(8,2) UNSIGNED, VARBINARY(16), "
                    + "BIGINT UNSIGNED"),
            "sqlserver", List.of("a int, b decimal(12,2), c nvarchar(80), d nvarchar(max), e uniqueidentifier, "
                    + "f money, g bit, h numeric(9) identity",
                    "int, decimal(12,2), nvarchar(80), nvarchar, uniqueidentifier, money, bit, "
                    + "numeric(9) identity NOT NULL"),
            "oracle", List.of("a NUMBER, b NUMBER(12,2), c VARCHAR2(80), d CLOB, e DATE, f NUMBER(10), g RAW(16)",
                    "NUMBER, NUMBER(12,2), VARCHAR2(80), CLOB, DATE, NUMBER(10), RAW(16)"));

    /** La lunghezza c'è solo per i tipi che l'hanno, con le dimensioni che dà il driver vero. */
    @Test
    void iTipiHannoLaLunghezzaSoloSeCeLHanno() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(TYPES.containsKey(engine.id()), "di questo motore non ci sono tipi in elenco");
        List<String> types = TYPES.get(engine.id());
        showsTypes(engine, types);
    }

    /** Una scala negativa, che PostgreSQL accetta dalla versione 15. */
    @Test
    void laScalaNegativaSiVede() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("postgresql"), "solo PostgreSQL");
        try (DatabaseSession s = engine.open()) {
            Object version = LiveEngine.rows(s, "SELECT current_setting('server_version_num')::int").getFirst()
                    .getFirst();
            assumeTrue(((Number) version).intValue() >= 150000, "prima di PostgreSQL 15 non c'è");
        }
        showsTypes(engine, List.of("a numeric(5,-2)", "numeric(5,-2)"));
    }

    private static void showsTypes(LiveEngine engine, List<String> types) throws Exception {
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            LiveEngine.attempt(s, "DROP TABLE dc_navigatore_tipi");
            try {
                s.execute("CREATE TABLE dc_navigatore_tipi (" + types.getFirst() + ")", ExecutionOptions.DEFAULT).join();
                String name = engine.id().equals("oracle") ? "DC_NAVIGATORE_TIPI" : "dc_navigatore_tipi";
                assertEquals(types.getLast(), String.join(", ", s.metadata().columns(engine.node(MetaKind.TABLE, name))
                        .join().stream().map(MetaNode::detail).toList()));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE dc_navigatore_tipi");
            }
        }
    }

    /** Vero per i nodi che portano alle tabelle create dalla prova: il suo catalogo, il suo schema, le cartelle delle tabelle. */
    private static boolean onThePath(LiveEngine engine, MetaNode node) {
        return switch (node.kind()) {
            case CATALOG -> engine.catalog() == null || node.name().equalsIgnoreCase(engine.catalog());
            case SCHEMA -> engine.schema() == null || node.name().equalsIgnoreCase(engine.schema());
            case FOLDER -> node.folderOf() == MetaKind.TABLE && node.table() == null;
            default -> false;
        };
    }
}
