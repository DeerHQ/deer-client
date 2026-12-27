package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import java.math.BigDecimal;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** La vista a testo quando le righe arrivano a pagine: aggiungere le righe nuove da' lo stesso testo. */
class TestoAPagineTest {
    private static final List<ColumnInfo> COLUMNS = List.of(new ColumnInfo("id", "INTEGER", Types.INTEGER),
            new ColumnInfo("nome", "TEXT", Types.VARCHAR), new ColumnInfo("credito", "NUMERIC", Types.NUMERIC),
            new ColumnInfo("nota", "TEXT", Types.VARCHAR));

    private static List<List<Object>> rows(Random random, int count, int longest) {
        List<List<Object>> rows = new ArrayList<>(count);
        for (int r = 0; r < count; r++) {
            String note = "n".repeat(random.nextInt(longest + 1)) + (random.nextInt(9) == 0 ? "\nseconda riga" : "");
            rows.add(Arrays.asList(random.nextInt(1 << random.nextInt(20)),
                    random.nextInt(6) == 0 ? null : "cliente " + random.nextInt(1 << random.nextInt(12)),
                    random.nextInt(4) == 0 ? null : new BigDecimal(random.nextInt(100_000) + ".50"),
                    random.nextBoolean() ? note : "è già qui"));
        }
        return rows;
    }

    @Test
    void aggiungereLePagineDaLoStessoTestoDiTutteLeRigheInsieme() {
        Random random = new Random(115);
        int appended = 0;
        int rewritten = 0;
        for (int round = 0; round < 60; round++) {
            int max = new int[] {4, 12, 40, 1000}[round % 4];
            List<List<Object>> all = rows(random, 30 + random.nextInt(500), 3 + random.nextInt(30));
            TextTable.Appender writer = new TextTable.Appender(COLUMNS, max);
            int loaded = random.nextInt(20);
            StringBuilder text = new StringBuilder(writer.start(all.subList(0, loaded)));
            while (loaded < all.size()) {
                int next = Math.min(all.size(), loaded + random.nextInt(50));
                String tail = writer.append(all.subList(loaded, next));
                loaded = next;
                if (tail == null) {
                    // Una colonna si allarga: il testo si riscrive, come fa la vista.
                    text.setLength(0);
                    text.append(writer.start(all.subList(0, loaded)));
                    rewritten++;
                } else {
                    text.append(tail);
                    appended++;
                }
                assertEquals(TextTable.format(COLUMNS, all.subList(0, loaded), max), text.toString(),
                        "larghezza " + max + " dopo " + loaded + " righe");
            }
        }
        assertTrue(appended > rewritten, "le pagine si aggiungono quasi sempre: " + appended + " su "
                + (appended + rewritten));
        assertTrue(rewritten > 0, "la prova passa anche da una colonna che si allarga");
    }

    @Test
    void lePagineInMezzoDannoLoStessoTestoDelleRigheOrdinate() {
        // Come con un ordinamento acceso: ogni pagina finisce in mezzo alle righe già scritte.
        Random random = new Random(261);
        java.util.Comparator<List<Object>> byId = java.util.Comparator.comparingInt(r -> (Integer) r.get(0));
        int inserted = 0;
        for (int round = 0; round < 40; round++) {
            int max = new int[] {4, 12, 40, 1000}[round % 4];
            List<List<Object>> all = rows(random, 30 + random.nextInt(400), 3 + random.nextInt(30));
            TextTable.Appender writer = new TextTable.Appender(COLUMNS, max);
            List<List<Object>> shown = new ArrayList<>();
            List<String> lines = new ArrayList<>(writer.startLines(shown));
            int header = lines.size();
            int loaded = 0;
            while (loaded < all.size()) {
                int next = Math.min(all.size(), loaded + 1 + random.nextInt(50));
                List<List<Object>> page = new ArrayList<>(all.subList(loaded, next));
                loaded = next;
                List<List<Object>> after = new ArrayList<>(shown);
                after.addAll(page);
                after.sort(byId);
                // Le posizioni delle righe nuove nelle righe ordinate, in ordine crescente.
                List<Integer> at = new ArrayList<>();
                java.util.IdentityHashMap<Object, Boolean> fresh = new java.util.IdentityHashMap<>();
                page.forEach(r -> fresh.put(r, true));
                List<List<Object>> added = new ArrayList<>();
                for (int k = 0; k < after.size(); k++) {
                    if (fresh.containsKey(after.get(k))) {
                        at.add(k);
                        added.add(after.get(k));
                    }
                }
                List<String> text = writer.appendLines(added);
                if (text == null) {
                    lines = new ArrayList<>(writer.startLines(after));
                } else {
                    for (int k = 0; k < at.size(); k++) {
                        lines.add(header + at.get(k), text.get(k));
                    }
                    inserted++;
                }
                shown = after;
                StringBuilder got = new StringBuilder();
                lines.forEach(l -> got.append(l).append('\n'));
                assertEquals(TextTable.format(COLUMNS, shown, max), got.toString(),
                        "larghezza " + max + " dopo " + loaded + " righe");
            }
        }
        assertTrue(inserted > 0, "la prova passa anche da pagine inserite senza riscrivere");
    }

