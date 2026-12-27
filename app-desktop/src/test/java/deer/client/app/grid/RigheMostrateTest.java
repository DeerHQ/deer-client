package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import org.junit.jupiter.api.Test;

/**
 * Le righe mostrate dalla griglia ({@link ShownRows}) contro le liste di
 * JavaFX di cui prendono il posto: una {@code SortedList} sopra una
 * {@code FilteredList}. Stesse righe nello stesso ordine dopo ogni passo di
 * sequenze casuali di aggiunte, rimozioni, ordinamenti e filtri, e
 * cambiamenti che, applicati a una copia, danno la lista.
 */
class RigheMostrateTest {
    /** Una riga: identificatore unico, gruppo con molti doppioni, testo. */
    private static List<Object> row(int id, Random random) {
        return new ArrayList<>(Arrays.asList((Object) id, random.nextInt(5), "t" + random.nextInt(50)));
    }

    private static final Comparator<List<Object>> BY_ID = Comparator.comparing(r -> (Integer) r.get(0));
    private static final Comparator<List<Object>> BY_GROUP = Comparator.comparing(r -> (Integer) r.get(1));
    private static final Comparator<List<Object>> BY_TEXT = Comparator.comparing(r -> (String) r.get(2));

    /** Il predicato che la griglia dava a FilteredList senza filtri: sempre lo stesso oggetto. */
    private static final Predicate<List<Object>> ALL = r -> true;

    /** Le due liste sulla stessa sorgente, con la copia tenuta dai cambiamenti di {@link ShownRows}. */
    private static final class Pair {
        final ObservableList<List<Object>> rows = FXCollections.observableArrayList();
        final FilteredList<List<Object>> filtered = new FilteredList<>(rows, ALL);
        final SortedList<List<Object>> expected = new SortedList<>(filtered);
        final ShownRows<List<Object>> shown = new ShownRows<>(rows);
        final List<List<Object>> mirror = new ArrayList<>();
        final List<String> kinds = new ArrayList<>();
        final List<String> expectedKinds = new ArrayList<>();
        /** Vero finché nessuna riga è entrata, con un comparatore, tra righe uguali a lei. */
        boolean tiesAsJavaFx = true;
        Comparator<List<Object>> comparator;
        int nextId;

        Pair() {
            shown.addListener((ListChangeListener<List<Object>>) c -> {
                while (c.next()) {
                    if (c.wasPermutated()) {
                        kinds.add("permutazione");
                        List<List<Object>> before = new ArrayList<>(mirror.subList(c.getFrom(), c.getTo()));
                        for (int i = c.getFrom(); i < c.getTo(); i++) {
                            mirror.set(c.getPermutation(i), before.get(i - c.getFrom()));
                        }
                    } else if (!c.wasUpdated()) {
                        kinds.add(kind(c));
                        List<List<Object>> gone = mirror.subList(c.getFrom(), c.getFrom() + c.getRemovedSize());
                        assertEquals(c.getRemoved().size(), gone.size());
                        for (int i = 0; i < gone.size(); i++) {
                            assertSame(c.getRemoved().get(i), gone.get(i), "riga tolta " + i);
                        }
                        gone.clear();
                        mirror.addAll(c.getFrom(), c.getAddedSubList());
                    }
                }
            });
            expected.addListener((ListChangeListener<List<Object>>) c -> {
                while (c.next()) {
                    expectedKinds.add(c.wasPermutated() ? "permutazione" : kind(c));
                }
            });
        }

        private static String kind(ListChangeListener.Change<?> c) {
            return c.wasReplaced() ? "sostituzione" : c.wasAdded() ? "aggiunta" : "rimozione";
        }

        void sort(Comparator<List<Object>> order) {
            comparator = order;
            expected.setComparator(order);
            shown.setComparator(order);
        }

        void filter(Predicate<List<Object>> predicate) {
            Predicate<List<Object>> javaFx = predicate == null ? ALL : predicate;
            if (javaFx != filtered.getPredicate()) {
                // FilteredList toglie e rimette tutto, e SortedList riparte dall'ordine della sorgente.
                // Con lo stesso predicato di prima non succede niente: la proprietà non cambia.
                tiesAsJavaFx = true;
            }
            filtered.setPredicate(javaFx);
            shown.setPredicate(predicate);
        }

