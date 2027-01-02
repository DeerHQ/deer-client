package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Divide uno script in istruzioni. Il punto e virgola chiude un'istruzione,
 * tranne dentro un blocco procedurale ({@code BEGIN ... END}, i corpi di
 * {@code CREATE FUNCTION/PROCEDURE/PACKAGE/TRIGGER}), che nel dialetto Oracle
 * si chiude con una riga che contiene solo {@code /}. Fuori da
 * un blocco la chiude anche una riga vuota, ma solo se dopo comincia un'altra
 * istruzione ({@link BlankLine}): una riga vuota prima del {@code WHERE} non
 * la spezza.
 *
 * <p>Nel dialetto a lotti di SQL Server una riga con il solo {@code GO} divide sempre, e un
 * {@code DECLARE} resta insieme alle istruzioni fino all'ultima che usa le sue variabili
 * ({@link SqlBatches}): il server le dimentica alla fine di ogni invio.
 * In MySQL e MariaDB {@code DELIMITER} cambia il separatore a partire dalla riga dopo.
 */
public final class SqlScriptSplitter {
    private static final String DELIMITER = "DELIMITER";
    /** Istruzioni al massimo dopo le ripetizioni di {@code GO}. */
    private static final int MAX_REPEAT = 100_000;
    private static final Pattern DELIMITER_LINE = Pattern.compile(
            "(?i)\\h*" + DELIMITER + "\\h+('[^'\\r\\n]+'|\"[^\"\\r\\n]+\"|`[^`\\r\\n]+`|[^\\s'\"`]+)");

    private final SqlFlavor flavor;
    private final SqlLexer lexer;

    public SqlScriptSplitter(SqlFlavor flavor) {
        this.flavor = flavor;
        this.lexer = new SqlLexer(flavor);
    }

    public List<SqlStatement> split(String script) {
        return split(script, false);
    }

    /** Divide una selezione. Una sola istruzione senza direttive conserva il testo scelto dall'utente. */
    public List<SqlStatement> splitSelection(String script) {
        return split(script, true);
    }

    private List<SqlStatement> split(String script, boolean selection) {
        List<SqlStatement> statements = new ArrayList<>();
        var sink = new Sink() {
            private boolean containsDelimiter;

            @Override
            public boolean begins(int start) {
                return true;
            }

            @Override
            public void statement(int start, int end) {
                add(statements, script, start, end);
            }

            @Override
            public void delimiterDirective() {
                containsDelimiter = true;
            }
        };
        scan(script, 0, sink);
        if (selection && statements.size() <= 1 && !sink.containsDelimiter && !script.isBlank()
                && batchEnds(script).isEmpty()) {
            String body = script.strip();
            int start = script.length() - script.stripLeading().length();
            return List.of(new SqlStatement(body, start, start + body.length()));
        }
        return statements;
    }

    /** Un {@code GO}: dov'è e quante volte fa eseguire il lotto che chiude. */
    private record BatchEnd(int start, int times) {}

    private List<BatchEnd> batchEnds(String script) {
        List<BatchEnd> ends = new ArrayList<>();
        if (!flavor.batches()) {
            return ends;
        }
        SqlLexer.Cursor t = lexer.cursor(script, 0);
        while (t.next()) {
            if (t.type() != TokenType.SLASH_TERMINATOR || !script.regionMatches(true, t.start(), "GO", 0, 2)) {
                continue;
            }
            String count = script.substring(t.start() + 2, t.end()).strip();
            int times = 1;
            if (!count.isEmpty()) {
                times = count.length() > 6 ? MAX_REPEAT : Math.min(MAX_REPEAT, Integer.parseInt(count));
            }
            ends.add(new BatchEnd(t.start(), times));
        }
        return ends;
    }

    /**
     * Ripete i lotti chiusi da un {@code GO} con un numero: le istruzioni di ogni lotto compaiono tante
     * volte quante ne chiede, nessuna per {@code GO 0}.
     *
     * @param script il testo da cui vengono le posizioni delle istruzioni
     * @param statements le istruzioni da eseguire, in ordine
     * @return l'elenco da eseguire
     */
    public List<SqlStatement> repeated(String script, List<SqlStatement> statements) {
        List<BatchEnd> ends = batchEnds(script);
        if (ends.stream().allMatch(e -> e.times() == 1)) {
            return statements;
        }
        List<SqlStatement> out = new ArrayList<>();
        int i = 0;
        for (BatchEnd end : ends) {
            int from = i;
            while (i < statements.size() && statements.get(i).start() < end.start()) {
                i++;
            }
            for (int n = 0; n < end.times() && from < i; n++) {
                out.addAll(statements.subList(from, i));
                if (out.size() > MAX_REPEAT) {
                    throw new IllegalArgumentException("GO " + end.times());
                }
            }
        }
        out.addAll(statements.subList(i, statements.size()));
        return out;
    }

