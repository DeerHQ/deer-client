package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

/**
 * Le query più costose del server, dalle statistiche che il motore tiene.
 *
 * @param sql la query, senza parametri, con le colonne in quest'ordine: testo
 *     della query, intero se il motore lo tiene, chiamate, tempo totale in millisecondi, tempo medio in
 *     millisecondi, righe e, se il motore lo dice, lo schema in cui è girata; ordinata per tempo totale decrescente
 * @param precheckSql una query che restituisce una riga con un testo non
 *     vuoto nella prima colonna se le statistiche non ci sono (il nome di ciò
 *     che manca, non una frase da mostrare); vuota se non serve
 * @param missingReason che cosa dire quando {@code precheckSql} trova che mancano
 * @param missingHelp come accendere le statistiche, se mancano
 * @param permissionHelp quale permesso serve per leggerle
 */
public record SlowQueries(String sql, String precheckSql, Explanation missingReason, Explanation missingHelp,
        Explanation permissionHelp) {
    /** Normalizza i testi mancanti. */
    public SlowQueries {
        precheckSql = precheckSql == null ? "" : precheckSql;
        missingReason = missingReason == null ? DbText.NONE.text() : missingReason;
        missingHelp = missingHelp == null ? DbText.NONE.text() : missingHelp;
        permissionHelp = permissionHelp == null ? DbText.NONE.text() : permissionHelp;
    }
}
