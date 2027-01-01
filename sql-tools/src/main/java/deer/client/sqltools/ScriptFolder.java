package deer.client.sqltools;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Gli script di una cartella, per cercarci lo stesso testo che si cerca nel database. */
public final class ScriptFolder {
    private static final Set<String> EXTENSIONS = Set.of("sql", "ddl", "pls", "plsql", "pks", "pkb", "prc", "fnc",
            "trg", "vw", "psql", "tsql");
    private static final long MAX_BYTES = 10L * 1024 * 1024;

    /** Gli script da leggere e i percorsi che non si sono potuti controllare. */
    public record Listing(List<Path> scripts, List<Path> unread) {}

    private ScriptFolder() {
    }

    /** Gli script sotto la cartella, in ordine di percorso. */
    public static Listing list(Path folder, BooleanSupplier cancelled) throws IOException {
        List<Path> scripts = new ArrayList<>();
        List<Path> unread = new ArrayList<>();
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                String name = String.valueOf(file.getFileName()).toLowerCase(Locale.ROOT);
                if (EXTENSIONS.contains(name.substring(name.lastIndexOf('.') + 1))) {
                    (attributes.size() > MAX_BYTES ? unread : scripts).add(file);
                }
                return cancelled.getAsBoolean() ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                unread.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        scripts.sort(null);
        return new Listing(scripts, unread);
    }

    /** Il testo di uno script: UTF-8, o la codifica di Windows se non lo è. */
    public static String read(Path script) throws IOException {
        byte[] bytes = Files.readAllBytes(script);
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.indexOf('\uFFFD') >= 0 ? new String(bytes, Charset.forName("windows-1252")) : text;
    }
}
