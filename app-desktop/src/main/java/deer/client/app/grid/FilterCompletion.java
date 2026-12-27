package deer.client.app.grid;

import deer.client.app.widgets.CompletionItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

/**
 * Le proposte di completamento dei campi {@code WHERE} e {@code ORDER BY}
 * della scheda Dati: nomi delle colonne, operatori e parole chiave, filtrati
 * per la parola che si sta scrivendo. Prima le colonne, poi il resto. Una
 * colonna il cui nome non è un identificatore semplice si propone già
 * quotata dal dialetto.
 */
public final class FilterCompletion {
    /** Le parole e gli operatori del campo {@code WHERE}. */
    static final List<String> WHERE_WORDS = List.of("AND", "OR", "NOT", "IS NULL", "IS NOT NULL", "LIKE", "NOT LIKE",
            "IN ()", "NOT IN ()", "BETWEEN", "EXISTS", "TRUE", "FALSE", "NULL", "=", "<>", "<", "<=", ">", ">=");
    /** Le parole del campo {@code ORDER BY}. */
    static final List<String> ORDER_WORDS = List.of("ASC", "DESC", "NULLS FIRST", "NULLS LAST");

    private final List<String> columns;
    private final UnaryOperator<String> quoter;
    private final boolean orderBy;

    /**
     * @param columns i nomi delle colonne della tabella
     * @param quoter quota un identificatore, come il dialetto
     * @param orderBy vero per il campo {@code ORDER BY}
     */
    public FilterCompletion(List<String> columns, UnaryOperator<String> quoter, boolean orderBy) {
        this.columns = List.copyOf(columns);
        this.quoter = quoter == null ? SqlLiterals.STANDARD_QUOTER : quoter;
        this.orderBy = orderBy;
    }

    /**
     * Le proposte per il cursore in {@code caret}. Senza una parola iniziata
     * propone tutto; dentro una stringa tra apici nulla.
     */
    public List<CompletionItem> complete(String text, int caret) {
        String t = text == null ? "" : text;
        int end = Math.max(0, Math.min(caret, t.length()));
        if (insideString(t, end)) {
            return List.of();
        }
        int start = end;
        while (start > 0 && isWordChar(t.charAt(start - 1))) {
            start--;
        }
        String prefix = t.substring(start, end).toLowerCase(Locale.ROOT);
        List<CompletionItem> out = new ArrayList<>();
        for (String c : columns) {
            if (c.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(new CompletionItem(c, insertable(c), "column", "", start, end));
            }
        }
        for (String c : columns) {
            String lower = c.toLowerCase(Locale.ROOT);
            if (!prefix.isEmpty() && !lower.startsWith(prefix) && lower.contains(prefix)) {
                out.add(new CompletionItem(c, insertable(c), "column", "", start, end));
            }
        }
        for (String w : orderBy ? ORDER_WORDS : WHERE_WORDS) {
            boolean symbol = !Character.isLetter(w.charAt(0));
            if (prefix.isEmpty() ? true : !symbol && w.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                out.add(new CompletionItem(w, w, "keyword", "", start, end));
            }
        }
        return out;
    }

    private String insertable(String column) {
        return column.matches("[A-Za-z_][A-Za-z0-9_]*") ? column : quoter.apply(column);
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Vero se la posizione è dentro una stringa tra apici singoli. */
    static boolean insideString(String text, int position) {
        boolean inside = false;
        for (int i = 0; i < position && i < text.length(); i++) {
            if (text.charAt(i) == '\'') {
                inside = !inside;
            }
        }
        return inside;
    }
}
