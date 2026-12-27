package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlFunctionsTest {
    private static final Map<String, String> DIALETTO = Map.of("NVL", "valore se nullo", "listagg", "concatena");

    private static List<String> names(Map<String, String> specific) {
        return SqlFunctions.forDialect(specific).stream().map(SqlFunctions.Function::name).toList();
    }

    @Test
    void ilDialettoAggiungeLeSueFunzioniAlleComuni() {
        assertTrue(names(DIALETTO).containsAll(List.of("COUNT", "COALESCE", "NVL", "LISTAGG")));
        assertFalse(names(DIALETTO).contains("NOW"));
    }

    @Test
    void senzaDialettoRestanoLeComuni() {
        assertTrue(names(Map.of()).containsAll(List.of("COUNT", "NOW", "ROW_NUMBER")));
        assertTrue(names(null).contains("NOW"));
        assertFalse(names(Map.of()).contains("NVL"));
    }

    @Test
    void ilCompletatoreProponeLeFunzioniDelDialetto() {
        String text = "select nv";
        List<Completion> out = new SqlCompleter(DIALETTO).complete(text, text.length(), SqlFlavor.ORACLE,
                CatalogView.EMPTY);
        assertTrue(out.stream().anyMatch(c -> c.label().equals("NVL") && c.kind() == Completion.Kind.FUNCTION));
        List<Completion> generic = new SqlCompleter().complete(text, text.length(), SqlFlavor.ORACLE,
                CatalogView.EMPTY);
        assertFalse(generic.stream().anyMatch(c -> c.label().equals("NVL")));
    }
}
