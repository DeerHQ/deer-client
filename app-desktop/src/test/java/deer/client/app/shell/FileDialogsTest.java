package deer.client.app.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.shell.FileDialogs.Kind;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Da dove parte ogni finestra di scelta: senza aprirne nessuna. */
class FileDialogsTest {
    @TempDir
    Path dir;
    private Path documents;

    @BeforeEach
    void start() throws Exception {
        documents = Files.createDirectory(dir.resolve("Documenti"));
        FileDialogs.useDocuments(() -> documents);
        ShellSettings.current().update(p -> ShellPrefs.defaults());
        check();
    }

    @AfterEach
    void stop() {
        FileDialogs.useDocuments(null);
        ShellSettings.current().update(p -> ShellPrefs.defaults());
    }

    @Test
    void senzaUnaSceltaPrecedenteSiParteDaDocumenti() throws Exception {
        for (Kind kind : Kind.values()) {
            assertEquals(documents.toFile(), shownFrom(kind, null), kind.name());
        }
    }

    @Test
    void ogniTipoDiOperazioneRicordaLaSuaCartella() throws Exception {
        Path out = Files.createDirectory(dir.resolve("uscite"));
        shownFrom(Kind.EXPORT, out.resolve("a.csv").toFile());
        assertEquals(out.toString(), ShellSettings.current().get().folders().get("export"));
        assertEquals(out.toFile(), shownFrom(Kind.EXPORT, null));
        Path in = Files.createDirectory(dir.resolve("entrate"));
        shownFrom(Kind.IMPORT, in.resolve("a.csv").toFile());
        assertEquals(in.toFile(), shownFrom(Kind.IMPORT, null));
        assertEquals(out.toFile(), shownFrom(Kind.EXPORT, null));
    }

    @Test
    void unTipoMaiUsatoParteDallUltimaCartellaDiTutti() throws Exception {
        Path out = Files.createDirectory(dir.resolve("uscite"));
        shownFrom(Kind.EXPORT, out.resolve("a.csv").toFile());
        assertEquals(out.toFile(), shownFrom(Kind.IMPORT, null));
        Path scripts = Files.createDirectory(dir.resolve("script"));
        shownFrom(Kind.SCRIPT, scripts.resolve("a.sql").toFile());
        assertEquals(scripts.toFile(), shownFrom(Kind.IMPORT, null));
        assertEquals(out.toFile(), shownFrom(Kind.EXPORT, null));
        Files.delete(scripts);
        check();
        assertEquals(documents.toFile(), shownFrom(Kind.IMPORT, null));
    }

    @Test
    void diUnaCartellaSceltaSiRicordaLei() throws Exception {
        Path folder = Files.createDirectory(dir.resolve("tabelle"));
        DirectoryChooser chooser = new DirectoryChooser();
        FileDialogs.choose(Kind.EXPORT, chooser.initialDirectoryProperty(), folder::toFile, f -> f);
        check();
        assertEquals(folder.toFile(), shownFrom(Kind.EXPORT, null));
    }

    @Test
    void annullareNonCambiaLaCartella() throws Exception {
        Path out = Files.createDirectory(dir.resolve("uscite"));
        shownFrom(Kind.EXPORT, out.resolve("a.csv").toFile());
        shownFrom(Kind.EXPORT, null);
        assertEquals(out.toFile(), shownFrom(Kind.EXPORT, null));
    }

    @Test
    void unaCartellaSparitaLasciaIlPostoADocumenti() throws Exception {
        Path gone = Files.createDirectory(dir.resolve("chiavetta"));
        shownFrom(Kind.IMPORT, gone.resolve("a.csv").toFile());
        Files.delete(gone);
        check();
        assertEquals(documents.toFile(), shownFrom(Kind.IMPORT, null));
    }

    /** Un disco lento risponde dopo che la cartella è stata ricontrollata: vale il controllo più recente. */
    @Test
    void unControlloLentoNonScavalcaQuelloPiuRecente() throws Exception {
        Path stick = Files.createDirectory(dir.resolve("chiavetta"));
        shownFrom(Kind.IMPORT, stick.resolve("a.csv").toFile());
        Files.delete(stick);
        CountDownLatch reading = new CountDownLatch(Kind.values().length);
        CountDownLatch release = new CountDownLatch(1);
        FileDialogs.useDocuments(() -> {
            reading.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return documents;
        });
        CompletableFuture<Void> slow = FileDialogs.refresh();
        try {
            assertTrue(reading.await(30, TimeUnit.SECONDS));
            Files.createDirectory(stick);
            check();
        } finally {
            release.countDown();
        }
        slow.get(30, TimeUnit.SECONDS);
        assertEquals(stick.toFile(), shownFrom(Kind.IMPORT, null));
    }

    /** Sparita dopo il controllo: JavaFX rifiuta la cartella e la finestra si riapre senza. */
    @Test
    void unaCartellaRifiutataDaJavaFxNonDaErrore() throws Exception {
        List<File> seen = new ArrayList<>();
        FileChooser chooser = new FileChooser();
        File chosen = FileDialogs.choose(Kind.OTHER, chooser.initialDirectoryProperty(), () -> {
            seen.add(chooser.getInitialDirectory());
            if (chooser.getInitialDirectory() != null) {
                throw new IllegalArgumentException("Folder parameter must be a valid folder");
            }
            return null;
        }, File::getParentFile);
        assertNull(chosen);
        assertEquals(java.util.Arrays.asList(documents.toFile(), null), seen);
    }

    @Test
    void laCartellaDelDocumentoApertoVince() throws Exception {
        Path own = Files.createDirectory(dir.resolve("modelli"));
        FileChooser chooser = new FileChooser();
        chooser.setInitialDirectory(own.toFile());
        FileDialogs.choose(Kind.OTHER, chooser.initialDirectoryProperty(), () -> null, File::getParentFile);
        assertEquals(own.toFile(), chooser.getInitialDirectory());
    }

    @Test
    void suLinuxDocumentiEQuellaDiUserDirs() {
        Path home = dir.resolve("home");
        assertEquals(home.resolve("Documenti"), FileDialogs.xdgDocuments(
                List.of("# commento", "XDG_DOCUMENTS_DIR=\"$HOME/Documenti\""), home));
        assertNull(FileDialogs.xdgDocuments(List.of("XDG_DOCUMENTS_DIR=\"$HOME/\""), home));
    }

    /** La cartella con cui si apre una finestra in cui l'utente sceglie {@code chosen}, o annulla. */
    private static File shownFrom(Kind kind, File chosen) throws Exception {
        FileChooser chooser = new FileChooser();
        FileDialogs.choose(kind, chooser.initialDirectoryProperty(), () -> chosen, File::getParentFile);
        check();
        return chooser.getInitialDirectory();
    }

    private static void check() throws Exception {
        FileDialogs.refresh().get(30, TimeUnit.SECONDS);
    }
}
