package deer.client.engine.plugins;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Un plugin esterno trovato nella cartella dei plugin, con l'esito del
 * caricamento. Si mostra all'utente anche quando è bloccato, perché sappia
 * perché e, se la firma è valida ma non fidata, quale impronta dovrebbe
 * accettare.
 *
 * @param file il nome del file nella cartella dei plugin
 * @param id l'identificatore PF4J ({@code Plugin-Id}); vuoto se il manifest non si legge
 * @param version la versione dichiarata ({@code Plugin-Version}); vuota se manca
 * @param requires le versioni di Deer Client accettate ({@code Plugin-Requires}); vuota se manca
 * @param provider chi pubblica il plugin ({@code Plugin-Provider}); vuoto se manca
 * @param status caricato, bloccato o disattivato
 * @param reason il motivo del blocco, o un'avvertenza per un plugin caricato; {@code null} se non c'è
 * @param detail dettagli tecnici del motivo (versioni, voce alterata, errore); vuoto se non servono
 * @param fingerprint impronta SHA-256 del certificato del firmatario; vuota se il file non è firmato bene
 * @param subject il soggetto del certificato del firmatario; vuoto come l'impronta
 * @param databaseIds gli identificatori dei {@code DatabasePlugin} entrati nel registro
 * @param why il dettaglio come dato, quando lo ha scritto il client; {@code null} altrimenti
 */
public record ExternalPlugin(String file, String id, String version, String requires, String provider,
        Status status, Reason reason, String detail, String fingerprint, String subject, List<String> databaseIds,
        Explanation why) {

    public ExternalPlugin {
        databaseIds = List.copyOf(databaseIds);
    }

    /** Un esito senza dettaglio del client. */
    public ExternalPlugin(String file, String id, String version, String requires, String provider, Status status,
            Reason reason, String detail, String fingerprint, String subject, List<String> databaseIds) {
        this(file, id, version, requires, provider, status, reason, detail, fingerprint, subject, databaseIds, null);
    }

    /** Lo stato di un plugin esterno dopo il caricamento. */
    public enum Status {
        /** Caricato: i suoi database sono nel registro. */
        LOADED,
        /** Non caricato, per il motivo in {@link ExternalPlugin#reason()}. */
        BLOCKED,
        /** Disattivato dall'utente: firma verificata, codice non caricato. */
        DISABLED
    }

    /** Perché un plugin non si è caricato, o che cosa è stato scartato. */
    public enum Reason {
        /** Il file non è firmato. */
        UNSIGNED,
        /** Una voce non corrisponde alla firma: il file è stato modificato dopo la firma. */
        TAMPERED,
        /** Alcune voci non sono firmate, oppure le firmano firmatari diversi. */
        PARTIALLY_SIGNED,
        /** La firma è valida, ma l'impronta del firmatario non è tra quelle fidate. */
        UNTRUSTED,
        /** Il manifest non ha gli attributi PF4J richiesti, o ne ha di non supportati. */
        INVALID_MANIFEST,
        /** {@code Plugin-Requires} esclude questa versione di Deer Client. */
        INCOMPATIBLE_VERSION,
        /** Un altro file della cartella ha lo stesso {@code Plugin-Id}. */
        DUPLICATE,
        /** Un database del plugin ha l'id di uno incluso nell'applicazione, che vince. */
        ID_CONFLICT,
        /** Il plugin non offre nessun {@code DatabasePlugin}. */
        NO_EXTENSIONS,
        /** Il codice del plugin non si è caricato o è fallito all'avvio. */
        LOAD_FAILED,
        /** Il file non si legge. */
        UNREADABLE
    }
}
