package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * Una ricerca nuova nella «Ricerca nel database» annulla quella in corso: i risultati della vecchia non
 * entrano nella lista, neanche quelli già accodati, e il suo cammino nel catalogo smette di leggere.
 */
class RicercaSostituitaTest {
    private static final ConnectionProfile PROFILE = ConnectionProfile.create("Prova", "sqlite");
    private static final SearchQuery TABLES = new SearchQuery("*", Set.of(MetaKind.TABLE), false, 0);

    /** Il thread dell'interfaccia finto: i compiti si accodano e il test li esegue quando vuole. */
    private static final class UiQueue implements java.util.concurrent.Executor {
        private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public synchronized void execute(Runnable r) {
            tasks.add(r);
        }

        /** Esegue i compiti finché la coda resta vuota per un po'. */
        void drain() throws InterruptedException {
            long quietSince = System.nanoTime();
            while (System.nanoTime() - quietSince < TimeUnit.MILLISECONDS.toNanos(200)) {
                Runnable r;
                synchronized (this) {
                    r = tasks.poll();
                }
                if (r == null) {
                    Thread.sleep(5);
                } else {
                    r.run();
                    quietSince = System.nanoTime();
                }
            }
        }

        synchronized int size() {
            return tasks.size();
        }
    }

    /** Ciò che la finestra vedrebbe. */
    private static final class Seen implements SearchRunner.Listener {
        final List<String> hits = new ArrayList<>();
        final List<String> finished = new ArrayList<>();

        @Override
        public void searching(ConnectionProfile profile, int found) {}

        @Override
        public void hit(SearchHit hit) {
            hits.add(hit.name());
        }

        @Override
        public void finished(int found, boolean cancelled, boolean limitReached, List<String> errors) {
            finished.add(found + (cancelled ? " annullata" : " finita") + (errors.isEmpty() ? "" : " " + errors));
        }
    }

    /**
     * Tre schemi con una tabella ciascuno; la lettura delle tabelle del
     * secondo si ferma finché il test non la libera.
     */
    private static final class SlowCatalog implements CatalogWalk.Source {
        final List<String> reads = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch blocked = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public List<MetaNode> roots() {
            reads.add("radici");
            return List.of(schema("s1"), schema("s2"), schema("s3"));
        }

