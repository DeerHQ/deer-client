package deer.client.core;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

/**
 * File e cartelle che solo il proprietario può leggere: {@code 0600} per i
 * file e {@code 0700} per le cartelle, come i file JSON di
 * {@link JsonFileStore}. Servono per ciò che contiene il testo delle query o
 * i messaggi dell'applicazione (cronologia, log).
 *
 * <p>Dove il file system non ha i permessi POSIX (Windows, FAT) non c'è
 * nulla da restringere: lì vale la protezione della cartella dell'utente, e
 * questi metodi creano soltanto.
 */
public final class PrivateFiles {
    private static final Set<PosixFilePermission> FILE = PosixFilePermissions.fromString("rw-------");
    private static final Set<PosixFilePermission> DIRECTORY = PosixFilePermissions.fromString("rwx------");

    private PrivateFiles() {}

    /** Vero se la cartella (o la più vicina che esiste sopra di lei) ha i permessi POSIX. */
    public static boolean posix(Path path) {
        Path p = path.toAbsolutePath();
        while (p != null && !Files.exists(p)) {
            p = p.getParent();
        }
        return p != null && Files.getFileAttributeView(p, PosixFileAttributeView.class) != null;
    }

    /**
     * Fa sì che il file esista e che lo legga solo il proprietario: lo crea
     * vuoto con {@code 0600} se manca, altrimenti ne restringe i permessi.
     * Crearlo prima di darlo a chi lo scriverà (per esempio SQLite) evita la
     * finestra in cui nascerebbe con i permessi predefiniti.
     */
    public static void ensureFile(Path file) throws IOException {
        if (!posix(file)) {
            if (Files.notExists(file)) {
                try {
                    Files.createFile(file);
                } catch (FileAlreadyExistsException e) {
                    // Un altro lo ha creato nel frattempo: va bene.
                }
            }
            return;
        }
        if (Files.notExists(file)) {
            try {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(FILE));
                return;
            } catch (FileAlreadyExistsException e) {
                // Un altro lo ha creato nel frattempo: si restringe qui sotto.
            }
        }
        Files.setPosixFilePermissions(file, FILE);
    }

    /** Restringe a {@code 0600} un file che esiste; non fa nulla se manca o se non ci sono i permessi POSIX. */
    public static void restrictFile(Path file) throws IOException {
        if (Files.isRegularFile(file) && posix(file)) {
            Files.setPosixFilePermissions(file, FILE);
        }
    }

    /**
     * Fa sì che la cartella esista e che la apra solo il proprietario
     * ({@code 0700}). Le cartelle sopra di lei, se mancano, si creano con i
     * permessi predefiniti: non sono dell'applicazione.
     */
    public static void ensureDirectory(Path dir) throws IOException {
        Files.createDirectories(dir);
        if (posix(dir)) {
            Files.setPosixFilePermissions(dir, DIRECTORY);
        }
    }
}
