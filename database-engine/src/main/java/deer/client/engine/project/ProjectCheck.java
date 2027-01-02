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
import java.util.Set;

/** I riferimenti fra gli oggetti di un progetto. */
public final class ProjectCheck {
    private static final Set<String> SYSTEM = Set.of("sys", "information_schema", "pg_catalog");

    private ProjectCheck() {}

    /** Che cosa non va. */
    public enum Kind { MISSING_FILE, UNKNOWN_REFERENCE, DUPLICATE, EXTERNAL }

    /**
     * @param file il file, o quello del progetto per un file mancante
     * @param line la riga, da 1
     * @param subject il nome dell'oggetto o del file
     */
    public record Problem(Kind kind, Path file, int line, String subject) {
        public boolean error() {
            return kind != Kind.EXTERNAL;
        }
    }

    public static List<Problem> check(SqlProject project, SqlFlavor flavor) throws IOException {
        List<Problem> out = new ArrayList<>();
        project.missing().forEach(m -> out.add(new Problem(Kind.MISSING_FILE, project.file(), 1, m)));
        Map<Path, SqlObjects.Facts> facts = new LinkedHashMap<>();
        for (Path source : project.sources()) {
            facts.put(source, SqlObjects.read(Files.readString(source), flavor));
        }
        Map<String, List<String>> declared = new java.util.HashMap<>();
        facts.forEach((file, f) -> f.declared().forEach(n -> {
            List<String> schemas = declared.computeIfAbsent(lower(n.name()), k -> new ArrayList<>());
            String schema = schemaOf(n);
            if (schemas.contains(schema)) {
                out.add(new Problem(Kind.DUPLICATE, file, n.line(), n.shown()));
            } else {
                schemas.add(schema);
            }
        }));
        facts.forEach((file, f) -> f.references().forEach(n -> {
            if (SYSTEM.contains(lower(n.schema())) || lower(n.name()).startsWith("sp_")
                    || lower(n.name()).startsWith("xp_")) {
                return;
            }
            if (!n.database().isEmpty()) {
                out.add(new Problem(Kind.EXTERNAL, file, n.line(), n.database() + "." + n.shown()));
                return;
            }
            List<String> schemas = declared.get(lower(n.name()));
            if (schemas == null || !n.schema().isEmpty() && !schemas.contains(schemaOf(n))) {
                out.add(new Problem(Kind.UNKNOWN_REFERENCE, file, n.line(), n.shown()));
            }
        }));
        return out;
    }

    private static String schemaOf(SqlObjects.Name n) {
        return n.schema().isEmpty() ? "dbo" : lower(n.schema());
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
