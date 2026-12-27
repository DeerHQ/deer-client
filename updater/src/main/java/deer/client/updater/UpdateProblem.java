package deer.client.updater;

import deer.client.core.Explanation;

/** Perché un controllo, un download o un'installazione di un aggiornamento non riesce o si rifiuta. */
public enum UpdateProblem implements Explanation.Code {
    NOT_CONFIGURED(UpdateConfig.NOT_CONFIGURED),
    NOT_A_PORTABLE_ARCHIVE("Il pacchetto non è un archivio portatile"),
    FOLDER_EXISTS("La cartella {0} esiste già: spostala o cancellala e riprova"),
    BAD_ARCHIVE_PATH("L'archivio contiene un percorso non valido: {0}"),
    UNSUPPORTED_SYSTEM("Sistema non supportato per l'installazione"),
    NOT_AN_INSTALLER("Il pacchetto non è un installer"),
    MANIFEST_EXPIRED("Il manifesto degli aggiornamenti è scaduto il {0}: il server non offre un elenco aggiornato "
            + "delle versioni"),
    MANIFEST_NOT_JSON("Il manifesto degli aggiornamenti non è un JSON valido"),
    MANIFEST_EMPTY("Il manifesto degli aggiornamenti è vuoto"),
    MANIFEST_BAD_VERSION("Nel manifesto c'è una versione non valida: {0}"),
    MANIFEST_UNKNOWN_PLATFORM("Piattaforma sconosciuta nel manifesto: {0}"),
    MANIFEST_BAD_SIZE("Dimensione non valida per {0}"),
    MANIFEST_BAD_SHA256("Impronta SHA-256 non valida per {0}"),
    BAD_ADDRESS("Indirizzo non valido: {0}"),
    ONLY_HTTPS("Gli aggiornamenti si scaricano solo da indirizzi https: {0}"),
    SIGNATURE_NOT_BASE64("La firma del manifesto non è in base64: aggiornamento rifiutato"),
    SIGNATURE_UNVERIFIABLE("Firma del manifesto non verificabile: aggiornamento rifiutato"),
    SIGNATURE_INVALID("La firma del manifesto non è valida: aggiornamento rifiutato"),
    UNKNOWN_CURRENT_VERSION("Versione di questa build non riconosciuta: {0}"),
    NO_PACKAGE_FOR_PLATFORM("Nessun pacchetto di aggiornamento per questa piattaforma"),
    NOT_NEWER("La versione {0} non è più nuova di quella installata ({1}): aggiornamento rifiutato"),
    OTHER_PLATFORM("Il pacchetto è per {0}, non per {1}: aggiornamento rifiutato"),
    BAD_PACKAGE_SIZE("Dimensione del pacchetto non valida"),
    NOT_A_PACKAGE("Il file {0} non è un pacchetto per {1}: aggiornamento rifiutato"),
    SERVER_ANSWERED("Il server ha risposto {0} per {1}"),
    PACKAGE_LEFT_HTTPS("Il pacchetto è stato rediretto fuori da https: aggiornamento rifiutato"),
    PACKAGE_SIZE_MISMATCH("La dimensione del pacchetto non corrisponde al manifesto: scartato"),
    PACKAGE_TOO_LARGE("Il pacchetto è più grande di quanto dice il manifesto: scartato"),
    PACKAGE_SHA256_MISMATCH("L'impronta SHA-256 del pacchetto non corrisponde al manifesto: scartato"),
    FILE_SIZE_MISMATCH("La dimensione di {0} non corrisponde al manifesto"),
    FILE_SHA256_MISMATCH("L'impronta SHA-256 di {0} non corrisponde al manifesto"),
    FEED_SERVER_ANSWERED("Il server degli aggiornamenti ha risposto {0} per {1}"),
    FEED_LEFT_HTTPS("Il feed è stato rediretto fuori da https: aggiornamento rifiutato"),
    RESPONSE_TOO_LARGE("Risposta troppo grande da {0}");

    private final String italian;

    UpdateProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "update";
    }
}
