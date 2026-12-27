package deer.client.updater;

import deer.client.core.Explanation;
import deer.client.platform.OperatingSystem;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Installa un pacchetto già verificato, sempre dopo un clic dell'utente.
 *
 * <ul>
 *   <li>Archivio portatile: si scompatta accanto all'app, in una cartella
 *       nuova con la versione nel nome; l'utente riavvia da lì.
 *   <li>Installer: si apre con il sistema ({@code msiexec}, {@code open},
 *       {@code xdg-open}), che chiede a sua volta conferma.
 * </ul>
 */
public final class Installer {
    /** La cartella dei dati portatili, come in {@code DirectoryResolver}. */
    public static final String PORTABLE_DIR = "deer-client-portable";

    private Installer() {}

    /**
     * Come è installato il client.
     *
     * @param preferred il pacchetto adatto: portatile o installer
     * @param portableRoot la cartella che contiene l'app portatile e
     *     {@code deer-client-portable}, solo per l'app portatile
     */
    public record Installation(PackageKind preferred, Optional<Path> portableRoot) {

        /** L'installazione di questo processo, dal lanciatore di jpackage. */
        public static Installation current() {
            return detect(Optional.ofNullable(System.getProperty("jpackage.app-path")).map(Path::of));
        }

        /**
         * L'installazione di un lanciatore: portatile se una cartella
         * {@code deer-client-portable} sta fino a tre livelli sopra.
         */
        public static Installation detect(Optional<Path> launcher) {
            Path dir = launcher.map(l -> l.toAbsolutePath().getParent()).orElse(null);
            for (int level = 0; dir != null && level <= 3; level++, dir = dir.getParent()) {
                if (Files.isDirectory(dir.resolve(PORTABLE_DIR))) {
                    return new Installation(PackageKind.PORTABLE, Optional.of(dir));
                }
            }
            return new Installation(PackageKind.INSTALLER, Optional.empty());
        }
    }

    /**
     * La cartella in cui {@link #unpackPortable} scompatterà la versione nuova.
     *
     * @param portableRoot la cartella dell'app portatile in uso
     */
    public static Path portableTarget(Path portableRoot, Update update) {
        Path parent = portableRoot.toAbsolutePath().getParent();
        String name = "deer-client-" + update.version() + "-" + update.platform().id() + "-portable";
        return parent == null ? portableRoot.resolveSibling(name) : parent.resolve(name);
    }

    /**
     * Scompatta l'archivio portatile accanto all'app in uso, in una cartella
     * nuova: prima in una cartella {@code .part}, poi con il nome vero. Non
     * sovrascrive nulla e rifiuta voci che escono dalla cartella.
     *
     * @param zip l'archivio già verificato
     * @param portableRoot la cartella dell'app portatile in uso
     * @return la cartella della versione nuova
     */
    public static Path unpackPortable(Path zip, Path portableRoot, Update update) throws IOException {
        if (update.kind() != PackageKind.PORTABLE) {
            throw new UpdateException(Explanation.of(UpdateProblem.NOT_A_PORTABLE_ARCHIVE));
        }
        Updater.verifyFile(zip, update.entry());
        Path target = portableTarget(portableRoot, update);
        if (Files.exists(target)) {
            throw new UpdateException(Explanation.of(UpdateProblem.FOLDER_EXISTS, target));
        }
        Path part = target.resolveSibling(target.getFileName() + ".part");
        deleteTree(part);
        Files.createDirectories(part);
        boolean posix = part.getFileSystem().supportedFileAttributeViews().contains("posix");
        try (FileSystem fs = FileSystems.newFileSystem(URI.create("jar:" + zip.toUri()),
                Map.of("enablePosixFileAttributes", "true"))) {
            Path root = fs.getPath("/");
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    Files.createDirectories(resolve(part, root, dir));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Path out = resolve(part, root, file);
                    Files.copy(file, out);
                    if (posix) {
                        PosixFileAttributeView view = Files.getFileAttributeView(file, PosixFileAttributeView.class);
                        if (view != null) {
                            PosixFileAttributes a = view.readAttributes();
                            Files.setPosixFilePermissions(out, a.permissions());
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            // I dati dell'app portatile (impostazioni, driver, plugin esterni) passano alla versione nuova:
            // si copiano, e la cartella dell'app in uso resta intatta.
            copyPortableData(portableRoot.resolve(PORTABLE_DIR), part.resolve(PORTABLE_DIR));
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE);
            return target;
        } catch (IOException | RuntimeException e) {
            deleteTree(part);
            throw e;
        }
    }

    /**
     * Copia la cartella dei dati portatili nella versione nuova. Un file che
     * l'archivio porta già (il LEGGIMI) resta quello nuovo; i collegamenti
     * simbolici non si seguono.
     *
     * @param from la cartella {@code deer-client-portable} dell'app in uso
     * @param to la stessa cartella nella versione nuova
     */
    static void copyPortableData(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.createDirectories(to);
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path out = to.resolve(from.relativize(file).toString());
                if (attrs.isRegularFile() && !Files.exists(out)) {
                    Files.copy(file, out, StandardCopyOption.COPY_ATTRIBUTES);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** La destinazione di una voce dell'archivio, che non può uscire dalla cartella. */
    private static Path resolve(Path base, Path zipRoot, Path entry) throws UpdateException {
        String relative = zipRoot.relativize(entry).toString();
        Path out = base.resolve(relative).normalize();
        if (!out.startsWith(base)) {
            throw new UpdateException(Explanation.of(UpdateProblem.BAD_ARCHIVE_PATH, relative));
        }
        return out;
    }

    /**
     * Il comando che apre un installer con il sistema. Non lo esegue.
     *
     * @param installer l'installer già verificato
     * @param os il sistema
     */
    public static List<String> openCommand(Path installer, OperatingSystem os) throws UpdateException {
        String path = installer.toAbsolutePath().toString();
        String name = installer.getFileName().toString().toLowerCase(Locale.ROOT);
        return switch (os) {
            // Con il percorso intero: per nome, su Windows, partirebbe un msiexec.exe
            // che si trovasse nella cartella corrente.
            case WINDOWS -> name.endsWith(".msi")
                    ? List.of(deer.client.platform.SystemPrograms.windows("msiexec.exe"), "/i", path)
                    : List.of(path);
            case MACOS -> List.of(deer.client.platform.SystemPrograms.MAC_OPEN, path);
            case LINUX -> List.of("xdg-open", path);
            case OTHER -> throw new UpdateException(Explanation.of(UpdateProblem.UNSUPPORTED_SYSTEM));
        };
    }

    /**
     * Apre un installer dopo averlo verificato di nuovo: il sistema mostra il
     * suo programma di installazione, che chiede conferma all'utente.
     *
     * @param installer il file scaricato
     * @param update l'aggiornamento con dimensione e SHA-256 firmati
     */
    public static void openInstaller(Path installer, Update update) throws IOException {
        if (update.kind() != PackageKind.INSTALLER) {
            throw new UpdateException(Explanation.of(UpdateProblem.NOT_AN_INSTALLER));
        }
        Updater.verifyFile(installer, update.entry());
        new ProcessBuilder(openCommand(installer, update.platform().os()))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
