package deer.client.db;

import java.util.Map;

/**
 * Come un motore manda le righe di un risultato al client: quante per
 * viaggio, con quali proprietà del driver, e quando il driver legge davvero
 * a blocchi invece di tenere tutto il risultato in memoria.
 *
 * <p>Ogni plugin dà la sua con {@link DatabasePlugin#fetchStrategy()}. Quella
 * predefinita, {@link #DEFAULT}, è prudente e non suppone niente del driver:
 * il primo viaggio porta una pagina più la riga che dice se il risultato
 * continua, i viaggi successivi raddoppiano fino a un tetto, nessuna
 * proprietà in più, e dei cursori lato server dice che non si sa.
 *
 * <p>Le dimensioni sono un suggerimento per
 * {@link java.sql.Statement#setFetchSize}: chi le usa le passa al driver
 * così come sono. Un plugin può quindi dare anche un valore speciale del suo
 * driver (per esempio {@code Integer.MIN_VALUE}, che per un driver vuol dire
 * «una riga alla volta») oppure 0, cioè «decida il driver».
 *
 * <p><strong>Una regola che la strategia non può rompere.</strong> La
 * strategia descrive, non agisce: non riceve la connessione. Se
 * {@link #serverCursors()} dice {@link ServerCursors#WITHOUT_AUTOCOMMIT} e la
 * connessione è in auto-commit, la griglia legge come il driver legge in
 * quello stato. C'è una sola eccezione, e la decide il plugin, non la
 * strategia ({@link DatabasePlugin#readsInOwnTransaction}): una lettura
 * semplice si può leggere in una transazione di sola lettura della sessione,
 * che per chi usa la sessione resta in auto-commit.
 */
public interface FetchStrategy {

    /** Il tetto di righe per viaggio che la strategia predefinita non supera mai. */
    int DEFAULT_MAX_FETCH_SIZE = 10_000;

    /**
     * Le celle (righe per colonne) che un viaggio della strategia predefinita
     * non supera, finché ci sta una pagina. Chi scorre aspetta che il
     * viaggio arrivi tutto, e il tempo cresce con le celle: 2.000 righe da 500
     * colonne sono un milione di valori. Fino a 50 colonne le 2.000 righe
     * delle pagine da 200 ci stanno, e le dimensioni non cambiano.
     */
    int DEFAULT_MAX_FETCH_CELLS = 100_000;

    /** La strategia prudente, per un driver di cui non si sa niente. */
    FetchStrategy DEFAULT = new FetchStrategy() {
        @Override
        public String toString() {
            return "FetchStrategy.DEFAULT";
        }
    };

    /**
     * Le righe da chiedere con il primo viaggio di un risultato mostrato a
     * pagine. Il predefinito è una pagina più una riga: la prima pagina e la
     * riga letta in anticipo, che dice se ce ne sono altre, arrivano con un
     * viaggio solo.
     *
     * @param pageSize le righe di una pagina della griglia, almeno 1
     * @return il valore per {@code setFetchSize}
     */
    default int initialFetchSize(int pageSize) {
        return Math.max(1, pageSize) + 1;
    }

    /**
     * Le righe da chiedere per i viaggi successivi, quando l'utente continua
     * a scorrere lo stesso risultato. Si chiama prima di ogni pagina dopo la
     * prima, con il valore usato fin lì. Il predefinito raddoppia fino a
     * {@code max}: chi scorre molto fa meno viaggi, chi guarda solo la prima
     * pagina non ne paga di grandi.
     *
     * @param pageSize le righe di una pagina della griglia
     * @param previous il valore usato per il viaggio precedente
     * @param max il tetto, da {@link #maxFetchSize(int, int, int)}
     * @return il valore per {@code setFetchSize}; uguale a {@code previous} per non cambiarlo
     */
    default int nextFetchSize(int pageSize, int previous, int max) {
        if (previous <= 0) {
            // Un valore speciale del driver non si fa crescere.
            return previous;
        }
        long doubled = Math.max((long) previous, Math.max(1, pageSize)) * 2;
        return (int) Math.max(1, Math.min(doubled, Math.max(1, max)));
    }