    /** Chi riceve le istruzioni mentre {@link #scan} le trova. */
    interface Sink {
        /**
         * Un'istruzione comincia: prima c'erano solo separatori, e lo stato è quello dell'inizio del testo.
         *
         * @param start la posizione del suo primo token
         * @return falso per fermare la lettura qui
         */
        boolean begins(int start);

        /**
         * Un'istruzione è finita.
         *
         * @param start la posizione del primo carattere
         * @param end la posizione dopo l'ultimo
         */
        void statement(int start, int end);

        /** Un separatore del client: {@code /}, {@code GO} o un delimitatore MySQL. */
        default void separator() {}

        /** Una direttiva {@code DELIMITER} rimane nel testo dell'editor. */
        default void delimiterDirective() {}
    }

    /**
     * Divide lo script da {@code from} in avanti, un token alla volta e senza
     * tenerli. È la sola lettura che c'è: la usano {@link #split(String)} da
     * zero e {@link ScriptModel} da un'istruzione in poi.
     *
     * @param script il testo intero
     * @param from zero, oppure l'inizio di un'istruzione
     * @param sink chi riceve le istruzioni
     */
    void scan(String script, int from, Sink sink) {
        if (flavor.batches()) {
            SqlBatches batches = new SqlBatches(lexer, script, sink);
            read(script, from, batches);
            batches.separator();
        } else {
            read(script, from, sink);
        }
    }

    /**
     * Vero se un'istruzione è un lotto, che il server esegue in un invio solo e che può dare più risultati:
     * solo nei dialetti con {@link SqlFlavor#batches()}.
     *
     * @param sql un'istruzione di {@link #split(String)}
     * @param flavor il dialetto
     * @return vero se dichiara variabili o cursori o contiene {@code RETURN}, fuori dal corpo di una routine
     */
    public static boolean batch(String sql, SqlFlavor flavor) {
        return SqlBatches.needsBatch(sql, flavor);
    }

    /**
     * Vero se un'istruzione è un {@link #batch lotto} che può dare più di un risultato, o fare altro
     * dopo il primo. Un lotto che dichiara e poi legge una volta sola è come una lettura qualunque.
     *
     * @param sql un'istruzione di {@link #split(String)}
     * @param flavor il dialetto
     * @return vero se i risultati vanno letti tutti, fino all'ultimo
     */
    public static boolean severalResults(String sql, SqlFlavor flavor) {
        return batch(sql, flavor) && (SqlClassifier.classify(sql, flavor) != StatementKind.QUERY
                || SqlBatches.reads(sql, flavor) != 1);
    }

    private void read(String script, int from, Sink sink) {
        SqlLexer.Cursor t = lexer.cursor(script, from);
        boolean mysql = flavor.equals(SqlFlavor.MYSQL);
        String delimiter = null;
        int start = -1;
        int last = -1;
        boolean procedural = false;
        int depth = 0;
        List<String> head = new ArrayList<>(6);
        BlankLine blank = new BlankLine(flavor, lexer, script);
        while (t.next(delimiter)) {
            TokenType type = t.type();
            if (type == TokenType.WHITESPACE) {
                if (delimiter == null && start >= 0 && !procedural && blankLines(script, t.start(), t.end()) >= 1
                        && blank.closes(t.end())) {
                    sink.statement(start, last);
                    start = -1;
                    head.clear();
                    depth = 0;
                } else if (start >= 0) {
                    blank.space(t.start(), t.end());
                }
                continue;
            }
            if (type == TokenType.COMMENT && start < 0) {
                continue;
            }
            if (mysql && start < 0 && (type == TokenType.KEYWORD || type == TokenType.IDENTIFIER
                    || type == TokenType.SLASH_TERMINATOR)) {
                String next = delimiterAt(script, t.start());
                if (next != null) {
                    sink.delimiterDirective();
                    delimiter = next.equals(";") ? null : next;
                    int newline = script.indexOf('\n', t.end());
                    t = lexer.cursor(script, newline < 0 ? script.length() : newline);
                    continue;
                }
            }
            if (type == TokenType.SLASH_TERMINATOR) {
                if (start >= 0) {
                    sink.statement(start, last);
                }
                sink.separator();
                start = -1;
                procedural = false;
                depth = 0;
                head.clear();
                continue;
            }
            if (type == TokenType.SEMICOLON && delimiter == null) {
                if (start >= 0 && (!procedural || (depth <= 0 && !flavor.slashTerminator()))) {
                    sink.statement(start, last);
                    start = -1;
                    procedural = false;
                    depth = 0;
                    head.clear();
                } else if (start >= 0) {
                    last = t.end();
                }
                continue;
            }
            if (start < 0) {
                if (!sink.begins(t.start())) {
                    return;
                }
                start = t.start();
                blank.reset();
            }
            last = t.end();
            if (delimiter != null) {
                continue;
            }
            String word = null;
            if (type == TokenType.KEYWORD || type == TokenType.IDENTIFIER) {
                int length = t.end() - t.start();
                // Dopo l'inizio dell'istruzione, per i blocchi servono solo BEGIN, CASE ed END.
                if (head.size() < 6 || length >= 3 && length <= 5) {
                    word = script.substring(t.start(), t.end()).toUpperCase(Locale.ROOT);
                }
            }
            blank.token(type, t.start(), t.end(), word);
            if (word != null) {
                if (word.equals("BEGIN") && beginsTransaction(script, t.end())) {
                    continue;
                }
                if (head.size() < 6) {
                    head.add(word);
                    procedural = procedural || startsProcedural(head);
                }
                if (word.equals("BEGIN") || (word.equals("CASE") && procedural)) {
                    depth++;
                    procedural = true;
                } else if (word.equals("END") && depth > 0) {
                    depth--;
                }
            }
        }
        if (start >= 0) {
            sink.statement(start, last);
        }
    }

