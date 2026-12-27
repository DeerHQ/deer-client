package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.control.TreeItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** L'albero degli script conserva cartelle aperte e selezione quando arriva un elenco nuovo. */
class ScriptTreeTest {
    @TempDir
    Path dir;

    private final FakeView view = new FakeView();
    private final ScriptTree tree = new ScriptTree(view);

    @BeforeEach
    void cartella() throws IOException {
        Files.createDirectories(dir.resolve("aperta/dentro"));
        Files.createDirectories(dir.resolve("chiusa"));
        for (String f : List.of("aperta/dentro/x.sql", "aperta/a.sql", "chiusa/c.sql", "uno.sql", "zeta.sql")) {
            Files.createFile(dir.resolve(f));
        }
        show();
        item("aperta").setExpanded(true);
        item("aperta/dentro").setExpanded(true);
        select("uno.sql");
    }

    @Test
    void restanoLeCartelleAperteELaSelezione() throws IOException {
        Files.createFile(dir.resolve("aaa.sql"));
        Files.delete(dir.resolve("zeta.sql"));
        show();
        assertEquals(List.of("aperta", "aperta/dentro", "aperta/dentro/x.sql", "aperta/a.sql", "chiusa", "aaa.sql",
                "uno.sql"), rows());
        assertEquals("uno.sql", selected());
    }

    @Test
    void contaCioCheSiVedeQuandoLElencoArrivaNonQuandoEStatoChiesto() throws IOException {
        Files.createFile(dir.resolve("aaa.sql"));
        ScriptFolder.Node listing = ScriptFolder.scan(dir, () -> false);
        item("chiusa").setExpanded(true);
        item("aperta/dentro").setExpanded(false);
        select("chiusa/c.sql");
        tree.show(listing);
        assertEquals(List.of("aperta", "aperta/dentro", "aperta/a.sql", "chiusa", "chiusa/c.sql", "aaa.sql",
                "uno.sql", "zeta.sql"), rows());
        assertEquals("chiusa/c.sql", selected());
    }

    @Test
    void laVoceAppenaCreataRestaSelezionataAncheInUnaCartellaChiusa() throws IOException {
        tree.created(Files.createFile(dir.resolve("chiusa/nuova.sql")));
        show();
        assertEquals("chiusa/nuova.sql", selected());
        assertEquals(List.of("aperta", "aperta/dentro", "aperta/dentro/x.sql", "aperta/a.sql", "chiusa",
                "chiusa/c.sql", "chiusa/nuova.sql", "uno.sql", "zeta.sql"), rows());
        show();
        assertEquals("chiusa/nuova.sql", selected());
    }

    @Test
    void unaCartellaApertaCheCambiaNomeRestaApertaESelezionata() throws IOException {
        select("aperta");
        Path to = dir.resolve("rinominata");
        Files.move(dir.resolve("aperta"), to);
        tree.renamed(dir.resolve("aperta"), to);
        show();
        assertEquals("rinominata", selected());
        assertEquals(List.of("chiusa", "rinominata", "rinominata/dentro", "rinominata/dentro/x.sql",
                "rinominata/a.sql", "uno.sql", "zeta.sql"), rows());
    }

    @Test
    void seIntantoLUtenteSceglieUnAltraVoceValeLaSuaScelta() throws IOException {
        tree.created(Files.createFile(dir.resolve("nuova.sql")));
        select("zeta.sql");
        show();
        assertEquals("zeta.sql", selected());
    }

    @Test
    void unaVoceSparitaNonLasciaSelezioneSuUnAltra() throws IOException {
        Files.delete(dir.resolve("uno.sql"));
        show();
        assertEquals(null, selected());
    }

    @Test
    void unElencoUgualeNonRifaLAlbero() throws IOException {
        TreeItem<ScriptFolder.Entry> before = view.root();
        show();
        assertSame(before, view.root());
    }

    /** Su Windows i due percorsi sono uguali: a dire che il nome è cambiato è il nome. */
    @Test
    void unCambioDelleSoleMaiuscoleSiVede() {
        Path p = dir.resolve("uno.sql");
        tree.show(folder(new ScriptFolder.Entry(p, "uno.sql", false)));
        tree.show(folder(new ScriptFolder.Entry(p, "UNO.sql", false)));
        assertEquals("UNO.sql", view.root().getChildren().getFirst().getValue().name());
    }

    private ScriptFolder.Node folder(ScriptFolder.Entry only) {
        return new ScriptFolder.Node(ScriptFolder.Entry.of(dir, true),
                List.of(new ScriptFolder.Node(only, List.of())));
    }

    private void show() throws IOException {
        tree.show(ScriptFolder.scan(dir, () -> false));
    }

    private void select(String name) {
        view.select(item(name));
    }

    private String selected() {
        return tree.selected().map(e -> name(e.path())).orElse(null);
    }

    private TreeItem<ScriptFolder.Entry> item(String name) {
        TreeItem<ScriptFolder.Entry> item = view.root();
        for (Path part : Path.of(name)) {
            Path wanted = item.getValue().path().resolve(part);
            item = item.getChildren().stream().filter(c -> c.getValue().path().equals(wanted)).findFirst().orElseThrow();
        }
        return item;
    }

    private List<String> rows() {
        List<String> out = new ArrayList<>();
        addRows(view.root(), out);
        return out;
    }

    /** Le righe che si vedono: quelle dentro cartelle aperte. */
    private void addRows(TreeItem<ScriptFolder.Entry> item, List<String> out) {
        for (TreeItem<ScriptFolder.Entry> c : item.getChildren()) {
            out.add(name(c.getValue().path()));
            if (c.isExpanded()) {
                addRows(c, out);
            }
        }
    }

    private String name(Path p) {
        return dir.relativize(p).toString().replace('\\', '/');
    }

    /** Come la TreeView, che senza schermo non si può creare: una radice nuova toglie la selezione. */
    private final class FakeView implements ScriptTree.View {
        private TreeItem<ScriptFolder.Entry> root;
        private TreeItem<ScriptFolder.Entry> selected;

        @Override
        public TreeItem<ScriptFolder.Entry> root() {
            return root;
        }

        @Override
        public TreeItem<ScriptFolder.Entry> selected() {
            return selected;
        }

        @Override
        public void show(TreeItem<ScriptFolder.Entry> newRoot) {
            root = newRoot;
            selected = null;
            tree.selectionChanged();
        }

        @Override
        public void select(TreeItem<ScriptFolder.Entry> item) {
            selected = item;
            tree.selectionChanged();
        }
    }
}
