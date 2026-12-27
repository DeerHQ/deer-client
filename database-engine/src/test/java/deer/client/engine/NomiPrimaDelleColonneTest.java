package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** I nomi delle tabelle arrivano prima di colonne e chiavi, con una lettura sola. */
class NomiPrimaDelleColonneTest {
    private static final List<MetaNode> NAMES = List.of(
            new MetaNode(MetaKind.TABLE, "clienti", null, "public", null, null, "", false));

    /** Una sorgente lenta: dà i nomi e poi si ferma finché la prova non la libera. */
    private static final class Source
            implements Function<Consumer<List<MetaNode>>, CompletableFuture<List<TableInfo>>> {
        final AtomicInteger reads = new AtomicInteger();
        final CountDownLatch rest = new CountDownLatch(1);
        volatile RuntimeException failure;

        @Override
        public CompletableFuture<List<TableInfo>> apply(Consumer<List<MetaNode>> names) {
            reads.incrementAndGet();
            return CompletableFuture.supplyAsync(() -> {
                names.accept(NAMES);
                try {
                    assertTrue(rest.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                if (failure != null) {
                    throw failure;
                }
                return JdbcMetadata.assemble(NAMES, java.util.Map.of(), java.util.Map.of(), java.util.Map.of());
            });
        }
    }

    private static List<MetaNode> next(BlockingQueue<List<MetaNode>> queue) throws InterruptedException {
        List<MetaNode> names = queue.poll(10, TimeUnit.SECONDS);
        assertTrue(names != null, "i nomi non sono arrivati");
        return names;
    }

    @Test
    void dueSchedeRicevonoINomiMentreLeColonneSiLeggono() throws Exception {
        MetadataCache cache = new MetadataCache();
        Source source = new Source();
        BlockingQueue<List<MetaNode>> first = new LinkedBlockingQueue<>();
        BlockingQueue<List<MetaNode>> second = new LinkedBlockingQueue<>();
        CompletableFuture<List<TableInfo>> a = cache.schemaModel(null, "public", source, first::add);
        assertEquals(NAMES, next(first));
        // La seconda scheda arriva dopo i nomi e prima delle colonne.
        CompletableFuture<List<TableInfo>> b = cache.schemaModel(null, "public", source, second::add);
        assertEquals(NAMES, next(second));
        assertFalse(a.isDone(), "le colonne sono ancora in lettura");
        assertSame(a, b);
        source.rest.countDown();
        assertEquals(1, a.get(10, TimeUnit.SECONDS).size());
        assertEquals(1, source.reads.get());
    }

    @Test
    void unErroreDopoINomiNonRestaInMemoria() throws Exception {
        MetadataCache cache = new MetadataCache();
        Source source = new Source();
        source.failure = new IllegalStateException("rete");
        BlockingQueue<List<MetaNode>> names = new LinkedBlockingQueue<>();
        CompletableFuture<List<TableInfo>> failed = cache.schemaModel(null, "public", source, names::add);
        assertEquals(NAMES, next(names));
        source.rest.countDown();
        assertThrows(CompletionException.class, failed::join);
        source.failure = null;
        assertEquals(1, cache.schemaModel(null, "public", source, names::add).get(10, TimeUnit.SECONDS).size());
        assertEquals(2, source.reads.get(), "dopo l'errore si riprova");
    }

    @Test
    void unaGenerazioneCambiataAMetaFaRileggere() throws Exception {
        MetadataCache cache = new MetadataCache();
        Source old = new Source();
        BlockingQueue<List<MetaNode>> names = new LinkedBlockingQueue<>();
        CompletableFuture<List<TableInfo>> before = cache.schemaModel(null, "public", old, names::add);
        next(names);
        long generation = cache.generation();
        cache.invalidate();
        assertTrue(cache.generation() > generation);
        Source fresh = new Source();
        CompletableFuture<List<TableInfo>> after = cache.schemaModel(null, "public", fresh, names::add);
        next(names);
        old.rest.countDown();
        fresh.rest.countDown();
        before.get(10, TimeUnit.SECONDS);
        after.get(10, TimeUnit.SECONDS);
        assertEquals(1, fresh.reads.get());
        assertEquals(1, cache.size());
    }

    @Test
    void conIlModelloGiaLettoINomiNonSiRidanno() throws Exception {
        MetadataCache cache = new MetadataCache();
        Source source = new Source();
        source.rest.countDown();
        cache.schemaModel(null, "public", source, null).get(10, TimeUnit.SECONDS);
        BlockingQueue<List<MetaNode>> names = new LinkedBlockingQueue<>();
        assertTrue(cache.schemaModel(null, "public", source, names::add).isDone());
        assertTrue(names.isEmpty());
        assertEquals(1, source.reads.get());
    }

    @Test
    void jdbcDaINomiPrimaDelRisultatoESonoGliStessi() throws SQLException {
        try (var c = DriverManager.getConnection("jdbc:h2:mem:nomi_prima"); var st = c.createStatement()) {
            st.execute("CREATE TABLE a (id INT PRIMARY KEY)");
            st.execute("CREATE TABLE b (id INT, a_id INT REFERENCES a(id))");
            List<List<String>> early = new ArrayList<>();
            List<TableInfo> model = JdbcMetadata.schemaModelWithViews(c, null, "PUBLIC", false, tables -> {
                early.add(tables.stream().map(MetaNode::name).toList());
                try {
                    // Creata mentre si leggono le colonne: l'elenco dei nomi è quello di prima.
                    st.execute("CREATE TABLE c (id INT)");
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            });
            assertEquals(1, early.size());
            assertEquals(early.getFirst(), model.stream().map(t -> t.table().name()).toList());
        }
    }
}
