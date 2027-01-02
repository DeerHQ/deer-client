package deer.client.db.admin;

import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;

/**
 * Quello che un motore sa per stimare lo spazio di una tabella: le lunghezze medie, la forma delle pagine e,
 * dove c'è, la sua stima. Legge soltanto: non crea oggetti, neppure temporanei.
 */
public interface SizeSource {
    /** Da dove vengono le lunghezze. */
    enum Origin {
        STATISTICS,
        SAMPLE,
        /** Dai tipi dichiarati: la tabella non c'è ancora. */
        DECLARED
    }

    /**
     * @param average i byte medi di ogni colonna che si conoscono
     * @param rows le righe di oggi, negative se non si sanno
     * @param analyzed quando sono state raccolte le statistiche, {@code null} se non si sa
     */
    record Lengths(Map<String, Double> average, Origin origin, long rows, java.time.LocalDate analyzed) {
        public Lengths {
            average = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(average));
        }
    }

    /**
     * La forma della memoria del motore, per la formula.
     *
     * @param pageBytes la dimensione di una pagina o blocco
     * @param pageHeader i byte della pagina non usabili
     * @param rowOverhead i byte di servizio di una riga
     * @param entryOverhead i byte di servizio di una voce d'indice
     */
    record Layout(int pageBytes, int pageHeader, int rowOverhead, int entryOverhead) {}

    Lengths lengths(Connection connection, TableInfo table) throws SQLException;

    Layout layout();

    /**
     * I byte che il server prevede per un indice con queste colonne su una tabella che esiste, con le righe
     * delle sue statistiche. Può usare la tabella temporanea dei piani: chi mostra il numero lo dice.
     */
    default OptionalLong serverIndexBytes(Connection connection, TableInfo table, java.util.List<String> columns)
            throws SQLException {
        return OptionalLong.empty();
    }

    /** I byte della tabella secondo il server, per righe, lunghezza della riga e percentuale di riempimento. */
    default OptionalLong serverTableBytes(Connection connection, long rows, int rowBytes, int fillPercent)
            throws SQLException {
        return OptionalLong.empty();
    }
}
