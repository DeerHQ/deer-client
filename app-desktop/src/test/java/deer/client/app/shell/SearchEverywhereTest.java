package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.Test;

class SearchEverywhereTest {

    private static SearchEverywhere.Item item(String group, String label) {
        return new SearchEverywhere.Item(group, label, "", () -> { });
    }

    @Test
    void ilNomeUgualeVinceSulPrefissoCheVinceSulPezzoCheVinceSulleLettere() {
        int exact = SearchEverywhere.score("clienti", "clienti");
        int prefix = SearchEverywhere.score("clienti_storico", "clienti");
        int word = SearchEverywhere.score("vecchi_clienti", "clienti");
        int inside = SearchEverywhere.score("altriclienti", "clienti");
        int letters = SearchEverywhere.score("c_l_i_e_n_t_i", "clienti");
        assertTrue(exact > prefix && prefix > word && word > inside && inside > letters && letters > 0);
        assertEquals(0, SearchEverywhere.score("ordini", "clienti"));
        assertTrue(SearchEverywhere.score("Esporta i risultati", "risultati esporta") > 0);
    }

    private static List<String> etichette(List<SearchEverywhere.Item> items, String query) {
        return SearchEverywhere.rank(items, query, 8).stream().map(SearchEverywhere.Item::label).toList();
    }

    private static SearchEverywhere.Item command(String label) {
        return SearchEverywhere.Item.command("Comandi", label, "", () -> { });
    }

    private static SearchEverywhere.Item column(String table, String label) {
        return SearchEverywhere.Item.column("Colonne", label, "clienti-demo · public · " + table, table, () -> { });
    }

    @Test
    void lOrdineSegueLaCorrispondenzaQualunqueSiaIlGruppo() {
        var items = List.of(command("Informazioni su Deer Client"), item("Tabelle", "exclienti"),
                item("Tabelle", "vecchi_clienti"), item("Tabelle", "clienti_storico"), command("Clien"));
        assertEquals(List.of("Clien", "clienti_storico", "vecchi_clienti", "Informazioni su Deer Client", "exclienti"),
                etichette(items, "clien"));
        var rows = SearchEverywhere.rows(SearchEverywhere.rank(items, "clien", 8));
        assertEquals(List.of("Comandi", "Tabelle", "Comandi", "Tabelle"),
                rows.stream().map(SearchEverywhere.Row::header).filter(h -> h != null).toList());
    }

    @Test
    void aParitaGliOggettiPrimaDeiComandi() {
        var items = List.of(command("Clienti"), command("Clienti nuovi"), item("Tabelle", "clienti"),
                item("Tabelle", "clienti_storico_completo"));
        assertEquals(List.of("clienti", "Clienti", "clienti_storico_completo", "Clienti nuovi"),
                etichette(items, "clienti"));
    }

    @Test
    void senzaTestoIGruppiRestanoNellOrdineDato() {
        var items = List.of(command("Apri file"), item("Tabelle", "ordini"), command("Nuova finestra"),
                item("Connessioni", "Negozio"));
        assertEquals(List.of("Apri file", "Nuova finestra", "ordini", "Negozio"), etichette(items, ""));
        assertEquals(6, SearchEverywhere.rows(SearchEverywhere.rank(items, "", 1)).size());
    }

    @Test
    void unInizioDiParolaSiRiconosceAncheConAccentiEMaiuscole() {
        int word = SearchEverywhere.score("vecchi_clienti", "clienti") / 1000;
        for (String[] pair : new String[][] {{"Elenco_Città", "citta"}, {"elenco_citta", "CITTÀ"},
            {"elenco\u0020citta\u0300", "città"}, {"ElencoCittà", "citta"}, {"xcitta_citta", "citta"},
            {"perché_città", "città"}}) {
            assertEquals(word, SearchEverywhere.score(pair[0], pair[1]) / 1000, pair[0] + " / " + pair[1]);
        }
        assertEquals(SearchEverywhere.score("citta", "citta"), SearchEverywhere.score("Città", "CITTA"));
        assertTrue(SearchEverywhere.score("xcittà", "citta") / 1000 < word);
    }

