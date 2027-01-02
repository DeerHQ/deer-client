package deer.client.sql.review;

import java.util.List;

/**
 * Una regola di controllo del codice procedurale. Titolo e rischio li scrive
 * l'interfaccia dalle chiavi {@code review.rule.<id>.title} e {@code .why};
 * gli esempi sono codice e valgono in ogni lingua.
 */
public interface CodeRule {
    /** Quanto è grave. */
    enum Severity { ERROR, WARNING, INFO }

    /**
     * Un punto trovato.
     *
     * @param offset la posizione nel testo analizzato
     * @param detail il nome coinvolto (variabile, cursore, numero), o vuoto
     */
    record Hit(int offset, String detail) {}

    String id();

    Severity severity();

    String badExample();

    String goodExample();

    /** I punti dell'unità che violano la regola; le soglie valgono solo per chi le usa. */
    List<Hit> check(CodeUnit unit, Limits limits);

    /** Le soglie di un insieme di regole. */
    record Limits(int maxComplexity, int maxDepth) {
        public static final Limits DEFAULT = new Limits(15, 5);
    }
}
