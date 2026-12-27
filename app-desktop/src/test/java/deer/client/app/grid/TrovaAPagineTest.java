package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** La ricerca nella griglia quando le righe arrivano a pagine: cercare solo nelle nuove da' lo stesso risultato. */
class TrovaAPagineTest {
    private static final List<GridFind> QUERIES = List.of(
            new GridFind("an", false, false, false),
            new GridFind("An", false, true, false),
            new GridFind("anna", false, false, true),
            new GridFind("^a.*o$", true, false, false),
            new GridFind("\\d{2}", true, false, false),
            new GridFind("12", false, false, false),
            new GridFind("non c'e", false, false, false));
    private static final String[] WORDS = {"Anna", "anna", "Arturo", "aldo", "Bruno", "banana", "Carla", "", "x12y"};

    private static List<List<Object>> rows(Random random, int count) {
        List<List<Object>> rows = new ArrayList<>(count);
        for (int r = 0; r < count; r++) {
            rows.add(Arrays.asList(random.nextInt(200), WORDS[random.nextInt(WORDS.length)],
                    random.nextInt(5) == 0 ? null : WORDS[random.nextInt(WORDS.length)] + random.nextInt(30),
                    new byte[] {1, 2}));
        }
        return rows;
    }

    @Test
    void cercareSoloNellePagineNuoveDaLeStesseCorrispondenzeDiUnaRicercaSuTutteLeRighe() {
        Random random = new Random(115);
        List<Integer> columns = List.of(2, 0, 1, 3);
        for (int round = 0; round < 40; round++) {
            List<List<Object>> all = rows(random, 50 + random.nextInt(400));
            for (GridFind query : QUERIES) {
                GridMatches paged = new GridMatches();
                int loaded = random.nextInt(30);
                paged.search(query, all.subList(0, loaded), columns);
                while (loaded < all.size()) {
                    // Anche pagine vuote: un filtro puo' scartare tutte le righe nuove.
                    int next = Math.min(all.size(), loaded + random.nextInt(60));
                    assertTrue(paged.continues(query, columns, loaded));
                    paged.extend(all.subList(loaded, next));
                    loaded = next;
                    GridMatches full = new GridMatches();
                    full.search(query, all.subList(0, loaded), columns);
                    assertEquals(full.list(), paged.list(), query + " dopo " + loaded + " righe");
                    assertEquals(full.size(), paged.size());
                }
                assertEquals(query.find(all, columns), paged.list());
                for (int r = 0; r < all.size(); r++) {
                    for (int c : columns) {
                        assertEquals(query.matches(all.get(r).get(c)), paged.contains(r, c));
                    }
                }
            }
        }
    }

    @Test
    void conLeRigheNuoveInMezzoDannoLeStesseCorrispondenzeDellaRicercaIntera() {
        Random random = new Random(261);
        List<Integer> columns = List.of(2, 0, 1, 3);
        Comparator<List<Object>> order = Comparator.comparing(r -> (Integer) r.get(0));
        for (int round = 0; round < 40; round++) {
            List<List<Object>> all = rows(random, 50 + random.nextInt(400));
            for (GridFind query : QUERIES) {
                int loaded = random.nextInt(30);
                List<List<Object>> shown = new ArrayList<>(all.subList(0, loaded));
                shown.sort(order);
                GridMatches paged = new GridMatches();
                paged.search(query, shown, columns);
                while (loaded < all.size()) {
                    if (!paged.isEmpty()) {
                        paged.step(random.nextInt(7));
                    }
                    GridFind.Match current = paged.currentMatch();
                    List<Object> currentRow = current == null ? null : shown.get(current.row());
                    int next = Math.min(all.size(), loaded + random.nextInt(60));
                    List<List<Object>> page = all.subList(loaded, next);
                    loaded = next;
                    int size = shown.size();
                    assertTrue(paged.continues(query, columns, size));
                    shown.addAll(page);
                    shown.sort(order);
                    // Le posizioni si riconoscono per identità: due righe possono avere gli stessi valori.
                    Set<List<Object>> fresh = Collections.newSetFromMap(new IdentityHashMap<>());
                    fresh.addAll(page);
                    int[] at = IntStream.range(0, shown.size()).filter(i -> fresh.contains(shown.get(i))).toArray();
                    paged.insert(at, IntStream.of(at).mapToObj(shown::get).toList());
                    assertEquals(query.find(shown, columns), paged.list(), query + " dopo " + loaded + " righe");
                    for (GridFind.Match m : paged.list()) {
                        assertTrue(paged.contains(m.row(), m.column()));
                    }
                    if (current != null) {
                        assertTrue(shown.get(paged.currentMatch().row()) == currentRow, "la riga corrente cambia");
                        assertEquals(current.column(), paged.currentMatch().column());
                    } else {
                        assertEquals(paged.isEmpty() ? -1 : 0, paged.current());
                    }
                }
            }
        }
    }

