package deer.client.app.sqleditor;

import java.util.Locale;

/**
 * La modalità Vim dell'editor, senza JavaFX: riceve i tasti e cambia il
 * testo attraverso un {@link Buffer}. Modi normale, inserimento e visuale;
 * movimenti {@code h j k l w b e 0 $ gg G} con un numero davanti;
 * operatori {@code d c y} con un movimento, {@code dd yy cc}, {@code x D},
 * {@code p P}, {@code u} e Ctrl+R; {@code i a I A o O v}; ricerca con
 * {@code /}, {@code n N}; comandi {@code :w :q :wq :x}.
 */
public final class VimEngine {
    /** Il modo corrente. */
    public enum Mode {
        /** Comandi e movimenti. */
        NORMAL,
        /** I tasti scrivono. */
        INSERT,
        /** Selezione con i movimenti. */
        VISUAL
    }

    /** Il testo dell'editor visto dal motore. */
    public interface Buffer {
        /** @return il testo */
        String text();

        /** @return la posizione del cursore */
        int caret();

        /**
         * Seleziona da {@code anchor} a {@code caret}, con il cursore a {@code caret}.
         *
         * @param anchor l'inizio della selezione
         * @param caret il cursore
         */
        void select(int anchor, int caret);

        /**
         * Sostituisce un pezzo di testo.
         *
         * @param start inizio
         * @param end fine (esclusa)
         * @param text il testo nuovo
         */
        void replace(int start, int end, String text);

        /** Annulla l'ultima modifica. */
        void undo();

        /** Ripete la modifica annullata. */
        void redo();
    }

    /** Ciò che il motore chiede all'editor oltre al testo. */
    public interface Actions {
        /** Salva lo script ({@code :w}). */
        void save();

        /** Chiude la scheda ({@code :q}). */
        void close();

        /**
         * Apre la riga dei comandi.
         *
         * @param prompt {@code :} o {@code /}
         */
        void commandLine(char prompt);

        /**
         * Un messaggio per la barra, per esempio «modello non trovato».
         *
         * @param message il messaggio
         */
        void message(String message);
    }

    private static final int MAX_COUNT = 99_999;

    private final Actions actions;
    private Mode mode = Mode.NORMAL;
    private String pending = "";
    private int count;
    private int operatorCount;
    private int visualAnchor;
    private String register = "";
    private boolean registerLines;
    private String lastSearch;

    public VimEngine(Actions actions) {
        this.actions = actions;
    }

    /** @return il modo corrente */
    public Mode mode() {
        return mode;
    }

    /** @return i tasti di un comando non ancora finito, per la barra */
    public String pending() {
        String motionCount = count > 0 ? Integer.toString(count) : "";
        if (pending.isEmpty() || pending.equals("g")) {
            return motionCount + pending;
        }
        return (operatorCount > 0 ? Integer.toString(operatorCount) : "") + pending + motionCount;
    }

    /** @return il testo copiato o tagliato */
    public String register() {
        return register;
    }

    /**
     * Torna al modo normale, come Esc.
     *
     * @param b il testo
     */
    public void escape(Buffer b) {
        if (mode == Mode.INSERT) {
            int caret = b.caret();
            int at = Math.max(lineStart(b.text(), caret), MultiEdit.previous(b.text(), caret));
            b.select(at, at);
        } else if (mode == Mode.VISUAL) {
            b.select(b.caret(), b.caret());
        }
        mode = Mode.NORMAL;
        pending = "";
        count = 0;
        operatorCount = 0;
    }

