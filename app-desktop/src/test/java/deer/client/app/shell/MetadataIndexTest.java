package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.features.SearchHit;
import deer.client.app.features.SearchProvider;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class MetadataIndexTest {
    private final ConnectionProfile profile = ConnectionProfile.create("Prova", "sqlite");

    /** Una ricerca finta che finisce solo quando il test lo decide, come una lettura lenta. */
    private static final class SlowSearch {
        final List<SearchProvider.Sink> sinks = new ArrayList<>();
        final List<CompletableFuture<Void>> runs = new ArrayList<>();

        CompletableFuture<Void> search(ConnectionProfile p, deer.client.app.features.SearchQuery q,
                SearchProvider.Sink sink) {
            CompletableFuture<Void> run = new CompletableFuture<>();
            sinks.add(sink);
            runs.add(run);
            return run;
        }

        /** Manda un oggetto alla ricerca numero {@code run} e la chiude. */
        void finish(int run, String table) {
            sinks.get(run).accept(hit(table));
            runs.get(run).complete(null);
        }

        SearchHit hit(String table) {
            return new SearchHit(ConnectionProfile.create("x", "sqlite"),
                    new MetaNode(MetaKind.TABLE, table, null, "main", null, null, "", true));
        }
    }

    @Test
    void unaLetturaFinitaEntraNellIndice() throws Exception {
        SlowSearch search = new SlowSearch();
        MetadataIndex index = new MetadataIndex(null, search::search);
        CompletableFuture<List<SearchHit>> f = index.load(profile);
        assertSame(f, index.load(profile), "due richieste insieme condividono la lettura");
        assertEquals(1, search.runs.size());
        search.finish(0, "clienti");
        assertEquals(1, f.get(1, TimeUnit.SECONDS).size());
        assertEquals("clienti", index.cached(profile.id()).getFirst().name());
    }

    @Test
    void invalidateFermaLaLetturaInCorso() {
        SlowSearch search = new SlowSearch();
        MetadataIndex index = new MetadataIndex(null, search::search);
        CompletableFuture<List<SearchHit>> f = index.load(profile);
        SearchProvider.Sink sink = search.sinks.getFirst();
        assertFalse(sink.cancelled());

        index.invalidate();

        assertTrue(sink.cancelled(), "la ricerca deve vedere l'annullamento e fermarsi");
        assertFalse(sink.accept(search.hit("vecchia")), "dopo invalidate la ricerca non riceve altro");
        assertTrue(f.isCompletedExceptionally());
        assertThrows(CancellationException.class, () -> f.get(1, TimeUnit.SECONDS));

        // La lettura vecchia finisce dopo: il suo risultato non entra.
        search.runs.getFirst().complete(null);
        assertTrue(index.cached(profile.id()).isEmpty());
        assertTrue(index.all().isEmpty());
    }

    @Test
    void dopoInvalidateUnaLetturaNuovaRiparteELaVecchiaNonLaTocca() throws Exception {
        SlowSearch search = new SlowSearch();
        MetadataIndex index = new MetadataIndex(null, search::search);
        CompletableFuture<List<SearchHit>> old = index.load(profile);
        index.invalidate();
        CompletableFuture<List<SearchHit>> fresh = index.load(profile);
        assertNotSame(old, fresh, "dopo invalidate non si riusa la lettura fermata");
        assertEquals(2, search.runs.size());

        // La vecchia finisce per ultima: non deve togliere la nuova dalle letture in corso.
        search.runs.getFirst().complete(null);
        assertSame(fresh, index.load(profile));
        assertEquals(2, search.runs.size());

        search.finish(1, "ordini");
        assertEquals(List.of("ordini"), fresh.get(1, TimeUnit.SECONDS).stream().map(SearchHit::name).toList());
        assertEquals(1, index.cached(profile.id()).size());
    }

    @Test
    void invalidateSvuotaCioCheEraGiaLetto() {
        SlowSearch search = new SlowSearch();
        MetadataIndex index = new MetadataIndex(null, search::search);
        index.load(profile);
        search.finish(0, "clienti");
        assertEquals(1, index.all().size());
        index.invalidate();
        assertTrue(index.all().isEmpty());
        assertTrue(index.columnNames(profile.id()).isEmpty());
    }

    @Test
    void unaRicercaCheFallisceSubitoNonResta() {
        MetadataIndex index = new MetadataIndex(null, (p, q, s) -> {
            throw new IllegalStateException("connessione chiusa");
        });
        CompletableFuture<List<SearchHit>> f = index.load(profile);
        assertTrue(f.isCompletedExceptionally());
        assertNotSame(f, index.load(profile), "una lettura fallita non resta in volo");
    }
}