    @Test
    void leRigheInMezzoEntranoInUnPassaggioComeUnaAllaVolta() {
        Random random = new Random(430);
        for (int round = 0; round < 500; round++) {
            List<Integer> list = new ArrayList<>();
            for (int i = random.nextInt(60); i > 0; i--) {
                list.add(-i);
            }
            List<Integer> added = new ArrayList<>();
            int[] at = new int[random.nextInt(20)];
            // Posizioni crescenti nella lista finale: a volte in testa, a volte tutte in fondo.
            List<Integer> positions = new ArrayList<>();
            for (int i = 0; i < list.size() + at.length; i++) {
                positions.add(i);
            }
            if (round % 5 != 0) {
                Collections.shuffle(positions, random);
            } else {
                Collections.reverse(positions);
            }
            List<Integer> chosen = new ArrayList<>(positions.subList(0, at.length));
            Collections.sort(chosen);
            List<Integer> expected = new ArrayList<>(list);
            for (int i = 0; i < at.length; i++) {
                at[i] = chosen.get(i);
                added.add(i);
                expected.add(at[i], i);
            }
            TextResultsView.insertAt(list, at, added);
            assertEquals(expected, list, "posizioni " + Arrays.toString(at));
        }
    }

    @Test
    void unaRigaPiuLargaDellaColonnaFaRiscrivereIlTesto() {
        List<ColumnInfo> columns = List.of(new ColumnInfo("n", "INTEGER", Types.INTEGER),
                new ColumnInfo("nome", "TEXT", Types.VARCHAR));
        TextTable.Appender writer = new TextTable.Appender(columns, 8);
        assertEquals("""
                n  | nome
                ---+-----
                 1 | Ada
                10 | Alan
                """, writer.start(List.of(List.of(1, "Ada"), List.of(10, "Alan"))));
        assertEquals(" 7 | Bo\n", writer.append(List.of(List.of(7, "Bo"))));
        assertNull(writer.append(List.of(Arrays.asList(12, null))), "[NULL] in una colonna da quattro");
        assertNull(writer.append(List.of(List.of(100, "Eva"))), "tre cifre in una colonna da due");
        assertNull(writer.append(List.of(List.of(3, "Grace"))), "cinque lettere in una colonna da quattro");
        assertEquals(" 8 | Cleo\n", writer.append(List.of(List.of(8, "Cleo"))), "un rifiuto non cambia le larghezze");
        assertEquals("""
                n   | nome
                ----+------
                  1 | Ada
                100 | Grace
                """, writer.start(List.of(List.of(1, "Ada"), List.of(100, "Grace"))));
        // Alla larghezza massima la colonna non si allarga piu': un valore piu' lungo si tronca e si aggiunge.
        assertNull(writer.append(List.of(List.of(2, "Margaret"))));
        writer.start(List.of(List.of(2, "Margaret")));
        assertNotNull(writer.append(List.of(List.of(3, "Margaret Hamilton"))));
        assertEquals("3 | Margare…\n", writer.append(List.of(List.of(3, "Margaret Hamilton"))));
    }

    @Test
    void senzaColonneNonCeTesto() {
        TextTable.Appender writer = new TextTable.Appender(List.of(), 40);
        assertEquals("", writer.start(List.of(List.of(1))));
        assertEquals("", writer.append(List.of(List.of(2))));
    }

    @Test
    void ilTestoScrittoAParteRiceveLeRigheArrivateNelFrattempo() {
        // La vista scrive fuori dal thread JavaFX: intanto arrivano pagine in fondo e in mezzo.
        Random random = new Random(50);
        int extended = 0;
        int rewritten = 0;
        for (int round = 0; round < 60; round++) {
            int max = new int[] {4, 12, 40, 1000}[round % 4];
            List<List<Object>> shown = rows(random, random.nextInt(200), 3 + random.nextInt(30));
            TextResultsView.Formatted done = TextResultsView.Formatted.of(new TextTable.Appender(COLUMNS, max),
                    new ArrayList<>(shown));
            for (int page = 0; page < 5; page++) {
                for (List<Object> row : rows(random, random.nextInt(20), 3 + random.nextInt(30))) {
                    shown.add(random.nextBoolean() ? shown.size() : random.nextInt(shown.size() + 1), row);
                }
                TextResultsView.Formatted next = done.extend(new ArrayList<>(shown), false, () -> false);
                if (next == null) {
                    next = done.extend(new ArrayList<>(shown), true, () -> false);
                    rewritten++;
                } else {
                    extended++;
                }
                done = next;
                assertEquals(TextTable.format(COLUMNS, shown, max), String.join("\n", done.lines()) + "\n",
                        "larghezza " + max + " con " + shown.size() + " righe");
            }
        }
        assertTrue(extended > 0, "righe aggiunte senza riscrivere");
        assertTrue(rewritten > 0, "la prova passa anche da una colonna che si allarga");
    }

    @Test
    void unaFormattazioneSuperataSiFerma() {
        AtomicInteger written = new AtomicInteger();
        Object value = new Object() {
            @Override
            public String toString() {
                written.incrementAndGet();
                return "x";
            }
        };
        List<List<Object>> rows = Collections.nCopies(10_000, List.of(1, value, 2, "y"));
        AtomicBoolean superseded = new AtomicBoolean();
        assertThrows(CancellationException.class, () -> TextResultsView.Formatted.of(
                new TextTable.Appender(COLUMNS, 40), rows, () -> superseded.getAndSet(true)));
        assertTrue(written.get() > 0 && written.get() < 1000, "righe formattate dopo lo stop: " + written.get());
    }
}
