package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import javafx.collections.ListChangeListener;
import org.junit.jupiter.api.Test;

/** Le pagine in mezzo al testo entrano nella lista tutte insieme, con un avviso solo. */
class RigheInAttesaTest {

    /** Posizioni crescenti, nella lista che ne risulta, per {@code count} righe nuove in {@code size} righe. */
    private static int[] positions(Random random, int size, int count) {
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < size + count; i++) {
            all.add(i);
        }
        // A volte tutte in fondo, come senza ordinamento.
        if (random.nextInt(4) == 0) {
            Collections.reverse(all);
        } else {
            Collections.shuffle(all, random);
        }
        return all.subList(0, count).stream().mapToInt(Integer::intValue).sorted().toArray();
    }

    @Test
    void pagineComposteDannoLeRigheDiUnaAllaVolta() {
        Random random = new Random(261);
        for (int round = 0; round < 300; round++) {
            TextLines lines = new TextLines();
            List<String> mirror = new ArrayList<>();
            int[] changes = {0};
            int[] ranges = {0};
            // Chi ascolta ricostruisce la lista dai soli tratti del cambiamento.
            lines.addListener((ListChangeListener<String>) change -> {
                changes[0]++;
                while (change.next()) {
                    ranges[0]++;
                    mirror.subList(change.getFrom(), change.getFrom() + change.getRemovedSize()).clear();
                    mirror.addAll(change.getFrom(), change.getAddedSubList());
                }
            });
            List<String> expected = new ArrayList<>();
            for (int i = random.nextInt(60); i > 0; i--) {
                expected.add("prima " + i);
            }
            lines.setAll(expected);
            changes[0] = 0;
            ranges[0] = 0;
            int kept = expected.isEmpty() ? -1 : random.nextInt(expected.size());
            String keptText = kept < 0 ? null : expected.get(kept);

            PendingLines pending = new PendingLines();
            for (int page = random.nextInt(5) + 1; page > 0; page--) {
                int count = random.nextInt(15);
                int[] at = positions(random, expected.size(), count);
                List<String> added = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    added.add("pagina " + page + " riga " + i);
                    expected.add(at[i], added.get(i));
                }
                pending.add(at, added);
            }
            assertEquals(0, changes[0], "prima del fotogramma la lista non cambia");
            if (pending.isEmpty()) {
                continue;
            }
            int[] at = pending.at();
            lines.insert(at, pending.lines());

            assertEquals(expected, lines);
            assertEquals(expected, mirror, "i tratti annunciati non ricostruiscono la lista");
            assertEquals(1, changes[0], "un avviso solo, per quanti siano i tratti");
            assertTrue(ranges[0] <= at.length);
            if (keptText != null) {
                assertEquals(keptText, lines.get(PendingLines.shifted(kept, at)), "la riga di prima si ritrova");
            }
        }
    }

    @Test
    void svuotareERiempireSonoUnAvvisoSolo() {
        TextLines lines = new TextLines();
        lines.insert(new int[] {0, 1, 2}, List.of("a", "b", "c"));
        List<String> events = new ArrayList<>();
        lines.addListener((ListChangeListener<String>) change -> {
            while (change.next()) {
                events.add(change.getRemovedSize() + " tolte, " + change.getAddedSize() + " aggiunte");
            }
        });
        lines.setAll(List.of("d", "e"));
        lines.clear();
        lines.clear();
        assertEquals(List.of("3 tolte, 0 aggiunte", "0 tolte, 2 aggiunte", "2 tolte, 0 aggiunte"), events);
        assertArrayEquals(new Object[0], lines.toArray());
    }

    /**
     * Un testo riscritto non è annunciato come «sostituito»: la {@code ListView}
     * segnerebbe da rifare una riga alla volta, anche quelle fuori vista, e con
     * 50.000 righe è un fermo del thread JavaFX. Qui si contano, come le conta lei.
     */
    @Test
    void unTestoRiscrittoNonSegnaOgniRiga() {
        for (int count : new int[] {1, 50_000}) {
            TextLines lines = new TextLines();
            lines.setAll(Collections.nCopies(count, "prima"));
            int[] events = {0};
            int[] marked = {0};
            List<String> mirror = new ArrayList<>(lines);
            lines.addListener((ListChangeListener<String>) change -> {
                events[0]++;
                while (change.next()) {
                    if (change.wasReplaced()) {
                        marked[0] += change.getTo() - change.getFrom();
                    }
                }
                // Un altro che ascolta riparte dal primo tratto.
                change.reset();
                while (change.next()) {
                    mirror.subList(change.getFrom(), change.getFrom() + change.getRemovedSize()).clear();
                    mirror.addAll(change.getFrom(), change.getAddedSubList());
                }
            });
            List<String> after = Collections.nCopies(count, "dopo");
            lines.setAll(after);
            assertEquals(1, events[0], "un avviso solo");
            assertEquals(0, marked[0], "righe segnate una per una");
            assertEquals(after, mirror);
        }
    }
}
