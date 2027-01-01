package deer.client.sql.review;

import java.util.List;

/**
 * Un linguaggio procedurale che si sa controllare, dichiarato dal plugin del
 * suo motore. Si legge soltanto il testo: niente si esegue.
 */
public interface CodeLanguage {
    /**
     * Un pezzo che non si è riusciti ad analizzare.
     *
     * @param name l'oggetto, se si è arrivati a leggerne il nome
     * @param offset dove ci si è fermati
     * @param reason {@code unterminated}, {@code mismatched} o {@code unsupported}
     */
    record Failure(String name, int offset, String reason) {}

    record Parsed(List<CodeUnit> units, List<Failure> failures) {}

    String id();

    Parsed parse(String text);

    List<CodeRule> rules();
}
