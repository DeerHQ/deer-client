package deer.client.transfer.mock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

class DatiDiProvaTest {

    private static MockColumn col(String name, int type, GeneratorSpec spec) {
        return new MockColumn(name, type, "", 0, true, spec);
    }

    private static List<MockColumn> tutte() {
        return List.of(
                col("id", Types.INTEGER, GeneratorSpec.of(GeneratorKind.SEQUENCE).withRange("10", "").withStep(5)),
                col("n", Types.INTEGER, GeneratorSpec.of(GeneratorKind.INTEGER).withRange("-3", "3")),
                col("prezzo", Types.DECIMAL, GeneratorSpec.of(GeneratorKind.DECIMAL).withRange("1", "2")
                        .withStep(2)),
                col("giorno", Types.DATE, GeneratorSpec.of(GeneratorKind.DATE).withRange("2026-01-01",
                        "2026-01-31")),
                col("ora", Types.TIMESTAMP, GeneratorSpec.of(GeneratorKind.DATETIME)),
                col("stato", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.LIST).withValues("nuovo, pagato,spedito")),
                col("codice", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.REGEX).withPattern("[A-Z]{2}-\\d{3}")),
                col("nome", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.FIRST_NAME)),
                col("cognome", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.LAST_NAME).withLanguage("en")),
                col("citta", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.CITY)),
                col("via", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.STREET)),
                col("mail", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.EMAIL)),
                col("tel", Types.VARCHAR, GeneratorSpec.of(GeneratorKind.PHONE).withLanguage("en")),
                col("ok", Types.BOOLEAN, GeneratorSpec.of(GeneratorKind.BOOLEAN)),
                col("auto", Types.INTEGER, GeneratorSpec.of(GeneratorKind.SKIP)));
    }

    @Test
    void conLoStessoSemeLeRigheSonoLeStesse() {
        var a = new MockDataGenerator(tutte(), List.of(), 42, 200).take(200);
        var b = new MockDataGenerator(tutte(), List.of(), 42, 200).take(200);
        var c = new MockDataGenerator(tutte(), List.of(), 43, 200).take(200);
        assertEquals(a, b);
        assertNotEquals(a, c);
        assertEquals(14, a.getFirst().size(), "la colonna saltata non c'è");
    }

    @Test
    void cambiareUnaColonnaNonCambiaLeAltre() {
        var cols = tutte();
        var changed = new java.util.ArrayList<>(cols);
        changed.set(1, cols.get(1).withSpec(GeneratorSpec.of(GeneratorKind.INTEGER).withRange("100", "200")));
        var a = new MockDataGenerator(cols, List.of(), 7, 50).take(50);
        var b = new MockDataGenerator(changed, List.of(), 7, 50).take(50);
        for (int i = 0; i < 50; i++) {
            assertEquals(a.get(i).get(7), b.get(i).get(7), "il nome della riga " + i);
        }
    }

    @Test
    void ogniGeneratoreRispettaISuoiParametri() {
        var rows = new MockDataGenerator(tutte(), List.of(), 1, 500).take(500);
        for (int i = 0; i < rows.size(); i++) {
            var r = rows.get(i);
            assertEquals(10L + 5L * i, r.get(0));
            long n = (Long) r.get(1);
            assertTrue(n >= -3 && n <= 3, "intero " + n);
            BigDecimal p = (BigDecimal) r.get(2);
            assertTrue(p.compareTo(BigDecimal.ONE) >= 0 && p.compareTo(BigDecimal.TWO) <= 0 && p.scale() == 2, "" + p);
            LocalDate d = (LocalDate) r.get(3);
            assertTrue(!d.isBefore(LocalDate.of(2026, 1, 1)) && !d.isAfter(LocalDate.of(2026, 1, 31)));
            assertTrue(List.of("nuovo", "pagato", "spedito").contains(r.get(5)));
            assertTrue(((String) r.get(6)).matches("[A-Z]{2}-\\d{3}"), (String) r.get(6));
            assertTrue(WordLists.FIRST_IT.contains(r.get(7)));
            assertTrue(WordLists.LAST_EN.contains(r.get(8)));
            assertTrue(WordLists.CITY_IT.contains(r.get(9)));
            assertTrue(((String) r.get(10)).matches(".+ \\d+"), (String) r.get(10));
            assertTrue(((String) r.get(11)).matches("[a-z.]+\\d*@example\\.(com|org|net)"), (String) r.get(11));
            assertTrue(((String) r.get(12)).startsWith("+44 7700 900"));
        }
    }

    @Test
    void lePercentualiDiNullEIValoriUniciSiRispettano() {
        var cols = List.of(
                col("a", Types.INTEGER, GeneratorSpec.of(GeneratorKind.INTEGER).withRange("1", "1000")
                        .withNullPercent(30)),
                col("b", Types.INTEGER, GeneratorSpec.of(GeneratorKind.INTEGER).withRange("1", "300").withUnique(true)));
        var rows = new MockDataGenerator(cols, List.of(), 5, 300).take(300);
        long nulls = rows.stream().filter(r -> r.get(0) == null).count();
        assertTrue(nulls > 50 && nulls < 130, "circa il 30%: " + nulls);
        assertEquals(300, new HashSet<>(rows.stream().map(r -> r.get(1)).toList()).size());
        var troppi = new MockDataGenerator(cols, List.of(), 5, 301);
        assertThrows(IllegalStateException.class, () -> troppi.take(301));
    }

    @Test
    void leChiaviEsterneUsanoTupleEsistentiAncheComposte() {
        var parent = new ParentKeys(List.of("ord_anno", "ord_num"), List.of(List.of(2025, 1), List.of(2025, 2),
                List.of(2026, 7)));
        var cols = List.of(col("ord_anno", Types.INTEGER, GeneratorSpec.of(GeneratorKind.FOREIGN_KEY)),
                col("ord_num", Types.INTEGER, GeneratorSpec.of(GeneratorKind.FOREIGN_KEY)));
        var rows = new MockDataGenerator(cols, List.of(parent), 9, 100).take(100);
        for (var r : rows) {
            assertTrue(parent.tuples().contains(r), "tupla esistente: " + r);
        }
        assertThrows(IllegalArgumentException.class, () -> new MockDataGenerator(cols,
                List.of(new ParentKeys(List.of("ord_anno", "ord_num"), List.of())), 1, 1));
    }

    @Test
    void leEspressioniRegolariSempliciSiGenerano() {
        var r = new SplittableRandom(3);
        for (int i = 0; i < 200; i++) {
            assertTrue(new RegexGenerator("(rosso|verde|blu)-[0-9a-f]{4}").generate(r)
                    .matches("(rosso|verde|blu)-[0-9a-f]{4}"));
            assertTrue(new RegexGenerator("^[^0-9 ]+\\.x?$").generate(r).matches("[^0-9 ]+\\.x?"));
            assertTrue(new RegexGenerator("\\w{2,5}").generate(r).matches("\\w{2,5}"));
        }
        assertThrows(IllegalArgumentException.class, () -> new RegexGenerator("(a)\\1"));
        assertThrows(IllegalArgumentException.class, () -> new RegexGenerator("[z-a]"));
        assertThrows(IllegalArgumentException.class, () -> new RegexGenerator("(abc"));
    }

    @Test
    void iGeneratoriPropostiSeguonoNomeETipo() {
        var t = new TableInfo(new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false),
                List.of(new ColumnDef("id", "INTEGER", Types.INTEGER, 10, 0, false, null, false, "", 1),
                        new ColumnDef("email", "VARCHAR", Types.VARCHAR, 100, 0, true, null, false, "", 2),
                        new ColumnDef("citta", "TEXT", Types.VARCHAR, 0, 0, true, null, false, "", 3),
                        new ColumnDef("gruppo_id", "INTEGER", Types.INTEGER, 10, 0, true, null, false, "", 4),
                        new ColumnDef("creato", "TIMESTAMP", Types.TIMESTAMP, 0, 0, true, null, false, "", 5),
                        new ColumnDef("seriale", "INTEGER", Types.INTEGER, 10, 0, false, null, true, "", 6)),
                List.of("id"), List.of(new ForeignKeyDef("", List.of("gruppo_id"), null, "gruppi", List.of("id"),
                        null, null)), List.of(), "");
        var kinds = MockPlans.suggest(t, "it").stream().map(c -> c.spec().kind()).toList();
        assertEquals(List.of(GeneratorKind.SEQUENCE, GeneratorKind.EMAIL, GeneratorKind.CITY,
                GeneratorKind.FOREIGN_KEY, GeneratorKind.DATETIME, GeneratorKind.SKIP), kinds);
    }

    /** MySQL tiene in un {@code YEAR} solo gli anni dal 1901 al 2155. */
    @Test
    void unAnnoDiMySqlRiceveAnniVeri() {
        var t = new TableInfo(new MetaNode(MetaKind.TABLE, "bilanci", null, null, null, null, "", false),
                List.of(new ColumnDef("esercizio", "YEAR", Types.SMALLINT, 4, 0, true, null, false, "", 1)),
                List.of(), List.of(), List.of(), "");
        var spec = MockPlans.suggest(t, "it").getFirst().spec();
        assertEquals(GeneratorKind.INTEGER, spec.kind());
        assertTrue(Integer.parseInt(spec.from()) >= 1901 && Integer.parseInt(spec.to()) <= 2155, spec.toString());
        // Da 1, come una chiave intera, MySQL leggerebbe 2001, 2002… e rifiuterebbe la centesima riga.
        var key = new TableInfo(t.table(), t.columns(), List.of("esercizio"), List.of(), List.of(), "");
        var sequence = MockPlans.suggest(key, "it").getFirst().spec();
        assertEquals(GeneratorKind.SEQUENCE, sequence.kind());
        assertEquals("1901", sequence.from());
    }

    @Test
    void unaColonnaCalcolataNonSiScriveNemmenoScegliendoUnGeneratore() {
        var t = new TableInfo(new MetaNode(MetaKind.TABLE, "movimenti", null, null, null, null, "", false),
                List.of(new ColumnDef("prezzo", "int4", Types.INTEGER, 10, 0, true, null, false, "", 1),
                        new ColumnDef("totale", "int4", Types.INTEGER, 10, 0, true, "(prezzo * 2)", false, "", 2,
                                true)), List.of(), List.of(), List.of(), "");
        var plan = MockPlans.suggest(t, "it");
        assertEquals(GeneratorKind.SKIP, plan.get(1).spec().kind());
        var forced = plan.stream().map(c -> c.withSpec(GeneratorSpec.of(GeneratorKind.INTEGER)
                .withRange("0", "1000"))).toList();
        assertEquals(List.of("prezzo"), new MockDataGenerator(forced, List.of(), 724, 12).columnNames());
    }
}
