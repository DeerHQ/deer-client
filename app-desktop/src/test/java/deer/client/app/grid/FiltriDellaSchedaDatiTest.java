package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.widgets.CompletionItem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FiltriDellaSchedaDatiTest {

    @Test
    void laCronologiaMetteInTestaSenzaDoppioniEneTieneVenti() {
        List<String> h = List.of("a = 1", "b = 2");
        assertEquals(List.of("b = 2", "a = 1"), FilterHistory.push(h, "  b = 2 ", 20));
        assertEquals(h, FilterHistory.push(h, "   ", 20));
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            many = FilterHistory.push(many, "id = " + i, FilterHistory.MAX_HISTORY);
        }
        assertEquals(FilterHistory.MAX_HISTORY, many.size());
        assertEquals("id = 29", many.getFirst());
        assertEquals("id = 10", many.getLast());
    }

    @Test
    void cronologiaEFiltroPredefinitoSiSalvanoPerTabellaESiRileggono(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(FilterHistory.FILE_NAME);
        FilterHistory store = new FilterHistory(file);
        String ordini = FilterHistory.key("p1", "ordini");
        String clienti = FilterHistory.key("p1", "clienti");
        store.remember(ordini, "importo > 10", "id DESC");
        store.remember(ordini, "importo > 20", "");
        store.remember(clienti, "nome LIKE 'A%'", "");
        store.setDefault(ordini, new FilterHistory.DefaultFilter("cliente_id = 2", "importo"));
        assertTrue(Files.readString(file).contains("cliente_id = 2"));

        FilterHistory again = new FilterHistory(file);
        assertEquals(List.of("importo > 20", "importo > 10"), again.whereHistory(ordini));
        assertEquals(List.of("id DESC"), again.orderHistory(ordini));
        assertEquals(List.of("nome LIKE 'A%'"), again.whereHistory(clienti));
        assertEquals(new FilterHistory.DefaultFilter("cliente_id = 2", "importo"), again.defaultFilter(ordini)
                .orElseThrow());
        assertTrue(again.defaultFilter(clienti).isEmpty());

        again.setDefault(ordini, null);
        assertTrue(new FilterHistory(file).defaultFilter(ordini).isEmpty());
        assertEquals(2, new FilterHistory(file).whereHistory(ordini).size(), "togliere il predefinito lascia la storia");
    }

    @Test
    void unFileRovinatoValeComeVuoto(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(FilterHistory.FILE_NAME);
        Files.writeString(file, "{non json");
        FilterHistory store = new FilterHistory(file);
        assertTrue(store.whereHistory("x").isEmpty());
        store.remember("x", "a = 1", "");
        assertEquals(List.of("a = 1"), new FilterHistory(file).whereHistory("x"));
    }

    private static List<String> labels(List<CompletionItem> items) {
        return items.stream().map(CompletionItem::label).toList();
    }

    @Test
    void ilCompletamentoProponePrimaLeColonnePoiOperatoriEParoleChiave() {
        FilterCompletion where = new FilterCompletion(List.of("id", "importo", "cliente_id", "Data Ordine"),
                SqlLiterals.STANDARD_QUOTER, false);
        List<CompletionItem> items = where.complete("importo > 10 AND im", 19);
        assertEquals("importo", items.getFirst().label());
        assertEquals(17, items.getFirst().replaceStart());
        assertEquals(19, items.getFirst().replaceEnd());
        assertFalse(labels(items).contains("id"));

        List<String> all = labels(where.complete("", 0));
        assertTrue(all.indexOf("cliente_id") < all.indexOf("AND"));
        assertTrue(all.containsAll(List.of("IS NULL", "LIKE", "IN ()", "=", "<>")));

        assertTrue(labels(where.complete("cliente_id i", 12)).containsAll(List.of("IS NULL", "IS NOT NULL", "IN ()")));
        assertFalse(labels(where.complete("cliente_id i", 12)).contains("LIKE"));
        // Una colonna con lo spazio si inserisce quotata dal dialetto.
        CompletionItem spaced = where.complete("da", 2).getFirst();
        assertEquals("Data Ordine", spaced.label());
        assertEquals("\"Data Ordine\"", spaced.insertText());
        // Dentro una stringa niente proposte.
        assertTrue(where.complete("nome = 'im", 10).isEmpty());
        // Anche a metà nome, dopo quelle che cominciano così.
        assertEquals(List.of("id", "cliente_id"), labels(where.complete("id", 2)).subList(0, 2));
    }

    @Test
    void ilCompletamentoDiOrderByProponeAscEDesc() {
        FilterCompletion order = new FilterCompletion(List.of("id", "nome"), SqlLiterals.STANDARD_QUOTER, true);
        assertEquals(List.of("DESC"), labels(order.complete("nome de", 7)));
        assertTrue(labels(order.complete("nome ", 5)).containsAll(List.of("ASC", "DESC", "NULLS FIRST")));
        assertFalse(labels(order.complete("", 0)).contains("AND"));
    }
}
