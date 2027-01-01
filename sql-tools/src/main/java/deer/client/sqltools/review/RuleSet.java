package deer.client.sqltools.review;

import deer.client.sql.review.CodeRule;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

/**
 * Un insieme di regole con nome: quelle spente, le soglie e le regole
 * dell'utente. È un file di testo da condividere con il team. Si elencano le
 * spente, così una regola nuova vale anche per gli insiemi già scritti.
 */
public record RuleSet(String name, Set<String> disabled, CodeRule.Limits limits, List<UserRule> userRules) {
    public static final RuleSet DEFAULT = new RuleSet("default", Set.of(), CodeRule.Limits.DEFAULT, List.of());

    public RuleSet {
        disabled = Set.copyOf(disabled);
        userRules = List.copyOf(userRules);
    }

    public boolean enabled(String rule) {
        return !disabled.contains(rule);
    }

    public void save(Path file) throws IOException {
        StringBuilder out = new StringBuilder();
        line(out, "name", name);
        line(out, "disabled", String.join(",", new TreeSet<>(disabled)));
        line(out, "maxComplexity", String.valueOf(limits.maxComplexity()));
        line(out, "maxDepth", String.valueOf(limits.maxDepth()));
        for (int i = 0; i < userRules.size(); i++) {
            UserRule r = userRules.get(i);
            String key = "user." + i + ".";
            line(out, key + "id", r.id());
            line(out, key + "type", r.structural() ? "structure" : "text");
            line(out, key + "pattern", r.pattern());
            line(out, key + "message", r.message());
            line(out, key + "severity", r.severity().name());
        }
        Files.writeString(file, out, StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder out, String key, String value) {
        out.append(key).append('=')
                .append(value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")
                        .replaceFirst("^ ", "\\\\ "))
                .append('\n');
    }

    /** @throws IOException se il file non si legge o non è un insieme di regole */
    public static RuleSet load(Path file) throws IOException {
        Properties p = new Properties();
        p.load(new StringReader(Files.readString(file, StandardCharsets.UTF_8)));
        if (p.getProperty("name") == null) {
            throw new IOException(file.getFileName().toString());
        }
        try {
            List<UserRule> user = new ArrayList<>();
            for (int i = 0; p.getProperty("user." + i + ".id") != null; i++) {
                String key = "user." + i + ".";
                user.add(new UserRule(p.getProperty(key + "id"), "structure".equals(p.getProperty(key + "type")),
                        p.getProperty(key + "pattern", ""), p.getProperty(key + "message", ""),
                        CodeRule.Severity.valueOf(p.getProperty(key + "severity", "WARNING"))));
            }
            Set<String> off = new TreeSet<>(List.of(p.getProperty("disabled", "").split(",")));
            off.remove("");
            return new RuleSet(p.getProperty("name"), off, new CodeRule.Limits(
                    Integer.parseInt(p.getProperty("maxComplexity", "15").strip()),
                    Integer.parseInt(p.getProperty("maxDepth", "5").strip())), user);
        } catch (IllegalArgumentException e) {
            throw new IOException(file.getFileName() + ": " + e.getMessage(), e);
        }
    }
}
