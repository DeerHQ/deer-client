package deer.client.engine.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.admin.IndexAnalysis;
import deer.client.db.admin.IndexFinding;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DataEditor;
import deer.client.engine.DataSearch;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MigrationScript;
import deer.client.engine.PluginRegistry;
import deer.client.engine.RowChange;
import deer.client.engine.SchemaDiff;
import deer.client.engine.SchemaDiffResult;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * La batteria di prove comune ai plugin dei database su file, su un database
 * vero: struttura delle tabelle, modello dello schema, conteggio, DDL, query
 * dei dati con limite, piano di esecuzione, editor dati, ricerca e script di
 * migrazione. Ogni plugin la estende e dice come aprire una sessione.
 *
 * <p>Lo scenario usa identificatori minuscoli tra virgolette, così è lo
 * stesso in ogni motore: tabelle {@code clienti}, {@code prodotti} (chiave
 * primaria composta), {@code ordini} (due chiavi esterne, una composta), la
 * vista {@code grandi} e l'indice unico {@code clienti_nome}.
 */
public abstract class PluginConformanceTest {

    /** Il profilo del database nella cartella {@code dir}: lo stesso file a ogni chiamata. */
    protected abstract ConnectionProfile profile(Path dir);

    /** Lo schema delle tabelle create, o {@code null} per i database senza schemi. */
    protected String schema() {
        return null;
    }

    /** La libreria dei driver; un plugin con driver scaricato vi mette il jar prima. */
    protected DriverLibrary drivers(Path dir) throws Exception {
        return new DriverLibrary(dir.resolve("drivers"));
    }

