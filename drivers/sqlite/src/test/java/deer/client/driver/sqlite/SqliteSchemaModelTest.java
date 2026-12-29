package deer.client.driver.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il modello dello schema per il completamento e il diagramma ER, anche con molte tabelle. */
class SqliteSchemaModelTest {
    @TempDir
    Path dir;

    @Test
    void oltreCinquecentoTabelleLeColonneSiLegginoTutte() throws Exception {
        // Il driver legge le colonne di tutte le tabelle con una SELECT composta: oltre 500 rami SQLite la rifiuta.
        int count = 600;
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("molte.db"));
                Statement st = c.createStatement()) {
            c.setAutoCommit(false);
            for (int i = 0; i < count - 2; i++) {
                st.addBatch("CREATE TABLE t" + i + " (id INTEGER PRIMARY KEY, nome TEXT, creato DATETIME)");
            }
            // «a_b» come modello LIKE troverebbe anche «axb»: ognuna deve avere solo le sue colonne.
            st.addBatch("CREATE TABLE a_b (id INTEGER PRIMARY KEY, solo_ab TEXT)");
            st.addBatch("CREATE TABLE axb (id INTEGER PRIMARY KEY, t0_id INTEGER REFERENCES t0(id))");
            st.executeBatch();
            c.commit();

            List<TableInfo> model = new SqlitePlugin().schemaModel(c, null, null);
            assertEquals(count, model.size());
            Map<String, TableInfo> byName = model.stream()
                    .collect(Collectors.toMap(t -> t.table().name(), t -> t));
            assertEquals(List.of("id", "solo_ab"), names(byName.get("a_b")));
            assertEquals(List.of("id", "t0_id"), names(byName.get("axb")));
            assertEquals(List.of("id"), byName.get("axb").primaryKey());
            assertEquals("t0", byName.get("axb").foreignKeys().getFirst().refTable());
            TableInfo t5 = byName.get("t5");
            assertEquals(List.of("id", "nome", "creato"), names(t5));
            // I tipi dichiarati valgono anche nella lettura con le tre query.
            assertEquals(java.sql.Types.TIMESTAMP, t5.columns().get(2).jdbcType());
        }
    }

    @Test
    void leTreQueryDannoQuelloCheDaIlDriverUnaTabellaAllaVolta() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("vari.db"));
                Statement st = c.createStatement()) {
            for (String ddl : List.of(
                    "CREATE TABLE tipi (a INT, b VARCHAR(30) NOT NULL, c DECIMAL(10, 2), d NUMERIC, "
                            + "e DOUBLE PRECISION, f BLOB, g, h BOOLEAN NOT NULL DEFAULT 0, "
                            + "i DATETIME DEFAULT CURRENT_TIMESTAMP, j TEXT DEFAULT ' x y ', k char(5), "
                            + "l FLOAT(7), m strano, n VARCHAR(+1, -2))",
                    "CREATE TABLE auto (id INTEGER PRIMARY KEY AUTOINCREMENT, nome TEXT)",
                    "CREATE TABLE comp (a INTEGER, b TEXT, v REAL, PRIMARY KEY (b, a))",
                    "CREATE TABLE nominata (x INTEGER, y TEXT, CONSTRAINT pk_n PRIMARY KEY (x))",
                    "CREATE TABLE senza_rowid (k TEXT PRIMARY KEY, v INTEGER) WITHOUT ROWID",
                    "CREATE TABLE generate (a INTEGER, g INTEGER AS (a * 2) STORED, h INTEGER AS (a + 1) VIRTUAL)",
                    "CREATE TABLE figlia (id INTEGER PRIMARY KEY, a INTEGER, b1 TEXT, b2 INTEGER, n INTEGER, "
                            + "x INTEGER REFERENCES auto, "
                            + "CONSTRAINT fk_a FOREIGN KEY (a) REFERENCES auto(id) ON DELETE CASCADE, "
                            + "CONSTRAINT fk_b FOREIGN KEY (b1, b2) REFERENCES comp(b, a) ON UPDATE SET NULL, "
                            + "FOREIGN KEY (n) REFERENCES nominata(x) ON DELETE RESTRICT ON UPDATE SET DEFAULT)",
                    "CREATE TABLE \"con spazio\" (\"una colonna\" TEXT, [x_y] INTEGER, `p%q` REAL, "
                            + "PRIMARY KEY (\"una colonna\"))",
                    "CREATE TABLE a_b (id INTEGER PRIMARY KEY, solo_ab TEXT)",
                    "CREATE TABLE axb (id INTEGER PRIMARY KEY, ab INTEGER REFERENCES a_b(id))",
                    "CREATE VIEW vista AS SELECT a, b FROM tipi",
                    "CREATE INDEX idx_tipi ON tipi (b)")) {
                st.execute(ddl);
            }
            DatabaseMetaData md = c.getMetaData();
            List<MetaNode> tables = JdbcMetadata.tables(md, null, null);
            assertEquals(10, tables.size());
            SqliteCatalog fast = SqliteCatalog.read(c, tables, null);
            Map<String, String> rowids = Map.of("auto", "id", "nominata", "x", "figlia", "id", "a_b", "id",
                    "axb", "id");
            for (MetaNode t : tables) {
                List<ColumnDef> columns = JdbcMetadata.columns(md, t).stream()
                        .map(new SqlitePlugin()::driverColumn)
                        .map(c1 -> new ColumnDef(c1.name(), c1.typeName(), c1.jdbcType(), c1.size(), c1.scale(),
                                c1.nullable(), c1.defaultValue(), c1.name().equals(rowids.get(t.name())), c1.comment(),
                                c1.ordinal(), c1.generated(), c1.generation())).toList();
                assertEquals(columns, fast.columns.getOrDefault(t.name(), List.of()), "colonne di " + t.name());
                assertEquals(JdbcMetadata.primaryKey(md, t), fast.primaryKeys.getOrDefault(t.name(), List.of()),
                        "chiave primaria di " + t.name());
                // Senza i nomi: il driver li sposta sulla chiave sbagliata se una non ne ha.
                assertEquals(sorted(unnamed(JdbcMetadata.foreignKeys(md, t))),
                        sorted(unnamed(fast.foreignKeys.getOrDefault(t.name(), List.of()))),
                        "chiavi esterne di " + t.name());
            }
            // Le prove su cui il confronto si regge: non sono vuote.
            assertEquals(List.of("b", "a"), fast.primaryKeys.get("comp"));
            assertEquals(4, fast.foreignKeys.get("figlia").size());
            assertEquals(List.of("=[n]", "=[x]", "fk_a=[a]", "fk_b=[b1, b2]"), fast.foreignKeys.get("figlia").stream()
                    .map(k -> k.name() + "=" + k.columns()).sorted().toList());
            assertEquals(List.of("id"), fast.foreignKeys.get("figlia").stream()
                    .filter(f -> f.columns().equals(List.of("x"))).findFirst().orElseThrow().refColumns());
            assertTrue(fast.columns.get("auto").getFirst().autoIncrement());
        }
    }

    /** Il driver somma precisione e scala e dà due miliardi ai tipi senza lunghezza. */
    @Test
    void ilTipoMostratoEQuelloDichiarato() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("tipi.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE t (a INTEGER, b VARCHAR(30), c DECIMAL(10,2), d NUMERIC, e DECIMAL(8), f TEXT, g)");
            SqlitePlugin plugin = new SqlitePlugin();
            MetaNode t = new MetaNode(deer.client.db.MetaKind.TABLE, "t", null, null, null, null, "", false);
            assertEquals(List.of("INTEGER", "VARCHAR(30)", "DECIMAL(10,2)", "NUMERIC", "DECIMAL(8)", "TEXT"),
                    JdbcMetadata.columns(c.getMetaData(), t).stream().limit(6)
                            .map(plugin::driverColumn).map(plugin::shownType).toList());
            for (TableInfo info : List.of(plugin.tableInfo(c, t), plugin.schemaModel(c, null, null).getFirst())) {
                assertEquals("DECIMAL(10,2)", plugin.shownType(info.columns().get(2)));
                assertEquals("DECIMAL(10,2)", deer.client.db.DdlWriter.typeOf(info.columns().get(2)));
            }
        }
    }

    @Test
    void cinquemilaTabelleSiLegginoInPochiSecondi() throws Exception {
        // Il driver una tabella alla volta: circa 15 secondi. Il limite è largo per le macchine lente.
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("cinquemila.db"));
                Statement st = c.createStatement()) {
            c.setAutoCommit(false);
            for (int i = 0; i < 5000; i++) {
                st.addBatch("CREATE TABLE t" + i + " (id INTEGER PRIMARY KEY, codice TEXT NOT NULL, valore REAL"
                        + (i == 0 ? "" : ", precedente_id INTEGER REFERENCES t" + (i - 1) + "(id)") + ")");
            }
            st.executeBatch();
            c.commit();
            // Il tempo di CPU del thread, non l'orologio: su un runner carico l'orologio corre anche
            // quando il test aspetta la CPU, e il test falliva senza che il codice fosse lento. SQLite
            // lavora su questo stesso thread, quindi la sua parte nativa è contata.
            var threads = java.lang.management.ManagementFactory.getThreadMXBean();
            long wallStart = System.nanoTime();
            long start = threads.getCurrentThreadCpuTime();
            List<TableInfo> model = new SqlitePlugin().schemaModel(c, null, null);
            long ms = (threads.getCurrentThreadCpuTime() - start) / 1_000_000;
            long wallMs = (System.nanoTime() - wallStart) / 1_000_000;
            assertEquals(5000, model.size());
            assertEquals("t41", model.stream().filter(t -> t.table().name().equals("t42")).findFirst().orElseThrow()
                    .foreignKeys().getFirst().refTable());
            assertTrue(ms < 5000, "catalogo di 5.000 tabelle in " + ms + " ms di CPU (" + wallMs + " ms di orologio)");
        }
    }

    /** Per sapere le colonne di una vista SQLite la compila: una rotta non deve nascondere le altre. */
    @Test
    void unaVistaRottaRestaSenzaColonneENonFermaLeAltre() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, importo NUMERIC(10,2) NOT NULL)");
            st.execute("CREATE TABLE tolta (id INTEGER)");
            st.execute("CREATE VIEW a_rotta AS SELECT * FROM tolta");
            st.execute("CREATE VIEW fatturato AS SELECT importo, importo * 2 AS doppio FROM ordini");
            st.execute("DROP TABLE tolta");
            List<TableInfo> all = new SqlitePlugin().schemaModelWithViews(c, null, null, names -> { });
            assertEquals(List.of("ordini", "a_rotta", "fatturato"),
                    all.stream().map(t -> t.table().name()).toList());
            assertEquals(List.of(), all.get(1).columns());
            assertEquals(List.of("importo", "doppio"), all.get(2).columns().stream().map(ColumnDef::name).toList());
            assertEquals(java.sql.Types.NUMERIC, all.get(2).columns().getFirst().jdbcType());
            assertEquals(all.subList(0, 1), new SqlitePlugin().schemaModel(c, null, null));
        }
    }

    private static List<ForeignKeyDef> unnamed(List<ForeignKeyDef> keys) {
        return keys.stream().map(k -> new ForeignKeyDef("", k.columns(), k.refSchema(), k.refTable(), k.refColumns(),
                k.onUpdate(), k.onDelete())).toList();
    }

    private static List<String> sorted(List<ForeignKeyDef> keys) {
        return keys.stream().map(Object::toString).sorted().toList();
    }

    private static List<String> names(TableInfo info) {
        return info.columns().stream().map(ColumnDef::name).toList();
    }

    /** Il driver ripete la prima colonna della chiave puntata, e la copia della tabella non accettava righe. */
    @Test
    void unaChiaveCompostaSenzaColonnePuntaATuttaLaChiavePrimaria() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("composta.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE padre (a INTEGER, b INTEGER, PRIMARY KEY (b, a))");
            st.execute("CREATE TABLE figlia (x INTEGER, y INTEGER, FOREIGN KEY (x, y) REFERENCES padre)");
            SqlitePlugin plugin = new SqlitePlugin();
            MetaNode figlia = new MetaNode(deer.client.db.MetaKind.TABLE, "figlia", null, null, null, null, "", false);
            TableInfo bulk = plugin.schemaModel(c, null, null).stream()
                    .filter(t -> t.table().name().equals("figlia")).findFirst().orElseThrow();
            for (TableInfo read : List.of(plugin.tableInfo(c, figlia), bulk)) {
                assertEquals(List.of("x", "y"), read.foreignKeys().getFirst().columns());
                assertEquals(List.of("b", "a"), read.foreignKeys().getFirst().refColumns());
            }
        }
    }

    /** Il progettista legge con la connessione dei metadati, che non ha visto la rinomina, e perdeva l'indice. */
    @Test
    void gliIndiciDiUnaTabellaRinominataDaUnAltraConnessioneCiSono() throws Exception {
        String url = "jdbc:sqlite:" + dir.resolve("rinominata.db");
        try (Connection writer = DriverManager.getConnection(url); Statement st = writer.createStatement();
                Connection reader = DriverManager.getConnection(url)) {
            st.execute("CREATE TABLE sedi2 (id INTEGER PRIMARY KEY, codice TEXT, comune TEXT)");
            st.execute("CREATE UNIQUE INDEX ux_codice ON sedi2 (codice)");
            assertEquals(List.of("ux_codice"), indexes(reader, "sedi2"));
            st.execute("ALTER TABLE sedi2 RENAME TO filiali");
            assertEquals(List.of("ux_codice"), indexes(reader, "filiali"));
            st.execute("CREATE INDEX ix_comune ON filiali (comune)");
            assertEquals(List.of("ix_comune", "ux_codice"), indexes(reader, "filiali"));
        }
    }

    private static List<String> indexes(Connection c, String table) throws Exception {
        MetaNode node = new MetaNode(deer.client.db.MetaKind.TABLE, table, null, null, null, null, "", false);
        return new SqlitePlugin().tableInfo(c, node).indexes().stream().map(i -> i.name()).sorted().toList();
    }

    /** Una sola chiave scritta con altre maiuscole impediva di leggere tutto lo schema. */
    @Test
    void ilRiferimentoTrovaLaTabellaAncheConMaiuscoleDiverse() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("maiuscole.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE Clienti (cod INT, paese TEXT, PRIMARY KEY (cod, paese))");
            st.execute("CREATE TABLE ordini (a INT, b TEXT, FOREIGN KEY (a, b) REFERENCES clienti)");
            for (ForeignKeyDef fk : keys(c, "ordini")) {
                assertEquals("Clienti", fk.refTable());
                assertEquals(List.of("cod", "paese"), fk.refColumns());
            }
        }
    }

    @Test
    void unRiferimentoAUnaTabellaCheNonCENonFermaLaLettura() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("manca.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE senza_chiave (a INT)");
            st.execute("CREATE TABLE ordini (a INT REFERENCES mai_creata, b INT REFERENCES senza_chiave)");
            for (ForeignKeyDef fk : keys(c, "ordini")) {
                assertEquals(List.of(), fk.refColumns());
                assertEquals(1, fk.columns().size());
            }
            String ddl = new SqlitePlugin().createTableSql(new SqlitePlugin().schemaModel(c, null, null).getFirst());
            assertTrue(ddl.contains("REFERENCES \"mai_creata\"") && !ddl.contains("()"), ddl);
        }
    }

    /** Il nome della prima chiave finiva sulla seconda, che non ne aveva. */
    @Test
    void ogniNomeStaSullaSuaChiaveAncheSeAltreNonNeHanno() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("nomi.db"));
                Statement st = c.createStatement()) {
            st.execute("CREATE TABLE sedi (id INTEGER PRIMARY KEY)");
            st.execute("""
                    CREATE TABLE ordini (
                        id INTEGER PRIMARY KEY, -- CONSTRAINT falsa FOREIGN KEY (id) REFERENCES sedi
                        a INT CONSTRAINT in_linea REFERENCES sedi (id),
                        b INT CONSTRAINT obbligatoria NOT NULL REFERENCES sedi (id),
                        c INT, d INT, e INT,
                        nota TEXT DEFAULT 'REFERENCES',
                        CONSTRAINT fk_c FOREIGN KEY (c) REFERENCES sedi (id),
                        FOREIGN KEY (d) REFERENCES sedi (id),
                        CONSTRAINT "fk ""e"" 1" FOREIGN KEY (e) REFERENCES sedi (id)
                    )""");
            st.execute("ALTER TABLE ordini ADD COLUMN f INT REFERENCES sedi (id)");
            assertEquals(List.of("a=in_linea", "b=", "c=fk_c", "d=", "e=fk \"e\" 1", "f="), keys(c, "ordini").stream()
                    .map(k -> k.columns().getFirst() + "=" + k.name()).sorted().toList());
        }
    }

    /** Le chiavi esterne come le danno le due letture: la tabella da sola e lo schema intero. */
    private static List<ForeignKeyDef> keys(Connection c, String table) throws Exception {
        SqlitePlugin plugin = new SqlitePlugin();
        List<ForeignKeyDef> alone = plugin.tableInfo(c, new MetaNode(deer.client.db.MetaKind.TABLE, table, null, null,
                null, null, "", false)).foreignKeys();
        assertEquals(plugin.schemaModel(c, null, null).stream().filter(t -> t.table().name().equals(table)).findFirst()
                .orElseThrow().foreignKeys(), alone);
        assertTrue(!alone.isEmpty());
        return alone;
    }
}
