package deer.client.sqltools;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

/**
 * Un profilo di formattazione come file di testo. Nella cartella di un
 * progetto si chiama {@link #FILE_NAME}: lo leggono la finestra e la riga di
 * comando, così il risultato è lo stesso per tutto il team.
 */
public final class FormatProfile {
    /** Il nome del file del progetto. */
    public static final String FILE_NAME = ".deer-format.properties";

    private FormatProfile() {}

    /** Il testo del profilo, sempre nello stesso ordine. */
    public static String write(FormatOptions o) {
        return "indent=" + o.indent() + "\nkeywordCase=" + o.keywordCase() + "\nidentifierCase=" + o.identifierCase()
                + "\nmaxLineLength=" + o.maxLineLength() + "\nuseTabs=" + o.useTabs() + "\nleadingCommas="
                + o.leadingCommas() + "\nconditionsOnNewLine=" + o.conditionsOnNewLine() + "\nindentJoins="
                + o.indentJoins() + "\ncaseOnly=" + o.caseOnly() + "\nalignParameters=" + o.alignParameters()
                + "\nalignAssignments=" + o.alignAssignments() + "\n";
    }

    /** Le opzioni di un profilo; ciò che manca o non si legge vale come in {@link FormatOptions#DEFAULT}. */
    public static FormatOptions read(String text) throws IOException {
        Properties p = new Properties();
        p.load(new StringReader(text));
        FormatOptions d = FormatOptions.DEFAULT;
        return new FormatOptions(number(p, "indent", d.indent(), 1, 8),
                FormatOptions.Case.parse(p.getProperty("keywordCase"), d.keywordCase()),
                FormatOptions.Case.parse(p.getProperty("identifierCase"), d.identifierCase()),
                number(p, "maxLineLength", d.maxLineLength(), 0, 1000), flag(p, "useTabs", false),
                flag(p, "leadingCommas", false), flag(p, "conditionsOnNewLine", true), flag(p, "indentJoins", false),
                flag(p, "caseOnly", false), flag(p, "alignParameters", false), flag(p, "alignAssignments", false));
    }

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try {
            int n = Integer.parseInt(p.getProperty(key, "").strip());
            return n >= min && n <= max ? n : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean flag(Properties p, String key, boolean fallback) {
        String v = p.getProperty(key);
        return v == null ? fallback : Boolean.parseBoolean(v.strip());
    }

    /**
     * Il profilo del progetto che contiene {@code start}: il primo file trovato
     * risalendo le cartelle.
     */
    public static Optional<FormatOptions> find(Path start) throws IOException {
        for (Path dir = start.toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve(FILE_NAME);
            if (Files.isRegularFile(file)) {
                return Optional.of(read(Files.readString(file, StandardCharsets.UTF_8)));
            }
        }
        return Optional.empty();
    }
}
