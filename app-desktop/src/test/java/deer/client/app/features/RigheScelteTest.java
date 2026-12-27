package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.stream.IntStream;
import javafx.collections.ListChangeListener;
import org.junit.jupiter.api.Test;

/** Le righe scelte nella vista a testo mentre ne entrano altre: le stesse, e a costo lineare. */
class RigheScelteTest {
    private final int[] focus = {-1};
    private final int[] anchor = {-1};

    /** Conta le letture degli indici scelti. */
    private final class Counted extends LineSelection {
        private long reads;

        Counted(TextLines lines) {
            super(lines, i -> focus[0] = i, () -> focus[0], i -> anchor[0] = i);
        }

        @Override
        int read(int[] from, int i) {
            reads++;
            return super.read(from, i);
        }
    }

    private static List<String> texts(String name, int count) {
        return IntStream.range(0, count).mapToObj(i -> name + " " + i).toList();
    }

    /**
     * Tutte le righe scelte, e altrettante che entrano sparse tra loro in dieci
     * pagine. Chi ascolta rilegge tutti gli indici a ogni avviso, come fa JavaFX:
     * è lì che il suo costo era quadratico.
     */
    @Test
    void unaPaginaCostaLeRigheScelteNonIlLoroQuadrato() {
        for (int count : new int[] {2_000, 8_000}) {
            TextLines lines = new TextLines();
            lines.setAll(texts("prima", count));
            Counted selection = new Counted(lines);
            selection.selectAll();
            List<String> chosen = List.copyOf(lines);
            int[] events = {0, 0};
            long[] sum = {0};
            selection.getSelectedIndices().addListener((ListChangeListener<Integer>) c -> {
                events[0]++;
                for (int index : selection.getSelectedIndices()) {
                    sum[0] += index;
                }
            });
            selection.getSelectedItems().addListener((ListChangeListener<String>) c -> events[1]++);
            int pages = 10;
            int page = count / pages;
            selection.reads = 0;
            for (int p = 0; p < pages; p++) {
                int step = (lines.size() + page) / page;
                selection.insert(IntStream.range(0, page).map(i -> i * step).toArray(), texts("pagina " + p, page));
            }
            long reads = selection.reads;

            assertEquals(pages, events[0], "un avviso solo per pagina");
            assertEquals(0, events[1], "le righe scelte sono le stesse: nessun avviso");
            assertTrue(sum[0] > 0);
            // Una lettura per spostarle e una di chi ascolta; quali indici c'erano non lo chiede nessuno.
            // In più, a ogni pagina, l'ultimo indice: dice se c'è qualcosa da spostare.
            long limit = (2L * count + 1) * pages;
            assertTrue(reads <= limit, reads + " letture per " + count + " righe, al massimo " + limit);
            // Il limite distingue: la lista di JavaFX lo passa leggendo gli indici finali una volta sola.
            long before = javaFxSteps(List.copyOf(selection.getSelectedIndices()));
            assertTrue(before > limit, before + " passi con la lista di JavaFX, il limite è " + limit);
            assertEquals(chosen, List.copyOf(selection.getSelectedItems()));
        }
    }

    /** Senza righe scelte una pagina, in fondo o in mezzo, non legge indici e non avvisa nessuno. */
    @Test
    void senzaRigheScelteUnaPaginaNonCostaNiente() {
        TextLines lines = new TextLines();
        lines.setAll(texts("prima", 2_000));
        Counted selection = new Counted(lines);
        int[] events = {0};
        selection.getSelectedIndices().addListener((ListChangeListener<Integer>) c -> events[0]++);
        selection.getSelectedItems().addListener((ListChangeListener<String>) c -> events[0]++);
        for (int p = 0; p < 10; p++) {
            int size = lines.size();
            selection.insert(IntStream.range(size, size + 200).toArray(), texts("in fondo " + p, 200));
            selection.insert(IntStream.range(0, 200).map(i -> i * 5).toArray(), texts("in mezzo " + p, 200));
        }
        // Come fa ogni riga in vista quando cambia.
        for (int i = 0; i < 50; i++) {
            assertFalse(selection.isSelected(i));
        }
        assertEquals(6_000, lines.size());
        assertEquals(0, selection.reads, "indici letti senza righe scelte");
        assertEquals(0, events[0]);
        assertTrue(selection.isEmpty());
    }