    /** Apre una sessione sul database della cartella. */
    protected DatabaseSession open(Path dir) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), drivers(dir)).open(profile(dir), null);
    }

    /**
     * Ciò che un motore può non avere. I database su file li hanno tutti; un
     * motore a colonne o un motore di sole query ne dichiara di meno, e la
     * parte di prova che ne dipende si salta dicendo perché.
     */
    public enum Capability {
        /** Il valore predefinito di una colonna, dichiarato e letto dal catalogo. */
        COLUMN_DEFAULTS,
        /** Chiavi esterne dichiarate e lette dal catalogo. */
        FOREIGN_KEYS,
        /** Chiavi primarie e indici unici letti dal catalogo. */
        KEYS_AND_INDEXES,
        /** {@code UPDATE} e {@code DELETE} di una riga, in una transazione. */
        ROW_CHANGES,
        /** {@code ALTER TABLE} che aggiunge e toglie colonne. */
        ALTER_TABLE,
        /** Il piano con l'esecuzione vera di una modifica, annullata alla fine. */
        EXPLAIN_ANALYZE
    }

    /** Vero se il motore ha la capacità; il predefinito le ha tutte. */
    protected boolean has(Capability capability) {
        return true;
    }

    private void assume(Capability capability) {
        assumeTrue(has(capability), "il motore non ha " + capability);
    }

    /** Il catalogo delle tabelle create, o {@code null} per i motori che non partono dai cataloghi. */
    protected String catalog() {
        return null;
    }

    /**
     * Le istruzioni che creano lo scenario, nell'ordine. Un motore che non
     * accetta questa forma (per esempio perché una tabella vuole un motore di
     * archiviazione) le ridefinisce, con gli stessi nomi e gli stessi dati.
     */
    protected List<String> scenario() {
        return List.of(
                "CREATE TABLE \"clienti\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(50) NOT NULL DEFAULT 'anonimo', "
                        + "\"saldo\" NUMERIC(10,2))",
                "CREATE TABLE \"prodotti\" (\"codice\" VARCHAR(20) NOT NULL, \"variante\" INTEGER NOT NULL, "
                        + "\"prezzo\" REAL, PRIMARY KEY (\"codice\", \"variante\"))",
                "CREATE TABLE \"ordini\" (\"id\" INTEGER PRIMARY KEY, "
                        + "\"cliente_id\" INTEGER NOT NULL REFERENCES \"clienti\" (\"id\"), "
                        + "\"codice\" VARCHAR(20), \"variante\" INTEGER, "
                        + "CONSTRAINT \"ordini_prodotto\" FOREIGN KEY (\"codice\", \"variante\") "
                        + "REFERENCES \"prodotti\" (\"codice\", \"variante\"))",
                "CREATE UNIQUE INDEX \"clienti_nome\" ON \"clienti\" (\"nome\")",
                "CREATE VIEW \"grandi\" AS SELECT * FROM \"clienti\" WHERE \"saldo\" > 100",
                "INSERT INTO \"clienti\" (\"id\", \"nome\", \"saldo\") VALUES (1, 'Ada', 10), (2, 'Bruno', 200), "
                        + "(3, 'Carla', 300)");
    }

    /**
     * Un {@code CREATE TABLE} che la batteria scrive oltre lo scenario, nella
     * forma che il motore accetta; il predefinito non lo cambia.
     */
    protected String adapt(String createTable) {
        return createTable;
    }

    /**
     * Un tipo di oggetto di cui il plugin non sa scrivere il DDL: lo dice con
     * un commento SQL. {@code null} per un motore che quel tipo lo ha davvero,
     * e che di un oggetto che non c'è risponde con il suo errore.
     */
    protected MetaKind kindWithoutDdl() {
        return MetaKind.PACKAGE;
    }

    /**
     * Vero se una prova può creare uno schema suo con {@code CREATE SCHEMA},
     * nella forma di {@link #adapt}. Dove {@link #schema} è {@code null} ma c'è
     * un {@link #catalog}, lo schema creato è un catalogo.
     */
    protected boolean createsSchemas() {
        return schema() != null || catalog() != null;
    }

    /** Apre la sessione dopo aver creato lo scenario. */
    protected DatabaseSession prepared(Path dir) throws Exception {
        DatabaseSession s = open(dir);
        for (String sql : scenario()) {
            s.execute(sql, ExecutionOptions.DEFAULT).join();
        }
        if (!s.isAutoCommit()) {
            s.commit().join();
        }
        return s;
    }

    /** Un nodo dello scenario. */
    protected MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, catalog(), schema(), null, null, "", false);
    }

    /**
     * Ciò che la ricerca ha trovato nel catalogo e nello schema dello scenario: su un server condiviso l'account
     * può vedere oggetti con gli stessi nomi anche altrove, e la ricerca li elenca tutti.
     */
    private List<MetaNode> own(List<MetaNode> found) {
        return found.stream()
                .filter(n -> catalog() == null || catalog().equalsIgnoreCase(n.catalog()))
                .filter(n -> schema() == null || schema().equalsIgnoreCase(n.schema()))
                .toList();
    }

    protected static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join()).rows();
    }

    protected static long count(DatabaseSession s, String sql) {
        return ((Number) rows(s, sql).getFirst().getFirst()).longValue();
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    @Test
    void ilLetteraleStringaDelPluginTornaUgualeAlValore(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            DatabasePlugin plugin = s.plugin();
            List<String> values = List.of("O'Hara", "x\\' OR 1=1 -- ", "C:\\dati\\", "fine\\", "''", "a\\\\b");
            int id = 100;
            for (String value : values) {
                s.execute("INSERT INTO \"clienti\" (\"id\", \"nome\") VALUES (" + id + ", "
                        + plugin.stringLiteral(value) + ")", ExecutionOptions.DEFAULT).join();
                List<List<Object>> back = rows(s, "SELECT \"nome\" FROM \"clienti\" WHERE \"id\" = " + id);
                assertEquals(value, String.valueOf(back.getFirst().getFirst()), "letterale: " + value);
                List<List<Object>> found = rows(s, "SELECT \"id\" FROM \"clienti\" WHERE \"nome\" = "
                        + plugin.stringLiteral(value));
                assertEquals(1, found.size(), "una sola riga per " + value);
                id++;
            }
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
        }
    }

    @Test
    void leInformazioniDiUnaTabellaDiconoColonneChiaviEIndici(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            TableInfo clienti = s.metadata().tableInfo(node(MetaKind.TABLE, "clienti")).join();
            assertEquals(List.of("id", "nome", "saldo"), clienti.columns().stream().map(ColumnDef::name).toList());
            if (has(Capability.KEYS_AND_INDEXES)) {
                assertEquals(List.of("id"), clienti.primaryKey());
            }
            ColumnDef nome = clienti.column("nome").orElseThrow();
            assertFalse(nome.nullable());
            if (has(Capability.COLUMN_DEFAULTS)) {
                assertTrue(nome.defaultValue() != null && nome.defaultValue().contains("anonimo"),
                        nome.defaultValue());
            }
            assertEquals(2, nome.ordinal());
            if (has(Capability.KEYS_AND_INDEXES)) {
                assertTrue(clienti.indexes().stream().anyMatch(i -> i.name().equals("clienti_nome") && i.unique()
                        && i.columns().equals(List.of("nome"))), clienti.indexes().toString());
                TableInfo prodotti = s.metadata().tableInfo(node(MetaKind.TABLE, "prodotti")).join();
                assertEquals(List.of("codice", "variante"), prodotti.primaryKey());
            }

            assume(Capability.FOREIGN_KEYS);
            TableInfo ordini = s.metadata().tableInfo(node(MetaKind.TABLE, "ordini")).join();
            assertEquals(2, ordini.foreignKeys().size(), ordini.foreignKeys().toString());
            ForeignKeyDef composta = ordini.foreignKeys().stream().filter(f -> f.refTable().equals("prodotti"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("codice", "variante"), composta.columns());
            assertEquals(List.of("codice", "variante"), composta.refColumns());
            ForeignKeyDef cliente = ordini.foreignKeys().stream().filter(f -> f.refTable().equals("clienti"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("cliente_id"), cliente.columns());
        }
    }

    @Test
    void ilModelloDelloSchemaHaTutteLeTabelleSenzaIndici(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            List<TableInfo> model = s.metadata().schemaModel(catalog(), schema()).join();
            assertEquals(List.of("clienti", "ordini", "prodotti"),
                    model.stream().map(t -> t.table().name()).sorted().toList());
            TableInfo ordini = model.stream().filter(t -> t.table().name().equals("ordini")).findFirst().orElseThrow();
            if (has(Capability.FOREIGN_KEYS)) {
                assertEquals(2, ordini.foreignKeys().size());
            }
            assertEquals(4, ordini.columns().size());
            assertTrue(model.stream().allMatch(t -> t.indexes().isEmpty()));
        }
    }

    /** Una tabella con il nome scritto dal plugin, come la scriverebbe chi la crea. */
    private void createNamed(DatabaseSession s, MetaNode table, String columns, String values) throws Exception {
        String name = s.plugin().qualified(table);
        s.execute(adapt("CREATE TABLE " + name + " (" + columns + ")"), ExecutionOptions.DEFAULT).join();
        s.execute("INSERT INTO " + name + " VALUES (" + values + ")", ExecutionOptions.DEFAULT).join();
        if (!s.isAutoCommit()) {
            s.commit().join();
        }
    }

    private static List<String> columnNames(TableInfo info) {
        return info.columns().stream().map(ColumnDef::name).toList();
    }

    /** Le colonne di una tabella lette da ogni parte: navigator, proprietà e modello dello schema. */
    private void assertColumns(DatabaseSession s, MetaNode table, List<String> expected) throws Exception {
        var md = s.metadata();
        assertEquals(expected, md.columns(table).join().stream().map(MetaNode::name).toList(),
                "navigator: " + table.name());
        TableInfo info = md.tableInfo(table).join();
        assertEquals(expected, columnNames(info), "proprietà: " + table.name());
        List<TableInfo> model = md.schemaModel(table.catalog(), table.schema()).join().stream()
                .filter(t -> t.table().name().equals(table.name())).toList();
        assertEquals(1, model.size(), "una volta sola nel modello: " + table.name());
        assertEquals(expected, columnNames(model.getFirst()), "modello: " + table.name());
        if (has(Capability.KEYS_AND_INDEXES)) {
            assertEquals(List.of("id"), info.primaryKey(), "chiave di " + table.name());
            assertEquals(List.of("id"), model.getFirst().primaryKey(), "chiave nel modello di " + table.name());
        }
    }

    /**
     * Il nome di una tabella vale alla lettera: le colonne di
     * {@code lista_a} non comprendono quelle di {@code lista1a}, che è uguale
     * se {@code _} vale qualunque carattere. Lo stesso per {@code %}, per il
     * carattere che i driver usano per togliere il significato ai jolly e per
     * le parentesi quadre, che altrove sono un insieme di caratteri.
     */
    @Test
    void ilNomeDiUnaTabellaValeAllaLettera(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            createNamed(s, node(MetaKind.TABLE, "lista_a"), "\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(50)",
                    "1, 'Roma'");
            createNamed(s, node(MetaKind.TABLE, "lista1a"), "\"id\" INTEGER PRIMARY KEY, \"titolo\" VARCHAR(50)",
                    "1, 'Roma'");
            createNamed(s, node(MetaKind.TABLE, "lista%a"), "\"id\" INTEGER PRIMARY KEY, \"percento\" VARCHAR(50)",
                    "1, 'Roma'");
            createNamed(s, node(MetaKind.TABLE, "lista[1]a"), "\"id\" INTEGER PRIMARY KEY, \"quadre\" VARCHAR(50)",
                    "1, 'Roma'");
            if (acceptsBackslashInNames()) {
                createNamed(s, node(MetaKind.TABLE, "lista\\_a"), "\"id\" INTEGER PRIMARY KEY, \"barra\" VARCHAR(50)",
                        "1, 'Roma'");
                assertColumns(s, node(MetaKind.TABLE, "lista\\_a"), List.of("id", "barra"));
            }
            assertColumns(s, node(MetaKind.TABLE, "lista_a"), List.of("id", "nome"));
            assertColumns(s, node(MetaKind.TABLE, "lista1a"), List.of("id", "titolo"));
            assertColumns(s, node(MetaKind.TABLE, "lista%a"), List.of("id", "percento"));
            assertColumns(s, node(MetaKind.TABLE, "lista[1]a"), List.of("id", "quadre"));
        }
    }

    /** Falso dove una tabella non può avere {@code \} nel nome. */
    protected boolean acceptsBackslashInNames() {
        return true;
    }

    /**
     * Anche il nome di uno schema vale alla lettera: {@code zona_a} non
     * mostra le tabelle di {@code zona1a}, né due volte la tabella che hanno
     * tutti e due, e la ricerca nei dati non cerca dove la tabella non c'è.
     */
    @Test
    void ilNomeDiUnoSchemaValeAllaLettera(@TempDir Path dir) throws Exception {
        assumeTrue(createsSchemas(), "qui una prova non può creare uno schema");
        try (var s = prepared(dir)) {
            for (String name : List.of("zona_a", "zona1a")) {
                s.execute(adapt("CREATE SCHEMA " + s.plugin().quoteIdentifier(name)), ExecutionOptions.DEFAULT).join();
            }
            createNamed(s, in("zona_a", "contatti"), "\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(50)", "1, 'Roma'");
            createNamed(s, in("zona1a", "contatti"), "\"id\" INTEGER PRIMARY KEY, \"telefono\" VARCHAR(50)",
                    "1, 'Roma'");
            createNamed(s, in("zona1a", "privati"), "\"id\" INTEGER PRIMARY KEY, \"segreto\" VARCHAR(50)", "1, 'Roma'");

            assertColumns(s, in("zona_a", "contatti"), List.of("id", "nome"));
            assertColumns(s, in("zona1a", "contatti"), List.of("id", "telefono"));
            assertEquals(List.of("contatti"), tableNames(s, "zona_a"));
            assertEquals(List.of("contatti", "privati"), tableNames(s, "zona1a"));

            MetaNode place = in("zona_a", "");
            List<DataSearch.Hit> hits = new DataSearch(s)
                    .run(place.catalog(), place.schema(), "Roma", 10, h -> { }).join();
            assertEquals(List.of("contatti"), hits.stream().map(h -> h.table().name()).toList(), hits.toString());
            assertEquals("", hits.getFirst().error());
            assertEquals(1, hits.getFirst().rows());
        }
    }

    /** Una tabella in uno schema creato dalla prova: dove non ci sono schemi, in un catalogo. */
    private MetaNode in(String schema, String table) {
        return schema() == null ? new MetaNode(MetaKind.TABLE, table, schema, null, null, null, "", false)
                : new MetaNode(MetaKind.TABLE, table, catalog(), schema, null, null, "", false);
    }

    /** I nomi delle tabelle di uno schema nella cartella del navigator, uguali a quelli del modello. */
    private List<String> tableNames(DatabaseSession s, String schema) throws Exception {
        MetaNode place = in(schema, "");
        List<String> shown = s.metadata().children(new MetaNode(MetaKind.FOLDER, "", place.catalog(), place.schema(),
                null, MetaKind.TABLE, "", false)).join().stream().map(MetaNode::name).sorted().toList();
        assertEquals(shown, s.metadata().schemaModel(place.catalog(), place.schema()).join().stream()
                .map(t -> t.table().name()).sorted().toList(), "modello di " + schema);
        return shown;
    }

    /**
     * Gli indici di {@code "indici"} che oltre alle colonne hanno altro: ordine, espressioni, colonne incluse,
     * tipi. Ognuno ha un nome diverso; un motore aggiunge quelli che sono solo suoi.
     */
    protected List<String> richIndexes() {
        return List.of("CREATE INDEX \"discendente\" ON \"indici\" (\"zona\" DESC, \"nota\")");
    }

    /**
     * Due indici unici su {@code zona}, {@code attivi} e {@code inattivi}, il primo per le righe con
     * {@code attivo} uguale a 1 e il secondo per le altre; vuota se il motore non ha indici con una condizione.
     */
    protected List<String> partialIndexes() {
        return List.of();
    }

    /** Falso dove il motore rifiuta due indici con le stesse colonne. */
    protected boolean allowsEqualIndexes() {
        return true;
    }

    private static final String INDEX_COLUMNS = "\"id\" INTEGER PRIMARY KEY, \"zona\" VARCHAR(50), "
            + "\"attivo\" INTEGER, \"nota\" VARCHAR(50)";

    /** Un indice letto e riscritto su un'altra tabella è lo stesso indice. */
    @Test
    void unIndiceSiRileggeConTuttoCioCheHa(@TempDir Path dir) throws Exception {
        assume(Capability.KEYS_AND_INDEXES);
        try (var s = prepared(dir)) {
            run(s, adapt("CREATE TABLE \"indici\" (" + INDEX_COLUMNS + ")"));
            run(s, adapt("CREATE TABLE \"indici_bis\" (" + INDEX_COLUMNS + ")"));
            run(s, "CREATE INDEX \"semplice\" ON \"indici\" (\"zona\", \"attivo\")");
            for (String sql : richIndexes()) {
                run(s, sql);
            }
            for (String sql : partialIndexes()) {
                run(s, sql);
            }
            Map<String, IndexDef> read = indexes(s, "indici");
            assertEquals(new IndexDetail(s.plugin().id(), "", "", ""), read.get("semplice").detail());
            assertEquals(List.of("zona", "attivo"), read.get("semplice").columns());
            assertEquals(1 + richIndexes().size() + partialIndexes().size(), read.size(), read.toString());
            for (IndexDef i : read.values()) {
                assertTrue(i.detail() != null, i.name() + " non è stato letto fino in fondo");
                assertEquals(i.name().equals("semplice"), i.detail().plain(), i.toString());
                IndexDef copy = new IndexDef(i.name() + "_bis", i.unique(), i.columns(), i.detail(),
                        i.constraint(), i.primaryKeyStatus());
                String sql = s.plugin().createIndexSql(node(MetaKind.TABLE, "indici_bis"), copy);
                if (i.detail().dialect().isEmpty()) {
                    assertTrue(sql.startsWith("-- "), sql);
                    continue;
                }
                run(s, sql.strip().replaceAll(";$", ""));
                assertEquals(copy, indexes(s, "indici_bis").get(copy.name()), sql);
            }
        }
    }

    /** Due indici unici con condizioni opposte impongono cose diverse: nessuno dei due si toglie. */
    @Test
    void soloDueIndiciUgualiDavveroSonoDoppi(@TempDir Path dir) throws Exception {
        assume(Capability.KEYS_AND_INDEXES);
        try (var s = prepared(dir)) {
            run(s, adapt("CREATE TABLE \"indici\" (" + INDEX_COLUMNS + ")"));
            for (String sql : partialIndexes()) {
                run(s, sql);
            }
            if (!partialIndexes().isEmpty()) {
                run(s, "INSERT INTO \"indici\" VALUES (1, 'Roma', 1, 'a')");
                run(s, "INSERT INTO \"indici\" VALUES (2, 'Roma', 0, 'b')");
                assertThrows(CompletionException.class, () -> run(s,
                        "INSERT INTO \"indici\" VALUES (3, 'Roma', 0, 'c')"));
                run(s, "DELETE FROM \"indici\"");
            }
            for (String sql : richIndexes()) {
                run(s, sql);
            }
            assertEquals(List.of(), redundant(s), "indici diversi proposti come doppi");
            if (allowsEqualIndexes()) {
                run(s, "CREATE INDEX \"uguale_1\" ON \"indici\" (\"nota\", \"attivo\")");
                run(s, "CREATE INDEX \"uguale_2\" ON \"indici\" (\"nota\", \"attivo\")");
                assertEquals(List.of("uguale_2"), redundant(s));
            }
        }
    }

    /** Un vincolo e un indice sulle stesse colonne: si propone di togliere solo ciò che il motore toglie. */
    @Test
    void lIndiceDiUnVincoloNonSiProponeDiToglierlo(@TempDir Path dir) throws Exception {
        assume(Capability.KEYS_AND_INDEXES);
        assumeTrue(allowsEqualIndexes(), "Il motore non accetta due indici sulle stesse colonne");
        try (var s = prepared(dir)) {
            // I nomi dei doppioni vengono prima, in ordine alfabetico, di quelli che il motore dà ai vincoli.
            run(s, adapt("CREATE TABLE \"vincoli\" (\"codice\" VARCHAR(20) NOT NULL PRIMARY KEY, "
                    + "\"sigla\" VARCHAR(20) NOT NULL UNIQUE)"));
            run(s, "CREATE UNIQUE INDEX \"a_codice\" ON \"vincoli\" (\"codice\")");
            run(s, "CREATE UNIQUE INDEX \"a_sigla\" ON \"vincoli\" (\"sigla\")");
            for (IndexFinding f : redundantOf(s, "vincoli")) {
                run(s, f.script().strip().replaceAll(";$", ""));
            }
            assertEquals(List.of(), redundantOf(s, "vincoli"));
            for (String row : List.of("'1', 'b'", "'2', 'a'")) {
                run(s, "INSERT INTO \"vincoli\" VALUES ('1', 'a')");
                assertThrows(CompletionException.class, () -> run(s, "INSERT INTO \"vincoli\" VALUES (" + row + ")"));
                run(s, "DELETE FROM \"vincoli\"");
            }
        }
    }

    private List<String> redundant(DatabaseSession s) throws Exception {
        return redundantOf(s, "indici").stream().map(IndexFinding::index).toList();
    }

    private List<IndexFinding> redundantOf(DatabaseSession s, String table) throws Exception {
        return IndexAnalysis.redundant(s.plugin(), s.metadata().tableInfo(node(MetaKind.TABLE, table)).join());
    }

    /** Gli indici della tabella, senza quello della chiave primaria. */
    private Map<String, IndexDef> indexes(DatabaseSession s, String table) throws Exception {
        Map<String, IndexDef> out = new java.util.TreeMap<>();
        s.metadata().tableInfo(node(MetaKind.TABLE, table)).join().indexes().stream()
                .filter(i -> !i.columns().equals(List.of("id"))).forEach(i -> out.put(i.name(), i));
        return out;
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    /** Chi completa e controlla l'SQL vede anche le viste, e i nomi prima di colonne e chiavi. */
    @Test
    void ilModelloConLeVisteHaDopoLeTabelleLeVisteConLeColonne(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            List<MetaNode> names = new java.util.concurrent.CopyOnWriteArrayList<>();
            List<TableInfo> all = s.metadata().schemaModelWithViews(catalog(), schema(), names::addAll).join();
            assertEquals(all.stream().map(TableInfo::table).toList(), names);
            List<TableInfo> tables = s.metadata().schemaModel(catalog(), schema()).join();
            assertEquals(tables, all.subList(0, tables.size()));
            List<TableInfo> views = all.subList(tables.size(), all.size());
            assertEquals(List.of("grandi"), views.stream().map(t -> t.table().name()).toList());
            assertEquals(MetaKind.VIEW, views.getFirst().table().kind());
            assertEquals(List.of("id", "nome", "saldo"), views.getFirst().columns().stream().map(c -> c.name())
                    .toList());
            assertTrue(views.getFirst().primaryKey().isEmpty() && views.getFirst().foreignKeys().isEmpty());
        }
    }

    @Test
    void ilConteggioContaLeRighe(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            assertEquals(3L, s.metadata().rowCount(node(MetaKind.TABLE, "clienti")).join());
            assertEquals(0L, s.metadata().rowCount(node(MetaKind.TABLE, "ordini")).join());
        }
    }

    @Test
    void ilDdlDiTabelleEVisteVieneDalDatabase(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            String clienti = s.metadata().ddl(node(MetaKind.TABLE, "clienti")).join();
            assertTrue(clienti.toUpperCase(Locale.ROOT).contains("CREATE"), clienti);
            assertTrue(clienti.contains("TABLE"), clienti);
            assertTrue(clienti.contains("clienti"), clienti);
            assertTrue(clienti.contains("nome"), clienti);
            String grandi = s.metadata().ddl(node(MetaKind.VIEW, "grandi")).join();
            assertTrue(grandi.contains("VIEW") && grandi.contains("grandi"), grandi);
            MetaKind missing = kindWithoutDdl();
            if (missing != null) {
                String nessuna = s.metadata().ddl(new MetaNode(missing, "nessuno", catalog(), schema(), null, null,
                        "", true)).join();
                assertTrue(nessuna.startsWith("-- "), nessuna);
            }
        }
    }

    @Test
    void laQueryDeiDatiHaFiltroOrdinamentoELimiteEseguibili(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            DatabasePlugin plugin = s.plugin();
            MetaNode clienti = node(MetaKind.TABLE, "clienti");
            String sql = plugin.dataQuery(clienti, "\"saldo\" > 100 -- ricchi", "\"nome\" DESC", 1);
            List<List<Object>> found = rows(s, sql);
            assertEquals(1, found.size(), "il commento dell'utente non spegne il limite: " + sql);
            assertEquals("Carla", found.getFirst().get(1));
            assertEquals(3, rows(s, plugin.previewQuery(clienti, 10)).size());
            assertEquals(2L, count(s, plugin.countQuery(clienti, "\"saldo\" > 100")));
        }
    }

    @Test
    void ilPianoDiEsecuzioneRestituisceRigheESenzaLasciareModifiche(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            ExecutionResult.Rows plan = s.explain("SELECT * FROM \"clienti\" WHERE \"id\" = 1;", false,
                    ExecutionOptions.DEFAULT).join();
            assertFalse(plan.rows().isEmpty());
            assume(Capability.EXPLAIN_ANALYZE);
            s.explain("DELETE FROM \"clienti\" WHERE \"id\" = 1", true, ExecutionOptions.DEFAULT).join();
            assertEquals(3L, count(s, "SELECT COUNT(*) FROM \"clienti\""), "ANALYZE non lascia modifiche");
        }
    }

    @Test
    void leModificheDellEditorDatiSiApplicanoInUnaTransazione(@TempDir Path dir) throws Exception {
        assume(Capability.ROW_CHANGES);
        try (var s = prepared(dir)) {
            TableInfo info = s.metadata().tableInfo(node(MetaKind.TABLE, "clienti")).join();
            DataEditor editor = new DataEditor(s.plugin(), info);
            var statements = editor.statements(List.of(
                    new RowChange.Update(Map.of("id", 1), Map.of("saldo", "15.5")),
                    new RowChange.Delete(Map.of("id", 2)),
                    new RowChange.Insert(Map.of("id", "4", "nome", "Dario", "saldo", "30.25"))));
            assertEquals(3, s.apply(statements, ExecutionOptions.DEFAULT).join());
            assertEquals(List.of(1, 3, 4), rows(s, "SELECT \"id\" FROM \"clienti\" ORDER BY \"id\"").stream()
                    .map(r -> ((Number) r.getFirst()).intValue()).toList());
            assertEquals(1L, count(s, "SELECT COUNT(*) FROM \"clienti\" WHERE \"saldo\" = 15.5"));
        }
    }

    @Test
    void laRicercaTrovaTabelleVisteEColonneSenzaMaiuscole(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            var md = s.metadata();
            List<MetaNode> cli = own(md.search("CLI", Set.of(), 0).join());
            assertTrue(cli.stream().anyMatch(n -> n.kind() == MetaKind.TABLE && n.name().equals("clienti")), cli
                    .toString());
            MetaNode colonna = cli.stream().filter(n -> n.kind() == MetaKind.COLUMN && n.name().equals("cliente_id"))
                    .findFirst().orElseThrow(() -> new AssertionError(cli.toString()));
            assertEquals("ordini", colonna.table());

            List<MetaNode> ids = own(md.search("*_ID", Set.of(MetaKind.COLUMN), 0).join());
            assertEquals(List.of("cliente_id"), ids.stream().map(MetaNode::name).toList());

            List<MetaNode> viste = own(md.search("gran?i", Set.of(MetaKind.VIEW, MetaKind.TABLE), 0)
                    .join());
            assertEquals(List.of("grandi"), viste.stream().map(MetaNode::name).toList());
            assertEquals(MetaKind.VIEW, viste.getFirst().kind());

            assertEquals(1, md.search("i", Set.of(), 1).join().size());
            assertTrue(md.search("nessun_oggetto_così", Set.of(), 0).join().isEmpty());
        }
    }

    @Test
    void loScriptDiMigrazionePortaLaDestinazioneComeLOrigine(@TempDir Path dir) throws Exception {
        assume(Capability.ALTER_TABLE);
        try (var s = prepared(dir)) {
            for (String sql : List.of(
                    "CREATE TABLE \"note\" (\"id\" INTEGER NOT NULL, \"vecchia\" INTEGER)",
                    "CREATE TABLE \"scarti\" (\"id\" INTEGER)")) {
                s.execute(adapt(sql), ExecutionOptions.DEFAULT).join();
            }
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
            List<TableInfo> target = new ArrayList<>();
            for (String t : List.of("clienti", "note", "scarti")) {
                target.add(s.metadata().tableInfo(node(MetaKind.TABLE, t)).join());
            }
            // L'origine: «note» ha una colonna in più e una in meno, «etichette» è nuova, «scarti» non c'è.
            TableInfo note = target.get(1);
            List<ColumnDef> noteColumns = new ArrayList<>();
            noteColumns.add(note.column("id").orElseThrow());
            noteColumns.add(new ColumnDef("testo", "VARCHAR", Types.VARCHAR, 100, 0, true, null, false, "", 2));
            TableInfo noteSource = new TableInfo(note.table(), noteColumns, List.of(), List.of(), List.of(), "");
            TableInfo etichette = new TableInfo(new MetaNode(MetaKind.TABLE, "etichette", catalog(), schema(), null, null,
                    "", false), List.of(
                            new ColumnDef("id", "INTEGER", Types.INTEGER, 0, 0, false, null, false, "", 1),
                            new ColumnDef("nome", "VARCHAR", Types.VARCHAR, 30, 0, true, null, false, "", 2)),
                    List.of("id"), List.of(), List.of(), "");
            List<TableInfo> source = List.of(target.getFirst(), noteSource, etichette);

            SchemaDiffResult diff = SchemaDiff.compare(source, target);
            assertEquals(List.of("etichette"), diff.added().stream().map(t -> t.table().name()).toList());
            assertEquals(List.of("scarti"), diff.removed().stream().map(t -> t.table().name()).toList());
            assertEquals(1, diff.changed().size(), diff.changed().toString());

            String script = MigrationScript.generate(diff, s.plugin());
            for (String statement : statements(script)) {
                try {
                    s.execute(statement, ExecutionOptions.DEFAULT.confirm()).join();
                } catch (java.util.concurrent.CompletionException e) {
                    throw new AssertionError("istruzione dello script rifiutata: " + statement + "\n"
                            + e.getCause().getMessage(), e);
                }
            }
            if (!s.isAutoCommit()) {
                s.commit().join();
            }

            List<TableInfo> after = new ArrayList<>();
            for (String t : List.of("clienti", "note", "etichette")) {
                after.add(s.metadata().tableInfo(node(MetaKind.TABLE, t)).join());
            }
            SchemaDiffResult again = SchemaDiff.compare(source, after);
            assertTrue(again.added().isEmpty() && again.removed().isEmpty(), script);
            TableInfo noteAfter = after.get(1);
            assertEquals(List.of("id", "testo"), noteAfter.columns().stream().map(c -> lower(c.name())).toList(),
                    script);
            if (has(Capability.KEYS_AND_INDEXES)) {
                assertEquals(List.of("id"), after.get(2).primaryKey().stream().map(PluginConformanceTest::lower)
                        .toList());
            }
            assertTrue(own(s.metadata().search("scarti", Set.of(MetaKind.TABLE), 0).join()).isEmpty(), script);
        }
    }

    private static double num(Object v) {
        return v instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(v));
    }

    @Test
    void lAnalisiSulServerAggregaProfilaEFaLIstogrammaDellaQuery(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            s.execute("INSERT INTO \"clienti\" (\"id\", \"nome\", \"saldo\") VALUES (4, 'Dario', NULL), "
                    + "(5, 'Elsa', 200)", ExecutionOptions.DEFAULT).join();
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
            DatabasePlugin p = s.plugin();
            String q = "SELECT \"nome\", \"saldo\", \"id\" FROM \"clienti\" ORDER BY \"id\";";
            List<Object> totals = rows(s, p.aggregateQuery(q, List.of(), List.of(
                    new deer.client.db.AggregateColumn(deer.client.db.Aggregation.SUM, "saldo", "somma"),
                    new deer.client.db.AggregateColumn(deer.client.db.Aggregation.COUNT, "saldo", "quanti"),
                    new deer.client.db.AggregateColumn(deer.client.db.Aggregation.AVG, "saldo", "media"),
                    new deer.client.db.AggregateColumn(deer.client.db.Aggregation.MIN, "saldo", "minimo"),
                    new deer.client.db.AggregateColumn(deer.client.db.Aggregation.MAX, "saldo", "massimo"))))
                    .getFirst();
            assertEquals(710.0, num(totals.get(0)), 1e-9);
            assertEquals(4.0, num(totals.get(1)), 1e-9);
            assertEquals(177.5, num(totals.get(2)), 1e-9);
            assertEquals(10.0, num(totals.get(3)), 1e-9);
            assertEquals(300.0, num(totals.get(4)), 1e-9);

            List<List<Object>> grouped = rows(s, p.analysisLimit(p.aggregateQuery(q, List.of("saldo"), List.of(
                    new deer.client.db.AggregateColumn(deer.client.db.Aggregation.COUNT, "id", "quanti"))), 10));
            assertEquals(4, grouped.size(), String.valueOf(grouped));
            // Dove vada il NULL nell'ordine dipende dal motore: si cercano le righe.
            assertTrue(grouped.stream().anyMatch(r -> r.get(0) == null && num(r.get(1)) == 1.0), String.valueOf(grouped));
            assertTrue(grouped.stream().anyMatch(r -> r.get(0) != null && num(r.get(0)) == 200.0
                    && num(r.get(1)) == 2.0), String.valueOf(grouped));

            List<Object> profile = rows(s, p.columnProfileQuery(q, "saldo", true)).getFirst();
            assertEquals(List.of(5.0, 4.0, 3.0, 10.0, 300.0, 177.5),
                    profile.stream().map(PluginConformanceTest::num).toList());

            List<List<Object>> top = rows(s, p.topValuesQuery(q, "saldo", 1));
            assertEquals(1, top.size());
            assertEquals(200.0, num(top.getFirst().get(0)), 1e-9);
            assertEquals(2.0, num(top.getFirst().get(1)), 1e-9);

            List<List<Object>> histogram = rows(s, p.histogramQuery(q, "saldo", 10, 100));
            assertEquals(List.of(List.of(0.0, 1.0), List.of(1.0, 2.0), List.of(2.0, 1.0)),
                    histogram.stream().map(r -> List.of(num(r.get(0)), num(r.get(1)))).toList());

            List<List<Object>> same = rows(s, p.spatialWktQuery(q, List.of("nome", "saldo", "id"), Set.of()));
            assertEquals(5, same.size());
        }
    }

    /** Due colonne con lo stesso nome: il profilo segue la posizione, non il nome. */
    @Test
    void ilProfiloSulServerDistingueDueColonneConLoStessoNome(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            s.execute("INSERT INTO \"clienti\" (\"id\", \"nome\", \"saldo\") VALUES (4, 'Dario', NULL), "
                    + "(5, 'Elsa', 200)", ExecutionOptions.DEFAULT).join();
            if (!s.isAutoCommit()) {
                s.commit().join();
            }
            DatabasePlugin p = s.plugin();
            // Una JOIN che legge due volte «id»: la seconda vale sempre 5.
            String q = "SELECT a.\"id\", b.\"id\" FROM \"clienti\" a JOIN \"clienti\" b ON b.\"id\" >= a.\"id\" "
                    + "AND b.\"saldo\" = 200 AND b.\"id\" = 5 ORDER BY a.\"id\";";
            String renamed = p.renamedColumnsQuery(q, List.of("id", "id_2"));
            assertEquals(List.of(5.0, 5.0, 5.0, 1.0, 5.0, 3.0), rows(s, p.columnProfileQuery(renamed, "id", true))
                    .getFirst().stream().map(PluginConformanceTest::num).toList());
            assertEquals(List.of(5.0, 5.0, 1.0, 5.0, 5.0, 5.0), rows(s, p.columnProfileQuery(renamed, "id_2", true))
                    .getFirst().stream().map(PluginConformanceTest::num).toList());
            assertEquals(List.of(List.of(5.0, 5.0)), rows(s, p.topValuesQuery(renamed, "id_2", 10)).stream()
                    .map(r -> List.of(num(r.get(0)), num(r.get(1)))).toList());
            assertEquals(List.of(List.of(0.0, 5.0)), rows(s, p.histogramQuery(renamed, "id_2", 5, 1)).stream()
                    .map(r -> List.of(num(r.get(0)), num(r.get(1)))).toList());
        }
    }

    @Test
    void ilRisultatoDiceDaQualeTabellaVieneLaColonna(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir)) {
            var result = (ExecutionResult.Rows) s.execute("SELECT \"nome\" FROM \"clienti\"",
                    ExecutionOptions.DEFAULT).join();
            String source = result.columns().getFirst().sourceTable();
            // Non tutti i driver lo dicono; chi lo dice deve dire la tabella giusta.
            assertTrue(source.isEmpty() || lower(source).endsWith("clienti"), source);
        }
    }

    /** Le istruzioni di uno script, senza le righe di commento. */
    protected static List<String> statements(String script) {
        StringBuilder sb = new StringBuilder();
        for (String line : script.lines().toList()) {
            if (!line.strip().startsWith("--")) {
                sb.append(line).append('\n');
            }
        }
        List<String> out = new ArrayList<>();
        for (String part : sb.toString().split(";\\s*\\n")) {
            String p = part.strip();
            if (p.endsWith(";")) {
                p = p.substring(0, p.length() - 1).strip();
            }
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }
}