    @Test
    void unaColonnaCompareSoloPerIlSuoNomeOConTabellaPuntoColonna() {
        var items = List.of(item("Tabelle", "clienti"), column("clienti", "id"), column("clienti", "citta"),
                column("clienti", "nome"), column("ordini", "cliente_id"), column("ordini", "nome"));
        assertEquals(List.of("clienti", "cliente_id"), etichette(items, "clien"));
        assertEquals(List.of("id", "citta", "nome"), etichette(items, "clienti.").stream().sorted(
                java.util.Comparator.comparing(List.of("id", "citta", "nome")::indexOf)).toList());
        var dotted = SearchEverywhere.rank(items, "Clienti.no", 8);
        assertEquals(1, dotted.size());
        assertSame(items.get(3), dotted.getFirst());
        assertSame(items.get(3), SearchEverywhere.rank(items, "public.clienti.nome", 8).getFirst());
        assertEquals(List.of("clienti"), etichette(items, "cln"), "le colonne non si trovano con le lettere sparse");
    }

    /** L'ordinamento di tutto il gruppo, com'era prima di tenere solo i migliori: è il riferimento. */
    private static List<SearchEverywhere.Item> tuttoOrdinato(List<SearchEverywhere.Item> items,
            String query, int perGroup) {
        Map<String, List<SearchEverywhere.Item>> groups = new LinkedHashMap<>();
        Map<SearchEverywhere.Item, Integer> scores = new IdentityHashMap<>();
        for (SearchEverywhere.Item it : items) {
            groups.computeIfAbsent(it.group(), g -> new ArrayList<>());
            boolean blank = query == null || query.isBlank();
            int s = SearchEverywhere.score(it.label(), query);
            // Sotto il gradino «contiene» (2000) conta anche il dettaglio, come le lettere in ordine.
            if (!blank && s < 2000 && SearchEverywhere.score(it.detail(), query) > 0) {
                s = Math.max(s, 1000);
            }
            if (s > 0) {
                scores.put(it, s);
                groups.get(it.group()).add(it);
            }
        }
        List<SearchEverywhere.Item> out = new ArrayList<>();
        groups.values().forEach(list -> {
            list.sort(Comparator.comparingInt((SearchEverywhere.Item x) -> -scores.get(x))
                    .thenComparing(SearchEverywhere.Item::label, String.CASE_INSENSITIVE_ORDER));
            out.addAll(list.subList(0, Math.min(perGroup, list.size())));
        });
        // Stabile: dentro lo stesso gradino restano il gruppo e l'ordine di prima.
        out.sort(Comparator.comparingInt((SearchEverywhere.Item x) -> -scores.get(x) / 1000));
        return out;
    }

    /** Le stesse cose, non solo cose uguali, nello stesso ordine. */
    private static void stessiRisultati(List<SearchEverywhere.Item> items, String query, int perGroup) {
        var expected = tuttoOrdinato(items, query, perGroup);
        var actual = SearchEverywhere.rank(items, query, perGroup);
        String where = "ricerca «" + query + "», al massimo " + perGroup;
        assertEquals(expected.size(), actual.size(), where);
        for (int i = 0; i < expected.size(); i++) {
            assertSame(expected.get(i), actual.get(i), where + ", " + i);
        }
    }

