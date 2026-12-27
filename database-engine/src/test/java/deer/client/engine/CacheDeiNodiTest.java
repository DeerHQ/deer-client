package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le liste dei figli dei nodi del navigator nella cache condivisa per profilo: una lettura sola, «Aggiorna»
 * per nodo, limite, età, errori, e l'avviso della sessione dopo un DDL.
 */
class CacheDeiNodiTest {

    private static MetaNode schema(String name) {
        return new MetaNode(MetaKind.SCHEMA, name, null, name, null, null, "", false);
    }

    private static MetaNode folder(MetaKind contents, String label, String schema) {
        return MetaNode.folder(contents, label, null, schema, null);
    }

    private static MetaNode table(String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false);
    }

    private static MetaNode columns(String schema, String table) {
        return MetaNode.folder(MetaKind.COLUMN, "Colonne", null, schema, table);
    }

    private static List<MetaNode> tables(String schema, int count) {
        List<MetaNode> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(table(schema, "t" + i));
        }
        return out;
    }

    private static Supplier<CompletableFuture<List<MetaNode>>> counting(AtomicInteger calls,
            CompletableFuture<List<MetaNode>> result) {
        return () -> {
            calls.incrementAndGet();
            return result;
        };
    }

    private static Supplier<CompletableFuture<List<MetaNode>>> ok(AtomicInteger calls) {
        return counting(calls, CompletableFuture.completedFuture(List.of()));
    }

    @Test
    void dueRichiesteInVoloDelloStessoNodoCondividonoUnaLettura() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<List<MetaNode>> slow = new CompletableFuture<>();
        MetaNode parent = folder(MetaKind.TABLE, "Tabelle", "public");
        CompletableFuture<List<MetaNode>> a = cache.nodes(false, parent, counting(calls, slow));
        CompletableFuture<List<MetaNode>> b = cache.nodes(false, parent, counting(calls, slow));
        assertSame(a, b, "la seconda richiesta aspetta la prima");
        assertFalse(a.isDone());
        slow.complete(tables("public", 3));
        CompletableFuture<List<MetaNode>> c = cache.nodes(false, parent, counting(calls, slow));
        assertSame(a.join(), c.join(), "la stessa lista per tutti");
        assertEquals(3, c.join().size());
        assertEquals(1, calls.get());
        assertEquals(1, cache.nodeReads());
        assertThrows(UnsupportedOperationException.class, () -> c.join().add(table("public", "x")));
    }

    @Test
    void ogniNodoHaLaSuaLista() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        cache.nodes(false, null, ok(calls));
        cache.nodes(false, schema("a"), ok(calls));
        cache.nodes(false, schema("b"), ok(calls));
        cache.nodes(false, folder(MetaKind.TABLE, "Tabelle", "a"), ok(calls));
        cache.nodes(false, folder(MetaKind.VIEW, "Viste", "a"), ok(calls));
        assertEquals(5, calls.get());
        assertEquals(5, cache.nodeLists());
        cache.nodes(false, null, ok(calls));
        cache.nodes(false, schema("a"), ok(calls));
        assertEquals(5, calls.get(), "le seconde richieste non leggono");
    }

    @Test
    void conEGliOggettiDiSistemaSonoDueListe() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        cache.nodes(false, null, ok(calls));
        cache.nodes(true, null, ok(calls));
        assertEquals(2, calls.get());
        cache.nodes(true, null, ok(calls));
        assertEquals(2, calls.get());
    }

    @Test
    void unaLetturaDiNodiFallitaNonRestaInMemoria() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        MetaNode parent = schema("s");
        CompletableFuture<List<MetaNode>> failed = cache.nodes(false, parent,
                counting(calls, CompletableFuture.failedFuture(new IllegalStateException("rete"))));
        assertThrows(CompletionException.class, failed::join);
        assertEquals(0, cache.nodeLists(), "l'errore non resta");
        cache.nodes(false, parent, ok(calls)).join();
        assertEquals(2, calls.get(), "dopo l'errore si riprova");
        assertEquals(1, cache.nodeLists());
    }

    @Test
    void unLettoreCheLanciaNonResta() {
        MetadataCache cache = new MetadataCache();
        CompletableFuture<List<MetaNode>> failed = cache.nodes(false, null, () -> {
            throw new IllegalStateException("chiuso");
        });
        assertTrue(failed.isCompletedExceptionally());
        assertEquals(0, cache.nodeLists());
    }

    @Test
    void aggiornaSuUnaCartellaToglieLaCartellaEGliOggettiSottoNonIlResto() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        MetaNode tablesA = folder(MetaKind.TABLE, "Tabelle", "a");
        MetaNode viewsA = folder(MetaKind.VIEW, "Viste", "a");
        List<MetaNode> everything = List.of(schema("a"), schema("b"), tablesA, viewsA, table("a", "t0"),
                columns("a", "t0"), folder(MetaKind.TABLE, "Tabelle", "b"), table("b", "t0"), columns("b", "t0"));
        cache.nodes(false, null, ok(calls));
        everything.forEach(n -> cache.nodes(false, n, ok(calls)));
        assertEquals(10, calls.get());
        long before = cache.generation();

        cache.invalidate(tablesA);

        assertEquals(before + 1, cache.generation());
        assertEquals(7, cache.nodeLists(), "escono la cartella, la tabella e le sue colonne");
        cache.nodes(false, null, ok(calls));
        for (MetaNode kept : List.of(schema("a"), schema("b"), viewsA, folder(MetaKind.TABLE, "Tabelle", "b"),
                table("b", "t0"), columns("b", "t0"))) {
            cache.nodes(false, kept, ok(calls));
        }
        assertEquals(10, calls.get(), "il resto non si rilegge");
        cache.nodes(false, tablesA, ok(calls));
        cache.nodes(false, table("a", "t0"), ok(calls));
        cache.nodes(false, columns("a", "t0"), ok(calls));
        assertEquals(13, calls.get(), "la cartella e i suoi discendenti si rileggono");
    }

    @Test
    void aggiornaSuUnaTabellaToglieSoloLeSueListe() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        MetaNode tablesA = folder(MetaKind.TABLE, "Tabelle", "a");
        for (MetaNode n : List.of(tablesA, table("a", "t0"), columns("a", "t0"), table("a", "t1"),
                columns("a", "t1"))) {
            cache.nodes(false, n, ok(calls));
        }
        cache.invalidate(table("a", "t0"));
        assertEquals(3, cache.nodeLists());
        cache.nodes(false, tablesA, ok(calls));
        cache.nodes(false, table("a", "t1"), ok(calls));
        cache.nodes(false, columns("a", "t1"), ok(calls));
        assertEquals(5, calls.get(), "la cartella e l'altra tabella restano");
        cache.nodes(false, columns("a", "t0"), ok(calls));
        assertEquals(6, calls.get());
    }

    @Test
    void aggiornaSuUnoSchemaToglieTuttoCioCheContieneEIlSuoModello() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger models = new AtomicInteger();
        Supplier<CompletableFuture<List<TableInfo>>> model = () -> {
            models.incrementAndGet();
            return CompletableFuture.completedFuture(List.of());
        };
        for (String s : List.of("a", "b")) {
            cache.nodes(false, schema(s), ok(calls));
            cache.nodes(false, folder(MetaKind.TABLE, "Tabelle", s), ok(calls));
            cache.nodes(false, table(s, "t0"), ok(calls));
            cache.schemaModel(null, s, model);
        }
        cache.nodes(false, null, ok(calls));

        cache.invalidate(schema("a"));

        assertEquals(4, cache.nodeLists(), "restano i nodi di primo livello e lo schema b");
        assertEquals(1, cache.size(), "resta il modello dello schema b");
        cache.schemaModel(null, "b", model);
        assertEquals(2, models.get());
        cache.schemaModel(null, "a", model);
        assertEquals(3, models.get(), "il modello dello schema aggiornato si rilegge");
    }

    @Test
    void aggiornaSuUnCatalogoNonToccaGliAltriCataloghi() {
        MetaNode shop = new MetaNode(MetaKind.CATALOG, "shop", "shop", null, null, null, "", false);
        MetaNode other = new MetaNode(MetaKind.CATALOG, "other", "other", null, null, null, "", false);
        assertTrue(MetadataCache.covers(shop, shop));
        assertTrue(MetadataCache.covers(shop, MetaNode.folder(MetaKind.TABLE, "Tabelle", "shop", null, null)));
        assertTrue(MetadataCache.covers(shop, MetaNode.folder(MetaKind.COLUMN, "Colonne", "shop", null, "t")));
        assertFalse(MetadataCache.covers(shop, other));
        assertFalse(MetadataCache.covers(shop, MetaNode.folder(MetaKind.TABLE, "Tabelle", "other", null, null)));
        assertFalse(MetadataCache.covers(shop, null), "i nodi di primo livello restano");
        // Una cartella del catalogo non toglie la lista del catalogo stesso.
        assertFalse(MetadataCache.covers(MetaNode.folder(MetaKind.TABLE, "Tabelle", "shop", null, null), shop));
    }

    @Test
    void invalidareTuttoToglieAncheINodi() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        cache.nodes(false, null, ok(calls));
        cache.nodes(false, schema("a"), ok(calls));
        cache.invalidate();
        assertEquals(0, cache.nodeLists());
        cache.nodes(false, null, ok(calls));
        assertEquals(3, calls.get());
        cache.invalidate((MetaNode) null);
        assertEquals(0, cache.nodeLists(), "senza nodo vale invalidare tutto");
    }

    @Test
    void unaLetturaInVoloQuandoSiInvalidaNonResta() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        MetaNode parent = folder(MetaKind.TABLE, "Tabelle", "a");
        CompletableFuture<List<MetaNode>> slow = new CompletableFuture<>();
        CompletableFuture<List<MetaNode>> before = cache.nodes(false, parent, counting(calls, slow));
        cache.invalidate();
        // Chi chiede dopo l'invalidazione non aspetta la lettura partita prima del DDL.
        CompletableFuture<List<MetaNode>> after = cache.nodes(false, parent,
                counting(calls, CompletableFuture.completedFuture(tables("a", 2))));
        slow.complete(tables("a", 1));
        assertEquals(1, before.join().size(), "chi aspettava riceve ciò che ha chiesto");
        assertEquals(2, after.join().size());
        assertEquals(2, cache.nodes(false, parent, ok(calls)).join().size(), "in memoria resta la lettura nuova");
        assertEquals(2, calls.get());
    }

    @Test
    void oltreIlLimiteEsconoLeListeUsateMenoDiRecente() {
        // Ogni lista pesa uno più i suoi nodi: tre liste da 9 nodi pesano 30.
        MetadataCache cache = new MetadataCache(System::nanoTime, Duration.ofMinutes(10), 8, 25);
        AtomicInteger calls = new AtomicInteger();
        Supplier<CompletableFuture<List<MetaNode>>> nine = counting(calls,
                CompletableFuture.completedFuture(tables("s", 9)));
        cache.nodes(false, schema("a"), nine);
        cache.nodes(false, schema("b"), nine);
        cache.nodes(false, schema("a"), nine); // «a» usata di recente
        cache.nodes(false, schema("c"), nine); // esce «b»
        assertEquals(3, calls.get());
        assertEquals(2, cache.nodeLists());
        cache.nodes(false, schema("a"), nine);
        assertEquals(3, calls.get(), "«a» è rimasta");
        cache.nodes(false, schema("b"), nine);
        assertEquals(4, calls.get(), "«b» era uscita");
    }

    @Test
    void unaListaPiuGrandeDelLimiteRestaDaSola() {
        MetadataCache cache = new MetadataCache(System::nanoTime, Duration.ofMinutes(10), 8, 25);
        AtomicInteger calls = new AtomicInteger();
        cache.nodes(false, schema("a"), ok(calls));
        Supplier<CompletableFuture<List<MetaNode>>> big = counting(calls,
                CompletableFuture.completedFuture(tables("s", 100)));
        cache.nodes(false, schema("big"), big);
        assertEquals(1, cache.nodeLists());
        cache.nodes(false, schema("big"), big);
        assertEquals(2, calls.get(), "la lista appena letta serve a chi la sta guardando");
    }

    @Test
    void unaListaVecchiaSiRilegge() {
        AtomicLong now = new AtomicLong();
        MetadataCache cache = new MetadataCache(now::get, Duration.ofMinutes(10), 8, 100);
        AtomicInteger calls = new AtomicInteger();
        cache.nodes(false, null, ok(calls));
        now.addAndGet(Duration.ofMinutes(9).toNanos());
        cache.nodes(false, null, ok(calls));
        assertEquals(1, calls.get(), "dopo 9 minuti vale ancora");
        now.addAndGet(Duration.ofMinutes(2).toNanos());
        cache.nodes(false, null, ok(calls));
        assertEquals(2, calls.get(), "dopo 11 minuti si rilegge");
    }

    @Test
    void conSqliteVeroLaSecondaAperturaNonLeggeEIlDdlSvuota(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(TransazioniSmartTest.sqlite(dir.resolve("n.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            MetadataCache cache = new MetadataCache();
            // Come fa SessionManager: un DDL della sessione svuota la cache del profilo.
            s.onSchemaChange(cache::invalidate);
            s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
            MetadataService md = s.metadata();
            List<MetaNode> roots = cache.roots(md).join();
            MetaNode tablesFolder = roots.stream().filter(n -> n.folderOf() == MetaKind.TABLE).findFirst()
                    .orElseThrow();
            List<MetaNode> first = cache.children(md, tablesFolder).join();
            assertEquals(List.of("clienti"), first.stream().map(MetaNode::name).toList());
            assertEquals(2, cache.nodeReads());
            assertSame(roots, cache.roots(md).join());
            assertSame(first, cache.children(md, tablesFolder).join());
            assertEquals(2, cache.nodeReads(), "la seconda apertura non legge dal database");

            s.execute("SELECT * FROM clienti", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO clienti (nome) VALUES ('Ada')", ExecutionOptions.DEFAULT).join();
            assertEquals(2, cache.nodeLists(), "query e modifiche ai dati non svuotano");

            s.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            assertEquals(0, cache.nodeLists(), "il DDL svuota senza che nessuno lo chieda");
            assertEquals(List.of("clienti", "ordini"), cache.children(md, tablesFolder).join().stream()
                    .map(MetaNode::name).sorted().toList());
        }
    }

    @Test
    void unDdlInTransazioneAvvisaDiNuovoAlCommitEAlRollback(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(TransazioniSmartTest.sqlite(dir.resolve("t.db"), false,
                ConnectionOptions.DEFAULTS), null)) {
            AtomicInteger changes = new AtomicInteger();
            s.onSchemaChange(changes::incrementAndGet);
            s.execute("CREATE TABLE a (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            assertEquals(1, changes.get(), "subito dopo il DDL");
            s.commit().join();
            assertEquals(2, changes.get(), "al commit le altre connessioni lo vedono");
            s.commit().join();
            assertEquals(2, changes.get(), "un commit senza DDL non avvisa");
            s.execute("INSERT INTO a (id) VALUES (1)", ExecutionOptions.DEFAULT).join();
            s.rollback().join();
            assertEquals(2, changes.get(), "una modifica ai dati non avvisa");
            s.execute("CREATE TABLE b (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            s.rollback().join();
            assertEquals(4, changes.get(), "al rollback la tabella non c'è più");
        }
    }
}
