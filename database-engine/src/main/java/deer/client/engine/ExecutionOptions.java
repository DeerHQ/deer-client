package deer.client.engine;

import deer.client.db.ServerMessage;
import java.util.List;
import java.util.function.Consumer;

/**
 * Opzioni di esecuzione.
 *
 * @param fetchSize le righe per viaggio scelte dall'utente. La lettura intera di {@code stream} le usa così
 *     come sono; per un risultato a pagine il primo viaggio e i successivi li decide la
 *     {@link deer.client.db.FetchStrategy} del plugin, e questo valore può solo alzarne il tetto
 * @param pageSize righe lette per pagina della griglia
 * @param confirmed vero se l'utente ha già confermato un'istruzione distruttiva o in un ambiente protetto
 * @param serverOutput chi riceve l'output del server dopo ogni istruzione
 *     ({@link deer.client.db.DatabasePlugin#serverOutput}); {@code null} se l'output del server è spento.
 *     Si chiama sul thread della sessione, anche quando l'istruzione fallisce.
 * @param trace l'esecuzione del registro delle fasi ({@link deer.client.core.perf.PerfTrace}); 0 se non si
 *     traccia
 * @param lazyLobs vero se i {@code BLOB} e i {@code CLOB} grandi non si leggono con le righe: al loro posto
 *     arriva un {@link ValueFormatter.Lob}, con la sola dimensione. Lo chiede chi sa rileggere il valore di una
 *     riga, cioè chi ne conosce tabella e chiave
 * @param deferOrigin vero se la prima pagina non deve aspettare i metadati che al driver costano un viaggio al
 *     server (nome completo del tipo, tabella d'origine): arrivano dopo, in
 *     {@link deer.client.db.ExecutionResult.Rows#fullColumns()}. Lo chiede solo chi, prima di mostrare le righe,
 *     non ha bisogno della tabella d'origine; vale dove il plugin sa dare i tipi senza quel viaggio
 *     ({@link deer.client.db.DatabasePlugin#quickTypeNames})
 * @param wholeValues vero se {@link DatabaseSession#stream} dà i valori interi, i binari come {@code byte[]}, invece
 *     dell'anteprima della griglia. Lo chiede chi scrive ogni riga e la lascia
 * @param database per i motori con più database per server, quello su cui eseguire; {@code null} per quello del
 *     profilo
 * @param locateTable vero se di una lettura da una sola tabella serve sapere quale tabella ha letto
 *     ({@link deer.client.db.ExecutionResult.Rows#origin()}): lo chiede chi la rende modificabile
 * @param timeLimitSeconds la durata massima dell'istruzione in secondi; {@link #CONNECTION_LIMIT} per quella
 *     della connessione, zero per nessun limite
 */