    /**
     * Un tasto premuto. Nel modo inserimento solo Esc conta: gli altri
     * scrivono come sempre.
     *
     * @param key il carattere scritto, oppure {@code <Esc>}, {@code <CR>}, {@code <BS>} o {@code <C-r>}
     * @param b il testo
     * @return vero se il tasto è stato usato e non deve arrivare all'editor
     */
    public boolean key(String key, Buffer b) {
        if (key.equals("<Esc>")) {
            escape(b);
            return true;
        }
        if (mode == Mode.INSERT) {
            return false;
        }
        if (key.equals("<C-r>")) {
            b.redo();
            return true;
        }
        if (key.equals("<CR>")) {
            key = "j";
        } else if (key.equals("<BS>")) {
            key = "h";
        }
        if (key.length() != 1) {
            return true;
        }
        char c = key.charAt(0);
        if (Character.isDigit(c) && (c != '0' || count > 0) && !pending.endsWith("g")) {
            count = Math.min(count * 10 + (c - '0'), MAX_COUNT);
            return true;
        }
        if (mode == Mode.VISUAL) {
            visual(c, b);
        } else {
            normal(c, b);
        }
        return true;
    }

    /**
     * Esegue una riga della barra dei comandi.
     *
     * @param prompt {@code :} o {@code /}
     * @param line il testo scritto dopo il prompt
     * @param b il testo
     */
    public void command(char prompt, String line, Buffer b) {
        if (prompt == '/') {
            if (!line.isEmpty()) {
                lastSearch = line;
            }
            search(b, true);
            return;
        }
        switch (line.strip()) {
            case "w" -> actions.save();
            case "q", "q!" -> actions.close();
            case "wq", "x" -> {
                actions.save();
                actions.close();
            }
            default -> {
                String s = line.strip();
                if (s.matches("\\d+")) {
                    int target = lineOffset(b.text(), lineNumber(s) - 1);
                    b.select(target, target);
                } else {
                    actions.message("E492: " + s);
                }
            }
        }
    }

