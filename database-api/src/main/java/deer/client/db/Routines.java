package deer.client.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Procedure e funzioni di un motore: la firma letta dal catalogo e la chiamata
 * scritta nella sua sintassi.
 */
public interface Routines {

    /** La direzione di un parametro. */
    enum Direction {
        IN, OUT, INOUT
    }

    /** Che cosa passare a un parametro di ingresso. */
    enum Choice {
        VALUE, NULL, EMPTY, DEFAULT
    }

    /**
     * @param name il nome, vuoto per un parametro senza nome
     * @param type il tipo come lo scrive il motore
     * @param defaultText il predefinito, o {@code null} se il catalogo non lo dice
     * @param supported falso per i tipi che il modulo non sa scrivere (record, collezioni)
     */
    record Parameter(String name, String type, Direction direction, boolean hasDefault, String defaultText,
            boolean supported) {}

    /**
     * Una versione di una procedura o di una funzione.
     *
     * @param pack il package, o {@code null}
     * @param returnType il tipo restituito, o {@code null}
     * @param setReturning vero per una funzione che restituisce righe
     */
    record Routine(String catalog, String schema, String pack, String name, boolean function, List<Parameter> parameters,
            String returnType, boolean setReturning) {
        public Routine {
            parameters = List.copyOf(parameters);
        }

        /** Nome e firma, per distinguere le versioni. */
        public String signature() {
            List<String> parts = new ArrayList<>();
            for (Parameter p : parameters) {
                parts.add((p.direction() == Direction.IN ? "" : p.direction() + " ")
                        + (p.name().isEmpty() ? "" : p.name() + " ") + p.type());
            }
            String text = (pack == null ? "" : pack + ".") + name + "(" + String.join(", ", parts) + ")";
            return returnType == null ? text : text + " → " + returnType;
        }

        /** Vero se tutti i tipi si possono passare e leggere dal modulo. */
        public boolean supported() {
            return parameters.stream().allMatch(Parameter::supported);
        }
    }

    /** Il valore scelto per un parametro. */
    record Argument(Choice choice, String text, boolean secret) {}

    /** Un valore in uscita da registrare sulla chiamata, nell'ordine dei segnaposto. */
    record Out(String name, int jdbcType, boolean cursor) {}

    /**
     * La chiamata da eseguire.
     *
     * @param setup le istruzioni prima della chiamata
     * @param call la chiamata
     * @param outs i valori in uscita dei segnaposto {@code ?} di {@code call}
     * @param query la lettura dei valori in uscita dopo la chiamata, o {@code null}
     * @param script lo stesso testo, da aprire nell'editor
     * @param fetchCursor dove i cursori tornano come nomi, la lettura di uno di essi; altrimenti {@code null}
     */
    record Call(List<String> setup, String call, List<Out> outs, String query, String script,
            UnaryOperator<String> fetchCursor) {
        public Call {
            setup = List.copyOf(setup);
            outs = List.copyOf(outs);
        }
    }

    /**
     * Le versioni della routine del nodo; per un package, tutte le sue routine.
     */
    List<Routine> describe(Connection connection, MetaNode node) throws SQLException;

    /** La chiamata, con un argomento per ogni parametro (ignorato per quelli solo in uscita). */
    Call call(Routine routine, List<Argument> arguments);

    /** Il motivo per cui non c'è una chiamata, se la routine non si può chiamare dal modulo. */
    default Optional<String> unsupportedType(Routine routine) {
        return routine.parameters().stream().filter(p -> !p.supported()).map(Parameter::type).findFirst();
    }
}
