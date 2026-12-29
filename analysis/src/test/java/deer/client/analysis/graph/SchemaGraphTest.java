package deer.client.analysis.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchemaGraphTest {
    static TableInfo table(String name, List<String> pk, ForeignKeyDef... fks) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "s", null, null, "", false),
                List.<ColumnDef>of(), pk, List.of(fks), List.<IndexDef>of(), "");
    }

    static ForeignKeyDef fk(String column, String refTable) {
        return new ForeignKeyDef("fk_" + column, List.of(column), null, refTable, List.of("id"), null, null);
    }

    /**
     * paesi ← clienti ← ordini; prodotti → fornitori → paesi; righe → ordini, prodotti; resi → ordini,
     * clienti; log senza chiavi.
     */
    static SchemaGraph negozio(List<Link> virtual) {
        return new SchemaGraph(List.of(
                table("paesi", List.of("id")),
                table("clienti", List.of("id"), fk("paese_id", "paesi")),
                table("ordini", List.of("id"), fk("cliente_id", "clienti")),
                table("fornitori", List.of("id"), fk("paese_id", "paesi")),
                table("prodotti", List.of("id"), fk("fornitore_id", "fornitori")),
                table("righe", List.of(), fk("ordine_id", "ordini"), fk("prodotto_id", "prodotti")),
                table("resi", List.of("id"), fk("ordine_id", "ordini"), fk("cliente_id", "clienti")),
                table("log", List.of())), virtual);
    }

    private static TableKey k(String name) {
        return new TableKey(null, "s", name);
    }

    @Test
    void ilPercorsoPiuCortoVieneDallaChiaveEsternaInEntrambeLeDirezioni() {
        SchemaGraph g = negozio(List.of());
        List<List<SchemaGraph.Step>> paths = g.paths(k("ordini"), k("paesi"), 5, 6);
        assertEquals("s.ordini → s.clienti → s.paesi", g.chain(paths.getFirst()));
        assertEquals("s.ordini ← s.resi → s.clienti → s.paesi", g.chain(paths.get(1)));
        assertEquals("s.ordini ← s.righe → s.prodotti → s.fornitori → s.paesi", g.chain(paths.get(2)));
        assertEquals(3, paths.size());
        // Al contrario le frecce si girano.
        assertEquals("s.paesi ← s.clienti ← s.ordini",
                g.chain(g.paths(k("paesi"), k("ordini"), 1, 6).getFirst()));
    }

    @Test
    void tabelleNonCollegateNonHannoPercorsi() {
        SchemaGraph g = negozio(List.of());
        assertEquals(List.of(), g.paths(k("log"), k("ordini"), 5, 6));
        assertEquals(List.of(), g.paths(k("ordini"), k("ordini"), 5, 6));
        assertEquals(List.of(), g.paths(k("ordini"), k("nessuna"), 5, 6));
        // Con un massimo di passi troppo basso il percorso lungo resta fuori.
        assertEquals(1, g.paths(k("ordini"), k("paesi"), 5, 2).size());
    }

    @Test
    void leChiaviVirtualiAggiungonoPercorsiEDopoQuelleVere() {
        Link virtual = new Link("", k("log"), List.of("ordine_id"), k("ordini"), List.of("id"), true);
        SchemaGraph g = negozio(List.of(virtual));
        List<List<SchemaGraph.Step>> paths = g.paths(k("log"), k("clienti"), 5, 6);
        assertEquals("s.log → s.ordini (virtuale) → s.clienti", g.chain(paths.getFirst()));
    }

    @Test
    void leTabellePiuCollegateESenzaChiavi() {
        SchemaGraph g = negozio(List.of());
        List<SchemaGraph.Degree> hubs = g.hubs(3);
        assertEquals(List.of("clienti", "ordini", "fornitori"), hubs.stream().map(d -> d.table().name()).toList());
        assertEquals(2, hubs.getFirst().incoming());
        assertEquals(List.of(k("righe"), k("log")), g.withoutPrimaryKey());
        assertEquals(List.of(k("log")), g.keyless());
        assertTrue(g.degrees().stream().filter(d -> d.table().name().equals("righe")).findFirst().orElseThrow()
                .outgoing() == 2);
    }

    private static TableInfo in(String catalog, String name, ForeignKeyDef... fks) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, catalog, null, null, null, "", false),
                List.<ColumnDef>of(), List.of("id"), List.of(fks), List.<IndexDef>of(), "");
    }

    /** In MySQL e MariaDB lo schema è vuoto e due tabelle omonime si distinguono solo per il catalogo. */
    @Test
    void leTabelleOmonimeDiDueCataloghiRestanoDue() {
        List<TableInfo> tables = List.of(in("negozio", "centro"), in("negozio", "partenza", fk("ref", "centro")),
                in("ripristino", "Centro"), in("ripristino", "centro"),
                in("ripristino", "arrivo", fk("ref", "centro")));
        SchemaGraph g = new SchemaGraph(tables, List.of());
        TableKey partenza = new TableKey("negozio", null, "partenza");
        TableKey arrivo = new TableKey("ripristino", null, "arrivo");
        assertEquals(5, g.tables().size());
        assertEquals(List.of(1, 1), g.hubs(9).stream().filter(d -> d.table().name().equals("centro"))
                .map(SchemaGraph.Degree::incoming).toList());
        assertEquals(List.of(), g.paths(partenza, arrivo, 5, 6));
        assertEquals("negozio.partenza → negozio.centro", g.chain(
                g.paths(partenza, new TableKey("negozio", null, "centro"), 5, 6).getFirst()));
        assertEquals(java.util.Optional.empty(), g.resolve(new TableKey(null, null, "centro")), "è in due cataloghi");
        assertEquals(java.util.Optional.of(partenza), g.find("partenza"));
        assertEquals("ripristino", g.find("ripristino.centro").orElseThrow().catalog());

        // Una chiave virtuale non dice il catalogo: collega solo tabelle dello stesso.
        Link inside = new Link("", new TableKey(null, null, "arrivo"), List.of("id"),
                new TableKey(null, null, "centro"), List.of("id"), true);
        Link across = new Link("", new TableKey(null, null, "partenza"), List.of("id"),
                new TableKey(null, null, "arrivo"), List.of("id"), true);
        List<Link> virtual = new SchemaGraph(tables, List.of(inside, across)).links().stream()
                .filter(Link::virtual).toList();
        assertEquals(1, virtual.size());
        assertEquals("ripristino", virtual.getFirst().to().catalog());
    }

    @Test
    void laChiaveVersoUnAltroCatalogoNonSiFermaAllaTabellaOmonimaDelSuo() {
        List<ForeignKeyDef> keys = List.of(new ForeignKeyDef("fk", List.of("ref"), "altro", "centro", List.of("id"),
                null, null));
        List<TableInfo> tables = new java.util.ArrayList<>();
        for (String[] t : new String[][] {{"qui", "centro"}, {"altro", "centro"}, {"qui", "figlia"}}) {
            tables.add(new TableInfo(new MetaNode(MetaKind.TABLE, t[1], t[0], null, null, null, "", false), List.of(),
                    List.of("id"), t[1].equals("figlia") ? keys : List.of(), List.of(), ""));
        }
        SchemaGraph g = new SchemaGraph(tables, List.of());
        TableKey figlia = new TableKey("qui", null, "figlia");
        assertEquals(1, g.paths(figlia, new TableKey("altro", null, "centro"), 5, 6).size());
        assertEquals(List.of(), g.paths(figlia, new TableKey("qui", null, "centro"), 5, 6));
        // Se l'altro catalogo non è nel grafo, il collegamento non c'è.
        assertEquals(List.of(), new SchemaGraph(List.of(tables.get(0), tables.get(2)), List.of())
                .paths(figlia, new TableKey("qui", null, "centro"), 5, 6));
    }

    @Test
    void laJoinScriveUnaCondizionePerColonnaConAliasCorti() {
        SchemaGraph g = negozio(List.of());
        String sql = JoinSql.select(g.paths(k("righe"), k("clienti"), 1, 6).getFirst(),
                t -> "\"" + t.schema() + "\".\"" + t.name() + "\"", c -> "\"" + c + "\"");
        assertEquals("SELECT *\nFROM \"s\".\"righe\" r\nJOIN \"s\".\"ordini\" o ON o.\"id\" = r.\"ordine_id\"\n"
                + "JOIN \"s\".\"clienti\" c ON c.\"id\" = o.\"cliente_id\"", sql);
    }

    @Test
    void laColonnaPuntataStaASinistraNeiDueVersi() {
        SchemaGraph g = negozio(List.of());
        String sql = JoinSql.select(g.paths(k("clienti"), k("righe"), 1, 6).getFirst(), TableKey::name, c -> c);
        assertEquals("SELECT *\nFROM clienti c\nJOIN ordini o ON c.id = o.cliente_id\n"
                + "JOIN righe r ON o.id = r.ordine_id", sql);
    }

    @Test
    void gliAliasNonSiRipetono() {
        var aliases = new java.util.HashMap<TableKey, String>();
        var used = new java.util.HashSet<String>();
        assertEquals("o", JoinSql.alias(k("ordini"), aliases, used));
        assertEquals("o2", JoinSql.alias(k("offerte"), aliases, used));
        assertEquals("ro", JoinSql.alias(k("righe_ordine"), aliases, used));
        assertEquals("o", JoinSql.alias(k("ordini"), aliases, used));
    }

    /** Le iniziali possono formare una parola riservata. */
    @Test
    void gliAliasNonSonoParoleRiservate() {
        var aliases = new java.util.HashMap<TableKey, String>();
        var used = new java.util.HashSet<String>();
        assertEquals("o", JoinSql.alias(k("orders"), aliases, used));
        assertEquals("on2", JoinSql.alias(k("order_notes"), aliases, used));
        assertEquals("on3", JoinSql.alias(k("open_nodes"), aliases, used));
        assertEquals("or2", JoinSql.alias(k("order_rows"), aliases, used));
        assertEquals("as2", JoinSql.alias(k("account_settings"), aliases, used));
        assertEquals("to2", JoinSql.alias(k("tax_offices"), aliases, used));
        assertEquals("at2", JoinSql.alias(k("audit_trail"), aliases, used));
        assertEquals("size2", JoinSql.alias(k("sales_item_zone_entries"), aliases, used));
        // Anche int2, int3 e int4 sono riservate in un dialetto.
        assertEquals("int5", JoinSql.alias(k("item_name_types"), aliases, used));
    }

    @Test
    void leChiaviVirtualiDellaGrigliaValgonoAncheNelGrafo(@TempDir Path dir) throws Exception {
        assertEquals(List.of(), VirtualKeys.read(dir, "c1"));
        // Il file è quello della griglia: lo scrive VirtualKeyStore, lo legge il grafo.
        VirtualKeyStore store = new VirtualKeyStore(dir.resolve(VirtualKeyStore.FILE_NAME));
        store.add("c1", new VirtualKey("s", "log", List.of("ordine_id"), null, "ordini", List.of("id")));
        store.add("altra", new VirtualKey("s", "x", List.of("a"), null, "y", List.of("b")));
        List<Link> links = VirtualKeys.links(new VirtualKeyStore(dir.resolve(VirtualKeyStore.FILE_NAME)).keys("c1"));
        assertEquals(1, links.size());
        assertTrue(links.getFirst().virtual());
        assertEquals(k("ordini"), links.getFirst().to());
        assertFalse(negozio(links).paths(k("log"), k("paesi"), 5, 6).isEmpty());
        // Uno schema mancante, come nei database senza schemi, si risolve per nome.
        Link noSchema = VirtualKeys.links(List.of(new VirtualKey(null, "log", List.of("ordine_id"), null, "ordini",
                List.of("id")))).getFirst();
        assertEquals(1, negozio(List.of(noSchema)).links().stream().filter(Link::virtual).count());
    }

    @Test
    void laTreemapRiempieIlRettangoloConAreeProporzionali() {
        List<Treemap.Item<String>> items = List.of(new Treemap.Item<>("a", 6), new Treemap.Item<>("b", 6),
                new Treemap.Item<>("c", 4), new Treemap.Item<>("d", 3), new Treemap.Item<>("e", 2),
                new Treemap.Item<>("f", 2), new Treemap.Item<>("g", 1), new Treemap.Item<>("zero", 0));
        List<Treemap.Cell<String>> cells = Treemap.layout(items, 0, 0, 600, 400);
        assertEquals(7, cells.size());
        double total = cells.stream().mapToDouble(Treemap.Cell::area).sum();
        assertEquals(600 * 400, total, 1e-6);
        for (Treemap.Cell<String> c : cells) {
            double weight = items.stream().filter(i -> i.key().equals(c.key())).findFirst().orElseThrow().weight();
            assertEquals(weight / 24 * 600 * 400, c.area(), 1e-6);
            assertTrue(c.x() >= -1e-9 && c.y() >= -1e-9 && c.x() + c.width() <= 600 + 1e-6
                    && c.y() + c.height() <= 400 + 1e-6, c.toString());
        }
        for (int i = 0; i < cells.size(); i++) {
            for (int j = i + 1; j < cells.size(); j++) {
                var a = cells.get(i);
                var b = cells.get(j);
                double w = Math.min(a.x() + a.width(), b.x() + b.width()) - Math.max(a.x(), b.x());
                double h = Math.min(a.y() + a.height(), b.y() + b.height()) - Math.max(a.y(), b.y());
                assertFalse(w > 1e-6 && h > 1e-6, a + " si sovrappone a " + b);
            }
        }
    }
}