        @Override
        public List<MetaNode> children(MetaNode parent) throws InterruptedException {
            if (parent.kind() == MetaKind.SCHEMA) {
                reads.add(parent.schema());
                return List.of(MetaNode.folder(MetaKind.TABLE, "Tabelle", null, parent.schema(), null));
            }
            reads.add("tabelle " + parent.schema());
            if (parent.schema().equals("s2")) {
                blocked.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS));
            }
            return List.of(new MetaNode(MetaKind.TABLE, "vecchia_" + parent.schema(), null, parent.schema(), null,
                    null, "", true));
        }

        @Override
        public List<TableInfo> schemaModel(String catalog, String schema) {
            reads.add("modello " + schema);
            return List.of();
        }

        private static MetaNode schema(String name) {
            return new MetaNode(MetaKind.SCHEMA, name, null, name, null, null, "", false);
        }
    }

    /** Un provider: la prima ricerca percorre il catalogo lento in background, la seconda trova subito «nuova». */
    private static final class Provider implements SearchProvider {
        final SlowCatalog catalog = new SlowCatalog();
        final List<CompletableFuture<Void>> searches = new ArrayList<>();

        @Override
        public CompletableFuture<Void> search(ConnectionProfile profile, SearchQuery query, Sink sink) {
            CompletableFuture<Void> f;
            if (searches.isEmpty()) {
                f = CompletableFuture.runAsync(() -> {
                    try {
                        CatalogWalk.run(profile, catalog, query, sink);
                    } catch (Exception e) {
                        throw new java.util.concurrent.CompletionException(e);
                    }
                });
            } else {
                sink.accept(new SearchHit(profile, new MetaNode(MetaKind.TABLE, "nuova", null, "s1", null, null,
                        "", true)));
                f = CompletableFuture.completedFuture(null);
            }
            searches.add(f);
            return f;
        }
    }

    @Test
    void unaSecondaRicercaAnnullaLaPrimaEINuoviRisultatiSonoGliUnici() throws Exception {
        UiQueue ui = new UiQueue();
        Seen seen = new Seen();
        Provider provider = new Provider();
        SearchRunner runner = new SearchRunner(provider, ui, seen);

        runner.start(TABLES, List.of(PROFILE), "prima");
        assertTrue(provider.catalog.blocked.await(10, TimeUnit.SECONDS));
        // La prima ha già trovato «vecchia_s1»: è in coda, non ancora mostrata.
        assertEquals(1, ui.size());

        runner.start(TABLES, List.of(PROFILE), "seconda");
        assertEquals("seconda", runner.runningKey());
        provider.catalog.release.countDown();
        provider.searches.getFirst().get(10, TimeUnit.SECONDS);
        ui.drain();

        assertEquals(List.of("nuova"), seen.hits, "i risultati della prima non entrano nella lista");
        assertEquals(List.of("1 finita"), seen.finished, "la fine della prima non tocca la seconda");
        assertFalse(runner.running());
        assertFalse(provider.catalog.reads.contains("s3"), "il cammino della prima si ferma: "
                + provider.catalog.reads);
        assertEquals(List.of("radici", "s1", "tabelle s1", "s2", "tabelle s2"), provider.catalog.reads);
    }

    @Test
    void annullareSenzaRipartireTieneQuelloCheHaTrovato() throws Exception {
        UiQueue ui = new UiQueue();
        Seen seen = new Seen();
        Provider provider = new Provider();
        SearchRunner runner = new SearchRunner(provider, ui, seen);

        runner.start(TABLES, List.of(PROFILE), "prima");
        assertTrue(provider.catalog.blocked.await(10, TimeUnit.SECONDS));
        runner.cancel();
        assertTrue(runner.cancelling());
        provider.catalog.release.countDown();
        provider.searches.getFirst().get(10, TimeUnit.SECONDS);
        ui.drain();

        assertEquals(List.of("vecchia_s1"), seen.hits);
        assertEquals(List.of("1 annullata"), seen.finished);
        assertFalse(provider.catalog.reads.contains("s3"), provider.catalog.reads.toString());
    }

    /** Come Fx.later: sul thread della finestra si esegue subito, dagli altri si accoda. */
    @Test
    void unaRicercaGiaFinitaMostraCioCheHaTrovato() throws Exception {
        UiQueue queue = new UiQueue();
        Thread window = Thread.currentThread();
        Seen seen = new Seen();
        SearchRunner runner = new SearchRunner((profile, query, sink) -> {
            CompletableFuture<Void> search = CompletableFuture.runAsync(() -> sink.accept(new SearchHit(profile,
                    new MetaNode(MetaKind.TABLE, "nuova", null, "s1", null, null, "", true))));
            search.join();
            return search;
        }, r -> {
            if (Thread.currentThread() == window) {
                r.run();
            } else {
                queue.execute(r);
            }
        }, seen);

        runner.start(TABLES, List.of(PROFILE), "breve");
        assertFalse(runner.running());
        queue.drain();

        assertEquals(List.of("nuova"), seen.hits);
        assertEquals(List.of("1 finita"), seen.finished);
    }

    @Test
    void unaRicercaAbbandonataNonDiceNiente() throws Exception {
        UiQueue ui = new UiQueue();
        Seen seen = new Seen();
        Provider provider = new Provider();
        SearchRunner runner = new SearchRunner(provider, ui, seen);

        runner.start(TABLES, List.of(PROFILE), "prima");
        assertTrue(provider.catalog.blocked.await(10, TimeUnit.SECONDS));
        runner.abandon();
        provider.catalog.release.countDown();
        provider.searches.getFirst().get(10, TimeUnit.SECONDS);
        ui.drain();

        assertEquals(List.of(), seen.hits);
        assertEquals(List.of(), seen.finished);
    }

    @Test
    void chiAspettaUnaLetturaSmetteQuandoLaRicercaVieneAnnullata() throws Exception {
        CompletableFuture<List<MetaNode>> never = new CompletableFuture<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        CompletableFuture<Throwable> outcome = CompletableFuture.supplyAsync(() -> {
            try {
                CatalogWalk.await(never, cancelled::get);
                return null;
            } catch (RuntimeException e) {
                return e;
            }
        });
        Thread.sleep(3 * CatalogWalk.POLL_MILLIS);
        assertFalse(outcome.isDone(), "senza annullamento aspetta");
        cancelled.set(true);
        assertTrue(outcome.get(10, TimeUnit.SECONDS) instanceof CatalogWalk.Stop);
        assertFalse(never.isDone(), "la lettura non si tocca: resta a chi la condivide");
    }

    @Test
    void unaLetturaFallitaArrivaComeErroreDellaRicerca() {
        CompletableFuture<List<MetaNode>> failed = CompletableFuture.failedFuture(new IllegalStateException("rete"));
        var e = assertThrows(java.util.concurrent.CompletionException.class,
                () -> CatalogWalk.await(failed, () -> false));
        assertEquals("rete", e.getCause().getMessage());
    }

    @Test
    void unCamminoFermoSuUnaLetturaFinisceQuandoSiAnnulla() throws Exception {
        CompletableFuture<List<MetaNode>> never = new CompletableFuture<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        CountDownLatch reading = new CountDownLatch(1);
        List<String> reads = Collections.synchronizedList(new ArrayList<>());
        CatalogWalk.Source source = new CatalogWalk.Source() {
            @Override
            public List<MetaNode> roots() {
                return List.of(new MetaNode(MetaKind.SCHEMA, "a", null, "a", null, null, "", false),
                        new MetaNode(MetaKind.SCHEMA, "b", null, "b", null, null, "", false));
            }

            @Override
            public List<MetaNode> children(MetaNode parent) {
                reads.add(parent.name());
                reading.countDown();
                return CatalogWalk.await(never, cancelled::get);
            }

            @Override
            public List<TableInfo> schemaModel(String catalog, String schema) {
                return List.of();
            }
        };
        CompletableFuture<Void> walk = CompletableFuture.runAsync(() -> {
            try {
                CatalogWalk.run(PROFILE, source, TABLES, new SearchProvider.Sink() {
                    @Override
                    public boolean accept(SearchHit hit) {
                        return true;
                    }

                    @Override
                    public boolean cancelled() {
                        return cancelled.get();
                    }
                });
            } catch (Exception e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        });
        try {
            // I tre intervalli di attesa iniziano quando il pool ha avviato la lettura.
            assertTrue(reading.await(10, TimeUnit.SECONDS), "la lettura dello schema «a» non è iniziata");
            Thread.sleep(3 * CatalogWalk.POLL_MILLIS);
            assertFalse(walk.isDone());
        } finally {
            cancelled.set(true);
        }
        walk.get(10, TimeUnit.SECONDS);
        assertEquals(List.of("a"), reads, "lo schema «b» non si legge");
        assertFalse(never.isDone(), "la lettura resta a chi la condivide");
    }
}