    /**
     * Il tetto delle righe per viaggio. Il predefinito è dieci pagine, o le
     * «righe per viaggio» scelte dall'utente se sono di più, e mai oltre
     * {@link #DEFAULT_MAX_FETCH_SIZE}.
     *
     * @param pageSize le righe di una pagina della griglia
     * @param preferred le righe per viaggio scelte dall'utente nelle preferenze
     * @return il tetto, almeno una pagina più una riga
     */
    default int maxFetchSize(int pageSize, int preferred) {
        long page = Math.max(1, pageSize);
        long wanted = Math.max(page * 10, preferred);
        return (int) Math.max(page + 1, Math.min(wanted, DEFAULT_MAX_FETCH_SIZE));
    }

    /**
     * Il tetto delle righe per viaggio di un risultato con {@code columns}
     * colonne: è quello che usa la sessione, una volta per risultato.
     * Il predefinito parte da {@link #maxFetchSize(int, int)} e lo abbassa se
     * il viaggio passerebbe {@link #DEFAULT_MAX_FETCH_CELLS}, ma non sotto una
     * pagina più una riga: così una pagina non aspetta mai due viaggi. Non
     * alza mai il tetto dell'altro metodo, quindi un plugin che ridefinisce
     * solo quello resta valido.
     *
     * @param pageSize le righe di una pagina della griglia
     * @param preferred le righe per viaggio scelte dall'utente nelle preferenze
     * @param columns le colonne del risultato
     * @return il tetto per {@link #nextFetchSize}
     */
    default int maxFetchSize(int pageSize, int preferred, int columns) {
        long page = Math.max(1, pageSize);
        long fitting = DEFAULT_MAX_FETCH_CELLS / Math.max(1, columns);
        return (int) Math.min(maxFetchSize(pageSize, preferred), Math.max(page + 1, fitting));
    }

    /**
     * Le righe per viaggio quando il risultato si legge tutto, riga per riga,
     * senza tenerlo in memoria (esportazione, copia). Il predefinito è la
     * scelta dell'utente.
     *
     * @param preferred le righe per viaggio scelte dall'utente nelle preferenze
     * @return il valore per {@code setFetchSize}
     */
    default int streamFetchSize(int preferred) {
        return preferred;
    }

    /**
     * Le proprietà del driver consigliate perché la lettura a blocchi
     * funzioni (per esempio quella che accende i cursori lato server, o il
     * buffer adattivo della risposta). Si aggiungono a ogni connessione
     * aperta per il profilo; una proprietà scritta dall'utente nel profilo
     * vince sempre su queste. Niente credenziali qui.
     *
     * @return le proprietà, vuote se non ne servono
     */
    default Map<String, String> driverProperties() {
        return Map.of();
    }

    /**
     * Quando il driver legge il risultato a blocchi dal server, rispettando
     * le righe per viaggio, invece di portarlo tutto in memoria alla prima
     * riga.
     *
     * @return la condizione; {@link ServerCursors#UNKNOWN} se non si sa
     */
    default ServerCursors serverCursors() {
        return ServerCursors.UNKNOWN;
    }

    /** Quando il driver legge a blocchi dal server. */
    enum ServerCursors {
        /** Sempre, in qualunque stato della connessione (o il driver legge comunque in modo pigro). */
        ALWAYS,
        /**
         * Solo con l'auto-commit spento: in auto-commit il driver ignora le
         * righe per viaggio e legge tutto. L'auto-commit scelto dall'utente
         * non cambia: vedi {@link DatabasePlugin#readsInOwnTransaction}.
         */
        WITHOUT_AUTOCOMMIT,
        /** Mai: il driver porta sempre tutto il risultato in memoria. */
        NEVER,
        /** Non si sa: vale come «non contarci». */
        UNKNOWN;

        /**
         * Vero se, con la connessione in questo stato, il driver legge a
         * blocchi: la memoria usata dal driver non cresce con il risultato.
         *
         * @param autoCommit lo stato dell'auto-commit della connessione
         * @return vero solo quando è certo
         */
        public boolean active(boolean autoCommit) {
            return this == ALWAYS || (this == WITHOUT_AUTOCOMMIT && !autoCommit);
        }
    }
}
