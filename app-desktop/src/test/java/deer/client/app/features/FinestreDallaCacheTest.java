package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataCache;
import deer.client.engine.MetadataService;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Le finestre che non sono il navigator leggono elenchi e schemi dalla cache
 * dei metadati del profilo: una seconda apertura non torna al database,
 * e ciò che il navigator ha già letto vale anche per loro. Su SQLite vero,
 * contando le letture.
 */
class FinestreDallaCacheTest {

    private static DatabaseSession open(Path dir) throws Exception {
        ConnectionProfile profile = new ConnectionProfile("s", "sqlite", "sqlite", "", 0,
                dir.resolve("c.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        DatabaseSession s = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        s.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT)", ExecutionOptions.DEFAULT).join();
        s.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti (id))",
                ExecutionOptions.DEFAULT).join();
        s.execute("CREATE VIEW grandi AS SELECT * FROM clienti WHERE id > 10", ExecutionOptions.DEFAULT).join();
        return s;
    }

    private static List<String> search(MetadataCache cache, DatabaseSession s, String text) throws Exception {
        List<String> names = new ArrayList<>();
        SearchQuery query = new SearchQuery(text, EnumSet.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.COLUMN), false,
                0);
        CatalogWalk.run(s.profile(), MetadataSearchProvider.source(cache, s.metadata()), query,
                new SearchProvider.Sink() {
                    @Override
                    public boolean accept(SearchHit hit) {
                        names.add(hit.node().name());
                        return true;
                    }

                    @Override
                    public boolean cancelled() {
                        return false;
                    }
                });
        return names;
    }

    @Test
    void leColonneSiCercanoAncheNelleVisteESiAprono(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            s.execute("CREATE VIEW elenco AS SELECT id AS codice_vista FROM clienti", ExecutionOptions.DEFAULT)
                    .join();
            List<MetaNode> opened = new ArrayList<>();
            SearchQuery query = new SearchQuery("codice*", EnumSet.of(MetaKind.VIEW, MetaKind.COLUMN), false, 0);
            CatalogWalk.run(s.profile(), MetadataSearchProvider.source(new MetadataCache(), s.metadata()), query,
                    new SearchProvider.Sink() {
                        @Override
                        public boolean accept(SearchHit hit) {
                            assertEquals("codice_vista", hit.name());
                            return opened.add(hit.target());
                        }

                        @Override
                        public boolean cancelled() {
                            return false;
                        }
                    });
            assertEquals(1, opened.size());
            assertEquals("elenco", opened.getFirst().name());
            // Come tabella avrebbe le pagine sbagliate, e righe che non si possono salvare.
            assertEquals(MetaKind.VIEW, opened.getFirst().kind());
        }
    }

    @Test
    void laSecondaRicercaNonRileggeIlCatalogo(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            MetadataCache cache = new MetadataCache();
            List<String> first = search(cache, s, "client");
            assertTrue(first.contains("clienti") && first.contains("cliente_id"), first.toString());
            int nodeReads = cache.nodeReads();
            int schemaReads = cache.reads();
            assertTrue(nodeReads > 0 && schemaReads == 1, nodeReads + " liste, " + schemaReads + " schemi");

            assertEquals(List.of("grandi"), search(cache, s, "grand"));
            assertEquals(nodeReads, cache.nodeReads(), "la seconda ricerca ha riletto liste di nodi");
            assertEquals(schemaReads, cache.reads(), "la seconda ricerca ha riletto lo schema");
        }
    }

    @Test
    void laRicercaUsaCioCheIlNavigatorHaGiaLetto(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            MetadataCache cache = new MetadataCache();
            MetadataService md = s.metadata();
            // Ciò che fa il navigator: le radici, poi la cartella delle tabelle e quella delle viste.
            for (MetaNode root : cache.roots(md).join()) {
                if (root.kind() == MetaKind.FOLDER
                        && (root.folderOf() == MetaKind.TABLE || root.folderOf() == MetaKind.VIEW)) {
                    cache.children(md, root).join();
                }
            }
            int afterNavigator = cache.nodeReads();
            assertEquals(3, afterNavigator);

            SearchQuery query = new SearchQuery("ordini", EnumSet.of(MetaKind.TABLE, MetaKind.VIEW), false, 0);
            List<String> names = new ArrayList<>();
            CatalogWalk.run(s.profile(), MetadataSearchProvider.source(cache, md), query, new SearchProvider.Sink() {
                @Override
                public boolean accept(SearchHit hit) {
                    names.add(hit.node().name());
                    return true;
                }

                @Override
                public boolean cancelled() {
                    return false;
                }
            });
            assertEquals(List.of("ordini"), names);
            assertEquals(afterNavigator, cache.nodeReads(), "la ricerca ha riletto ciò che il navigator aveva già");
        }
    }

    @Test
    void leCartelleStandardSonoGliStessiNodiDelNavigator(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            MetadataCache cache = new MetadataCache();
            MetadataService md = s.metadata();
            List<MetaNode> roots = cache.roots(md).join();
            assertTrue(roots.contains(MetadataService.tablesFolder(null, null)), roots.toString());
            assertTrue(roots.contains(MetadataService.viewsFolder(null, null)), roots.toString());
            MetaNode navigatorFolder = roots.stream().filter(n -> n.folderOf() == MetaKind.TABLE).findFirst()
                    .orElseThrow();
            List<MetaNode> fromNavigator = cache.children(md, navigatorFolder).join();
            int reads = cache.nodeReads();
            // Ciò che fa la matrice dei privilegi: chiede le tabelle con il nodo della cartella standard.
            assertSame(fromNavigator, cache.children(md, MetadataService.tablesFolder(null, null)).join());
            assertEquals(reads, cache.nodeReads());
        }
    }

    @Test
    void gliSchemiDelConfrontoSiLeggonoUnaVoltaEDiNuovoDopoUnInvalidazione(@TempDir Path dir) throws Exception {
        try (DatabaseSession s = open(dir)) {
            MetadataCache cache = new MetadataCache();
            List<SchemaCompareView.SchemaRef> first = SchemaCompareView.schemas(cache, s.metadata()).join();
            assertEquals(List.of(new SchemaCompareView.SchemaRef(null, null)), first);
            assertEquals(1, cache.nodeReads());
            assertEquals(first, SchemaCompareView.schemas(cache, s.metadata()).join());
            assertEquals(1, cache.nodeReads(), "la seconda finestra ha riletto gli schemi");
            // Un DDL eseguito da Deer Client svuota la cache: la finestra aperta dopo rilegge.
            cache.invalidate();
            SchemaCompareView.schemas(cache, s.metadata()).join();
            assertEquals(2, cache.nodeReads());
        }
    }
}
