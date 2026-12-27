package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Le modifiche a più cursori, senza JavaFX: ogni cursore ha una selezione
 * (vuota se è solo un cursore) e la stessa operazione vale per tutti. Le
 * modifiche si fanno dalla fine all'inizio, così le posizioni restano giuste,
 * e i cursori nuovi si calcolano tenendo conto di quanto testo cambia prima.
 */
public final class MultiEdit {
    private MultiEdit() {}

    /**
     * Un cursore con la sua selezione.
     *
     * @param anchor dove comincia la selezione
     * @param caret dove sta il cursore
     */
    public record Range(int anchor, int caret) {
        /** @return l'inizio della selezione */
        public int start() {
            return Math.min(anchor, caret);
        }

        /** @return la fine della selezione */
        public int end() {
            return Math.max(anchor, caret);
        }

        /** @return vero se non c'è selezione */
        public boolean empty() {
            return anchor == caret;
        }
    }

    /**
     * Una sostituzione nel testo.
     *
     * @param start inizio
     * @param end fine (esclusa)
     * @param text il testo nuovo
     */
    public record Change(int start, int end, String text) {}

    /**
     * L'esito di un'operazione.
     *
     * @param changes le sostituzioni, dalla fine all'inizio
     * @param ranges i cursori dopo, nello stesso ordine di quelli dati
     */
    public record Result(List<Change> changes, List<Range> ranges) {}

    /** Che cosa si fa a ogni cursore. */
    public enum Op {
        /** Scrive un testo al posto della selezione. */
        TYPE,
        /** Cancella la selezione o il carattere prima. */
        BACKSPACE,
        /** Cancella la selezione o il carattere dopo. */
        DELETE
    }

    /**
     * Ciò che va a ogni cursore incollando {@code clip}: una riga a testa se sono tante quanti i cursori,
     * altrimenti tutto a ciascuno.
     */
    public static List<String> pasted(String clip, int cursors) {
        List<String> lines = List.of(clip.split("\r\n|\r|\n", -1));
        return lines.size() == cursors ? lines : List.of(clip);
    }

    /**
     * Applica un'operazione a tutti i cursori.
     *
     * @param text il testo prima
     * @param ranges i cursori; quelli sovrapposti si uniscono
     * @param op l'operazione
     * @param inserts il testo da scrivere per ogni cursore (uno per tutti, o uno a testa); ignorato
     *     per le cancellazioni
     * @return le sostituzioni e i cursori dopo
     */
    public static Result apply(String text, List<Range> ranges, Op op, List<String> inserts) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < ranges.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingInt(i -> ranges.get(i).start()));
        List<Change> changes = new ArrayList<>();
        Range[] after = new Range[ranges.size()];
        int delta = 0;
        int lastEnd = -1;
        for (int k = 0; k < order.size(); k++) {
            int i = order.get(k);
            Range r = ranges.get(i);
            // Nessun estremo cade dentro un carattere da due unità UTF-16 (un'emoji).
            int start = floor(text, r.start());
            int end = r.empty() ? start : ceil(text, r.end());
            String insert = "";
            if (op == Op.TYPE) {
                insert = inserts.isEmpty() ? "" : inserts.size() == ranges.size() ? inserts.get(k) : inserts.getFirst();
            } else if (r.empty()) {
                if (op == Op.BACKSPACE) {
                    start = previous(text, start);
                } else {
                    end = next(text, end);
                }
            }
            if (start < lastEnd) {
                // Si sovrappone al cursore prima: lo stesso punto, nessuna modifica in più.
                int pos = Math.max(0, lastEnd + delta);
                after[i] = new Range(pos, pos);
                continue;
            }
            changes.add(new Change(start, end, insert));
            int pos = start + delta + insert.length();
            after[i] = new Range(pos, pos);
            delta += insert.length() - (end - start);
            lastEnd = end;
        }
        List<Change> reversed = new ArrayList<>(changes);
        java.util.Collections.reverse(reversed);
        return new Result(reversed, List.of(after));
    }

    /** La posizione stessa, o quella prima se cade in mezzo a una coppia di surrogati. */
    static int floor(String text, int pos) {
        return splits(text, pos) ? pos - 1 : pos;
    }

    /** La posizione stessa, o quella dopo se cade in mezzo a una coppia di surrogati. */
    static int ceil(String text, int pos) {
        return splits(text, pos) ? pos + 1 : pos;
    }

    /** La posizione dopo il carattere (punto di codice) che comincia in {@code pos}. */
    static int next(String text, int pos) {
        return pos >= text.length() ? text.length() : pos + Character.charCount(text.codePointAt(pos));
    }

    /** La posizione prima del carattere (punto di codice) che finisce in {@code pos}. */
    static int previous(String text, int pos) {
        return pos <= 0 ? 0 : pos - Character.charCount(text.codePointBefore(pos));
    }

    private static boolean splits(String text, int pos) {
        return pos > 0 && pos < text.length() && Character.isHighSurrogate(text.charAt(pos - 1))
                && Character.isLowSurrogate(text.charAt(pos));
    }

    /**
     * La selezione rettangolare tra due punti, una per riga: da colonna a
     * colonna, accorciata alla fine delle righe corte.
     *
     * @param text il testo
     * @param fromLine la riga dove comincia il trascinamento, da 0
     * @param fromColumn la colonna dove comincia
     * @param toLine la riga dove si trova ora
     * @param toColumn la colonna dove si trova ora
     * @return una selezione per riga, dall'alto in basso; il cursore sta dalla parte di {@code toColumn}
     */
    public static List<Range> rectangle(String text, int fromLine, int fromColumn, int toLine, int toColumn) {
        List<Integer> starts = new ArrayList<>();
        starts.add(0);
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                starts.add(i + 1);
            }
        }
        int first = Math.max(0, Math.min(fromLine, toLine));
        int last = Math.min(starts.size() - 1, Math.max(fromLine, toLine));
        List<Range> out = new ArrayList<>();
        for (int line = first; line <= last; line++) {
            int lineStart = starts.get(line);
            int lineEnd = line + 1 < starts.size() ? starts.get(line + 1) - 1 : text.length();
            int width = lineEnd - lineStart;
            int a = floor(text, lineStart + Math.min(fromColumn, width));
            int c = floor(text, lineStart + Math.min(toColumn, width));
            out.add(new Range(a, c));
        }
        return out;
    }

    /**
     * La prossima occorrenza di un testo dopo una posizione, ricominciando
     * dall'inizio; salta quelle già selezionate.
     *
     * @param text il testo
     * @param needle ciò che si cerca
     * @param from da dove cercare
     * @param taken le selezioni che ci sono già
     * @return l'inizio dell'occorrenza, -1 se non ce ne sono altre
     */
    public static int nextOccurrence(String text, String needle, int from, List<Range> taken) {
        if (needle.isEmpty()) {
            return -1;
        }
        int at = text.indexOf(needle, from);
        int guard = 0;
        while (guard++ < 2) {
            while (at >= 0) {
                int found = at;
                if (taken.stream().noneMatch(r -> r.start() == found)) {
                    return found;
                }
                at = text.indexOf(needle, found + 1);
            }
            at = text.indexOf(needle);
        }
        return -1;
    }
}
