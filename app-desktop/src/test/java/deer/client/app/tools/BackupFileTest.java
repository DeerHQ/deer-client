package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Un backup che non riesce lascia il file di prima, e la finestra dice che cosa c'è sul disco. */
class BackupFileTest {
    @TempDir
    Path dir;

    @BeforeAll
    static void italian() {
        I18n.init("it");
    }

    private static BackupFile.Result write(Path target, Function<Path, CompletableFuture<Integer>> tool)
            throws Exception {
        return BackupFile.write(target, tool, Runnable::run).get(30, TimeUnit.SECONDS);
    }

    /** Uno strumento che scrive nel file e finisce con quel codice. */
    private static Function<Path, CompletableFuture<Integer>> tool(String text, int code) {
        return file -> {
            try {
                Files.writeString(file, text);
            } catch (IOException e) {
                return CompletableFuture.failedFuture(e);
            }
            return code >= 0 ? CompletableFuture.completedFuture(code)
                    : CompletableFuture.failedFuture(new IOException("Annullato"));
        };
    }

    private List<String> files() throws IOException {
        try (var s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void riuscitoSostituisceIlFileSoloAllaFine() throws Exception {
        Path target = Files.writeString(dir.resolve("copia.sql"), "buona");
        BackupFile.Result r = write(target, file -> {
            assertNotEquals(target, file);
            CompletableFuture<Integer> done = tool("nuova", 0).apply(file);
            try {
                assertEquals("buona", Files.readString(target));
            } catch (IOException e) {
                return CompletableFuture.failedFuture(e);
            }
            return done;
        });
        assertTrue(r.ok());
        assertEquals("nuova", Files.readString(target));
        assertEquals(List.of("copia.sql"), files());
        assertEquals("Finito: " + target, BackupDialog.outcome(r, false));
    }

    @Test
    void annullatoOFallitoLasciaIlFileDiPrima() throws Exception {
        Path target = Files.writeString(dir.resolve("copia.sql"), "buona");
        BackupFile.Result cancelled = write(target, tool("a metà", -1));
        assertEquals(BackupFile.Left.PREVIOUS, cancelled.left());
        assertEquals("Backup annullato. Il file di prima è rimasto com'era: " + target,
                BackupDialog.outcome(cancelled, true));
        BackupFile.Result failed = write(target, tool("a metà", 1));
        assertEquals("Lo strumento è uscito con il codice 1. Il file di prima è rimasto com'era: " + target,
                BackupDialog.outcome(failed, false));
        assertEquals("buona", Files.readString(target));
        assertEquals(List.of("copia.sql"), files());
    }

    @Test
    void ilFileTemporaneoVuotoNonSostituisceLaCopiaDiPrima() throws Exception {
        Path target = Files.writeString(dir.resolve("copia.sql"), "buona");
        BackupFile.Result result = write(target, tool("", 0));
        assertFalse(result.ok());
        assertEquals(BackupFile.Left.PREVIOUS, result.left());
        assertEquals(I18n.t("tools.backup.empty"), result.error().getMessage());
        assertEquals("buona", Files.readString(target));
        assertEquals(List.of("copia.sql"), files());
    }

    @Test
    void senzaUnaCopiaDiPrimaNonRestaNienteConIlNomeScelto() throws Exception {
        BackupFile.Result r = write(dir.resolve("nuova.sql"), tool("a metà", -1));
        assertEquals(BackupFile.Left.NOTHING, r.left());
        assertEquals("Backup annullato. Non è rimasto nessun file.", BackupDialog.outcome(r, true));
        assertEquals(List.of(), files());
    }
}
