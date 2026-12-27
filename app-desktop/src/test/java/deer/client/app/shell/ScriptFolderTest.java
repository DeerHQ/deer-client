package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La lettura della cartella degli script: filtro, ordine, profondità, una lettura del tipo per voce. */
class ScriptFolderTest {
    @TempDir
    Path dir;

    @Test
    void siVedonoLeCartelleEIFileSqlSenzaINomiCheComincianoConUnPunto() throws IOException {
        file("q.sql");
        file("MAIUSCOLE.SQL");
        file("note.txt");
        file(".nascosto.sql");
        file(".git/dentro.sql");
        file("vuota/leggimi.txt");
        file("cartella.sql/dentro.sql");
        assertEquals(List.of("cartella.sql/", "cartella.sql/dentro.sql", "vuota/", "MAIUSCOLE.SQL", "q.sql"),
                names(ScriptFolder.scan(dir, () -> false)));
    }

    @Test
    void primaLeCartellePoiIFileInOrdineAlfabeticoSenzaBadareAlleMaiuscole() throws IOException {
        for (String f : List.of("b.sql", "A.sql", "c.sql", "Zeta/z.sql", "alfa/2.sql", "alfa/1.sql", "alfa/sotto/x.sql")) {
            file(f);
        }
        assertEquals(List.of("alfa/", "alfa/sotto/", "alfa/sotto/x.sql", "alfa/1.sql", "alfa/2.sql", "Zeta/",
                "Zeta/z.sql", "A.sql", "b.sql", "c.sql"), names(ScriptFolder.scan(dir, () -> false)));
    }

    @Test
    void oltreIlLimiteDiProfonditaUnaCartellaSiVedeMaNonSiLegge() throws IOException {
        Path p = dir;
        for (int i = 1; i <= ScriptFolder.MAX_DEPTH + 2; i++) {
            p = Files.createDirectory(p.resolve("c" + i));
            Files.createFile(p.resolve("f" + i + ".sql"));
        }
        List<String> names = names(ScriptFolder.scan(dir, () -> false));
        assertTrue(names.stream().anyMatch(n -> n.endsWith("/f8.sql")), names::toString);
        assertTrue(names.stream().anyMatch(n -> n.endsWith("/c9/")), names::toString);
        assertTrue(names.stream().noneMatch(n -> n.endsWith("f9.sql") || n.endsWith("c10/")), names::toString);
    }

    @Test
    void ilTipoDiOgniVoceSiLeggeUnaVoltaSola() throws IOException {
        for (int i = 0; i < 40; i++) {
            file("f" + i + ".sql");
            file("d" + i + "/x.sql");
        }
        Map<Path, Integer> reads = new HashMap<>();
        ScriptFolder.scan(dir, () -> false, p -> {
            reads.merge(p, 1, Integer::sum);
            return Files.isDirectory(p) ? ScriptFolder.Kind.DIRECTORY : ScriptFolder.Kind.FILE;
        });
        assertEquals(120, reads.size());
        assertTrue(reads.values().stream().allMatch(n -> n == 1), reads::toString);
    }

    @Test
    void laCartellaMancanteSiCrea() throws IOException {
        Path missing = dir.resolve("a/b");
        assertEquals(List.of(), names(ScriptFolder.scan(missing, () -> false)));
        assertTrue(Files.isDirectory(missing));
    }

    @Test
    void unaCartellaCheNonSiLeggeDaUnErrore() throws IOException {
        file("sotto/x.sql");
        file("falsa.sql");
        assertThrows(NotDirectoryException.class, () -> ScriptFolder.scan(dir, () -> false,
                p -> ScriptFolder.Kind.DIRECTORY));
        Path taken = dir.resolve("falsa.sql");
        assertThrows(IOException.class, () -> ScriptFolder.scan(taken, () -> false));
    }

    @Test
    void unaLetturaSuperataSiFerma() throws IOException {
        file("1.sql");
        file("2.sql");
        file("3.sql");
        AtomicBoolean superseded = new AtomicBoolean();
        List<Path> read = new ArrayList<>();
        assertThrows(CancellationException.class, () -> ScriptFolder.scan(dir, superseded::get, p -> {
            read.add(p);
            superseded.set(true);
            return ScriptFolder.Kind.FILE;
        }));
        assertEquals(1, read.size());
    }

    private void file(String relative) throws IOException {
        Path p = dir.resolve(relative);
        Files.createDirectories(p.getParent());
        Files.createFile(p);
    }

    private List<String> names(ScriptFolder.Node root) {
        List<String> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private void collect(ScriptFolder.Node node, List<String> out) {
        for (ScriptFolder.Node c : node.children()) {
            Path base = node.entry().path().startsWith(dir) ? dir : node.entry().path();
            out.add(base.relativize(c.entry().path()).toString().replace('\\', '/')
                    + (c.entry().directory() ? "/" : ""));
            collect(c, out);
        }
    }
}
