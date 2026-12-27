package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.grid.ReferenceQueries;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Le chiavi dei dizionari quando le righe arrivano a pagine: guardare le sole righe nuove chiede le stesse chiavi. */
class ChiaviDeiDizionariTest {
    private static List<List<Object>> rows(Random random, int count) {
        List<List<Object>> rows = new ArrayList<>(count);
        for (int r = 0; r < count; r++) {
            rows.add(Arrays.asList(r, random.nextInt(6) == 0 ? null : random.nextInt(40),
                    "paese " + random.nextInt(25)));
        }
        return rows;
    }

    /** Come fa la scheda Dati: i valori distinti delle righe da {@code start}, poi solo le chiavi mai chieste. */
    private static List<Object> asked(DictionaryKeys keys, List<List<Object>> loaded, int from, int column,
            List<Integer> active, int[] scanned) {
        int start = keys.startFor(from, active, loaded.size());
        scanned[0] += loaded.size() - start;
        return keys.fresh(column, ReferenceQueries.keysOf(loaded.subList(start, loaded.size()), column));
    }

    @Test
    void guardareSoloLePagineNuoveChiedeLeStesseChiaviUnaVoltaSola() {
        Random random = new Random(115);
        for (int round = 0; round < 40; round++) {
            List<List<Object>> all = rows(random, 100 + random.nextInt(500));
            for (int column : new int[] {1, 2}) {
                List<Integer> active = List.of(column);
                DictionaryKeys paged = new DictionaryKeys();
                List<Object> asked = new ArrayList<>();
                int[] scanned = {0};
                int loaded = 1 + random.nextInt(50);
                // Il primo risultato: tutte le righe.
                asked.addAll(asked(paged, all.subList(0, loaded), 0, column, active, scanned));
                while (loaded < all.size()) {
                    int next = Math.min(all.size(), loaded + 1 + random.nextInt(50));
                    asked.addAll(asked(paged, all.subList(0, next), loaded, column, active, scanned));
                    loaded = next;
                }
                List<Object> full = new DictionaryKeys().fresh(column, ReferenceQueries.keysOf(all, column));
                assertEquals(full, asked, "le stesse chiavi, nell'ordine in cui compaiono");
                Set<String> once = new HashSet<>();
                for (Object k : asked) {
                    assertTrue(once.add(ReferenceQueries.keyText(k)), "chiave chiesta due volte: " + k);
                }
                assertEquals(all.size(), scanned[0], "ogni riga si guarda una volta sola");
            }
        }
    }

    @Test
    void siRipartedallaPrimaRigaSeLeRigheDiPrimaNonSonoStateGuardateCosi() {
        DictionaryKeys keys = new DictionaryKeys();
        assertEquals(0, keys.startFor(0, List.of(1), 200), "un risultato nuovo");
        keys.fresh(1, List.of());
        assertEquals(200, keys.startFor(200, List.of(1), 400), "una pagina in fondo");
        assertEquals(0, keys.startFor(300, List.of(1), 500), "le righe prima della 300 non sono state guardate tutte");
        assertEquals(500, keys.startFor(500, List.of(1), 700));
        assertEquals(0, keys.startFor(700, List.of(1, 2), 900), "un dizionario in piu'");
        keys.fresh(2, List.of());
        assertEquals(900, keys.startFor(900, List.of(1, 2), 1100));
        assertEquals(0, keys.startFor(0, List.of(1, 2), 50), "un risultato nuovo, piu' corto");
        assertEquals(50, keys.startFor(50, List.of(1, 2), 250));
        keys.clear();
        assertEquals(0, keys.startFor(250, List.of(1, 2), 450), "dizionari cambiati: le chiavi si chiedono di nuovo");
        assertEquals(List.of(7), keys.fresh(1, List.of(List.of(7))));
        assertEquals(List.of(), keys.fresh(1, List.of(List.of(7))));
        // Una colonna accesa di cui non si e' mai chiesto niente: non basta che il numero di righe torni.
        assertEquals(0, keys.startFor(450, List.of(1, 2), 650));
    }
}
