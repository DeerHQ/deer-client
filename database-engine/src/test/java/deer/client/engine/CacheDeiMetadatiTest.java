package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il modello degli schemi condiviso per profilo: una lettura sola, invalidazione, età e limite. */
class CacheDeiMetadatiTest {

    private static Supplier<CompletableFuture<List<TableInfo>>> counting(AtomicInteger calls,
            CompletableFuture<List<TableInfo>> result) {
        return () -> {
            calls.incrementAndGet();
            return result;
        };
    }

    @Test
    void dueRichiesteInVoloCondividonoUnaLettura() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<List<TableInfo>> slow = new CompletableFuture<>();
        CompletableFuture<List<TableInfo>> a = cache.schemaModel(null, "public", counting(calls, slow));
        CompletableFuture<List<TableInfo>> b = cache.schemaModel(null, "public", counting(calls, slow));
        assertSame(a, b, "la seconda richiesta aspetta la prima");
        slow.complete(List.of());
        assertTrue(cache.schemaModel(null, "public", counting(calls, slow)).isDone());
        assertEquals(1, calls.get());
        assertEquals(1, cache.reads());
    }

    @Test
    void schemiDiversiSiLeggonoAParte() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        cache.schemaModel(null, "a", counting(calls, CompletableFuture.completedFuture(List.of())));
        cache.schemaModel(null, "b", counting(calls, CompletableFuture.completedFuture(List.of())));
        cache.schemaModel("c", null, counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(3, calls.get());
    }

    @Test
    void unaLetturaFallitaNonRestaInMemoria() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<List<TableInfo>> failed = cache.schemaModel(null, "s",
                counting(calls, CompletableFuture.failedFuture(new IllegalStateException("rete"))));
        assertThrows(CompletionException.class, failed::join);
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of()))).join();
        assertEquals(2, calls.get(), "dopo l'errore si riprova");
        assertEquals(1, cache.size());
    }

    @Test
    void invalidareFaRileggereEFaCrescereLaGenerazione() {
        MetadataCache cache = new MetadataCache();
        AtomicInteger calls = new AtomicInteger();
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of()))).join();
        long before = cache.generation();
        cache.invalidate();
        assertEquals(before + 1, cache.generation());
        assertEquals(0, cache.size());
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of()))).join();
        assertEquals(2, calls.get());
    }

    @Test
    void unoSchemaVecchioSiRilegge() {
        AtomicLong now = new AtomicLong();
        MetadataCache cache = new MetadataCache(now::get, Duration.ofMinutes(10), 8);
        AtomicInteger calls = new AtomicInteger();
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        now.addAndGet(Duration.ofMinutes(9).toNanos());
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(1, calls.get(), "dopo 9 minuti vale ancora");
        now.addAndGet(Duration.ofMinutes(2).toNanos());
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(2, calls.get(), "dopo 11 minuti si rilegge");
    }

    @Test
    void unaLetturaInVoloNonScade() {
        AtomicLong now = new AtomicLong();
        MetadataCache cache = new MetadataCache(now::get, Duration.ofSeconds(1), 8);
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<List<TableInfo>> slow = new CompletableFuture<>();
        cache.schemaModel(null, "s", counting(calls, slow));
        now.addAndGet(Duration.ofMinutes(5).toNanos());
        cache.schemaModel(null, "s", counting(calls, slow));
        assertEquals(1, calls.get());
    }

    /** Con una lettura più lunga dell'età massima, ogni richiesta dopo ne farebbe partire un'altra. */
    @Test
    void lEtaSiContaDallaFineDellaLetturaAncheInUnaCopia() {
        AtomicLong now = new AtomicLong(-5);
        MetadataCache cache = new MetadataCache(now::get, Duration.ofMinutes(1), 8);
        AtomicInteger calls = new AtomicInteger();
        CompletableFuture<List<TableInfo>> slow = new CompletableFuture<>();
        CompletableFuture<List<TableInfo>> read = cache.schemaModel(null, "s", counting(calls, slow));
        now.addAndGet(Duration.ofMinutes(5).toNanos());
        slow.complete(List.of());
        long finished = now.get();
        cache.schemaModel(null, "s", counting(calls, slow));
        assertEquals(1, calls.get());
        now.addAndGet(Duration.ofSeconds(50).toNanos());
        assertEquals(finished, cache.readAt(read));
        assertFalse(cache.expired(cache.readAt(read)));
        assertEquals(now.get(), cache.readAt(new CompletableFuture<>()), "un future di altri vale adesso");
        now.addAndGet(Duration.ofSeconds(11).toNanos());
        assertTrue(cache.expired(cache.readAt(read)));
    }

    @Test
    void oltreIlLimiteEsceLoSchemaUsatoMenoDiRecente() {
        MetadataCache cache = new MetadataCache(System::nanoTime, Duration.ofMinutes(10), 2);
        AtomicInteger calls = new AtomicInteger();
        Supplier<CompletableFuture<List<TableInfo>>> ok = counting(calls, CompletableFuture.completedFuture(List.of()));
        cache.schemaModel(null, "a", ok);
        cache.schemaModel(null, "b", ok);
        cache.schemaModel(null, "a", ok); // «a» usato di recente
        cache.schemaModel(null, "c", ok); // esce «b»
        assertEquals(3, calls.get());
        assertEquals(2, cache.size());
        cache.schemaModel(null, "a", ok);
        assertEquals(3, calls.get(), "«a» è rimasto");
        cache.schemaModel(null, "b", ok);
        assertEquals(4, calls.get(), "«b» era uscito");
    }

    @Test
    void unEtaZeroNonFaScadereNulla() {
        AtomicLong now = new AtomicLong();
        MetadataCache cache = new MetadataCache(now::get, MetadataCache.NEVER, 8);
        AtomicInteger calls = new AtomicInteger();
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        now.addAndGet(Duration.ofDays(30).toNanos());
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(1, calls.get(), "con età zero un mese dopo vale ancora");
        assertEquals(MetadataCache.NEVER, cache.maxAge());
        cache.invalidate();
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(2, calls.get(), "l'invalidazione rilegge lo stesso");
    }

    @Test
    void lEtaSceltaValeAncheNeiNodiDelNavigator() {
        AtomicLong now = new AtomicLong();
        MetadataCache cache = new MetadataCache(now::get, () -> Duration.ofMinutes(2), 8, 100);
        AtomicInteger calls = new AtomicInteger();
        Supplier<CompletableFuture<List<deer.client.db.MetaNode>>> roots = () -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(List.of());
        };
        cache.nodes(false, null, roots);
        now.addAndGet(Duration.ofSeconds(110).toNanos());
        cache.nodes(false, null, roots);
        assertEquals(1, calls.get(), "dopo 1 minuto e 50 vale ancora");
        now.addAndGet(Duration.ofSeconds(20).toNanos());
        cache.nodes(false, null, roots);
        assertEquals(2, calls.get(), "dopo 2 minuti e 10 si rilegge");
    }

    @Test
    void lEtaSiLeggeAOgniRichiestaEValeAnchePerCioCheEGiaInMemoria() {
        AtomicLong now = new AtomicLong();
        AtomicReference<Duration> age = new AtomicReference<>(Duration.ofMinutes(10));
        MetadataCache cache = new MetadataCache(now::get, age::get, 8, 100);
        AtomicInteger calls = new AtomicInteger();
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        now.addAndGet(Duration.ofMinutes(5).toNanos());
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(1, calls.get(), "5 minuti con età 10: vale");
        age.set(Duration.ofMinutes(3));
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(2, calls.get(), "l'età passata a 3 minuti fa rileggere lo schema letto 5 minuti fa");
        age.set(MetadataCache.NEVER);
        now.addAndGet(Duration.ofHours(5).toNanos());
        cache.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(2, calls.get(), "con età zero non scade più");
    }

    @Test
    void unFornitoreSenzaValoreONegativoHaUnEtaSensata() {
        assertEquals(MetadataCache.MAX_AGE, new MetadataCache(() -> null).maxAge());
        assertEquals(MetadataCache.MAX_AGE, new MetadataCache((Supplier<Duration>) null).maxAge());
        assertEquals(MetadataCache.NEVER, new MetadataCache(() -> Duration.ofMinutes(-1)).maxAge());
        assertEquals(MetadataCache.MAX_AGE, new MetadataCache().maxAge());
        // Un'età enorme non trabocca: non scade.
        AtomicLong now = new AtomicLong();
        MetadataCache huge = new MetadataCache(now::get, () -> Duration.ofDays(Long.MAX_VALUE / 86_400 / 2), 8, 100);
        AtomicInteger calls = new AtomicInteger();
        huge.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        now.addAndGet(Duration.ofDays(3650).toNanos());
        huge.schemaModel(null, "s", counting(calls, CompletableFuture.completedFuture(List.of())));
        assertEquals(1, calls.get());
    }

    @Test
    void conSqliteVeroDueRichiesteLeggonoIlCatalogoUnaVolta(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(TransazioniSmartTest.sqlite(dir.resolve("c.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
            MetadataCache cache = new MetadataCache();
            List<TableInfo> first = cache.schemaModel(s.metadata(), null, null).join();
            List<TableInfo> second = cache.schemaModel(s.metadata(), null, null).join();
            assertSame(first, second);
            assertEquals(1, cache.reads());
            assertEquals(List.of("clienti"), first.stream().map(t -> t.table().name()).toList());
            s.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            cache.invalidate();
            List<TableInfo> after = cache.schemaModel(s.metadata(), null, null).join();
            assertEquals(List.of("clienti", "ordini"), after.stream().map(t -> t.table().name()).sorted().toList());
            assertEquals(2, cache.reads());
        }
    }
}