    /**
     * I passi di {@code SelectedIndicesList.get} di JavaFX 25.0.5 per leggere in
     * ordine tutti gli indici scelti: riparte dal primo quando l'ultimo letto non
     * è minore del numero delle righe scelte.
     */
    private static long javaFxSteps(List<Integer> indices) {
        BitSet bits = new BitSet();
        indices.forEach(bits::set);
        int size = bits.cardinality();
        long steps = 0;
        int last = -1;
        for (int i = 0; i < size; i++) {
            if (last < size) {
                last = bits.nextSetBit(last + 1);
                steps++;
            } else {
                last = bits.nextSetBit(0);
                steps++;
                for (int k = 0; k < i; k++) {
                    last = bits.nextSetBit(last + 1);
                    steps++;
                }
            }
            assertEquals(indices.get(i), last);
        }
        return steps;
    }

    @Test
    void sceltePagineEAvvisiACaso() {
        Random random = new Random(261);
        for (int round = 0; round < 300; round++) {
            TextLines lines = new TextLines();
            lines.setAll(texts("prima", random.nextInt(40) + 1));
            focus[0] = -1;
            Counted selection = new Counted(lines);
            // Chi ascolta ricostruisce le due liste dai soli avvisi.
            List<Integer> indices = new ArrayList<>();
            List<String> items = new ArrayList<>();
            selection.getSelectedIndices().addListener((ListChangeListener<Integer>) c -> follow(c, indices));
            selection.getSelectedItems().addListener((ListChangeListener<String>) c -> follow(c, items));
            TreeSet<Integer> expected = new TreeSet<>();
            for (int step = 0; step < 25; step++) {
                int size = lines.size();
                int a = random.nextInt(size);
                int b = random.nextInt(size);
                switch (random.nextInt(7)) {
                    case 0 -> {
                        selection.select(a);
                        expected.add(a);
                        assertEquals(a, selection.getSelectedIndex());
                    }
                    case 1 -> {
                        selection.clearSelection(a);
                        expected.remove(a);
                    }
                    case 2 -> {
                        selection.clearAndSelect(a);
                        expected.clear();
                        expected.add(a);
                    }
                    case 3 -> {
                        // Fuori dalla lista non si sceglie niente; l'ultima valida è quella corrente.
                        selection.selectIndices(a, b, size, -1);
                        expected.add(a);
                        expected.add(b);
                        assertEquals(b, selection.getSelectedIndex());
                        assertEquals(b, focus[0]);
                    }
                    case 4 -> {
                        selection.selectAll();
                        IntStream.range(0, size).forEach(expected::add);
                    }
                    default -> {
                        int count = random.nextInt(8) + 1;
                        TreeSet<Integer> where = new TreeSet<>();
                        while (where.size() < count) {
                            where.add(random.nextInt(size + count));
                        }
                        int[] at = where.stream().mapToInt(Integer::intValue).toArray();
                        List<String> chosen = List.copyOf(selection.getSelectedItems());
                        String lead = selection.getSelectedItem();
                        selection.insert(at, texts("passo " + step, count));
                        TreeSet<Integer> moved = new TreeSet<>();
                        expected.forEach(i -> moved.add(PendingLines.shifted(i, at)));
                        expected.clear();
                        expected.addAll(moved);
                        assertEquals(chosen, List.copyOf(selection.getSelectedItems()), "scelte altre righe");
                        assertEquals(lead, selection.getSelectedItem(), "la riga corrente cambia");
                    }
                }
                assertEquals(List.copyOf(expected), List.copyOf(selection.getSelectedIndices()));
                assertEquals(List.copyOf(selection.getSelectedIndices()), indices, "avvisi degli indici");
                assertEquals(List.copyOf(selection.getSelectedItems()), items, "avvisi delle righe");
                assertEquals(expected.isEmpty(), selection.isEmpty());
                for (int i = 0; i < lines.size(); i++) {
                    assertEquals(expected.contains(i), selection.isSelected(i));
                }
                int current = selection.getSelectedIndex();
                assertEquals(current < 0 ? null : lines.get(current), selection.getSelectedItem());
            }
        }
    }

