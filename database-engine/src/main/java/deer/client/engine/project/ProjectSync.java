package deer.client.engine.project;

import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Il confronto fra un database e un progetto, oggetto per oggetto, e la scrittura delle differenze scelte. */
public final class ProjectSync {
    private ProjectSync() {}

    /**
     * Un oggetto del database.
     *
     * @param folder la cartella in cui metterlo se il progetto non l'ha
     */
    public record DbObject(String schema, String name, String folder, String ddl) {}

    public enum State { ONLY_DATABASE, ONLY_PROJECT, DIFFERENT }

    /**
     * @param file il file del progetto, {@code null} per un oggetto solo nel database
     * @param writable falso se il file definisce anche altri oggetti: riscriverlo li perderebbe
     */
    public record Difference(State state, String name, Path file, DbObject database, boolean writable) {}

    public static List<Difference> compare(List<DbObject> database, SqlProject project, SqlFlavor flavor)
            throws IOException {
        record Entry(Path file, String text, int declared, String shown) {}
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Path source : project.sources()) {
            String text = Files.readString(source);
            List<SqlObjects.Name> declared = SqlObjects.read(text, flavor).declared();
            declared.forEach(n -> entries.putIfAbsent(key(n.schema(), n.name()),
                    new Entry(source, text, declared.size(), n.shown())));
        }
        List<Difference> out = new ArrayList<>();
        for (DbObject o : database) {
            Entry e = entries.remove(key(o.schema(), o.name()));
            String shown = (o.schema().isEmpty() ? "" : o.schema() + ".") + o.name();
            if (e == null) {
                out.add(new Difference(State.ONLY_DATABASE, shown, null, o, true));
            } else if (!SqlObjects.normalized(e.text(), flavor).equals(SqlObjects.normalized(o.ddl(), flavor))) {
                out.add(new Difference(State.DIFFERENT, shown, e.file(), o, e.declared() == 1));
            }
        }
        entries.values().forEach(e -> out.add(new Difference(State.ONLY_PROJECT, e.shown(), e.file(), null,
                e.declared() == 1)));
        return out;
    }

    private static String key(String schema, String name) {
        return (schema.isEmpty() ? "dbo" : schema).toLowerCase(Locale.ROOT) + "." + name.toLowerCase(Locale.ROOT);
    }

    /** Il file in cui va un oggetto che il progetto non ha. */
    public static Path newFile(Path root, DbObject o) {
        Path dir = o.schema().isEmpty() ? root : root.resolve(safe(o.schema()));
        return dir.resolve(safe(o.folder())).resolve(safe(o.name()) + ".sql");
    }

    private static String safe(String s) {
        String out = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        return out.isBlank() || out.startsWith(".") ? "_" + out : out;
    }

    /**
     * Porta nel progetto una differenza: scrive, crea o toglie il file di quel
     * solo oggetto. Dove il progetto elenca i file, l'elenco si aggiorna con lui.
     *
     * @return il file toccato
     */
    public static Path apply(Difference d, SqlProject project) throws IOException {
        if (!d.writable()) {
            throw new IllegalStateException(d.name());
        }
        if (d.state() == State.ONLY_PROJECT) {
            Files.delete(d.file());
            project.unlist(d.file());
            return d.file();
        }
        Path file = d.file() != null ? d.file() : newFile(project.root(), d.database());
        if (d.file() == null && Files.exists(file)) {
            throw new java.nio.file.FileAlreadyExistsException(file.toString());
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, d.database().ddl().stripTrailing() + "\n");
        if (d.file() == null) {
            project.list(file);
        }
        return file;
    }
}
