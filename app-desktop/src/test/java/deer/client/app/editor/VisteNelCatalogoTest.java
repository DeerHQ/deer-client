package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.keys.VirtualKey;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import deer.client.engine.PluginRegistry;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.Completion;
import deer.client.sqltools.SqlCompleter;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.check.SemanticChecker;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le viste nel completamento e nel controllo dell'SQL, su un SQLite vero. */
class VisteNelCatalogoTest {

    /** Il catalogo di una sessione; ciò che andrebbe sul thread JavaFX passa dalla coda. */
    private static final class Fixture implements CatalogCache.Host, CatalogCache.Reader, AutoCloseable {
        final MetadataCache shared = new MetadataCache();
        final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
        final DatabaseSession session;
        final MetadataService metadata;
        final CatalogCache catalog;

        Fixture(DatabaseSession session) throws DatabaseException {
            this.session = session;
            this.metadata = session.metadata();
            this.catalog = new CatalogCache(session.profile(), session.plugin(), this, () -> { }, () -> { });
        }

        @Override
        public void close() {
            session.close();
        }

        @Override
        public MetadataCache cache() {
            return shared;
        }

        @Override
        public Optional<CatalogCache.Reader> reader() {
            return Optional.of(this);
        }

        @Override
        public List<VirtualKey> virtualKeys() {
            return List.of();
        }

        @Override
        public void ui(Runnable r) {
            ui.add(r);
        }

        @Override
        public CompletableFuture<List<MetaNode>> roots(MetadataCache cache) {
            return cache.roots(metadata);
        }

        @Override
        public CompletableFuture<List<TableInfo>> model(MetadataCache cache, String catalogName, String schema,
                Consumer<List<MetaNode>> onTables) {
            return cache.schemaModelWithViews(metadata, catalogName, schema, onTables);
        }

        void load() throws InterruptedException {
            catalog.prime();
            while (catalog.pending() || catalog.loadedTables(null).isEmpty()) {
                Runnable next = ui.poll(10, TimeUnit.SECONDS);
                assertTrue(next != null, "il catalogo non arriva");
                next.run();
            }
        }

        /** Le proposte al posto di {@code |}. */
        List<Completion> complete(String sql) {
            int caret = sql.indexOf('|');
            return new SqlCompleter().complete(sql.replace("|", ""), caret, SqlFlavor.SQLITE, catalog);
        }

        List<String> problems(String sql) {
            return new SemanticChecker(catalog, n -> false)
                    .check(sql, SqlAnalyzer.forFlavor(SqlFlavor.SQLITE).facts(sql)).stream()
                    .map(d -> String.valueOf(d.args().getFirst())).toList();
        }
    }

    private static Fixture open(Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        DatabaseSession s = factory.open(new ConnectionProfile("t", "prova", "sqlite", "", 0,
                dir.resolve("viste.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false,
                ConnectionOptions.DEFAULTS), null);
        for (String sql : List.of("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente TEXT, importo REAL)",
                // SQLite non controlla che la tabella ci sia.
                "CREATE VIEW rotta AS SELECT * FROM tolta",
                "CREATE VIEW fatturato AS SELECT cliente, sum(importo) AS totale FROM ordini GROUP BY cliente")) {
            s.execute(sql, ExecutionOptions.DEFAULT).get(30, TimeUnit.SECONDS);
        }
        return new Fixture(s);
    }

    @Test
    void unaVistaSiCompletaConLeSueColonneENonSiSegnala(@TempDir Path dir) throws Exception {
        try (Fixture f = open(dir)) {
            f.load();
            Completion view = f.complete("SELECT * FROM fatt|").stream().filter(c -> c.label().equals("fatturato"))
                    .findFirst().orElseThrow();
            assertEquals(Completion.Kind.VIEW, view.kind());
            assertTrue(f.complete("SELECT f.| FROM fatturato f").stream().map(Completion::label).toList()
                    .containsAll(List.of("cliente", "totale")));
            assertEquals(List.of(), f.problems("SELECT f.cliente, f.totale FROM fatturato f"));
            assertEquals(List.of("inesistente"), f.problems("SELECT f.inesistente FROM fatturato f"));
            assertEquals(List.of("fatturati"), f.problems("SELECT * FROM fatturati"));
            assertEquals(MetaKind.VIEW, f.catalog.find(null, "FATTURATO").flatMap(f.catalog::node).orElseThrow()
                    .kind());
        }
    }

    /** Di una vista che legge una tabella tolta non si sanno le colonne: non sono sbagliate quelle scritte. */
    @Test
    void leColonneDiUnaVistaRottaNonSiSegnalano(@TempDir Path dir) throws Exception {
        try (Fixture f = open(dir)) {
            f.load();
            assertEquals(List.of(), f.problems("SELECT r.id FROM rotta r"));
        }
    }

    /** Chi vuole solo le tabelle, come il confronto e la ricerca, usa la stessa lettura e non vede le viste. */
    @Test
    void chiChiedeLeTabelleNonVedeLeViste(@TempDir Path dir) throws Exception {
        try (Fixture f = open(dir)) {
            f.load();
            assertEquals(List.of("ordini"), f.shared.schemaModel(f.metadata, null, null)
                    .get(30, TimeUnit.SECONDS).stream().map(t -> t.table().name()).toList());
            assertEquals(1, f.shared.reads());
        }
    }

    /** Dopo un DROP e la rilettura, l'alias di una tabella che non c'è più non ha colonne. */
    @Test
    void diUnaTabellaEliminataNonSiPropongonoLeColonne(@TempDir Path dir) throws Exception {
        try (Fixture f = open(dir)) {
            f.load();
            assertTrue(f.complete("SELECT o.| FROM ordini o").stream().anyMatch(c -> c.label().equals("importo")));
            for (String sql : List.of("DROP VIEW fatturato", "DROP TABLE ordini",
                    "CREATE TABLE vendite (id INTEGER, importo REAL)")) {
                f.session.execute(sql, new ExecutionOptions(500, 200, true)).get(30, TimeUnit.SECONDS);
            }
            f.shared.invalidate();
            f.load();
            assertEquals(List.of(), f.complete("SELECT o.| FROM ordini o"));
            assertEquals(List.of(), f.catalog.columns(new TableRef(null, "fatturato", TableRef.Kind.VIEW)));
            assertTrue(f.complete("SELECT v.| FROM vendite v").stream().anyMatch(c -> c.label().equals("importo")));
        }
    }
}
