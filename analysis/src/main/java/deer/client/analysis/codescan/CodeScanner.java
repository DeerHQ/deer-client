package deer.client.analysis.codescan;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Trova le istruzioni SQL scritte dentro il codice di un'applicazione. Legge e basta: non esegue niente e non
 * tocca i file.
 */
public final class CodeScanner {
    /** Le estensioni lette; le altre si ignorano. */
    private static final List<String> EXTENSIONS =
            List.of("java", "cs", "py", "js", "ts", "cbl", "cob", "cpy", "xml", "sql", "sh", "ps1");
    private static final long MAX_BYTES = 5_000_000;

    private static final Pattern SQL = Pattern.compile("(?is)^\\s*(select\\b.+|insert\\s+into\\b.+|update\\s+\\S+\\s+set\\b.*"
            + "|delete\\s+from\\b.+|merge\\s+into\\b.+|with\\s+\\w+(\\s*\\([^)]*\\))?\\s+as\\s*\\(.*)");
    /** Commenti (da saltare) oppure un letterale: testo a tre virgolette, verbatim di C#, virgolette, apici. */
    private static final Pattern LITERAL = Pattern.compile("(?s)//[^\\n]*|/\\*.*?\\*/|\"\"\"(.*?)\"\"\"|'''(.*?)'''"
            + "|@\"((?:[^\"]|\"\")*)\"|\"((?:\\\\.|[^\"\\\\\\n])*)\"|'((?:\\\\.|[^'\\\\\\n])*)'|`((?:\\\\.|[^`\\\\])*)`");
    private static final Pattern HASH_COMMENT = Pattern.compile("(?m)^\\s*#[^\\n]*");
    private static final Pattern EXEC_SQL = Pattern.compile("(?is)\\bEXEC\\s+SQL\\b(.*?)\\bEND-EXEC\\b");
    private static final Pattern XML_TEXT = Pattern.compile("(?s)<!--.*?-->|>([^<>]*(?:<!\\[CDATA\\[.*?\\]\\]>[^<>]*)*)<(/?)");

    /** Come si giudica una query. */
    public enum Level {
        SIMPLE,
        COMPLEX,
        PROBLEM,
        INVALID,
        INCOMPLETE
    }

    /**
     * Una query trovata.
     *
     * @param file il percorso relativo alla cartella
     * @param reason il motivo del giudizio, una parola stabile; vuoto per le semplici
     */
    public record Query(String file, int line, Level level, String reason, String sql) {}

    /** Le query e i file saltati, ognuno con il motivo. */
    public record Result(List<Query> queries, List<String> skipped) {}

    private CodeScanner() {}