public record ExecutionOptions(int fetchSize, int pageSize, boolean confirmed,
        Consumer<List<ServerMessage>> serverOutput, long trace, boolean lazyLobs, boolean deferOrigin,
        boolean wholeValues, boolean locateTable, int timeLimitSeconds, String database, boolean measuredPlan,
        boolean discardRows) {
    /** {@link #timeLimitSeconds()} per usare la durata massima della connessione. */
    public static final int CONNECTION_LIMIT = -1;

    public static final ExecutionOptions DEFAULT = new ExecutionOptions(500, 200, false);

    public ExecutionOptions {
        fetchSize = Math.max(1, fetchSize);
        pageSize = Math.max(1, pageSize);
    }

    /** Le opzioni che tengono le righe. */
    public ExecutionOptions(int fetchSize, int pageSize, boolean confirmed,
            Consumer<List<ServerMessage>> serverOutput, long trace, boolean lazyLobs, boolean deferOrigin,
            boolean wholeValues, boolean locateTable, int timeLimitSeconds, String database, boolean measuredPlan) {
        this(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin, wholeValues, locateTable,
                timeLimitSeconds, database, measuredPlan, false);
    }

    /** Le opzioni senza output del server. */
    public ExecutionOptions(int fetchSize, int pageSize, boolean confirmed) {
        this(fetchSize, pageSize, confirmed, null);
    }

    /** Le opzioni che leggono testi e binari lunghi come anteprima. */
    public ExecutionOptions(int fetchSize, int pageSize, boolean confirmed,
            Consumer<List<ServerMessage>> serverOutput, long trace, boolean lazyLobs, boolean deferOrigin) {
        this(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin, false, false, CONNECTION_LIMIT, null, false,
                false);
    }

    /** Le opzioni che aspettano tutti i metadati del risultato prima della prima pagina. */
    public ExecutionOptions(int fetchSize, int pageSize, boolean confirmed,
            Consumer<List<ServerMessage>> serverOutput, long trace, boolean lazyLobs) {
        this(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, false);
    }

    /** Le opzioni che leggono subito anche i LOB. */
    public ExecutionOptions(int fetchSize, int pageSize, boolean confirmed,
            Consumer<List<ServerMessage>> serverOutput, long trace) {
        this(fetchSize, pageSize, confirmed, serverOutput, trace, false);
    }

    /** Le opzioni senza traccia delle fasi. */
    public ExecutionOptions(int fetchSize, int pageSize, boolean confirmed,
            Consumer<List<ServerMessage>> serverOutput) {
        this(fetchSize, pageSize, confirmed, serverOutput, 0);
    }

    public ExecutionOptions confirm() {
        return new ExecutionOptions(fetchSize, pageSize, true, serverOutput, trace, lazyLobs, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /**
     * Le stesse opzioni con le fasi scritte nell'esecuzione {@code id} del registro.
     *
     * @param id l'identificativo di {@link deer.client.core.perf.PerfTrace#begin}; 0 per non tracciare
     * @return le opzioni; le stesse, senza allocare, se l'id non cambia (registro spento: 0)
     */
    public ExecutionOptions withTrace(long id) {
        if (id == trace) {
            return this;
        }
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, id, lazyLobs, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /**
     * Le stesse opzioni con l'output del server mandato a {@code sink}.
     *
     * @param sink chi riceve i messaggi; {@code null} per spegnere l'output del server
     * @return le opzioni
     */
    public ExecutionOptions withServerOutput(Consumer<List<ServerMessage>> sink) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, sink, trace, lazyLobs, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /**
     * Le stesse opzioni con i LOB grandi letti su richiesta invece che con le righe.
     *
     * @param lazy vero per avere {@link ValueFormatter.Lob} al posto del contenuto
     * @return le opzioni
     */
    public ExecutionOptions withLazyLobs(boolean lazy) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazy, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /**
     * Le stesse opzioni, con i metadati che costano un viaggio al server letti dopo la prima pagina.
     *
     * @param defer vero per non aspettarli; falso per averli con la prima pagina, come sempre
     * @return le opzioni
     */
    public ExecutionOptions withDeferredOrigin(boolean defer) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, defer,
                wholeValues, locateTable, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /**
     * Le stesse opzioni con testi e binari interi nelle righe di {@link DatabaseSession#stream}.
     *
     * @param whole vero per averli interi, i binari come {@code byte[]}: chi li riceve tiene una riga per volta
     * @return le opzioni
     */
    public ExecutionOptions withWholeValues(boolean whole) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin,
                whole, locateTable, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /**
     * Le stesse opzioni, chiedendo quale tabella legge una lettura da una sola tabella.
     *
     * @param locate vero per averla in {@link deer.client.db.ExecutionResult.Rows#origin()}
     * @return le opzioni
     */
    public ExecutionOptions withLocateTable(boolean locate) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin,
                wholeValues, locate, timeLimitSeconds, database, measuredPlan, discardRows);
    }

    /** Le stesse opzioni senza la durata massima della connessione. */
    public ExecutionOptions withoutTimeLimit() {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin,
                wholeValues, locateTable, 0, database, measuredPlan, discardRows);
    }

    /** Le stesse opzioni, eseguendo sul database {@code name}; {@code null} per quello del profilo. */
    public ExecutionOptions withDatabase(String name) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, name, measuredPlan, discardRows);
    }

    /** Le stesse opzioni, raccogliendo il piano misurato dove il motore sa farlo. */
    public ExecutionOptions withMeasuredPlan(boolean measured) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, database, measured, discardRows);
    }

    /** Le stesse opzioni, leggendo tutte le righe senza tenerle: dei risultati resta solo il numero. */
    public ExecutionOptions withDiscardRows(boolean discard) {
        return new ExecutionOptions(fetchSize, pageSize, confirmed, serverOutput, trace, lazyLobs, deferOrigin,
                wholeValues, locateTable, timeLimitSeconds, database, measuredPlan, discard);
    }
}
