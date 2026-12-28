package deer.client.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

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
 */
public final class SqlScriptSplitter {
    private final SqlFlavor flavor;
    private final SqlLexer lexer;

    public SqlScriptSplitter(SqlFlavor flavor) {
        this.flavor = flavor;
        this.lexer = new SqlLexer(flavor);
    }

    public List<SqlStatement> split(String script) {
        List<SqlStatement> statements = new ArrayList<>();
        scan(script, 0, new Sink() {
            @Override
            public boolean begins(int start) {
                return true;
            }

            @Override
            public void statement(int start, int end) {
                add(statements, script, start, end);
            }
        });
        return statements;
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

        /** Una riga che chiude ciò che c'è prima: il {@code /} di Oracle o il {@code GO} di SQL Server. */
        default void separator() {}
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
     * Vero se un'istruzione è un lotto con le sue variabili, che il server esegue in un invio solo e
     * che può dare più risultati: solo nei dialetti con {@link SqlFlavor#batches()}.
     *
     * @param sql un'istruzione di {@link #split(String)}
     * @param flavor il dialetto
     * @return vero se dichiara variabili o cursori fuori dal corpo di una routine
     */
    public static boolean batch(String sql, SqlFlavor flavor) {
        return SqlBatches.declares(sql, flavor);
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
        int start = -1;
        int last = -1;
        boolean procedural = false;
        int depth = 0;
        List<String> head = new ArrayList<>(6);
        BlankLine blank = new BlankLine(flavor, lexer, script);
        while (t.next()) {
            TokenType type = t.type();
            if (type == TokenType.WHITESPACE) {
                if (start >= 0 && !procedural && blankLines(script, t.start(), t.end()) >= 1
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
            if (type == TokenType.SEMICOLON) {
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
            blank.token(type, t.start(), t.end());
            if (type == TokenType.KEYWORD || type == TokenType.IDENTIFIER) {
                int length = t.end() - t.start();
                if (head.size() >= 6 && (length < 3 || length > 5)) {
                    // Non è BEGIN, CASE o END, e l'inizio dell'istruzione è già letto: la parola non serve.
                    continue;
                }
                String word = script.substring(t.start(), t.end()).toUpperCase(Locale.ROOT);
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

    /** L'istruzione che contiene il cursore, o quella appena prima. */
    public Optional<SqlStatement> statementAt(String script, int caret) {
        SqlStatement previous = null;
        for (SqlStatement s : split(script)) {
            if (caret >= s.start() && caret <= s.end() + 1) {
                return Optional.of(s);
            }
            if (s.start() > caret) {
                break;
            }
            previous = s;
        }
        return Optional.ofNullable(previous);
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
        String joined = String.join(" ", head);
        if (joined.startsWith("DECLARE") || joined.startsWith("BEGIN") || joined.startsWith("DO")) {
            return true;
        }
        if (!joined.startsWith("CREATE")) {
            return false;
        }
        return joined.contains(" FUNCTION") || joined.contains(" PROCEDURE") || joined.contains(" PACKAGE")
                || joined.contains(" TRIGGER") || joined.contains(" TYPE BODY");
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