        void check(String step) {
            assertEquals(expected.size(), shown.size(), step);
            assertEquals(shown.size(), mirror.size(), step + ": copia");
            for (int i = 0; i < mirror.size(); i++) {
                assertSame(shown.get(i), mirror.get(i), step + ": copia, posizione " + i);
            }
            boolean exact = comparator == null || comparator == BY_ID || tiesAsJavaFx;
            Map<List<Object>, Boolean> seen = new IdentityHashMap<>();
            for (int i = 0; i < shown.size(); i++) {
                if (exact) {
                    assertSame(expected.get(i), shown.get(i), step + ": posizione " + i);
                } else {
                    // Tra righe uguali per il comparatore SortedList mette la nuova dove capita.
                    assertEquals(0, comparator.compare(expected.get(i), shown.get(i)), step + ": posizione " + i);
                    seen.put(expected.get(i), Boolean.TRUE);
                }
                assertEquals(i, shown.getViewIndex(shown.getSourceIndex(i)), step);
                assertSame(rows.get(shown.getSourceIndex(i)), shown.get(i), step);
            }
            if (!exact) {
                for (List<Object> r : shown) {
                    assertTrue(seen.containsKey(r), step + ": riga in più");
                }
                assertEquals(shown.size(), seen.size(), step);
            }
        }
    }