    /**
     * @param folder la cartella scelta
     * @param excluded schemi «glob» sul percorso relativo
     */
    public static Result scan(Path folder, List<String> excluded) throws IOException {
        List<PathMatcher> matchers = excluded.stream().filter(g -> !g.isBlank())
                .map(g -> FileSystems.getDefault().getPathMatcher("glob:" + g.strip())).toList();
        List<Query> queries = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Path relative = folder.relativize(file);
                String name = relative.toString().replace('\\', '/');
                String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                if (matchers.stream().anyMatch(m -> m.matches(relative))) {
                    skipped.add(name + " (excluded)");
                } else if (!EXTENSIONS.contains(extension)) {
                    return FileVisitResult.CONTINUE;
                } else if (attributes.size() > MAX_BYTES) {
                    skipped.add(name + " (too large)");
                } else {
                    try {
                        queries.addAll(extract(name, Files.readString(file)));
                    } catch (CharacterCodingException e) {
                        skipped.add(name + " (encoding)");
                    } catch (IOException e) {
                        skipped.add(name + " (unreadable)");
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) {
                skipped.add(folder.relativize(file) + " (unreadable)");
                return FileVisitResult.CONTINUE;
            }
        });
        queries.sort(Comparator.comparing(Query::file).thenComparingInt(Query::line));
        skipped.sort(null);
        return new Result(queries, skipped);
    }

    /** Le query di un file; il nome decide il linguaggio. */
    static List<Query> extract(String file, String content) {
        String extension = file.substring(file.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        List<Query> out = new ArrayList<>();
        switch (extension) {
            case "sql" -> {
                int from = 0;
                for (String part : content.split(";", -1)) {
                    String clean = part.replaceAll("(?m)--[^\\n]*", "");
                    if (SQL.matcher(clean).matches()) {
                        int start = from + Math.max(0, part.indexOf(clean.strip().split("\\s+")[0]));
                        add(out, file, content, start, clean, false);
                    }
                    from += part.length() + 1;
                }
            }
            case "cbl", "cob", "cpy" -> {
                Matcher m = EXEC_SQL.matcher(content);
                while (m.find()) {
                    add(out, file, content, m.start(), m.group(1), false);
                }
            }
            case "xml" -> {
                Matcher m = XML_TEXT.matcher(content);
                while (m.find()) {
                    String text = m.group(1);
                    if (text == null) {
                        continue;
                    }
                    text = text.replace("<![CDATA[", "").replace("]]>", "").replace("&lt;", "<")
                            .replace("&gt;", ">").replace("&amp;", "&");
                    // Un tag dentro la query (un «if», un «where») la compone a pezzi.
                    add(out, file, content, m.start(1), text, m.group(2).isEmpty() || text.contains("${"));
                }
            }
            default -> {
                String source = extension.equals("py") || extension.equals("sh") || extension.equals("ps1")
                        ? blank(HASH_COMMENT, content) : content;
                Matcher m = LITERAL.matcher(source);
                while (m.find()) {
                    for (int g = 1; g <= m.groupCount(); g++) {
                        if (m.group(g) != null) {
                            add(out, file, content, m.start(), m.group(g).replace("\\n", " ").replace("\\t", " "),
                                    composed(source, m));
                        }
                    }
                }
            }
        }
        return out;
    }

    private static String blank(Pattern comments, String content) {
        return comments.matcher(content).replaceAll(r -> " ".repeat(r.group().length()));
    }

    private static boolean composed(String source, Matcher literal) {
        int after = literal.end();
        while (after < source.length() && Character.isWhitespace(source.charAt(after))) {
            after++;
        }
        boolean joined = after < source.length() && "+%&.".indexOf(source.charAt(after)) >= 0;
        String text = literal.group();
        int start = literal.start();
        boolean formatted = start > 0 && (source.charAt(start - 1) == 'f' || source.charAt(start - 1) == '$')
                && text.contains("{");
        return joined || formatted || text.contains("${");
    }

    private static void add(List<Query> out, String file, String content, int at, String text, boolean composed) {
        String sql = text.replaceAll("\\s+", " ").strip();
        if (!SQL.matcher(sql).matches() && !(file.matches("(?i).*\\.(cbl|cob|cpy)") && !sql.isEmpty())) {
            return;
        }
        int line = 1 + (int) content.substring(0, at).chars().filter(c -> c == '\n').count();
        out.add(judge(file, line, sql, composed));
    }

    static Query judge(String file, int line, String sql, boolean composed) {
        String bare = sql.replaceAll("'(?:[^']|'')*'", "''").toLowerCase(Locale.ROOT);
        Level level = Level.PROBLEM;
        String reason;
        if (composed) {
            level = Level.INCOMPLETE;
            reason = "composed";
        } else if (bare.chars().filter(c -> c == '(').count() != bare.chars().filter(c -> c == ')').count()
                || bare.chars().filter(c -> c == '\'').count() % 2 != 0
                || bare.startsWith("select") && bare.matches(".*(,\\s*from\\b|\\b(where|and|from)\\s*$).*")) {
            level = Level.INVALID;
            reason = "syntax";
        } else if ((bare.startsWith("update") || bare.startsWith("delete")) && !bare.matches(".*\\bwhere\\b.*")) {
            reason = "no-where";
        } else if (bare.matches(".*\\bselect\\s+(distinct\\s+)?(\\w+\\.)?\\*.*")) {
            reason = "select-star";
        } else if (sql.toLowerCase(Locale.ROOT).matches(".*\\blike\\s+n?'%.*")) {
            reason = "leading-wildcard";
        } else if (bare.matches(".*\\bfrom\\s+[\\w.]+(\\s+\\w+)?\\s*,\\s*[\\w.]+.*") && !bare.contains(" where ")) {
            reason = "cartesian";
        } else if (bare.matches(".*\\b(join|union|group by|having)\\b.*") || bare.matches(".*\\(\\s*select\\b.*")) {
            level = Level.COMPLEX;
            reason = "joins-or-subqueries";
        } else {
            level = Level.SIMPLE;
            reason = "";
        }
        return new Query(file, line, level, reason, sql);
    }
}
