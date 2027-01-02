package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

/**
 * Come si leggono i contatori delle query per confrontarli nel tempo.
 *
 * @param countersSql i contatori di adesso, con le colonne: identificativo della query nel server, testo,
 *     esecuzioni, tempo totale in millisecondi, righe, schema, piano (vuoto se il motore non lo dice); al massimo
 *     {@link #MAX_COUNTERS} righe
 * @param startSql una riga con un numero che cambia solo quando il server riparte (secondi)
 * @param serverHistorySql la storia che il server conserva, vuota se non ne ha: colonne secondi da 1970 (UTC),
 *     identificativo, testo, esecuzioni, millisecondi, righe, schema, piano; {@code {from}} e {@code {to}}
 *     diventano secondi da 1970
 * @param serverHistoryNotice quali permessi o licenze chiede la storia del server
 * @param serverHistoryLicensed la storia del server chiede una licenza aggiuntiva: la policy può vietarla
 */
public record QueryHistory(String countersSql, String startSql, String serverHistorySql,
        Explanation serverHistoryNotice, boolean serverHistoryLicensed) {
    /** Quante query legge una fotografia. */
    public static final int MAX_COUNTERS = 5000;

    /** Senza licenze aggiuntive. */
    public QueryHistory(String countersSql, String startSql, String serverHistorySql,
            Explanation serverHistoryNotice) {
        this(countersSql, startSql, serverHistorySql, serverHistoryNotice, false);
    }

    public QueryHistory {
        serverHistorySql = serverHistorySql == null ? "" : serverHistorySql;
        serverHistoryNotice = serverHistoryNotice == null ? DbText.NONE.text() : serverHistoryNotice;
    }

    /** La storia del server fra due istanti, in secondi da 1970. */
    public String serverHistory(long from, long to) {
        return serverHistorySql.replace("{from}", Long.toString(from)).replace("{to}", Long.toString(to));
    }
}
