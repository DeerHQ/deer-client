package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecentFilesTest {
    private static String p(String name) {
        return RecentFiles.normalize(Path.of(name));
    }

    @Test
    void ilFileAppenaApertoVaInCima() {
        List<String> list = RecentFiles.add(List.of(p("a.sql"), p("b.sql")), Path.of("c.sql"), 10);
        assertEquals(List.of(p("c.sql"), p("a.sql"), p("b.sql")), list);
    }

    @Test
    void unFileGiaInElencoSaleInCimaSenzaDoppioni() {
        List<String> list = RecentFiles.add(List.of(p("a.sql"), p("b.sql"), p("c.sql")), Path.of("b.sql"), 10);
        assertEquals(List.of(p("b.sql"), p("a.sql"), p("c.sql")), list);
    }

    @Test
    void lElencoNonSuperaIlMassimo() {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            list = RecentFiles.add(list, Path.of("f" + i + ".sql"), 10);
        }
        assertEquals(10, list.size());
        assertEquals(p("f24.sql"), list.getFirst());
        assertEquals(p("f15.sql"), list.getLast());
    }

    @Test
    void percorsiDiversiDelloStessoFileContanoUnaVolta() {
        List<String> list = RecentFiles.add(List.of(p("x/a.sql")), Path.of("x/../x/a.sql"), 10);
        assertEquals(List.of(p("x/a.sql")), list);
    }

    @Test
    void unFileSparitoSiToglie() {
        assertEquals(List.of(p("a.sql")), RecentFiles.remove(List.of(p("a.sql"), p("b.sql")), Path.of("b.sql")));
    }

    @Test
    void lEtichettaMostraNomeECartella() {
        String label = RecentFiles.label(p("cartella/q.sql"));
        assertTrue(label.startsWith("q.sql  ("), label);
        assertTrue(label.contains("cartella"), label);
    }
}
