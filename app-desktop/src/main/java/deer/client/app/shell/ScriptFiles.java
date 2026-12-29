package deer.client.app.shell;

import deer.client.core.ExplainedIOException;
import deer.client.core.Explanation;
import deer.client.core.FileProblem;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * Gli script su disco: aprirli, crearli e toglierli. La cartella può essere
 * in rete, quindi niente di qui si chiama dal thread JavaFX:
 * {@link #submit} porta il lavoro fuori.
 */
public final class ScriptFiles {
    private ScriptFiles() {}

    /** Esegue il lavoro su {@code background}; il suo errore arriva nel future. */
    public static <T> CompletableFuture<T> submit(Executor background, Callable<T> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return work.call();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new CompletionException(e);
            }
        }, background);
    }

    /** Il testo dello script, in UTF-8, senza il BOM iniziale che il database non accetta. */
    public static String read(Path file) throws IOException {
        try {
            return withoutBom(Files.readString(file, StandardCharsets.UTF_8));
        } catch (CharacterCodingException e) {
            throw new ExplainedIOException(Explanation.of(FileProblem.NOT_UTF8), e);
        }
    }

    /** Il testo senza il BOM iniziale; gli U+FEFF più avanti sono contenuto e restano. */
    public static String withoutBom(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /**
     * Che ci sia un file normale, prima di leggerlo.
     *
     * @throws NoSuchFileException se non c'è
     */
    public static void require(Path file) throws NoSuchFileException {
        if (!Files.isRegularFile(file)) {
            throw new NoSuchFileException(file.toString());
        }
    }

    /**
     * Crea un file vuoto con un nome libero, e la cartella se manca:
     * {@code base.ext}, poi {@code base-2.ext} e così via. Chi crea nello stesso
     * momento prende un altro nome.
     */
    public static Path create(Path dir, String base, String ext) throws IOException {
        Files.createDirectories(dir);
        while (true) {
            try {
                return Files.createFile(dir.resolve(ScriptsPane.uniqueName(dir, base, ext)));
            } catch (FileAlreadyExistsException e) {
                // Il nome era libero ed è stato preso adesso: il giro dopo lo salta.
            }
        }
    }

    /**
     * Toglie il file se è rimasto vuoto.
     *
     * @return vero se c'era ed era vuoto
     */
    public static boolean deleteIfEmpty(Path file) throws IOException {
        if (!Files.isRegularFile(file) || Files.size(file) != 0) {
            return false;
        }
        Files.delete(file);
        return true;
    }

    /** Quali di questi file non ci sono. */
    public static Set<String> missing(Collection<String> files) {
        Set<String> out = new HashSet<>();
        for (String f : files) {
            if (!Files.isRegularFile(Path.of(f))) {
                out.add(f);
            }
        }
        return out;
    }
}
