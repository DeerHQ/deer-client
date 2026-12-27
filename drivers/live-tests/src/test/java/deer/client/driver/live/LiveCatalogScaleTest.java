package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Il navigator e il catalogo su uno schema con molte tabelle: 10.000
 * di norma (meno sui motori lenti, {@link LiveEngine#scaleTables}), oppure
 * {@code DEER_LIVE_TABLES}. Misura la lista delle tabelle
 * che il navigator chiede aprendo la cartella (a freddo e a caldo) e il
 * modello dello schema che legge il completamento, la prima volta e dalla
 * cache del profilo. Dove il plugin leggeva le chiavi una tabella alla volta,
 * misura anche il modello letto così con le chiamate JDBC, cioè com'era prima
 * della lettura in blocco, e controlla che i due siano uguali. Scrive righe
 * {@code MISURA catalogo ...}.
 */
@Tag(LiveEngine.TAG)
class LiveCatalogScaleTest {
    private static final String SCHEMA = "dc_scala";
    /** Tabelle create o tolte in un'istruzione: oltre, PostgreSQL finisce i lock di una transazione. */
    private static final int BATCH = 500;
    private static final int WARM_RUNS = 5;

    @Test
    void laListaDelleTabelleEIlCatalogoReggonoMoltissimeTabelle() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.scales(), "la prova non sa creare migliaia di tabelle su questo motore");
        int tables = tables(engine);
        String catalog = engine.scaleCatalog(SCHEMA);
        String schema = engine.scaleSchema(SCHEMA);
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            drop(engine, s);
            s.execute(engine.createScaleContainer(SCHEMA), ExecutionOptions.DEFAULT).join();
            try {
                double[] create = new double[1];
                timed(create, () -> {
                    for (int from = 0; from < tables; from += BATCH) {
                        for (String sql : engine.createScaleTables(SCHEMA, from, Math.min(tables, from + BATCH))) {
                            s.execute(sql, ExecutionOptions.DEFAULT).join();
                        }
                    }
                    return null;
                });
                print("creazione", tables, create[0]);
                MetadataService md = s.metadata();
                MetaNode folder = MetadataService.tablesFolder(catalog, schema);

                double[] cold = new double[1];
                List<MetaNode> first = timed(cold, () -> md.children(folder).join());
                assertEquals(tables, first.stream().filter(n -> n.kind() == MetaKind.TABLE).count());
                double[] warm = new double[WARM_RUNS];
                for (int i = 0; i < WARM_RUNS; i++) {
                    double[] one = new double[1];
                    timed(one, () -> md.children(folder).join());
                    warm[i] = one[0];
                }
                Arrays.sort(warm);
                print("navigator-freddo", tables, cold[0]);
                print("navigator-caldo-mediana", tables, warm[WARM_RUNS / 2]);
                print("navigator-caldo-massimo", tables, warm[WARM_RUNS - 1]);

                MetadataCache cache = new MetadataCache();
                double[] model = new double[1];
                long start = System.nanoTime();
                double[] names = {Double.NaN};
                List<TableInfo> infos = timed(model, () -> cache.schemaModel(catalog, schema,
                        onTables -> md.schemaModelWithViews(catalog, schema, t -> {
                            names[0] = (System.nanoTime() - start) / 1e6;
                            onTables.accept(t);
                        }), t -> { }).join());
                assertEquals(tables, infos.size());
                double[] again = new double[1];
                timed(again, () -> cache.schemaModel(md, catalog, schema).join());
                print("nomi-per-il-completamento", tables, names[0]);
                print("modello-schema", tables, model[0]);
                print("modello-schema-dalla-cache", tables, again[0]);
                assertEquals(1, cache.reads());
                if (engine.keysWereReadByTable() && tables > engine.byTableLimit()) {
                    System.out.println("MISURA catalogo modello-schema-per-tabella saltata: oltre "
                            + engine.byTableLimit() + " tabelle su questo motore");
                } else if (engine.keysWereReadByTable()) {
                    double[] byTable = new double[1];
                    List<TableInfo> before = timed(byTable,
                            () -> md.read(c -> JdbcMetadata.schemaModel(c, catalog, schema, false)).join());
                    print("modello-schema-per-tabella", tables, byTable[0]);
                    double[] repeated = new double[1];
                    List<TableInfo> after = timed(repeated, () -> md.schemaModel(catalog, schema).join());
                    print("modello-schema-ripetuto", tables, repeated[0]);
                    assertEquals(before, after, "il modello letto in blocco non è quello letto per tabella");
                    assertEquals(before, infos, "il modello letto in blocco non è quello letto per tabella");
                }
                parts(md, catalog, schema, engine.driverReadsKeysBySchema());
                for (int rtt : engine.networked() ? latencies() : List.<Integer>of()) {
                    withLatency(engine, catalog, schema, tables, rtt);
                }
            } finally {
                drop(engine, s);
            }
        }
    }

    /** Il tempo di ciascuna lettura JDBC per schema del modello. */
    private static void parts(MetadataService md, String catalog, String schema, boolean keys) {
        md.read(c -> {
            java.sql.DatabaseMetaData m = c.getMetaData();
            List<String> names = keys ? List.of("getTables", "getColumns", "getPrimaryKeys", "getImportedKeys")
                    : List.of("getTables", "getColumns");
            for (String name : names) {
                long start = System.nanoTime();
                int rows = 0;
                try (java.sql.ResultSet rs = switch (name) {
                    case "getTables" -> m.getTables(catalog, schema, "%", null);
                    case "getColumns" -> m.getColumns(catalog, schema, "%", "%");
                    case "getPrimaryKeys" -> m.getPrimaryKeys(catalog, schema, null);
                    default -> m.getImportedKeys(catalog, schema, null);
                }) {
                    while (rs.next()) {
                        rows++;
                    }
                }
                System.out.println(String.format(Locale.ROOT, "MISURA catalogo-parte %s righe=%d ms=%.1f", name,
                        rows, (System.nanoTime() - start) / 1e6));
            }
            return null;
        }).join();
    }

    /**
     * Il percorso del navigator e del completamento dietro un proxy con la
     * latenza {@code rtt} che conta i viaggi ({@link CountingLatencyProxy}),
     * su una sessione nuova e una cache vuota, come all'apertura della
     * connessione: apertura della connessione dei metadati, radici, cartelle dello schema, lista delle tabelle (la
     * prima lista che mostra le tabelle), una tabella aperta, poi il modello
     * dello schema del completamento. Controlla che i viaggi non crescano
     * con le tabelle.
     */
    private static void withLatency(LiveEngine engine, String catalog, String schema, int tables, int rtt)
            throws Exception {
        try (var proxy = new CountingLatencyProxy(engine.host(), engine.port(), rtt)) {
            var p = engine.profile().withEndpoint("127.0.0.1", proxy.port());
            var before = proxy.counters();
            long start = System.nanoTime();
            try (DatabaseSession s = engine.open(p)) {
                trips("apertura-sessione", tables, rtt, proxy, before, start);
                MetadataService md = s.metadata();
                MetadataCache cache = new MetadataCache();
                // Come dopo la connessione nell'applicazione (SessionManager): la connessione dei metadati si apre
                // subito. Il navigator, se arriva prima, aspetta la stessa apertura sullo stesso thread.
                step("connessione-metadati", tables, rtt, proxy, () -> md.warmUp().join());
                long navStart = System.nanoTime();
                var navBefore = proxy.counters();
                List<MetaNode> roots = step("navigator-radici", tables, rtt, proxy, () -> cache.roots(md).join());
                MetaNode container = roots.stream()
                        .filter(n -> (n.kind() == MetaKind.SCHEMA && n.name().equalsIgnoreCase(String.valueOf(schema)))
                                || (n.kind() == MetaKind.CATALOG && n.name().equalsIgnoreCase(String.valueOf(catalog))))
                        .findFirst().orElseThrow(() -> new AssertionError("le radici non mostrano " + SCHEMA));
                List<MetaNode> folders = step("navigator-schema", tables, rtt, proxy,
                        () -> cache.children(md, container).join());
                MetaNode folder = folders.stream()
                        .filter(n -> n.kind() == MetaKind.FOLDER && n.folderOf() == MetaKind.TABLE && n.table() == null)
                        .findFirst().orElseThrow();
                List<MetaNode> list = step("navigator-tabelle", tables, rtt, proxy,
                        () -> cache.children(md, folder).join());
                assertEquals(tables, list.stream().filter(n -> n.kind() == MetaKind.TABLE).count());
                var nav = proxy.counters().minus(navBefore);
                double navMs = (System.nanoTime() - navStart) / 1e6;
                System.out.println(String.format(Locale.ROOT,
                        "MISURA latenza navigator-fino-alle-tabelle tabelle=%d rtt=%d viaggi=%d ms=%.1f", tables,
                        rtt, nav.trips(), navMs));
                MetaNode table = list.getFirst();
                List<MetaNode> tableFolders = step("navigator-una-tabella", tables, rtt, proxy,
                        () -> cache.children(md, table).join());
                MetaNode columns = tableFolders.stream().filter(n -> n.folderOf() == MetaKind.COLUMN).findFirst()
                        .orElseThrow();
                step("navigator-colonne", tables, rtt, proxy, () -> cache.children(md, columns).join());
                step("navigator-tabelle-ripetuta", tables, rtt, proxy, () -> md.children(folder).join());
                var modelBefore = proxy.counters();
                List<TableInfo> model = step("completamento-modello-schema", tables, rtt, proxy,
                        () -> cache.schemaModel(md, catalog, schema).join());
                assertEquals(tables, model.size());
                long modelTrips = proxy.counters().minus(modelBefore).trips();
                // Una lettura per tabella o per nodo farebbe almeno un viaggio per tabella. Una lettura in
                // blocco ne fa uno per gruppo di righe: Oracle, per esempio, 45 per la lista e 200 per il
                // modello con 10.000 tabelle.
                int limit = Math.max(50, tables / 20);
                assertTrue(nav.trips() < limit, "il navigator fino alle tabelle costa " + nav.trips() + " viaggi");
                assertTrue(modelTrips < limit, "il modello dello schema costa " + modelTrips + " viaggi");
            }
        }
    }

    private static <T> T step(String what, int tables, int rtt, CountingLatencyProxy proxy, Callable<T> work)
            throws Exception {
        var before = proxy.counters();
        long start = System.nanoTime();
        T result = work.call();
        trips(what, tables, rtt, proxy, before, start);
        return result;
    }

    private static void trips(String what, int tables, int rtt, CountingLatencyProxy proxy,
            CountingLatencyProxy.Counters before, long start) {
        double ms = (System.nanoTime() - start) / 1e6;
        var diff = proxy.counters().minus(before);
        System.out.println(String.format(Locale.ROOT, "MISURA latenza %s tabelle=%d rtt=%d viaggi=%d byte=%d ms=%.1f",
                what, tables, rtt, diff.trips(), diff.bytesDown(), ms));
    }

    /** Le latenze della prova con il proxy, da {@code DEER_LIVE_CATALOG_RTT} (per esempio «20,80»); vuote di norma. */
    private static List<Integer> latencies() {
        String v = System.getenv("DEER_LIVE_CATALOG_RTT");
        if (v == null || v.isBlank()) {
            return List.of();
        }
        return Arrays.stream(v.split(",")).map(String::strip).filter(x -> !x.isEmpty()).map(Integer::parseInt)
                .toList();
    }

    private static int tables(LiveEngine engine) {
        String v = System.getenv("DEER_LIVE_TABLES");
        return v == null || v.isBlank() ? engine.scaleTables() : Integer.parseInt(v.strip());
    }

    private static void drop(LiveEngine engine, DatabaseSession s) {
        for (String sql : engine.dropScaleContainer(SCHEMA, BATCH)) {
            LiveEngine.attempt(s, sql);
        }
    }

    private static <T> T timed(double[] ms, Callable<T> work) throws Exception {
        long start = System.nanoTime();
        T result = work.call();
        ms[0] = (System.nanoTime() - start) / 1e6;
        return result;
    }

    private static void print(String what, int tables, double ms) {
        System.out.println(String.format(Locale.ROOT, "MISURA catalogo %s tabelle=%d ms=%.1f", what, tables, ms));
    }
}
