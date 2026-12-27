package deer.client.app;

import deer.client.core.Explained;
import deer.client.core.Explanation;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Perché la cronologia non si è aperta, detto all'utente. Il caso che conta
 * di più è la libreria nativa di SQLite bloccata dal sistema, per esempio dal
 * controllo delle applicazioni di Windows: lì il file history.db è a
 * posto e il rimedio è un altro.
 *
 * <p>Le cause si tengono come motivi o come testi: la cronologia si apre mentre
 * la lingua dell'interfaccia non è ancora scelta, e le parole si mettono quando
 * la finestra le mostra.
 */
record HistoryProblem(List<Object> causes, boolean nativeLibrary) {

    static HistoryProblem of(Throwable error) {
        Set<Object> causes = new LinkedHashSet<>();
        boolean nativeLibrary = false;
        Set<Throwable> seen = new java.util.HashSet<>();
        for (Throwable t = error; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof LinkageError) {
                nativeLibrary = true;
            }
            String m = t.getMessage();
            if (t instanceof Explained explained) {
                causes.add(explained.explanation());
            } else if (m != null && !m.isBlank()) {
                causes.add(m.strip());
                // sqlite-jdbc: «No native library found for os.name=…», «Error loading native library: …».
                if (m.toLowerCase(java.util.Locale.ROOT).contains("native library")) {
                    nativeLibrary = true;
                }
            }
        }
        if (causes.isEmpty()) {
            causes.add(error.getClass().getSimpleName());
        }
        return new HistoryProblem(new ArrayList<>(causes), nativeLibrary);
    }

    /** Le cause in italiano, per il log. */
    String cause() {
        return causes.stream().map(c -> c instanceof Explanation e ? e.message() : (String) c)
                .collect(Collectors.joining(": "));
    }

    /** Il testo per la finestra della cronologia. */
    String text() {
        String said = causes.stream().map(c -> c instanceof Explanation e ? ExplanationTexts.text(e) : (String) c)
                .collect(Collectors.joining(": "));
        String text = I18n.t("history.unavailable") + "\n\n" + I18n.t("history.unavailableCause", said);
        return nativeLibrary ? text + "\n\n" + I18n.t("history.unavailableNative") : text;
    }
}
