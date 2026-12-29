package deer.client.app.automation;

import deer.client.engine.DataChange;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.StatementKind;
import deer.client.sql.Token;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Che fine fanno le modifiche di uno script quando un'istruzione fallisce: si
 * segue istruzione per istruzione, perché l'auto-commit, un {@code COMMIT}
 * scritto nello script e il DDL di alcuni motori le salvano prima della fine.
 */
public final class ScriptChanges {
    /** Che cosa resta nel database dopo uno script fallito. */
    public enum State {
        /** Nessuna modifica era riuscita. */
        NONE,
        /** Le modifiche erano nella transazione annullata. */
        UNDONE,
        /** Alcune modifiche possono essere già salvate. */
        MAYBE_SAVED
    }

    private static final Set<String> BEGIN_OPTIONS = Set.of(";", "TRANSACTION", "TRAN", "WORK", "ISOLATION", "READ",
            "DEFERRED", "IMMEDIATE", "EXCLUSIVE", "CONCURRENT");
    private static final Pattern ASCII_UPPERCASE = Pattern.compile("[A-Z]");

    private final SqlFlavor flavor;
    private final boolean transactionalDdl;
    private boolean made;
    private boolean waiting;
    private boolean saved;

    ScriptChanges(SqlFlavor flavor, boolean transactionalDdl) {
        this.flavor = flavor;
        this.transactionalDdl = transactionalDdl;
    }

    /**
     * Un'istruzione è finita.
     *
     * @param ok vero se è riuscita
     * @param pending vero se la sessione ha ora modifiche in sospeso
     * @param partial vero se è fallita lasciando le righe scritte prima dell'errore
     */
    void after(String sql, boolean ok, boolean pending, boolean partial) {
        StatementKind kind = SqlClassifier.classify(sql, flavor);
        List<String> words = words(tokens(sql, flavor));
        if (kind == StatementKind.TRANSACTION) {
            if (ok && ends(words)) {
                saved |= waiting && !words.getFirst().equals("ROLLBACK");
                waiting = false;
            }
            return;
        }
        if (!kind.modifies() || !words.isEmpty() && (words.getFirst().equals("SET") || words.getFirst().equals("USE"))) {
            return;
        }
        // Una procedura può confermare da sola, e così il DDL dove non sta nelle transazioni: anche se poi fallisce.
        boolean confirms = kind == StatementKind.OTHER || DataChange.changesSchema(sql) && !transactionalDdl;
        if (ok || partial) {
            made = true;
            waiting = pending;
            saved |= confirms || !pending;
        } else {
            saved |= confirms && (waiting || kind == StatementKind.OTHER);
        }
    }

    State state() {
        return saved ? State.MAYBE_SAVED : made ? State.UNDONE : State.NONE;
    }

    /** Il comando che ha aperto la transazione, se resta aperta dopo queste istruzioni. */
    static Optional<String> openTransaction(List<String> statements, SqlFlavor flavor) {
        String begin = null;
        List<String> savepoints = new ArrayList<>();
        for (String sql : statements) {
            List<Token> tokens = tokens(sql, flavor);
            List<String> words = words(tokens);
            if (words.isEmpty()) {
                continue;
            }
            if (begins(words)) {
                begin = words.getFirst().equals("START") ? "START TRANSACTION" : "BEGIN";
            } else if (ends(words)) {
                begin = null;
                savepoints.clear();
            } else if (begin == null && flavor.savepointStartsTransaction()) {
                switch (words.getFirst()) {
                    case "SAVEPOINT" -> {
                        if (tokens.size() > 1) {
                            savepoints.add(savepointName(tokens.get(1)));
                        }
                    }
                    case "RELEASE" -> endSavepoints(tokens, words, 1, savepoints, true);
                    case "ROLLBACK" -> endSavepoints(tokens, words, words.indexOf("TO") + 1, savepoints, false);
                    default -> { }
                }
            }
        }
        return begin == null && !savepoints.isEmpty() ? Optional.of("SAVEPOINT") : Optional.ofNullable(begin);
    }

    /** RELEASE toglie anche il savepoint indicato, ROLLBACK TO toglie solo quelli aperti dopo. */
    private static void endSavepoints(List<Token> tokens, List<String> words, int nameAt, List<String> savepoints,
            boolean release) {
        if (nameAt < words.size() && words.get(nameAt).equals("SAVEPOINT")) {
            nameAt++;
        }
        if (nameAt < tokens.size()) {
            int matched = savepoints.lastIndexOf(savepointName(tokens.get(nameAt)));
            if (matched >= 0) {
                savepoints.subList(release ? matched : matched + 1, savepoints.size()).clear();
            }
        }
    }

    /** Le diverse virgolette danno lo stesso nome e solo le lettere ASCII ignorano le maiuscole. */
    private static String savepointName(Token token) {
        String name = token.text();
        char quote = name.charAt(0);
        if (name.length() >= 2 && "'\"`[".indexOf(quote) >= 0) {
            name = name.substring(1, name.length() - 1);
            if (quote != '[') {
                String delimiter = String.valueOf(quote);
                name = name.replace(delimiter + delimiter, delimiter);
            }
        }
        return ASCII_UPPERCASE.matcher(name).replaceAll(m -> m.group().toLowerCase(Locale.ROOT));
    }

    /** BEGIN e START TRANSACTION con le loro opzioni, non il {@code BEGIN} di un blocco procedurale. */
    private static boolean begins(List<String> words) {
        return words.getFirst().equals("START") && words.contains("TRANSACTION")
                || words.getFirst().equals("BEGIN") && (words.size() == 1 || BEGIN_OPTIONS.contains(words.get(1)));
    }

    /** COMMIT, END e ROLLBACK chiudono la transazione; ROLLBACK TO torna solo a un savepoint. */
    private static boolean ends(List<String> words) {
        return switch (words.getFirst()) {
            case "COMMIT", "END" -> true;
            case "ROLLBACK", "ABORT" -> !words.contains("TO");
            default -> false;
        };
    }

    private static List<Token> tokens(String sql, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant).toList();
    }

    private static List<String> words(List<Token> tokens) {
        return tokens.stream().map(t -> t.text().toUpperCase(Locale.ROOT)).toList();
    }
}