    /** La riga corrente può stare dopo tutte le scelte: si sposta anche se le scelte restano ferme. */
    @Test
    void laRigaCorrenteNonSceltaSiSpostaConLeRigheNuove() {
        TextLines lines = new TextLines();
        lines.setAll(texts("prima", 8));
        Counted selection = new Counted(lines);
        selection.select(1);
        selection.select(5);
        selection.clearSelection(5);
        int[] events = {0};
        selection.getSelectedIndices().addListener((ListChangeListener<Integer>) c -> events[0]++);

        selection.insert(new int[] {3}, List.of("nuova"));

        assertEquals(List.of(1), List.copyOf(selection.getSelectedIndices()));
        assertEquals(6, selection.getSelectedIndex());
        assertEquals("prima 5", selection.getSelectedItem());
        assertEquals("prima 5", lines.get(selection.getSelectedIndex()));
        assertEquals(0, events[0], "le righe scelte non si sono mosse");
    }

    /** Se la riga era già scelta l'avviso dice solo righe tolte: Maiusc deve ripartire da lei lo stesso. */
    @Test
    void sceglierneUnaSolaSegnaDaDoveParteMaiusc() {
        TextLines lines = new TextLines();
        lines.setAll(texts("prima", 12));
        Counted selection = new Counted(lines);
        selection.clearAndSelect(9);
        assertEquals(9, anchor[0]);
        selection.selectRange(9, -1);
        assertEquals(10, selection.getSelectedIndices().size());
        List<Integer> seen = new ArrayList<>();
        selection.getSelectedIndices().addListener((ListChangeListener<Integer>) c -> seen.add(anchor[0]));

        selection.clearAndSelect(0);

        assertEquals(List.of(0), List.copyOf(selection.getSelectedIndices()));
        assertEquals(List.of(0), seen, "la partenza si segna prima dell'avviso");
    }

    private static <T> void follow(ListChangeListener.Change<? extends T> change, List<T> mirror) {
        while (change.next()) {
            List<T> gone = mirror.subList(change.getFrom(), change.getFrom() + change.getRemovedSize());
            assertEquals(List.copyOf(change.getRemoved()), List.copyOf(gone), "tolte altre righe");
            gone.clear();
            mirror.addAll(change.getFrom(), change.getAddedSubList());
        }
    }

    @Test
    void conUnTestoNuovoRestanoSceltiSoloITestiUguali() {
        TextLines lines = new TextLines();
        lines.setAll(List.of("a", "b", "c", "d"));
        Counted selection = new Counted(lines);
        List<String> items = new ArrayList<>();
        selection.getSelectedItems().addListener((ListChangeListener<String>) c -> follow(c, items));
        selection.selectIndices(0, 2, 1);

        lines.setAll(List.of("a", "b", "x", "d", "e"));
        assertEquals(List.of(0, 1), List.copyOf(selection.getSelectedIndices()));
        assertEquals(List.of("a", "b"), items);
        assertEquals(1, selection.getSelectedIndex());

        // La riga corrente è un'altra: non resta scelto niente.
        lines.setAll(List.of("a", "y"));
        assertTrue(selection.isEmpty());
        assertEquals(-1, selection.getSelectedIndex());
        assertEquals(List.of(), items);

        selection.selectAll();
        lines.clear();
        assertTrue(selection.isEmpty());
        assertFalse(selection.isSelected(0));
        assertEquals(List.of(), items);
    }
}
