package deer.client.engine;

import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.StatementKind;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Le query d'avvio di un'apertura, viste da chi può fermarla: quale
 * istruzione gira, se ne è partita una che può scrivere e se la conferma è
 * cominciata. Il thread che apre scrive, quello che aspetta ferma; dopo
 * {@link #abort} non parte nessun'altra istruzione e non si conferma niente.
 */
final class StartupRun {
    private static final Logger LOG = LoggerFactory.getLogger(StartupRun.class);
    /** Quanto aspettare che il server fermi l'istruzione, prima di chiudere il percorso di rete. */
    static final Duration CANCEL_LIMIT = Duration.ofSeconds(5);
    /** Quanto aspettare ancora, dopo aver interrotto il thread che apre. */
    private static final Duration INTERRUPT_LIMIT = Duration.ofMillis(500);
    private static final long RETRY_MILLIS = 250;
    private static final SqlLexer LEXER = new SqlLexer(SqlFlavor.POSTGRESQL);
    private static final Set<String> ROW_CHANGES = Set.of("INSERT", "UPDATE", "DELETE", "MERGE");
    private static final Set<String> NO_DATA = Set.of("SHOW", "RESET", "DESCRIBE", "DESC");
    /** In SQL Server un'altra istruzione può seguire SET, USE o SELECT anche senza punto e virgola. */
    private static final Set<String> MAY_FOLLOW = Set.of("INSERT", "UPDATE", "DELETE", "MERGE", "REPLACE", "INTO",
            "EXEC", "EXECUTE", "CALL", "TRUNCATE", "CREATE", "ALTER", "DROP", "BEGIN", "COMMIT", "ROLLBACK");
    /** Le impostazioni che accendono o spengono il commit automatico fuori da JDBC. */
    private static final Set<String> COMMIT_MODES = Set.of("AUTOCOMMIT", "IMPLICIT_TRANSACTIONS");
    private static final Set<String> SERVER_SETTINGS = Set.of("GLOBAL", "PERSIST", "PERSIST_ONLY", "PASSWORD");

    /** Un'istruzione che ne esegue altre: può confermarne una e fallire dopo. */
    private static final Set<String> PROGRAMS = Set.of("CALL", "EXEC", "EXECUTE", "BEGIN", "DECLARE", "DO");

    private Statement running;
    private boolean aborted;
    private boolean wrote;
    /** Vero se resta scritto qualcosa anche quando l'istruzione in corso fallisce, fuori da una transazione. */
    private boolean wroteBefore;
    private boolean atomic;
    private boolean committing;

    /** @param rollbackUndoesAll vero se senza conferma nessuna istruzione lascia modifiche */
    synchronized void atomic(boolean rollbackUndoesAll) {
        atomic = rollbackUndoesAll;
    }

    /** La transazione è stata annullata e le sue istruzioni si ripetono, ognuna confermata da sé. */
    synchronized void restartWithoutTransaction() {
        wrote = false;
        wroteBefore = false;
        atomic = false;
    }

    /** Segna l'istruzione che sta per partire. */
    synchronized void begin(Statement statement, String sql) throws SQLException {
        check();
        running = statement;
        wroteBefore = wrote || mayFailHalfway(sql);
        wrote |= mayWrite(sql);
    }

    synchronized void end() {
        running = null;
    }

    /** L'ultimo passo prima di confermare: da qui l'esito non si sa finché il server non risponde. */
    synchronized void commit() throws SQLException {
        check();
        committing = true;
    }

    private void check() throws SQLException {
        if (aborted) {
            throw new SQLException("apertura abbandonata: l'avvio non prosegue");
        }
    }

    /** Vero se le modifiche possono essere arrivate al database anche se l'apertura non riesce. */
    synchronized boolean uncertain() {
        return wrote && (!atomic || committing);
    }

    /**
     * Come {@link #uncertain}, per un'apertura fallita da sé. Un errore del
     * server dice che l'istruzione fallita non ha scritto, non che le query
     * prima di lei, già confermate, siano tornate indietro.
     */
    synchronized boolean uncertainAfter(Throwable error) {
        return uncertain() && (!atomic && wroteBefore || ConnectionHealth.isConnectionError(error));
    }

    private synchronized Statement running() {
        return running;
    }

    /** Non parte e non si conferma più niente; non aspetta l'istruzione in corso. */
    synchronized void stop() {
        aborted = true;
    }

    /**
     * Ferma l'avvio: chiede al server di annullare l'istruzione in corso, da un
     * altro thread, e aspetta che il thread che apre ne esca, al massimo per
     * {@link #CANCEL_LIMIT}. Il percorso di rete deve essere ancora aperto:
     * alcuni driver annullano con una seconda connessione. Un'interruzione non
     * accorcia l'attesa: alla chiusura dell'app l'istruzione resterebbe sul server.
     * Allo scadere interrompe il thread che apre e ne aspetta l'uscita per poco:
     * in H2 un'istruzione ferma su un lock sente solo l'interruzione, e se il lock
     * si libera prima che ne esca scrive lo stesso.
     */
    void abort(Thread worker) {
        synchronized (this) {
            aborted = true;
            if (running == null) {
                return;
            }
        }
        long end = System.nanoTime() + CANCEL_LIMIT.toNanos();
        boolean interrupted = Thread.interrupted();
        Thread canceller = null;
        boolean forced = false;
        while (worker.isAlive()) {
            if (System.nanoTime() >= end) {
                if (forced) {
                    break;
                }
                forced = true;
                worker.interrupt();
                end = System.nanoTime() + INTERRUPT_LIMIT.toNanos();
            }
            Statement statement = running();
            // Ripetuto: un annullamento arrivato prima che il server cominci l'istruzione non fa niente.
            if (statement != null && (canceller == null || !canceller.isAlive())) {
                canceller = Thread.ofVirtual().name("annulla-avvio").start(() -> cancel(statement));
            }
            try {
                worker.join(RETRY_MILLIS);
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void cancel(Statement statement) {
        try {
            statement.cancel();
        } catch (SQLException | RuntimeException e) {
            // Senza il testo del driver: può ripetere l'istruzione, con la sua password.
            LOG.warn("Annullamento della query d'avvio non riuscito ({})", e.getClass().getSimpleName());
        }
    }

    /**
     * Vero se l'istruzione è una sola modifica di righe, che si può sempre
     * eseguire in una transazione. Tutto il resto resta com'è scritto: diversi
     * comandi non ci possono stare (VACUUM, CREATE DATABASE) o cambiano effetto
     * (PRAGMA, SET).
     */
    static boolean rowChange(String sql) {
        List<Token> tokens = tokens(sql);
        if (tokens.isEmpty() || !ROW_CHANGES.contains(word(tokens, 0))) {
            return false;
        }
        if (severalStatements(tokens)) {
            return false;
        }
        StatementKind kind = SqlClassifier.classify(sql);
        return kind == StatementKind.DML || kind == StatementKind.DESTRUCTIVE;
    }

    private static boolean severalStatements(List<Token> tokens) {
        return tokens.stream().limit(Math.max(0, tokens.size() - 1)).anyMatch(t -> t.type() == TokenType.SEMICOLON);
    }

    /** Vero se la riga può scrivere e poi fallire: più istruzioni insieme, o una procedura. */
    static boolean mayFailHalfway(String sql) {
        List<Token> tokens = tokens(sql);
        if (tokens.isEmpty() || !mayWrite(sql)) {
            return false;
        }
        String first = word(tokens, 0);
        return severalStatements(tokens) || PROGRAMS.contains(first)
                || (first.equals("SET") || first.equals("USE")) && containsWord(tokens, MAY_FOLLOW);
    }

    /**
     * Da quale query d'avvio aprire la transazione: la prima che cambia righe.
     * Prima di lei possono stare solo istruzioni che non scrivono, come SET, che
     * restano fuori; dopo, solo altre modifiche di righe e letture, perché in
     * alcuni motori un SET conferma ciò che lo precede.
     *
     * @return la posizione, o -1 se l'elenco va eseguito com'è scritto
     */
    static int transactionFrom(List<String> queries) {
        int from = -1;
        for (int i = 0; i < queries.size(); i++) {
            String sql = queries.get(i);
            if (rowChange(sql)) {
                from = from < 0 ? i : from;
            } else if (mayWrite(sql) || changesCommitMode(sql)
                    || from >= 0 && !word(tokens(sql), 0).equals("SELECT")) {
                return -1;
            }
        }
        return from;
    }

    private static boolean changesCommitMode(String sql) {
        List<Token> tokens = tokens(sql);
        return tokens.isEmpty() || containsWord(tokens, COMMIT_MODES);
    }

    /**
     * Falso solo se nessuna istruzione della riga può lasciare dati cambiati:
     * nel dubbio vero.
     */
    static boolean mayWrite(String sql) {
        List<Token> piece = new ArrayList<>();
        for (Token t : tokens(sql)) {
            if (t.type() == TokenType.STRING && unsure(t.text())) {
                return true;
            }
            if (t.type() != TokenType.SEMICOLON) {
                piece.add(t);
            } else if (pieceMayWrite(sql, piece)) {
                return true;
            } else {
                piece.clear();
            }
        }
        return pieceMayWrite(sql, piece);
    }

    /** Un testo non chiuso, o con un apice dopo una barra inversa: può nascondere l'istruzione che segue. */
    private static boolean unsure(String text) {
        return text.contains("\\'") || !text.endsWith("'") && !text.endsWith("$");
    }

    private static boolean pieceMayWrite(String sql, List<Token> tokens) {
        if (tokens.isEmpty()) {
            return false;
        }
        String first = word(tokens, 0);
        String second = tokens.size() > 1 ? word(tokens, 1) : "";
        return switch (first) {
            case "SET" -> SERVER_SETTINGS.contains(second) || containsWord(tokens, MAY_FOLLOW);
            case "USE" -> containsWord(tokens, MAY_FOLLOW);
            // Una funzione può scrivere: senza parentesi non se ne chiama nessuna.
            case "SELECT" -> containsWord(tokens, MAY_FOLLOW)
                    || tokens.stream().anyMatch(t -> t.text().equals("("));
            case "ALTER" -> !second.equals("SESSION");
            case "PRAGMA" -> SqlClassifier.classify(sql.substring(tokens.getFirst().start(),
                    tokens.getLast().end())) != StatementKind.QUERY;
            default -> !NO_DATA.contains(first);
        };
    }

    /** Vero se una parola non tra virgolette è fra {@code words}. */
    private static boolean containsWord(List<Token> tokens, Set<String> words) {
        return tokens.stream().anyMatch(t -> (t.type() == TokenType.KEYWORD || t.type() == TokenType.IDENTIFIER)
                && words.contains(t.text().toUpperCase(Locale.ROOT)));
    }

    private static List<Token> tokens(String sql) {
        return LEXER.tokenize(sql).stream().filter(Token::significant).toList();
    }

    private static String word(List<Token> tokens, int i) {
        return tokens.get(i).text().toUpperCase(Locale.ROOT);
    }
}