    private static String delimiterAt(String script, int start) {
        if (!script.regionMatches(true, start, DELIMITER, 0, DELIMITER.length())
                || !SqlLexer.lineStartAt(script, start)) {
            return null;
        }
        Matcher line = DELIMITER_LINE.matcher(script).region(start, script.length());
        if (!line.lookingAt()) {
            return null;
        }
        String marker = line.group(1);
        return switch (marker.charAt(0)) {
            case '\'', '"', '`' -> marker.substring(1, marker.length() - 1);
            default -> marker;
        };
    }

    /** Cerca le possibili direttive nelle righe toccate, anche se sono dentro una stringa o un commento. */
    static boolean hasDelimiterLine(String text, int from, int to) {
        int start = text.lastIndexOf('\n', from - 1) + 1;
        Matcher line = DELIMITER_LINE.matcher(text);
        while (!line.region(start, text.length()).lookingAt()) {
            int newline = text.indexOf('\n', Math.max(start, from), to);
            if (newline < 0) {
                return false;
            }
            start = newline + 1;
        }
        return true;
    }

    /** Come {@link ScriptModel#statementAt(int)}, su un testo letto da capo. */
    public Optional<SqlStatement> statementAt(String script, int caret) {
        return ScriptModel.of(script, flavor).statementAt(caret);
    }

    /**
     * Vero se il {@code BEGIN} che finisce in {@code after} apre una transazione e non un
     * blocco: è seguito dal punto e virgola, dalla fine del testo o da una delle
     * parole che i dialetti usano dopo il BEGIN di una transazione.
     */
    private boolean beginsTransaction(String script, int after) {
        SqlLexer.Cursor next = lexer.cursor(script, after);
        while (next.next()) {
            TokenType type = next.type();
            if (type == TokenType.WHITESPACE || type == TokenType.COMMENT) {
                continue;
            }
            if (type == TokenType.SEMICOLON) {
                return true;
            }
            String word = script.substring(next.start(), next.end()).toUpperCase(Locale.ROOT);
            return word.equals("TRANSACTION") || word.equals("TRAN") || word.equals("WORK") || word.equals("DEFERRED")
                    || word.equals("IMMEDIATE") || word.equals("EXCLUSIVE") || word.equals("ISOLATION");
        }
        return true;
    }

    private static boolean startsProcedural(List<String> head) {
        // Solo per CREATE serve guardare più parole. Evita di ricomporre l'inizio a ogni parola di ogni query.
        String first = head.getFirst();
        if (first.startsWith("DECLARE") || first.startsWith("BEGIN") || first.startsWith("DO")) {
            return true;
        }
        if (!first.startsWith("CREATE")) {
            return false;
        }
        String joined = String.join(" ", head);
        return joined.contains(" FUNCTION") || joined.contains(" PROCEDURE") || joined.contains(" PACKAGE")
                || joined.contains(" TRIGGER") || joined.contains(" TYPE BODY")
                // Un sorgente Java di Oracle ha i suoi punti e virgola: finisce con la barra.
                || (joined + " ").contains(" JAVA ");
    }

    private static int blankLines(String script, int from, int to) {
        int newlines = 0;
        for (int i = from; i < to; i++) {
            if (script.charAt(i) == '\n') {
                newlines++;
            }
        }
        return newlines - 1;
    }

    /** L'istruzione tra due posizioni, o {@code null} se tra le due ci sono solo spazi. */
    static SqlStatement statement(String script, int start, int end) {
        String text = script.substring(start, end).strip();
        return text.isEmpty() ? null : new SqlStatement(text, start, end);
    }

    private static void add(List<SqlStatement> out, String script, int start, int end) {
        SqlStatement s = statement(script, start, end);
        if (s != null) {
            out.add(s);
        }
    }
}