    private static List<List<Object>> page(Pair p, Random random, int count) {
        List<List<Object>> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(row(p.nextId++, random));
        }
        return out;
    }

    private static void step(Pair p, Random random, int n) {
        int what = random.nextInt(100);
        String step = "passo " + n + " (" + what + ")";
        int size = p.rows.size();
        if (what < 40) {
            p.rows.addAll(page(p, random, 1 + random.nextInt(30)));
            p.tiesAsJavaFx &= p.comparator == null || p.comparator == BY_ID;
        } else if (what < 48) {
            p.rows.addAll(random.nextInt(size + 1), page(p, random, 1 + random.nextInt(4)));
            p.tiesAsJavaFx &= p.comparator == null || p.comparator == BY_ID;
        } else if (what < 56 && size > 0) {
            p.rows.remove(random.nextInt(size));
        } else if (what < 62 && size > 0) {
            int from = random.nextInt(size);
            p.rows.remove(from, Math.min(size, from + 1 + random.nextInt(10)));
        } else if (what < 67) {
            int group = random.nextInt(5);
            p.rows.removeIf(r -> r.get(1).equals(group) && (Integer) r.get(0) % 3 == 0);
        } else if (what < 70) {
            List<List<Object>> some = new ArrayList<>();
            for (List<Object> r : p.rows) {
                if (random.nextInt(7) == 0) {
                    some.add(r);
                }
            }
            p.rows.removeAll(some);
        } else if (what < 73) {
            p.rows.setAll(page(p, random, random.nextInt(60)));
            p.tiesAsJavaFx = true;
        } else if (what < 75) {
            p.rows.clear();
            p.tiesAsJavaFx = true;
        } else if (what < 78 && size > 0) {
            p.rows.set(random.nextInt(size), row(p.nextId++, random));
            p.tiesAsJavaFx &= p.comparator == null || p.comparator == BY_ID;
        } else if (what < 88) {
            switch (random.nextInt(7)) {
                case 0 -> p.sort(null);
                case 1 -> p.sort(BY_ID);
                case 2 -> p.sort(BY_ID.reversed());
                case 3 -> p.sort(BY_GROUP);
                case 4 -> p.sort(BY_TEXT);
                case 5 -> p.sort(BY_GROUP.reversed());
                default -> p.sort(BY_GROUP.thenComparing(BY_TEXT));
            }
        } else {
            int group = random.nextInt(5);
            switch (random.nextInt(5)) {
                case 0 -> p.filter(null);
                case 1 -> p.filter(r -> r.get(1).equals(group));
                case 2 -> p.filter(r -> !r.get(1).equals(group));
                case 3 -> p.filter(r -> (Integer) r.get(0) % 2 == 0);
                default -> p.filter(r -> false);
            }
        }
        p.check(step);
    }

    @Test
    void sequenze_casuali_danno_le_stesse_righe_di_sortedlist_e_filteredlist() {
        for (long seed = 1; seed <= 300; seed++) {
            Random random = new Random(seed);
            Pair p = new Pair();
            for (int n = 0; n < 250; n++) {
                try {
                    step(p, random, n);
                } catch (AssertionError | RuntimeException e) {
                    throw new AssertionError("seme " + seed + ": " + e.getMessage(), e);
                }
            }
        }
    }

    @Test
    void i_cambiamenti_sono_dello_stesso_genere_di_quelli_di_javafx() {
        Random random = new Random(7);
        Pair p = new Pair();
        p.rows.addAll(page(p, random, 50));
        assertEquals(List.of("aggiunta"), p.kinds);
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.sort(BY_TEXT);
        assertEquals(List.of("permutazione"), p.kinds, "un ordinamento sposta le righe, non le toglie");
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.sort(null);
        assertEquals(List.of("permutazione"), p.kinds);
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.filter(r -> (Integer) r.get(0) % 2 == 0);
        assertEquals(List.of("sostituzione"), p.kinds, "un filtro toglie e rimette tutto");
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.filter(null);
        assertEquals(List.of("sostituzione"), p.kinds, "anche togliere il filtro");
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.filter(null);
        assertEquals(List.of(), p.kinds, "lo stesso predicato di prima non cambia niente");
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.rows.remove(3, 6);
        assertEquals(List.of("rimozione"), p.kinds);
        assertEquals(p.expectedKinds, p.kinds);

        p.kinds.clear();
        p.expectedKinds.clear();
        p.rows.setAll(page(p, random, 20));
        assertEquals(List.of("sostituzione"), p.kinds);
        assertEquals(p.expectedKinds, p.kinds);
        p.check("fine");
    }

    @Test
    void senza_filtro_e_senza_ordinamento_la_lista_e_la_sorgente() {
        Random random = new Random(3);
        Pair p = new Pair();
        p.rows.addAll(page(p, random, 10));
        assertTrue(p.shown.isPlain());
        p.sort(BY_GROUP);
        assertFalse(p.shown.isPlain());
        p.sort(null);
        assertTrue(p.shown.isPlain(), "tolto l'ordinamento non resta nessuna tabella");
        p.filter(r -> r.get(1).equals(1));
        assertFalse(p.shown.isPlain());
        p.filter(null);
        assertTrue(p.shown.isPlain(), "tolto il filtro non resta nessuna tabella");
        p.check("fine");
    }

    @Test
    void una_riga_nuova_va_in_fondo_alle_sue_uguali() {
        Pair p = new Pair();
        p.sort(BY_GROUP);
        for (int i = 0; i < 6; i++) {
            p.rows.add(new ArrayList<>(Arrays.asList((Object) i, i % 2, "t")));
        }
        List<Integer> ids = new ArrayList<>();
        for (List<Object> r : p.shown) {
            ids.add((Integer) r.get(0));
        }
        assertEquals(List.of(0, 2, 4, 1, 3, 5), ids);
    }

    @Test
    void ordinare_di_nuovo_lascia_le_righe_uguali_come_si_vedevano() {
        Random random = new Random(11);
        Pair p = new Pair();
        p.rows.addAll(page(p, random, 200));
        p.sort(BY_TEXT);
        p.sort(BY_GROUP);
        p.check("gruppo dopo testo");
        for (int i = 1; i < p.shown.size(); i++) {
            List<Object> a = p.shown.get(i - 1);
            List<Object> b = p.shown.get(i);
            if (a.get(1).equals(b.get(1))) {
                assertTrue(BY_TEXT.compare(a, b) <= 0, "dentro un gruppo resta l'ordine per testo");
            }
        }
    }

    @Test
    void un_milione_di_righe_a_pagine_con_filtro_e_ordinamento() {
        Random random = new Random(5);
        ObservableList<List<Object>> rows = FXCollections.observableArrayList();
        ShownRows<List<Object>> shown = new ShownRows<>(rows);
        int[] added = new int[1];
        shown.addListener((ListChangeListener<List<Object>>) c -> {
            while (c.next()) {
                added[0] += c.getAddedSize() - c.getRemovedSize();
            }
        });
        shown.setPredicate(r -> (Integer) r.get(0) % 2 == 0);
        shown.setComparator(BY_TEXT);
        int id = 0;
        for (int pageNumber = 0; pageNumber < 5_000; pageNumber++) {
            List<List<Object>> page = new ArrayList<>(200);
            for (int i = 0; i < 200; i++) {
                page.add(row(id++, random));
            }
            rows.addAll(page);
        }
        assertEquals(500_000, shown.size());
        assertEquals(500_000, added[0]);
        for (int i = 1; i < shown.size(); i++) {
            List<Object> a = shown.get(i - 1);
            List<Object> b = shown.get(i);
            int order = BY_TEXT.compare(a, b);
            assertTrue(order < 0 || order == 0 && (Integer) a.get(0) < (Integer) b.get(0),
                    "in ordine, e tra uguali la più vecchia prima: posizione " + i);
        }
    }
}
