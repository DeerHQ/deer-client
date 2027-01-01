package deer.client.engine;

import deer.client.core.Explanation;
import java.util.Optional;

/** Chi tiene le copie di ripristino di una sessione. I metodi arrivano dal thread della sessione. */
public interface RestoreCopies {
    /**
     * I limiti di una copia.
     *
     * @param maxRows righe al massimo
     * @param maxBytes spazio al massimo
     */
    record Limits(int maxRows, long maxBytes) {}

    /** I limiti; vuoto se per questa connessione le copie sono spente. */
    Optional<Limits> limits();

    /** Chiede, prima di eseguire, se proseguire anche se il ripristino non sarà possibile. */
    boolean proceedWithout(Explanation why);

    /** Conserva una copia, dopo che l'istruzione è riuscita. */
    void save(RestoreCopy copy);
}