    @Test
    void laCorrispondenzaCorrenteRestaQuandoArrivaUnaPagina() {
        GridFind query = new GridFind("a", false, false, false);
        List<Integer> columns = List.of(0);
        List<List<Object>> first = List.of(List.of("a1"), List.of("b"), List.of("a2"), List.of("a3"));
        GridMatches matches = new GridMatches();
        matches.search(query, first, columns);
        assertEquals(0, matches.current());
        matches.step(1);
        matches.step(1);
        assertEquals(new GridFind.Match(3, 0), matches.currentMatch());
        assertEquals(2, matches.extend(List.of(List.of("a4"), List.of("c"), List.of("a5"))));
        assertEquals(2, matches.current(), "la posizione corrente non torna alla prima");
        assertEquals(new GridFind.Match(3, 0), matches.currentMatch());
        assertEquals(5, matches.size());
        assertEquals(new GridFind.Match(4, 0), matches.list().get(3), "le righe nuove contano da dove finivano le altre");
        // Dall'ultima si torna alla prima, passando per quelle nuove.
        assertEquals(3, matches.step(1));
        assertEquals(4, matches.step(1));
        assertEquals(0, matches.step(1));
    }

    @Test
    void laPrimaCorrispondenzaArrivataConUnaPaginaDiventaLaCorrente() {
        GridFind query = new GridFind("zeta", false, false, false);
        GridMatches matches = new GridMatches();
        matches.search(query, List.of(List.of("alfa"), List.of("beta")), List.of(0));
        assertEquals(-1, matches.current());
        assertNull(matches.currentMatch());
        assertEquals(0, matches.extend(List.of(List.of("gamma"))));
        assertEquals(-1, matches.current());
        assertEquals(1, matches.extend(List.of(List.of("delta"), List.of("zeta"))));
        assertEquals(0, matches.current());
        assertEquals(new GridFind.Match(4, 0), matches.currentMatch());
    }

    @Test
    void siCercaDaCapoSeRicercaColonneORigheNonSonoQuelleDiPrima() {
        GridFind query = new GridFind("a", false, false, false);
        GridMatches matches = new GridMatches();
        matches.search(query, List.of(List.of("a", "b"), List.of("c", "a")), List.of(0, 1));
        assertTrue(matches.continues(query, List.of(0, 1), 2));
        assertTrue(matches.continues(new GridFind("a", false, false, false), List.of(0, 1), 2));
        assertFalse(matches.continues(new GridFind("b", false, false, false), List.of(0, 1), 2), "altro testo");
        assertFalse(matches.continues(new GridFind("a", false, true, false), List.of(0, 1), 2), "altre opzioni");
        assertFalse(matches.continues(query, List.of(1, 0), 2), "colonne in un altro ordine");
        assertFalse(matches.continues(query, List.of(0), 2), "una colonna nascosta");
        assertFalse(matches.continues(query, List.of(0, 1), 1), "meno righe di quelle cercate");
        assertFalse(matches.continues(query, List.of(0, 1), 3), "righe mai cercate in mezzo");
        matches.extend(List.of(List.of("a", "a")));
        assertTrue(matches.continues(query, List.of(0, 1), 3));
        matches.clear();
        assertTrue(matches.isEmpty());
        assertFalse(matches.continues(query, List.of(0, 1), 3), "la barra si e' chiusa");
    }
}
