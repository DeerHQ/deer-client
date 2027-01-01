package deer.client.engine;

import java.util.Objects;

/** Lo stato di un oggetto del database rispetto al file che lo descrive. */
public enum ObjectState {
    SAME,
    DB_CHANGED,
    FILE_CHANGED,
    BOTH_CHANGED,
    ONLY_DB,
    ONLY_FILE;

    /** Il testo come si confronta: righe con solo «a capo», senza spazi in fondo, un «a capo» finale. */
    public static String normalize(String text) {
        if (text == null) {
            return null;
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').replaceAll("(?m)[ \t]+$", "").strip() + "\n";
    }

    /**
     * @param baseDb il testo del database l'ultima volta in cui era allineato al file, o {@code null}
     * @param baseFile quello del file; il server può riscrivere il testo, e le due basi possono differire
     * @param db il testo nel database, o {@code null} se l'oggetto non c'è
     * @param file il testo del file, o {@code null} se non c'è
     */
    public static ObjectState of(String baseDb, String baseFile, String db, String file) {
        if (db == null) {
            return ONLY_FILE;
        }
        if (file == null) {
            return ONLY_DB;
        }
        String d = normalize(db);
        String f = normalize(file);
        if (d.equals(f)) {
            return SAME;
        }
        boolean dbChanged = !Objects.equals(normalize(baseDb), d);
        boolean fileChanged = !Objects.equals(normalize(baseFile), f);
        if (dbChanged && fileChanged) {
            return BOTH_CHANGED;
        }
        return dbChanged ? DB_CHANGED : fileChanged ? FILE_CHANGED : SAME;
    }
}
