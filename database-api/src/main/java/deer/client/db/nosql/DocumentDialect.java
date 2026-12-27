package deer.client.db.nosql;

import java.util.List;

/**
 * La sintassi dei comandi di un archivio di documenti. Non apre connessioni:
 * si prova senza server. Ogni metodo che legge testo dell'utente lancia
 * {@link IllegalArgumentException} con un messaggio da mostrare se il testo
 * non è valido.
 */
public interface DocumentDialect {

    /** Un esempio di comando, per il segnaposto dell'editor. */
    String example(String collection);

    /** Legge un comando scritto nell'editor. */
    DocumentCommand parse(String text);

    /**
     * Una ricerca con filtro, proiezione e ordinamento scritti come JSON del
     * motore; un testo vuoto vale «nessuno».
     *
     * @param limit quanti documenti al massimo, 0 per tutti
     */
    DocumentCommand find(String collection, String filter, String projection, String sort, int skip, int limit);

    /** Il conteggio dei documenti che passano il filtro. */
    DocumentCommand count(String collection, String filter);

    /** L'inserimento di documenti scritti come JSON del motore. */
    DocumentCommand insert(String collection, List<String> documents);

    /** La sostituzione del documento {@code original} con {@code replacement}. */
    DocumentCommand replace(String collection, StoredDocument original, String replacement);

    /** La cancellazione del documento {@code document}, per identità. */
    DocumentCommand delete(String collection, StoredDocument document);

    /**
     * Quanto dei documenti memorizzati si vede nei risultati di {@code command}:
     * decide se si possono modificare e cancellare. Chi non lo sa risponde
     * {@link ResultOrigin#DERIVED}, che lascia i risultati in sola lettura.
     */
    default ResultOrigin origin(DocumentCommand command) {
        return ResultOrigin.DERIVED;
    }

    /** La lettura, intera e per identità, del documento memorizzato di cui {@code shown} mostra una parte. */
    DocumentCommand findOriginal(String collection, StoredDocument shown);

    /** Un indice nuovo: le chiavi e le opzioni (vuote per nessuna) come JSON del motore. */
    DocumentCommand createIndex(String collection, String keys, String options);

    /** Toglie l'indice con questo nome. */
    DocumentCommand dropIndex(String collection, String name);

    /** Il testo come JSON valido del motore, riscritto; lancia se non è un documento. */
    String normalize(String json);
}
