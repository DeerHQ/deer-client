package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementKind;
import java.util.Locale;

/**
 * Che tipo di modifica fa un'istruzione, per le protezioni dell'editor: la
 * rete di sicurezza degli ambienti protetti, la prova senza salvare e le
 * esecuzioni ripetute.
 */
public final class DataChange {
    private DataChange() {}

    /**
     * Vero se l'istruzione cambia righe: {@code INSERT}, {@code UPDATE},
     * {@code DELETE}, {@code MERGE} e simili, anche dentro un {@code WITH}.
     * Le istruzioni di schema ({@code DROP}, {@code TRUNCATE}, {@code CREATE})
     * non sono modifiche di dati.
     *
     * @param sql l'istruzione
     * @return vero se cambia dati
     */
    public static boolean changesData(String sql) {
        return changesData(sql, SqlFlavor.POSTGRESQL);
    }

    /** Come {@link #changesData(String)}, per un'istruzione scritta in quel dialetto. */
    public static boolean changesData(String sql, SqlFlavor flavor) {
        StatementKind kind = SqlClassifier.classify(sql, flavor);
        if (kind == StatementKind.DML) {
            return true;
        }
        if (kind == StatementKind.DESTRUCTIVE) {
            String verb = firstWord(sql);
            return verb.equals("UPDATE") || verb.equals("DELETE");
        }
        return false;
    }

    /**
     * Vero se l'istruzione cambia lo schema: {@code CREATE}, {@code ALTER},
     * {@code DROP}, {@code TRUNCATE} e simili.
     *
     * @param sql l'istruzione
     * @return vero per il DDL
     */
    public static boolean changesSchema(String sql) {
        return changesSchema(sql, SqlFlavor.POSTGRESQL);
    }

    /** Come {@link #changesSchema(String)}, per un'istruzione scritta in quel dialetto. */
    public static boolean changesSchema(String sql, SqlFlavor flavor) {
        StatementKind kind = SqlClassifier.classify(sql, flavor);
        return kind == StatementKind.DDL || (kind == StatementKind.DESTRUCTIVE && !changesData(sql, flavor));
    }

    /**
     * Vero se l'istruzione, su questa connessione, deve passare dalla rete di
     * sicurezza: ambiente protetto (UAT, PROD) e modifica di dati. Gira in una
     * transazione esplicita anche con l'auto-commit, e l'utente sceglie commit
     * o rollback dopo aver visto le righe toccate.
     *
     * @param profile la connessione
     * @param sql l'istruzione
     * @return vero se serve la rete di sicurezza
     */
    public static boolean needsSafetyNet(ConnectionProfile profile, String sql) {
        return needsSafetyNet(profile, sql, SqlFlavor.POSTGRESQL);
    }

    /** Come {@link #needsSafetyNet(ConnectionProfile, String)}, per un'istruzione scritta in quel dialetto. */
    public static boolean needsSafetyNet(ConnectionProfile profile, String sql, SqlFlavor flavor) {
        return profile != null && profile.environment().isProtected() && !profile.readOnly()
                && changesData(sql, flavor);
    }

    /**
     * La prima parola dell'istruzione, in maiuscolo, saltando spazi e commenti.
     *
     * @param sql l'istruzione
     * @return la parola, vuota se non c'è
     */
    public static String firstWord(String sql) {
        String s = sql == null ? "" : sql.strip();
        while (true) {
            if (s.startsWith("--")) {
                int nl = s.indexOf('\n');
                s = nl < 0 ? "" : s.substring(nl + 1).strip();
            } else if (s.startsWith("/*")) {
                int end = s.indexOf("*/");
                s = end < 0 ? "" : s.substring(end + 2).strip();
            } else {
                break;
            }
        }
        int i = 0;
        while (i < s.length() && Character.isLetter(s.charAt(i))) {
            i++;
        }
        return s.substring(0, i).toUpperCase(Locale.ROOT);
    }
}
