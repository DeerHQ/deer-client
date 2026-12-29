package deer.client.transfer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.UUID;

/**
 * Un file che si scrive accanto a quello scelto, con il nome {@code nome.part},
 * e prende il suo posto solo quando è completo: un export interrotto non lascia
 * un file a metà al posto di quello buono.
 *
 * <p>Si scrive direttamente sul file scelto quando non è un file normale (una
 * pipe, un dispositivo), o quando non c'è ancora e nella sua cartella non si può
 * creare un altro file: l'errore è quello del nome scelto. Se invece il file c'è
 * ed è solo la cartella a non accettarne altri, si scrive in quella dei file
 * temporanei e il contenuto si copia alla fine.
 */
public final class PartialFile {
    /** Quanti nomi si provano, se quello con {@code .part} è già preso. */
    private static final int MAX_NAMES = 100;

    private final Path target;
    /** Il file da sostituire: quello a cui porta il collegamento simbolico, se {@code target} lo è. */
    private final Path place;
    private final Path part;
    /** Vero se {@code part} sta in un'altra cartella: alla fine si copia, non si rinomina. */
    private final boolean elsewhere;

    private PartialFile(Path target, Path place, Path part) {
        this(target, place, part, false);
    }

    private PartialFile(Path target, Path place, Path part, boolean elsewhere) {
        this.target = target;
        this.place = place;
        this.part = part;
        this.elsewhere = elsewhere;
    }

    /**
     * Prepara la scrittura.
     *
     * @param target il file scelto, che può esserci già
     * @throws IOException se il file c'è e non si può scrivere, o non c'è dove preparare quello nuovo: si sa
     *     prima di cominciare
     */
    public static PartialFile of(Path target) throws IOException {
        Path place = target;
        if (Files.exists(target)) {
            if (!Files.isRegularFile(target)) {
                return new PartialFile(target, target, target);
            }
            // Un file protetto o tenuto da un altro programma si vede qui; aprirlo così non lo cambia.
            FileChannel.open(target, StandardOpenOption.WRITE).close();
            place = target.toRealPath();
        } else if (Files.isSymbolicLink(target)) {
            return new PartialFile(target, target, target);
        }
        for (int i = 1; i <= MAX_NAMES + 1; i++) {
            // L'ultimo non dipende dal nome scelto: vale quando gli altri sono presi o troppo lunghi.
            Path part = place.resolveSibling(i > MAX_NAMES ? "deer-" + UUID.randomUUID() + ".part"
                    : place.getFileName() + (i == 1 ? "" : "." + i) + ".part");
            try {
                Files.createFile(part);
            } catch (FileAlreadyExistsException e) {
                continue;
            } catch (IOException e) {
                // Nome troppo lungo, oppure cartella mancante o non scrivibile: lo dice l'ultimo nome.
                i = Math.max(i, MAX_NAMES);
                continue;
            }
            copyPermissions(place, part);
            return new PartialFile(target, place, part);
        }
        if (Files.exists(place)) {
            // Scriverci sopra perderebbe il contenuto buono al primo errore.
            return new PartialFile(target, place, Files.createTempFile("deer-", ".part"), true);
        }
        return new PartialFile(target, target, target);
    }

    /** Dove scrivere. */
    public Path path() {
        return part;
    }

    /**
     * Il file è completo: prende il posto di quello scelto. Se non ci riesce
     * resta accanto, e l'errore ne dice il nome.
     */
    public void keep() throws IOException {
        if (direct()) {
            return;
        }
        if (elsewhere) {
            copyBack();
            return;
        }
        copyPermissions(place, part);
        try {
            Files.move(part, place, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, place, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Copia il file completo dentro quello scelto, che nella sua cartella non si può sostituire. */
    private void copyBack() throws IOException {
        try (OutputStream out = Files.newOutputStream(place, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            Files.copy(part, out);
        } catch (IOException e) {
            FileSystemException failure = new FileSystemException(part.toString(), place.toString(), e.getMessage());
            failure.initCause(e);
            throw failure;
        }
        discard();
    }

    /**
     * Lascia all'utente ciò che è stato scritto fin qui: con il nome scelto se
     * quel file non c'era, altrimenti accanto, senza toccare quello buono.
     *
     * @return il file incompleto, o {@code null} se non era stato scritto niente
     */
    public Path leave() throws IOException {
        if (direct()) {
            return target;
        }
        if (Files.size(part) == 0) {
            discard();
            return null;
        }
        try {
            Files.move(part, place);
            return target;
        } catch (IOException e) {
            return part;
        }
    }

    /** Toglie ciò che è stato scritto; il file scelto resta com'era. */
    public void discard() {
        if (direct()) {
            return;
        }
        try {
            Files.deleteIfExists(part);
        } catch (IOException ignored) {
            // Resta un file .part: quello buono non è stato toccato.
        }
    }

    private boolean direct() {
        return part.equals(target);
    }

    /** Un file sostituito tiene i suoi permessi, dove ci sono. */
    private static void copyPermissions(Path from, Path to) {
        try {
            PosixFileAttributeView view = Files.getFileAttributeView(to, PosixFileAttributeView.class);
            if (view != null && Files.exists(from)) {
                view.setPermissions(Files.getPosixFilePermissions(from));
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // Il file system non li ha: restano quelli di un file nuovo.
        }
    }
}
