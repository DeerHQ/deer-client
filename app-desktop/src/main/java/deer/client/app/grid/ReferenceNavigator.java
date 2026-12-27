package deer.client.app.grid;

import java.util.List;

/**
 * La navigazione delle chiavi esterne dalla griglia: quali riferimenti
 * partono dalle righe mostrate e quali arrivano, e che cosa fare quando
 * l'utente ne sceglie uno. Chi ospita la griglia ne passa uno con
 * {@code ResultsView.setReferenceNavigator}; il menu della cella offre
 * «Vai alla riga puntata» e «Righe che puntano qui» solo per i riferimenti
 * le cui {@link Reference#columns()} sono tutte nel risultato.
 */
public interface ReferenceNavigator {

    /** I riferimenti che partono dalla tabella delle righe: le sue chiavi esterne. */
    List<Reference> outgoing();

    /** I riferimenti che arrivano alla tabella delle righe: le chiavi esterne delle altre tabelle. */
    List<Reference> incoming();

    /**
     * Apre le righe d'arrivo di un riferimento.
     *
     * @param reference il riferimento scelto
     * @param values i valori di {@link Reference#columns()} nella riga, nello stesso ordine
     */
    void open(Reference reference, List<Object> values);
}