    @Test
    void iMiglioriSonoGliStessiDellOrdinamentoDiTuttoIlGruppo() {
        Random random = new Random(42);
        List<String> pieces = List.of("cliente", "Cliente", "ORDINI", "ordini", "righe", "cli", "nome", "c_l_i");
        List<String> groups = List.of("Tabelle", "Comandi", "Colonne", "Script");
        List<SearchEverywhere.Item> items = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            String label = pieces.get(random.nextInt(pieces.size())) + (random.nextBoolean() ? "_" : " ")
                    + pieces.get(random.nextInt(pieces.size())) + (random.nextInt(3) == 0 ? "" : random.nextInt(20));
            String detail = random.nextInt(5) == 0 ? null : "demo · public · " + pieces.get(random.nextInt(8));
            items.add(new SearchEverywhere.Item(groups.get(random.nextInt(4)), label, detail, () -> { }));
        }
        for (String query : new String[] {null, "", "  ", "cli", "CLI", " ordini ", "ordini cli", "nome  righe public",
            "cliente_nome", "cln", "demo", "zzz"}) {
            for (int perGroup : new int[] {1, 2, 8, 5000}) {
                stessiRisultati(items, query, perGroup);
            }
        }
    }

    @Test
    void aParitaRestaDavantiChiEArrivatoPrima() {
        List<SearchEverywhere.Item> items = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            items.add(item("Colonne", i % 2 == 0 ? "cliente" : "CLIENTE"));
        }
        for (String query : List.of("cli", "", "cliente")) {
            List<SearchEverywhere.Item> best = SearchEverywhere.rank(items, query, 8);
            for (int i = 0; i < 8; i++) {
                assertSame(items.get(i), best.get(i));
            }
        }
    }

    private static List<SearchEverywhere.Row> righe(SearchEverywhere.Item... items) {
        return SearchEverywhere.rows(SearchEverywhere.rank(List.of(items), "", 8));
    }

    @Test
    void laVoceSceltaSiRitrovaAncheSeSiSposta() {
        var before = righe(item("Tabelle", "clienti"), item("Tabelle", "ordini"));
        // Le voci nuove sono altri oggetti, con un gruppo in più davanti.
        var after = righe(item("Script", "a.sql"), item("Tabelle", "clienti"), item("Tabelle", "ordini"));
        assertEquals(4, SearchEverywhere.indexOfChosen(before, 2, after));
        assertEquals(-1, SearchEverywhere.indexOfChosen(before, 2, righe(item("Tabelle", "clienti"))));
        assertEquals(-1, SearchEverywhere.indexOfChosen(before, 2, righe(item("Colonne", "ordini"))));
        assertEquals(-1, SearchEverywhere.indexOfChosen(before, -1, after));
        assertEquals(-1, SearchEverywhere.indexOfChosen(before, 0, after), "un titolo non è una scelta");
        assertEquals(-1, SearchEverywhere.indexOfChosen(before, 2, List.of()));
    }

    @Test
    void traVociUgualiRestaSceltaLaStessa() {
        var before = righe(item("Cronologia", "SELECT 1"), item("Cronologia", "SELECT 1"));
        var after = righe(item("Script", "a.sql"), item("Cronologia", "SELECT 1"), item("Cronologia", "SELECT 1"));
        assertEquals(3, SearchEverywhere.indexOfChosen(before, 1, after));
        assertEquals(4, SearchEverywhere.indexOfChosen(before, 2, after));
        assertEquals(1, SearchEverywhere.indexOfChosen(before, 2, righe(item("Cronologia", "SELECT 1"))));
    }

    @Test
    void ilDoppioMaiuscScattaSoloConDueMaiuscVicinieSenzaAltriTasti() {
        SearchEverywhere.DoubleShift d = new SearchEverywhere.DoubleShift(400);
        assertFalse(d.released(KeyCode.SHIFT, 1000));
        assertTrue(d.released(KeyCode.SHIFT, 1200));
        assertFalse(d.released(KeyCode.SHIFT, 2000));
        assertFalse(d.released(KeyCode.SHIFT, 2600));
        d.pressed(KeyCode.A);
        assertFalse(d.released(KeyCode.SHIFT, 2700));
        d.pressed(KeyCode.SHIFT);
        assertTrue(d.released(KeyCode.SHIFT, 2800));
    }
}