    /** Il numero di riga di «:N»; oltre il massimo di un {@code int} è comunque oltre l'ultima riga. */
    private static int lineNumber(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    private int takeCount() {
        int n = Math.max(1, count);
        count = 0;
        return n;
    }

    private void normal(char c, Buffer b) {
        String text = b.text();
        int caret = MultiEdit.floor(text, Math.min(b.caret(), text.length()));
        if (!pending.isEmpty()) {
            String op = pending;
            pending = "";
            if (op.equals("g")) {
                if (c == 'g') {
                    int n = count;
                    count = 0;
                    int target = n > 0 ? lineOffset(text, n - 1) : 0;
                    b.select(target, target);
                }
                return;
            }
            if (op.endsWith("g")) {
                // dg, yg, cg: con gg l'operatore va fino all'inizio.
                count = 0;
                operatorCount = 0;
                if (c == 'g') {
                    linewise(op.charAt(0), b, 0, lineEnd(text, caret));
                }
                return;
            }
            if (c == 'g') {
                pending = op + "g";
                return;
            }
            operator(op.charAt(0), c, b);
            return;
        }
        switch (c) {
            case 'h', 'l', 'w', 'b', 'e', '0', '$', 'G' -> {
                int target = c == 'G' && count > 0 ? lineOffset(text, takeCount() - 1) : motion(c, text, caret, takeCount());
                if (c == 'l' || c == '$') {
                    target = Math.min(target, Math.max(lineStart(text, target),
                            MultiEdit.previous(text, lineEnd(text, target))));
                }
                b.select(target, target);
            }
            case 'j', 'k' -> {
                int target = vertical(text, caret, c == 'j' ? takeCount() : -takeCount());
                b.select(target, target);
            }
            case 'g' -> pending = "g";
            case 'd', 'c', 'y' -> {
                pending = String.valueOf(c);
                operatorCount = count;
                count = 0;
            }
            case 'x' -> {
                int n = takeCount();
                int end = caret;
                for (int i = 0; i < n && end < lineEnd(text, caret); i++) {
                    end = MultiEdit.next(text, end);
                }
                if (end > caret) {
                    yank(text.substring(caret, end), false);
                    b.replace(caret, end, "");
                    fixCaret(b);
                }
            }
            case 'D' -> {
                count = 0;
                int end = lineEnd(text, caret);
                yank(text.substring(caret, end), false);
                b.replace(caret, end, "");
                fixCaret(b);
            }
            case 'p', 'P' -> paste(b, c == 'p', takeCount());
            case 'u' -> {
                for (int i = takeCount(); i > 0; i--) {
                    b.undo();
                }
            }
            case 'i' -> insert(b, caret);
            case 'a' -> insert(b, caret < lineEnd(text, caret) ? MultiEdit.next(text, caret) : caret);
            case 'I' -> insert(b, firstNonBlank(text, caret));
            case 'A' -> insert(b, lineEnd(text, caret));
            case 'o' -> {
                int end = lineEnd(text, caret);
                b.replace(end, end, "\n");
                insert(b, end + 1);
            }
            case 'O' -> {
                int start = lineStart(text, caret);
                b.replace(start, start, "\n");
                insert(b, start);
            }
            case 'v' -> {
                count = 0;
                mode = Mode.VISUAL;
                visualAnchor = caret;
                b.select(caret, MultiEdit.next(text, caret));
            }
            case 'n', 'N' -> {
                count = 0;
                search(b, c == 'n');
            }
            case '/', ':' -> {
                count = 0;
                actions.commandLine(c);
            }
            default -> count = 0;
        }
    }

    private void insert(Buffer b, int at) {
        count = 0;
        b.select(at, at);
        mode = Mode.INSERT;
    }

    /** Il cursore del modo normale sta su un carattere, non dopo la fine della riga. */
    private static void fixCaret(Buffer b) {
        String text = b.text();
        int caret = Math.min(b.caret(), text.length());
        int start = lineStart(text, caret);
        int end = lineEnd(text, caret);
        if (caret >= end && end > start) {
            int last = MultiEdit.previous(text, end);
            b.select(last, last);
        }
    }

    private void operator(char op, char motion, Buffer b) {
        String text = b.text();
        int caret = MultiEdit.floor(text, Math.min(b.caret(), text.length()));
        int n = (int) Math.min(MAX_COUNT, (long) Math.max(1, operatorCount) * takeCount());
        operatorCount = 0;
        if (motion == op) {
            // dd, yy, cc: righe intere.
            int start = lineStart(text, caret);
            int last = caret;
            for (int i = 1; i < n; i++) {
                int next = lineEnd(text, last) + 1;
                if (next > text.length()) {
                    break;
                }
                last = next;
            }
            linewise(op, b, start, lineEnd(text, last));
            return;
        }
        if (motion == 'j' || motion == 'k' || motion == 'G') {
            int target = motion == 'G' ? text.length() : vertical(text, caret, motion == 'j' ? n : -n);
            int from = Math.min(caret, target);
            int to = Math.max(caret, target);
            linewise(op, b, lineStart(text, from), lineEnd(text, to));
            return;
        }
        if ("hlwbe0$".indexOf(motion) < 0) {
            return;
        }
        char m = op == 'c' && motion == 'w' ? 'e' : motion;
        int target = motion(m, text, caret, n);
        int start = Math.min(caret, target);
        int end = Math.max(caret, target);
        if (m == 'e') {
            end = MultiEdit.next(text, end);
        }
        if (m == 'w' && end > lineEnd(text, caret) && caret < lineEnd(text, caret)) {
            // dw sull'ultima parola della riga non si porta via il ritorno a capo.
            end = lineEnd(text, caret);
        }
        String piece = text.substring(start, end);
        yank(piece, false);
        if (op == 'y') {
            b.select(start, start);
            return;
        }
        b.replace(start, end, "");
        if (op == 'c') {
            insert(b, start);
        } else {
            b.select(start, start);
            fixCaret(b);
        }
    }

    /** Un operatore su righe intere, da {@code start} alla fine di riga {@code end}. */
    private void linewise(char op, Buffer b, int start, int end) {
        String text = b.text();
        String lines = text.substring(start, end);
        yank(lines + "\n", true);
        if (op == 'y') {
            b.select(start, start);
            return;
        }
        if (op == 'c') {
            b.replace(start, end, "");
            insert(b, start);
            return;
        }
        int removeStart = start;
        int removeEnd = end < text.length() ? end + 1 : end;
        if (removeEnd == end && start > 0) {
            removeStart = start - 1; // l'ultima riga: si toglie il ritorno a capo prima
        }
        b.replace(removeStart, removeEnd, "");
        String after = b.text();
        int at = Math.min(removeStart == start ? start : lineStart(after, Math.max(0, removeStart)), after.length());
        at = firstNonBlank(after, at);
        b.select(at, at);
    }

    private void yank(String text, boolean lines) {
        register = text;
        registerLines = lines;
    }

    private void paste(Buffer b, boolean after, int times) {
        if (register.isEmpty()) {
            return;
        }
        String text = b.text();
        int caret = MultiEdit.floor(text, Math.min(b.caret(), text.length()));
        String piece = register.repeat(times);
        if (registerLines) {
            int at;
            String insert = piece;
            if (after) {
                int end = lineEnd(text, caret);
                if (end >= text.length()) {
                    at = text.length();
                    insert = "\n" + piece.substring(0, piece.length() - 1);
                } else {
                    at = end + 1;
                }
            } else {
                at = lineStart(text, caret);
            }
            b.replace(at, at, insert);
            int lineAt = insert.startsWith("\n") ? at + 1 : at;
            b.select(firstNonBlank(b.text(), lineAt), firstNonBlank(b.text(), lineAt));
        } else {
            int at = after && caret < lineEnd(text, caret) ? MultiEdit.next(text, caret) : caret;
            b.replace(at, at, piece);
            int last = at + MultiEdit.previous(piece, piece.length());
            b.select(Math.max(at, last), Math.max(at, last));
        }
    }

    private void visual(char c, Buffer b) {
        String text = b.text();
        int caret = b.caret();
        if (pending.equals("g")) {
            pending = "";
            if (c == 'g') {
                count = 0;
                selectVisual(b, 0);
            }
            return;
        }
        // Nel modo visuale il cursore sta dopo l'ultimo carattere selezionato quando si va avanti.
        int head = caret > visualAnchor ? MultiEdit.previous(text, caret) : caret;
        switch (c) {
            case 'h', 'l', 'w', 'b', 'e', '0', '$', 'G', 'j', 'k' -> {
                int n = takeCount();
                int target = c == 'j' || c == 'k' ? vertical(text, head, c == 'j' ? n : -n) : motion(c, text, head, n);
                selectVisual(b, target);
            }
            case 'g' -> pending = "g";
            case 'd', 'x', 'y', 'c' -> {
                count = 0;
                int start = Math.min(visualAnchor, head);
                int end = MultiEdit.next(text, Math.max(visualAnchor, head));
                yank(text.substring(start, end), false);
                mode = Mode.NORMAL;
                if (c == 'y') {
                    b.select(start, start);
                    return;
                }
                b.replace(start, end, "");
                if (c == 'c') {
                    insert(b, start);
                } else {
                    b.select(start, start);
                    fixCaret(b);
                }
            }
            case 'v' -> {
                mode = Mode.NORMAL;
                b.select(head, head);
            }
            default -> count = 0;
        }
    }

    private void selectVisual(Buffer b, int target) {
        String text = b.text();
        if (target >= visualAnchor) {
            b.select(visualAnchor, MultiEdit.next(text, target));
        } else {
            b.select(MultiEdit.next(text, visualAnchor), target);
        }
    }

    private void search(Buffer b, boolean forward) {
        if (lastSearch == null || lastSearch.isEmpty()) {
            return;
        }
        String text = b.text();
        int caret = b.caret();
        String hay = text.toLowerCase(Locale.ROOT);
        String needle = lastSearch.toLowerCase(Locale.ROOT);
        boolean smart = !lastSearch.equals(needle);
        if (smart) {
            hay = text;
            needle = lastSearch;
        }
        int at = forward ? hay.indexOf(needle, caret + 1) : hay.lastIndexOf(needle, caret - 1);
        if (at < 0) {
            at = forward ? hay.indexOf(needle) : hay.lastIndexOf(needle);
        }
        if (at < 0) {
            actions.message("E486: " + lastSearch);
            return;
        }
        b.select(at, at);
    }

    // --- Movimenti -----------------------------------------------------------------------------

    /** Dove porta un movimento orizzontale o di parola, ripetuto {@code n} volte. */
    static int motion(char c, String text, int caret, int n) {
        int pos = caret;
        for (int i = 0; i < n; i++) {
            pos = switch (c) {
                case 'h' -> Math.max(lineStart(text, pos), MultiEdit.previous(text, pos));
                case 'l' -> Math.min(lineEnd(text, pos), MultiEdit.next(text, pos));
                case 'w' -> wordForward(text, pos);
                case 'b' -> wordBackward(text, pos);
                case 'e' -> wordEnd(text, pos);
                case '0' -> lineStart(text, pos);
                case '$' -> lineEnd(text, pos);
                case 'G' -> lineStart(text, text.length());
                default -> pos;
            };
        }
        return pos;
    }

    private static int vertical(String text, int caret, int lines) {
        // La colonna si conta in caratteri, non in unità UTF-16.
        int column = text.codePointCount(lineStart(text, caret), caret);
        int pos = lineStart(text, caret);
        for (int i = 0; i < Math.abs(lines); i++) {
            if (lines > 0) {
                int end = lineEnd(text, pos);
                if (end >= text.length()) {
                    break;
                }
                pos = end + 1;
            } else {
                if (pos == 0) {
                    break;
                }
                pos = lineStart(text, pos - 1);
            }
        }
        int end = lineEnd(text, pos);
        int target = pos;
        for (int i = 0; i < column && MultiEdit.next(text, target) < end; i++) {
            target = MultiEdit.next(text, target);
        }
        return target;
    }

    private static int kind(int c) {
        if (Character.isWhitespace(c)) {
            return 0;
        }
        return Character.isLetterOrDigit(c) || c == '_' ? 1 : 2;
    }

    static int wordForward(String text, int pos) {
        int n = text.length();
        if (pos >= n) {
            return n;
        }
        int k = kind(text.codePointAt(pos));
        int i = pos;
        if (k != 0) {
            while (i < n && kind(text.codePointAt(i)) == k) {
                i = MultiEdit.next(text, i);
            }
        }
        while (i < n && kind(text.codePointAt(i)) == 0) {
            i = MultiEdit.next(text, i);
        }
        return i;
    }

    static int wordBackward(String text, int pos) {
        int i = MultiEdit.previous(text, pos);
        while (i > 0 && kind(text.codePointAt(i)) == 0) {
            i = MultiEdit.previous(text, i);
        }
        if (i <= 0) {
            return 0;
        }
        int k = kind(text.codePointAt(i));
        while (i > 0 && kind(text.codePointBefore(i)) == k) {
            i = MultiEdit.previous(text, i);
        }
        return i;
    }

    static int wordEnd(String text, int pos) {
        int n = text.length();
        int i = MultiEdit.next(text, pos);
        while (i < n && kind(text.codePointAt(i)) == 0) {
            i = MultiEdit.next(text, i);
        }
        if (i >= n) {
            return MultiEdit.previous(text, n);
        }
        int k = kind(text.codePointAt(i));
        while (MultiEdit.next(text, i) < n && kind(text.codePointAt(MultiEdit.next(text, i))) == k) {
            i = MultiEdit.next(text, i);
        }
        return i;
    }

    static int lineStart(String text, int pos) {
        int p = Math.min(pos, text.length());
        return text.lastIndexOf('\n', p - 1) + 1;
    }

    static int lineEnd(String text, int pos) {
        int nl = text.indexOf('\n', Math.min(pos, text.length()));
        return nl < 0 ? text.length() : nl;
    }

    private static int firstNonBlank(String text, int pos) {
        int i = lineStart(text, pos);
        int end = lineEnd(text, pos);
        while (i < end && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static int lineOffset(String text, int line) {
        int pos = 0;
        for (int i = 0; i < line; i++) {
            int nl = text.indexOf('\n', pos);
            if (nl < 0) {
                return lineStart(text, text.length());
            }
            pos = nl + 1;
        }
        return pos;
    }
}
