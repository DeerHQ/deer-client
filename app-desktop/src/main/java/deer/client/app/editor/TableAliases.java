package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.sqltools.Completion;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Gli alias preferiti per tabella ({@code alias.txt}, righe {@code tabella=alias}), usati dal completamento. */
final class TableAliases {
    private static final Pattern SOURCE = Pattern.compile("(?is).*\\b(FROM|JOIN)\\s+$");
    private static final Pattern JOIN = Pattern.compile("^(\\S+) (\\w+) ON ");
    private static volatile CompletableFuture<List<String>> lines;

    private TableAliases() {}

    private static Path file(AppContext app) {
        return app.platform().directories().config().resolve("alias.txt");
    }

    /** Le righe salvate, lette una volta in sottofondo. */
    static CompletableFuture<List<String>> load(AppContext app) {
        if (lines == null) {
            Path file = file(app);
            lines = CompletableFuture.supplyAsync(() -> {
                try {
                    return Files.exists(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.<String>of();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        return lines;
    }

    static CompletableFuture<Void> save(AppContext app, String text) {
        List<String> kept = text.lines().map(String::strip).filter(l -> l.matches("[^=]+=\\s*[A-Za-z_]\\w*")).toList();
        lines = CompletableFuture.completedFuture(kept);
        Path file = file(app);
        return CompletableFuture.runAsync(() -> {
            try {
                Files.createDirectories(file.getParent());
                Files.write(file, kept, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** Le proposte con gli alias preferiti; senza preferenze, o finché si leggono, restano com'erano. */
    static List<Completion> apply(AppContext app, String text, List<Completion> found) {
        List<String> saved = load(app).isDone() && !lines.isCompletedExceptionally() ? lines.join() : List.of();
        if (saved.isEmpty()) {
            return found;
        }
        Map<String, String> aliases = new HashMap<>();
        for (String line : saved) {
            String[] p = line.split("=", 2);
            if (p.length == 2) {
                aliases.put(p[0].strip().toLowerCase(Locale.ROOT), p[1].strip());
            }
        }
        return found.stream().map(c -> withAlias(aliases, text, c)).toList();
    }

    static Completion withAlias(Map<String, String> aliases, String text, Completion c) {
        String insert = c.insertText();
        String table = null;
        Matcher join = JOIN.matcher(insert);
        if (c.kind() == Completion.Kind.JOIN && join.find()) {
            table = join.group(1);
        } else if ((c.kind() == Completion.Kind.TABLE || c.kind() == Completion.Kind.VIEW)
                && SOURCE.matcher(text.substring(Math.max(0, c.replaceStart() - 40), c.replaceStart())).matches()) {
            table = insert;
        }
        if (table == null) {
            return c;
        }
        String bare = table.substring(table.lastIndexOf('.') + 1).replaceAll("[\\[\\]\"`]", "");
        String alias = aliases.get(bare.toLowerCase(Locale.ROOT));
        // Un alias già usato nel testo darebbe un'istruzione ambigua.
        if (alias == null || Pattern.compile("(?i)\\b" + alias + "\\b").matcher(text).find()) {
            return c;
        }
        String changed = c.kind() == Completion.Kind.JOIN
                ? table + " " + alias + insert.substring(join.end(2))
                        .replaceAll("(?<![\\w.])" + join.group(2) + "\\.", alias + ".")
                : insert + " " + alias;
        return new Completion(c.label(), changed, c.kind(), c.detail(), c.replaceStart(), c.replaceEnd(), c.note());
    }
}
