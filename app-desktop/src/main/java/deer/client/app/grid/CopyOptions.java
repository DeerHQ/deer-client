package deer.client.app.grid;

import java.util.List;

/**
 * Come copiare le celle negli appunti con la copia avanzata.
 *
 * @param delimiter il separatore dei campi, per esempio una tabulazione o {@code ;}
 * @param header vero per scrivere prima i nomi delle colonne
 * @param quoting quando racchiudere un valore tra virgolette
 * @param quote il carattere delle virgolette; quelle interne si raddoppiano
 * @param nullText il testo di un {@code NULL}
 * @param lineSeparator il separatore delle righe
 * @param selectedRowsOnly vero per copiare solo le righe selezionate
 * @param selectedColumnsOnly vero per copiare solo le colonne selezionate
 */
public record CopyOptions(String delimiter, boolean header, Quoting quoting, char quote, String nullText,
        String lineSeparator, boolean selectedRowsOnly, boolean selectedColumnsOnly) {

    /** Quando un valore va tra virgolette. */
    public enum Quoting {
        /** Mai: separatori e a capo nel valore diventano spazi. */
        NEVER,
        /** Solo se contiene il separatore, le virgolette o un a capo. */
        WHEN_NEEDED,
        /** Sempre, tranne i {@code NULL}. */
        ALWAYS
    }

    /** Normalizza i testi: mai {@code null}. */
    public CopyOptions {
        delimiter = delimiter == null || delimiter.isEmpty() ? "\t" : delimiter;
        quoting = quoting == null ? Quoting.WHEN_NEEDED : quoting;
        nullText = nullText == null ? "" : nullText;
        lineSeparator = lineSeparator == null || lineSeparator.isEmpty() ? "\n" : lineSeparator;
    }

    /** Le opzioni iniziali: tabulazione, intestazione, virgolette solo se servono, NULL vuoto. */
    public static CopyOptions defaults() {
        return new CopyOptions("\t", true, Quoting.WHEN_NEEDED, '"', "", "\n", true, true);
    }

    /** Il testo da copiare: l'intestazione, se richiesta, e le righe. */
    public String format(List<String> headers, List<? extends List<?>> rows) {
        StringBuilder sb = new StringBuilder();
        if (header) {
            for (int i = 0; i < headers.size(); i++) {
                sb.append(i > 0 ? delimiter : "").append(field(headers.get(i)));
            }
            sb.append(lineSeparator);
        }
        for (List<?> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                Object v = row.get(i);
                sb.append(i > 0 ? delimiter : "").append(v == null ? nullText : field(GridValues.text(v)));
            }
            sb.append(lineSeparator);
        }
        return sb.toString();
    }

    private String field(String text) {
        String q = String.valueOf(quote);
        return switch (quoting) {
            case NEVER -> text.replace(delimiter, " ").replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
            case ALWAYS -> q + text.replace(q, q + q) + q;
            case WHEN_NEEDED -> text.contains(delimiter) || text.contains(q) || text.indexOf('\n') >= 0
                    || text.indexOf('\r') >= 0 ? q + text.replace(q, q + q) + q : text;
        };
    }
}
