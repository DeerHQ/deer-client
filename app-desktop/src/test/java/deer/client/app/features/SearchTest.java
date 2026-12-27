package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SearchTest {
    private static final ConnectionProfile PROFILE = ConnectionProfile.create("Prova", "sqlite");

    @Test
    void senzaJollySiCercaDentroIlNome() {
        WildcardPattern p = WildcardPattern.compile("ord", false);
        assertTrue(p.matches("ORDINI"));
        assertTrue(p.matches("righe_ordine"));
        assertFalse(p.matches("clienti"));
    }

    @Test
    void conIJollyIlNomeDeveCorrispondereTutto() {
        WildcardPattern p = WildcardPattern.compile("cli*", false);
        assertTrue(p.matches("clienti"));
        assertFalse(p.matches("ex_clienti"));
        assertTrue(WildcardPattern.compile("?d", false).matches("id"));
        assertFalse(WildcardPattern.compile("?d", false).matches("uid"));
    }

    @Test
    void iCaratteriSpecialiDelleRegexSonoLetterali() {
        assertTrue(WildcardPattern.compile("a.b", false).matches("xa.by"));
        assertFalse(WildcardPattern.compile("a.b", false).matches("axb"));
        assertTrue(WildcardPattern.compile("t[1]*", false).matches("t[1]_x"));
    }

    @Test
    void leMaiuscoleContanoSoloSeRichiesto() {
        assertFalse(WildcardPattern.compile("Cli*", true).matches("clienti"));
        assertTrue(WildcardPattern.compile("Cli*", false).matches("clienti"));
        assertTrue(WildcardPattern.compile("", false).matches("qualsiasi"));
    }

    /** Un catalogo finto: uno schema con tabelle, viste e procedure; le colonne da schemaModel. */
    private static final class FakeCatalog implements CatalogWalk.Source {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public List<MetaNode> roots() {
            calls.incrementAndGet();
            return List.of(new MetaNode(MetaKind.SCHEMA, "app", null, "app", null, null, "", false));
        }

        @Override
        public List<MetaNode> children(MetaNode parent) {
            calls.incrementAndGet();
            return switch (parent.kind()) {
                case SCHEMA -> List.of(MetaNode.folder(MetaKind.TABLE, "Tabelle", null, "app", null),
                        MetaNode.folder(MetaKind.VIEW, "Viste", null, "app", null),
                        MetaNode.folder(MetaKind.MATERIALIZED_VIEW, "Viste materializzate", null, "app", null),
                        MetaNode.folder(MetaKind.PROCEDURE, "Procedure", null, "app", null));
                case FOLDER -> switch (parent.folderOf()) {
                    case TABLE -> List.of(node(MetaKind.TABLE, "clienti"), node(MetaKind.TABLE, "ordini"));
                    case VIEW -> List.of(node(MetaKind.VIEW, "totali_clienti"));
                    case MATERIALIZED_VIEW -> List.of(node(MetaKind.VIEW, "riepilogo_mensile"));
                    case PROCEDURE -> List.of(node(MetaKind.FUNCTION, "conta_clienti"));
                    default -> List.of();
                };
                default -> List.of();
            };
        }

        @Override
        public List<TableInfo> schemaModel(String catalog, String schema) {
            calls.incrementAndGet();
            return List.of(Fixtures.clienti(schema), Fixtures.ordini(schema));
        }

        private static MetaNode node(MetaKind kind, String name) {
            return new MetaNode(kind, name, null, "app", null, null, "", true);
        }
    }

    private static List<SearchHit> run(SearchQuery query, CatalogWalk.Source source) throws Exception {
        List<SearchHit> hits = new ArrayList<>();
        CatalogWalk.run(PROFILE, source, query, new SearchProvider.Sink() {
            @Override
            public boolean accept(SearchHit hit) {
                hits.add(hit);
                return hits.size() < query.limit();
            }

            @Override
            public boolean cancelled() {
                return false;
            }
        });
        return hits;
    }

    @Test
    void trovaTabelleVisteProcedureEColonneDeiTipiScelti() throws Exception {
        SearchQuery all = new SearchQuery("client", EnumSet.of(MetaKind.TABLE, MetaKind.VIEW, MetaKind.COLUMN,
                MetaKind.PROCEDURE), false, 100);
        List<SearchHit> hits = run(all, new FakeCatalog());
        assertEquals(List.of("clienti", "cliente_id", "totali_clienti", "conta_clienti"),
                hits.stream().map(SearchHit::name).toList());
        SearchHit column = hits.get(1);
        assertEquals(MetaKind.COLUMN, column.kind());
        assertEquals("ordini", column.tableName());
        assertEquals("app", column.container());
        assertEquals("Prova", column.connectionName());

        assertEquals(List.of("riepilogo_mensile"), run(new SearchQuery("riepilogo", Set.of(MetaKind.VIEW), false, 100),
                new FakeCatalog()).stream().map(SearchHit::name).toList());

        List<SearchHit> tablesOnly = run(new SearchQuery("client", Set.of(MetaKind.TABLE), false, 100),
                new FakeCatalog());
        assertEquals(List.of("clienti"), tablesOnly.stream().map(SearchHit::name).toList());
    }

    @Test
    void ilLimiteFermaLaRicerca() throws Exception {
        FakeCatalog catalog = new FakeCatalog();
        List<SearchHit> hits = run(new SearchQuery("*", EnumSet.of(MetaKind.TABLE, MetaKind.COLUMN), false, 1),
                catalog);
        assertEquals(1, hits.size());
        // Fermata alla prima tabella: lo schema per le colonne non si legge.
        assertEquals(3, catalog.calls.get());
    }

    @Test
    void unaRicercaAnnullataNonLeggeAltro() throws Exception {
        FakeCatalog catalog = new FakeCatalog();
        List<SearchHit> hits = new ArrayList<>();
        CatalogWalk.run(PROFILE, catalog, new SearchQuery("*", Set.of(MetaKind.TABLE), false, 0),
                new SearchProvider.Sink() {
                    @Override
                    public boolean accept(SearchHit hit) {
                        hits.add(hit);
                        return true;
                    }

                    @Override
                    public boolean cancelled() {
                        return true;
                    }
                });
        assertEquals(List.of(), hits);
        assertEquals(1, catalog.calls.get());
    }
}
