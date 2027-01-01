package deer.client.sqltools.review;

import deer.client.sql.review.CodeRule.Severity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** L'esito di un'analisi: segnalazioni, segnalazioni ignorate, metriche e ciò che non si è letto. */
public record CodeReport(List<Finding> findings, List<Finding> ignored, List<Metric> metrics,
        List<Unread> unread, int objects) {

    /**
     * @param source l'oggetto o il file
     * @param unit la routine, o vuoto
     * @param code la riga di codice
     * @param detail il nome coinvolto, o il messaggio di una regola dell'utente
     * @param reason il motivo per cui è ignorata, o vuoto
     * @param print l'impronta che non dipende dal numero di riga
     */
    public record Finding(String source, String unit, int line, String rule, Severity severity, String code,
            String detail, String reason, String print) {}

    public record Metric(String source, String unit, String kind, int line, int lines, int complexity, int depth) {}

    /** @param reason {@code unterminated}, {@code mismatched}, {@code unsupported} o il messaggio dell'errore */
    public record Unread(String source, String unit, int line, String reason) {}

    /** Scrive le impronte delle segnalazioni: la base con cui confrontare le prossime analisi. */
    public void saveBaseline(Path file) throws IOException {
        Files.write(file, findings.stream().map(Finding::print).sorted().toList(), StandardCharsets.UTF_8);
    }

    /** Solo le segnalazioni che la base non ha; le righe spostate non contano. */
    public CodeReport since(Path baseline) throws IOException {
        Map<String, Integer> known = new HashMap<>();
        Files.readAllLines(baseline, StandardCharsets.UTF_8).forEach(l -> known.merge(l, 1, Integer::sum));
        List<Finding> fresh = new ArrayList<>();
        for (Finding f : findings) {
            if (known.getOrDefault(f.print(), 0) > 0) {
                known.merge(f.print(), -1, Integer::sum);
            } else {
                fresh.add(f);
            }
        }
        return new CodeReport(fresh, ignored, metrics, unread, objects);
    }
}
