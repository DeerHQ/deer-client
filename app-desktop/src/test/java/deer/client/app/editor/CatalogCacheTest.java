package deer.client.app.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.keys.VirtualKey;
import deer.client.app.widgets.CompletionItem;
import deer.client.app.widgets.CompletionPopup;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableOrigin;
import deer.client.engine.MetadataCache;
import deer.client.sql.IdentifierCase;
import deer.client.sql.SqlAnalyzer;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.SqlCompleter;
import deer.client.sqltools.TableRef;
import deer.client.sqltools.check.SemanticChecker;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * La cache del completamento con una sorgente lenta, comandata dalla prova:
 * nomi e modello di ogni schema arrivano quando li dà la prova, e il «thread
 * dell'interfaccia» è la coda che la prova svuota.
 */
class CatalogCacheTest {
    /** Una lettura di uno schema in attesa. */
    private record Read(String schema, Consumer<List<MetaNode>> names,
            CompletableFuture<List<TableInfo>> model) {
        void names(String... tables) {
            names.accept(nodes(schema, tables));
        }

        void finish(String... tables) {
            model.complete(JdbcMetadata.assemble(nodes(schema, tables), Map.of(), Map.of(), Map.of()));
        }

        void fail() {
            model.completeExceptionally(new IllegalStateException("rete"));
        }
    }

    private static List<MetaNode> nodes(String schema, String... tables) {
        List<MetaNode> out = new ArrayList<>();
        for (String t : tables) {
            out.add(new MetaNode(MetaKind.TABLE, t, null, schema, null, null, "", false));
        }
        return out;
    }

    private static List<MetaNode> schemas(String... names) {
        return Arrays.stream(names).map(s -> new MetaNode(MetaKind.SCHEMA, s, null, s, null, null, "", false))
                .toList();
    }

    private static final class Fixture implements CatalogCache.Host, CatalogCache.Reader {
        final MetadataCache shared;
        final BlockingQueue<Runnable> ui = new LinkedBlockingQueue<>();
        final List<Read> reads = new ArrayList<>();
        final List<String> schemaNames;
        final CatalogCache catalog;
        int loaded;
        int failures;
        /** Vero se l'elenco degli schemi arriva quando lo dà la prova. */
        boolean holdRoots;
        final List<CompletableFuture<List<MetaNode>>> rootReads = new ArrayList<>();
        /** Che cosa fa l'interfaccia quando una lettura fallisce. */
        Runnable onFailure = () -> {};

        Fixture(String... schemaNames) {
            this(new MetadataCache(), schemaNames);
        }

        Fixture(MetadataCache shared, String... schemaNames) {
            this.shared = shared;
            this.schemaNames = List.of(schemaNames);
            InvocationHandler defaults = (proxy, method, args) -> InvocationHandler.invokeDefault(proxy, method, args);
            DatabasePlugin plugin = (DatabasePlugin) Proxy.newProxyInstance(DatabasePlugin.class.getClassLoader(),
                    new Class<?>[] {DatabasePlugin.class}, defaults);
            catalog = new CatalogCache(ConnectionProfile.create("prova", "finto"), plugin, this, () -> loaded++, () -> {
                failures++;
                onFailure.run();
            });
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
            if (holdRoots) {
                CompletableFuture<List<MetaNode>> held = new CompletableFuture<>();
                rootReads.add(held);
                return held;
            }
            return CompletableFuture.completedFuture(schemas(schemaNames.toArray(String[]::new)));
        }

        @Override
        public CompletableFuture<List<TableInfo>> model(MetadataCache cache, String catalogName, String schema,
                Consumer<List<MetaNode>> onTables) {
            return cache.schemaModel(catalogName, schema, names -> {
                Read read = new Read(schema, names, new CompletableFuture<>());
                reads.add(read);
                return read.model();
            }, onTables);
        }

        void until(BooleanSupplier done) throws InterruptedException {
            while (!done.getAsBoolean()) {
                Runnable next = ui.poll(10, TimeUnit.SECONDS);
                assertTrue(next != null, "non è successo");
                next.run();
            }
        }

        /** Apre il catalogo e dà le letture, una per schema. */
        void open() throws InterruptedException {
            catalog.prime();
            until(() -> reads.size() == schemaNames.size());
        }

        Read read(String schema) {
            return reads.stream().filter(r -> r.schema().equals(schema)).reduce((a, b) -> b).orElseThrow();
        }

        int size() {
            return catalog.loadedTables(null).map(List::size).orElse(-1);
        }

