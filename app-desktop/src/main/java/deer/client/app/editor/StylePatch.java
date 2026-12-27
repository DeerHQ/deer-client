package deer.client.app.editor;

import org.fxmisc.richtext.model.StyleSpans;

/**
 * Il tratto più corto da ricolorare. Confronta gli stili già applicati con
 * quelli nuovi e tiene conto del tratto toccato dalle modifiche del testo:
 * fuori da quel tratto il documento ha ancora gli stili applicati, perché
 * RichTextFX non cambia lo stile dei caratteri che non tocca. Dentro, il
 * testo inserito ha uno stile qualunque e va sempre ricolorato.
 */
final class StylePatch {
    private StylePatch() {}

    /** Un tratto {@code [start, end)} del testo nuovo; vuoto se {@code start >= end}. */
    record Range(int start, int end) {
        boolean isEmpty() {
            return start >= end;
        }
    }

    /**
     * Il tratto del testo nuovo da ricolorare.
     *
     * @param applied gli stili del testo di prima, o null se non ce ne sono
     * @param now gli stili del testo nuovo
     * @param dirtyFrom l'inizio del tratto toccato dalle modifiche, nel testo
     *     nuovo; -1 se il testo non è cambiato
     * @param dirtyTo la fine del tratto toccato, nel testo nuovo
     * @return il tratto da ricolorare, che contiene sempre quello toccato
     */
    static <S> Range changed(StyleSpans<S> applied, StyleSpans<S> now, int dirtyFrom, int dirtyTo) {
        int newLength = now.length();
        if (applied == null) {
            return new Range(0, newLength);
        }
        int oldLength = applied.length();
        boolean edited = dirtyFrom >= 0;
        if (!edited && oldLength != newLength) {
            return new Range(0, newLength);
        }
        int prefixLimit = edited ? Math.min(dirtyFrom, Math.min(oldLength, newLength))
                : Math.min(oldLength, newLength);
        int prefix = commonPrefix(applied, now, prefixLimit);
        int suffixLimit = edited ? Math.min(newLength - dirtyTo, oldLength - prefix) : newLength - prefix;
        suffixLimit = Math.max(0, Math.min(suffixLimit, newLength - prefix));
        int suffix = commonSuffix(applied, now, suffixLimit);
        int start = prefix;
        int end = newLength - suffix;
        if (edited) {
            start = Math.min(start, dirtyFrom);
            end = Math.max(end, Math.min(dirtyTo, newLength));
        }
        return new Range(start, Math.max(start, end));
    }

    /** Quanti caratteri dall'inizio hanno lo stesso stile, fino a {@code limit}. */
    private static <S> int commonPrefix(StyleSpans<S> a, StyleSpans<S> b, int limit) {
        int i = 0;
        int j = 0;
        int aEnd = 0;
        int bEnd = 0;
        int pos = 0;
        while (pos < limit && i < a.getSpanCount() && j < b.getSpanCount()) {
            if (aEnd <= pos) {
                aEnd = pos + a.getStyleSpan(i).getLength();
                if (aEnd == pos) {
                    i++;
                    continue;
                }
            }
            if (bEnd <= pos) {
                bEnd = pos + b.getStyleSpan(j).getLength();
                if (bEnd == pos) {
                    j++;
                    continue;
                }
            }
            if (!a.getStyleSpan(i).getStyle().equals(b.getStyleSpan(j).getStyle())) {
                return pos;
            }
            pos = Math.min(limit, Math.min(aEnd, bEnd));
            if (pos == aEnd) {
                i++;
            }
            if (pos == bEnd) {
                j++;
            }
        }
        return Math.min(pos, limit);
    }

    /** Quanti caratteri dalla fine hanno lo stesso stile, fino a {@code limit}. */
    private static <S> int commonSuffix(StyleSpans<S> a, StyleSpans<S> b, int limit) {
        int i = a.getSpanCount() - 1;
        int j = b.getSpanCount() - 1;
        int aEnd = 0;
        int bEnd = 0;
        int pos = 0;
        while (pos < limit && i >= 0 && j >= 0) {
            if (aEnd <= pos) {
                aEnd = pos + a.getStyleSpan(i).getLength();
                if (aEnd == pos) {
                    i--;
                    continue;
                }
            }
            if (bEnd <= pos) {
                bEnd = pos + b.getStyleSpan(j).getLength();
                if (bEnd == pos) {
                    j--;
                    continue;
                }
            }
            if (!a.getStyleSpan(i).getStyle().equals(b.getStyleSpan(j).getStyle())) {
                return pos;
            }
            pos = Math.min(limit, Math.min(aEnd, bEnd));
            if (pos == aEnd) {
                i--;
            }
            if (pos == bEnd) {
                j--;
            }
        }
        return Math.min(pos, limit);
    }

    /**
     * Il tratto toccato dopo una modifica: unisce quello di prima, spostato
     * dalla modifica, con il testo inserito.
     *
     * @param from inizio del tratto di prima, -1 se nessuno
     * @param to fine del tratto di prima
     * @param position dove comincia la modifica
     * @param removed caratteri tolti
     * @param inserted caratteri inseriti
     * @return {@code {inizio, fine}} del tratto nel testo dopo la modifica
     */
    static int[] dirtyAfter(int from, int to, int position, int removed, int inserted) {
        int editEnd = position + inserted;
        if (from < 0) {
            return new int[] {position, editEnd};
        }
        int mappedFrom = from <= position ? from : (from >= position + removed ? from - removed + inserted : position);
        int mappedTo = to <= position ? to : (to >= position + removed ? to - removed + inserted : editEnd);
        return new int[] {Math.min(mappedFrom, position), Math.max(mappedTo, editEnd)};
    }
}
