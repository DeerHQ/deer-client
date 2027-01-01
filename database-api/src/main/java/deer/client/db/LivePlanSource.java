package deer.client.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * Il piano di una query in esecuzione con i conteggi veri di ogni operazione,
 * letti da una connessione diversa da quella che la esegue. Lo danno i motori
 * che pubblicano l'avanzamento delle operazioni: la lettura non ferma né
 * modifica la query osservata.
 */
public interface LivePlanSource {
    /** A che punto è un'operazione. */
    enum State {
        /** Non ancora cominciata. */
        PENDING,
        /** In corso. */
        RUNNING,
        /** Finita. */
        DONE,
        /** Il server non la misura. */
        UNMEASURED
    }

    /**
     * Un'operazione del piano in esecuzione.
     *
     * @param id identificatore nel piano
     * @param parent il padre, {@code -1} per la radice
     * @param operation il nome dell'operazione, con l'oggetto letto
     * @param estimateRows le righe stimate, negative se non si sanno
     * @param rows le righe prodotte finora
     * @param elapsedMillis il tempo trascorso
     * @param state a che punto è
     */
    record Step(int id, int parent, String operation, double estimateRows, long rows, long elapsedMillis,
            State state) {}

    /** @return la query che dà l'identificatore della sessione, una riga e una colonna */
    String sessionIdSql();

    /**
     * Legge lo stato del piano della query in esecuzione in una sessione.
     *
     * @param connection una connessione diversa da quella osservata
     * @param sessionId l'identificatore della sessione osservata
     * @return le operazioni, con ogni padre prima dei figli; vuoto se la sessione non esegue nulla che si misuri
     * @throws SQLException se la lettura non riesce
     */
    List<Step> read(Connection connection, String sessionId) throws SQLException;

    /** @return il permesso che serve per leggere, col nome che ha sul server */
    String permission();

    /**
     * @param error l'errore di {@link #read}
     * @return vero se è la mancanza del permesso
     */
    boolean denied(SQLException error);
}
