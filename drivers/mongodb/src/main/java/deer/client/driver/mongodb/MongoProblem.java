package deer.client.driver.mongodb;

import deer.client.core.Explanation;

/** Gli errori di MongoDB: comandi scritti a mano, documenti e indirizzo; con le parti di un comando che nominano. */
enum MongoProblem implements Explanation.Code {
    FILTER("Filtro"),
    PROJECTION("Proiezione"),
    SORT("Ordinamento"),
    PIPELINE("Pipeline"),
    STAGE("Passo"),
    DOCUMENT("Documento"),
    DOCUMENTS("Documenti"),
    UPDATE("Aggiornamento"),
    KEYS("Chiavi"),
    OPTIONS("Opzioni"),
    DOCUMENT_EXPECTED("{0}: atteso un documento {…}"),
    ARRAY_EXPECTED("{0}: atteso un array […]"),
    INVALID_VALUE("{0}: valore non valido"),
    NOT_JSON("{0}: {1}"),
    NEGATIVE_NUMBER("{0}: numero negativo"),
    NUMBER_EXPECTED("{0}: atteso un numero"),
    MISSING_ARGUMENT("{0}: manca l'argomento {1}"),
    NOT_A_COMMAND("Un comando comincia con db.<collezione>.<metodo>(…)"),
    COLLECTION_NOT_QUOTED("getCollection vuole il nome tra virgolette"),
    UNKNOWN_METHOD_AMONG("Metodo non riconosciuto: si usano {0}"),
    UNKNOWN_METHOD("Metodo non riconosciuto: {0}"),
    UNKNOWN_MODIFIER("Modificatore non riconosciuto: {0}"),
    NO_COLLECTION("Manca la collezione"),
    NO_METHOD("Manca il metodo"),
    STAGE_NOT_DOCUMENT("Ogni passo della pipeline è un documento"),
    INSERT_MANY_ARRAY("insertMany vuole un array di documenti"),
    DROP_INDEX_ARGUMENT("dropIndex vuole il nome dell'indice o le sue chiavi"),
    NOTHING_TO_INSERT("Nessun documento da inserire"),
    ID_NOT_CHANGEABLE("_id non si cambia: inserisci un documento nuovo e cancella questo"),
    INDEX_WITHOUT_KEY("Un indice ha almeno una chiave, per esempio {0}"),
    NO_INDEX_NAME("Manca il nome dell'indice"),
    ID_INDEX("L'indice _id_ non si toglie"),
    NO_ID("Il documento non ha _id: non si può indicare da solo"),
    DOES_NOT_APPLY(".{0}() non si applica qui"),
    DOT_EXPECTED("Atteso «.» alla posizione {0}"),
    METHOD_EXPECTED("Atteso il nome di un metodo alla posizione {0}"),
    PARENTHESIS_EXPECTED("Atteso «(» dopo {0}"),
    UNBALANCED("Parentesi non bilanciate"),
    UNCLOSED("Parentesi non chiusa"),
    INVALID_ADDRESS("Indirizzo MongoDB non valido"),
    INVALID_ADDRESS_BECAUSE("Indirizzo MongoDB non valido: {0}"),
    AUTH_MECHANISM("authMechanism non supportato: {0}"),
    ONLY_FIND_EXPORTED("Si esportano solo i risultati di una ricerca");

    private final String italian;

    MongoProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "mongodb";
    }
}
