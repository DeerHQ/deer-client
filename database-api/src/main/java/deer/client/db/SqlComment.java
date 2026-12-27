package deer.client.db;

import deer.client.core.Explanation;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * I commenti nel SQL generato, l'unico punto che li scrive: ogni riga comincia con {@code -- }, anche se
 * un nome di oggetto contiene un a capo, così un nome non fa mai uscire del testo dal commento.
 *
 * <p>I moduli dicono che cosa scrivere come dato ({@link Explanation}); le parole le dà la funzione di
 * {@link #setWords}, che l'applicazione imposta una volta all'avvio. Si chiama a ogni commento, quindi
 * segue il cambio di lingua. Senza, per esempio nella riga di comando, resta l'italiano dei moduli.
 */
public final class SqlComment {
    private static volatile Function<Explanation, String> words = Explanation::message;

    private SqlComment() {}

    /**
     * Imposta le parole dei commenti.
     *
     * @param text il testo di un motivo; si chiama da qualunque thread, anche da più d'uno insieme
     */
    public static void setWords(Function<Explanation, String> text) {
        words = Objects.requireNonNull(text, "text");
    }

    /** Il commento con il motivo, senza a capo in fondo. */
    public static String of(Explanation reason) {
        return text(words.apply(reason).strip());
    }

    /** Il commento con il motivo e i suoi valori. */
    public static String of(Explanation.Code code, Object... args) {
        return of(Explanation.of(code, args));
    }

    /**
     * Un testo già pronto come commento. Conta come a capo ogni terminatore di riga di Unicode, non solo
     * {@code \n}: per PostgreSQL un commento finisce anche a {@code \r}.
     */
    public static String text(String text) {
        return Arrays.stream(text.split("\\R", -1)).map(l -> "-- " + l).collect(Collectors.joining("\n"));
    }
}
