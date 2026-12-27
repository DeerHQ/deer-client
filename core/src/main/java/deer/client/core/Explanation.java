package deer.client.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il motivo di un errore o di una nota, come dato: un identificatore stabile e i valori. I moduli di
 * base e i driver non traducono: {@link #message()} è il testo italiano, per la riga di comando e i log;
 * l'applicazione sceglie il suo da {@link #key()} e, se non ha la chiave, tiene l'italiano.
 *
 * <p>Ogni modulo dichiara i suoi motivi in un enum che implementa {@link Code}.
 *
 * @param code quale motivo
 * @param args i valori, nell'ordine dei segnaposto: stringhe, o altri motivi da tradurre a loro volta
 */
public record Explanation(Code code, List<Object> args) {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d)}");

    /** Un motivo possibile. Lo implementa un enum, che dà anche {@link #name()}. */
    public interface Code {
        /** Il testo italiano, con i valori nei segnaposto {@code {0}}, {@code {1}}… */
        String italian();

        /** Il gruppo dell'enum: con il nome fa l'identificatore. */
        String group();

        /** Il nome nell'enum. */
        String name();
    }

    /** Copia i valori. */
    public Explanation {
        Objects.requireNonNull(code, "code");
        args = List.copyOf(args);
    }

    /** Il motivo con i suoi valori: un {@link Code} diventa un motivo, il resto il suo testo. */
    public static Explanation of(Code code, Object... args) {
        List<Object> values = new ArrayList<>(args.length);
        for (Object a : args) {
            values.add(a instanceof Explanation ? a : a instanceof Code c ? of(c) : String.valueOf(a));
        }
        return new Explanation(code, values);
    }

    /**
     * Che cosa dire di un errore dentro un altro messaggio: il motivo, se lui o una sua causa lo porta,
     * se no il suo testo.
     */
    public static Object detail(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof Explained e) {
                return e.explanation();
            }
        }
        return String.valueOf(error.getMessage());
    }

    /**
     * Il motivo di un errore, se lo porta lui o la causa di cui ripete il messaggio: chi rilancia un errore
     * con lo stesso testo ({@code new IOException(e.getMessage(), e)}) non ne cambia il senso. Un errore che
     * ha un messaggio suo, come quello di un server o di un driver, non prende il motivo di una causa.
     */
    public static Optional<Explanation> find(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof Explained e) {
                return Optional.of(e.explanation());
            }
            if (t.getCause() == null || t.getCause() == t
                    || !Objects.equals(t.getMessage(), t.getCause().getMessage())) {
                break;
            }
        }
        return Optional.empty();
    }

    /** L'identificatore stabile, per esempio {@code cron.EMPTY}. */
    public String key() {
        return code.group() + "." + code.name();
    }

    /** Il testo italiano. */
    public String message() {
        return fill(code.italian(), args.stream()
                .map(a -> a instanceof Explanation e ? e.message() : (String) a).toList());
    }

    /**
     * Mette i valori nei segnaposto di un testo. Non è {@code MessageFormat}: apostrofi e numeri restano
     * come sono, e le graffe dentro un valore non sono segnaposto.
     */
    public static String fill(String pattern, List<String> values) {
        return PLACEHOLDER.matcher(pattern).replaceAll(m -> {
            int i = Integer.parseInt(m.group(1));
            return Matcher.quoteReplacement(i < values.size() ? values.get(i) : m.group());
        });
    }
}