        /** Le proposte di «SELECT * FROM », al più 200 come nell'editor. */
        List<CompletionItem> proposals() {
            String sql = "SELECT * FROM ";
            return new SqlCompleter().complete(sql, sql.length(), SqlFlavor.POSTGRESQL, catalog).stream().limit(200)
                    .map(c -> new CompletionItem(c.label(), c.insertText(), c.kind().name().toLowerCase(Locale.ROOT),
                            "", c.replaceStart(), c.replaceEnd()))
                    .toList();
        }

        boolean opens(List<CompletionItem> items) {
            return CompletionPopup.presentable(false, null, items, catalog.awaitingTables());
        }

        List<String> unknown(String sql) {
            return new SemanticChecker(catalog, n -> false)
                    .check(sql, SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL).facts(sql)).stream()
                    .map(d -> d.args().getFirst()).toList();
        }
    }

    /** La tabella da modificare è quella che il server legge, nello schema che la sessione ha detto. */
    @Test
    void laTabellaDaModificareNonSiSceglePerSomiglianza() throws InterruptedException {
        Fixture f = new Fixture("public", "Public");
        f.open();
        f.read("public").finish("prova", "Prova");
        f.read("Public").finish("prova");
        f.until(() -> !f.catalog.pending());
        TableOrigin scritta = new TableOrigin(null, "public", true, "Prova", false);
        MetaNode letta = f.catalog.table(scritta, IdentifierCase.LOWER).orElseThrow();
        assertEquals("prova", letta.name());
        assertEquals("public", letta.schema());
        assertEquals("Prova", f.catalog.table(new TableOrigin(null, "public", true, "Prova", true),
                IdentifierCase.LOWER).orElseThrow().name());
        assertEquals("Public", f.catalog.table(new TableOrigin(null, "Public", true, "prova", false),
                IdentifierCase.LOWER).orElseThrow().schema());
        assertTrue(f.catalog.table(scritta, IdentifierCase.UNKNOWN).isEmpty(), "non si sa quale delle due");
    }

    /** La prima SELECT di H2 ha già un'origine, ma i nomi possono arrivare dopo le righe. */
    @Test
    void ilPrimoRisultatoRiceveLaTabellaAppenaNeArrivaIlNome() throws InterruptedException {
        Fixture f = new Fixture("PUBLIC", "ALTRO");
        f.open();
        TableOrigin origin = new TableOrigin(null, "PUBLIC", true, "pezzi", false);
        assertTrue(f.catalog.table(origin, IdentifierCase.UNKNOWN).isEmpty());
        List<Optional<MetaNode>> found = new ArrayList<>();
        f.catalog.whenTable(origin, IdentifierCase.UNKNOWN, () -> true, found::add);
        assertTrue(found.isEmpty());

        f.read("PUBLIC").names("PEZZI");
        f.until(() -> !found.isEmpty());
        MetaNode table = found.getFirst().orElseThrow();
        assertEquals("PEZZI", table.name());
        assertEquals("PUBLIC", table.schema());
        assertTrue(f.catalog.pending(), "non aspetta le colonne o gli altri schemi");
        f.read("PUBLIC").finish("PEZZI");
        f.read("ALTRO").finish("PEZZI");
        f.until(() -> !f.catalog.pending());
        assertEquals(1, found.size());
    }

    @Test
    void ilCatalogoArrivatoDopoNonSiApplicaAlRisultatoSuccessivo() throws InterruptedException {
        Fixture f = new Fixture("PUBLIC");
        f.holdRoots = true;
        TableOrigin origin = new TableOrigin(null, "public", false, "pezzi", false);
        AtomicLong result = new AtomicLong(1);
        List<Optional<MetaNode>> old = new ArrayList<>();
        List<Optional<MetaNode>> shown = new ArrayList<>();
        f.catalog.whenTable(origin, IdentifierCase.UNKNOWN, () -> result.get() == 1, old::add);
        f.rootReads.getFirst().complete(schemas("PUBLIC"));
        f.until(() -> !f.reads.isEmpty());
        result.incrementAndGet();
        f.catalog.whenTable(origin, IdentifierCase.UNKNOWN, () -> result.get() == 2, shown::add);
        f.read("PUBLIC").finish("PEZZI");
        f.until(() -> !f.catalog.pending());
        assertTrue(old.isEmpty());
        assertEquals("PEZZI", shown.getFirst().orElseThrow().name());
        assertEquals(1, f.reads.size());
    }

    @Test
    void unNomeAmbiguoOUnCatalogoFallitoNonRendonoModificabileIlRisultato() throws InterruptedException {
        for (boolean fail : List.of(false, true)) {
            Fixture f = new Fixture("PUBLIC");
            f.open();
            List<Optional<MetaNode>> found = new ArrayList<>();
            f.catalog.whenTable(new TableOrigin(null, "PUBLIC", true, "pezzi", false), IdentifierCase.UNKNOWN,
                    () -> true, found::add);
            assertTrue(found.isEmpty());
            if (fail) {
                f.read("PUBLIC").fail();
            } else {
                f.read("PUBLIC").finish("Pezzi", "PEZZI");
            }
            f.until(() -> !f.catalog.pending());
            assertEquals(List.of(Optional.empty()), found);
            assertEquals(1, f.reads.size());
        }
    }

    /** Una cache che scade dopo un minuto, sull'orologio della prova. */
    private static MetadataCache oneMinute(AtomicLong now) {
        return new MetadataCache(now::get, Duration.ofMinutes(1), 8);
    }

    private static List<String> names(CatalogCache catalog) {
        return catalog.tables(null).stream().map(TableRef::name).toList();
    }

    /** Dopo la scadenza la prima richiesta rilegge, una volta, e intanto risponde con ciò che c'è. */
    @Test
    void unaSchedaApertaRileggeCioCheEScaduto() throws InterruptedException {
        AtomicLong now = new AtomicLong();
        Fixture a = new Fixture(oneMinute(now), "public");
        a.open();
        a.read("public").finish("vecchia");
        a.until(() -> !a.catalog.pending());
        now.addAndGet(Duration.ofSeconds(50).toNanos());
        // Una seconda scheda trova la lettura già in memoria: per lei è vecchia di 50 secondi.
        Fixture b = new Fixture(a.shared, "public");
        b.catalog.prime();
        b.until(() -> b.size() == 1 && !b.catalog.pending());
        assertEquals(List.of("vecchia"), names(a.catalog));
        assertEquals(1, a.reads.size(), "non è ancora scaduta");

        now.addAndGet(Duration.ofSeconds(11).toNanos());
        assertEquals(List.of("vecchia"), names(b.catalog));
        assertEquals(1, b.reads.size(), "scaduta anche per chi l'ha avuta dopo");
        assertTrue(b.catalog.pending(), "l'elenco delle proposte aspetta quello nuovo");
        b.catalog.requestMissing(Set.of("public"), 1);
        assertEquals(1, b.reads.size(), "una lettura sola");
        b.read("public").finish("vecchia", "nuova");
        b.until(() -> !b.catalog.pending());
        assertEquals(List.of("vecchia", "nuova"), names(b.catalog));

        // La prima scheda prende la lettura dell'altra, senza tornare al database.
        names(a.catalog);
        a.until(() -> !a.catalog.pending());
        assertEquals(List.of("vecchia", "nuova"), names(a.catalog));
        assertEquals(1, a.reads.size());
        assertEquals(1, b.reads.size());
    }

    @Test
    void lAnalisiFaRileggereCioCheEScaduto() throws InterruptedException {
        AtomicLong now = new AtomicLong();
        Fixture f = new Fixture(oneMinute(now), "public");
        f.open();
        f.read("public").finish("vecchia");
        f.until(() -> !f.catalog.pending());
        f.catalog.requestMissing(Set.of(), 1);
        assertEquals(1, f.reads.size());
        now.addAndGet(Duration.ofSeconds(61).toNanos());
        f.catalog.requestMissing(Set.of(), 1);
        assertEquals(2, f.reads.size());
    }

    @Test
    void seLaRiletturaFallisceRestaCioCheCeraESiRiprova() throws InterruptedException {
        AtomicLong now = new AtomicLong();
        Fixture f = new Fixture(oneMinute(now), "public");
        f.open();
        f.read("public").finish("vecchia");
        f.until(() -> !f.catalog.pending());
        now.addAndGet(Duration.ofSeconds(61).toNanos());
        names(f.catalog);
        f.read("public").fail();
        f.until(() -> f.failures == 1);
        assertEquals(2, f.reads.size());
        assertEquals(List.of("vecchia"), names(f.catalog));
        assertEquals(3, f.reads.size(), "la richiesta dopo riprova");
        f.read("public").finish("nuova");
        f.until(() -> !f.catalog.pending());
        assertEquals(List.of("nuova"), names(f.catalog));
        assertEquals(3, f.reads.size());
    }

    @Test
    void ancheLElencoDegliSchemiScade() throws InterruptedException {
        AtomicLong now = new AtomicLong();
        Fixture f = new Fixture(oneMinute(now), "public");
        f.open();
        f.read("public").finish("a");
        f.until(() -> !f.catalog.pending());
        f.holdRoots = true;
        assertEquals(List.of("public"), f.catalog.schemas());
        assertEquals(0, f.rootReads.size());
        now.addAndGet(Duration.ofSeconds(61).toNanos());
        assertEquals(List.of("public"), f.catalog.schemas());
        assertEquals(1, f.rootReads.size());
        f.rootReads.getFirst().completeExceptionally(new IllegalStateException("rete"));
        f.until(() -> f.failures == 1);
        assertEquals(List.of("public"), f.catalog.schemas());
        assertEquals(2, f.rootReads.size(), "la richiesta dopo riprova");
        f.rootReads.getLast().complete(schemas("public", "nuovo"));
        f.until(() -> f.catalog.schemas().size() == 2);
        assertEquals(List.of("public", "nuovo"), f.catalog.schemas());
        assertEquals(2, f.rootReads.size());
    }

    private static String[] tables(int count) {
        return IntStream.range(0, count).mapToObj(i -> "t" + i).toArray(String[]::new);
    }

    @Test
    void lElencoAspettaLeTabelleEConLaLetturaFallitaMostraGliSchemi() throws InterruptedException {
        for (int count : new int[] {10, 5001}) {
            Fixture f = new Fixture("public");
            f.open();
            List<CompletionItem> early = f.proposals();
            assertEquals(List.of("public"), early.stream().map(CompletionItem::label).toList());
            assertFalse(f.opens(early), "i soli schemi non si aprono");
            f.read("public").names(tables(count));
            f.until(() -> f.size() == count);
            List<CompletionItem> withNames = f.proposals();
            assertTrue(withNames.stream().anyMatch(i -> i.kind().equals("table")));
            assertTrue(f.opens(withNames));
            assertEquals(1, f.reads.size());

            Fixture broken = new Fixture("public");
            List<List<CompletionItem>> shown = new ArrayList<>();
            broken.onFailure = () -> {
                List<CompletionItem> items = broken.proposals();
                assertTrue(broken.opens(items));
                shown.add(items);
            };
            broken.open();
            broken.read("public").fail();
            broken.until(() -> broken.failures == 1);
            assertEquals(List.of("public"), shown.getFirst().stream().map(CompletionItem::label).toList());
            assertEquals(1, broken.reads.size(), "l'elenco dopo il fallimento non fa ripartire la lettura");
        }
    }

    @Test
    void unaLetturaSuperataNonSegnaLoSchemaIntero() throws InterruptedException {
        Fixture f = new Fixture("public");
        f.open();
        f.read("public").names("a");
        f.until(() -> f.size() == 1);
        Read old = f.read("public");
        f.shared.invalidate();
        old.finish("a");
        f.until(() -> f.reads.size() == 2);
        assertTrue(f.catalog.namesOnly(null));
        assertTrue(f.catalog.loadedColumns(new TableRef("public", "a", TableRef.Kind.TABLE)).isEmpty());
        f.read("public").names("a", "nuova");
        f.until(() -> f.size() == 2);
        assertTrue(f.catalog.namesOnly(null));
        f.read("public").finish("a", "nuova");
        f.until(() -> !f.catalog.namesOnly(null));
        assertEquals(2, f.size());
    }

    @Test
    void lAnalisiRiprovaUnaVoltaPerTestoSeRestanoISoliNomi() throws InterruptedException {
        Fixture f = new Fixture("public");
        f.catalog.requestMissing(Set.of(), 1);
        f.until(() -> f.reads.size() == 1);
        f.read("public").names("a");
        f.until(() -> f.size() == 1);
        f.read("public").fail();
        f.until(() -> f.failures == 1);
        // L'analisi rifatta per il fallimento: una richiesta, e non due mentre è in volo.
        f.catalog.requestMissing(Set.of("public"), 1);
        f.catalog.requestMissing(Set.of("PUBLIC"), 1);
        assertEquals(2, f.reads.size());
        int loaded = f.loaded;
        f.read("public").names("a");
        f.read("public").fail();
        f.until(() -> f.failures == 2);
        assertEquals(loaded, f.loaded, "gli stessi nomi non fanno rifare l'analisi");
        f.catalog.requestMissing(Set.of(), 1);
        assertEquals(2, f.reads.size(), "con lo stesso testo non si riprova ancora");
        f.catalog.requestMissing(Set.of(), 2);
        assertEquals(3, f.reads.size());
        f.read("public").finish("a");
        f.until(() -> !f.catalog.namesOnly(null));
        f.catalog.requestMissing(Set.of(), 3);
        assertEquals(3, f.reads.size());
    }

    @Test
    void unNomeSenzaSchemaSiSegnalaSoloALetturaFinita() throws InterruptedException {
        Fixture f = new Fixture("public", "altro");
        f.open();
        f.read("public").names("clienti");
        f.until(() -> f.size() == 1);
        assertEquals(List.of(), f.unknown("SELECT * FROM fatture"));
        assertEquals(List.of(), f.unknown("SELECT * FROM nonesiste"));
        long before = f.catalog.revision();
        f.read("public").finish("clienti");
        f.read("altro").finish("fatture");
        f.until(() -> !f.catalog.pending());
        assertTrue(f.catalog.revision() > before);
        assertEquals(List.of(), f.unknown("SELECT * FROM fatture"));
        assertEquals(List.of("nonesiste"), f.unknown("SELECT * FROM nonesiste"));

        // «public» ai soli nomi e l'altro schema non letto: non si sa.
        Fixture broken = new Fixture("public", "altro");
        broken.open();
        broken.read("public").names("clienti");
        broken.until(() -> broken.size() == 1);
        broken.read("public").fail();
        broken.read("altro").fail();
        broken.until(() -> broken.failures == 2);
        assertEquals(List.of(), broken.unknown("SELECT * FROM fatture"));
    }

    @Test
    void unInvalidazioneRileggeAncheGliSchemiInVolo() throws InterruptedException {
        String[] names = {"public", "a", "b", "c"};
        for (boolean noticedByAnOldRead : new boolean[] {true, false}) {
            Fixture f = new Fixture(names);
            f.open();
            List<Read> old = List.copyOf(f.reads);
            f.shared.invalidate();
            if (noticedByAnOldRead) {
                f.read("public").finish("vecchia");
                f.until(() -> f.reads.size() == 8);
            } else {
                f.catalog.prime();
            }
            assertEquals(8, f.reads.size());
            assertEquals("public", f.reads.get(4).schema(), "lo schema predefinito per primo");
            assertTrue(f.catalog.pending());
            assertTrue(f.catalog.tablesIncomplete());
            assertEquals(List.of(), f.unknown("SELECT * FROM c.t_c"));
            old.forEach(r -> r.finish("vecchia"));
            for (Read r : List.copyOf(f.reads.subList(4, 8))) {
                r.finish("t_" + r.schema());
            }
            f.until(() -> !f.catalog.pending());
            assertEquals(8, f.reads.size(), "nessuna lettura doppia");
            for (String schema : names) {
                assertEquals(List.of("t_" + schema),
                        f.catalog.loadedTables(schema).orElseThrow().stream().map(TableRef::name).toList());
            }
            assertEquals(List.of(), f.unknown("SELECT * FROM c.t_c"));
        }
    }

    @Test
    void laVecchiaLetturaCheFinisceUltimaRifaLAnalisi() throws InterruptedException {
        for (boolean oldFails : new boolean[] {false, true}) {
            Fixture f = new Fixture("public");
            f.open();
            Read old = f.read("public");
            f.shared.invalidate();
            f.catalog.prime();
            f.read("public").finish("a");
            f.until(() -> f.size() == 1);
            assertEquals(List.of(), f.unknown("SELECT * FROM nonesiste"), "la vecchia è ancora in volo");
            int loaded = f.loaded;
            if (oldFails) {
                old.fail();
            } else {
                old.finish("vecchia");
            }
            f.until(() -> !f.catalog.pending());
            assertTrue(f.loaded > loaded);
            assertEquals(0, f.failures);
            assertEquals(2, f.reads.size());
            assertEquals(List.of("nonesiste"), f.unknown("SELECT * FROM nonesiste"));
        }
    }

    @Test
    void unElencoDegliSchemiSuperatoNonContaPiu() throws InterruptedException {
        Fixture f = new Fixture("public");
        f.holdRoots = true;
        f.catalog.prime();
        f.shared.invalidate();
        f.catalog.prime();
        assertEquals(2, f.rootReads.size());
        f.rootReads.get(1).complete(schemas("public", "nuovo"));
        f.until(() -> f.reads.size() == 2);
        f.rootReads.get(0).complete(schemas("public", "tolto"));
        while (!f.ui.isEmpty()) {
            f.ui.take().run();
        }
        assertEquals(List.of("public", "nuovo"), f.catalog.schemas());
        assertEquals(2, f.reads.size());
    }
}
