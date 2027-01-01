package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.TableSetCompare.Item;
import deer.client.engine.TableSetCompare.Status;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il confronto di più tabelle e il suo script, su SQLite con le chiavi esterne attive. */
class ConfrontoTabelleTest {

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    private static void run(DatabaseSession s, String... sql) {
        for (String st : sql) {
            s.execute(st, new ExecutionOptions(100, 1000, true)).join();
        }
    }

    @Test
    void loScriptNellOrdineDelleChiaviRendeUgualiLeTabelleEUnaSenzaChiaveResta(@TempDir Path dir) throws Exception {
        var factory = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
        try (var left = factory.open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null);
                var right = factory.open(TransazioniSmartTest.sqlite(dir.resolve("b.db"), true,
                        ConnectionOptions.DEFAULTS), null)) {
            for (DatabaseSession s : List.of(left, right)) {
                run(s, "PRAGMA foreign_keys = ON",
                        "CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, nota TEXT, saldo REAL)",
                        "CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente INTEGER REFERENCES clienti(id))",
                        "CREATE TABLE diario (testo TEXT)");
            }
            run(left, "INSERT INTO clienti VALUES (1, 'Ada', 'x', 10.0), (2, 'Alan', 'y', 5)",
                    "INSERT INTO ordini VALUES (10, 2)", "INSERT INTO diario VALUES ('a')");
            run(right, "INSERT INTO clienti VALUES (1, 'Ada', 'diversa', 10.001), (3, 'Grace', NULL, 1)",
                    "INSERT INTO ordini VALUES (11, 3)", "INSERT INTO diario VALUES ('b')");
            // Il figlio è elencato prima del padre: l'ordine lo decidono le chiavi.
            List<Item> items = new ArrayList<>(List.of(
                    new Item(table("ordini"), table("ordini")),
                    new Item(table("clienti"), table("clienti"), true, List.of(), "", List.of("nota"),
                            new BigDecimal("0.01"), 0),
                    new Item(table("diario"), table("diario"))));
            var outcomes = new TableSetCompare().run(left, right, items, List.of(), o -> { }).join();
            assertEquals(List.of(Status.DIFFERENT, Status.DIFFERENT, Status.NOT_COMPARABLE),
                    outcomes.stream().map(TableSetCompare.Outcome::status).toList());
            assertEquals(0, outcomes.get(1).result().different(), "nota esclusa e saldo entro lo scarto");
            String script = TableSetCompare.script(outcomes, right);
            run(right, script.lines().filter(l -> l.startsWith("INSERT") || l.startsWith("DELETE")
                    || l.startsWith("UPDATE")).map(l -> l.substring(0, l.lastIndexOf(';'))).toArray(String[]::new));
            var again = new TableSetCompare().run(left, right, items, outcomes, o -> { }).join();
            // Gli esiti finiti si tengono: la ripresa non rilegge.
            assertEquals(outcomes, again);
            var fresh = new TableSetCompare().run(left, right, items, List.of(), o -> { }).join();
            assertEquals(Status.EQUAL, fresh.get(0).status());
            assertEquals(Status.EQUAL, fresh.get(1).status());
            assertFalse(TableSetCompare.allEqual(fresh), "la tabella senza chiave non rende uguale l'insieme");
            var filtered = new TableSetCompare().run(left, right, List.of(new Item(table("clienti"),
                    table("clienti"), true, List.of(), "id = 2", List.of(), BigDecimal.ZERO, 0)), List.of(), o -> { })
                    .join();
            assertTrue(TableSetCompare.allEqual(filtered));
        }
    }
}
