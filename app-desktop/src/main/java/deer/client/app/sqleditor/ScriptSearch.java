package deer.client.app.sqleditor;

import deer.client.app.widgets.TextSearch;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.MalformedInputException;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * La ricerca di un testo negli script di una cartella e delle sue
 * sottocartelle: per ogni riga che lo contiene, il file, la riga, la colonna
 * e il testo della riga. Legge solo i file di testo SQL e salta quelli grandi.
 */
public final class ScriptSearch {
    /** Le estensioni dei file in cui si cerca. */
    public static final Set<String> EXTENSIONS = Set.of("sql", "txt", "ddl", "pls", "pks", "pkb", "psql", "pgsql");
    /** Quanti risultati al massimo. */
    public static final int MAX_HITS = 5000;
    private static final long MAX_FILE_BYTES = 8L * 1024 * 1024;

    /**
     * Che cosa cercare.
     *
     * @param text il testo, o l'espressione regolare
     * @param caseSensitive distingue le maiuscole
     * @param regex il testo è un'espressione regolare
     * @param wholeWord solo parole intere
     */
    public record Query(String text, boolean caseSensitive, boolean regex, boolean wholeWord) {}

    /**
     * Una riga trovata.
     *
     * @param file il file
     * @param line la riga, da 1
     * @param column la colonna, da 1
     * @param length quanto è lungo ciò che si è trovato
     * @param preview il testo della riga, senza spazi ai bordi e accorciato
     */
    public record Hit(Path file, int line, int column, int length, String preview) {}

    /**
     * L'esito.
     *
     * @param hits le righe trovate, per file e riga
     * @param files in quanti file si è cercato
     * @param truncated vero se ci sono più di {@link #MAX_HITS} risultati
     */
    public record Result(List<Hit> hits, int files, boolean truncated) {}

    private ScriptSearch() {}

    /**
     * Il modello della ricerca.
     *
     * @param query che cosa cercare
     * @return il modello
     * @throws PatternSyntaxException se l'espressione regolare non è valida
     */
    public static Pattern pattern(Query query) {
        // La stessa regola di Ctrl+F: per «parole intere» contano le lettere e le cifre di ogni alfabeto.
        return TextSearch.compile(query.text(),
                new TextSearch.Options(query.caseSensitive(), query.wholeWord(), query.regex()));
    }

    /**
     * Cerca nella cartella.
     *
     * @param folder la cartella degli script
     * @param query che cosa cercare
     * @param cancelled vero quando chi aspetta non vuole più il risultato
     * @return le righe trovate
     * @throws IOException se la cartella non si legge
     */
    public static Result search(Path folder, Query query, BooleanSupplier cancelled) throws IOException {
        List<Hit> hits = new ArrayList<>();
        if (query.text().isEmpty() || !Files.isDirectory(folder)) {
            return new Result(hits, 0, false);
        }
        Pattern pattern = pattern(query);
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(folder, Set.of(), 24, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (cancelled.getAsBoolean()) {
                    return FileVisitResult.TERMINATE;
                }
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                int dot = name.lastIndexOf('.');
                if (attrs.isRegularFile() && dot > 0 && EXTENSIONS.contains(name.substring(dot + 1))
                        && attrs.size() <= MAX_FILE_BYTES) {
                    files.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                return !dir.equals(folder) && name.startsWith(".") ? FileVisitResult.SKIP_SUBTREE
                        : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        boolean truncated = false;
        int searched = 0;
        for (Path file : files) {
            if (cancelled.getAsBoolean() || truncated) {
                break;
            }
            int before = hits.size();
            try {
                truncated = searchFile(file, StandardCharsets.UTF_8, pattern, hits, cancelled);
            } catch (MalformedInputException e) {
                // Non è UTF-8: il file si rilegge da capo, senza ciò che si era già trovato.
                hits.subList(before, hits.size()).clear();
                truncated = searchFile(file, StandardCharsets.ISO_8859_1, pattern, hits, cancelled);
            } catch (IOException e) {
                hits.subList(before, hits.size()).clear();
                continue;
            }
            searched++;
        }
        return new Result(hits, searched, truncated);
    }

    /**
     * Cerca in un file una riga alla volta: si ferma alla prima
     * corrispondenza di troppo, o quando il risultato non serve più.
     *
     * @return vero se c'era un'altra corrispondenza oltre {@link #MAX_HITS}
     */
    private static boolean searchFile(Path file, Charset charset, Pattern pattern, List<Hit> hits,
            BooleanSupplier cancelled) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, charset)) {
            int number = 0;
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (cancelled.getAsBoolean()) {
                    return false;
                }
                number++;
                Matcher m = pattern.matcher(line);
                if (!m.find()) {
                    continue;
                }
                if (hits.size() >= MAX_HITS) {
                    return true;
                }
                String preview = line.strip();
                if (preview.length() > 200) {
                    preview = preview.substring(0, 199) + "…";
                }
                hits.add(new Hit(file, number, m.start() + 1, Math.max(1, m.end() - m.start()), preview));
            }
        }
        return false;
    }
}
