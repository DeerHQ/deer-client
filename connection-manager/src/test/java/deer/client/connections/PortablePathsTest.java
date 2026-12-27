package deer.client.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.platform.AppDirectories;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PortablePathsTest {
    private static final String SAMPLE = "data/esempi/negozio.db";

    @TempDir
    Path dir;

    private static AppDirectories portable(Path root) {
        return new AppDirectories(root.resolve("config"), root.resolve("data"), root.resolve("cache"),
                root.resolve("logs"), true);
    }

    private Path home(String name, String... files) throws Exception {
        Path root = dir.resolve(name);
        for (String f : files) {
            Files.createDirectories(root.resolve(f).getParent());
            Files.writeString(root.resolve(f), "");
        }
        return root;
    }

    private static ConnectionProfile file(String path) {
        return ConnectionProfile.create("Esempio", "sqlite").withDatabase(path);
    }

    private static void copyConfig(Path from, Path to) throws Exception {
        Files.createDirectories(to.resolve("config"));
        Files.copy(from.resolve("config/connections.json"), to.resolve("config/connections.json"));
    }

    @Test
    void iFileInterniSeguonoLaCartellaEQuelliEsterniNo() throws Exception {
        Path a = home("a", SAMPLE, "data/mio.db");
        Path b = home("b", SAMPLE, "data/mio.db");
        Path outside = home("fuori", SAMPLE).resolve(SAMPLE);
        var store = new ConnectionStore(portable(a));
        var inside = file(a.resolve(SAMPLE).toString());
        var mine = file(a.resolve("data/mio.db").toString());
        var external = file(outside.toString());
        store.importProfiles(List.of(inside, mine, external));
        copyConfig(a, b);

        var moved = new ConnectionStore(portable(b));
        moved.load();
        var expected = List.of(inside.withDatabase(b.resolve(SAMPLE).toString()),
                mine.withDatabase(b.resolve("data/mio.db").toString()), external);
        assertEquals(expected, moved.all());

        // Salvare un'altra connessione, anche a un file della cartella vecchia, non cambia queste.
        var chosen = file(a.resolve(SAMPLE).toString());
        moved.save(chosen);
        var reopened = new ConnectionStore(portable(b));
        reopened.load();
        assertEquals(4, reopened.all().size());
        assertEquals(expected, reopened.all().subList(0, 3));
        assertEquals(chosen, reopened.all().getLast(), "scelto dopo lo spostamento: resta dov'è");
    }

    @Test
    void senzaIlFileNellaCartellaNuovaIlProfiloRestaComEra() throws Exception {
        Path a = home("a", SAMPLE);
        Path b = home("b");
        var p = file(a.resolve(SAMPLE).toString());
        new ConnectionStore(portable(a)).save(p);
        copyConfig(a, b);
        var moved = new ConnectionStore(portable(b));
        moved.load();
        assertEquals(List.of(p), moved.all());
        assertFalse(Files.exists(b.resolve("data")));
    }

    /** Un file delle connessioni scritto da una versione vecchia non dice la sua cartella. */
    @Test
    void ilDatabaseDEsempioSiRiconosceAncheInUnFileVecchio() throws Exception {
        Path b = home("b", SAMPLE, "data/esempi/negozio-2.db", "data/altro.db");
        assertEquals(b.resolve(SAMPLE).toString(), moved("/vecchia/" + SAMPLE, null, b));
        assertEquals(b.resolve("data/esempi/negozio-2.db").toString(),
                moved("E:\\deer\\data\\esempi\\negozio-2.db", null, b));
        assertEquals("/vecchia/data/altro.db", moved("/vecchia/data/altro.db", null, b));
    }

    @Test
    void unaCartellaDiWindowsSiRiconosceSenzaMaiuscole() throws Exception {
        Path b = home("b", SAMPLE);
        assertEquals(b.resolve(SAMPLE).toString(), moved("e:\\Deer\\data\\esempi\\negozio.db", "E:\\deer", b));
        assertEquals("E:\\deer2\\data\\esempi\\negozio.db",
                moved("E:\\deer2\\data\\esempi\\negozio.db", "E:\\deer", b));
        assertEquals("/a/../x.db", moved("/a/../x.db", "/a", b), "non si esce dalla cartella");
    }

    @Test
    void fuoriDallaModalitaPortatileIlFileNonDiceLaCartella() throws Exception {
        var store = new ConnectionStore(dir);
        store.save(file("/x/" + SAMPLE));
        assertFalse(Files.readString(store.file()).contains("\"home\""));
        var portable = new ConnectionStore(portable(dir.resolve("p")));
        portable.save(file("/x/y.db"));
        assertTrue(Files.readString(portable.file()).contains("\"home\""));
    }

    private static String moved(String database, String before, Path home) {
        return PortablePaths.moved(List.of(file(database)), before, home).getFirst().database();
    }
}
