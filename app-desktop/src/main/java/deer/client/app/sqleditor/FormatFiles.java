package deer.client.app.sqleditor;

import deer.client.app.I18n;
import deer.client.app.shell.ScriptEncoding;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CodeFormatter;
import deer.client.sqltools.FormatOptions;
import deer.client.sqltools.FormatProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * La formattazione di uno script e di più file, per l'editor, la finestra e
 * la riga di comando. Legge e scrive su disco: non va chiamata dal thread JavaFX.
 */
public final class FormatFiles {
    private static final Set<String> PROCEDURAL = Set.of("pks", "pkb", "pls", "plsql", "prc", "fnc", "trg");

    private FormatFiles() {}

    /** Un file: com'è e come diventerebbe. */
    public record Change(Path file, String before, String after, List<CodeFormatter.Problem> problems,
            ScriptEncoding encoding) {
        public boolean changed() {
            return !before.equals(after);
        }
    }

    /** Il pezzo formattato di uno script, con le righe dei problemi contate sullo script intero. */
    public static CodeFormatter.Result formatPart(String script, int from, int to, SqlFlavor flavor,
            FormatOptions options) {
        CodeFormatter formatter = new CodeFormatter(options);
        List<CodeFormatter.Problem> problems = new ArrayList<>();
        String text = ScriptFormatter.format(script, from, to, flavor, part -> {
            CodeFormatter.Result r = formatter.format(part, flavor);
            int at = Math.max(0, script.indexOf(part, from));
            int before = (int) script.substring(0, at).chars().filter(c -> c == '\n').count();
            r.problems().forEach(p -> problems.add(new CodeFormatter.Problem(before + p.line(), p.reason())));
            return r.text();
        });
        return new CodeFormatter.Result(text, problems);
    }

    /** Il problema come lo legge l'utente. */
    public static String describe(CodeFormatter.Problem problem) {
        String key = "format.problem." + problem.reason().name();
        return I18n.t("format.problem.line", problem.line(), I18n.t(key));
    }

    private static String extension(Path file) {
        String name = String.valueOf(file.getFileName()).toLowerCase(Locale.ROOT);
        return name.substring(name.lastIndexOf('.') + 1);
    }

    /** I file dati, e gli script SQL dentro le cartelle date; le cartelle nascoste si saltano. */
    public static List<Path> expand(List<Path> paths) throws IOException {
        Set<Path> files = new TreeSet<>();
        for (Path path : paths) {
            if (Files.isRegularFile(path)) {
                files.add(path);
            } else if (Files.isDirectory(path)) {
                try (Stream<Path> walk = Files.walk(path)) {
                    walk.filter(Files::isRegularFile)
                            .filter(f -> extension(f).equals("sql") || PROCEDURAL.contains(extension(f)))
                            .filter(f -> {
                                for (Path part : path.relativize(f)) {
                                    if (part.toString().startsWith(".")) {
                                        return false;
                                    }
                                }
                                return true;
                            })
                            .forEach(files::add);
                }
            } else {
                throw new NoSuchFileException(path.toString());
            }
        }
        return List.copyOf(files);
    }

    /**
     * Che cosa cambierebbe in un file, senza scriverlo.
     *
     * @param dialect il dialetto di tutti i file, o {@code null}: allora lo decide l'estensione
     * @param otherwise il dialetto degli altri file
     * @param fallback le scelte, se nelle cartelle del file non c'è un profilo di progetto
     */
    public static Change check(Path file, SqlFlavor dialect, SqlFlavor otherwise, FormatOptions fallback)
            throws IOException {
        ScriptEncoding.Decoded read = ScriptEncoding.read(file);
        String before = read.text();
        String text = before;
        boolean windows = text.contains("\r\n");
        if (windows) {
            text = text.replace("\r\n", "\n");
        }
        SqlFlavor flavor = dialect != null ? dialect
                : PROCEDURAL.contains(extension(file)) ? SqlFlavor.ORACLE : otherwise;
        FormatOptions options = FormatProfile.find(file.toAbsolutePath().getParent()).orElse(fallback);
        CodeFormatter.Result r = formatPart(text, 0, text.length(), flavor, options);
        String after = windows ? r.text().replace("\n", "\r\n") : r.text();
        return new Change(file, before, r.text().equals(text) ? before : after, r.problems(), read.encoding());
    }

    /** Scrive il file nella sua codifica, solo se è ancora quello letto. */
    public static boolean write(Change change) throws IOException {
        byte[] now = Files.readAllBytes(change.file());
        if (!change.encoding().decode(now).equals(change.before())) {
            return false;
        }
        Files.write(change.file(), change.encoding().encode(change.after()));
        return true;
    }
}
