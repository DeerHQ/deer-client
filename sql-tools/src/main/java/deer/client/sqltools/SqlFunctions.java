package deer.client.sqltools;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Le funzioni proposte dall'autocompletamento: quelle comuni a quasi tutti i
 * database, più quelle tipiche del dialetto, che dà il plugin del database
 * ({@code DatabasePlugin.sqlFunctions()}). Senza funzioni del dialetto restano
 * le comuni.
 */
public final class SqlFunctions {
    /**
     * Una funzione da proporre.
     *
     * @param name il nome, in maiuscolo
     * @param insertText il testo da inserire, di solito il nome con la parentesi aperta
     * @param detail una descrizione breve
     */
    public record Function(String name, String insertText, String detail) {}

    private static final List<Function> COMMON = List.of(
            f("COUNT", "aggregata"),
            f("SUM", "aggregata"),
            f("AVG", "aggregata"),
            f("MIN", "aggregata"),
            f("MAX", "aggregata"),
            f("COALESCE", "primo valore non nullo"),
            f("NULLIF", "NULL se uguali"),
            f("CAST", "conversione di tipo"),
            f("UPPER", "testo maiuscolo"),
            f("LOWER", "testo minuscolo"),
            f("TRIM", "toglie gli spazi"),
            f("LENGTH", "lunghezza del testo"),
            f("SUBSTRING", "parte del testo"),
            f("REPLACE", "sostituisce nel testo"),
            f("CONCAT", "concatena"),
            f("ROUND", "arrotonda"),
            f("ABS", "valore assoluto"),
            new Function("ROW_NUMBER", "ROW_NUMBER() OVER (", "finestra"),
            f("RANK", "finestra"),
            f("LAG", "finestra: riga precedente"),
            f("LEAD", "finestra: riga successiva"),
            new Function("CURRENT_TIMESTAMP", "CURRENT_TIMESTAMP", "data e ora correnti"),
            new Function("CURRENT_DATE", "CURRENT_DATE", "data corrente"));

    private SqlFunctions() {}

    private static Function f(String name, String detail) {
        return new Function(name, name + "(", detail);
    }

    /**
     * Le funzioni da proporre: le comuni e quelle del dialetto, senza doppioni
     * (vince la versione del dialetto).
     *
     * @param specific nome e descrizione delle funzioni del dialetto; vuota o
     *     {@code null} per le sole comuni (con {@code NOW})
     * @return le funzioni, ordinate per nome
     */
    public static List<Function> forDialect(Map<String, String> specific) {
        Map<String, Function> out = new LinkedHashMap<>();
        for (Function fn : COMMON) {
            out.put(fn.name(), fn);
        }
        if (specific == null || specific.isEmpty()) {
            out.put("NOW", new Function("NOW", "NOW()", "data e ora correnti"));
        } else {
            specific.forEach((name, detail) -> {
                String upper = name.toUpperCase(Locale.ROOT);
                out.put(upper, f(upper, detail));
            });
        }
        List<Function> sorted = new ArrayList<>(out.values());
        sorted.sort((x, y) -> x.name().compareTo(y.name()));
        return List.copyOf(sorted);
    }
}
