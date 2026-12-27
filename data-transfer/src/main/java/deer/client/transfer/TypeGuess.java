package deer.client.transfer;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Suggerisce il tipo delle colonne di un CSV da un campione di righe, per creare una tabella
 * nuova.
 *
 * <p>Sceglie il tipo più stretto che accetta tutti i valori non vuoti: un intero, poi un
 * decimale, poi vero o falso, una data, una data con ora, altrimenti testo. I numeri con zeri
 * iniziali come {@code 007} restano testo, perché sono codici e non quantità; {@code 0} e
 * {@code 1} sono interi, non boolean. Una colonna tutta vuota è testo.
 */
public final class TypeGuess {

    private static final Set<String> BOOLEAN_WORDS =
            Set.of("true", "false", "t", "f", "yes", "no", "y", "n", "sì", "si", "vero", "falso");

    private TypeGuess() {}

    /**
     * Il tipo di una colonna.
     *
     * @param samples i valori del campione; vuoti e {@code null} non contano
     * @return il tipo suggerito
     */
    public static ImportType guess(Iterable<String> samples) {
        Set<ImportType> possible = EnumSet.of(ImportType.INTEGER, ImportType.DECIMAL, ImportType.BOOLEAN,
                ImportType.DATE, ImportType.TIMESTAMP);
        boolean any = false;
        for (String raw : samples) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            any = true;
            String s = raw.strip();
            if (leadingZero(s)) {
                possible.remove(ImportType.INTEGER);
                possible.remove(ImportType.DECIMAL);
            }
            if (!BOOLEAN_WORDS.contains(s.toLowerCase(Locale.ROOT))) {
                possible.remove(ImportType.BOOLEAN);
            }
            possible.removeIf(t -> t != ImportType.BOOLEAN && !t.accepts(s));
            if (possible.isEmpty()) {
                return ImportType.TEXT;
            }
        }
        if (!any) {
            return ImportType.TEXT;
        }
        for (ImportType t : List.of(ImportType.INTEGER, ImportType.DECIMAL, ImportType.BOOLEAN, ImportType.DATE,
                ImportType.TIMESTAMP)) {
            if (possible.contains(t)) {
                return t;
            }
        }
        return ImportType.TEXT;
    }

    /**
     * Il tipo di ogni colonna di un campione di righe.
     *
     * @param rows le righe del campione, senza intestazione; le righe corte contano come vuote
     * @param columnCount quante colonne
     * @return un tipo per colonna
     */
    public static List<ImportType> guessColumns(List<List<String>> rows, int columnCount) {
        List<ImportType> types = new ArrayList<>(columnCount);
        for (int i = 0; i < columnCount; i++) {
            int column = i;
            types.add(guess(rows.stream().map(r -> column < r.size() ? r.get(column) : null).toList()));
        }
        return types;
    }

    /**
     * Un {@code CREATE TABLE} con i tipi SQL standard di {@link ImportType#sqlName()}.
     *
     * @param table nome della tabella, passato a {@code quote} come un solo identificatore
     * @param columns nomi delle colonne
     * @param types un tipo per colonna
     * @param quote racchiude un identificatore secondo il database di destinazione
     * @return l'istruzione, senza punto e virgola finale
     */
    public static String createTable(String table, List<String> columns, List<ImportType> types,
            Function<String, String> quote) {
        return createTable(table, columns, types, quote, ImportType::sqlName);
    }

    /**
     * Un {@code CREATE TABLE} con i nomi dei tipi scelti dal chiamante.
     *
     * @param table nome della tabella, passato a {@code quote} come un solo identificatore
     * @param columns nomi delle colonne
     * @param types un tipo per colonna
     * @param quote racchiude un identificatore secondo il database di destinazione
     * @param typeName il nome SQL di un tipo nel database di destinazione
     * @return l'istruzione, senza punto e virgola finale
     * @throws IllegalArgumentException se colonne e tipi non sono tanti quanti, o non ci sono
     *     colonne
     */
    public static String createTable(String table, List<String> columns, List<ImportType> types,
            Function<String, String> quote, Function<ImportType, String> typeName) {
        if (columns.size() != types.size() || columns.isEmpty()) {
            throw new IllegalArgumentException("servono tante colonne quanti tipi, almeno una");
        }
        StringBuilder b = new StringBuilder("CREATE TABLE ").append(quote.apply(table)).append(" (");
        for (int i = 0; i < columns.size(); i++) {
            b.append(i > 0 ? "," : "").append("\n  ").append(quote.apply(columns.get(i))).append(' ')
                    .append(typeName.apply(types.get(i)));
        }
        return b.append("\n)").toString();
    }

    /** Vero per i numeri come {@code 007} o {@code 01.5}: hanno uno zero iniziale superfluo. */
    private static boolean leadingZero(String s) {
        String digits = s.startsWith("-") || s.startsWith("+") ? s.substring(1) : s;
        return digits.length() > 1 && digits.charAt(0) == '0' && Character.isDigit(digits.charAt(1));
    }
}
