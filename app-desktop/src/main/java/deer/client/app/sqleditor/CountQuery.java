package deer.client.app.sqleditor;

import deer.client.sql.SqlClassifier;
import deer.client.sql.StatementKind;
import java.util.Optional;

/** La query che conta le righe di un'altra: {@code SELECT COUNT(*) FROM (query) alias}. */
public final class CountQuery {
    private CountQuery() {}

    /**
     * Avvolge una query in un conteggio.
     *
     * @param sql la query, con o senza punto e virgola finale
     * @return il conteggio, vuoto se l'istruzione non è una query
     */
    public static Optional<String> wrap(String sql) {
        String s = sql == null ? "" : sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        if (s.isEmpty() || SqlClassifier.classify(s) != StatementKind.QUERY) {
            return Optional.empty();
        }
        // Il ritorno a capo prima della parentesi chiusa non fa finire la query in un commento «--».
        return Optional.of("SELECT COUNT(*) FROM (\n" + s + "\n) deer_count");
    }
}
