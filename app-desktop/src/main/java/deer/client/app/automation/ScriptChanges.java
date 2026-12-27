package deer.client.app.automation;

import deer.client.engine.DataChange;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.StatementKind;
import deer.client.sql.Token;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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
     */
    void after(String sql, boolean ok, boolean pending) {
        StatementKind kind = SqlClassifier.classify(sql, flavor);
        List<String> words = words(sql, flavor);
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
        if (ok) {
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

    /** Vero se dopo queste istruzioni resta aperta una transazione cominciata con {@code BEGIN}. */
    static boolean leavesOpen(List<String> statements, SqlFlavor flavor) {
        boolean open = false;
        for (String sql : statements) {
            List<String> words = words(sql, flavor);
            if (words.isEmpty()) {
                continue;
            }
            if (begins(words)) {
                open = true;
            } else if (ends(words)) {
                open = false;
            }
        }
        return open;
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

    private static List<String> words(String sql, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(sql).stream().filter(Token::significant)
                .map(t -> t.text().toUpperCase(Locale.ROOT)).toList();
    }
}
