package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Il raggruppamento quando le righe arrivano a pagine: aggiungere le sole righe nuove da' gli stessi gruppi. */
class RaggruppamentoAPagineTest {
    private static final Object[] CITIES = {"Roma", "roma", "Milano", "MILANO", "Bari", null, "null", "Zara", "10", "9"};
    private static final Object[] CODES = {1, 1L, new BigDecimal("1.00"), 2, 3.5, null, new BigDecimal("3.50"), 40};
    private static final Object[] AMOUNTS = {10, 2.5, new BigDecimal("0.10"), "3", "non un numero", null, 7L};

    private static List<List<Object>> rows(Random random, int count) {
        List<List<Object>> rows = new ArrayList<>(count);
        for (int r = 0; r < count; r++) {
            rows.add(Arrays.asList(CITIES[random.nextInt(CITIES.length)], CODES[random.nextInt(CODES.length)],
                    AMOUNTS[random.nextInt(AMOUNTS.length)], random.nextInt(1000)));
        }
        return rows;
    }

    /** Il raggruppamento di riferimento: tutte le righe in una volta, poi un ordinamento stabile. */
    private static List<Grouping.Group> reference(List<List<Object>> rows, List<Integer> by, List<Integer> sum) {
        Map<List<String>, Object[]> groups = new LinkedHashMap<>();
        for (List<Object> row : rows) {
            List<Object> key = new ArrayList<>();
            List<String> id = new ArrayList<>();
            for (int c : by) {
                Object v = row.get(c);
                key.add(v);
                BigDecimal n = v instanceof Number ? GridValues.number(v) : null;
                id.add(v == null ? null : n != null ? "n:" + n.stripTrailingZeros().toPlainString()
                        : "t:" + GridValues.text(v));
            }
            Object[] acc = groups.computeIfAbsent(id, k -> new Object[] {key, 0,
                    new ArrayList<>(Collections.nCopies(sum.size(), (BigDecimal) null))});
            acc[1] = (Integer) acc[1] + 1;
            @SuppressWarnings("unchecked")
            List<BigDecimal> sums = (List<BigDecimal>) acc[2];
            for (int i = 0; i < sum.size(); i++) {
                Object v = row.get(sum.get(i));
                BigDecimal n = v instanceof Number || v instanceof String ? GridValues.number(v) : null;
                if (n != null) {
                    sums.set(i, sums.get(i) == null ? n : sums.get(i).add(n));
                }
            }
        }
        List<Grouping.Group> out = new ArrayList<>();
        for (Object[] acc : groups.values()) {
            @SuppressWarnings("unchecked")
            List<Object> key = (List<Object>) acc[0];
            @SuppressWarnings("unchecked")
            List<BigDecimal> sums = (List<BigDecimal>) acc[2];
            out.add(new Grouping.Group(key, (Integer) acc[1], sums));
        }
        out.sort((x, y) -> {
            for (int i = 0; i < x.key().size(); i++) {
                int c = GridValues.compare(x.key().get(i), y.key().get(i));
                if (c != 0) {
                    return c;
                }
            }
            return 0;
        });
        return out;
    }

    @Test
    void aggiungereLePagineDaGliStessiGruppiDiTutteLeRigheInsieme() {
        Random random = new Random(115);
        // Colonne di un tipo solo per chiave: tra testi e numeri mescolati l'ordine delle chiavi non e' definito.
        List<List<Integer>> keys = List.of(List.of(0), List.of(1), List.of(0, 1), List.of(1, 0), List.of(3));
        for (int round = 0; round < 60; round++) {
            List<List<Object>> all = rows(random, 20 + random.nextInt(600));
            List<Integer> by = keys.get(round % keys.size());
            List<Integer> sum = round % 3 == 0 ? List.of() : List.of(2, 3);
            Grouping.Accumulator paged = new Grouping.Accumulator(by, sum);
            int loaded = 0;
            while (loaded < all.size()) {
                int next = Math.min(all.size(), loaded + random.nextInt(80));
                paged.add(all.subList(loaded, next));
                loaded = next;
                assertEquals(reference(all.subList(0, loaded), by, sum), paged.groups(),
                        "per " + by + " dopo " + loaded + " righe");
                assertEquals(loaded, paged.rows());
            }
            assertEquals(reference(all, by, sum), Grouping.group(all, by, sum));
        }
    }

    @Test
    void unaPaginaCambiaSoloIGruppiDelleSueRighe() {
        Grouping.Accumulator paged = new Grouping.Accumulator(List.of(0), List.of(1));
        paged.add(List.of(Arrays.asList("Roma", 1), Arrays.asList("Bari", 2), Arrays.asList("Roma", 3)));
        List<Grouping.Group> before = paged.groups();
        paged.add(List.of(Arrays.asList("Roma", 10), Arrays.asList("Ancona", 5), Arrays.asList(null, 1)));
        List<Grouping.Group> after = paged.groups();
        assertEquals(List.of(List.of("Ancona"), List.of("Bari"), List.of("Roma"), Arrays.asList((Object) null)),
                after.stream().map(Grouping.Group::key).toList());
        assertEquals(new BigDecimal("14"), after.get(2).sums().getFirst());
        assertEquals(3, after.get(2).count());
        assertEquals(2, before.get(1).count(), "i gruppi gia' dati non cambiano sotto chi li ha");
        assertEquals(before.getFirst(), after.get(1), "un gruppo senza righe nuove resta com'era");
    }
}
