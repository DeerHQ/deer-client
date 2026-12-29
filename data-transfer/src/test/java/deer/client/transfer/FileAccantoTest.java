package deer.client.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** Un export si scrive accanto al file scelto e ne prende il posto solo quando è completo. */
class FileAccantoTest {
    @TempDir
    Path dir;

    private List<String> names() throws IOException {
        try (var s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void ilFileBuonoRestaFinoAllaFine() throws Exception {
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        PartialFile part = PartialFile.of(file);
        Files.writeString(part.path(), "nuovo");
        assertEquals("buono", Files.readString(file));
        part.keep();
        assertEquals("nuovo", Files.readString(file));
        assertEquals(List.of("a.csv"), names());
    }

    @Test
    void unaScritturaFallitaNonLasciaNiente() throws Exception {
        Path file = Files.writeString(dir.resolve("a.csv"), "buono");
        PartialFile part = PartialFile.of(file);
        Files.writeString(part.path(), "a metà");
        part.discard();
        assertEquals("buono", Files.readString(file));
        assertEquals(List.of("a.csv"), names());
    }

    @Test
    void ilFileIncompletoPrendeIlNomeSceltoSoloSeEraLibero() throws Exception {
        Path free = dir.resolve("nuovo.csv");
        PartialFile first = PartialFile.of(free);
        Files.writeString(first.path(), "a metà");
        assertEquals(free, first.leave());
        assertEquals("a metà", Files.readString(free));

        Path good = Files.writeString(dir.resolve("buono.csv"), "buono");
        PartialFile second = PartialFile.of(good);
        Files.writeString(second.path(), "a metà");
        assertEquals(dir.resolve("buono.csv.part").toRealPath(), second.leave().toRealPath());
        assertEquals("buono", Files.readString(good));
    }

    @Test
    void seNonSiEScrittoNienteNonRestaNiente() throws Exception {
        PartialFile part = PartialFile.of(dir.resolve("a.csv"));
        assertNull(part.leave());
        assertEquals(List.of(), names());
    }

    @Test
    void dueScrittureSulloStessoFileNonSiMescolano() throws Exception {
        Path file = dir.resolve("a.csv");
        PartialFile one = PartialFile.of(file);
        PartialFile two = PartialFile.of(file);
        assertFalse(one.path().equals(two.path()));
        Files.writeString(one.path(), "uno");
        Files.writeString(two.path(), "due");
        one.keep();
        two.keep();
        assertEquals("due", Files.readString(file));
        assertEquals(List.of("a.csv"), names());
    }

    @Test
    void lErroreDiUnaCartellaCheNonCEParlaDelFileScelto() throws Exception {
        Path file = dir.resolve("manca").resolve("a.csv");
        PartialFile part = PartialFile.of(file);
        var e = assertThrows(NoSuchFileException.class, () -> Files.writeString(part.path(), "x"));
        assertEquals(file.toString(), e.getFile());
    }

    @Test
    void permessiECollegamentiRestanoQuelliDelFileSostituito() throws Exception {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"), "servono i permessi POSIX");
        Path real = Files.writeString(dir.resolve("vero.csv"), "buono");
        Files.setPosixFilePermissions(real, PosixFilePermissions.fromString("rw-------"));
        Path link = Files.createSymbolicLink(dir.resolve("scelto.csv"), real);
        PartialFile part = PartialFile.of(link);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(part.path())));
        Files.writeString(part.path(), "nuovo");
        part.keep();
        assertTrue(Files.isSymbolicLink(link));
        assertEquals("nuovo", Files.readString(real));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(real)));
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void unaPipeSiScriveDirettamente() throws Exception {
        Path pipe = dir.resolve("pipe.csv");
        Process p;
        try {
            p = new ProcessBuilder("mkfifo", pipe.toString()).start();
        } catch (IOException e) {
            assumeTrue(false, "serve mkfifo");
            return;
        }
        assumeTrue(p.waitFor() == 0 && !Files.isRegularFile(pipe), "serve mkfifo");
        PartialFile part = PartialFile.of(pipe);
        assertEquals(pipe, part.path());
        part.discard();
        assertEquals(List.of("pipe.csv"), names());
    }

    /** Con i nomi accanto tutti presi, o troppo lunghi, si scriveva sopra il file buono. */
    @Test
    void seINomiAccantoSonoPresiIlFileBuonoRestaFinoAllaFine() throws Exception {
        Path file = Files.writeString(dir.resolve("a.xml"), "buono");
        for (int i = 1; i <= 100; i++) {
            Files.writeString(dir.resolve("a.xml" + (i == 1 ? "" : "." + i) + ".part"), "in corso");
        }
        keptUntilTheEnd(file);
        assertEquals(101, names().size());
    }

    @Test
    void unNomeAlLimiteDelFileSystemTieneIlContenutoDiPrima() throws Exception {
        Path file = dir.resolve("a".repeat(248) + ".xml");
        try {
            Files.writeString(file, "buono");
        } catch (IOException e) {
            assumeTrue(false, "il file system non accetta un nome così lungo");
        }
        keptUntilTheEnd(file);
        assertEquals(1, names().size());
    }

    @Test
    void inUnaCartellaCheNonAccettaAltriFileIlContenutoSiCopiaAllaFine() throws Exception {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"), "servono i permessi POSIX");
        Path folder = Files.createDirectory(dir.resolve("chiusa"));
        Path file = Files.writeString(folder.resolve("a.csv"), "buono, e più lungo del nuovo");
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            assumeTrue(!Files.isWritable(folder), "l'amministratore scrive ovunque");
            keptUntilTheEnd(file);
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    private static void keptUntilTheEnd(Path file) throws IOException {
        String good = Files.readString(file);
        PartialFile failed = PartialFile.of(file);
        Files.writeString(failed.path(), "a metà");
        assertEquals(good, Files.readString(file));
        failed.discard();
        assertEquals(good, Files.readString(file));
        assertFalse(Files.exists(failed.path()));
        PartialFile done = PartialFile.of(file);
        Files.writeString(done.path(), "nuovo");
        done.keep();
        assertEquals("nuovo", Files.readString(file));
        assertFalse(Files.exists(done.path()));
    }
}
